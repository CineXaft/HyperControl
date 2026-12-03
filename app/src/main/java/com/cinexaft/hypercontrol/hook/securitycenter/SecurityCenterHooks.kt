package com.cinexaft.hypercontrol.hook.securitycenter

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Toast
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Field

/** Security Center purification features: clipboard notice, warning countdown, battery information. */
object SecurityCenterHooks {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val CLIPBOARD = 24
    private const val COUNTDOWN = 25
    private const val INTERCEPT = "com.miui.permcenter.privacymanager.model.InterceptBaseActivity"
    private const val EXCLUDED_PERMISSION = "miui_close_optimization"
    private const val TOAST_LOG_MARKER = "showToastInternal  for "
    private const val TOAST_TEXT_RES = "overlay_read_clip_toast"
    private const val CLIPBOARD_TYPE = 1

    @JvmStatic
    fun install(loader: ClassLoader) {
        installFeature("warning countdown") { installCountdown(loader) }
        installFeature("battery information") { SecurityBatteryInfo.install(loader) }
    }

    private inline fun installFeature(name: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            Log.w(TAG, "$name hook initialization failed", error)
        }
    }

    // Skip countdown: the intercept pages read their step count and allow flag from the Bundle given
    // to InterceptBaseActivity.onCreate, so rewriting it before the host stores it is enough.
    private fun installCountdown(loader: ClassLoader) {
        val onCreate = Hooks.bySignature(loader, INTERCEPT, "onCreate", arrayOf<Class<*>>(Bundle::class.java), Void.TYPE)
        if (onCreate == null) {
            Log.w(TAG, "InterceptBaseActivity.onCreate not found; countdown skipped")
            return
        }
        Hooks.install(onCreate) { chain ->
            val permission = (chain.thisObject as? Activity)?.intent?.getStringExtra("permName")
            if (State.enabled(COUNTDOWN) && permission != EXCLUDED_PERMISSION) {
                val args = chain.args.toTypedArray()
                val bundle = (args.getOrNull(0) as? Bundle) ?: Bundle()
                bundle.putInt("KET_STEP_COUNT", 0)
                bundle.putBoolean("KEY_ALLOW_ENABLE", true)
                args[0] = bundle
                chain.proceed(args)
            } else {
                chain.proceed()
            }
        }
    }

    // Clipboard notice: the overlay builder is an obfuscated class, identified by its debug marker.
    @JvmStatic
    fun installClipboard(context: Context, loader: ClassLoader) {
        SecurityCenterDex.resolve(context, "clipboard_toast", { bridge ->
            val owners = bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create().addEqString(TOAST_LOG_MARKER)))
                .map { it.className }.distinct()
            owners.singleOrNull()?.let { mapOf("class" to it) } ?: emptyMap()
        }) { found ->
            installFeature("clipboard notice") { found["class"]?.let { hookToast(it, loader) } }
        }
    }

    private fun hookToast(name: String, loader: ClassLoader) {
        val type = loader.loadClass(name)
        val intType = Int::class.javaPrimitiveType
        val build = type.declaredMethods.singleOrNull {
            it.parameterCount == 2 && it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == intType && it.returnType == View::class.java
        }
        val contextField: Field? = type.declaredFields.singleOrNull { it.type == Context::class.java }?.apply { isAccessible = true }
        if (build == null || contextField == null) {
            Log.w(TAG, "clipboard overlay shape changed: $name")
            return
        }
        // The caller null-checks the built view and returns, so null suppresses only this overlay.
        Hooks.install(build) { chain ->
            if (State.enabled(CLIPBOARD) && chain.getArg(1) == CLIPBOARD_TYPE &&
                showToast(contextField.get(chain.thisObject) as? Context, chain.getArg(0) as? String)) null
            else chain.proceed()
        }
    }

    private fun showToast(context: Context?, source: String?): Boolean {
        if (context == null || source.isNullOrBlank()) return false
        val label = try {
            val pm = context.packageManager
            pm.getApplicationInfo(source, 0).loadLabel(pm).toString()
        } catch (_: Throwable) { source }
        val id = context.resources.getIdentifier(TOAST_TEXT_RES, "string", context.packageName)
        val text = if (id != 0) runCatching { context.getString(id, label) }.getOrDefault(label) else label
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
        return true
    }
}
