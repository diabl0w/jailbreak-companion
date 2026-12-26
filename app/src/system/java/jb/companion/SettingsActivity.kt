package jb.companion

import android.app.Activity
import android.os.Bundle
import android.view.MenuItem

@Suppress("DEPRECATION")
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        fragmentManager.beginTransaction()
            .replace(R.id.settingsContainer, SettingsFragment())
            .commit()

        findViewById<android.widget.Button>(R.id.uninstall).setOnClickListener {
            // Uninstall is PMS-internals reflection; run it in system_server.
            CompanionCommandReceiver.send(this, CompanionCommandReceiver.CMD_UNINSTALL)
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
