package jb.companion

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.util.Log

/** The allow/deny prompt for an app that wants to run its own code as the system user. Runs in system_server. */
class PermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // same system_server PhoneWindow fix as MainActivity — required for every Activity in this process
        runCatching {
            val window = Activity::class.java.getMethod("getWindow").invoke(this)
            window.javaClass.getDeclaredField("mUseDecorContext").apply { isAccessible = true }.setBoolean(window, false)
        }
        super.onCreate(savedInstanceState)
        // This runs in system_server: never let anything here escape and take the process down.
        try {
            CompanionPermissions.init(applicationContext)
            val pkg = intent.getStringExtra(EXTRA_PACKAGE)
            val label = intent.getStringExtra(EXTRA_LABEL) ?: pkg
            if (pkg == null) { finish(); return }

            AlertDialog.Builder(this)
                .setTitle("Allow system access?")
                .setMessage("$label wants to run its own code as the system user through JBCompanion. " +
                    "Its code runs inside a core system process, so a serious bug or crash in it can restart your device. " +
                    "Only allow apps you fully trust. You can revoke this any time in JBCompanion.")
                .setPositiveButton("Allow") { _, _ -> decide(pkg, true) }
                .setNegativeButton("Deny") { _, _ -> decide(pkg, false) }
                .setOnCancelListener { decide(pkg, false) }
                .showInSystem()
        } catch (e: Throwable) {
            Log.e(TAG, "permission prompt failed", e)
            runCatching { finish() }
        }
    }

    private fun decide(pkg: String, granted: Boolean) {
        runCatching { CompanionPermissions.resolve(pkg, granted) }
        runCatching { finish() }
    }

    companion object {
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_LABEL = "label"
    }
}
