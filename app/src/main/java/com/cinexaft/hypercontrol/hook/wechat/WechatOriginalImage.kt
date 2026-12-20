package com.cinexaft.hypercontrol.hook.wechat

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.SettingsHook
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

object WechatOriginalImage {
    private const val TAG = "HyperControl.WeChat"
    private const val AUTO_SELECT_ORIGINAL = 18
    private const val ALBUM_PREVIEW = "${Entry.Targets.WECHAT}.plugin.gallery.ui.AlbumPreviewUI"
    private const val IMAGE_PREVIEW = "${Entry.Targets.WECHAT}.plugin.gallery.ui.ImagePreviewUI"
    private const val SEND_RAW_IMAGE_EXTRA = "send_raw_img"
    private val activityClass = Activity::class.java
    private val intentClass = Intent::class.java
    private val integerClass = Int::class.javaPrimitiveType!!
    private val bundleClass = Bundle::class.java

    @JvmStatic
    fun install(classLoader: ClassLoader) {
        installPickerHook(classLoader)

        val previewHook = Hooker { chain ->
            if (Entry.State.enb(AUTO_SELECT_ORIGINAL)) {
                (chain.thisObject as? Activity)?.intent?.putExtra(SEND_RAW_IMAGE_EXTRA, true)
            }
            chain.proceed()
        }
        val albumHooked = installPreviewHook(classLoader, ALBUM_PREVIEW, previewHook)
        val imageHooked = installPreviewHook(classLoader, IMAGE_PREVIEW, previewHook)
        if (albumHooked && imageHooked) return

        installActivityFallback(
            "startActivity",
            emptyArray(),
            albumHooked,
            imageHooked,
        )
        installActivityFallback(
            "startActivity",
            arrayOf(bundleClass),
            albumHooked,
            imageHooked,
        )
        installActivityFallback(
            "startActivityForResult",
            arrayOf(integerClass),
            albumHooked,
            imageHooked,
        )
        installActivityFallback(
            "startActivityForResult",
            arrayOf(integerClass, bundleClass),
            albumHooked,
            imageHooked,
        )
    }

    private fun installPickerHook(classLoader: ClassLoader) {
        val pickerClass = "${Entry.Targets.WECHAT}.ui.chatting.h4"
        val parameters = arrayOf(
            Boolean::class.javaPrimitiveType!!,
            integerClass,
            integerClass,
            integerClass,
            integerClass,
            String::class.java,
            String::class.java,
            intentClass,
        )
        val pickerMethod = Entry.Hooks.sig(classLoader, pickerClass, "Y", parameters, Void.TYPE) ?: return
        Entry.Hooks.install(pickerMethod) { chain ->
            if (!Entry.State.enb(AUTO_SELECT_ORIGINAL)) return@install chain.proceed()
            val arguments = chain.args.toTypedArray()
            val originalIntent = arguments[7] as? Intent
            arguments[7] = (originalIntent?.let(::Intent) ?: Intent())
                .putExtra(SEND_RAW_IMAGE_EXTRA, true)
            chain.proceed(arguments)
        }
    }

    private fun installPreviewHook(
        classLoader: ClassLoader,
        className: String,
        hook: Hooker,
    ): Boolean {
        val method = Entry.Hooks.sig(classLoader, className, "initView", emptyArray(), Void.TYPE) ?: return false
        if (!activityClass.isAssignableFrom(method.declaringClass) || Modifier.isStatic(method.modifiers)) {
            return false
        }
        return Entry.Hooks.install(method, hook, TAG)
    }

    private fun installActivityFallback(
        methodName: String,
        extraParameters: Array<Class<*>>,
        albumHooked: Boolean,
        imageHooked: Boolean,
    ) {
        val parameters = arrayOf<Class<*>>(intentClass) + extraParameters
        val method = try {
            activityClass.getDeclaredMethod(methodName, *parameters)
        } catch (error: ReflectiveOperationException) {
            Log.w(TAG, "Activity fallback unavailable: $methodName", error)
            return
        }
        val fallbackHook = Hooker { chain ->
            if (Entry.State.enb(AUTO_SELECT_ORIGINAL)) {
                val intent = chain.getArg(0) as? Intent
                val target = intent?.component?.className
                val shouldMarkOriginal = (!albumHooked && target == ALBUM_PREVIEW) ||
                    (!imageHooked && target == IMAGE_PREVIEW)
                if (shouldMarkOriginal) intent?.putExtra(SEND_RAW_IMAGE_EXTRA, true)
            }
            chain.proceed()
        }
        try {
            SettingsHook.Reflect.hook(method, fallbackHook)
        } catch (error: Throwable) {
            Log.w(TAG, "Activity fallback hook failed: $methodName", error)
        }
    }
}
