package com.cinexaft.hypercontrol.hook.downloads;

import android.content.Context;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;

import java.io.File;
import java.io.IOException;

public final class DownloadHooks {
    private DownloadHooks() {}

    public static void install(ClassLoader classLoader) {
        String configClass = Entry.Targets.DOWNLOADS + ".config.XLConfig";
        HookScope.Hooker disabledDebugHook = HookScope.override(6, null);

        HookScope.hook(classLoader, configClass, "setDebug", void.class, disabledDebugHook,
                Context.class, boolean.class, String.class);
        HookScope.hook(classLoader, configClass, "setSoDebug", void.class, disabledDebugHook,
                boolean.class, String.class);
        HookScope.hook(
                classLoader,
                Entry.Targets.DOWNLOADS + ".util.FileUtil",
                "createFile",
                File.class,
                HookScope.MODE_PASSTHROUGH,
                HookScope.gated(6, chain -> {
                    if (chain.getArg(0) instanceof String path
                            && (path.contains("/.xlDownload/") || path.startsWith(".xlDownload/"))) {
                        throw new IOException(".xlDownload is blocked");
                    }
                    return chain.proceed();
                }),
                String.class
        );
    }
}
