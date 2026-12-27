package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import com.cinexaft.hypercontrol.base.HookScope
import com.cinexaft.hypercontrol.base.Entry.State
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.WeakHashMap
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
    private val functionTypes = arrayOfNulls<Class<*>>(6)
    private val combineMethods = arrayOfNulls<Method>(6)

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

    private fun combineAny(vararg settings: Any, transform: (Array<*>) -> Any?): (Any) -> Any {
        val count = settings.size
        val type = functionTypes[count] ?: loader.loadClass("kotlin.jvm.functions.Function${count + 2}")
            .also { functionTypes[count] = it }
        val operator = combineMethods[count] ?: run {
            val types = Array(count + 2) { if (it <= count) flow else type }
            operators.getDeclaredMethod(if (count == 1) "flowCombine" else "combine", *types)
        }.also { combineMethods[count] = it }
        val function = reducer(type, transform)
        return { source -> checkNotNull(operator.invoke(null, source, *settings, function)) }
    }

    fun combine(setting: Any, transform: (Any?, Any?) -> Any?): (Any) -> Any =
        combineAny(setting) { transform(it[0], it[1]) }

    fun combine3(first: Any, second: Any, transform: (Any?, Any?, Any?) -> Any?): (Any) -> Any =
        combineAny(first, second) { transform(it[0], it[1], it[2]) }

    fun combine4(first: Any, second: Any, third: Any, transform: (Any?, Any?, Any?, Any?) -> Any?): (Any) -> Any =
        combineAny(first, second, third) { transform(it[0], it[1], it[2], it[3]) }

    fun combine5(first: Any, second: Any, third: Any, fourth: Any,
                 transform: (Any?, Any?, Any?, Any?, Any?) -> Any?): (Any) -> Any =
        combineAny(first, second, third, fourth) { transform(it[0], it[1], it[2], it[3], it[4]) }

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

    private inline fun <T> AtomicBoolean.guarded(name: String, fallback: T, bind: () -> T): T = try {
        bind()
    } catch (error: Throwable) {
        if (compareAndSet(false, true)) Log.w("HyperControl.SystemUI", "Cannot bind $name", error)
        fallback
    }

    // Installed once before Application.attach. Both decorations use the same per-SIM scope.
    private val mobileBindings = ArrayList<(Any, Int, Any, Any, Any) -> Unit>()

    fun onMobileCreated(name: String, bind: (Any, Int, Any, Any, Any) -> Unit) {
        if (mobileBindings.isEmpty()) installMobileFactory()
        val warned = AtomicBoolean()
        mobileBindings.add { parent, id, owner, cell, scope ->
            warned.guarded(name, Unit) { bind(parent, id, owner, cell, scope) }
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
        check(HookScope.install(create) callback@{ chain ->
            val result = chain.proceed() ?: return@callback null
            warned.guarded("mobile model", Unit) {
                val parent = chain.thisObject ?: return@callback result
                val id = chain.getArg(0) as Int
                val owner = third.invoke(result) ?: return@callback result
                if (!mobile.isInstance(owner)) return@callback result
                val cellular = checkNotNull(provider.invoke(owner))
                val ownerScope = checkNotNull(scope.get(cellular))
                for (bind in mobileBindings) bind(parent, id, owner, cellular, ownerScope)
            }
            result
        })
    }

    /** Host model inputs are immutable. Reuse the decorated flow while a binder still owns it. */
    fun hook(model: Class<*>, name: String, transform: (Any, Any) -> Any) {
        val getter = model.pluginMethod(name, flow)
        val deduplicate = distinct
        val warned = AtomicBoolean()
        val bindings = WeakHashMap<Any, Binding>()
        check(HookScope.install(getter) callback@{ chain ->
            val source = chain.proceed() ?: return@callback null
            val owner = chain.thisObject ?: return@callback source
            warned.guarded(name, source) {
                synchronized(bindings) {
                    val existing = bindings[owner]
                    if (existing != null) {
                        val result = existing.result.get()
                        if (result != null && existing.source.get() === source) return@callback result
                    }
                    val filtered = checkNotNull(deduplicate.invoke(null, transform(owner, source)))
                    bindings[owner] = Binding(source, filtered)
                    filtered
                }
            }
        })
    }

    private class Binding(source: Any, result: Any) {
        val source = WeakReference(source)
        val result = WeakReference(result)
    }
}
