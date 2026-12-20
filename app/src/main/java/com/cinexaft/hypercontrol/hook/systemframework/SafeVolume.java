package com.cinexaft.hypercontrol.hook.systemframework;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.hook.systemframework.core.Config;
import com.cinexaft.hypercontrol.hook.systemframework.core.Engine;

public final class SafeVolume {
    public static final String KEY = Entry.State.cfg("system_framework_safe_volume");
    private static final String HELPER = "com.android.server.audio.SoundDoseHelper";
    private static final String AUDIO = "com.android.server.audio.AudioService";

    public static void install() {
        Entry.Bindings.hook(Engine.loader, HELPER, "safeMediaVolumeIndex", int.class, chain -> {
            int threshold = (int) chain.proceed();
            return Config.safeVolume && threshold >= 0 ? Integer.MAX_VALUE : threshold;
        }, int.class);

        // Only direct callers in OS4 services.jar can have this threshold inlined at these sites.
        for (String name : new String[]{"checkSafeMediaVolume_l", "onLowerVolumeToRs1",
                "enforceSafeMediaVolume", "getSafeMediaVolumeIndex", "onCheckMusicActive"}) {
            Engine.deopt(HELPER, name);
        }
        Engine.deopt(AUDIO, "onSetVolumeIndexOnDevice");
        Engine.deopt(AUDIO, "checkSafeMediaVolumeAndResetForBLE");
        Engine.deopt(AUDIO + "$AudioHandler", "handleMessage");
    }
}
