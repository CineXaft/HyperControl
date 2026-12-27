package com.cinexaft.hypercontrol.hook.systemframework.core;
public final class Shared{
@SuppressWarnings("unchecked")private static<T extends Throwable>void rethrow(Throwable t)throws T{throw(T)t;}
private static boolean po,pl,pd;
private static volatile boolean modified;
static boolean isModified(){return modified;}
private static boolean c(Object ob,Object o){ThreadLocal<Boolean>prev=Engine.origin;var sa=prev.get();prev.set(Boolean.TRUE);
Engine.guarding.incrementAndGet();try{return((Boolean)R.call(ob,"checkCapability",new Object[]{o,0})).booleanValue();}finally{
 Engine.guarding.decrementAndGet();if(sa==null)prev.remove();else prev.set(sa);}}
public static Object d(Object ob){Object o;if(ob==null||(o=R.get(ob,"signatures"))==null){return null;}return R.get(o,"mSigningDetails");}
public static synchronized void policy(){try{var cl=Engine.loader;if(cl!=null){
 var clc=cl.loadClass("com.android.server.pm.ReconcilePackageUtils");var fld=R.getF(clc,"ALLOW_NON_PRELOADS_SYSTEM_SHAREDUIDS");
 if(fld.getType()!=boolean.class||!java.lang.reflect.Modifier.isStatic(fld.getModifiers())){
 throw new IllegalStateException("unexpected shared UID policy field: "+fld);}var z=fld.getBoolean(null);if(!pl){po=z;pl=true;}
 boolean z2=(Config.enb(1)&&Config.enb(3))?true:po;if(z!=z2){try{fld.setBoolean(null,z2);}catch(IllegalAccessException e){
 int i=R.getF(java.lang.reflect.Field.class,"offset").getInt(fld);if(i<=0){
  throw new IllegalStateException("unsupported Field.offset; not guessing a native memory offset");}
 R.call(R.getF(Class.forName("sun.misc.Unsafe"),"theUnsafe").get(null),"putBoolean",new Object[]{clc,Long.valueOf(i),Boolean.valueOf(z2)});}
 if(fld.getBoolean(null)!=z2){throw new IllegalStateException("shared UID policy write did not stick");}modified=(z2!=po);pd=false;}if(!pd){
 var r=Engine.deopt("com.android.server.pm.ReconcilePackageUtils","reconcilePackages");
 var cj=Engine.deopt("com.android.server.pm.PackageManagerServiceUtils","canJoinSharedUserId");pd=r&&cj;
 if(!pd)Audit.note("POLICY caller deoptimization incomplete; reboot required");}Audit.note("POLICY ALLOW_NON_PRELOADS_SYSTEM_SHAREDUIDS="+z2
 +"; original="+po+"; deoptimized="+pd+"; reboot requirement retained for static compiled policy");}}catch(Throwable th){
 Audit.error("shared UID policy",th);}}
public static boolean update(Object ob,Object o,boolean z){if(!Config.enb(1)||!Config.enb(3)||ob==null||o==null
 ||(((Integer)R.get(ob,"uidFlags")).intValue()&1)!=0){return false;}var od=d(ob);if(od==null){return false;}var p=R.get(ob,"mPackages");
if(p==null){return false;}try{var s=R.get(p,"mStorage");if(s!=null){p=s;}}catch(Throwable t){if(!(t instanceof NoSuchFieldException)){
 Shared.<RuntimeException>rethrow(t);}}int size=((Integer)R.noArgs(p,"size")).intValue();var ft=false;Object md=null;
for(int idx=0;idx<size;idx++){var ps=R.call(p,"valueAt",new Object[]{Integer.valueOf(idx)});if(ps==null){continue;}if(ps.equals(o)){ft=true;
 if(z){continue;}ps=o;}var cd=d(ps);if(cd==null){continue;}if(c(cd,od)){return false;}if(c(od,cd)){return false;}md=md==null?cd
 :R.call(md,"mergeLineageWith",new Object[]{cd,Integer.valueOf(2)});}if(!ft||md==null){return false;}
R.set(R.get(ob,"signatures"),"mSigningDetails",md);return true;}}
