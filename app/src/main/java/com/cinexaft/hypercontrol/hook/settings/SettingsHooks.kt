package com.cinexaft.hypercontrol.hook.settings

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import io.github.libxposed.api.XposedInterface

object SettingsHooks {
    private const val TAG = "HyperControl.Settings"

    @JvmStatic
    fun install(loader: ClassLoader) {
        try {
            val screenEffectFragment = loader.loadClass("com.android.settings.display.ScreenEffectFragment")
            val method = screenEffectFragment.getDeclaredMethod("isSupportSimplifiedColormode")
            method.isAccessible = true

            Entry.module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val enabled = Entry.State.enabled(25)
                    Log.d(TAG, "isSupportSimplifiedColormode hook called, feature enabled=$enabled")
                    if (enabled) {
                        Log.i(TAG, "Returning false (simplified colormode disabled)")
                        false
                    } else {
                        Log.d(TAG, "Calling original method")
                        chain.proceed()
                    }
                }
            Log.i(TAG, "Successfully hooked isSupportSimplifiedColormode")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to hook isSupportSimplifiedColormode", e)
        }
    }
}
