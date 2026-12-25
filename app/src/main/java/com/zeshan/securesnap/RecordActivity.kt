package com.zeshan.securesnap

import android.app.Activity
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Invisible activity used by the tile: it closes the shade, and while it is on screen the app may
 * start the recording service. The countdown gives the shade time to close.
 */
class RecordActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scope.launch {
            // In a freshly started process the helper's connection arrives a moment later.
            var tries = 0
            while (!HelperAccess.running() && tries++ < 10) delay(100)
            Recorder.start(applicationContext)
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
