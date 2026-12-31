package com.itoolverse.sabsorted.messaging.alert

import android.app.Activity
import android.os.Bundle

/**
 * Where the taps of alerts arrive that need a screen. It shows nothing: it does what the tap asks and ends. Not
 * exported, so that only the app's own alerts reach it.
 */
class AlertActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = application as? AlertActionSource
        val want = intent?.alertWant()
        if (source != null && want != null) {
            source.alertActions().opened(want)?.let { source.openScreen(this, it) }
        }
        finish()
    }
}
