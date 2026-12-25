package jb.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * On-demand (re-)push path. A client that has no cached broker binder — typically because its process was reclaimed
 * and restarted between boots — fires an explicit [CompanionBroker.ACTION_REQUEST_BROKER] broadcast
 * (setPackage("jb.companion"), with its own package in [CompanionBroker.EXTRA_PACKAGE]); we push the broker straight
 * back into that client's provider. The client then receives it asynchronously and never does a synchronous bind.
 *
 * Runs inside system_server, so nothing here may throw past this method.
 */
class BrokerRequestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            CompanionBroker.register(context)   // ensures we're initialized, then pushes to everyone
            intent.getStringExtra(CompanionBroker.EXTRA_PACKAGE)?.let { CompanionBroker.pushToPackage(it) }
        } catch (e: Throwable) {
            Log.e(TAG, "broker request failed", e)
        }
    }
}
