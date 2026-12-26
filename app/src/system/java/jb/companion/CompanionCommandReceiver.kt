package jb.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * Runs privileged work that only system_server can do, on behalf of the UI, which runs in the app's own process and
 * can't do it there (PMS-internals reflection, /data/system writes and the broker's permission callbacks, the Samsung
 * VaultKeeper reflection). The UI sends an explicit, in-package broadcast; this receiver is hosted in system_server
 * (android:process="system"). Not exported, so only our own uid reaches it.
 *
 * Two shapes:
 *  - fire-and-forget commands ([send]) for actions that return nothing: [CMD_RESOLVE], [CMD_UNINSTALL].
 *  - queries ([query]) for actions that must return data to the app process: [CMD_DUMP], [CMD_DMC_READ],
 *    [CMD_DMC_FIX]. These go out as an ordered broadcast and we hand the result back in the broadcast's result extras.
 */
class CompanionCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            when (intent.getStringExtra(EXTRA_COMMAND)) {
                CMD_RESOLVE -> {
                    val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
                    CompanionPermissions.init(context.applicationContext)
                    CompanionPermissions.resolve(pkg, intent.getBooleanExtra(EXTRA_GRANTED, false))
                }
                CMD_UNINSTALL -> EvilPMS().uninstall(context)
                CMD_DUMP -> reply(Bundle().apply { putString(RES_TEXT, buildDump()) })
                CMD_DMC_READ -> reply(dmcBundle())
                CMD_DMC_FIX -> { runCatching { DmcVault.writeAtFlag() }; reply(dmcBundle()) }
                CMD_LIST_GRANTS -> reply(grantsBundle(context))
                else -> {}
            }
        } catch (t: Throwable) {
            Log.e(TAG, "command failed", t)
            reply(Bundle().apply { putString(RES_TEXT, "failed: ${t.javaClass.simpleName}: ${t.message}") })
        }
    }

    /** Hands a result back to the app process; only meaningful for an ordered (query) broadcast. */
    private fun reply(extras: Bundle) {
        if (isOrderedBroadcast) runCatching { setResultExtras(extras) }
    }

    private fun buildDump(): String {
        val sb = StringBuilder()
        runCatching { sb.appendLine(Runtime.getRuntime().exec("id").inputStream.bufferedReader().readText().trim()) }
        EvilPMS().dumpSharedUID { sb.appendLine(it) }
        return sb.toString().trim()
    }

    /** The authorized-apps list (package, granted, label), read from /data/system here where the app process can't. */
    private fun grantsBundle(context: Context): Bundle {
        CompanionPermissions.init(context.applicationContext)
        val entries = CompanionPermissions.decisions().toList()
            .map { Triple(it.first, it.second, CompanionPermissions.label(it.first)) }
            .sortedBy { it.third.lowercase() }
        return Bundle().apply {
            putStringArray(RES_PKGS, entries.map { it.first }.toTypedArray())
            putBooleanArray(RES_GRANTED, entries.map { it.second }.toBooleanArray())
            putStringArray(RES_LABELS, entries.map { it.third }.toTypedArray())
        }
    }

    private fun dmcBundle(): Bundle {
        val r = DmcVault.read()
        return Bundle().apply {
            putString(RES_DMC_STATUS, formatDmc(r))
            putBoolean(RES_DMC_NEEDS_FIX, r is DmcResult.Available && r.lock == 1 && r.maint == 0 && r.at == 0)
        }
    }

    private fun formatDmc(r: DmcResult): String = when (r) {
        is DmcResult.Available -> {
            val lockText = if (r.lock == 1) "Enabled" else "Disabled"
            val maintText = if (r.maint == 1) "Enabled" else "Disabled"
            val atText = if (r.at == 1) "Enabled" else "Disabled"
            val policy = if (r.lock == 1 && r.maint == 0 && r.at == 0) "❌ Download Mode Blocked"
            else "✅ Download Mode Allowed"
            "Screen lock: $lockText\nMaintenance Mode: $maintText\nAT+SUDDLMOD: $atText\n$policy"
        }
        is DmcResult.Unsupported -> r.detail
    }

    companion object {
        const val EXTRA_COMMAND = "jbcompanion:command"
        const val EXTRA_PACKAGE = "jbcompanion:package"
        const val EXTRA_GRANTED = "jbcompanion:granted"

        const val CMD_RESOLVE = "resolve"
        const val CMD_UNINSTALL = "uninstall"
        const val CMD_DUMP = "dump"
        const val CMD_DMC_READ = "dmc-read"
        const val CMD_DMC_FIX = "dmc-fix"
        const val CMD_LIST_GRANTS = "list-grants"

        const val RES_TEXT = "jbcompanion:result-text"
        const val RES_DMC_STATUS = "jbcompanion:dmc-status"
        const val RES_DMC_NEEDS_FIX = "jbcompanion:dmc-needsfix"
        const val RES_PKGS = "jbcompanion:pkgs"
        const val RES_GRANTED = "jbcompanion:granted-arr"
        const val RES_LABELS = "jbcompanion:labels"

        private const val CLASS = "jb.companion.CompanionCommandReceiver"

        private fun intent(context: Context, command: String) =
            Intent().setClassName(context.packageName, CLASS).putExtra(EXTRA_COMMAND, command)

        /** Fire-and-forget command run in system_server. [extras] fills in the payload. */
        fun send(context: Context, command: String, extras: Intent.() -> Unit = {}) {
            runCatching { context.sendBroadcast(intent(context, command).apply(extras)) }
        }

        /** Query run in system_server; [onResult] is called on the main thread with the returned extras (empty on failure). */
        fun query(context: Context, command: String, onResult: (Bundle) -> Unit) {
            runCatching {
                context.sendOrderedBroadcast(
                    intent(context, command), null,
                    object : BroadcastReceiver() {
                        override fun onReceive(c: Context, i: Intent) { onResult(getResultExtras(true) ?: Bundle()) }
                    },
                    null, 0, null, null
                )
            }
        }
    }
}
