package jb.companion

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import android.preference.Preference
import android.preference.PreferenceCategory
import android.preference.PreferenceFragment
import android.preference.SwitchPreference

@Suppress("DEPRECATION")
class SettingsFragment : PreferenceFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.preferences)

        val ctx = activity
        val bootReceiver = ComponentName(ctx, DmcBootReceiver::class.java)
        val bootPref = findPreference("dmc_boot") as SwitchPreference
        bootPref.isPersistent = false
        val state = ctx.packageManager.getComponentEnabledSetting(bootReceiver)
        bootPref.isChecked = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        bootPref.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, value ->
            ctx.packageManager.setComponentEnabledSetting(
                bootReceiver,
                if (value as Boolean) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
            true
        }

        addAuthorizedApps(ctx)
    }

    /**
     * The apps that may run their own code as the system user, each with a switch. The grants live in /data/system,
     * which this UI process can't read, so we ask system_server for the list and populate when it replies.
     */
    private fun addAuthorizedApps(ctx: android.content.Context) {
        val category = PreferenceCategory(ctx).apply { title = "Authorized apps" }
        preferenceScreen.addPreference(category)
        val loading = Preference(ctx).apply { title = "Loading…"; isSelectable = false }
        category.addPreference(loading)

        CompanionCommandReceiver.query(ctx, CompanionCommandReceiver.CMD_LIST_GRANTS) { b ->
            category.removePreference(loading)
            val pkgs = b.getStringArray(CompanionCommandReceiver.RES_PKGS) ?: emptyArray()
            val granted = b.getBooleanArray(CompanionCommandReceiver.RES_GRANTED) ?: BooleanArray(0)
            val labels = b.getStringArray(CompanionCommandReceiver.RES_LABELS) ?: emptyArray()
            if (pkgs.isEmpty()) {
                category.addPreference(Preference(ctx).apply {
                    title = "No apps yet"
                    summary = "Apps that ask to run their own code as the system user will appear here."
                    isSelectable = false
                })
                return@query
            }
            for (i in pkgs.indices) {
                val pkg = pkgs[i]
                category.addPreference(SwitchPreference(ctx).apply {
                    title = labels.getOrNull(i) ?: pkg
                    summary = pkg
                    isPersistent = false
                    isChecked = granted.getOrElse(i) { false }
                    onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, value ->
                        // The decision must be written and the broker's callbacks fired in system_server.
                        CompanionCommandReceiver.send(ctx, CompanionCommandReceiver.CMD_RESOLVE) {
                            putExtra(CompanionCommandReceiver.EXTRA_PACKAGE, pkg)
                            putExtra(CompanionCommandReceiver.EXTRA_GRANTED, value as Boolean)
                        }
                        true
                    }
                })
            }
        }
    }
}
