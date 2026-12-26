package jb.companion

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

abstract class BaseViewModel(application: Application) : AndroidViewModel(application) {
    private val sb = StringBuilder()
    private val _output = MutableLiveData<String>()
    val output: LiveData<String> = _output

    protected fun log(line: String) {
        Log.i(TAG, line)
        sb.appendLine(line)
        _output.postValue(sb.toString())
    }

    /** Replaces the whole output with [text] (used when the content arrives as one blob from system_server). */
    protected fun showOutput(text: String) {
        sb.setLength(0)
        sb.append(text)
        _output.postValue(sb.toString())
    }
}
