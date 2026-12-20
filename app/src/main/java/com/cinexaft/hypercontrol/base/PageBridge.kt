package com.cinexaft.hypercontrol.base

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager.NameNotFoundException
import android.content.res.Resources
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import com.cinexaft.hypercontrol.base.Entry.Targets.SETTINGS
import com.cinexaft.hypercontrol.base.Entry.Targets.SYSTEM_UI
import com.cinexaft.hypercontrol.base.NativeScreen.Companion.TITLE_KEY

object PageBridge {
    private const val PAGE_TAG = "hypercontrol_native_page"
    internal const val TARGET_KEY = "target"

    // SettingsHook invokes this entry point through the Settings class loader.
    @JvmStatic
    fun show(activity: Activity, arguments: Bundle?, title: CharSequence?) {
        val host = activity as FragmentActivity
        val container = host.resources.getIdentifier("main_content", "id", SETTINGS)
        check(container != 0) { "Settings main_content container not found" }

        val fragments = host.supportFragmentManager
        val current = fragments.findFragmentById(container)
        val hasTitle = arguments?.containsKey(TITLE_KEY) == true
        val requestedTitle = if (hasTitle) arguments?.getString(TITLE_KEY) else title?.toString()
        if (current is NativeScreen && current.tag == PAGE_TAG && current.isAdded && !current.isHidden) {
            val displayed = current.arguments
            if (target(displayed) == target(arguments) && displayed?.getString(TITLE_KEY) == requestedTitle) {
                return
            }
        }

        val args = Bundle(arguments ?: Bundle.EMPTY)
        if (!hasTitle && requestedTitle != null) args.putString(TITLE_KEY, requestedTitle)
        val screen = NativeScreen().apply { this.arguments = args }
        fragments.beginTransaction()
            .replace(container, screen, PAGE_TAG)
            .commitNowAllowingStateLoss()
    }

    internal fun target(arguments: Bundle?): String? {
        if (arguments == null) return null
        return arguments.getString(TARGET_KEY) ?: if (arguments.getBoolean("hc_systemui")) SYSTEM_UI else null
    }

    object Strings {
        const val MODULE = "com.cinexaft.hypercontrol"

        @JvmStatic
        fun lbl(context: Context, packageName: String): String = appLabel(context, packageName)

        fun appLabel(context: Context, packageName: String): String = try {
            val packages = context.packageManager
            packages.getApplicationInfo(packageName, 0).loadLabel(packages).toString()
        } catch (_: NameNotFoundException) {
            packageName
        } catch (_: SecurityException) {
            packageName
        }

        // Resolve once per page, using the host's current locale and display configuration.
        fun resources(host: Context): Resources? = try {
            host.createPackageContext(MODULE, 0)
                .createConfigurationContext(host.resources.configuration).resources
        } catch (_: NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }

        fun get(resources: Resources?, id: Int): String = try {
            resources?.getString(id).orEmpty()
        } catch (_: Resources.NotFoundException) {
            ""
        }

        @JvmStatic
        fun get(host: Context, id: Int): String = get(resources(host), id)
    }
}
