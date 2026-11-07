package com.zeshan.securesnap

import android.app.Activity
import android.os.Bundle

/**
 * Invisible activity behind the widget. Starting from an activity lets the watcher's foreground
 * service start, and lets us open Shizuku when it still needs starting.
 */
class WatcherToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LogcatWatcher.toggle(this)?.let { startActivity(it) }
        finish()
    }
}
