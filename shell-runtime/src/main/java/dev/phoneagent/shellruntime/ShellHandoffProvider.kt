package dev.phoneagent.shellruntime

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** Only an explicitly launched local shell process can return its call Binder. */
class ShellHandoffProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        check(Binder.getCallingUid() == 2000) { "Shell UID required" }
        if (method != LaunchProtocol.HANDOFF || extras == null) return null
        val nonce = extras.getString(LaunchProtocol.NONCE) ?: return null
        val service = extras.getBinder(LaunchProtocol.SERVICE) ?: return null
        return ShellRuntime.acceptHandoff(nonce, service)?.let { owner ->
            Bundle().apply { putBinder(LaunchProtocol.OWNER, owner) }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
