package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.drawable.GradientDrawable
import android.telephony.SubscriptionManager
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue.COMPLEX_UNIT_DIP
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

internal object ControlCenterCarrierHook {
    private const val ROWS = 39
    private const val SHADE = "${Targets.SYSTEM_UI}.controlcenter.shade"

    fun install(loader: ClassLoader) {
        val header = loader.loadClass("$SHADE.ControlCenterHeaderController")
        val dateField = header.pluginField("dateView", TextView::class.java)
        val policy = loader.loadClass("$STATUS_BAR.policy.MiuiCarrierTextController")
        val carrier = loader.loadClass("$SHADE.ControlCenterCarrierText")
        val controller = carrier.pluginField("carrierTextController", policy)
        val names = policy.pluginField("mCurrentCarrier", Array<String>::class.java)
        val airplane = policy.pluginField("mAirplane", java.lang.Boolean.TYPE)
        val icons = loader.loadClass("$STATUS_BAR.views.MiuiStatusIconContainer")
        val ignored = icons.pluginField("ignoredSlots", List::class.java)
        val mobile = loader.loadClass("$SIGNAL_PIPELINE.mobile.ui.view.ModernStatusBarMobileView")
        val subId = mobile.pluginField("subId", Integer.TYPE)
        var current = WeakReference<TextView>(null)
        var active: Rows? = null
        var fraction = 0f

        // Rebuild only when the SIMs, carrier names, settings or header change.
        val refresh = Runnable {
            active?.restore()
            active = null
            val date = current.get() ?: return@Runnable
            if (!State.enb(ROWS) || !date.isAttachedToWindow || date.visibility != View.VISIBLE) return@Runnable
            try {
                val root = date.parent as? ViewGroup ?: return@Runnable
                val carriers = root.child<View>("normal_control_center_carrier_layout") ?: return@Runnable
                val source = controller.get(carriers.child<View>("normal_control_center_carrier_view") ?: return@Runnable)
                if (airplane.getBoolean(source)) return@Runnable
                val operators = names.get(source) as Array<*>
                val bar = root.child<View>("normal_control_center_status_bar") ?: return@Runnable
                val group = bar.child<ViewGroup>("statusIcons") ?: return@Runnable
                val data = SubscriptionManager.getActiveDataSubscriptionId()
                val sims = linkedMapOf<Int, Sim>()
                for (i in 0 until group.childCount) {
                    val view = group.getChildAt(i)
                    if (!mobile.isInstance(view)) continue
                    val id = subId.getInt(view)
                    val slot = SubscriptionManager.getSlotIndex(id)
                    val name = operators.getOrNull(slot) as? String ?: continue
                    if (name.isBlank()) continue
                    val signal = view.child<ImageView>("mobile_signal") ?: return@Runnable
                    sims[slot] = Sim(view, signal, view.child("mobile_type_single"), slot, name, id == data)
                }
                if (sims.size !in 1..2 || sims.size != operators.count { it is String && it.isNotBlank() }) return@Runnable
                @Suppress("UNCHECKED_CAST")
                val rows = Rows(root, date, carriers, group, ignored.get(group) as MutableList<String>,
                    sims.values.sortedByDescending { it.primary })
                active = rows
                rows.show(fraction)
            } catch (error: Exception) {
                active?.restore()
                active = null
                Log.w("HyperControl.SystemUI", "Keeping native header", error)
            }
        }
        fun schedule() {
            val date = current.get() ?: return
            date.removeCallbacks(refresh)
            if (date.isAttachedToWindow && (active != null || State.enb(ROWS))) date.post(refresh)
        }
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = schedule()
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(refresh)
                active?.restore()
                active = null
            }
        }
        val callback = loader.loadClass("$SHADE.ControlCenterHeaderExpandController\$controlCenterCallback\$1")
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(header.pluginMethod("updateDateVisibility", Void.TYPE)) { chain ->
                chain.proceed().also {
                    val date = dateField.get(chain.thisObject) as TextView
                    if (current.get() !== date) {
                        current.get()?.let { it.removeOnAttachStateChangeListener(attach); attach.onViewDetachedFromWindow(it) }
                        current = WeakReference(date)
                        date.addOnAttachStateChangeListener(attach)
                    }
                    schedule()
                }
            }
            link(policy.pluginMethod("updateCarrierText", Void.TYPE)) { chain -> chain.proceed().also { schedule() } }
            for (event in listOf("onViewAdded", "onViewRemoved")) {
                link(icons.pluginMethod(event, Void.TYPE, View::class.java)) { chain ->
                    chain.proceed().also { if (mobile.isInstance(chain.getArg(0))) schedule() }
                }
            }
            link(callback.pluginMethod("onExpansionChanged", Void.TYPE, java.lang.Float.TYPE)) { chain ->
                chain.proceed().also {
                    fraction = ((chain.getArg(0) as Float) * 4f).coerceIn(0f, 1f)
                    active?.split(fraction)
                }
            }
            link(callback.pluginMethod("onVisibleChanged", Void.TYPE, java.lang.Boolean.TYPE)) { chain ->
                chain.proceed().also {
                    if (chain.getArg(0) == true) schedule() else {
                        fraction = 0f
                        active?.split(0f)
                    }
                }
            }
            for (key in listOf(ROWS, State.SIM1_TXT, State.SIM2_TXT)) State.on(key) { schedule() }
        }
    }

    private inline fun <reified T : View> View.child(name: String): T? =
        findViewById<T>(resources.getIdentifier(name, "id", Targets.SYSTEM_UI))

    private class Sim(val view: View, val signal: ImageView, val type: TextView?,
                      val slot: Int, val name: String, val primary: Boolean) {
        val alpha = view.transitionAlpha
        val icon = ImageView(view.context)
        lateinit var text: TextView
        private var previous: android.graphics.drawable.Drawable? = null
        private var network: CharSequence? = null
        private var color: Int? = null

        fun sync(tint: Int) {
            val source = signal.drawable
            if (source !== previous || color != tint || source?.level != icon.drawable?.level) {
                previous = source
                color = tint
                icon.setImageDrawable(source?.constantState?.newDrawable(view.resources)?.mutate()?.apply {
                    level = source.level
                    setTint(tint)
                })
            }
            val value = type?.text
            if (text.text.isEmpty() || !TextUtils.equals(value, network)) {
                network = value?.toString()
                text.text = if (value.isNullOrBlank()) name else "$name $value"
            }
        }
    }

    // Let SystemUI keep ownership of the clock, carrier callbacks and mobile pipeline views.
    private class Rows(val root: ViewGroup, val date: TextView, val carriers: View, val group: ViewGroup,
                       val slots: MutableList<String>, val sims: List<Sim>) : ViewTreeObserver.OnPreDrawListener {
        private val dp = date.resources.displayMetrics.density
        private fun px(value: Int) = (value * dp).roundToInt()
        private val column = LinearLayout(date.context).apply { orientation = LinearLayout.VERTICAL }
        private val originals = listOf(date, carriers).associateWith { it.transitionAlpha to it.importantForAccessibility }
        private val minimum = date.minimumWidth
        private val clickable = date.isClickable
        private val addSlot = "mobile" !in slots
        private val system = group.parent as ViewGroup
        private val area = system.parent as ViewGroup
        private val fake = root.child<View>("normal_fake_control_center_status_bar")
            ?.child<View>("battery")?.parent?.parent as? View
        private val clip = area.clipChildren
        private val fakeY = fake?.translationY ?: 0f
        private val systemY = system.translationY
        private val iconsX = group.translationX
        private val iconsY = group.translationY
        private var progress = 0f

        fun show(fraction: Float) {
            val layout = date.resources.getIdentifier("control_center_carrier_text", "layout", Targets.SYSTEM_UI)
            for (sim in sims) {
                val row = LinearLayout(date.context).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(sim.icon, px(19), px(19))
                row.addView(TextView(date.context).apply {
                    text = State.simLabel(sim.slot)
                    setTextColor(date.textColors)
                    setTextSize(COMPLEX_UNIT_DIP, 10f)
                    gravity = Gravity.CENTER
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(px(2), 0, px(2), 0)
                    maxWidth = px(43)
                    background = GradientDrawable().apply { cornerRadius = 2 * dp; setStroke(px(1), date.textColors) }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(px(5), 0, px(5), 0) })
                // Inflate the host's merge layout to inherit its carrier typeface, colors and text style.
                LayoutInflater.from(date.context).inflate(layout, row, true)
                sim.text = checkNotNull(row.child<TextView>("carrier_text")).apply {
                    visibility = View.VISIBLE
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                }
                sim.sync(date.currentTextColor)
                column.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, px(23))
            }
            root.addView(column, date.maxWidth, WRAP_CONTENT)
            date.minimumWidth = date.maxWidth
            date.isClickable = false
            for (view in originals.keys) {
                view.transitionAlpha = 0f
                view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            if (addSlot) slots.add("mobile")
            for (sim in sims) sim.view.transitionAlpha = 0f
            group.requestLayout()
            root.viewTreeObserver.addOnPreDrawListener(this)
            split(fraction)
        }

        override fun onPreDraw(): Boolean {
            if (!date.isShown) return true
            column.x = date.x
            column.y = date.y + (date.height - column.height) / 2f
            column.alpha = date.alpha
            for (sim in sims) sim.sync(date.currentTextColor)
            if (progress > 0f) split(progress)
            return true
        }

        fun split(value: Float) {
            if (sims.size != 2) return
            progress = value
            val gap = px(23) * value
            area.clipChildren = clip && value == 0f
            system.translationY = systemY - gap / 2
            fake?.translationY = fakeY - gap / 2
            group.translationY = iconsY + gap
            val edge = if (system.layoutDirection == View.LAYOUT_DIRECTION_RTL) system.paddingEnd - group.left
                       else system.width - system.paddingEnd - group.right
            group.translationX = iconsX + edge * value
        }

        fun restore() {
            root.viewTreeObserver.removeOnPreDrawListener(this)
            split(0f)
            root.removeView(column)
            date.minimumWidth = minimum
            date.isClickable = clickable
            for ((view, original) in originals) {
                view.transitionAlpha = original.first
                view.importantForAccessibility = original.second
            }
            for (sim in sims) sim.view.transitionAlpha = sim.alpha
            if (addSlot) slots.remove("mobile")
            group.requestLayout()
        }
    }
}
