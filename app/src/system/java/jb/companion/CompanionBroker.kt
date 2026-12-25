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
 * Delivery is push-only and companion-initiated, so a client never does a synchronous bind (the old
 * "can't bind, JBCompanion hasn't started yet" race). We run in system_server with full package visibility and push
 * our binder into each client's exported provider (authority ending [CLIENT_AUTHORITY_SUFFIX], guarded by a
 * system-only permission so only we and the client can reach it); the client caches it and reads it locally. We push
 * on boot and on client install/replace ([BrokerBootReceiver]) and when the app is opened ([MainActivity]) — none of
 * which need the client to reach us.
 *
 * For a cold client that comes up with no cached binder (e.g. its process was reclaimed), [BrokerRequestReceiver]
 * accepts an explicit [ACTION_REQUEST_BROKER] broadcast and re-pushes to that one package — the "ask once, then wait
 * for the async push" path. (A shared-android.uid.system package can be awkward for a normal app to reach; the client
 * must declare <queries> for jb.companion, and this on-demand path still needs on-device confirmation. The
 * boot/install/open pushes do not depend on it.)
 *
 * Every API call is permission-checked by the caller's uid ([CompanionPermissions]); delivering the broker binder is
 * itself harmless (it only exposes checkPermission/requestPermission/addUserService, all uid-gated), so the push needs
 * no gate of its own.
 */
object CompanionBroker : IJBCompanion.Stub() {
    private const val CLIENT_AUTHORITY_SUFFIX = ".jbcompanion"
    private const val SEND_BINDER = "sendBinder"
    private const val BINDER_KEY = "jbcompanion:binder"

    /** A client fires this (explicit, setPackage("jb.companion")) to ask for an immediate (re-)push — see [BrokerRequestReceiver]. */
    const val ACTION_REQUEST_BROKER = "jb.companion.action.REQUEST_BROKER"
    /** Optional extra on [ACTION_REQUEST_BROKER]: the requester's own package, so we push only to it. */
    const val EXTRA_PACKAGE = "jbcompanion:package"

    private lateinit var app: Context

    /** Call from the system-user process (on boot, on a client install, or when the app is opened) to hand out the broker. */
    fun register(context: Context) {
        app = context.applicationContext
        CompanionPermissions.init(app)
        pushToClients()
    }

    /** Pushes the broker binder into every installed client's provider. Idempotent and cheap to repeat. */
    fun pushToClients() {
        if (!::app.isInitialized) return
        val pm = app.packageManager
        val packages = try {
            pm.getInstalledPackages(PackageManager.GET_PROVIDERS)
        } catch (e: Throwable) {
            Log.e(TAG, "couldn't list packages to push the broker to", e); return
        }
        for (info in packages) {
            clientAuthorityOf(info.providers)?.let { pushTo(it) }
        }
    }

    /** Pushes the broker binder to one package's client provider, if it advertises one. Used for an on-demand re-push. */
    fun pushToPackage(packageName: String) {
        if (!::app.isInitialized) return
        val authority = try {
            clientAuthorityOf(app.packageManager.getPackageInfo(packageName, PackageManager.GET_PROVIDERS).providers)
        } catch (e: Throwable) {
            Log.e(TAG, "couldn't resolve provider for $packageName", e); return
        } ?: return
        pushTo(authority)
    }

    private fun clientAuthorityOf(providers: Array<android.content.pm.ProviderInfo>?): String? =
        providers?.firstOrNull { it.authority?.endsWith(CLIENT_AUTHORITY_SUFFIX) == true }?.authority

    /** The one place the binder actually crosses to a client: a provider call the client caches. No bind, no race. */
    private fun pushTo(authority: String) {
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
