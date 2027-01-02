// The system's folder picker for the backup folder, which only an activity can open. A script taps the picker.

package com.itoolverse.sabsorted.lab.backupflow

import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.itoolverse.sabsorted.lab.data.writeAtOnce
import com.itoolverse.sabsorted.lab.isLabEmulator
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import java.io.File

private const val EXTERNAL = "com.android.externalstorage.documents"

/** A folder of the script's own, which it makes before the picker opens. */
private const val PICKED = "SabPicked"

class PickFolderActivity : ComponentActivity() {
    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            val backups =
                EntryPointAccessors.fromApplication(applicationContext, BackupFlowEntryPoint::class.java).backups()
            lifecycleScope.launch {
                val isUsed = tree != null && backups.useFolder(tree)
                writeAtOnce(File(folderOf(applicationContext), "bkp-pick.json"), """{"used":$isUsed}""")
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // As the other parts of the Lab: nothing happens off an emulator.
        if (!isLabEmulator()) {
            finish()
            return
        }
        if (savedInstanceState ==
            null
        ) {
            picker.launch(DocumentsContract.buildDocumentUri(EXTERNAL, "primary:Documents/$PICKED"))
        }
    }
}
