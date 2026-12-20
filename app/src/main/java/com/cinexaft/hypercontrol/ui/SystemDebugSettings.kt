package com.cinexaft.hypercontrol.ui

import android.content.ActivityNotFoundException
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import com.android.settings.core.SubSettingLauncher
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.DebugRoot
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.WirelessPageHook
import com.cinexaft.hypercontrol.base.PageBridge
import android.net.Uri

internal object SystemDebugSettings {
    private const val TAG = "HyperControl.Debug"
    private const val DEVELOPMENT_PACKAGE = "com.android.settings.development."
    private const val PROVIDER_READY_DELAY_MILLIS = 100L
    private val restartProviderUri = Uri.parse("content://com.cinexaft.hypercontrol.restart")

    class SwitchState(val canChange: Boolean, val checked: Boolean?)

    fun read(context: Context): SwitchState {
        if (!canDbg(context)) return SwitchState(false, null)
        val checked = safelyRead(Settings.Global.ADB_ENABLED) {
            readSetting(context, Settings.Global.ADB_ENABLED)
        }
        return SwitchState(true, checked)
    }

    fun canDbg(context: Context): Boolean = safelyRead("debugging policy") {
        val userManager = context.getSystemService(UserManager::class.java)
        userManager != null && userManager.isSystemUser && userManager.isAdminUser
                && !userManager.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES)
    } == true

    fun request(context: Context, enabled: Boolean): String? {
        if (!canDbg(context)) {
            return PageBridge.Strings.get(context, R.string.hc_debug_restricted)
        }

        val arguments = Bundle().apply { putBoolean(DebugRoot.ENABLED, enabled) }
        return try {
            val client = acquireReadyProvider(context)
                ?: return PageBridge.Strings.get(context, R.string.hc_debug_service_unavailable)
            val reply = client.use {
                it.call(DebugRoot.METHOD, DebugRoot.USB, arguments)
            }
            @Suppress("DEPRECATION")
            val resultCode = reply?.get("code") as? Int
            when (resultCode) {
                null -> {
                    Log.w(TAG, "Missing or invalid debug service reply for USB debugging")
                    PageBridge.Strings.get(context, R.string.hc_debug_service_unavailable)
                }
                0 -> null
                else -> reply.getString("message")?.takeIf(String::isNotBlank)
                    ?: PageBridge.Strings.get(context, R.string.hc_debug_write_failed)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "Debug service denied USB debugging", error)
            PageBridge.Strings.get(context, R.string.hc_debug_service_denied)
        } catch (error: RemoteException) {
            Log.w(TAG, "Lost debug service reply for USB debugging", error)
            PageBridge.Strings.get(context, R.string.hc_debug_service_unavailable)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not receive debug service result for USB debugging", error)
            PageBridge.Strings.get(context, R.string.hc_debug_service_unavailable)
        }
    }

    private fun acquireReadyProvider(context: Context): ContentProviderClient? {
        repeat(2) { attempt ->
            val client = context.contentResolver.acquireContentProviderClient(restartProviderUri)
                ?: return null
            var ready = false
            try {
                client.getType(restartProviderUri)
                ready = true
                return client
            } catch (error: RemoteException) {
                Log.w(TAG, "Debug provider readiness check failed (attempt ${attempt + 1})", error)
            } finally {
                if (!ready) client.close()
            }
            if (attempt == 0) SystemClock.sleep(PROVIDER_READY_DELAY_MILLIS)
        }
        return null
    }

    private fun readSetting(context: Context, key: String): Boolean? =
        when (Settings.Global.getString(context.contentResolver, key)) {
            null, "0" -> false
            "1" -> true
            else -> null
        }

    fun open(context: Context, wireless: Boolean, title: CharSequence) {
        check(canDbg(context)) { "Debugging is restricted for this user" }
        val arguments = Bundle().apply {
            putBoolean(
                if (wireless) WirelessPageHook.ARGUMENT else WirelessPageHook.USB_ARGUMENT,
                true
            )
        }

        fun isAvailable(className: String): Boolean = try {
            Class.forName(className, false, context.classLoader)
            true
        } catch (_: ClassNotFoundException) {
            false
        } catch (_: LinkageError) {
            false
        }

        val destination = when {
            !wireless && isAvailable(WirelessPageHook.USB_DESTINATION) ->
                WirelessPageHook.USB_DESTINATION
            wireless && isAvailable(DEVELOPMENT_PACKAGE + "AdbWirelessDebuggingFragment") ->
                DEVELOPMENT_PACKAGE + "AdbWirelessDebuggingFragment"
            wireless && isAvailable(DEVELOPMENT_PACKAGE + "WirelessDebuggingFragment") ->
                DEVELOPMENT_PACKAGE + "WirelessDebuggingFragment"
            else -> throw ActivityNotFoundException("Native debugging fragment not found")
        }

        try {
            SubSettingLauncher(context)
                .setDestination(destination)
                .setArguments(arguments)
                .setSourceMetricsCategory(0)
                .launch()
            return
        } catch (error: LinkageError) {
            Log.w(TAG, "Incompatible Settings launcher, using SubSettings", error)
        }

        context.startActivity(
            Intent(Intent.ACTION_MAIN)
                .setClassName(Targets.SETTINGS, "${Targets.SETTINGS}.SubSettings")
                .putExtra(":settings:show_fragment", destination)
                .putExtra(":settings:show_fragment_args", arguments)
                .putExtra(":settings:show_fragment_title", title)
                .putExtra(":settings:source_metrics", 0)
        )
    }

    private inline fun <T> safelyRead(name: String, read: () -> T): T? = try {
        read()
    } catch (error: Exception) {
        Log.w(TAG, "Cannot read $name", error)
        null
    } catch (error: LinkageError) {
        Log.w(TAG, "Incompatible debug setting: $name", error)
        null
    }
}
