package jb.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Hands the broker to client apps after a reboot and whenever a client app is installed or updated, so a client gets
 * it without the user opening JBCompanion. This receiver is hosted in system_server (android:process="system"), so it
 * is also how [MainActivity] — which now runs in the app's own process — asks the broker to re-push: it sends this
 * receiver an explicit broadcast rather than touching the broker across processes.
 */
class BrokerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CompanionBroker.register(context)
    }
}
