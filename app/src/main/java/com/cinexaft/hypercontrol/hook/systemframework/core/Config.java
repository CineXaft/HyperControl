package com.cinexaft.hypercontrol.hook.systemframework.core;
import android.content.Context;
import android.os.Handler;
import android.provider.Settings;
import com.cinexaft.hypercontrol.hook.systemframework.SafeVolume;
import io.github.libxposed.api.XposedInterface.*;
import com.cinexaft.hypercontrol.base.Entry.*;
public final class Config extends android.database.ContentObserver{private static final int FC=10;
private static final String P="hypercontrol_system_framework_n_";
public static volatile Context context;
private static Config observer;
private static volatile long fl;
private static volatile boolean ready;
private Config(Handler h){super(h);}static boolean enb(int fx){return ready&&(fl&(1L<<fx))!=0;}
private static synchronized void i(Context sc,Handler h){context=sc;if(observer==null){var c=new Config(h);
 sc.getContentResolver().registerContentObserver(Settings.Global.CONTENT_URI,true,c);observer=c;
 try{SafeVolume.install();}catch(Throwable error){Audit.error("Safe-volume hook unavailable",error);}}upd();}
public static volatile boolean safeVolume;
private static void upd(){var sc=context;if(sc==null)return;var cr=sc.getContentResolver();long u=0L;
try{safeVolume=Settings.Global.getInt(cr,SafeVolume.KEY,0)==1;}catch(RuntimeException error){safeVolume=false;Audit.error("Safe-volume setting unavailable",error);}
for(int fx=0;fx<FC;fx++){if(Settings.Global.getInt(cr,State.cfg(Keys.key(fx)),0)==1){u|=1L<<fx;}}if(ready&&fl==u)return;fl=u;ready=true;
Shared.policy();Audit.note("CONFIG ready; defaults OFF; changes observed live (shared-UID policy also requires reboot)");
for(int fx=0;fx<FC;fx++){Audit.note("CONFIG "+Keys.name(fx)+"="+enb(fx));}}
public void onChange(boolean selfChange,android.net.Uri ur){
String key=ur==null||Settings.Global.CONTENT_URI.equals(ur)?null:ur.getLastPathSegment();
if(key!=null&&!key.startsWith(P)&&!SafeVolume.KEY.equals(key))return;try{upd();}catch(Throwable e){
 Audit.error("CONFIG refresh failed (last valid snapshot retained)",e);}}static final class Boot implements Runnable,Hooker{private Context sc;
private Handler h;
private int a;
public Object intercept(Chain ch)throws Throwable{var rs=ch.proceed();try{sc=(Context)R.get(ch.getThisObject(),"mSystemContext");
 if(h==null)h=new Handler(android.os.Looper.getMainLooper());h.post(this);Audit.note("BOOT services returned; configuration read queued");
 }catch(Throwable e){Audit.error("BOOT context acquisition",e);}return rs;}
public void run(){try{if(sc!=null)i(sc,h);}catch(Throwable e){
 Audit.error("BOOT config unavailable; remaining original behavior until ready",e);if(++a<20)h.postDelayed(this,1500L);}}}}
