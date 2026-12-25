# payload.cpp looks up this class and its main() by name via DexClassLoader/JNI
-keep class jb.companion.EvilPMS {
    public static void main(java.lang.String[]);
}

# JBCompanionService is created from the manifest; CompanionBroker is published in ServiceManager; AIDL binders must survive R8.
-keep class jb.companion.JBCompanionService { *; }
-keep class jb.companion.CompanionBroker { *; }
-keep class jb.companion.IJBCompanion { *; }
-keep class jb.companion.IJBCompanion$* { *; }
-keep class jb.companion.ICompanionServiceConnection { *; }
-keep class jb.companion.ICompanionServiceConnection$* { *; }
-keep class jb.companion.ICompanionPermissionCallback { *; }
-keep class jb.companion.ICompanionPermissionCallback$* { *; }
