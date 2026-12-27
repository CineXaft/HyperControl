package com.cinexaft.hypercontrol.hook.systemui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.hook.systemui.DeviceEffectMemory.Companion.SPEAKER

/** Observe the media output, not Bluetooth pairing or the microphone used in a call. */
internal class HeadsetEffectSwitch private constructor(private val context: Context) {
    companion object {
        private const val TAG = "HyperControl.Audio"
        private const val EFFECT_CHANGED = "miui.intent.action.ACTION_AUDIO_EFFECT_CHANGED"
        private var registered = false

        @JvmStatic @Synchronized fun install(context: Context) {
            if (registered) return
            registered = true
            val main = Handler(Looper.getMainLooper())
            main.post {
                val controller = HeadsetEffectSwitch(context.applicationContext ?: context)
                State.on(State.HEADSET_AUTO) { controller.configure() }
                State.on(State.DEVICE_EFFECT) { controller.configure() }
                controller.configure()
            }
        }
    }

    private var monitor: Monitor? = null

    // Only the SystemUI main process owns a monitor, and only while at least one option is on.
    private fun configure() {
        val enabled = State.enb(State.HEADSET_AUTO) || State.enb(State.DEVICE_EFFECT)
        if (enabled && monitor != null) return
        monitor?.stop()
        monitor = null
        if (!enabled) return
        runCatching {
            val audio = checkNotNull(context.getSystemService(AudioManager::class.java))
            val effects = NativeAudioEffects(context)
            val next = Monitor(audio, effects)
            monitor = next
            next.start()
        }.onFailure {
            monitor?.stop()
            monitor = null
            Log.w(TAG, "Native sound effects unavailable", it)
        }
    }

    private inner class Monitor(private val audio: AudioManager, private val effects: NativeAudioEffects) {
        private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        private val memory by lazy { DeviceEffectMemory(context) }
        private var previous: String? = null
        private val thread = HandlerThread("HC-Audio").apply { start() }
        private val worker = Handler(thread.looper)
        @Volatile private var stopped = false
        private val settle = Runnable {
            if (!stopped) runCatching { update() }.onFailure { Log.w(TAG, "Keeping native sound effect", it) }
        }

        // Let the host finish its own category-based restoration first. Coalesce add/remove pairs.
        private fun schedule() {
            worker.removeCallbacks(settle)
            worker.postDelayed(settle, 650L)
        }

        private val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = schedule()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = schedule()
        }
        private val settings = object : ContentObserver(worker) {
            override fun onChange(selfChange: Boolean) = schedule()
        }
        private val events = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = schedule()
        }

        fun start() {
            audio.registerAudioDeviceCallback(devices, worker)
            for (key in arrayOf("effect_implementer", "last_device")) {
                context.contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, settings)
            }
            val filter = IntentFilter(EFFECT_CHANGED).apply {
                addAction(Intent.ACTION_USER_UNLOCKED)
                addAction("android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED")
                addAction("android.bluetooth.action.LE_AUDIO_ACTIVE_DEVICE_CHANGED")
            }
            // No broadcast extras are trusted. Always re-read the actual output and effect.
            context.registerReceiver(events, filter, null, worker, Context.RECEIVER_EXPORTED)
            schedule()
        }

        fun stop() {
            stopped = true
            runCatching { audio.unregisterAudioDeviceCallback(devices) }
            runCatching { context.contentResolver.unregisterContentObserver(settings) }
            runCatching { context.unregisterReceiver(events) }
            worker.removeCallbacksAndMessages(null)
            thread.quitSafely()
        }

        private fun route(): String? {
            val outputs = try {
                audio.getAudioDevicesForAttributes(media)
            } catch (_: NoSuchMethodError) {
                // Older hosts expose connected outputs only. Never guess between two headsets.
                val connected = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                val headsets = connected.filter { DeviceEffectMemory.route(it)?.let { key -> key != SPEAKER } == true }
                if (headsets.isNotEmpty()) headsets else connected.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            }
            return outputs.singleOrNull()?.let(DeviceEffectMemory::route)
        }

        private fun update() {
            val auto = State.enb(State.HEADSET_AUTO)
            val remember = State.enb(State.DEVICE_EFFECT)
            if (!auto && !remember) return
            val key = route() ?: return
            val active = effects.read() ?: return
            val old = previous
            val target = when {
                old == key -> null // a user selection, not another connection
                key == SPEAKER -> if (old != null && auto) memory.saved(SPEAKER) else null
                else -> (if (remember) memory.saved(key) else null) ?: if (auto) "none" else null
            }
            if (stopped || auto != State.enb(State.HEADSET_AUTO) || remember != State.enb(State.DEVICE_EFFECT)
                || route() != key) return
            previous = key
            if (target != null && target != active) {
                if (!effects.apply(target)) Log.i(TAG, "Effect not available on this route: $target")
                return
            }
            // A native effect change while the route stays the same is a new preference.
            if (key == SPEAKER && auto || key != SPEAKER && remember) memory.remember(key, active)
        }
    }
}
