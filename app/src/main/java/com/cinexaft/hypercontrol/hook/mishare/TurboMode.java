package com.cinexaft.hypercontrol.hook.mishare;

import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class TurboMode {
    static void install(ClassLoader loader, DexKitBridge bridge) {
        // Only Mi Share's local eligibility check, not the user's switch or peer negotiation.
        var candidates = methods(loader, bridge, new MethodMatcher()
                .addEqString("xiaomi.hardware.p2p_160m").paramCount(0).returnType(boolean.class));
        if (candidates.size() != 1) {
            Log.w(TAG, "Expected one turbo support check, found " + candidates.size());
            return;
        }
        var check = candidates.get(0);
        if (Entry.Hooks.install(check, Entry.Bindings.override(UNLOCK_TURBO, true), TAG)) {
            Log.i(TAG, "Turbo support hook: " + check);
        }
    }
}
