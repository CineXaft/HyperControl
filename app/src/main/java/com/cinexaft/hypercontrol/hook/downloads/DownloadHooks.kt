package com.cinexaft.hypercontrol.hook.downloads

import com.cinexaft.hypercontrol.base.Entry
import java.io.File
import java.io.IOException

object DownloadHooks {
    @JvmStatic
    fun install(classLoader: ClassLoader) {
        val configClass = "${Entry.Targets.DOWNLOADS}.config.XLConfig"
        val disabledDebugHook = Entry.Bindings.override(6, null)

        Entry.Bindings.hook(
            classLoader,
            configClass,
            "setDebug",
            Void.TYPE,
            disabledDebugHook,
            android.content.Context::class.java,
            Boolean::class.javaPrimitiveType!!,
            String::class.java,
        )
        Entry.Bindings.hook(
            classLoader,
            configClass,
            "setSoDebug",
            Void.TYPE,
            disabledDebugHook,
            Boolean::class.javaPrimitiveType!!,
            String::class.java,
        )
        Entry.Bindings.hook(
            classLoader,
            "${Entry.Targets.DOWNLOADS}.util.FileUtil",
            "createFile",
            File::class.java,
            io.github.libxposed.api.XposedInterface.ExceptionMode.PASSTHROUGH,
            { chain ->
                if (Entry.State.enb(6)) {
                    val path = chain.getArg(0) as? String
                    if (path != null && (path.contains("/.xlDownload/") || path.startsWith(".xlDownload/"))) {
                        throw IOException(".xlDownload is blocked")
                    }
                }
                chain.proceed()
            },
            String::class.java,
        )
    }
}
