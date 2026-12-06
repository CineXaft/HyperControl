package com.cinexaft.hypercontrol.hook.securitycenter

import android.content.ContentProvider
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.Hooks
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.locks.ReentrantLock

/** Narrow, authenticated bridge to Security Center's own USB-install setter; no native bypass. */
internal object UsbInstallBroker {
    private const val TAG = "HyperControl.Debug"
    // Wire constants are deliberately duplicated by clients: their ClassLoaders are independent.
    private const val METHOD = "com.cinexaft.hypercontrol.USB_INSTALL"
    private const val STATUS_KEY = "hc_usb_install"
    private const val RESULT_CONFIRMED = "confirmed"
    private const val SECURITY = "com.miui.securitycenter"
    private const val SETTINGS = "com.android.settings"
    private const val PROVIDER = "com.miui.common.persistence.RemoteProvider"
    private const val KEY = "security_adb_install_enable"
    private const val PROPERTY = "persist.security.adbinstall"
    private val URI = Uri.parse("content://com.miui.securitycenter.remoteprovider")
    private val writeLock = ReentrantLock()
    private val resolutionLock = Any()
    private var installed = false
    // Accessed only under resolutionLock; neither a persistent cache nor an async publication.
    private var attempted = false
    private var target: NativeTarget? = null

    private data class NativeTarget(val factory: Method, val setter: Method, val getter: Method)

    @JvmStatic
    @Synchronized
    fun install(loader: ClassLoader) {
        if (installed) return
        val call = loader.loadClass(PROVIDER).getDeclaredMethod(
            "call", String::class.java, String::class.java, Bundle::class.java,
        )
        check(call.returnType == Bundle::class.java && !Modifier.isStatic(call.modifiers))
        installed = Hooks.install(call, { chain ->
            // Do not catch/replay a native call. Every unrelated method proceeds exactly once.
            if (chain.getArg(0) != METHOD) {
                chain.proceed()
            } else {
                try {
                    handle(chain.thisObject as ContentProvider, chain.getArg(1) as? String,
                        chain.getArg(2) as? Bundle, loader)
                } catch (error: Throwable) {
                    logFailure("custom provider call", error)
                    status("failed") // Never fall through to an unknown native command.
                }
            }
        }, TAG)
    }

    private fun handle(provider: ContentProvider, operation: String?, extras: Bundle?, loader: ClassLoader): Bundle {
        val context = provider.context ?: return reject("unavailable", "provider context missing")
        // Capture and authorize the real caller BEFORE clearing Binder identity.
        when (operation) {
            "read" -> {
                if (extras != null || !settingsCaller(provider, context)) {
                    return reject("failed", "read caller or arguments rejected")
                }
                return asSelf {
                    if (!allowedHost(context)) return@asSelf unavailable()
                    if (!selfIdentitySupported(context, loader)) return@asSelf unavailable()
                    if (resolve(context, loader) == null) return@asSelf unavailable()
                    // Availability/read never construct the native singleton or invoke its setter.
                    Bundle().apply {
                        putBoolean("available", true)
                        try {
                            readChecked(context)?.let { putBoolean("checked", it) }
                        } catch (error: Throwable) {
                            logFailure("state read", error)
                        }
                    }
                }
            }
            "write" -> {
                if (Binder.getCallingUid() != 0 || extras == null ||
                    extras.keySet() != setOf("enabled", "expiry")) {
                    return reject("failed", "write caller or argument keys rejected")
                }
                // getBoolean/getLong silently coerce invalid/missing types on some releases.
                @Suppress("DEPRECATION")
                val enabled = extras.get("enabled") as? Boolean
                    ?: return reject("failed", "enabled is not Boolean")
                @Suppress("DEPRECATION")
                val expiry = extras.get("expiry") as? Long
                    ?: return reject("failed", "expiry is not Long")
                if (!validExpiry(expiry)) return reject("expired", "write deadline rejected")
                if (!writeLock.tryLock()) return reject("busy", "write already running")
                try {
                    return asSelf { write(context, enabled, expiry, loader) }
                } finally {
                    writeLock.unlock()
                }
            }
            else -> return reject("failed", "unknown custom operation")
        }
    }

    private fun settingsCaller(provider: ContentProvider, context: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (provider.callingPackage != SETTINGS) return false
        val settings = context.packageManager.getApplicationInfo(SETTINGS, 0)
        return settings.uid == uid && settings.flags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    private fun allowedHost(context: Context): Boolean {
        val app = context.applicationInfo
        if (context.packageName != SECURITY || app.packageName != SECURITY ||
            app.uid != Process.myUid() || app.flags and ApplicationInfo.FLAG_SYSTEM == 0) {
            Log.w(TAG, "USB install host identity rejected")
            return false
        }
        val users = context.getSystemService(UserManager::class.java)
        val allowed = users != null && users.isSystemUser && users.isAdminUser &&
            !users.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES)
        if (!allowed) Log.w(TAG, "USB install owner/admin/debugging policy rejected")
        return allowed
    }

    /** Native RemoteProvider.h authenticates the caller PID, not merely its UID/package context. */
    private fun selfIdentitySupported(context: Context, loader: ClassLoader): Boolean {
        val manager = context.getSystemService("security") ?: return false
        val type = loader.loadClass("miui.security.SecurityManager")
        if (!type.isInstance(manager)) return false
        val lookup = type.getMethod("getPackageNameByPid", Int::class.javaPrimitiveType)
        if (lookup.returnType != String::class.java || Modifier.isStatic(lookup.modifiers)) return false
        val supported = lookup.invoke(manager, Process.myPid()) == SECURITY
        if (!supported) Log.w(TAG, "USB install native self-PID authorization unsupported")
        return supported
    }

