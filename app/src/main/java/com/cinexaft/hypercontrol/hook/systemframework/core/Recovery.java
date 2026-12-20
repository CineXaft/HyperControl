package com.cinexaft.hypercontrol.hook.systemframework.core;
import android.content.pm.*;
import java.lang.reflect.*;
import java.security.cert.Certificate;
import java.util.List;
import io.github.libxposed.api.XposedInterface.*;
public final class Recovery{
public static void bytes(Chain c,Object[]oa)throws IllegalAccessException,NoSuchMethodException,InstantiationException,ClassNotFoundException,InvocationTargetException{
List l;if(Config.enb(5)){return;}Constructor<?>dc=Class.forName("sun.security.pkcs.PKCS7").getDeclaredConstructor(byte[].class);
dc.setAccessible(true);var oni=dc.newInstance(c.getArg(0));Object[]o=(Object[])R.noArgs(oni,"getSignerInfos");
if(o==null||o.length==0||(l=(List)R.call(o[0],"getCertificateChain",new Object[]{oni}))==null||l.isEmpty()){return;}
oa[0]=(Certificate[])l.toArray(new Certificate[l.size()]);oa[1]=null;Audit.hit(1,"PKCS7 certificate chain recovered (typed Certificate[])");}
private static Signature[]co(Object ob,String s)throws IllegalAccessException,NoSuchMethodException,InstantiationException,ClassNotFoundException,InvocationTargetException{
var cl=Class.forName("android.util.jar.StrictJarFile");var c2=Boolean.TYPE;Constructor<?>dc=cl.getDeclaredConstructor(String.class,c2,c2);
dc.setAccessible(true);var oni=dc.newInstance(s,Boolean.TRUE,Boolean.FALSE);try{
 var oc=R.call(oni,"findEntry",new Object[]{"AndroidManifest.xml"});var c3=Class.forName("android.util.apk.ApkSignatureVerifier");
 var de=c3.getDeclaredMethod("loadCertificates",Class.forName("android.content.pm.parsing.result.ParseInput"),cl,java.util.zip.ZipEntry.class);
 de.setAccessible(true);var ona=R.noArgs(de.invoke(null,ob,oni,oc),"getResult");
 var dm=c3.getDeclaredMethod("convertToSignatures",Certificate[][].class);dm.setAccessible(true);return(Signature[])dm.invoke(null,ona);
}finally{try{R.noArgs(oni,"close");}catch(Throwable t){}}}
private static boolean e(Throwable th){for(int i=0;th!=null&&i<4;i++){
 if("android.content.pm.PackageParser$PackageParserException".equals(th.getClass().getName())&&((Integer)R.get(th,"error")).intValue()== -103){
 return true;}th=th.getCause();}return false;}
private static Signature[]f(){
return new Signature[]{new Signature("308203c6308202aea003020102021426d148b7c65944abcf3a683b4c3dd3b139c4ec85300d06092a864886f70d01010b05003074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f6964301e170d3139303130323138353233385a170d3439303130323138353233385a3074310b3009060355040613025553311330110603550408130a43616c69666f726e6961311630140603550407130d4d6f756e7461696e205669657731143012060355040a130b476f6f676c6520496e632e3110300e060355040b1307416e64726f69643110300e06035504031307416e64726f696430820122300d06092a864886f70d01010105000382010f003082010a028201010087fcde48d9beaeba37b733a397ae586fb42b6c3f4ce758dc3ef1327754a049b58f738664ece587994f1c6362f98c9be5fe82c72177260c390781f74a10a8a6f05a6b5ca0c7c5826e15526d8d7f0e74f2170064896b0cf32634a388e1a975ed6bab10744d9b371cba85069834bf098f1de0205cdee8e715759d302a64d248067a15b9beea11b61305e367ac71b1a898bf2eec7342109c9c5813a579d8a1b3e6a3fe290ea82e27fdba748a663f73cca5807cff1e4ad6f3ccca7c02945926a47279d1159599d4ecf01c9d0b62e385c6320a7a1e4ddc9833f237e814b34024b9ad108a5b00786ea15593a50ca7987cbbdc203c096eed5ff4bf8a63d27d33ecc963990203010001a350304e300c0603551d13040530030101ff301d0603551d0e04160414a361efb002034d596c3a60ad7b0332012a16aee3301f0603551d23041830168014a361efb002034d596c3a60ad7b0332012a16aee3300d06092a864886f70d01010b0500038201010022ccb684a7a8706f3ee7c81d6750fd662bf39f84805862040b625ddf378eeefae5a4f1f283deea61a3c7f8e7963fd745415153a531912b82b596e7409287ba26fb80cedba18f22ae3d987466e1fdd88e440402b2ea2819db5392cadee501350e81b8791675ea1a2ed7ef7696dff273f13fb742bb9625fa12ce9c2cb0b7b3d94b21792f1252b1d9e4f7012cb341b62ff556e6864b40927e942065d8f0f51273fcda979b8832dd5562c79acf719de6be5aee2a85f89265b071bf38339e2d31041bc501d5e0c034ab1cd9c64353b10ee70b49274093d13f733eb9d3543140814c72f8e003f301c7a00b1872cc008ad55e26df2e8f07441002c4bcb7dc746745f0db")};
}
private static Signature[]prev(String s)throws PackageManager.NameNotFoundException{PackageManager pm;android.content.pm.PackageInfo pai;
android.content.pm.SigningInfo si;var x=Config.context;
if(x==null||(pai=(pm=x.getPackageManager()).getPackageArchiveInfo(s,0))==null||(si=pm.getPackageInfo(pai.packageName,134217728).signingInfo)==null){
 return null;}return si.getSigningCertificateHistory();}
public static void v1(Chain c,Object[]oa)throws IllegalAccessException,NoSuchMethodException,InstantiationException,ClassNotFoundException,InvocationTargetException{
var ob=oa[0];var bj=oa[1];var z=false;if(ob!=null){
 if(Boolean.TRUE.equals(R.noArgs(ob,"isError"))&&((Integer)R.noArgs(ob,"getErrorCode")).intValue()== -103){z=true;}}
if(z||(bj!=null&&e((Throwable)bj))){var a=c.getArg(0);var s=(String)c.getArg(1);Signature[]sap=null;var z2=false;if(Config.enb(5)){try{
 sap=prev(s);if(sap!=null){z2=true;}}catch(Throwable th){Audit.error("previous-signature lookup failed; following original fallback",th);}}
 if(sap==null){if(Config.enb(1)){try{sap=co(a,s);}catch(Throwable t){
 Audit.error("manifest certificate recovery failed; following original fallback",t);}}if(sap==null){sap=f();
 Audit.note("RECOVERY used the Core Patch N built-in fallback certificate (not the platform signing key)");}}var ow=w(sap);R.noArgs(a,"reset");
 var oc=R.call(a,"success",new Object[]{ow});if(oc!=null){oa[0]=oc;oa[1]=null;Audit.hit(4,"verifyV1Signature recovered error -103");if(z2){
 Audit.hit(5,"installed package certificate history reused during V1 recovery");}}}}
private static Object w(Signature[]sa)throws IllegalAccessException,NoSuchMethodException,InstantiationException,ClassNotFoundException,InvocationTargetException{
var cl=Class.forName("android.content.pm.SigningDetails");Constructor<?>dc=cl.getDeclaredConstructor(Signature[].class,Integer.TYPE);
dc.setAccessible(true);var oni=dc.newInstance(sa,1);
Constructor<?>d=Class.forName("android.util.apk.ApkSignatureVerifier$SigningDetailsWithDigests").getDeclaredConstructor(cl,java.util.Map.class);
d.setAccessible(true);return d.newInstance(oni,null);}}
