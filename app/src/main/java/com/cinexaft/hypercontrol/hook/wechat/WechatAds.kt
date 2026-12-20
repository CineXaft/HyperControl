package com.cinexaft.hypercontrol.hook.wechat

import android.util.Log
import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Method
import java.util.WeakHashMap

object WechatAds {
    private const val TAG = "HyperControl.WeChat"
    internal const val HIDE_FEED_ADS = 21
    private const val SNS_INFO = "${Targets.WECHAT}.plugin.sns.storage.SnsInfo"
    private const val SNS_UI_PACKAGE = "${Targets.WECHAT}.plugin.sns.ui"
    private val tracked = WeakHashMap<View, Int>()
    private var installed = false

    @JvmStatic
    @Synchronized
    fun install(bridge: DexKitBridge, classLoader: ClassLoader) {
        if (installed) return
        try {
            val infoClass = classLoader.loadClass(SNS_INFO)
            val isAd = infoClass.getMethod("isAd")
            val binder = findBinder(bridge, classLoader, infoClass)
            if (binder == null) {
                Log.w(TAG, "No supported feed-ad binder found; skipping")
                return
            }
            val infoIndex = binder.parameterTypes.indexOf(infoClass)
            Reflect.hook(binder) { chain ->
                val view = chain.proceed() as? View
                if (view != null) {
                    restore(view)
                    val info = chain.getArg(infoIndex)
                    if (info != null && isAd.invoke(info) == true) {
                        tracked[view] = view.visibility
                        if (State.enb(HIDE_FEED_ADS)) view.visibility = View.GONE
                    }
                }
                view
            }
            installed = true
            State.on(HIDE_FEED_ADS) {
                val hide = State.enb(HIDE_FEED_ADS)
                for ((view, original) in tracked.entries.toList()) {
                    if (hide) view.visibility = View.GONE
                    else if (view.visibility == View.GONE) view.visibility = original
                }
            }
            Log.i(TAG, "Feed-ad hook installed: $binder")
        } catch (error: Throwable) {
            Log.w(TAG, "Feed-ad setup failed", error)
        }
    }

    private fun findBinder(bridge: DexKitBridge, loader: ClassLoader, infoClass: Class<*>): Method? =
        bridge.findMethod(
            FindMethod()
                .searchPackages(SNS_UI_PACKAGE)
                .matcher(MethodMatcher().returnType(View::class.java)),
        ).mapNotNull { candidate ->
            runCatching { candidate.getMethodInstance(loader) }.getOrNull()?.takeIf { method ->
                val parameters = method.parameterTypes
                infoClass in parameters &&
                    Int::class.javaPrimitiveType in parameters &&
                    parameters.any { View::class.java.isAssignableFrom(it) }
            }
        }.distinct().singleOrNull()

    private fun restore(view: View) {
        val original = tracked.remove(view) ?: return
        if (view.visibility == View.GONE) view.visibility = original
    }
}