    private fun write(context: Context, enabled: Boolean, expiry: Long, loader: ClassLoader): Bundle {
        if (!allowedHost(context)) return reject("unavailable", "write policy rejected")
        if (!validExpiry(expiry)) return reject("expired", "write expired before resolution")
        if (!selfIdentitySupported(context, loader)) return reject("unavailable", "native self identity unsupported")
        val native = resolve(context, loader) ?: return reject("unavailable", "native USB-install target unsupported")
        if (!validExpiry(expiry)) return reject("expired", "write expired during resolution")
        val owner = native.factory.invoke(null, context)
        if (!native.setter.declaringClass.isInstance(owner)) return reject("unavailable", "native factory shape changed")
        // Recheck immediately before the sole mutation, after any slow factory/IPC work.
        if (!allowedHost(context) || !selfIdentitySupported(context, loader)) {
            return reject("unavailable", "write authorization changed")
        }
        if (!validExpiry(expiry)) return reject("expired", "write expired before setter")
        native.setter.invoke(owner, enabled)
        // The native setter may swallow preference/property failures. Never trust its return or
        // the resolved getter (which can return early true on testing builds); read both real states.
        return if (readChecked(context, requireExplicitProperty = true) == enabled) status(RESULT_CONFIRMED)
        else reject("failed", "native preference/property verification did not confirm requested state")
    }

    private fun validExpiry(expiry: Long): Boolean {
        val now = SystemClock.elapsedRealtime() / 1000
        return expiry > now && expiry <= now + 10
    }

    /** Unknown/mismatching state stays unreadable; a completed write requires an explicit 0/1. */
    private fun readChecked(context: Context, requireExplicitProperty: Boolean = false): Boolean? {
        val request = Bundle().apply {
            putInt("type", 1)
            putString("key", KEY)
            putBoolean("default", false)
        }
        val result = context.contentResolver.call(URI, "callPreference", "GET", request)
        @Suppress("DEPRECATION")
        val preference = result?.get(KEY) as? Boolean
        if (preference == null) {
            Log.w(TAG, "USB install native preference GET missing Boolean")
            return null
        }
        val properties = Class.forName("android.os.SystemProperties")
        val raw = properties.getMethod("get", String::class.java, String::class.java)
            .invoke(null, PROPERTY, "") as? String
        val property = when (raw) {
            "0" -> false
            "1" -> true
            // An unset property is the native false default on a never-enabled device.
            // Accept it only for display; a write must create the exact requested 0/1.
            "" -> if (!requireExplicitProperty) false else return null
            else -> {
                Log.w(TAG, "USB install property is not an exact 0/1 value")
                return null
            }
        }
        if (preference != property) {
            Log.w(TAG, "USB install preference/property disagree")
            return null
        }
        return preference
    }

    private fun resolve(context: Context, loader: ClassLoader): NativeTarget? = synchronized(resolutionLock) {
        if (attempted) return@synchronized target
        // Custom external calls normally arrive on Binder threads. A local/UI call cannot scan.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.w(TAG, "USB install resolution refused on UI thread")
            return@synchronized null
        }
        attempted = true
        try {
            Entry.loadDexKitLibrary()
            target = DexKitBridge.create(context.applicationInfo.sourceDir).use { dex ->
                val anchored = dex.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().usingEqStrings(KEY, PROPERTY),
                )).map { it.getMethodInstance(loader) }.distinct()
                val setter = anchored.singleOrNull {
                    !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE &&
                        it.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType))
                } ?: return@use null
                val getter = anchored.singleOrNull {
                    it.declaringClass == setter.declaringClass && !Modifier.isStatic(it.modifiers) &&
                        it.returnType == Boolean::class.javaPrimitiveType && it.parameterCount == 0
                } ?: return@use null
                val owner = setter.declaringClass
                val factory = owner.declaredMethods.singleOrNull {
                    Modifier.isStatic(it.modifiers) && it.returnType == owner &&
                        it.parameterTypes.contentEquals(arrayOf(Context::class.java))
                } ?: return@use null
                NativeTarget(factory.apply { isAccessible = true }, setter.apply { isAccessible = true },
                    getter.apply { isAccessible = true })
            }
            if (target == null) Log.w(TAG, "USB install anchored native signatures missing or ambiguous")
            else Log.i(TAG, "USB install native setter/getter/factory uniquely resolved")
        } catch (error: Throwable) {
            logFailure("native resolution", error)
        }
        target
    }

    private inline fun <T> asSelf(action: () -> T): T {
        val identity = Binder.clearCallingIdentity()
        try {
            return action()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun unavailable() = Bundle().apply { putBoolean("available", false) }
    private fun status(value: String) = Bundle().apply { putString(STATUS_KEY, value) }
    private fun reject(value: String, reason: String): Bundle {
        Log.w(TAG, "USB install $reason")
        return status(value)
    }

    private fun logFailure(stage: String, error: Throwable) {
        val cause = if (error is InvocationTargetException) error.targetException ?: error else error
        // Exception messages/stack traces can carry caller/device/account data; log only the type.
        Log.w(TAG, "USB install $stage failed (${cause.javaClass.simpleName})")
    }
}
