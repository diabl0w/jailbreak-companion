package jb.companion

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import dalvik.system.PathClassLoader

/**
 * A thin front for [CompanionBroker]. A shared-android.uid.system package can't be bound by a normal app, so the broker
 * reaches clients by pushing its binder into their providers (see [CompanionBroker.pushToClients]); this service only
 * provides a bind fallback for a privileged caller and another point at which to hand the broker out.
 */
class JBCompanionService : Service() {
    override fun onCreate() {
        super.onCreate()
        CompanionBroker.register(this)
    }

    override fun onBind(intent: Intent): IBinder = CompanionBroker
}

/**
 * Loads a client's service class in this process and keeps track of what's running. Running the client's own code as
 * the system user is the whole point; the per-app permission is checked before we ever get here.
 */
object UserServices {
    const val ARG_COMPONENT = "jbcompanion:component"

    private data class Key(val uid: Int, val component: ComponentName)
    private val running = HashMap<Key, Any>()

    @Synchronized
    fun load(context: Context, uid: Int, component: ComponentName, args: Bundle): IBinder {
        val key = Key(uid, component)
        (running[key] as? IBinder)?.takeIf { it.isBinderAlive }?.let { return it }

        val info = context.packageManager.getApplicationInfo(component.packageName, 0)
        // The client's classes and its native libraries, with the boot (framework) class loader as parent — NOT ours.
        // We run in system_server, so our own class loader carries JBCompanion's R8-minified Kotlin/AndroidX; with
        // parent-first delegation the client's classes would resolve those shared types against our stripped copies and
        // fail to verify (VerifyError). The boot class loader has only android.*/java.*, so every dependency the client
        // references resolves from the client's own APK.
        val loader = PathClassLoader(info.sourceDir, info.nativeLibraryDir, Context::class.java.classLoader)
        val clazz = Class.forName(component.className, true, loader)

        // Shizuku's convention: a (Context) constructor if there is one, else a no-arg constructor.
        val clientContext = context.createPackageContext(component.packageName, Context.CONTEXT_IGNORE_SECURITY)
        val instance = runCatching { clazz.getConstructor(Context::class.java).newInstance(clientContext) }
            .getOrElse { clazz.getConstructor().newInstance() }

        val service = instance as? IBinder
            ?: throw IllegalStateException("${component.className} is not a Binder")
        running[key] = service
        return service
    }

    @Synchronized
    fun remove(uid: Int, component: ComponentName) {
        val instance = running.remove(Key(uid, component)) ?: return
        // Shizuku calls destroy() on the service when it's removed; mirror that if the class offers it.
        runCatching { instance.javaClass.getMethod("destroy").invoke(instance) }
    }
}
