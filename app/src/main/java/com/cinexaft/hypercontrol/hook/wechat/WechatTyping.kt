package com.cinexaft.hypercontrol.hook.wechat

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher

object WechatTyping {
    private const val TAG = "HyperControl.WeChat"
    internal const val DISABLE_TYPING_STATUS = 20
    private const val CHAT_COMPONENT_PACKAGE = "${Targets.WECHAT}.ui.chatting.component"
    private var installed = false

    @JvmStatic
    @Synchronized
    fun install(bridge: DexKitBridge, classLoader: ClassLoader) {
        if (installed) return
        try {
            val candidates = bridge.findMethod(
                FindMethod().searchPackages(CHAT_COMPONENT_PACKAGE).matcher(
                    MethodMatcher().usingEqStrings(
                        "MicroMsg.SignallingComponent",
                        "[doDirectSend] mChattingContext is null!",
                    ),
                ),
            )
            val candidate = candidates.singleOrNull { it.returnTypeName == Void.TYPE.name }
            if (candidate == null) {
                Log.w(TAG, "Expected one void typing-status method among ${candidates.size} candidates; skipping")
                return
            }
            val method = candidate.getMethodInstance(classLoader)
            if (method.returnType != Void.TYPE) {
                Log.w(TAG, "Unexpected typing-status return type: $method")
                return
            }
            Reflect.hook(method) { chain ->
                if (State.enb(DISABLE_TYPING_STATUS)) null else chain.proceed()
            }
            installed = true
        } catch (error: Throwable) {
            Log.w(TAG, "Typing-status setup failed", error)
        }
    }
}
