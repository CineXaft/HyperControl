package com.cinexaft.hypercontrol.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.DebugRoot
import com.cinexaft.hypercontrol.base.DebugRoot.Option
import com.cinexaft.hypercontrol.base.Entry.Targets.SECURITY
import com.cinexaft.hypercontrol.base.Entry.Targets.SETTINGS
import com.cinexaft.hypercontrol.base.PageBridge.Strings
import com.cinexaft.hypercontrol.base.WirelessPageHook
import java.lang.reflect.InvocationTargetException

internal object SystemDebugSettings {
    private const val TAG = "HyperControl.Debug"
    private const val DEVELOPMENT = "com.android.settings.development."
    private val broker = Uri.parse("content://com.cinexaft.hypercontrol.restart")
    private val installProvider = Uri.parse("content://${DebugRoot.INSTALL_AUTHORITY}")
    data class SwitchState(val canChange: Boolean, val available: Boolean, val checked: Boolean?)

    fun read(context: Context, option: Option): SwitchState {
        val allowed = canManageDebugging(context)
        if (option == Option.USB_INSTALL) return readInstallState(context, allowed)
        val available = true
        val checked = if (allowed && available) readSafely(option.id) {
            when (option) {
                Option.USB_DEBUGGING -> global(context, Settings.Global.ADB_ENABLED)
                Option.USB_INPUT -> readInput()
                Option.USB_INSTALL -> error("USB installation is read through its native broker")
            }
        } else null
        return SwitchState(allowed, available, checked)
    }

    fun canManageDebugging(context: Context): Boolean = readSafely("debugging policy") {
        val users = context.getSystemService(UserManager::class.java)
        users != null && users.isSystemUser && users.isAdminUser &&
            !users.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES)
    } == true

    /** Null means the broker reported success; always read the real state afterwards. */
    fun request(context: Context, option: Option, enabled: Boolean): String? {
        if (!canManageDebugging(context)) return Strings.get(context, R.string.hc_debug_restricted).toString()
        val extras = Bundle().apply { putBoolean(DebugRoot.ENABLED, enabled) }
        val result = context.contentResolver.call(broker, DebugRoot.METHOD, option.id, extras)
        if (result?.getInt("code", -1) == 0) return null
        return result?.getString("message") ?: Strings.get(context, R.string.hc_debug_root_failed).toString()
    }

    private fun global(context: Context, key: String, default: Boolean = false): Boolean? =
        when (Settings.Global.getString(context.contentResolver, key)) {
            null -> default
            "0" -> false
            "1" -> true
            else -> null
        }

    private fun readInput(): Boolean? = Class.forName("android.os.SystemProperties")
        .getMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
        .invoke(null, DebugRoot.INPUT_PROPERTY, false) as? Boolean

    private fun readInstallState(context: Context, allowed: Boolean): SwitchState {
        if (!allowed) return SwitchState(false, false, null)
        return readSafely("USB installation") {
            val info = context.packageManager.resolveContentProvider(DebugRoot.INSTALL_AUTHORITY, 0)
            if (info == null || info.packageName != SECURITY ||
                info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) {
                return@readSafely SwitchState(true, false, null)
            }
            val result = context.contentResolver.call(installProvider, DebugRoot.INSTALL_METHOD, "read", null)
            @Suppress("DEPRECATION")
            val available = result?.get("available") == true
            @Suppress("DEPRECATION")
            val checked = if (available) result?.get("checked") as? Boolean else null
            SwitchState(true, available, checked)
        } ?: SwitchState(true, false, null)
    }

    fun openWirelessPage(context: Context, title: String) = openNativePage(context, title,
        WirelessPageHook.ARGUMENT, listOf(DEVELOPMENT + "AdbWirelessDebuggingFragment", DEVELOPMENT + "WirelessDebuggingFragment"))

    fun openDefaultUsbPage(context: Context, title: String) = openNativePage(context, title,
        WirelessPageHook.USB_ARGUMENT, listOf(WirelessPageHook.USB_DESTINATION))

    private fun openNativePage(context: Context, title: String, marker: String, candidates: List<String>) {
        check(canManageDebugging(context)) { "Debugging is restricted for this user" }
        val arguments = Bundle().apply { putBoolean(marker, true) }
        val destination = candidates.firstOrNull { name ->
                try {
                    Class.forName(name, false, context.classLoader)
                    true
                } catch (_: ClassNotFoundException) {
                    false
                } catch (_: LinkageError) {
                    false
                }
            } ?: throw ActivityNotFoundException("Native debugging fragment not found")

        // Keep native page controls; only the module-origin route carries the scoped marker.
        try {
            val type = context.classLoader.loadClass("com.android.settings.core.SubSettingLauncher")
            val launcher = type.getConstructor(Context::class.java).newInstance(context)
            type.getMethod("setDestination", String::class.java).invoke(launcher, destination)
            type.getMethod("setArguments", Bundle::class.java).invoke(launcher, arguments)
            type.getMethod("setSourceMetricsCategory", Int::class.javaPrimitiveType).invoke(launcher, 0)
            type.getMethod("launch").invoke(launcher)
            return
        } catch (error: InvocationTargetException) {
            throw IllegalStateException("Settings could not launch the native debugging page", error.targetException)
        } catch (error: ReflectiveOperationException) {
            Log.w(TAG, "Settings launcher unavailable, using SubSettings", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "Incompatible Settings launcher, using SubSettings", error)
        }
        context.startActivity(Intent(Intent.ACTION_MAIN)
            .setClassName(SETTINGS, "$SETTINGS.SubSettings")
            .putExtra(":settings:show_fragment", destination)
            .putExtra(":settings:show_fragment_args", arguments)
            .putExtra(":settings:show_fragment_title", title)
            .putExtra(":settings:source_metrics", 0))
    }

    private inline fun <T> readSafely(name: String, read: () -> T): T? = try {
        read()
    } catch (error: Exception) {
        Log.w(TAG, "Cannot read $name", error)
        null
    } catch (error: LinkageError) {
        Log.w(TAG, "Incompatible debug setting: $name", error)
        null
    }
}
