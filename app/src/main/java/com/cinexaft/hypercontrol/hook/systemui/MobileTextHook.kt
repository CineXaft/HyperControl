package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import java.util.concurrent.atomic.AtomicBoolean

internal object MobileTextHook {
    private const val TAG = "HyperControl.MobileText"
    private const val VIEW_MODELS = "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel"
    private const val INTERACTOR = "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MiuiMobileIconInteractorImpl"

    fun install(loader: ClassLoader) {
        try {
            if (installLive(loader)) return
        } catch (error: Throwable) {
            Log.w(TAG, "Live network text hook unavailable", error)
        }

        val type = Int::class.javaPrimitiveType!!
        var installed = false
        for (parameters in arrayOf(arrayOf<Class<*>>(type), arrayOf<Class<*>>(type, Array<String>::class.java))) {
            val method = Hooks.bySignature(loader, INTERACTOR, "getMobileTypeName", parameters, String::class.java)
            installed = Hooks.install(method) { chain -> State.customMobileText() ?: chain.proceed() } || installed
        }
        Log.w(TAG, if (installed) "Network text will update on the next network event" else "Network text getter unavailable")
    }

    private fun installLive(loader: ClassLoader): Boolean {
        val getters = listOf("MiuiMobileIconVMImpl", "MiuiCellularIconVM").mapNotNull { owner ->
            try {
                loader.loadClass("$VIEW_MODELS.$owner").getDeclaredMethod("getShowName")
                    .apply { isAccessible = true }
            } catch (_: ClassNotFoundException) { null }
            catch (_: NoSuchMethodException) { null }
        }
        if (getters.isEmpty()) return false

        val hostFlows = HostFlowPair(loader)
        val text = hostFlows.setting(State.customMobileText())
        val selectName = hostFlows.reducer(::displayName)
        var installed = false
        for (getter in getters) {
            // On marble the binder uses MiuiMobileIconVMImpl. Its constructor copies
            // the cellular flow directly, bypassing MiuiCellularIconVM.getShowName().
            try {
                val decorate = hostFlows.stateDecorator(getter.returnType) { nativeName ->
                    displayName(nativeName, State.customMobileText())
                }
                val attached = AtomicBoolean()
                installed = Hooks.install(getter) { chain ->
                    val source = chain.proceed() ?: return@install null
                    try {
                        decorate(source, hostFlows.combine(source, text.flow, selectName)).also {
                            if (attached.compareAndSet(false, true)) {
                                Log.i(TAG, "Attached network text flow for ${getter.declaringClass.simpleName}")
                            }
                        }
                    } catch (error: Throwable) {
                        Log.w(TAG, "Cannot attach network text flow", error)
                        source
                    }
                } || installed
            } catch (error: Exception) {
                Log.w(TAG, "Incompatible network text flow for ${getter.declaringClass.simpleName}", error)
            }
        }
        if (installed) State.addListener { text.set(State.customMobileText()) }
        return installed
    }

    private fun displayName(nativeName: Any?, customName: Any?): Any? =
        if (nativeName is String && nativeName.isNotEmpty()) customName ?: nativeName else nativeName
}
