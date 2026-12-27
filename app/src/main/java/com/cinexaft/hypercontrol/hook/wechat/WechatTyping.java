package com.cinexaft.hypercontrol.hook.wechat;

import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

public final class WechatTyping {
    private static final String TAG = "HyperControl.WeChat";
    private static final String CACHE_KEY = "wechat.typing.v2";
    static final int DISABLE_TYPING_STATUS = 20;
    private static final String CHAT_COMPONENT_PACKAGE = Targets.WECHAT + ".ui.chatting.component";

    private WechatTyping() {}

    public static synchronized void install(DexCache cache) {
        Method method = cache.method(CACHE_KEY, true, scanner -> {
            List<DexScanner.MethodSpec> candidates = scanner.findMethods(
                    new DexScanner.MethodQuery()
                            .packagePrefix(CHAT_COMPONENT_PACKAGE)
                            .returnType("V")
                            .requireStrings(
                                    "MicroMsg.SignallingComponent",
                                    "[doDirectSend] mChattingContext is null!"
                            )
            );
            if (candidates.size() != 1) {
                Log.w(TAG, "Expected one void typing-status method among " + candidates.size() + " candidates; skipping");
                return DexCache.Result.EMPTY;
            }
            Method resolved = cache.optionalMethod(candidates.get(0));
            if (resolved == null) return DexCache.Result.EMPTY;
            return new DexCache.Result(Collections.emptyList(), Collections.singletonList(resolved), Collections.emptyList());
        });
        if (method == null) return;
        HookScope.hook(method, HookScope.override(DISABLE_TYPING_STATUS, null));
    }
}
