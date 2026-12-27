package com.cinexaft.hypercontrol.ui

import android.app.Activity
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import com.cinexaft.hypercontrol.base.Entry.Targets.SETTINGS
import com.cinexaft.hypercontrol.base.Entry.Targets.SYSTEM_UI
import com.cinexaft.hypercontrol.ui.NativeScreen.Companion.TITLE_KEY

/** The only UI entry point called across Settings' ClassLoader boundary. */
object PageBridge {
    private const val PAGE_TAG = "hypercontrol_native_page"
    const val TARGET_KEY = "target"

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
            if (target(displayed) == target(arguments) && displayed?.getString(TITLE_KEY) == requestedTitle) return
        }
        val args = Bundle(arguments ?: Bundle.EMPTY)
        if (!hasTitle && requestedTitle != null) args.putString(TITLE_KEY, requestedTitle)
        fragments.beginTransaction()
            .replace(container, NativeScreen().apply { this.arguments = args }, PAGE_TAG)
            .commitNowAllowingStateLoss()
    }

    internal fun target(arguments: Bundle?): String? {
        if (arguments == null) return null
        return arguments.getString(TARGET_KEY) ?: if (arguments.getBoolean("hc_systemui")) SYSTEM_UI else null
    }

}
