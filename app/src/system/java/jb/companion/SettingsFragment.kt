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

    /** The apps that may run their own code as the system user, each with a switch to allow or revoke it. */
    private fun addAuthorizedApps(ctx: android.content.Context) {
        CompanionPermissions.init(ctx.applicationContext)
        val category = PreferenceCategory(ctx).apply { title = "Authorized apps" }
        preferenceScreen.addPreference(category)

        val apps = CompanionPermissions.decisions().toList()
            .sortedBy { CompanionPermissions.label(it.first).lowercase() }
        if (apps.isEmpty()) {
            category.addPreference(Preference(ctx).apply {
                title = "No apps yet"
                summary = "Apps that ask to run their own code as the system user will appear here."
                isSelectable = false
            })
            return
        }
        for ((pkg, granted) in apps) {
            category.addPreference(SwitchPreference(ctx).apply {
                title = CompanionPermissions.label(pkg)
                summary = pkg
                isPersistent = false
                isChecked = granted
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
