# The companion loads this service class by name via reflection + ClassLoader.
# Keep the service and its AIDL stubs so R8 can never rename/strip them.
-keep class io.diabl0w.sysinsights.SystemInsightsService { *; }
-keep class io.diabl0w.sysinsights.ISystemInsights** { *; }
-keep class jb.companion.** { *; }
