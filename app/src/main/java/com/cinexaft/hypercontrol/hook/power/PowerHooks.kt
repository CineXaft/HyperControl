package com.cinexaft.hypercontrol.hook.power

import com.cinexaft.hypercontrol.base.Entry

object PowerHooks {
    @JvmStatic
    @Throws(ClassNotFoundException::class)
    fun install(classLoader: ClassLoader) {
        Entry.Bindings.hook(
            classLoader,
            "${Entry.Targets.POWER}.cloudcontrol.LocalUpdateUtils",
            "startCloudSyncData",
            Void.TYPE,
            Entry.Bindings.override(4, null),
            android.content.Context::class.java,
            Boolean::class.javaPrimitiveType!!,
        )
        Entry.Bindings.hook(
            classLoader,
            "miui.process.ProcessManager",
            "kill",
            Boolean::class.javaPrimitiveType!!,
            Entry.Bindings.override(3, java.lang.Boolean.FALSE),
            classLoader.loadClass("miui.process.ProcessConfig"),
        )
    }
}
