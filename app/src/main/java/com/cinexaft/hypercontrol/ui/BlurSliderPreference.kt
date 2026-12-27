package com.cinexaft.hypercontrol.ui

import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.provider.Settings.Global
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar as AndroidSeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.preference.EditTextPreference.OnBindEditTextListener
import androidx.preference.Preference as AndroidPreference
import androidx.preference.PreferenceViewHolder
import com.android.settingslib.miuisettings.preference.EditTextPreference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.ModuleStrings
import miuix.androidbasewidget.widget.SeekBar as MiuixSeekBar
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Native MIUIX EditTextPreference backed by the host's miuix_preference_widget_seekbar layout.
 * Dragging the exposed slider updates blur strength directly; tapping the header opens the
 * standard EditTextPreference input dialog (0-100 or blank for system default).
 */
internal class BlurSliderPreference(private val page: Page) :
    EditTextPreference(page.context),
    AndroidPreference.OnPreferenceChangeListener,
    OnBindEditTextListener,
    SettingRow {

    private class BoundViews(
        val valueView: TextView?,
        val seekBar: MiuixSeekBar,
        val tickOverlay: TickOverlayDrawable,
    )

    override val settingKey = State.cfg(State.key(State.CC_BLUR))
    private val resolver = page.context.contentResolver
    private val resources = page.resources
    private val label = page.text(R.string.hc_control_center_blur)
    private val defaultLabel = page.text(R.string.hc_default)
    private val hintText = page.text(R.string.hc_blur_hint)
    private val hostRes = page.context.resources
    private val seekbarId = hostRes.getIdentifier("seekbar", "id", Targets.SETTINGS)
    private val seekbarValueId = hostRes.getIdentifier("seekbar_value", "id", Targets.SETTINGS)
    private val widgetTextLayout = hostRes.getIdentifier("miuix_preference_widget_text", "layout", Targets.SETTINGS)
    private val arrowDrawableId = hostRes.getIdentifier("miuix_appcompat_intent_arrow_right", "drawable", Targets.SETTINGS)

    private var customPercent: Int? = null
    private var dragging = false
    private var lastTickStep = 20
    private var boundRef: WeakReference<BoundViews>? = null

    init {
        key = State.key(State.CC_BLUR)
        isPersistent = false
        setTitle(label)
        setDialogTitle(label)
        setPositiveButtonText(page.text(R.string.hc_save))
        setNegativeButtonText(page.text(R.string.hc_cancel))
        setIconSpaceReserved(false)
        val seekbarLayout = hostRes.getIdentifier("miuix_preference_widget_seekbar", "layout", Targets.SETTINGS)
        if (seekbarLayout != 0) layoutResource = seekbarLayout
        setOnPreferenceChangeListener(this)
        setOnBindEditTextListener(this)
    }

    private fun displayValue(percent: Int? = customPercent): String =
        percent?.let { "$it%" } ?: defaultLabel

    private fun syncBoundViews(percent: Int? = customPercent) {
        val bound = boundRef?.get() ?: return
        bound.valueView?.text = displayValue(percent)
        if (!dragging) {
            val target = percent ?: 100
            if (bound.seekBar.progress != target) {
                bound.seekBar.setOnSeekBarChangeListener(null)
                bound.seekBar.progress = target
                bound.seekBar.setOnSeekBarChangeListener(seekListener)
            }
            bound.tickOverlay.invalidateSelf()
        }
    }

    private val seekListener = object : AndroidSeekBar.OnSeekBarChangeListener {
        override fun onStartTrackingTouch(bar: AndroidSeekBar) {
            dragging = true
            lastTickStep = bar.progress / 5
            bar.parent?.requestDisallowInterceptTouchEvent(true)
        }

        override fun onProgressChanged(bar: AndroidSeekBar, progress: Int, fromUser: Boolean) {
            if (!fromUser) return
            val tick = ((progress + TICK_INTERVAL / 2) / TICK_INTERVAL * TICK_INTERVAL)
                .coerceIn(0, bar.max)
            val snapped = if (kotlin.math.abs(progress - tick) <= SNAP_DISTANCE) tick else progress
            if (snapped != progress) bar.progress = snapped
            val bound = boundRef?.get()
            bound?.valueView?.text = "$snapped%"
            bound?.tickOverlay?.invalidateSelf()
            val step = snapped / 5
            if (step != lastTickStep) {
                lastTickStep = step
                bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        override fun onStopTrackingTouch(bar: AndroidSeekBar) {
            dragging = false
            bar.parent?.requestDisallowInterceptTouchEvent(false)
            persist(bar.progress)
        }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val root = holder.itemView
        var bound = root.getTag(TAG_BOUND_VIEWS) as? BoundViews
        if (bound == null) {
            val seekBar = (if (seekbarId != 0) holder.findViewById(seekbarId) else null) as? MiuixSeekBar ?: return
            if (seekbarValueId != 0) holder.findViewById(seekbarValueId)?.visibility = View.GONE
            seekBar.max = 100
            (seekBar.parent as? View)?.apply {
                isClickable = true
                isFocusable = false
            }

            val dp = context.resources.displayMetrics.density
            val nightMode = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val tickOverlay = TickOverlayDrawable(seekBar, dp, nightMode)
            tickOverlay.setBounds(0, 0, seekBar.width, seekBar.height)
            seekBar.overlay.add(tickOverlay)
            seekBar.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                tickOverlay.setBounds(0, 0, right - left, bottom - top)
            }
            val titleView = holder.findViewById(android.R.id.title) as? TextView
            val topRow = titleView?.parent as? LinearLayout
            var valueView: TextView? = null
            if (topRow != null) {
                titleView.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
                valueView = if (widgetTextLayout != 0) {
                    runCatching {
                        LayoutInflater.from(context).inflate(widgetTextLayout, topRow, false) as? TextView
                    }.getOrNull()
                } else null
                if (valueView == null) {
                    valueView = TextView(context).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        val tv = TypedValue()
                        if (context.theme.resolveAttribute(android.R.attr.textColorSecondary, tv, true)) {
                            setTextColor(if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data)
                        }
                    }
                }
                valueView.apply {
                    setPadding(0, 0, 0, 0)
                    fontFeatureSettings = "tnum"
                    setSingleLine(true)
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                }
                topRow.addView(
                    valueView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = (12f * dp + 0.5f).toInt()
                        marginEnd = (6f * dp + 0.5f).toInt()
                    },
                )
                if (arrowDrawableId != 0) {
                    topRow.addView(
                        ImageView(context).apply {
                            setImageDrawable(context.getDrawable(arrowDrawableId))
                        },
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                }
            }

            bound = BoundViews(valueView, seekBar, tickOverlay)
            root.setTag(TAG_BOUND_VIEWS, bound)
        }
        boundRef = WeakReference(bound)
        bound.seekBar.setOnSeekBarChangeListener(null)
        bound.seekBar.progress = customPercent ?: 100
        bound.seekBar.setOnSeekBarChangeListener(seekListener)
        bound.valueView?.text = displayValue()
        bound.tickOverlay.invalidateSelf()
    }

    override fun applyRawValue(raw: String?) {
        if (dragging) return
        val parsed = raw?.toIntOrNull()?.takeIf { it in 0..100 }
        customPercent = parsed
        val nextText = parsed?.toString().orEmpty()
        if (text != nextText) setText(nextText)
        if (summary != null) summary = null
        isEnabled = true
        syncBoundViews(parsed)
    }

    override fun applyReadError() {
        isEnabled = false
        summary = ModuleStrings.get(resources, R.string.hc_read_failed)
    }

    override fun refresh() {
        UiExecutor.runAsync {
            val result = try {
                Global.getString(resolver, settingKey)
            } catch (error: Throwable) {
                Log.w("HyperControl", "Cannot read $settingKey", error)
                READ_ERR
            }
            UiExecutor.runUi {
                if (result === READ_ERR) applyReadError()
                else applyRawValue(result as? String)
            }
        }
    }

    override fun onBindEditText(editText: EditText) {
        editText.inputType = InputType.TYPE_CLASS_NUMBER
        editText.setSingleLine(true)
        editText.hint = hintText
        editText.setSelection(editText.text?.length ?: 0)
    }

    override fun onPreferenceChange(preference: AndroidPreference, value: Any?): Boolean {
        if (value !is String) return false
        val trimmed = value.trim()
        val percent = trimmed.toIntOrNull()
        val message = if (trimmed.isNotEmpty() && (percent == null || percent !in 0..100)) {
            R.string.hc_blur_hint
        } else {
            try {
                val saved = if (percent == null) Global.putString(resolver, settingKey, null)
                else Global.putInt(resolver, settingKey, percent)
                if (saved) {
                    customPercent = percent
                    syncBoundViews(percent)
                    return true
                }
            } catch (error: Throwable) {
                Log.w("HyperControl", "Cannot save $settingKey", error)
            }
            R.string.hc_blur_failed
        }
        Toast.makeText(context, ModuleStrings.get(resources, message), Toast.LENGTH_LONG).show()
        return false
    }

    private fun persist(next: Int?) {
        customPercent = next
        val nextText = next?.toString().orEmpty()
        if (text != nextText) setText(nextText)
        syncBoundViews(next)
        UiExecutor.runAsync {
            val ok = try {
                if (next == null) Global.putString(resolver, settingKey, null)
                else Global.putInt(resolver, settingKey, next)
            } catch (error: Throwable) {
                Log.w("HyperControl", "Cannot save $settingKey", error)
                false
            }
            if (!ok) {
                UiExecutor.runUi {
                    Toast.makeText(context, ModuleStrings.get(resources, R.string.hc_blur_failed), Toast.LENGTH_LONG).show()
                    refresh()
                }
            }
        }
    }

    /** Draws four evenly spaced divider dots inside the MIUIX capsule track, fading under the thumb. */
    private class TickOverlayDrawable(
        private val seekBar: MiuixSeekBar,
        dp: Float,
        nightMode: Boolean,
    ) : Drawable() {
        private val dotRadius = 2.2f * dp
        private val fadeMargin = 4f * dp
        private val activeColor = 0x73FFFFFF
        private val inactiveColor = if (nightMode) 0x4DFFFFFF else 0x33000000
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val width = seekBar.width
            val height = seekBar.height
            if (width <= 0 || height <= 0) return
            val progBounds = seekBar.progressDrawable?.bounds
            val trackLeft: Float
            val trackRight: Float
            val centerY: Float
            val trackRadius: Float
            if (progBounds != null && !progBounds.isEmpty) {
                trackLeft = progBounds.left.toFloat()
                trackRight = progBounds.right.toFloat()
                val top = progBounds.top.toFloat()
                val bottom = progBounds.bottom.toFloat()
                centerY = (top + bottom) * 0.5f
                trackRadius = (bottom - top) * 0.5f
            } else {
                trackLeft = seekBar.paddingLeft.toFloat()
                trackRight = (width - seekBar.paddingRight).toFloat()
                centerY = height * 0.5f
                trackRadius = (height - seekBar.paddingTop - seekBar.paddingBottom) * 0.5f
            }
            val startX = trackLeft + trackRadius
            val endX = trackRight - trackRadius
            val travel = endX - startX
            if (travel <= 0f) return

            val max = seekBar.max.coerceAtLeast(1)
            val fraction = seekBar.progress.toFloat() / max.toFloat()
            val isRtl = seekBar.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val thumbX = if (isRtl) endX - travel * fraction else startX + travel * fraction
            val thumbHideRadius = trackRadius * 0.92f + dotRadius

            for (tick in TICK_FRACTIONS) {
                val dotX = if (isRtl) endX - travel * tick else startX + travel * tick
                val dist = abs(dotX - thumbX)
                val endpoint = tick == 0f || tick == 1f
                if (!endpoint && dist <= thumbHideRadius) continue
                val fade = if (endpoint) 1f else ((dist - thumbHideRadius) / fadeMargin).coerceIn(0f, 1f)
                val active = if (isRtl) dotX > thumbX else dotX < thumbX
                val baseColor = if (active) activeColor else inactiveColor
                val baseAlpha = (baseColor ushr 24) and 0xFF
                paint.color = (baseColor and 0x00FFFFFF) or ((baseAlpha * fade).toInt() shl 24)
                canvas.drawCircle(dotX, centerY, dotRadius, paint)
            }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private companion object {
        private const val TAG_BOUND_VIEWS = 0x48430010
        private const val TICK_INTERVAL = 25
        private const val SNAP_DISTANCE = 3
        private val READ_ERR = Any()
        private val TICK_FRACTIONS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    }
}
