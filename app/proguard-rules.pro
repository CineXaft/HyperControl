# HyperControl - R8 configuration
# Preserve the exact externally resolved contracts, not every implementation member.
# These class names are read by the Settings host, Xposed metadata or Android manifest.

# FragmentFactory resolves this class by name and constructs it reflectively.
# Preserve lifecycle methods invoked by Settings/AndroidX, including the private host API.
-keep,allowoptimization class com.cinexaft.hypercontrol.ui.NativeScreen {
    public <init>();
    public void onCreateOptionsMenu(android.view.Menu, android.view.MenuInflater);
    public int getMetricsCategory();
    public void onCreatePreferences(android.os.Bundle, java.lang.String);
    public boolean onPreferenceTreeClick(androidx.preference.PreferenceScreen, androidx.preference.Preference);
    public void onStart();
}

# SettingsHooks resolves this exact static method through its isolated module loader.
-keep,allowoptimization class com.cinexaft.hypercontrol.ui.PageBridge {
    public static void show(android.app.Activity, android.os.Bundle, java.lang.CharSequence);
}

# META-INF/xposed/java_init.list names the module; the framework invokes these callbacks.
-keep,allowoptimization class com.cinexaft.hypercontrol.base.Entry {
    public <init>();
    public void onModuleLoaded(io.github.libxposed.api.XposedModuleInterface$ModuleLoadedParam);
    public void onPackageLoaded(io.github.libxposed.api.XposedModuleInterface$PackageLoadedParam);
    public void onPackageReady(io.github.libxposed.api.XposedModuleInterface$PackageReadyParam);
    public void onSystemServerStarting(io.github.libxposed.api.XposedModuleInterface$SystemServerStartingParam);
}

# Android instantiates the manifest provider and invokes its ContentProvider callbacks.
-keep,allowoptimization class com.cinexaft.hypercontrol.provider.RestartProvider {
    public <init>();
    public boolean onCreate();
    public android.os.Bundle call(java.lang.String, java.lang.String, android.os.Bundle);
    public android.database.Cursor query(android.net.Uri, java.lang.String[], java.lang.String, java.lang.String[], java.lang.String);
    public java.lang.String getType(android.net.Uri);
    public android.net.Uri insert(android.net.Uri, android.content.ContentValues);
    public int delete(android.net.Uri, java.lang.String, java.lang.String[]);
    public int update(android.net.Uri, android.content.ContentValues, java.lang.String, java.lang.String[]);
}

# Keep the Hooker callback contract. Do not relax JNI contracts to save space.
-keepclassmembers class * implements io.github.libxposed.api.XposedInterface$Hooker {
    java.lang.Object intercept(io.github.libxposed.api.XposedInterface$Chain);
}

# Keep the HookScope micro-kernel bridge boundary in root classes.dex so R8 never
# inlines libxposed API descriptors into assets/h/*.dex partitions.
-keep,allowobfuscation class com.cinexaft.hypercontrol.base.HookScope$Chain {
    public <methods>;
}
-keep,allowobfuscation class com.cinexaft.hypercontrol.base.HookScope$HookHandle {
    public <methods>;
}
-keep,allowobfuscation class com.cinexaft.hypercontrol.base.HookScope {
    public static com.cinexaft.hypercontrol.base.HookScope$HookHandle linkH(java.lang.reflect.Executable, com.cinexaft.hypercontrol.base.HookScope$Hooker, int);
    public static boolean deoptimize(java.lang.reflect.Executable);
}

# Partition entry points resolved reflectively by AppHooks and DexCache via DexHostLoader.
-keep,allowoptimization class com.cinexaft.hypercontrol.base.FastDexScanner {
    public static com.cinexaft.hypercontrol.base.DexScanner open(android.content.pm.ApplicationInfo, java.lang.ClassLoader, boolean);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.systemframework.FrameworkEntry {
    public static void install(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.systemframework.PasskeyScannerHooks {
    public static void install(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.settings.SettingsHooks {
    public static void install(java.lang.ClassLoader);
    public static void installEntry(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.settings.PasskeySettingsHooks {
    public static void install(java.lang.ClassLoader, android.content.pm.ApplicationInfo);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.systemui.SystemUiHooks {
    public static void install(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.systemui.HeadsetEffectSwitch {
    public static void install(android.content.Context);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.power.PowerHooks {
    public static void install(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.html.HtmlHooks {
    public static void install(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.downloads.DownloadHooks {
    public static void install(java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.security.SecurityHooks {
    public static void install(android.content.Context, java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.security.PasskeySecurityHooks {
    public static void install(java.lang.ClassLoader, android.content.pm.ApplicationInfo);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.securitycenter.SecurityCenterHooks {
    public static void install(android.content.Context, java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.xms.XmsAuth {
    public static void install(android.content.Context, java.lang.ClassLoader);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.mishare.MiShareHooks {
    public static void install(android.content.Context);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.camera.CameraHooks {
    public static void install(java.lang.ClassLoader, android.content.pm.ApplicationInfo);
}
-keep,allowoptimization class com.cinexaft.hypercontrol.hook.wechat.WechatHooks {
    public static void onModuleLoaded(java.lang.String);
    public static void onPackageReady(java.lang.ClassLoader, android.content.pm.ApplicationInfo);
}

# No runtime code reads kotlin.Metadata. Let R8 remove it instead of pinning it.
# The default proguard-android-optimize.txt already preserves runtime annotations,
# Signature, InnerClasses and EnclosingMethod; do not add a blanket *Annotation* rule.
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**
