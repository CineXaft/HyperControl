package com.cinexaft.hypercontrol.hook.wechat

import android.os.Looper
import android.util.Log
import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.matchers.ClassMatcher
import java.lang.reflect.Method
import java.util.WeakHashMap

/** Hides sponsored rows without changing their layout parameters or retaining feed Activities. */
object WechatAds {
    private const val TAG = "HyperControl.WeChat"
    private const val ADAPTER = "com.tencent.mm.plugin.sns.ui.SnsTimeLineBaseAdapter"
    private const val SNS_INFO = "com.tencent.mm.plugin.sns.storage.SnsInfo"
    private val hooked = HashSet<Method>()
    // Accessed only on the main thread. Values must never reference their View keys or feed models.
    private class Candidate(var originalVisibility: Int? = null)
    private val candidates = WeakHashMap<View, Candidate>()
    private var listening = false
    private val refresh = Runnable {
        for ((view, candidate) in candidates.entries.map { it.key to it.value }) {
            updateSafely(view, candidate, onlyShown = true)
        }
    }
    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            candidates[view]?.let { updateSafely(view, it, onlyShown = true) }
        }
        override fun onViewDetachedFromWindow(view: View) = Unit
    }

    @JvmStatic
    @Synchronized
    fun install(dex: DexKitBridge, loader: ClassLoader) {
        if (hooked.isNotEmpty()) return
        try {
            val adapters = dex.findClass(FindClass().matcher(ClassMatcher().usingEqStrings(ADAPTER)))
            val binders = adapters.flatMap { it.getInstance(loader).declaredMethods.toList() }
                .filter(::isFeedBinder).distinct()
            Log.i(TAG, "feed ad candidates: adapters=${adapters.size}, binders=${binders.size}")
            if (binders.size != 1) {
                Log.w(TAG, "Expected one feed ad binder; skipping ambiguous/unsupported signatures")
                return
            }
            val method = binders.single()
            Reflect.hook(method) { chain ->
                // Never mutate Views from a worker-thread binder on an unsupported host version.
                if (Looper.myLooper() != Looper.getMainLooper()) return@hook chain.proceed()
                for (view in chain.args.filterIsInstance<View>()) forgetSafely(view)
                val result = chain.proceed()
                if (result is View) {
                    forgetSafely(result)
                    try {
                        // Track bound ads even while disabled so enabling can refresh visible rows.
                        val info = findSnsInfo(chain.args)
                        if (info != null && isAd(info)) {
                            val candidate = Candidate()
                            candidates[result] = candidate
                            result.addOnAttachStateChangeListener(attachment)
                            updateSafely(result, candidate, onlyShown = false)
                        }
                    } catch (error: Throwable) {
                        Log.w(TAG, "feed ad tracking failed", error)
                    }
                }
                result
            }
            hooked.add(method)
            if (!listening) {
                State.addListener(refresh)
                listening = true
            }
            Log.i(TAG, "feed ad filter hooked: $method")
        } catch (error: Throwable) {
            Log.w(TAG, "ad filter setup failed", error)
        }
    }

    private fun updateSafely(view: View, candidate: Candidate, onlyShown: Boolean) {
        try {
            if (!State.enabled(21)) {
                restore(view, candidate)
            } else if (candidate.originalVisibility == null &&
                (!onlyShown || (view.isAttachedToWindow && view.isShown)) &&
                view.visibility != View.GONE) {
                // GONE collapses the row while leaving the original LayoutParams untouched.
                candidate.originalVisibility = view.visibility
                view.visibility = View.GONE
            }
        } catch (error: Throwable) {
            Log.w(TAG, "feed ad visibility refresh failed", error)
        }
    }

    private fun restore(view: View, candidate: Candidate) {
        val original = candidate.originalVisibility ?: return
        // Do not overwrite a different visibility subsequently chosen by WeChat.
        if (view.visibility == View.GONE) view.visibility = original
        candidate.originalVisibility = null
    }

    private fun forgetSafely(view: View) {
        try {
            val candidate = candidates.remove(view) ?: return
            restore(view, candidate)
            view.removeOnAttachStateChangeListener(attachment)
        } catch (error: Throwable) {
            Log.w(TAG, "feed ad recycled-view restore failed", error)
        }
    }

    private fun isFeedBinder(method: Method): Boolean {
        if (method.returnType != View::class.java) return false
        var info = false
        var index = false
        var view = false
        for (type in method.parameterTypes) {
            info = info || SNS_INFO == type.name
            index = index || type == Int::class.javaPrimitiveType!!
            view = view || View::class.java.isAssignableFrom(type)
        }
        return info && index && view
    }

    private fun findSnsInfo(arguments: List<*>): Any? = arguments.firstOrNull {
        it != null && SNS_INFO == it.javaClass.name
    }

    private fun isAd(info: Any): Boolean = try {
        java.lang.Boolean.TRUE == info.javaClass.getMethod("isAd").invoke(info)
    } catch (error: ReflectiveOperationException) {
        Log.w(TAG, "cannot read isAd", error)
        false
    }
}
