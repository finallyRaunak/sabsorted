// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.telephony.SubscriptionManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.itoolverse.sabsorted.lab.receive.openReceiveLane
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MESSAGES_PER_TAP = 50

/** The permissions of the Lab that a person has to allow. */
private fun runtimePermissions(): List<String> =
    buildList {
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.RECEIVE_MMS)
        add(Manifest.permission.RECEIVE_WAP_PUSH)
        add(Manifest.permission.READ_PHONE_STATE)
        add(Manifest.permission.READ_PHONE_NUMBERS)
        add(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

private fun simCount(context: Context): Int? {
    val allowed = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    if (!allowed) return null
    return context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoCount
}

private fun homeState(context: Context): LabHomeState {
    val permissions = runtimePermissions()
    return LabHomeState(
        isEmulator = isLabEmulator(),
        roleHeld = LabRole(context).isHeld(),
        permissionsGranted = permissions.count { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
        permissionsTotal = permissions.size,
        simCount = simCount(context),
        lastResult = labLog(context).read().lastOrNull { it.step == LabStep.RESULT || it.step == LabStep.ERROR },
    )
}

private fun addMessages(context: Context) {
    // The seeder logs how many it wrote. This logs only that it could not try.
    runCatching { LabSeeder(context).add(MESSAGES_PER_TAP) }
        .onFailure { labLog(context).add(LabArea.PROBE, LabStep.ERROR) }
}

/** The front door of the Lab, in debug builds only. */
class LabActivity : ComponentActivity() {
    // Raised on every return to the screen, since the role and permissions change outside it.
    private var resumes by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LabComponents.enableOnEmulator(this)
        setContent {
            SabSortedTheme {
                Lab(resumes)
            }
        }
    }

    // Not onCreate: a person who comes back to a living app must get a held message too.
    override fun onStart() {
        super.onStart()
        openReceiveLane(this)
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }
}

@Composable
private fun Lab(resumes: Int) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var changes by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var logShown by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var home by remember { mutableStateOf<LabHomeState?>(null) }
    var records by remember { mutableStateOf(emptyList<LabRecord>()) }
    val roleRequest =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { changes++ }

    LaunchedEffect(resumes, changes, logShown) {
        home = withContext(Dispatchers.IO) { homeState(context) }
        records = withContext(Dispatchers.IO) { labLog(context).read() }
    }

    val permissionRequest =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { changes++ }

    fun work(action: () -> Unit) {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { action() }
            busy = false
            changes++
        }
    }

    if (logShown) {
        BackHandler { logShown = false }
        LabLogScreen(logPage(records, page), onPage = { page = it }, onBack = { logShown = false })
    } else {
        val actions =
            LabHomeActions(
                requestRole = { roleRequest.launch(LabRole(context).requestIntent()) },
                requestPermissions = { permissionRequest.launch(runtimePermissions().toTypedArray()) },
                addMessages = { work { addMessages(context) } },
                showLog = {
                    page = 0
                    logShown = true
                },
                clearLog = { work { labLog(context).clear() } },
            )
        home?.let { LabHomeScreen(it.copy(busy = busy), actions = actions) }
    }
}
