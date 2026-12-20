package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean

/** The host and module have separate Kotlin class loaders. Only the reducers cross that boundary. */
internal class HostFlowPair(private val loader: ClassLoader) {
    private companion object { const val FLOW = "kotlinx.coroutines.flow" }

    private val flow by lazy { loader.loadClass("$FLOW.Flow") }
    private val operators by lazy { loader.loadClass("$FLOW.FlowKt") }
    private val distinct by lazy { operators.getDeclaredMethod("distinctUntilChanged", flow) }
    private val factory by lazy {
        loader.loadClass("$FLOW.StateFlowKt").getDeclaredMethod("MutableStateFlow", Any::class.java)
    }
    private val setter by lazy {
        factory.returnType.getMethod("setValue", Any::class.java).apply { isAccessible = true }
    }

    fun flag(slot: Int) = setting(slot) { State.enb(slot) }

    fun setting(slot: Int, read: () -> Any?): Any {
        val input = checkNotNull(factory.invoke(null, read()))
        val write = setter
        input.observeSetting(slot) { write.invoke(it, read()) }
        write.invoke(input, read())
        return input
    }

    private fun reducer(type: Class<*>, transform: (Array<*>) -> Any?): Any =
        Proxy.newProxyInstance(loader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> transform(checkNotNull(args))
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "HyperControl status bar transform"
                else -> error("Unexpected reducer method: $method")
            }
        }

    fun combine(setting: Any, transform: (Any?, Any?) -> Any?): (Any) -> Any {
        val type = loader.loadClass("kotlin.jvm.functions.Function3")
        val operator = operators.getDeclaredMethod("flowCombine", flow, flow, type)
        val function = reducer(type) { transform(it[0], it[1]) }
        return { source -> checkNotNull(operator.invoke(null, source, setting, function)) }
    }

    fun combine3(first: Any, second: Any, transform: (Any?, Any?, Any?) -> Any?): (Any) -> Any {
        val type = loader.loadClass("kotlin.jvm.functions.Function4")
        val operator = operators.getDeclaredMethod("combine", flow, flow, flow, type)
        val function = reducer(type) { transform(it[0], it[1], it[2]) }
        return { source -> checkNotNull(operator.invoke(null, source, first, second, function)) }
    }

    fun combine4(first: Any, second: Any, third: Any, transform: (Any?, Any?, Any?, Any?) -> Any?): (Any) -> Any {
        val type = loader.loadClass("kotlin.jvm.functions.Function5")
        val operator = operators.getDeclaredMethod("combine", flow, flow, flow, flow, type)
        val function = reducer(type) { transform(it[0], it[1], it[2], it[3]) }
        return { source -> checkNotNull(operator.invoke(null, source, first, second, third, function)) }
    }

    fun combine5(first: Any, second: Any, third: Any, fourth: Any,
                 transform: (Any?, Any?, Any?, Any?, Any?) -> Any?): (Any) -> Any {
        val type = loader.loadClass("kotlin.jvm.functions.Function6")
        val operator = operators.getDeclaredMethod("combine", flow, flow, flow, flow, flow, type)
        val function = reducer(type) { transform(it[0], it[1], it[2], it[3], it[4]) }
        return { source -> checkNotNull(operator.invoke(null, source, first, second, third, fourth, function)) }
    }

    /** Match the cell provider's stateIn(scope, WhileSubscribed(), initial). */
    val stateIn: (Any, Any, Any?) -> Any by lazy {
        val method = operators.getDeclaredMethod("stateIn", flow, loader.loadClass("kotlinx.coroutines.CoroutineScope"),
            loader.loadClass("$FLOW.SharingStarted"), Any::class.java)
        val started = loader.loadClass("$FLOW.SharingStarted\$Companion")
            .getDeclaredMethod("WhileSubscribed\$default", Integer.TYPE).invoke(null, 3)
        val builder: (Any, Any, Any?) -> Any = { updates, scope, initial ->
            checkNotNull(method.invoke(null, updates, scope, started, initial))
        }
        builder
    }

    // Installed once before Application.attach. Both decorations use the same per-SIM scope.
    private val mobileBindings = ArrayList<(Any, Int, Any, Any, Any) -> Unit>()

    fun onMobileCreated(name: String, bind: (Any, Int, Any, Any, Any) -> Unit) {
        if (mobileBindings.isEmpty()) installMobileFactory()
        val warned = AtomicBoolean()
        mobileBindings.add { parent, id, owner, cell, scope ->
            try {
                bind(parent, id, owner, cell, scope)
            } catch (error: Throwable) {
                if (warned.compareAndSet(false, true)) Log.w("HyperControl.SystemUI", "Cannot bind $name", error)
            }
        }
    }

    private fun installMobileFactory() {
        val models = loader.loadClass("$MOBILE_MODELS.MobileIconsViewModel")
        val mobile = loader.loadClass("$MOBILE_MODELS.MiuiMobileIconVMImpl")
        val cell = loader.loadClass("$MOBILE_MODELS.MiuiCellularIconVM")
        val triple = loader.loadClass("kotlin.Triple")
        val create = models.pluginMethod("createViewModel", triple, Integer.TYPE)
        val third = triple.pluginMethod("getThird", Any::class.java)
        val provider = mobile.pluginMethod("getCellProvider", cell)
        val scope = cell.pluginField("scope", loader.loadClass("kotlinx.coroutines.internal.ContextScope"))
        val warned = AtomicBoolean()
        check(Hooks.install(create) callback@{ chain ->
            val result = chain.proceed() ?: return@callback null
            try {
                val parent = chain.thisObject ?: return@callback result
                val id = chain.getArg(0) as Int
                val owner = third.invoke(result)
                if (!mobile.isInstance(owner)) return@callback result
                val cellular = checkNotNull(provider.invoke(owner))
                val ownerScope = checkNotNull(scope.get(cellular))
                for (bind in mobileBindings) bind(parent, id, owner, cellular, ownerScope)
            } catch (error: Throwable) {
                if (warned.compareAndSet(false, true)) Log.w("HyperControl.SystemUI", "Cannot bind mobile model", error)
            }
            result
        })
    }

    /** Host model inputs are immutable. Reuse the decorated flow while a binder still owns it. */
    fun hook(model: Class<*>, name: String, transform: (Any, Any) -> Any) {
        val getter = model.pluginMethod(name, flow)
        val deduplicate = distinct
        val warned = AtomicBoolean()
        val bindings = ArrayList<Binding>()
        check(Hooks.install(getter) callback@{ chain ->
            val source = chain.proceed() ?: return@callback null
            val owner = chain.thisObject ?: return@callback source
            try {
                synchronized(bindings) {
                    for (i in bindings.lastIndex downTo 0) {
                        val item = bindings[i]
                        val result = item.result.get()
                        if (result == null || item.owner.get() == null) bindings.removeAt(i)
                        else if (item.owner.get() === owner && item.source.get() === source) return@callback result
                    }
                    val filtered = checkNotNull(deduplicate.invoke(null, transform(owner, source)))
                    bindings.add(Binding(owner, source, filtered))
                    filtered
                }
            } catch (error: Throwable) {
                if (warned.compareAndSet(false, true)) Log.w("HyperControl.SystemUI", "Cannot bind $name", error)
                source
            }
        })
    }

    private class Binding(owner: Any, source: Any, result: Any) {
        val owner = WeakReference(owner)
        val source = WeakReference(source)
        val result = WeakReference(result)
    }
}
