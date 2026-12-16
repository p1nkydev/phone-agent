package dev.phoneagent.shellruntime

import android.content.AttributionSource
import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log

/**
 * Fixed app_process entrypoint. Never execute or expose arbitrary commands here.
 * The shell service is the existing UID-checked Phone Agent call service.
 *
 * The external provider handoff follows the architecture of Apache-2.0 Shizuku
 * ServiceStarter/UserService (see THIRD_PARTY.md); no Shizuku server is required.
 */
object ShellEntry {
    @JvmStatic fun main(args: Array<String>) {
        var stage = "validate"
        try {
            check(Process.myUid() == 2000)
            check(args.size == 1 && LaunchProtocol.nonce(args[0]))
            val nonce = args[0]
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            stage = "context"
            // In an app_process started by adbd this is the shell, not an app UID.
            val activityThread = Class.forName("android.app.ActivityThread")
            val thread = activityThread.getDeclaredMethod("systemMain").invoke(null)
            val system = activityThread.getDeclaredMethod("getSystemContext").invoke(thread) as Context
            val app = system.createPackageContext(LaunchProtocol.APP,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
            // As with Shizuku UserService, use the application context/class loader.
            stage = "service"
            val service = app.classLoader.loadClass(LaunchProtocol.APP + ".AgentCallService")
                .getConstructor(Context::class.java).newInstance(app) as IBinder
            stage = "handoff"
            val owner = publish(service, nonce)
            check(owner.isBinderAlive)
            // Retain the owner Binder and terminate when the companion process exits.
            // Existing AgentCallService.destroy() handles verified, owned-call cleanup.
            val death = IBinder.DeathRecipient {
                try {
                    service.javaClass.getMethod("destroy").invoke(service)
                } catch (_: Throwable) {
                    Process.killProcess(Process.myPid())
                }
            }
            owner.linkToDeath(death, 0)
            retainedOwner = owner
            stage = "running"
            Looper.loop()
        } catch (t: Throwable) {
            // Do not log the nonce, ADB key, raw commands, phone numbers or exception text.
            Log.e("PhoneAgentShell", "stage=$stage error=${t.javaClass.simpleName}")
        } finally {
            Process.killProcess(Process.myPid())
        }
    }

    @Volatile private var retainedOwner: IBinder? = null

    private fun publish(service: IBinder, nonce: String): IBinder {
        // app_process has no registered normal ApplicationThread. Acquire the
        // provider externally, as Shizuku's starter does, not via a normal app resolver.
        val am = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null)
        val api = Class.forName("android.app.IActivityManager")
        val token = Binder()
        val holder = api.getMethod("getContentProviderExternal", String::class.java,
            Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
            .invoke(am, LaunchProtocol.AUTHORITY, 0, token, LaunchProtocol.AUTHORITY)
            ?: error("Provider unavailable")
        try {
            val provider = holder.javaClass.getField("provider").get(holder)
            val icp = Class.forName("android.content.IContentProvider")
            val extras = Bundle().apply {
                putString(LaunchProtocol.NONCE, nonce)
                putBinder(LaunchProtocol.SERVICE, service)
            }
            val attribution = AttributionSource.Builder(2000).setPackageName("com.android.shell").build()
            val reply = icp.getMethod("call", AttributionSource::class.java,
                String::class.java, String::class.java, String::class.java, Bundle::class.java)
                .invoke(provider, attribution, LaunchProtocol.AUTHORITY, LaunchProtocol.HANDOFF, null, extras) as? Bundle
            return requireNotNull(reply?.getBinder(LaunchProtocol.OWNER))
        } finally {
            runCatching {
                api.getMethod("removeContentProviderExternal", String::class.java, IBinder::class.java)
                    .invoke(am, LaunchProtocol.AUTHORITY, token)
            }
        }
    }
}
