// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabRecord
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.isLabEmulator
import com.itoolverse.sabsorted.lab.labLog
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHOWN = 8

/** The default backup folder, where the folder picker is asked to start. */
private fun startFolder(): Uri =
    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/$FOLDER_NAME")

/**
 * Restore by picking a file or the folder. Extras for a script: "passphrase" (made up), and
 * "pick" = "folder" or "file" to open that picker at once.
 */
class LabRestoreActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // As the other parts of the Lab: nothing happens off an emulator.
        if (!isLabEmulator()) {
            finish()
            return
        }
        enableEdgeToEdge()
        val passphrase = intent.getStringExtra("passphrase").orEmpty()
        val pick = intent.getStringExtra("pick")
        setContent {
            SabSortedTheme {
                Restore(passphrase, pick)
            }
        }
    }
}

@Composable
private fun Restore(
    given: String,
    pick: String?,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // Not saved with the screen's state: a passphrase is never written out.
    var passphrase by remember { mutableStateOf(given) }
    var records by remember { mutableStateOf(emptyList<LabRecord>()) }
    var busy by remember { mutableStateOf(false) }

    fun work(action: () -> Unit) {
        busy = true
        scope.launch {
            records =
                withContext(Dispatchers.IO) {
                    action()
                    labLog(context).read().filter { it.area == LabArea.BACKUP }.takeLast(SHOWN)
                }
            busy = false
        }
    }

    val file =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                work {
                    openAndLog(labLog(context), WAY_PICKED, passphrase) {
                        checkNotNull(context.contentResolver.openInputStream(uri))
                    }
                }
            }
        }
    val folder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            if (tree != null) {
                work {
                    val kind = pickedKind(DocumentsContract.getTreeDocumentId(tree))
                    labLog(context).add(LabArea.BACKUP, LabStep.RESULT, id = PICKED_FOLDER, value = kind)
                    findAndOpen(labLog(context), WAY_TREE, passphrase) {
                        BackupFolder.keep(context, tree)
                        BackupFolder.findInTree(context, tree)
                    }
                }
            }
        }
    val actions =
        LabRestoreActions(
            onPassphrase = { passphrase = it },
            pickFile = { file.launch(arrayOf("*/*")) },
            pickFolder = { folder.launch(startFolder()) },
            find = {
                work {
                    findAndOpen(labLog(context), WAY_MEDIA_STORE, passphrase) {
                        BackupFolder.findByMediaStore(context)
                    }
                }
            },
        )
    var picked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!picked) {
            picked = true
            if (pick == "folder") actions.pickFolder()
            if (pick == "file") actions.pickFile()
        }
    }
    LabRestoreScreen(LabRestoreState(passphrase, records, busy), actions = actions)
}
