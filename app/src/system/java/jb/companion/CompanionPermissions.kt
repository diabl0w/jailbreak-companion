package jb.companion

import android.content.Context
import android.content.Intent
import android.system.Os
import java.io.File
import java.util.Properties

/**
 * Which apps may run their own code as the system user. Any app can ask; the user decides per app (in [PermissionActivity], or by toggling it in
 * Settings), and the choice is kept until revoked. Lives in system_server alongside the service and the prompt.
 *
 * Decisions are stored in a file under /data/system, which we (the system user) own. SharedPreferences would write to
 * our app data dir, and SELinux stops system_server from writing app data dirs, so grants used to vanish on reboot.
 */
object CompanionPermissions {
    const val GRANTED = 0   // PackageManager.PERMISSION_GRANTED
    const val DENIED = -1   // PackageManager.PERMISSION_DENIED

    private val file = File("/data/system/jb.companion_shell_permissions.properties")
    private val lock = Any()
    private var loaded = false
    private val decisions = linkedMapOf<String, Boolean>()
    private val pending = HashMap<Int, MutableList<Pair<ICompanionPermissionCallback, Int>>>()

    private lateinit var app: Context

    fun init(context: Context) { app = context.applicationContext }

    private fun ensureLoaded() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            runCatching {
                if (file.exists()) {
                    val props = Properties()
                    file.inputStream().use { props.load(it) }
                    props.forEach { (k, v) -> decisions[k.toString()] = v.toString().toBoolean() }
                }
            }
        }
    }

    private fun save() {
        runCatching {
            val props = Properties()
            decisions.forEach { (k, v) -> props.setProperty(k, v.toString()) }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.outputStream().use { props.store(it, "JBCompanion shell permissions") }
            tmp.renameTo(file)
            Os.chmod(file.path, 0b110_000_000)  // 0600: only the system user reads it
        }
    }

    /** The caller's decision: true allowed, false denied, null not decided yet. */
    private fun decision(pkg: String): Boolean? { ensureLoaded(); return synchronized(lock) { decisions[pkg] } }

    private fun packagesOf(uid: Int): List<String> =
        runCatching { app.packageManager.getPackagesForUid(uid).orEmpty().toList() }.getOrDefault(emptyList())

    fun isGranted(uid: Int): Boolean = packagesOf(uid).any { decision(it) == true }

    /** Allowed, denied, or every package of the caller is still undecided. */
    fun check(uid: Int): Int {
        val d = packagesOf(uid).mapNotNull { decision(it) }
        return if (d.any { it }) GRANTED else DENIED
    }

    /** Asks, or answers at once if already decided. [onNeedsPrompt] is given the package and its label to show. */
    fun request(uid: Int, callback: ICompanionPermissionCallback, requestCode: Int, onNeedsPrompt: (String, String) -> Unit) {
        ensureLoaded()
        val pkgs = packagesOf(uid)
        val decided = pkgs.firstOrNull { decision(it) != null }
        if (decided != null) {
            callback.onResult(requestCode, decision(decided) == true)
            return
        }
        val pkg = pkgs.firstOrNull() ?: run { callback.onResult(requestCode, false); return }
        synchronized(pending) { pending.getOrPut(uid) { mutableListOf() }.add(callback to requestCode) }
        onNeedsPrompt(pkg, label(pkg))
    }

    /** Stores a decision and tells everyone who was waiting on it. Used by the prompt and by the Settings toggle. */
    fun resolve(pkg: String, granted: Boolean) {
        ensureLoaded()
        synchronized(lock) { decisions[pkg] = granted }
        save()
        val waiting = synchronized(pending) {
            val uids = pending.keys.filter { pkg in packagesOf(it) }
            uids.flatMap { pending.remove(it).orEmpty() }
        }
        waiting.forEach { (cb, code) -> runCatching { cb.onResult(code, granted) } }
    }

    /** Every app with a decision, package to whether it's allowed, for the Settings list. */
    fun decisions(): Map<String, Boolean> { ensureLoaded(); return synchronized(lock) { LinkedHashMap(decisions) } }

    fun label(pkg: String): String = runCatching {
        val pm = app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** Clears a decision, so the app is asked again next time. */
    fun revoke(pkg: String) { ensureLoaded(); synchronized(lock) { decisions.remove(pkg) }; save() }

    fun promptIntent(pkg: String, label: String) = Intent(app, PermissionActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(PermissionActivity.EXTRA_PACKAGE, pkg)
        .putExtra(PermissionActivity.EXTRA_LABEL, label)
}
