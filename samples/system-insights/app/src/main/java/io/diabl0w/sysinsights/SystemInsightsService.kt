package io.diabl0w.sysinsights

import android.content.Context
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The privileged half of the demo. The companion instantiates this class with a (Context) and runs it as the
 * system user (uid 1000) inside system_server, handing the client a binder to it.
 *
 * It runs in the most sensitive process on the device, so everything here is deliberately conservative:
 *  - strictly READ-ONLY. It opens /proc and /sys nodes and asks PackageManager; it never writes, kills, grants,
 *    remounts, or changes a single piece of system state.
 *  - pure JDK + android.* only (no AndroidX, no Kotlin coroutines, no extra threads) so nothing collides with the
 *    companion's minified classes across the boot-classloader boundary, and nothing spins up work inside system_server.
 *  - every read is wrapped; a missing node yields a null field, never a thrown exception that would cross into
 *    system_server.
 * Results are returned as JSON strings — no custom Parcelables to marshal.
 */
class SystemInsightsService(private val context: Context) : ISystemInsights.Stub() {

    // ---- who we are -------------------------------------------------------
    override fun serverInfo(): String = json {
        put("uid", Process.myUid())
        put("pid", Process.myPid())
        put("isSystem", Process.myUid() == 1000)
        put("selinux", readLine("/proc/self/attr/current")?.trim())
        put("processName", readLine("/proc/self/cmdline")?.trim { it <= ' ' || it == '\u0000' })
        put("kernel", readLine("/proc/version")?.trim())
        put("abi", android.os.Build.SUPPORTED_ABIS?.firstOrNull())
        put("fingerprint", android.os.Build.FINGERPRINT)
        readFile("/proc/uptime")?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull()?.let { put("uptimeSeconds", it) }
    }

    // ---- live vitals ------------------------------------------------------
    override fun vitals(): String = json {
        // memory
        val mem = JSONObject()
        parseKeyKb("/proc/meminfo").let { m ->
            for (k in listOf("MemTotal", "MemFree", "MemAvailable", "Buffers", "Cached", "SwapTotal", "SwapFree")) {
                m[k]?.let { mem.put(k, it) }
            }
        }
        put("memoryKb", mem)

        // load average + task counts
        readFile("/proc/loadavg")?.trim()?.split(" ")?.let { la ->
            if (la.size >= 3) put("loadAvg", JSONArray(listOf(la[0], la[1], la[2])))
            la.getOrNull(3)?.let { put("tasks", it) }
        }

        // cpu
        val cpus = JSONArray()
        var core = 0
        while (true) {
            val base = "/sys/devices/system/cpu/cpu$core/cpufreq"
            if (!File("/sys/devices/system/cpu/cpu$core").exists()) break
            val cur = readLong("$base/scaling_cur_freq")
            val max = readLong("$base/cpuinfo_max_freq")
            val min = readLong("$base/cpuinfo_min_freq")
            val gov = readLine("$base/scaling_governor")?.trim()
            cpus.put(JSONObject().apply {
                put("core", core)
                cur?.let { put("curKhz", it) }
                max?.let { put("maxKhz", it) }
                min?.let { put("minKhz", it) }
                gov?.let { put("governor", it) }
            })
            core++
            if (core > 64) break
        }
        put("cpu", cpus)
        put("cpuCount", Runtime.getRuntime().availableProcessors())

        // battery (framework first, sysfs as backup)
        put("battery", battery())

        // thermal zones
        val zones = JSONArray()
        val tzRoot = File("/sys/class/thermal")
        tzRoot.listFiles { f -> f.name.startsWith("thermal_zone") }?.sortedBy { it.name }?.forEach { tz ->
            val type = readLine("${tz.path}/type")?.trim()
            val milli = readLong("${tz.path}/temp")
            if (type != null || milli != null) {
                zones.put(JSONObject().apply {
                    put("zone", tz.name)
                    type?.let { put("type", it) }
                    milli?.let { put("celsius", it / 1000.0) }
                })
            }
        }
        put("thermal", zones)
    }

    private fun battery(): JSONObject = JSONObject().apply {
        runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
            bm?.let {
                put("levelPct", it.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY))
                put("currentNowUa", it.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                put("chargeCounterUah", it.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
            }
        }
        // sysfs extras a normal app can't rely on
        val ps = "/sys/class/power_supply/battery"
        readLong("$ps/temp")?.let { put("tempCelsius", it / 10.0) }
        readLong("$ps/voltage_now")?.let { put("voltageUv", it) }
        readLine("$ps/status")?.trim()?.let { put("status", it) }
        readLine("$ps/health")?.trim()?.let { put("health", it) }
        readLong("$ps/cycle_count")?.let { put("cycleCount", it) }
    }

