package com.zeshan.securesnap

import android.content.Context

/** Persisted outcome of the last capture, so Home can explain a failure after the fact. */
object CaptureStatus {
    private const val PREFS = "settings"
    private const val KEY_FAILED = "last_capture_failed"
    private const val KEY_MESSAGE = "last_capture_message"
    private const val KEY_TIME = "last_capture_time"
    private const val KEY_DISMISSED = "last_capture_dismissed"

    data class Failure(val message: String, val time: Long)

    fun record(context: Context, success: Boolean, message: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_FAILED, !success)
            .putString(KEY_MESSAGE, message)
            .putLong(KEY_TIME, System.currentTimeMillis())
            .putBoolean(KEY_DISMISSED, false)
            .apply()
    }

    fun failure(context: Context): Failure? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_FAILED, false) || prefs.getBoolean(KEY_DISMISSED, false)) return null
        val message = prefs.getString(KEY_MESSAGE, null) ?: return null
        return Failure(message, prefs.getLong(KEY_TIME, 0L))
    }

    fun dismiss(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DISMISSED, true)
            .apply()
    }

    /** True when the user hid the Android 12-13 compatibility notice. A new result resets it. */
    fun compatibilityDismissed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DISMISSED, false)
}
