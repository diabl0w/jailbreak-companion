package jb.companion;

/** How the client hears the result of a permission prompt. */
interface ICompanionPermissionCallback {
    oneway void onResult(int requestCode, boolean granted);
}
