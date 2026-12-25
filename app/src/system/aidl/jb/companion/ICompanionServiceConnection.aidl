package jb.companion;

/** How a client hears that its user service is ready, the same shape as Shizuku's. */
interface ICompanionServiceConnection {
    /** Hands the client the binder of its own service, now running as the system user. */
    oneway void connected(IBinder service);
    /** The service's process or instance has gone. */
    oneway void died();
}
