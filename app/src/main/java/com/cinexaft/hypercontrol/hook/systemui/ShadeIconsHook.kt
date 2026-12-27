package com.cinexaft.hypercontrol.hook.systemui

import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import android.util.ArraySet
import android.util.Log
import android.view.ViewGroup
import com.cinexaft.hypercontrol.base.Entry.State
import java.lang.ref.WeakReference

internal object ShadeIconsHook {
    private const val SHOW = 42
    private const val PHONE = "$STATUS_BAR.phone"

    fun install(loader: ClassLoader) {
        val manager = loader.loadClass("$PHONE.ui.IconManager")
        val controller = loader.loadClass("$PHONE.ui.StatusBarIconControllerImpl")
        val location = loader.loadClass("$PHONE.StatusBarLocation")
        val qs = location.pluginField("QS", location, static = true).get(null)
        val where = manager.pluginField("mLocation", location)
        val group = manager.pluginField("mGroup", ViewGroup::class.java)
        val blocked = manager.pluginField("mBlockList", ArrayList::class.java)
        val groups = controller.pluginField("mIconGroups", ArrayList::class.java)
        val tuner = controller.pluginField("mIconHideList", ArraySet::class.java)
        val minimal = loader.loadClass("$STATUS_BAR.policy.MinimalismModeController")
        val mode = controller.pluginField("mMinimalismModeController", minimal)
        val isMinimal = minimal.pluginMethod("isMininalismModeOn", java.lang.Boolean.TYPE)
        val miniList = loader.loadClass("$PHONE.MiuiIconManagerUtils")
            .pluginField("MINI_RIGHT_BLOCK_LIST", ArrayList::class.java, static = true)
        val observer = loader.loadClass("$STATUS_BAR.policy.StatusBarIconObserver")
        val source = controller.pluginField("mStatusBarIconObserver", observer)
        val flow = loader.loadClass("kotlinx.coroutines.flow.StateFlowImpl")
        val slots = observer.pluginField("statusBarIconShow", flow)
        val value = flow.pluginMethod("getValue", Any::class.java)
        val icon = loader.loadClass("$STATUS_BAR.StatusIconDisplayable")
        val getSlot = icon.pluginMethod("getSlot", String::class.java)
        val setBlocked = icon.pluginMethod("setBlocked", Void.TYPE, java.lang.Boolean.TYPE)
        val refresh = controller.pluginMethod("refreshIconGroup", Void.TYPE, manager)
        val added = loader.loadClass("$PHONE.MiuiLightDarkIconManager").pluginMethod(
            "onIconAdded", Void.TYPE, Integer.TYPE, String::class.java, java.lang.Boolean.TYPE,
            loader.loadClass("$PHONE.StatusBarIconHolder")
        )
        val status = loader.loadClass("$STATUS_BAR.StatusBarStateControllerImpl")
        val state = status.pluginField("mState", Integer.TYPE)
        val setState = status.pluginMethod("setState", java.lang.Boolean.TYPE, Integer.TYPE, java.lang.Boolean.TYPE)
        val main = Handler(Looper.getMainLooper())
        var owner = WeakReference<Any>(null)
        var shade: Boolean? = null
        var lastNames: String? = null
        var lastHidden: Set<String> = emptySet()

        fun parseHidden(names: String): Set<String> {
            if (names === lastNames || names == lastNames) return lastHidden
            val set = HashSet<String>(16)
            var start = 0
            val len = names.length
            while (start <= len) {
                val comma = names.indexOf(',', start)
                val end = if (comma < 0) len else comma
                if (end > start) set.add(names.substring(start, end))
                if (comma < 0) break
                start = comma + 1
            }
            lastNames = names
            lastHidden = set
            return set
        }

        // Only the two real header managers use QS. Leave native visibility, ignored slots,
        // minimal mode, tuner blacklist and each header's own block list intact.
        fun reveal(host: Any, target: Any, index: Int? = null) {
            if (!State.enb(SHOW)) return
            val views = group.get(target) as ViewGroup
            val unlocked = shade ?: (views.context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false)
            if (!unlocked) return
            val names = value.invoke(slots.get(source.get(host))) as? String ?: return
            if (names.isEmpty()) return
            val hidden = parseHidden(names)
            if (hidden.isEmpty()) return
            val local = blocked.get(target) as List<*>
            val global = tuner.get(host) as Set<*>
            val mini = if (isMinimal.invoke(mode.get(host)) == true) miniList.get(null) as List<*> else emptyList<Any>()
            val hasLocal = local.isNotEmpty()
            val hasGlobal = global.isNotEmpty()
            val hasMini = mini.isNotEmpty()
            for (i in if (index == null) 0 until views.childCount else index..index) {
                val view = views.getChildAt(i)
                if (!icon.isInstance(view)) continue
                val slot = getSlot.invoke(view) as? String ?: continue
                if (slot in hidden
                    && (!hasLocal || slot !in local)
                    && (!hasGlobal || slot !in global)
                    && (!hasMini || slot !in mini)) {
                    setBlocked.invoke(view, false)
                }
            }
        }

        fun reload() {
            val host = owner.get() ?: return
            runCatching {
                for (target in (groups.get(host) as List<*>).toList()) {
                    if (target != null && where.get(target) === qs) refresh.invoke(host, target)
                }
            }.onFailure { Log.w("HyperControl.ShadeIcons", "Header refresh failed", it) }
        }

        PluginHookBatch().install {
            link(refresh, deopt = false) { chain ->
                chain.proceed().also {
                    val target = chain.getArg(0) ?: return@also
                    if (where.get(target) !== qs) return@also
                    val host = chain.thisObject ?: return@also
                    owner = WeakReference(host)
                    reveal(host, target)
                }
            }
            // Incremental icon insertions don't go through refreshIconGroup.
            linkGated(added, SHOW) { chain ->
                chain.proceed().also {
                    val target = chain.thisObject ?: return@also
                    if (where.get(target) === qs && chain.getArg(2) == true) {
                        owner.get()?.let { reveal(it, target, chain.getArg(0) as Int) }
                    }
                }
            }
            link(setState, deopt = false) { chain ->
                chain.proceed().also {
                    val next = state.getInt(chain.thisObject) == 0
                    val changed = shade != next
                    shade = next
                    if (changed && State.enb(SHOW)) reload()
                }
            }
            State.on(SHOW) { main.post { reload() } }
        }
    }
}
