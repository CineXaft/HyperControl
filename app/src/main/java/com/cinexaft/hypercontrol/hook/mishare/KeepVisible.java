package com.cinexaft.hypercontrol.hook.mishare;

import android.content.Context;
import android.content.res.Resources;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.ModuleStrings;

import java.lang.reflect.Method;

import static com.cinexaft.hypercontrol.R.string.hc_mishare_everyone;
import static com.cinexaft.hypercontrol.R.string.hc_mishare_everyone_summary;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class KeepVisible {
    static final String CACHE_KEY = "mishare.visible.v3";

    static void install(Context context, DexCache dex) throws NoSuchMethodException {
        Method timeout = uniqueNoArg(dex, CACHE_KEY, "stopAdvertAll timeout. try stop ", "V");
        if (!hook(CACHE_KEY, timeout, HookScope.override(KEEP_VISIBLE, null))) return;

        Resources appRes = context.getResources();
        int switchModeAllId = appRes.getIdentifier("switch_mode_all", "string", Targets.MISHARE);
        int advertAllOpenId = appRes.getIdentifier("toast_or_desc_advert_all_open", "string", Targets.MISHARE);
        if (switchModeAllId == 0 && advertAllOpenId == 0) return;
        Method getString = Resources.class.getMethod("getString", int.class);
        hook(CACHE_KEY, getString, HookScope.gated(KEEP_VISIBLE, chain -> {
            int id = (int) chain.getArg(0);
            if (id != switchModeAllId && id != advertAllOpenId) return chain.proceed();
            Resources res = (Resources) chain.getThisObject();
            String owner;
            try {
                owner = res.getResourcePackageName(id);
            } catch (RuntimeException ignored) {
                return chain.proceed();
            }
            if (!Targets.MISHARE.equals(owner)) return chain.proceed();
            int replacement = (id == switchModeAllId) ? hc_mishare_everyone : hc_mishare_everyone_summary;
            String localized = ModuleStrings.get(context, replacement);
            return localized.isEmpty() ? chain.proceed() : localized;
        }));
    }
}
