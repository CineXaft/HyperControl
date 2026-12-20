package com.cinexaft.hypercontrol.hook.securitycenter

import android.content.Context
import android.os.Build
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.io.File
import java.util.Properties

internal object SecurityCenterDex {
    private const val TAG = "HyperControl.SecurityCenter"
    private const val CACHE = "hypercontrol_dex_clipboard_toast.properties"
    private const val STAMP = "stamp"
    private const val CLASS_NAME = "class"

    fun resolve(context: Context, anchor: String, consume: (String) -> Unit) {
        val application = context.applicationContext ?: context
        Thread({
            try {
                val path = application.applicationInfo?.sourceDir ?: return@Thread
                val apk = File(path)
                val stamp = "$path|${apk.length()}|${apk.lastModified()}|${Build.FINGERPRINT}"
                val cache = runCatching { application.cacheDir }.getOrNull()?.let { File(it, CACHE) }
                val cached = cache?.let { readCache(it, stamp) }
                if (cached != null) {
                    // A stamp without a class records a missing or ambiguous target.
                    cached.getProperty(CLASS_NAME)?.let(consume)
                    return@Thread
                }

                val owner = scan(path, anchor)
                if (cache != null) writeCache(cache, stamp, owner)
                if (owner != null) consume(owner)
            } catch (error: Throwable) {
                Log.w(TAG, "Clipboard resolution failed", error)
            }
        }, "HC-DexScan").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    private fun scan(path: String, anchor: String): String? {
        Entry.loadDK()
        val query = FindMethod.create().matcher(MethodMatcher.create().addEqString(anchor))
        return DexKitBridge.create(path).use { bridge ->
            var owner: String? = null
            for (method in bridge.findMethod(query)) {
                val name = method.className
                if (owner != null && name != owner) return@use null
                owner = name
            }
            owner
        }
    }

    private fun readCache(file: File, stamp: String): Properties? = try {
        if (!file.isFile) null else {
            val properties = Properties()
            file.inputStream().use { properties.load(it) }
            properties.takeIf { it.getProperty(STAMP) == stamp }
        }
    } catch (error: Exception) {
        Log.w(TAG, "Cannot read clipboard lookup cache", error)
        null
    }

    private fun writeCache(file: File, stamp: String, owner: String?) {
        try {
            val properties = Properties()
            properties.setProperty(STAMP, stamp)
            if (owner != null) properties.setProperty(CLASS_NAME, owner)
            // Several Security Center processes can miss the same cache simultaneously.
            val temporary = File.createTempFile(file.name, ".tmp", file.parentFile)
            try {
                temporary.outputStream().use { properties.store(it, null) }
                if (temporary.renameTo(file)) return
                Log.w(TAG, "Cannot replace clipboard lookup cache")
            } finally {
                temporary.delete()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Cannot write clipboard lookup cache", error)
        }
    }
}
