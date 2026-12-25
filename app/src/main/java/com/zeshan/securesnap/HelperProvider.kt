package com.zeshan.securesnap

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/** Where the shell processes hand over their binders. Accepts calls from the shell user and root only. */
class HelperProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        // Runs once at the start of every app process, before anything else uses the access.
        context?.let(HelperAccess::init)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uid = Binder.getCallingUid()
        if (uid != Process.SHELL_UID && uid != 0) throw SecurityException("Not for apps")
        val binder = extras?.getBinder("binder") ?: return null
        when (method) {
            "daemon" -> OwnAccess.onDaemon(context!!, binder, extras.getInt("port"))
            "child" -> OwnAccess.onChild(HelperKind.valueOf(extras.getString("kind")!!), extras.getString("id")!!, binder)
            else -> return null
        }
        return Bundle().apply { putBinder("app", OwnAccess.appToken) }
    }

    override fun query(uri: Uri, columns: Array<out String>?, where: String?, args: Array<out String>?, order: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY_SUFFIX = ".helper"
    }
}