    // ---- the full process table ------------------------------------------
    // A normal app on modern Android sees only its own /proc entry (hidepid). As uid 1000 in system_server we see
    // every process — the clearest demonstration of the privilege the broker grants.
    override fun processes(limit: Int, sortBy: Int): String {
        val list = ArrayList<JSONObject>()
        val procRoot = File("/proc")
        val clkTck = 100L // USER_HZ on Android arm64
        procRoot.listFiles { f -> f.isDirectory && f.name.all { c -> c.isDigit() } }?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = readFile("${dir.path}/stat") ?: return@forEach
            runCatching {
                // comm may contain spaces/parens: slice between the first '(' and the last ')'
                val open = stat.indexOf('(')
                val close = stat.lastIndexOf(')')
                if (open < 0 || close < 0 || close < open) return@runCatching
                val comm = stat.substring(open + 1, close)
                val rest = stat.substring(close + 2).trim().split(Regex("\\s+"))
                // fields after comm are 0-indexed from 'state'; utime=11, stime=12, starttime=19 (0-based in 'rest')
                val state = rest.getOrNull(0)
                val ppid = rest.getOrNull(1)?.toIntOrNull()
                val utime = rest.getOrNull(11)?.toLongOrNull() ?: 0
                val stime = rest.getOrNull(12)?.toLongOrNull() ?: 0
                val starttime = rest.getOrNull(19)?.toLongOrNull()
                val rssPages = rest.getOrNull(21)?.toLongOrNull() ?: 0

                val status = parseKeyRaw("${dir.path}/status")
                val uid = status["Uid"]?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
                val vmRssKb = status["VmRSS"]?.trim()?.removeSuffix(" kB")?.trim()?.toLongOrNull()
                val threads = status["Threads"]?.trim()?.toIntOrNull()
                val cmdline = readFile("${dir.path}/cmdline")
                    ?.replace('\u0000', ' ')?.trim()?.takeIf { it.isNotEmpty() }
                val oom = readLine("${dir.path}/oom_score_adj")?.trim()?.toIntOrNull()

                list.add(JSONObject().apply {
                    put("pid", pid)
                    ppid?.let { put("ppid", it) }
                    put("name", cmdline ?: comm)
                    put("comm", comm)
                    state?.let { put("state", it) }
                    uid?.let { put("uid", it) }
                    put("cpuSeconds", (utime + stime).toDouble() / clkTck)
                    put("rssKb", if (vmRssKb != null) vmRssKb else rssPages * 4)
                    threads?.let { put("threads", it) }
                    oom?.let { put("oomScoreAdj", it) }
                    starttime?.let { put("startTicks", it) }
                })
            }
        }

        val sorted = when (sortBy) {
            SORT_CPU -> list.sortedByDescending { it.optDouble("cpuSeconds", 0.0) }
            SORT_PID -> list.sortedByDescending { it.optInt("pid", 0) }
            else -> list.sortedByDescending { it.optLong("rssKb", 0) } // SORT_RSS (default)
        }
        val capped = if (limit in 1..sorted.size) sorted.subList(0, limit) else sorted
        val out = JSONArray()
        capped.forEach { out.put(it) }
        return JSONObject().apply {
            put("total", list.size)
            put("shown", capped.size)
            put("list", out)
        }.toString()
    }

    // ---- package census ---------------------------------------------------
    // From the system context the in-process PackageManager returns every package, with no QUERY_ALL_PACKAGES limit.
    override fun packages(): String = json {
        runCatching {
            val pm = context.packageManager
            val all = pm.getInstalledPackages(0)
            var system = 0
            var user = 0
            for (p in all) {
                val ai = p.applicationInfo ?: continue
                if ((ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) system++ else user++
            }
            put("total", all.size)
            put("system", system)
            put("user", user)
        }.onFailure { put("error", it.javaClass.simpleName) }
    }

    /** Called by the companion on teardown (Shizuku convention). Nothing to release — all reads are one-shot. */
    @Suppress("unused")
    fun destroy() { /* no-op */ }

    // ---- tiny read helpers (all null-safe) --------------------------------
    private fun readFile(path: String): String? =
        runCatching { File(path).takeIf { it.canRead() }?.readText() }.getOrNull()

    private fun readLine(path: String): String? =
        runCatching { File(path).takeIf { it.canRead() }?.bufferedReader()?.use { it.readLine() } }.getOrNull()

    private fun readLong(path: String): Long? = readLine(path)?.trim()?.toLongOrNull()

    /** Parse "Key: value" lines into a map of raw string values. */
    private fun parseKeyRaw(path: String): Map<String, String> {
        val out = HashMap<String, String>()
        readFile(path)?.lineSequence()?.forEach { line ->
            val i = line.indexOf(':')
            if (i > 0) out[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        return out
    }

    /** Parse "Key:   1234 kB" lines into Key -> kilobytes. */
    private fun parseKeyKb(path: String): Map<String, Long> {
        val out = HashMap<String, Long>()
        parseKeyRaw(path).forEach { (k, v) ->
            v.removeSuffix(" kB").trim().toLongOrNull()?.let { out[k] = it }
        }
        return out
    }

    private inline fun json(block: JSONObject.() -> Unit): String = JSONObject().apply(block).toString()

    companion object {
        const val SORT_RSS = 0
        const val SORT_CPU = 1
        const val SORT_PID = 2
    }
}
