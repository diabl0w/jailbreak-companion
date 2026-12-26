package io.diabl0w.sysinsights

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * A single-screen live dashboard rendered programmatically (no XML/binding to break the build), styled with Material
 * dynamic colors. It observes [InsightsController] and redraws the cards whenever a new 2-second snapshot arrives.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var controller: InsightsController
    private lateinit var root: LinearLayout
    private lateinit var statusCard: MaterialCardView
    private lateinit var statusText: TextView
    private lateinit var cards: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)

        val pad = dp(16)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val header = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(4))
        }
        val subtitle = TextView(this).apply {
            text = "Live device state read through the JBCompanion broker — strictly read-only."
            textSize = 13f
            alpha = 0.7f
            setPadding(0, 0, 0, dp(12))
        }
        statusText = TextView(this).apply { textSize = 14f; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        statusCard = card().apply { addView(statusText) }
        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        root.addView(header)
        root.addView(subtitle)
        root.addView(statusCard)
        root.addView(cards)
        setContentView(ScrollView(this).apply { addView(root); isFillViewport = true })

        controller = InsightsController(applicationContext)
        controller.state.observe(this) { render(it) }
    }

    override fun onResume() { super.onResume(); controller.start() }

    private fun render(s: InsightsController.State) {
        statusText.text = when (s.phase) {
            InsightsController.Phase.CONNECTED -> "● Connected — service running as uid 1000 in system_server"
            InsightsController.Phase.COMPANION_MISSING -> "● JBCompanion is not installed on this device"
            InsightsController.Phase.ERROR -> "● Error: ${s.detail ?: "unknown"}"
            else -> "○ ${s.detail ?: s.phase.name.lowercase().replace('_', ' ')}"
        }
        if (s.phase != InsightsController.Phase.CONNECTED) return

        cards.removeAllViews()
        s.serverInfo?.let { cards.addView(kvCard("Identity", serverRows(json(it)))) }
        s.vitals?.let { v ->
            val o = json(v)
            cards.addView(kvCard("Memory", memRows(o)))
            cards.addView(kvCard("CPU", cpuRows(o)))
            cards.addView(kvCard("Battery", batteryRows(o.optJSONObject("battery"))))
            cards.addView(kvCard("Thermal", thermalRows(o)))
        }
        s.packages?.let { cards.addView(kvCard("Packages", packageRows(json(it)))) }
        s.processes?.let { cards.addView(processCard(json(it))) }
    }

    // ---- row builders -----------------------------------------------------
    private fun serverRows(o: JSONObject) = listOf(
        "UID" to o.optInt("uid").toString() + (if (o.optBoolean("isSystem")) "  (system)" else ""),
        "PID" to o.optInt("pid").toString(),
        "SELinux" to o.optString("selinux", "—"),
        "ABI" to o.optString("abi", "—"),
        "Uptime" to o.optDouble("uptimeSeconds", 0.0).let { secs -> formatDuration(secs.toLong()) },
        "Kernel" to o.optString("kernel", "—"),
    )

    private fun memRows(v: JSONObject): List<Pair<String, String>> {
        val m = v.optJSONObject("memoryKb") ?: return listOf("—" to "no data")
        fun mb(k: String) = m.optLong(k, -1).let { if (it < 0) "—" else "${(it / 1024)} MB" }
        val total = m.optLong("MemTotal", 0); val avail = m.optLong("MemAvailable", 0)
        val usedPct = if (total > 0) (((total - avail) * 100.0) / total).roundToInt() else 0
        return listOf(
            "Used" to "$usedPct%",
            "Total" to mb("MemTotal"),
            "Available" to mb("MemAvailable"),
            "Cached" to mb("Cached"),
            "Swap total" to mb("SwapTotal"),
            "Swap free" to mb("SwapFree"),
        )
    }

    private fun cpuRows(v: JSONObject): List<Pair<String, String>> {
        val rows = ArrayList<Pair<String, String>>()
        rows.add("Cores" to v.optInt("cpuCount").toString())
        v.optJSONArray("loadAvg")?.let { la ->
            rows.add("Load (1/5/15m)" to "${la.optString(0)} ${la.optString(1)} ${la.optString(2)}")
        }
        val cpus = v.optJSONArray("cpu")
        if (cpus != null) for (i in 0 until cpus.length()) {
            val c = cpus.optJSONObject(i) ?: continue
            val cur = c.optLong("curKhz", -1); val max = c.optLong("maxKhz", -1)
            val curM = if (cur < 0) "—" else "${cur / 1000} MHz"
            val maxM = if (max < 0) "" else " / ${max / 1000}"
            rows.add("cpu${c.optInt("core")}" to "$curM$maxM")
        }
        return rows
    }

    private fun batteryRows(b: JSONObject?): List<Pair<String, String>> {
        if (b == null) return listOf("—" to "no data")
        val rows = ArrayList<Pair<String, String>>()
        if (b.has("levelPct")) rows.add("Level" to "${b.optInt("levelPct")}%")
        if (b.has("status")) rows.add("Status" to b.optString("status"))
        if (b.has("tempCelsius")) rows.add("Temp" to "${b.optDouble("tempCelsius")} °C")
        if (b.has("voltageUv")) rows.add("Voltage" to "${(b.optLong("voltageUv") / 1000)} mV")
        if (b.has("currentNowUa")) rows.add("Current" to "${(b.optLong("currentNowUa") / 1000)} mA")
        if (b.has("cycleCount")) rows.add("Cycles" to b.optInt("cycleCount").toString())
        if (b.has("health")) rows.add("Health" to b.optString("health"))
        return if (rows.isEmpty()) listOf("—" to "no data") else rows
    }

    private fun thermalRows(v: JSONObject): List<Pair<String, String>> {
        val tz = v.optJSONArray("thermal") ?: return listOf("—" to "no data")
        val rows = ArrayList<Pair<String, String>>()
        for (i in 0 until tz.length()) {
            val z = tz.optJSONObject(i) ?: continue
            if (!z.has("celsius")) continue
            rows.add((z.optString("type").ifEmpty { z.optString("zone") }) to "${(z.optDouble("celsius") * 10).roundToInt() / 10.0} °C")
        }
        return if (rows.isEmpty()) listOf("—" to "no data") else rows
    }

    private fun packageRows(o: JSONObject) = listOf(
        "Installed" to o.optInt("total").toString(),
        "System" to o.optInt("system").toString(),
        "User" to o.optInt("user").toString(),
    )

    // ---- process card (its own layout) -----------------------------------
    private fun processCard(o: JSONObject): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        col.addView(TextView(this).apply {
            text = "Processes  (${o.optInt("shown")} of ${o.optInt("total")}, by memory)"
            setTypeface(typeface, android.graphics.Typeface.BOLD); textSize = 16f; setPadding(0, 0, 0, dp(8))
        })
        val list = o.optJSONArray("list")
        if (list != null) for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val rssMb = p.optLong("rssKb", 0) / 1024
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(3), 0, dp(3)) }
            row.addView(TextView(this).apply {
                text = "${p.optInt("pid")}"; textSize = 12f; alpha = 0.6f
                layoutParams = LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(this).apply {
                text = shortName(p.optString("name")); textSize = 13f; maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = "u${p.optInt("uid", -1)}"; textSize = 11f; alpha = 0.6f; gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(this).apply {
                text = "${rssMb}MB"; textSize = 12f; gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            col.addView(row)
        }
        return card().apply { addView(col) }
    }

    // ---- helpers ----------------------------------------------------------
    private fun kvCard(title: String, rows: List<Pair<String, String>>): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        col.addView(TextView(this).apply {
            text = title; setTypeface(typeface, android.graphics.Typeface.BOLD); textSize = 16f; setPadding(0, 0, 0, dp(8))
        })
        for ((k, v) in rows) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(3), 0, dp(3)) }
            row.addView(TextView(this).apply {
                text = k; textSize = 13f; alpha = 0.7f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = v; textSize = 13f; gravity = Gravity.END
                setTypeface(android.graphics.Typeface.MONOSPACE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
            })
            col.addView(row)
        }
        return card().apply { addView(col) }
    }

    private fun card(): MaterialCardView = MaterialCardView(this).apply {
        radius = dp(16).toFloat()
        cardElevation = dp(1).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
    }

    private fun shortName(cmd: String): String {
        val first = cmd.split(" ").firstOrNull() ?: cmd
        return first.substringAfterLast('/').ifEmpty { first }.take(40)
    }

    private fun formatDuration(secs: Long): String {
        val d = secs / 86400; val h = (secs % 86400) / 3600; val m = (secs % 3600) / 60
        return buildString { if (d > 0) append("${d}d "); append("${h}h "); append("${m}m") }
    }

    private fun json(s: String): JSONObject = runCatching { JSONObject(s) }.getOrDefault(JSONObject())
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
