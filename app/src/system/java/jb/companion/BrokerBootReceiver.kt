package jb.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Hands the broker to client apps after a reboot and whenever a client app is installed or updated, so a client gets
 * it without the user opening JBCompanion. Opening JBCompanion also pushes it (see [MainActivity]).
 */
class BrokerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CompanionBroker.register(context)
    }
}
