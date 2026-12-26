package jb.companion

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import android.view.Menu
import android.view.MenuItem
import jb.companion.databinding.ActivityMainBinding

class MainActivity : ComponentActivity() {
    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // This UI runs in the app's OWN process, never system_server (see AndroidManifest). The broker lives in
        // system_server, so we don't touch it here; we poke its receiver (which runs there) to re-register and
        // re-push its binder to client apps, the way opening JBCompanion always has.
        runCatching {
            sendBroadcast(Intent().setClassName(packageName, "$packageName.BrokerBootReceiver"))
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setTitle(R.string.activity_title)
        actionBar?.subtitle = "@diabl0w  github/xda"

        viewModel.output.observe(this) {
            binding.outputView.text = it
        }
        viewModel.dmcStatus.observe(this) {
            binding.bdStatusView.text = it
        }
        viewModel.dmcNeedsFix.observe(this) { needsFix ->
            binding.fixDmc.visibility = if (needsFix) View.VISIBLE else View.GONE
        }

        binding.fixDmc.setOnClickListener { viewModel.fixDmc() }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return try {
            when (item.itemId) {
                R.id.action_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                else -> return super.onOptionsItemSelected(item)
            }
            true
        } catch (e: Throwable) {
            android.util.Log.e(TAG, "menu action ${item.itemId} failed", e)
            runCatching {
                android.widget.Toast.makeText(this, "Couldn't open that: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
            true
        }
    }
}
