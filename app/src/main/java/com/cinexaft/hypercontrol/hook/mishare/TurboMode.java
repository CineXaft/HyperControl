package com.cinexaft.hypercontrol.hook.mishare;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.HookScope;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class TurboMode {
    static final String CACHE_KEY = "mishare.turbo.v2";

    static void install(DexCache dex) {
        // Only Mi Share's local eligibility check, not the user's switch or peer negotiation.
        var check = uniqueNoArg(dex, CACHE_KEY, "xiaomi.hardware.p2p_160m", "Z");
        hook(CACHE_KEY, check, HookScope.override(UNLOCK_TURBO, true));
    }
}
