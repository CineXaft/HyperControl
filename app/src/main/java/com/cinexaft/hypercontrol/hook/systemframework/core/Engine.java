package com.cinexaft.hypercontrol.hook.systemframework.core;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicInteger;
import io.github.libxposed.api.XposedInterface.*;
public final class Engine{private static boolean ok;
public static ClassLoader loader;
public static final ThreadLocal<Boolean>origin=new ThreadLocal<>();
public static final AtomicInteger guarding=new AtomicInteger();
private static final AtomicInteger sh=new AtomicInteger(),fh=new AtomicInteger(),sk=new AtomicInteger();
private static final String T="""
-1|17|com.android.server.SystemServer|startOtherServices|void|com.android.server.utils.TimingsTraceAndSlog|I
0|0|com.android.server.pm.PackageManagerServiceUtils|checkDowngrade|void|long,int,[Ljava.lang.String;,[I,android.content.pm.PackageInfoLite|S
0|0|com.android.server.pm.PackageManagerServiceUtils|checkDowngrade|void|com.android.server.pm.PackageSetting,android.content.pm.PackageInfoLite|S
0|0|com.android.server.pm.PackageManagerServiceUtils|checkDowngrade|void|com.android.server.pm.pkg.AndroidPackage,android.content.pm.PackageInfoLite|S
4|2|com.android.server.pm.PackageManagerServiceUtils|verifySignatures|boolean|com.android.server.pm.PackageSetting,com.android.server.pm.SharedUserSetting,com.android.server.pm.PackageSetting,android.content.pm.SigningDetails,boolean,boolean,boolean|S
4|3|android.util.apk.ApkSignatureVerifier|getMinimumSignatureSchemeVersionForTargetSdk|int|int|S
4|4|android.util.apk.ApkSigningBlockUtils|parseVerityDigestAndVerifySourceLength|[B|[B,long,android.util.apk.SignatureInfo|S
4|0|android.util.apk.ApkSigningBlockUtils|verifyIntegrityForVerityBasedAlgorithm|void|[B,java.io.RandomAccessFile,android.util.apk.SignatureInfo|S
4|1|java.security.MessageDigest|isEqual|boolean|[B,[B|S
4|1|android.util.jar.StrictJarVerifier|verifyMessageDigest|boolean|[B,[B|S
4|1|android.util.jar.StrictJarVerifier|verify|boolean|java.util.jar.Attributes,java.lang.String,[B,int,int,boolean,boolean|I
4|9|android.util.jar.StrictJarVerifier|<init>|void|java.lang.String,android.util.jar.StrictJarManifest,java.util.HashMap,boolean|C
1|10|android.util.jar.StrictJarVerifier|verifyBytes|[Ljava.security.cert.Certificate;|[B,[B|S
4|14|android.util.apk.ApkSignatureVerifier|verifyV1Signature|android.content.pm.parsing.result.ParseResult|android.content.pm.parsing.result.ParseInput,java.lang.String,boolean|S
4|0|com.android.server.pm.ScanPackageUtils|assertMinSignatureSchemeIsValid|void|com.android.server.pm.pkg.AndroidPackage,int|S
1|5|android.content.pm.SigningDetails|checkCapability|boolean|android.content.pm.SigningDetails,int|I
1|5|android.content.pm.SigningDetails|checkCapabilityRecover|boolean|android.content.pm.SigningDetails,int|I
3|6|android.content.pm.SigningDetails|hasCommonAncestor|boolean|android.content.pm.SigningDetails|I
2|1|android.content.pm.SigningDetails|signaturesMatchExactly|boolean|android.content.pm.SigningDetails|I
1|11|com.android.server.pm.KeySetManagerService|shouldCheckUpgradeKeySetLocked|boolean|com.android.server.pm.pkg.PackageStateInternal,com.android.server.pm.pkg.SharedUserApi,int|I
1|12|com.android.server.pm.KeySetManagerService|checkUpgradeKeySetLocked|boolean|com.android.server.pm.pkg.PackageStateInternal,com.android.server.pm.pkg.AndroidPackage|I
5|13|com.android.server.pm.InstallPackageHelper|doesSignatureMatchForPermissions|boolean|java.lang.String,com.android.internal.pm.parsing.pkg.ParsedPackage,int|I
3|15|com.android.server.pm.SharedUserSetting|addPackage|void|com.android.server.pm.PackageSetting|I
3|16|com.android.server.pm.SharedUserSetting|removePackage|boolean|com.android.server.pm.PackageSetting|I
6|8|com.android.server.pm.VerifyingSession|handleStartVerify|void||I
6|2|com.android.server.pm.VerifyingSession|isAdbVerificationEnabled|boolean|android.content.pm.PackageInfoLite,int,boolean|I
7|2|com.nothing.server.ex.NtConfigListServiceImpl|isInstallingAppForbidden|boolean|*|A
7|2|com.nothing.server.ex.NtConfigListServiceImpl|isStartingAppForbidden|boolean|*|A
8|7|android.content.pm.ApplicationInfo|isPackageWhitelistedForHiddenApis|boolean||I
9|2|android.content.res.AssetManager|containsAllocatedTable|boolean||I
""";
private static void linkH(Executable t,int fx,int k){try{t.setAccessible(true);
 com.cinexaft.hypercontrol.base.SettingsHook.Reflect.linkH(t,k==17?new Config.Boot():new NHook(fx,k,t.toString()),ExceptionMode.PROTECTIVE);
 sh.incrementAndGet();Audit.note("HOOK "+t);}catch(Throwable e){fh.incrementAndGet();Audit.error("Hook attachment failed: "+t,e);return;}
deopt(t);}
private static boolean deopt(Executable t){try{if(com.cinexaft.hypercontrol.base.Entry.mod.deoptimize(t))return true;
 Audit.note("WARN deoptimization returned false: "+t);}catch(Throwable e){
 Audit.error("Deoptimization failed (hook registration unchanged): "+t,e);}return false;}
public static boolean deopt(String o,String name){try{int matches=0;var su=true;for(Method me:loader.loadClass(o).getDeclaredMethods()){
 if(!name.equals(me.getName()))continue;su&=deopt(me);matches++;}if(matches==0)throw new NoSuchMethodException(o+"#"+name);
 Audit.note("DEOPT caller "+o+"#"+name+"; successful="+su);return su;}catch(Throwable e){Audit.error(o+"#"+name,e);return false;}}
public static synchronized void install(ClassLoader cl){if(ok)return;loader=cl;ok=true;Audit.note("INSTALL core; waiting for CONFIG");
for(String s:T.strip().split("\n"))t(s);verifyLinkedClasses();deopt("com.android.server.pm.ReconcilePackageUtils","reconcilePackages");
deopt("com.android.server.pm.PackageManagerServiceUtils","canJoinSharedUserId");rls();
Audit.note("INSTALL registration finished; inspect HOOK / FAIL / N/A separately, not a success ratio");}
public static String args(Executable t){var n=new java.util.StringJoiner(",");for(Class<?>ty:t.getParameterTypes())n.add(ty.getName());
return n.toString();}
private static void t(String s){try{String[]p=s.split("\\|",-1);int fx=Integer.parseInt(p[0]);int k=Integer.parseInt(p[1]);
 var o=loader.loadClass(p[2]);var c="<init>".equals(p[3]);int matches=0;for(Executable ex:c?o.getDeclaredConstructors():o.getDeclaredMethods()){
 if(!c){var me=(Method)ex;if(!p[3].equals(me.getName())||!p[4].equals(me.getReturnType().getName()))continue;
 if(!"A".equals(p[6])&&java.lang.reflect.Modifier.isStatic(me.getModifiers())!="S".equals(p[6]))continue;}
 if(!"*".equals(p[5])&&!p[5].equals(args(ex)))continue;linkH(ex,fx,k);matches++;}if(matches==0)throw new NoSuchMethodException(s);
}catch(Throwable e){if(s.contains("com.nothing.")){sk.incrementAndGet();
 Audit.note("N/A vendor blocklist target not available on this firmware: "+s);}else{fh.incrementAndGet();Audit.error(s,e);}}}
public static void verifyLinkedClasses(){
Class<?>[]li={R.class,Config.class,Audit.class,Config.Boot.class,NHook.class,Shared.class,Recovery.class};for(Class<?>ty:li){try{
 ty.getDeclaredMethods();Audit.note("VERIFY linked (not a functional test): "+ty.getName());}catch(Throwable e){Audit.error(ty.getName(),e);}}}
private static void rls(){int su=sh.get();int f=fh.get();int ski=sk.get();Audit.note("INSTALL statistics: Total="+(su+f+ski)+" Successful="+su
 +" Failed="+f+" Skipped="+ski);if(f>0)Audit.note("INSTALL WARNING: "+f+" hook(s) failed to install");}
public static String getLoadingStats(){return"successful="+sh.get()+" failed="+fh.get()+" skipped="+sk.get();}}
