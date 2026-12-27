package com.cinexaft.hypercontrol.base;

import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.Entry.Targets;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared by the module, Settings' separate loader and the provider. No host or Xposed callbacks here. */
public enum Registry {
    FRAMEWORK(Targets.FRAMEWORK, State.CLEANER, State.RUNNING_RECENTS,
            State.PASSKEY, State.FLAG_SECURE, State.SAFE_VOLUME, State.FREEFORM_UNLIMITED),
    SETTINGS(Targets.SETTINGS, 25, State.PASSKEY),
    SYSTEM_UI(Targets.SYSTEM_UI, 0, 7, 8, 9, 10, 12, 24, 28, 31, 32, 33, 35, 36, 37, 38, 39,
            42, 43, 44, State.CC_BLUR, State.FREEFORM_DOTS, State.FREEFORM_LINE,
            State.FREEFORM_UNLIMITED, State.HEADSET_AUTO, State.DEVICE_EFFECT,
            State.SIM1_TXT, State.SIM2_TXT, State.TXT),
    POWER(Targets.POWER, 3, 4, State.POWER_WHITELIST),
    HTML(Targets.HTML, 5),
    DOWNLOADS(Targets.DOWNLOADS, 6),
    SECURITY(Targets.SECURITY, 23, 26, State.PASSKEY),
    XMS(Targets.XMS, 13),
    WECHAT(Targets.WECHAT, 18, 20, 21),
    MISHARE(Targets.MISHARE, 29, 30, 34, 40, 41),
    CAMERA(Targets.CAMERA, State.PALETTE),
    SCANNER(Targets.SCANNER, false, State.PASSKEY);

    public final String pkg;
    public final int[] slots;
    public final boolean visiblePage;
    private static final Map<String, Registry> BY_PACKAGE = new LinkedHashMap<>();
    static {
        for (Registry app : values()) BY_PACKAGE.put(app.pkg, app);
    }
    public static final List<String> PAGES = buildPages();

    Registry(String pkg, int... slots) {
        this(pkg, true, slots);
    }

    Registry(String pkg, boolean visiblePage, int... slots) {
        this.pkg = pkg;
        this.visiblePage = visiblePage;
        this.slots = slots;
    }

    private static List<String> buildPages() {
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        for (Registry app : values()) {
            if (app.visiblePage) list.add(app.pkg);
        }
        return List.copyOf(list);
    }

    public static Registry find(String pkg) {
        Registry app = BY_PACKAGE.get(pkg);
        return app;
    }
}
