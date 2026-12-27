package com.cinexaft.hypercontrol.hook.systemui

import android.content.Context
import android.media.AudioDeviceInfo
import android.util.Base64
import java.security.MessageDigest

/** SystemUI's own private store. Do not expose device names or addresses via Settings.Global. */
internal class DeviceEffectMemory(context: Context) {
    private val prefs = context.createDeviceProtectedStorageContext()
        .getSharedPreferences("hypercontrol_audio_v1", Context.MODE_PRIVATE)

    fun saved(key: String): String? = prefs.getString(key, null)

    fun remember(key: String, effect: String) {
        if (saved(key) != effect) prefs.edit().putString(key, effect).apply()
    }

    companion object {
        const val SPEAKER = "speaker"

        // Null means the media route isn't one we manage (e.g. HDMI, cast, hearing aid).
        fun route(device: AudioDeviceInfo): String? {
            val id = when (device.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> return SPEAKER
                // An analog jack supplies no stable headset identifier.
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> return "wired"
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "usb:${device.productName}"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> {
                    val address = device.address
                    if (address.isBlank() || address == "02:00:00:00:00:00" || address == "00:00:00:00:00:00") {
                        "bt-name:${device.productName}"
                    } else "bt:$address"
                }
                else -> return null
            }
            val bytes = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
        }
    }
}
