package jb.companion

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log

/**
 * JBCompanion's broker binder, and the code that hands it to client apps.
 *
 * A package that shares android.uid.system is hidden from a normal app's PackageManager, so a client can't find us,
 * bind us, or broadcast to us. The reverse direction works: we run in system_server with full package visibility, so
 * we push our binder into each client's exported provider — exactly how the Shizuku server hands its binder to client
 * apps. A client advertises itself with a content provider whose authority ends in [CLIENT_AUTHORITY_SUFFIX], guarded
 * by a permission only the system holds, so only we (and the client itself) can reach it.
 *
 * Every call is permission-checked by the caller's uid ([CompanionPermissions]); there is no bind-time gate, so the
 * uid check is the only gate.
 */
object CompanionBroker : IJBCompanion.Stub() {
    private const val CLIENT_AUTHORITY_SUFFIX = ".jbcompanion"
    private const val SEND_BINDER = "sendBinder"
    private const val BINDER_KEY = "jbcompanion:binder"

    private lateinit var app: Context

    /** Call from the system-user process (on boot, on a client install, or when the app is opened) to hand out the broker. */
    fun register(context: Context) {
        app = context.applicationContext
        CompanionPermissions.init(app)
        pushToClients()
    }

    /** Pushes the broker binder into every installed client's provider. */
    fun pushToClients() {
        if (!::app.isInitialized) return
        val pm = app.packageManager
        val packages = try {
            pm.getInstalledPackages(PackageManager.GET_PROVIDERS)
        } catch (e: Throwable) {
            Log.e(TAG, "couldn't list packages to push the broker to", e); return
        }
        for (info in packages) {
            val authority = info.providers?.firstOrNull { it.authority?.endsWith(CLIENT_AUTHORITY_SUFFIX) == true }?.authority
                ?: continue
            try {
                app.contentResolver.call(
                    Uri.parse("content://$authority"), SEND_BINDER, null,
                    Bundle().apply { putBinder(BINDER_KEY, this@CompanionBroker) }
                )
                Log.i(TAG, "pushed broker to $authority")
            } catch (e: Throwable) {
                Log.e(TAG, "couldn't push broker to $authority", e)
            }
        }
    }

    override fun checkPermission(): Int = CompanionPermissions.check(Binder.getCallingUid())

    override fun requestPermission(callback: ICompanionPermissionCallback, requestCode: Int) {
        val uid = Binder.getCallingUid()
        // Clear the caller's identity so our own framework calls (startActivity below) run as the system user we are,
        // not as the client whose uid is on the binder thread — otherwise AMS rejects our package/uid mismatch.
        asSystem {
            CompanionPermissions.request(uid, callback, requestCode) { pkg, label ->
                app.startActivity(CompanionPermissions.promptIntent(pkg, label))
            }
        }
    }

    override fun addUserService(conn: ICompanionServiceConnection, args: Bundle) {
        val uid = Binder.getCallingUid()
        if (!CompanionPermissions.isGranted(uid))
            throw SecurityException("caller is not allowed to run a user service")
        val component = componentOf(args)
        try {
            conn.connected(asSystem { UserServices.load(app, uid, component, args) })
        } catch (e: Throwable) {
            Log.e(TAG, "addUserService($component) failed", e)
            // Send the whole trace (cause chain + frames) across the binder, so the client's dialog is decisive.
            throw IllegalStateException(Log.getStackTraceString(e))
        }
    }

    /** Runs [block] under our own (system) identity rather than the calling client's, for framework calls we make. */
    private inline fun <T> asSystem(block: () -> T): T {
        val token = Binder.clearCallingIdentity()
        try {
            return block()
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    override fun removeUserService(conn: ICompanionServiceConnection, args: Bundle) {
        UserServices.remove(Binder.getCallingUid(), componentOf(args))
        runCatching { conn.died() }
    }

    private fun componentOf(args: Bundle): ComponentName =
        args.getParcelable(UserServices.ARG_COMPONENT, ComponentName::class.java)
            ?: throw IllegalArgumentException("args is missing ${UserServices.ARG_COMPONENT}")
}
