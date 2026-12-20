package com.cinexaft.hypercontrol.hook.systemframework;
import android.annotation.SuppressLint;
import android.app.ActivityThread;
import android.content.*;
import android.content.pm.*;
import android.util.Log;
import com.cinexaft.hypercontrol.hook.systemframework.core.Config;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.luckypray.dexkit.DexKitCacheBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.wrap.DexMethod;
import sun.misc.Unsafe;
import io.github.libxposed.api.XposedInterface.*;
@SuppressLint({"PrivateApi","BlockedPrivateApi","SoonBlockedPrivateApi"})public final class PasskeyHooks{
private static final String T="HyperControl.Passkey",SE=com.cinexaft.hypercontrol.base.Entry.State.cfg("system_framework_passkey"),S="com.android.settings",SC="com.miui.securitycenter",C="com.android.settings.applications.credentials",CO=
 "Lcom/android/settings/applications/credentials/CredentialManagerPreferenceController;->";
private static final ComponentName GC=new ComponentName("com.google.android.gms",
 "com.google.android.gms.identitycredentials.ui.CredentialChooserActivity");
private static final Set<Executable>ok=new HashSet<>();
private static boolean dki;
private PasskeyHooks(){}
public static synchronized void packages(XposedModule mod,String pkg,ClassLoader l,ApplicationInfo ap){try{switch(pkg){case S->ins(mod,l,ap);
 case SC->isc(mod,l,ap);case"com.xiaomi.scanner"->nst(mod,l);default->{}}}catch(Throwable e){Log.w(T,"Package hook setup failed: "+pkg,e);}}
public static synchronized void server(XposedModule mod,ClassLoader l){ics(mod,l);ic(mod,l);}
private static void ins(XposedModule mod,ClassLoader l,ApplicationInfo ap){var nt=ntr(l);Hooker rs=c->wi(nt,c);if(nt!=null){
 hm(mod,l,C+".DefaultCombinedPicker","setDefaultKey",rs,String.class);hm(mod,l,C+".DefaultCombinedPreferenceController",
 "getCombinedProviderInfos",rs,android.credentials.CredentialManager.class,int.class);}var bs=android.os.Build.VERSION.SDK_INT>=36;
if(nt==null&&!bs)return;try(var b=odk(S,l,ap)){if(nt!=null){var open="Lcom/android/settings/applications/credentials/CombinedProviderInfo;"
 +"->launchSettingsActivityIntent(Landroid/content/Context;Ljava/lang/CharSequence;"+"Ljava/lang/CharSequence;I)";try{
 var rw=b.getMethods(FindMethod.create().searchPackages(C).matcher(MethodMatcher.create().name("onLeftSideClicked").paramCount(0)
  .anyOf(MethodMatcher.create().addInvoke(open+"Z"),MethodMatcher.create().addInvoke(open+"V"))));for(DexMethod ro:rw){try{
  hook(mod,ro.getMethodInstance(l),rs);}catch(ReflectiveOperationException e){Log.w(T,"Credential row unavailable: "+ro,e);}}}catch(Exception e){
 Log.w(T,"Credential row query failed",e);}}if(bs)ns(mod,l,b);}catch(Throwable e){Log.w(T,"Settings DexKit setup failed",e);}}
private static Field ntr(ClassLoader l){try{var fld=R.getF(l.loadClass("miui.os.Build"),"IS_INTERNATIONAL_BUILD");
 if(fld.getType()==boolean.class&&Modifier.isStatic(fld.getModifiers()))return fld;Log.w(T,"Unexpected MIUI region flag: "+fld);
}catch(ReflectiveOperationException e){Log.w(T,"MIUI region flag unavailable",e);}return null;}
private static void ns(XposedModule mod,ClassLoader l,DexKitCacheBridge.RecyclableBridge b)throws Exception{var pr=l.loadClass(C
 +".CredentialManagerPreferenceController$CombiPreference");var bind=pr.getDeclaredMethod("onBindViewHolder",
 l.loadClass("androidx.preference.PreferenceViewHolder"));if(bind.getReturnType()!=void.class)return;
var t=b.getMethod(FindMethod.create().searchPackages(C).matcher(MethodMatcher.create().name("onCheckChanged").returnType(boolean.class)
 .paramTypes(pr,boolean.class).anyOf(MethodMatcher.create().addInvoke(CO+"togglePackageNameEnabled(Ljava/lang/String;)Z"),
  MethodMatcher.create().addInvoke(CO+"togglePackageNameDisabled(Ljava/lang/String;)V"))));var ca=t.getMethodInstance(l);ca.setAccessible(true);
var bt=R.getF(pr,"mSwitch");var checked=R.getF(pr,"mChecked");var cb=R.getF(pr,"mOnClickListener");
var iv=R.getF(bind.getParameterTypes()[0],"itemView");int si=R.getF(l.loadClass("com.android.settingslib.R$id"),"switchWidget").getInt(null);
var d=pr.getDeclaredMethod("maybeUpdateContentDescription");d.setAccessible(true);hook(mod,bind,c->{var re=c.proceed();
 var ro=c.getThisObject();try{if(bt.get(ro)==null&&iv.get(c.getArg(0))instanceof android.view.View vi
 &&vi.findViewById(si)instanceof android.widget.CompoundButton tg){tg.setChecked(checked.getBoolean(ro));wf(bt,ro,tg);
 tg.setOnClickListener(ig->{try{var orig=checked.getBoolean(ro);var cli=cb.get(ro);if(!enb()||!ca.getDeclaringClass().isInstance(cli)){
  tg.setChecked(orig);return;}if(!Boolean.TRUE.equals(ca.invoke(cli,ro,tg.isChecked()))){wf(checked,ro,orig);tg.setChecked(orig);}d.invoke(ro);
 }catch(Exception e){try{tg.setChecked(checked.getBoolean(ro));d.invoke(ro);}catch(Exception res){if(res!=e)e.addSuppressed(res);}
  Log.w(T,"Credential switch callback failed",e);}});d.invoke(ro);}}catch(Exception e){Log.w(T,"Credential switch binding failed",e);}return re;
});}
private static void isc(XposedModule mod,ClassLoader l,ApplicationInfo ap)throws Exception{
try(DexKitCacheBridge.RecyclableBridge b=odk(SC,l,ap)){List<ClassData>cl=new java.util.ArrayList<>();b.withBridge(ra->{
 var a=ra.getClassData("Lcom/miui/securitycenter/Application;");if(a!=null)cl.add(a);
 var cs=ra.getClassData("Lcom/miui/securitycenter/service/CacheService;");if(cs!=null)cl.add(cs);});
 if(cl.isEmpty())throw new ClassNotFoundException("Security Center DEX classes unavailable");for(boolean cr:new boolean[]{false,true}){
 String la=cr?"credential":"autofill";try{var he=fph(b,cl,cr);var wr=fpw(b,cl,he,cr);var m=wr.getMethodInstance(l);
 if(m.getReturnType()!=void.class){throw new NoSuchMethodException("Expected void provider writer: "+m);}hook(mod,m,c->null);
 }catch(Throwable e){Log.w(T,"Security Center "+la+" reset target unavailable",e);}}}}
private static DexMethod fph(DexKitCacheBridge.RecyclableBridge b,List<ClassData>cl,boolean cr){
var rc=cr?"getStringArray(I)[Ljava/lang/String;":"getString(I)Ljava/lang/String;";var sw="Landroid/provider/Settings$Secure;->putString"
 +"(Landroid/content/ContentResolver;Ljava/lang/String;Ljava/lang/String;)Z";var swfu="Landroid/provider/Settings$Secure;->putStringForUser"
 +"(Landroid/content/ContentResolver;Ljava/lang/String;Ljava/lang/String;I)Z";return b.getMethod(FindMethod.create().searchInClass(cl)
 .matcher(MethodMatcher.create().anyOf(MethodMatcher.create().paramTypes(Context.class,String.class,int.class),
  MethodMatcher.create().paramTypes(String.class,int.class)).addInvoke("Landroid/content/res/Resources;->"+rc)
 .allOf(MethodMatcher.create().anyOf(MethodMatcher.create().addInvoke(sw),MethodMatcher.create().addInvoke(swfu)))));}
private static DexMethod fpw(DexKitCacheBridge.RecyclableBridge b,List<ClassData>cl,DexMethod he,boolean cr){
var ma=MethodMatcher.create().returnType(void.class).addInvoke(he.toString());if(cr)ma.usingEqStrings(
 "credential_service","credential_service_primary","is_credential_configured");else ma.addEqString("autofill_service");
return b.getMethod(FindMethod.create().searchInClass(cl).matcher(ma));}
private static void nst(XposedModule mod,ClassLoader l)throws Exception{
var m=l.loadClass("com.xiaomi.scanner.module.code.utils.bean.MiFiDoBean").getDeclaredMethod("getAppPackageName");
if(m.getReturnType()==String.class)hook(mod,m,c->"");}
private static DexKitCacheBridge.RecyclableBridge odk(String pkg,ClassLoader l,ApplicationInfo ap)throws Exception{var x=applicationContext();
if(x==null)throw new IllegalStateException("Host context unavailable for DexKit");
if(!pkg.equals(x.getPackageName()))x=x.createPackageContext(pkg,0);com.cinexaft.hypercontrol.base.Entry.loadDK();if(!dki){
 DexKitCacheBridge.init(MemoryCache.I);dki=true;}String ve;try{var nf=x.getPackageManager().getPackageInfo(pkg,0);
 ve=nf.versionName+"-"+nf.getLongVersionCode();}catch(PackageManager.NameNotFoundException e){ve=ap==null?"unknown":ap.sourceDir;}
return DexKitCacheBridge.create(pkg+":"+ve,l);}
private static void ics(XposedModule mod,ClassLoader l){for(String name:new String[]{"com.android.server.credentials.ProviderGetSession",
 "com.android.server.credentials.ProviderCreateSession"}){try{for(Method m:l.loadClass(name).getDeclaredMethods()){
 if(m.getName().equals("createNewSession"))deoptimize(mod,m);}}catch(Throwable e){Log.w(T,"Credential caller deoptimization skipped: "+name,e);}
}try{var r=l.loadClass("com.android.server.credentials.RequestSession");var hs=R.getF(r,"mHybridService");
 if(hs.getType()!=String.class||Modifier.isStatic(hs.getModifiers()))return;var lf=l.loadClass(
 "com.android.server.credentials.RequestSession$SessionLifetime");for(java.lang.reflect.Constructor<?>co:r.getDeclaredConstructors()){
 Class<?>[]args=co.getParameterTypes();if(args.length>=10&&args[0]==Context.class&&args[1]==lf){hook(mod,co,c->{var re=c.proceed();try{
  wf(hs,c.getThisObject(),"com.google.android.gms/.auth.api.credentials.credman.service.RemoteService");}catch(Exception e){
  Log.w(T,"Hybrid credential provider unchanged",e);}return re;});}}}catch(Throwable e){Log.w(T,"RequestSession variant unavailable",e);}}
private static void ic(XposedModule mod,ClassLoader l){try{var re="android.credentials.selection.IntentCreationResult";
 var factory=l.loadClass("android.credentials.selection.IntentFactory");var bu=l.loadClass(re+"$Builder");
 var s=l.loadClass(re+"$OemUiUsageStatus").getField("SUCCESS");var setPackage=bu.getMethod("setOemUiPackageName",String.class);
 var setStatus=bu.getMethod("setOemUiUsageStatus",s.getType());var sv=s.get(null);Hooker ch=c->{if(c.getArg(0)instanceof Context x
 &&bu.isInstance(c.getArg(1))){try{if(gca(x.getPackageManager())){var t=c.getArg(1);setStatus.invoke(t,sv);
  setPackage.invoke(t,GC.getPackageName());return GC;}}catch(Exception e){Log.w(T,"Google credential chooser unavailable",e);}}
 return c.proceed();};for(Method m:factory.getDeclaredMethods()){Class<?>[]ps=m.getParameterTypes();
 if(m.getName().equals("getOemOverrideComponentName")&&m.getReturnType()==ComponentName.class&&(ps.length==2||ps.length==3&&ps[2]==int.class)
 &&ps[0]==Context.class&&ps[1]==bu)hook(mod,m,ch);}}catch(ReflectiveOperationException|LinkageError e){
 Log.w(T,"Credential chooser variant unavailable",e);}}
private static boolean gca(PackageManager mgr)throws PackageManager.NameNotFoundException{var ac=mgr.getActivityInfo(GC,
 PackageManager.ComponentInfoFlags.of(PackageManager.MATCH_SYSTEM_ONLY));int st=mgr.getComponentEnabledSetting(GC);
return ac.exported&&(st==PackageManager.COMPONENT_ENABLED_STATE_ENABLED||st==PackageManager.COMPONENT_ENABLED_STATE_DEFAULT&&ac.enabled);}
private static void hm(XposedModule mod,ClassLoader l,String ow,String name,Hooker ho,Class<?>...args){try{
 hook(mod,l.loadClass(ow).getDeclaredMethod(name,args),ho);}catch(ReflectiveOperationException|LinkageError e){
 Log.w(T,"Hook target unavailable: "+ow+"#"+name,e);}}
private static void hook(XposedModule mod,Executable t,Hooker ho){if(ok.contains(t)||Modifier.isAbstract(t.getModifiers()))return;try{
 t.setAccessible(true);deoptimize(mod,t);com.cinexaft.hypercontrol.base.SettingsHook.Reflect.linkH(t,c->enb()?ho.intercept(c):c.proceed(),
 ExceptionMode.PROTECTIVE);ok.add(t);Log.i(T,t.toGenericString());}catch(Throwable e){Log.w(T,"Hook setup failed: "+t,e);}}
private static void deoptimize(XposedModule mod,Executable t){try{mod.deoptimize(t);}catch(Throwable e){
 Log.w(T,"Deoptimization skipped: "+t,e);}}
private static synchronized Object wi(Field fld,Chain c)throws Throwable{boolean orig;try{orig=fld.getBoolean(null);if(!orig)wf(fld,null,true);
}catch(Exception e){Log.w(T,"MIUI region flag unchanged",e);return c.proceed();}try{return c.proceed();}finally{if(!orig){try{
 wf(fld,null,false);}catch(Exception e){Log.w(T,"Cannot restore MIUI region flag",e);}}}}
private static boolean enb(){try{var x=applicationContext();
 return x!=null&&android.provider.Settings.Global.getInt(x.getContentResolver(),SE,0)==1;}catch(Exception|LinkageError ig){return false;}}
private static Context applicationContext(){if(Config.context!=null)return Config.context;try{var a=ActivityThread.currentApplication();
 if(a!=null)return a;}catch(RuntimeException|LinkageError ig){}try{var th=ActivityThread.currentActivityThread();
 return th==null?null:th.getSystemContext();}catch(RuntimeException|LinkageError ig){return null;}}
private static void wf(Field fld,Object t,Object v)throws IllegalAccessException{try{fld.set(t,v);}catch(IllegalAccessException dn){
 var cc=FieldAccess.A;if(cc==null)throw dn;fld.get(t);var unsafe=cc.unsafe();long offset=unsafe.getInt(fld,cc.offset());
 Object ba=Modifier.isStatic(fld.getModifiers())?fld.getDeclaringClass():t;
 if(fld.getType()==boolean.class)unsafe.putBoolean(ba,offset,(Boolean)v);else if(!fld.getType().isPrimitive()&&fld.getType().isInstance(v)){
 unsafe.putObjectVolatile(ba,offset,v);}else throw dn;}}
private record FieldAccess(Unsafe unsafe,long offset){private static final FieldAccess A=find();
private static FieldAccess find(){try{var unsafe=(Unsafe)R.getF(Unsafe.class,"theUnsafe").get(null);var offset=R.getF(Field.class,"offset");
 if(offset.getType()==int.class&&!Modifier.isStatic(offset.getModifiers())){return new FieldAccess(unsafe,unsafe.objectFieldOffset(offset));}
 }catch(Exception|LinkageError ig){}return null;}}
private static final class MemoryCache implements DexKitCacheBridge.Cache{private static final MemoryCache I=new MemoryCache();
private final ConcurrentHashMap<String,String>values=new ConcurrentHashMap<>();
private final ConcurrentHashMap<String,List<String>>li=new ConcurrentHashMap<>();
private MemoryCache(){}
public String getString(String key,String dv){return values.getOrDefault(key,dv);}
public void putString(String key,String v){values.put(key,v);}
public List<String>getStringList(String key,List<String>dv){return li.getOrDefault(key,dv);}
public void putStringList(String key,List<String>v){li.put(key,v);}
public void remove(String key){values.remove(key);li.remove(key);}
public java.util.Collection<String>getAllKeys(){Set<String>k=new HashSet<>(values.keySet());k.addAll(li.keySet());return k;}
public void clearAll(){values.clear();li.clear();}}}
