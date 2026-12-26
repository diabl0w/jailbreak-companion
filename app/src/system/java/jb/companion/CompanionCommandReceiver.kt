package jb.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Runs privileged commands that must execute in system_server on behalf of the UI, which now runs in the app's own
 * process and can't do them there. Each command either touches PMS internals via reflection or writes /data/system
 * and fires the permission callbacks the broker is holding — none of which the app process (system_app domain) can do.
 *
 * The UI sends an explicit, in-package broadcast (see [send]); this receiver is hosted in system_server
 * (android:process="system") and carries it out. Not exported, so only our own uid can reach it.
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
                else -> {}
            }
        } catch (t: Throwable) {
            Log.e(TAG, "command failed", t)
        }
    }

    companion object {
        const val EXTRA_COMMAND = "jbcompanion:command"
        const val EXTRA_PACKAGE = "jbcompanion:package"
        const val EXTRA_GRANTED = "jbcompanion:granted"
        const val CMD_RESOLVE = "resolve"
        const val CMD_UNINSTALL = "uninstall"

        private const val CLASS = "jb.companion.CompanionCommandReceiver"

        /** Run [command] in system_server. [extras] fills in the explicit broadcast's payload. */
        fun send(context: Context, command: String, extras: Intent.() -> Unit = {}) {
            runCatching {
                context.sendBroadcast(
                    Intent().setClassName(context.packageName, CLASS)
                        .putExtra(EXTRA_COMMAND, command)
                        .apply(extras)
                )
            }
        }
    }
}
