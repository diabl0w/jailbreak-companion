package io.diabl0w.sysinsights

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import jb.companion.ICompanionPermissionCallback
import jb.companion.ICompanionServiceConnection
import jb.companion.IJBCompanion

/**
 * Drives the whole client flow and exposes it as observable state:
 *   get broker -> checkPermission -> (requestPermission) -> addUserService -> onConnected -> poll.
 * All companion/service IPC happens off the main thread on a dedicated poller.
 */
class InsightsController(private val app: Context) {

    enum class Phase { IDLE, WAITING_BROKER, NEED_PERMISSION, REQUESTING, CONNECTING, CONNECTED, ERROR, COMPANION_MISSING }

    data class State(
        val phase: Phase,
        val detail: String? = null,
        val serverInfo: String? = null,
        val vitals: String? = null,
        val processes: String? = null,
        val packages: String? = null,
    )

    private val _state = MutableLiveData(State(Phase.IDLE))
    val state: LiveData<State> get() = _state

    @Volatile private var service: ISystemInsights? = null
    @Volatile private var requested = false
    private val worker = HandlerThread("insights-poller").apply { start() }
    private val handler = Handler(worker.looper)

    private val connection = object : ICompanionServiceConnection.Stub() {
        override fun connected(binder: IBinder?) {
            service = binder?.let { ISystemInsights.Stub.asInterface(it) }
            if (service != null) {
                post(Phase.CONNECTED)
                handler.post(pollTask)
            } else {
                post(Phase.ERROR, "service binder was null")
            }
        }
        override fun died() {
            service = null
            post(Phase.ERROR, "service died")
        }
    }

    private val permCallback = object : ICompanionPermissionCallback.Stub() {
        override fun onResult(requestCode: Int, granted: Boolean) {
            if (granted) addUserService() else post(Phase.NEED_PERMISSION, "permission denied")
        }
    }

    /** Entry point. Idempotent; safe to call from onResume. */
    fun start() {
        if (service?.asBinder()?.isBinderAlive == true) { handler.post(pollTask); return }
        if (!companionInstalled()) { post(Phase.COMPANION_MISSING); return }
        post(Phase.WAITING_BROKER, "waiting for companion to push its binder…")
        Jbc.get(app) { api -> onBroker(api) }
    }

    private fun onBroker(api: IJBCompanion) = handler.post {
        runCatching {
            if (api.checkPermission() == 0) {
                addUserService()
            } else {
                post(Phase.REQUESTING, "asking the companion for permission…")
                api.requestPermission(permCallback, REQ_CODE)
            }
        }.onFailure { post(Phase.ERROR, it.message ?: it.javaClass.simpleName) }
    }

    private fun addUserService() = handler.post {
        val api = currentBroker() ?: return@handler post(Phase.ERROR, "broker gone")
        post(Phase.CONNECTING, "loading the service into system_server…")
        runCatching {
            api.addUserService(connection, Bundle().apply {
                putParcelable(ARG_COMPONENT, ComponentName(app, SystemInsightsService::class.java))
                putInt(ARG_VERSION, 1)
                putBoolean(ARG_DAEMON, false)
            })
        }.onFailure { post(Phase.ERROR, it.message ?: it.javaClass.simpleName) }
    }

    private val pollTask = object : Runnable {
        override fun run() {
            val svc = service
            if (svc == null || svc.asBinder()?.isBinderAlive != true) { start(); return }
            runCatching {
                val cur = _state.value
                _state.postValue(
                    (cur ?: State(Phase.CONNECTED)).copy(
                        phase = Phase.CONNECTED,
                        detail = null,
                        serverInfo = svc.serverInfo(),
                        vitals = svc.vitals(),
                        processes = svc.processes(40, SystemInsightsService.SORT_RSS),
                        packages = svc.packages(),
                    )
                )
            }.onFailure {
                Log.w(TAG, "poll failed", it)
                service = null
                post(Phase.ERROR, it.message ?: it.javaClass.simpleName)
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        val svc = service ?: return
        currentBroker()?.let { api ->
            runCatching {
                api.removeUserService(connection, Bundle().apply {
                    putParcelable(ARG_COMPONENT, ComponentName(app, SystemInsightsService::class.java))
                })
            }
        }
    }

    private fun currentBroker(): IJBCompanion? {
        var api: IJBCompanion? = null
        if (Jbc.isConnected()) Jbc.get(app) { api = it }
        return api
    }

    private fun companionInstalled(): Boolean = runCatching {
        app.packageManager.getPackageInfo(Jbc.COMPANION_PKG, 0); true
    }.getOrDefault(false)

    private fun post(phase: Phase, detail: String? = null) {
        val cur = _state.value ?: State(phase)
        _state.postValue(cur.copy(phase = phase, detail = detail))
    }

    companion object {
        private const val TAG = "SystemInsights"
        private const val REQ_CODE = 1001
        private const val POLL_MS = 2000L
        private const val ARG_COMPONENT = "jbcompanion:component"
        private const val ARG_VERSION = "jbcompanion:version-code"
        private const val ARG_DAEMON = "jbcompanion:daemon"
    }
}
