package com.cinexaft.hypercontrol.hook.html;

import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.HookScope;

public final class HtmlHooks {
    private static final int DISABLE_CLOUD = 5;

    private HtmlHooks() {}

    public static void install(ClassLoader classLoader) {
        // HTML Viewer bundles JobTask under the Settings namespace.
        HookScope.hook(
                classLoader,
                Targets.SETTINGS + ".cloud.JobTask",
                "updateCloudAllData",
                void.class,
                HookScope.override(DISABLE_CLOUD, null)
        );
    }
}
