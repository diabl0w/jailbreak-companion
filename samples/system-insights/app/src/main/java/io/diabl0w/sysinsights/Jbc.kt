package io.diabl0w.sysinsights

import android.content.Context
import android.content.Intent
import android.os.IBinder
import jb.companion.IJBCompanion

/**
 * Process-wide cache of the companion broker binder, per the push-only delivery contract.
 *
 * The companion (in system_server) pushes its binder into our ContentProvider; we cache it here and read it locally,
 * and we never bind the companion. If our process was reclaimed and the cache is empty, [get] fires one explicit
 * REQUEST_BROKER broadcast and parks the callback until the async push lands in [JbcClientProvider].
 */
object Jbc {
    const val COMPANION_PKG = "jb.companion"
    const val ACTION_REQUEST_BROKER = "jb.companion.action.REQUEST_BROKER"
    const val EXTRA_PACKAGE = "jbcompanion:package"

    @Volatile private var broker: IJBCompanion? = null
    private val waiters = ArrayList<(IJBCompanion) -> Unit>()

    /** Called by [JbcClientProvider] when the companion pushes its binder in. Caches it and wakes any waiters. */
    fun onBrokerReceived(b: IBinder) {
        val api = IJBCompanion.Stub.asInterface(b)
        val pending: List<(IJBCompanion) -> Unit>
        synchronized(this) {
            broker = api
            pending = ArrayList(waiters)
            waiters.clear()
        }
        pending.forEach { runCatching { it(api) } }
    }

    /** True if we currently hold a live broker. */
    fun isConnected(): Boolean = broker?.asBinder()?.isBinderAlive == true

    /**
     * Hand the broker to [cb] now if we have a live one, otherwise register [cb] and ask the companion to (re-)push.
     * Never blocks, never binds. [cb] runs on whatever thread the push arrives on (a binder thread).
     */
    fun get(ctx: Context, cb: (IJBCompanion) -> Unit) {
        val b = broker
        if (b != null && b.asBinder().isBinderAlive) { cb(b); return }
        synchronized(this) { waiters.add(cb) }
        requestPush(ctx)
    }

    private fun requestPush(ctx: Context) {
        runCatching {
            ctx.sendBroadcast(Intent(ACTION_REQUEST_BROKER).apply {
                `package` = COMPANION_PKG
                putExtra(EXTRA_PACKAGE, ctx.packageName)
            })
        }
    }
}
