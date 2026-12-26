package jb.companion;

import jb.companion.ICompanionServiceConnection;
import jb.companion.ICompanionPermissionCallback;

/**
 * JBCompanion's API, modeled on Shizuku's. A client ships its own service class; JBCompanion loads and runs it as the
 * system user and hands back its binder, so the client runs its own code with system privileges. Any app may ask, but
 * a service is started only for apps the user has allowed, decided per app in a prompt and remembered until revoked.
 */
interface IJBCompanion {
    /** 0 if the caller is allowed (PackageManager.PERMISSION_GRANTED), -1 if not. */
    int checkPermission() = 1;

    /** Shows the user an allow/deny prompt for the caller, unless already decided, and reports back on [callback]. */
    void requestPermission(in ICompanionPermissionCallback callback, int requestCode) = 2;

    /**
     * Loads and runs the caller's service as the system user and returns its binder on [conn]. [args] carries
     * "jbcompanion:component" (the ComponentName of the class to run), "jbcompanion:version-code" (int) and
     * "jbcompanion:daemon" (boolean). Throws if the caller isn't allowed.
     */
    void addUserService(in ICompanionServiceConnection conn, in Bundle args) = 3;

    /** Stops a service started with [addUserService] and drops it. */
    void removeUserService(in ICompanionServiceConnection conn, in Bundle args) = 4;
}
