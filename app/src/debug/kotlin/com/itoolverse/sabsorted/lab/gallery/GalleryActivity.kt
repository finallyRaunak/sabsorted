package com.itoolverse.sabsorted.lab.gallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.itoolverse.sabsorted.ui.appicon.AppIconChoice

/** Every component of the design with made-up messages, in debug builds only. */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Where a change of icon stopped half way.
        AppIconChoice(this).repair()
        setContent { GalleryScreen() }
    }
}
