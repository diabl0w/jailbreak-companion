package io.diabl0w.sysinsights

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * The exported provider the companion pushes its broker binder into. Authority ends in ".jbcompanion" and is guarded
 * by a system-only permission, so only system_server (which holds it) and this app can reach it. Everything else is a
 * no-op — this provider exists purely to receive the binder.
 */
class JbcClientProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == METHOD_SEND_BINDER) {
            extras?.getBinder(KEY_BINDER)?.let { Jbc.onBrokerReceived(it) }
        }
        return null
    }

    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = 0

    companion object {
        const val METHOD_SEND_BINDER = "sendBinder"
        const val KEY_BINDER = "jbcompanion:binder"
    }
}
