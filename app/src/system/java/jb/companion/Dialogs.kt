package jb.companion

import android.app.AlertDialog

/**
 * Shows a dialog from a screen running inside system_server.
 *
 * A Dialog builds its own PhoneWindow, separate from the hosting Activity's, with
 * mUseDecorContext = true. When its decor is generated, PhoneWindow.generateDecor ->
 * ContextImpl.initializeTheme hits a null mResources in system_server and throws, which
 * takes down the whole process and soft-reboots the device. Forcing mUseDecorContext =
 * false on the dialog's window before show() generates the decor avoids that — the same
 * fix the activities apply to their own window, which does not reach a dialog's window.
 */
fun AlertDialog.Builder.showInSystem(): AlertDialog {
    val dialog = create()
    dialog.window?.let { window ->
        window.javaClass.getDeclaredField("mUseDecorContext").apply { isAccessible = true }.setBoolean(window, false)
    }
    dialog.show()
    return dialog
}
