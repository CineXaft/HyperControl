package com.cinexaft.hypercontrol.hook.html

import com.cinexaft.hypercontrol.base.Entry.Bindings
import com.cinexaft.hypercontrol.base.Entry.Targets

object HtmlHooks {
    private const val DISABLE_CLOUD = 5

    @JvmStatic
    fun install(classLoader: ClassLoader) {
        // HTML Viewer bundles JobTask under the Settings namespace.
        Bindings.hook(
            classLoader,
            "${Targets.SETTINGS}.cloud.JobTask",
            "updateCloudAllData",
            Void.TYPE,
            Bindings.override(DISABLE_CLOUD, null),
        )
    }
}
