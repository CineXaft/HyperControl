package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.HookScope
import com.cinexaft.hypercontrol.base.Entry.State
import java.util.WeakHashMap

/** Keep the controller's slot order and its view indices in sync, including all SIM subslots. */
internal class SwapHook private constructor(loader: ClassLoader) {
    companion object {
        private const val SWAP = 12
        private const val UI = "$STATUS_BAR.phone.ui"
        private const val WIFI = "wifi"

        fun install(loader: ClassLoader) {
            val hook = SwapHook(loader)
            val add = hook.controller.pluginMethod("addIconGroup", Void.TYPE, loader.loadClass("$UI.IconManager"))
            check(HookScope.install(add) { chain ->
                val owner = chain.thisObject
                if (owner != null) {
                    val created = synchronized(hook.controllers) {
                        if (hook.controllers.containsKey(owner)) null
                        else Order().also { hook.controllers[owner] = it }
                    }
                    if (created != null && State.enb(SWAP)) hook.update(owner, created, true)
                }
                chain.proceed()
            })
            hook.observeSetting(SWAP) { it.refresh() }
        }
    }

    private val controller = loader.loadClass("$UI.StatusBarIconControllerImpl")
    private val list = loader.loadClass("$UI.StatusBarIconList")
    private val slot = loader.loadClass("$UI.StatusBarIconList\$Slot")
    private val holder = loader.loadClass("$STATUS_BAR.phone.StatusBarIconHolder")
    private val iconList = controller.pluginField("mStatusBarIconList", list)
    private val groups = controller.pluginField("mIconGroups", ArrayList::class.java)
    private val slots = list.pluginField("mSlots", ArrayList::class.java)
    private val name = slot.pluginField("mName", String::class.java)
    private val icon = slot.pluginField("mHolder", holder)
    private val subSlots = slot.pluginField("mSubSlots", ArrayList::class.java)
    private val remove = controller.pluginMethod("removeAllIconsForSlot", Void.TYPE, String::class.java, Boolean::class.javaPrimitiveType!!)
    private val add = controller.pluginMethod("setIcon", Void.TYPE, String::class.java, holder)

    private class Order(var previous: String? = null)
    private val controllers = WeakHashMap<Any, Order>()

    private fun refresh() {
        val enabled = State.enb(SWAP)
        val snapshot = synchronized(controllers) { controllers.entries.map { it.key to it.value } }
        for ((owner, order) in snapshot) update(owner, order, enabled)
    }

    private fun update(owner: Any, order: Order, enabled: Boolean) {
        if (enabled == (order.previous != null)) return
        try {
            @Suppress("UNCHECKED_CAST")
            val items = slots.get(iconList.get(owner)) as ArrayList<Any>
            val from = items.indexOfFirst { name.get(it) == WIFI }
            if (from < 0) return
            val wifi = items[from]
            if (!(subSlots.get(wifi) as List<*>?).isNullOrEmpty()) return
            val anchor = items.indexOfFirst { name.get(it) == (order.previous ?: "mobile") }
            if (anchor < 0 || (enabled && anchor >= from)) return
            val target = if (enabled || from < anchor) anchor else anchor + 1
            val previous = if (enabled) name.get(items[from - 1]) as String else null
            // The first group is built directly from mSlots. For a live switch, let the
            // controller move the existing Wi-Fi holder in every already-bound group.
            val current = if ((groups.get(owner) as List<*>).isEmpty()) null else icon.get(wifi)
            if (current != null) remove.invoke(owner, WIFI, true)
            items.add(target, items.removeAt(from))
            try {
                if (current != null) add.invoke(owner, WIFI, current)
                order.previous = previous
            } catch (failure: Throwable) {
                items.add(from, items.removeAt(target))
                if (icon.get(wifi) == null) add.invoke(owner, WIFI, current)
                throw failure
            }
        } catch (failure: Throwable) {
            HookScope.log(failure)
        }
    }
}
