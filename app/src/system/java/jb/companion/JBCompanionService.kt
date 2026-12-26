package jb.companion

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import dalvik.system.PathClassLoader

/**
 * A thin front for [CompanionBroker]. A shared-android.uid.system package can't be bound by a normal app, so the broker
 * reaches clients by pushing its binder into their providers (see [CompanionBroker.pushToClients]); this service only
 * provides a bind fallback for a privileged caller and another point at which to hand the broker out.
 */
class JBCompanionService : Service() {
    override fun onCreate() {
        super.onCreate()
        CompanionBroker.register(this)
    }

    override fun onBind(intent: Intent): IBinder = CompanionBroker
}

/**
 * Loads each client's service class in this (system_server) process and manages its lifecycle. Running the client's
 * own code as the system user is the whole point; the per-app permission is checked in [CompanionBroker] before we get
 * here.
 *
 * The service instance is a *local* binder living in our process, so there's no remote process to watch die. What we
 * death-link instead is each client's connection ([ICompanionServiceConnection], a binder back to the client app): a
 * non-daemon service is torn down once every client connection is gone, a daemon one lives until an explicit remove or
 * the next reboot. A re-add with a changed version code recreates the instance (e.g. after the client is upgraded).
 */
object UserServices {
    const val ARG_COMPONENT = "jbcompanion:component"
    const val ARG_VERSION = "jbcompanion:version-code"
    const val ARG_DAEMON = "jbcompanion:daemon"

    private data class Key(val uid: Int, val component: ComponentName)

    private class Record(val key: Key, val versionCode: Int, val daemon: Boolean, val service: IBinder) {
        /** Client connection binders currently bound to this service, each with the death recipient we linked. */
        val connections = HashMap<IBinder, IBinder.DeathRecipient>()
    }

    private val records = HashMap<Key, Record>()

    /** Create-or-reuse the client's service, register [conn] for its lifecycle, and hand the binder back on [conn]. */
    @Synchronized
    fun add(context: Context, uid: Int, conn: ICompanionServiceConnection, args: Bundle) {
        val component = componentOf(args)
        val version = args.getInt(ARG_VERSION, 1)
        val daemon = args.getBoolean(ARG_DAEMON, true)
        val key = Key(uid, component)

        var existing = records[key]
        // Recreate on a version change (client upgraded) or if the instance somehow went away.
        if (existing != null && (existing.versionCode != version || !existing.service.isBinderAlive)) {
            teardown(existing); existing = null
        }
        val record = existing ?: Record(key, version, daemon, instantiate(context, component)).also { records[key] = it }
        register(record, conn)
        conn.connected(record.service)   // oneway; won't block while we hold the lock
    }

    /** Unregister [conn]; tear the service down if it's non-daemon and nothing is connected any more. */
    @Synchronized
    fun remove(uid: Int, conn: ICompanionServiceConnection, args: Bundle) {
        val record = records[Key(uid, componentOf(args))] ?: return
        unlink(record, conn.asBinder())
        runCatching { conn.died() }
        if (!record.daemon && record.connections.isEmpty()) teardown(record)
    }

    private fun register(record: Record, conn: ICompanionServiceConnection) {
        val binder = conn.asBinder()
        if (record.connections.containsKey(binder)) return
        val recipient = IBinder.DeathRecipient { onConnDied(record, binder) }
        runCatching { binder.linkToDeath(recipient, 0) }
            .onSuccess { record.connections[binder] = recipient }
    }

    private fun unlink(record: Record, binder: IBinder) {
        record.connections.remove(binder)?.let { runCatching { binder.unlinkToDeath(it, 0) } }
    }

    /** A client process died. Drop its connection, and tear down a non-daemon service that nobody is using. */
    @Synchronized
    private fun onConnDied(record: Record, binder: IBinder) {
        if (records[record.key] !== record) return   // already torn down
        record.connections.remove(binder)
        if (!record.daemon && record.connections.isEmpty()) teardown(record)
    }

    private fun teardown(record: Record) {
        records.remove(record.key)
        for ((binder, recipient) in record.connections) runCatching { binder.unlinkToDeath(recipient, 0) }
        record.connections.clear()
        // Shizuku calls destroy() on the service when it's removed; mirror that so the client frees its resources.
        runCatching { record.service.javaClass.getMethod("destroy").invoke(record.service) }
    }

    private fun instantiate(context: Context, component: ComponentName): IBinder {
        val info = context.packageManager.getApplicationInfo(component.packageName, 0)
        // The client's classes and native libraries, with the boot (framework) class loader as parent — NOT ours.
        // We run in system_server, so our own class loader carries JBCompanion's R8-minified Kotlin/AndroidX; with
        // parent-first delegation the client's classes would resolve those shared types against our stripped copies and
        // fail to verify (VerifyError). The boot class loader has only android.*/java.*, so every dependency the client
        // references resolves from the client's own APK.
        val loader = PathClassLoader(info.sourceDir, info.nativeLibraryDir, Context::class.java.classLoader)
        val clazz = Class.forName(component.className, true, loader)
        // Shizuku's convention: a (Context) constructor if there is one, else a no-arg constructor.
        val clientContext = context.createPackageContext(component.packageName, Context.CONTEXT_IGNORE_SECURITY)
        val instance = runCatching { clazz.getConstructor(Context::class.java).newInstance(clientContext) }
            .getOrElse { clazz.getConstructor().newInstance() }
        return instance as? IBinder ?: throw IllegalStateException("${component.className} is not a Binder")
    }

    private fun componentOf(args: Bundle): ComponentName =
        args.getParcelable(ARG_COMPONENT, ComponentName::class.java)
            ?: throw IllegalArgumentException("args is missing $ARG_COMPONENT")
}
