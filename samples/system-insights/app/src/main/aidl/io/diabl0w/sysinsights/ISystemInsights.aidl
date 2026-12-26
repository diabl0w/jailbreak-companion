package io.diabl0w.sysinsights;

/**
 * The client's own privileged service. JBCompanion loads this class and runs it as the system user
 * (uid 1000) inside system_server, then hands the client a binder to it. Every method here is a
 * strictly read-only query of device state — no writes, no process control, no privilege grants.
 * Data crosses the binder as JSON strings so there are no custom Parcelables to marshal across the
 * companion's boot-classloader boundary.
 */
interface ISystemInsights {
    /** Who we are: uid/pid/SELinux context/kernel/uptime — proves the code runs as system. */
    String serverInfo();
    /** Live vitals: memory, load, per-core CPU frequency, battery, thermal zones. */
    String vitals();
    /** The full process table (normal apps can't see this): JSON array, newest/heaviest first. */
    String processes(int limit, int sortBy);
    /** Package census via the in-process PackageManager: totals, system vs user. */
    String packages();
}
