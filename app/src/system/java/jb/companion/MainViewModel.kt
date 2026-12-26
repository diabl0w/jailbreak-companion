package jb.companion

import android.app.Application
import android.os.Bundle
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

class MainViewModel(application: Application) : BaseViewModel(application) {
    private val _dmcStatus = MutableLiveData<String>()
    val dmcStatus: LiveData<String> = _dmcStatus

    private val _dmcNeedsFix = MutableLiveData<Boolean>()
    val dmcNeedsFix: LiveData<Boolean> = _dmcNeedsFix

    init {
        refresh()
    }

    /** The status panel's data needs system_server (PMS + VaultKeeper reflection), so we ask for it there and show the reply. */
    private fun refresh() {
        val app = getApplication<Application>()
        CompanionCommandReceiver.query(app, CompanionCommandReceiver.CMD_DUMP) { b ->
            showOutput(b.getString(CompanionCommandReceiver.RES_TEXT).orEmpty())
        }
        CompanionCommandReceiver.query(app, CompanionCommandReceiver.CMD_DMC_READ) { applyDmc(it) }
    }

    fun fixDmc() {
        _dmcStatus.postValue("Applying fix...")
        CompanionCommandReceiver.query(getApplication<Application>(), CompanionCommandReceiver.CMD_DMC_FIX) { applyDmc(it) }
    }

    private fun applyDmc(b: Bundle) {
        _dmcStatus.postValue(b.getString(CompanionCommandReceiver.RES_DMC_STATUS).orEmpty())
        _dmcNeedsFix.postValue(b.getBoolean(CompanionCommandReceiver.RES_DMC_NEEDS_FIX))
    }
}
