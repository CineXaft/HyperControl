package com.cinexaft.hypercontrol.hook.systemframework;

import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.hook.systemframework.core.Engine;

public final class SafeVolume {
    private static final String HELPER = "com.android.server.audio.SoundDoseHelper";
    private static final String AUDIO = "com.android.server.audio.AudioService";
    private static boolean installed;
    private static boolean observing;

    public static synchronized void install() {
        if (installed || Engine.loader == null) return;
        if (!State.enb(State.SAFE_VOLUME)) {
            if (!observing) {
                observing = true;
                State.on(State.SAFE_VOLUME, SafeVolume::install);
            }
            return;
        }
        installed = true;
        HookScope.hook(Engine.loader, HELPER, "safeMediaVolumeIndex", int.class,
                HookScope.gated(State.SAFE_VOLUME, chain -> {
            int threshold = (int) chain.proceed();
            return threshold >= 0 ? Integer.MAX_VALUE : threshold;
        }), int.class);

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
