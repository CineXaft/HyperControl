package com.cinexaft.hypercontrol.hook.systemframework;

import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;

/** Passkey QR scanner hook for com.xiaomi.scanner; isolated into assets/h/scanner.dex. */
public final class PasskeyScannerHooks {
    private static final String TAG = "HyperControl.Passkey";

    private PasskeyScannerHooks() {}

    public static void install(ClassLoader loader) throws ReflectiveOperationException {
        Method method = loader.loadClass("com.xiaomi.scanner.module.code.utils.bean.MiFiDoBean")
                .getDeclaredMethod("getAppPackageName");
        if (method.getReturnType() == String.class) {
            HookScope.install(method, HookScope.override(State.PASSKEY, ""), TAG);
        }
    }
}
