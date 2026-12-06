package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap

internal object MobileWifiHook {
    private var installed = false

    fun install(classLoader: ClassLoader) {
        if (installed) return

        val hostFlows = HostFlowPair(classLoader)
        val setting = hostFlows.setting(State.enabled(10))
        val wifiGate = hostFlows.reducer { wifi, enabled -> (wifi as Boolean) && (enabled as Boolean) }
        val visibility = hostFlows.reducer { visible, hide -> (visible as Boolean) && !(hide as Boolean) }
        val viewModel = classLoader.loadClass(
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MiuiCellularIconVM"
        )
        val wifi = try { findField(viewModel, "wifiAvailable").apply { isAccessible = true } }
            catch (_: NoSuchFieldException) { null }
        val wifiSources = Collections.synchronizedMap(WeakHashMap<Any, Any>())
        viewModel.declaredConstructors.forEach { constructor ->
            val index = constructor.parameterTypes.indexOfFirst {
                it.name == "com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MiuiMobileIconInteractor"
            }
            if (index >= 0) Reflect.attach(constructor, { chain ->
                val result = chain.proceed()
                try {
                    val interactor = chain.getArg(index) as Any
                    val source = findField(interactor.javaClass, "wifiAvailable")
                        .apply { isAccessible = true }.get(interactor)
                        ?: throw IllegalStateException("Wi-Fi flow missing from mobile interactor")
                    wifiSources[chain.thisObject!!] = source
                } catch (error: Throwable) { Reflect.log(error) }
                result
            }, XposedInterface.ExceptionMode.PROTECTIVE)
        }
        val hooker = XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            try {
                val model = chain.thisObject
                val source = wifi?.get(model) ?: wifiSources[model]
                    ?: throw IllegalStateException("Wi-Fi flow missing from cellular view model")
                val gatedWifi = hostFlows.combine(source, setting.flow, wifiGate)
                hostFlows.combine(result, gatedWifi, visibility)
            } catch (error: Throwable) {
                Reflect.log(error)
                result
            }
        }
        var hooked = false
        arrayOf("getMobileTypeVisible", "getMobileTypeSingleVisible").forEach { name ->
            val method = try { viewModel.getDeclaredMethod(name) }
                catch (_: NoSuchMethodException) { return@forEach }
            Entry.module.deoptimize(method)
            Reflect.hook(method, hooker)
            hooked = true
        }
        if (!hooked) throw NoSuchMethodException("mobile type visibility method not found")
        State.addListener { setting.set(State.enabled(10)) }
        installed = true
    }

    private fun findField(owner: Class<*>, name: String): Field {
        var type: Class<*>? = owner
        while (type != null) {
            try { return type.getDeclaredField(name) }
            catch (_: NoSuchFieldException) { type = type.superclass }
        }
        throw NoSuchFieldException("$name in ${owner.name}")
    }
}
