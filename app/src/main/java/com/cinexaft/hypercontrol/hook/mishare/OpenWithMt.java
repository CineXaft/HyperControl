package com.cinexaft.hypercontrol.hook.mishare;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry.Hooks;
import com.cinexaft.hypercontrol.base.Entry.State;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class OpenWithMt {
    private static final String APK = "application/vnd.android.package-archive";
    private static final String MT = "bin.mt.plus";
    private final Method getContentUri;
    private final Field mimeType, name, path;

    private OpenWithMt(Class<?> info) throws ReflectiveOperationException {
        getContentUri = info.getMethod("getContentUri", Context.class);
        mimeType = field(info, "mimeType");
        name = field(info, "name");
        path = field(info, "path");
    }

    static void install(ClassLoader loader, DexKitBridge bridge) throws ReflectiveOperationException {
        Class<?> info = loader.loadClass("com.miui.mishare.file.FileInfo");
        Class<?> files = Array.newInstance(info, 0).getClass();
        OpenWithMt viewer = new OpenWithMt(info);

        // Lyra can jump straight to the directory, discarding FileInfo before the intent builder.
        for (Method method : methods(loader, bridge, new MethodMatcher()
                .addEqString("jump to view").returnType(void.class))) {
            if (!Context.class.isAssignableFrom(method.getDeclaringClass())
                    || method.getParameterCount() == 0 || method.getParameterTypes()[0] != files) continue;
            if (Hooks.install(method, chain -> {
                Context ctx = (Context) chain.getThisObject();
                Intent intent = viewer.select(ctx, chain.getArg(0));
                if (intent != null) {
                    try {
                        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        return null;
                    } catch (RuntimeException error) {
                        Log.w(TAG, "Cannot launch received file, using Mi Share", error);
                    }
                }
                return chain.proceed();
            }, TAG)) Log.i(TAG, "Notification viewer: " + method);
        }

        // Other notification and dialog paths request an Intent instead of launching it here.
        Method builder = null;
        for (Method method : methods(loader, bridge, new MethodMatcher().returnType(Intent.class))) {
            Class<?>[] args = method.getParameterTypes();
            if (args.length < 3 || args[0] != Context.class || args[1] != files
                    || !args[2].getName().equals("com.miui.mishare.tap.TapRecvData")) continue;
            if (builder == null || args.length > builder.getParameterCount()) builder = method;
        }
        if (builder != null && Hooks.install(builder, chain -> {
            Intent intent = viewer.select((Context) chain.getArg(0), chain.getArg(1));
            return intent != null ? intent : chain.proceed();
        }, TAG)) Log.i(TAG, "File intent builder: " + builder);
    }

    private Intent select(Context ctx, Object received) {
        if (!(received instanceof Object[] files) || files.length != 1 || files[0] == null) return null;
        Object info = files[0];
        try {
            String mime = (String) mimeType.get(info);
            boolean apk = APK.equalsIgnoreCase(mime) || apkPath((String) name.get(info))
                    || apkPath((String) path.get(info));
            if (!apk && !State.enb(OPEN_WITH_MT)) return null;
            Uri uri = (Uri) getContentUri.invoke(info, ctx);
            if (uri == null || !"content".equals(uri.getScheme())) return null;
            if (apk) mime = APK;
            else if (mime == null || mime.isBlank()) mime = "application/octet-stream";
            Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            boolean installer = apk && !State.enb(APK_WITH_MT);
            if (installer) {
                // Mi Share does not declare REQUEST_INSTALL_PACKAGES. Android rejects it as a source.
                intent.setClassName("com.cinexaft.hypercontrol", ApkViewerActivity.class.getName());
            } else {
                intent.setClassName(MT, MT + ".OpenFileActivity");
            }
            var target = intent.resolveActivityInfo(ctx.getPackageManager(), 0);
            if (target == null || !target.enabled || !target.exported) return null;
            if (target.permission != null && ctx.checkSelfPermission(target.permission)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return null;
            Log.i(TAG, "Selected " + target.packageName + (apk ? " for APK" : " for file"));
            return intent;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(TAG, "Cannot select received-file viewer", error);
            return null;
        }
    }

    private static boolean apkPath(String path) {
        return path != null && path.length() >= 4 && path.regionMatches(true, path.length() - 4, ".apk", 0, 4);
    }
}
