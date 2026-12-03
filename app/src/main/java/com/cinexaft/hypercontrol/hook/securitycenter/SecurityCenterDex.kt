package com.cinexaft.hypercontrol.hook.securitycenter

import android.content.Context
import android.os.Build
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.util.Properties

/**
 * Per-build cache for the few obfuscated Security Center targets that need DexKit.
 *
 * The scan over the 80 MB APK costs about a second, so it runs once per installed build on a
 * background thread and its result (including "nothing found") is stored next to the app cache.
 * Later process starts read the file and never open DexKit. The stamp covers the APK path, size,
 * modification time and the build fingerprint, because system APKs keep their path across an OTA.
 */
internal object SecurityCenterDex {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val STAMP = "stamp"

    /** Delivers the descriptors of [name]: at once from a valid cache, else after a background scan. */
    fun resolve(
        context: Context,
        name: String,
        scan: (DexKitBridge) -> Map<String, String>,
        consume: (Map<String, String>) -> Unit,
    ) {
        val apk = context.applicationInfo?.sourceDir ?: return
        val file = File(context.cacheDir, "hypercontrol_dex_$name.properties")
        val stamp = stamp(apk)
        val cached = read(file, stamp)
        if (cached != null) {
            consume(cached)
            return
        }
        Thread({
            try {
                Entry.loadDexKitLibrary()
                val found = DexKitBridge.create(apk).use(scan)
                write(file, stamp, found)
                consume(found)
            } catch (error: Throwable) {
                Log.w(TAG, "DexKit scan failed: $name", error)
            }
        }, "HC-DexScan").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun stamp(apk: String): String {
        val file = File(apk)
        return "$apk|${file.length()}|${file.lastModified()}|${Build.FINGERPRINT}"
    }

    private fun read(file: File, stamp: String): Map<String, String>? = try {
        if (!file.isFile) null else Properties().apply { file.inputStream().use { load(it) } }.let { props ->
            if (props.getProperty(STAMP) != stamp) null
            else props.stringPropertyNames().filter { it != STAMP }.associateWith { props.getProperty(it) }
        }
    } catch (error: Throwable) {
        Log.w(TAG, "DexKit cache unreadable: ${file.name}", error)
        null
    }

    private fun write(file: File, stamp: String, values: Map<String, String>) {
        try {
            val props = Properties().apply {
                setProperty(STAMP, stamp)
                values.forEach { (key, value) -> setProperty(key, value) }
            }
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.outputStream().use { props.store(it, null) }
            if (!temp.renameTo(file)) Log.w(TAG, "DexKit cache not replaced: ${file.name}")
        } catch (error: Throwable) {
            Log.w(TAG, "DexKit cache not written: ${file.name}", error)
        }
    }
}
