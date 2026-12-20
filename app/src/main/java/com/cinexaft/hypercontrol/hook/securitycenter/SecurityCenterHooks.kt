package com.cinexaft.hypercontrol.hook.securitycenter

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Toast
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import java.lang.reflect.Field

object SecurityCenterHooks {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val CLIPBOARD_NOTICE = 26
    private const val READ_CLIPBOARD = 1
    private const val TOAST_ANCHOR = "showToastInternal  for "
    private const val READ_NOTICE_RESOURCE = "overlay_read_clip_toast"
    private var clipboardStarted = false

    @JvmStatic
    fun install(loader: ClassLoader) {
        try {
            SecurityBatteryInfo.install(loader)
        } catch (error: Throwable) {
            Log.w(TAG, "Battery information unavailable", error)
        }
    }

    @JvmStatic
    @Synchronized
    fun clipH(context: Context, loader: ClassLoader) {
        if (clipboardStarted) return
        clipboardStarted = true
        SecurityCenterDex.resolve(context, TOAST_ANCHOR) { name ->
            try {
                installClipboardNotice(loader.loadClass(name))
            } catch (error: Throwable) {
                Log.w(TAG, "Clipboard notice unavailable", error)
            }
        }
    }

    private fun installClipboardNotice(owner: Class<*>) {
        val method = owner.declaredMethods.singleOrNull { candidate ->
            if (candidate.parameterCount != 2 || candidate.returnType != View::class.java) {
                return@singleOrNull false
            }
            val parameters = candidate.parameterTypes
            parameters[0] == String::class.java && parameters[1] == Int::class.javaPrimitiveType
        }
        val context = owner.declaredFields.singleOrNull { it.type == Context::class.java }
        if (method == null || context == null) {
            Log.w(TAG, "Clipboard overlay shape changed: ${owner.name}")
            return
        }
        context.isAccessible = true
        val notice = ClipboardNotice(context)
        Hooks.install(method) { chain ->
            val replaced = State.enb(CLIPBOARD_NOTICE) && chain.getArg(1) == READ_CLIPBOARD &&
                notice.enqueue(chain.thisObject, chain.getArg(0) as? String)
            if (replaced) null else chain.proceed()
        }
    }

    private class ClipboardNotice(private val contextField: Field) {
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var messageId = -1

        fun enqueue(owner: Any?, source: String?): Boolean {
            if (source.isNullOrBlank()) return false
            return try {
                val context = contextField.get(owner) as? Context ?: return false
                val message = message(context, source)
                main.post {
                    try {
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    } catch (error: Throwable) {
                        Log.w(TAG, "Cannot display clipboard notice", error)
                    }
                }
            } catch (error: Throwable) {
                Log.w(TAG, "Using native clipboard notice", error)
                false
            }
        }

        private fun message(context: Context, source: String): String {
            val label = try {
                val manager = context.packageManager
                manager.getApplicationInfo(source, 0).loadLabel(manager).toString()
            } catch (_: Throwable) {
                source
            }
            // Only the resource ID is stable across locale changes and package updates.
            var id = messageId
            if (id == -1) {
                id = context.resources.getIdentifier(READ_NOTICE_RESOURCE, "string", context.packageName)
                messageId = id
            }
            if (id == 0) return label
            return runCatching { context.getString(id, label) }.getOrDefault(label)
        }
    }
}
