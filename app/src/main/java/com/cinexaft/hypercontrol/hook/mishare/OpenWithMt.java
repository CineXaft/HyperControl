package com.cinexaft.hypercontrol.hook.mishare;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.Entry.State;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static com.cinexaft.hypercontrol.hook.mishare.MiShareHooks.*;

final class OpenWithMt {
    static final String VIEWER_KEY = "mishare.viewer.v4";
    static final String INTENT_KEY = "mishare.intent.v4";
    private static final String FILES = "[Lcom/miui/mishare/file/FileInfo;";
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

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static void install(DexCache dex) throws ReflectiveOperationException {
        OpenWithMt viewer = new OpenWithMt(dex.loader.loadClass("com.miui.mishare.file.FileInfo"));

        // Lyra can jump straight to the directory, discarding FileInfo before the intent builder.
        var viewers = dex.methods(VIEWER_KEY, new DexScanner.MethodQuery().excludeSystemPackages()
                .requireStrings("jump to view").returnType("V").paramPrefix(FILES));
        for (Method method : viewers) {
            if (!Context.class.isAssignableFrom(method.getDeclaringClass())) continue;
            hook(VIEWER_KEY, method, chain -> {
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
            });
        }

        // Other notification and dialog paths request an Intent instead of launching it here.
        var builders = dex.methods(INTENT_KEY, new DexScanner.MethodQuery().excludeSystemPackages()
                .returnType("Landroid/content/Intent;")
                .paramPrefix("Landroid/content/Context;", FILES, "Lcom/miui/mishare/tap/TapRecvData;"));
        Method builder = null;
        for (Method method : builders) {
            if (builder == null || method.getParameterCount() > builder.getParameterCount()) builder = method;
        }
        hook(INTENT_KEY, builder, chain -> {
            Intent intent = viewer.select((Context) chain.getArg(0), chain.getArg(1));
            return intent != null ? intent : chain.proceed();
        });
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
