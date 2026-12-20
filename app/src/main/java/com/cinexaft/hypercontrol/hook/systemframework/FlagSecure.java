package com.cinexaft.hypercontrol.hook.systemframework;
import android.content.ContentResolver;
import android.os.Handler;
import android.provider.Settings;
import android.util.Log;
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;
import io.github.libxposed.api.XposedInterface.*;
public final class FlagSecure{public static volatile boolean enb;
private static boolean ok;
private static void linkH(java.lang.reflect.Method m){if(m.getReturnType()!=Boolean.TYPE){
 throw new IllegalArgumentException("FlagSecure target must return boolean");}m.setAccessible(true);Reflect.hook(m,new Callback());
Log.i("HyperControl.FlagSecure",m.toString());}
public static synchronized void install(ClassLoader cl){if(ok){return;}ok=true;try{
 var dm=cl.loadClass("com.android.server.SystemServer").getDeclaredMethod("startOtherServices",cl.loadClass("com.android.server.utils.TimingsTraceAndSlog"));
 dm.setAccessible(true);Reflect.hook(dm,new BootHook());}catch(Throwable th){Reflect.log(th);}try{
 linkH(cl.loadClass("com.android.server.wm.WindowState").getDeclaredMethod("isSecureLocked",new Class[0]));}catch(Throwable t){Reflect.log(t);}
try{
 linkH(cl.loadClass("com.android.server.wm.WindowManagerServiceImpl").getDeclaredMethod("notAllowCaptureDisplay",cl.loadClass("com.android.server.wm.RootWindowContainer"),Integer.TYPE));
}catch(Throwable t3){Reflect.log(t3);}}}final class BootHook implements Hooker{public Object intercept(Chain c)throws Throwable{
var orig=c.proceed();try{Prefs.init(c.getThisObject());}catch(Throwable th){Reflect.log(th);}return orig;}}
final class Callback implements Hooker{public Object intercept(Chain c)throws Throwable{if(FlagSecure.enb){return Boolean.FALSE;}
return c.proceed();}}final class Prefs extends android.database.ContentObserver{
public static final String KEY=com.cinexaft.hypercontrol.base.Entry.State.cfg("system_framework_flag_secure");
private static boolean r;
private final ContentResolver re;
public Prefs(Handler h,ContentResolver cr){super(h);this.re=cr;}
public static synchronized void init(Object o){if(r){return;}try{var x=(android.content.Context)R.get(o,"mSystemContext");if(x!=null){
 var cr=x.getContentResolver();var p=new Prefs(new Handler(android.os.Looper.getMainLooper()),cr);
 cr.registerContentObserver(Settings.Global.getUriFor(KEY),false,p);r=true;p.upd();}}catch(Throwable th){FlagSecure.enb=false;Reflect.log(th);}}
public void onChange(boolean z){upd();}
public void onChange(boolean z,android.net.Uri u){upd();}
public void upd(){try{var z=Settings.Global.getInt(this.re,KEY,0)==1;FlagSecure.enb=z;
 Log.i("HyperControl.FlagSecure",z?"enabled=true; cached Settings.Global preference":"enabled=false; original behavior");}catch(Throwable th){
 FlagSecure.enb=false;Reflect.log(th);}}}
