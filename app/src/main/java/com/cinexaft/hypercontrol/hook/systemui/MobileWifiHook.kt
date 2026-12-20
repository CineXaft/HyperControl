package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.util.WeakHashMap

internal object MobileWifiHook {
    private const val SEPARATE = 36

    fun install(loader: ClassLoader, flows: HostFlowPair) {
        val cell = loader.loadClass("$MOBILE_MODELS.MiuiCellularIconVM")
        val readonly = loader.loadClass("kotlinx.coroutines.flow.ReadonlyStateFlow")
        val wifi = cell.pluginField("wifiAvailable", readonly)
        val regular = cell.pluginField("mobileTypeVisible", readonly)
        val hideOnWifi = flows.flag(10)
        val separate = flows.flag(SEPARATE)

        // Read the unmodified regular state, not its hooked getter: move only an eligible label.
        flows.hook(cell, "getMobileTypeSingleVisible") { owner, native ->
            flows.combine5(checkNotNull(regular.get(owner)), checkNotNull(wifi.get(owner)), hideOnWifi, separate) {
                    single, normal, connected, hide, move ->
                (single == true || (move == true && normal == true)) && !(connected == true && hide == true)
            }(native)
        }
        flows.hook(cell, "getMobileTypeVisible") { owner, native ->
            flows.combine4(checkNotNull(wifi.get(owner)), hideOnWifi, separate) { normal, connected, hide, move ->
                normal == true && move != true && !(connected == true && hide == true)
            }(native)
        }
        installFeature("mobile badge layout") { installBadges(loader) }
    }

    private fun installBadges(loader: ClassLoader) {
        val rowType = loader.loadClass("$STATUS_BAR.views.MobileSignalAnimatorContainer")
        val signalType = loader.loadClass("$STATUS_BAR.views.MobileSignalAnimatorView")
        val labelType = loader.loadClass("$STATUS_BAR.views.MobileSignalAnimatorTextView")
        val config = loader.loadClass("com.miui.utils.configs.MiuiConfigs")
        val weight = config.pluginField("sMiproTypefaceWght500", Typeface::class.java, static = true)
        val applyFont = config.pluginMethod("applyStatusBarTypeface", Void.TYPE, Typeface::class.java, Array<TextView>::class.java, static = true)
        val binder = loader.loadClass("$SIGNAL_PIPELINE.mobile.ui.binder.MiuiMobileIconBinder")
        val update = binder.pluginMethod("access\$bind\$updateMobileLayoutParams", Void.TYPE, TextView::class.java,
            loader.loadClass("com.miui.systemui.statusbar.views.MobileTypeDrawable"), ViewGroup::class.java,
            loader.loadClass("$MOBILE_MODELS.MiuiMobileIconViewModel"), ImageView::class.java, ImageView::class.java, static = true)
        val labels = WeakHashMap<TextView, Typeface?>()

        fun render(label: TextView) {
            val row = label.parent as? ViewGroup ?: return
            val index = row.indexOfChild(label)
            val enabled = State.enb(SEPARATE)
            // The native pair is adjacent, label first. Swap only these two siblings.
            val rtl = if (row.isLayoutDirectionResolved) row.layoutDirection else row.resources.configuration.layoutDirection
            val after = enabled && rtl != View.LAYOUT_DIRECTION_RTL
            val adjacent = index + if (after) 1 else -1
            if (signalType.isInstance(row.getChildAt(adjacent))) {
                val params = label.layoutParams
                row.removeViewAt(index)
                row.addView(label, adjacent, params)
            }
            if (enabled) applyFont.invoke(null, weight.get(null), arrayOf(label))
            else label.typeface = labels[label]
        }

        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(rowType.pluginMethod("onFinishInflate", Void.TYPE)) { chain ->
                val result = chain.proceed()
                val row = chain.thisObject as ViewGroup
                for (i in 0 until row.childCount) {
                    val label = row.getChildAt(i) as? TextView ?: continue
                    if (!labelType.isInstance(label) || !signalType.isInstance(row.getChildAt(i + 1))) continue
                    labels[label] = label.typeface
                    if (State.enb(SEPARATE)) render(label)
                    break
                }
                result
            }
            // Theme and density changes reapply the host clock appearance to the label.
            link(update) { chain ->
                val label = chain.getArg(0) as TextView
                val tracked = labels.containsKey(label)
                if (tracked && State.enb(SEPARATE)) label.typeface = labels[label]
                val result = chain.proceed()
                if (tracked) {
                    labels[label] = label.typeface
                    if (State.enb(SEPARATE)) render(label)
                }
                result
            }
            labels.observeSetting(SEPARATE) { it.keys.toList().forEach(::render) }
        }
    }
}
