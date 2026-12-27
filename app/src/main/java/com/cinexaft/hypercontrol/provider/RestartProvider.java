package com.cinexaft.hypercontrol.provider;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.os.Process;
import android.util.Log;
import com.cinexaft.hypercontrol.base.Entry.Targets;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static com.cinexaft.hypercontrol.R.string.*;
import static com.cinexaft.hypercontrol.provider.DebugRoot.*;
public final class RestartProvider extends android.content.ContentProvider{
    public static final String METHOD="restart_app";
    public static final Uri URI = Uri.parse("content://com.cinexaft.hypercontrol.restart");
private static final int RTS=10;
private static final AtomicBoolean BUSY=new AtomicBoolean();
private static Bundle r(int c,String m){var b=new Bundle();b.putInt("code",c);b.putString("message",m);return b;}
private static Bundle pr(Context x,String t){try{var c=rr(command(x,t));if(c==null)return r(31,x.getString(hc_restart_timeout));
 int m=Targets.FRAMEWORK.equals(t)||Targets.SYSTEM_UI.equals(t)?hc_restart_sent:hc_stopped;return c==0?r(0,x.getString(m))
 :r(c,x.getString(hc_restart_failed,c));}catch(PackageManager.NameNotFoundException er){return r(33,x.getString(hc_unavailable));
}catch(InterruptedException er){Thread.currentThread().interrupt();return r(32,x.getString(hc_restart_timeout));
}catch(IOException|RuntimeException er){Log.e("HyperControl","Root operation failed",er);return r(32,x.getString(hc_restart_error));}}
private static Bundle sds(Context x,boolean enb){var u=x.getSystemService(UserManager.class);
if(u==null||!u.isSystemUser()||!u.isAdminUser()||u.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES)){
 return r(33,x.getString(hc_debug_restricted));}try{
 long exp=android.os.SystemClock.elapsedRealtime()/1000+RTS;
 Integer c=rr(DebugRoot.command(enb,exp));
 if(c==null||c==31)return r(31,x.getString(hc_debug_timeout));if(c==0)return r(0,null);
 Log.w("HyperControl","Debug operation did not succeed: "+USB+" (code "+c+")");}catch(InterruptedException er){
 Thread.currentThread().interrupt();return r(31,x.getString(hc_debug_timeout));}catch(IOException|RuntimeException er){
 Log.e("HyperControl","Debug operation failed: "+USB,er);}return r(32,x.getString(hc_debug_write_failed));}
private static Integer rr(String command)throws IOException,InterruptedException{java.lang.Process p=null;try{
 p=new ProcessBuilder("su","-c",command).redirectErrorStream(true).redirectOutput(new java.io.File("/dev/null")).start();
 return p.waitFor(RTS,TimeUnit.SECONDS)?p.exitValue():null;}finally{if(p!=null){if(p.isAlive()){p.destroyForcibly();try{
 if(!p.waitFor(1,TimeUnit.SECONDS)){Log.w("HyperControl","su termination unconfirmed; operation outcome unknown");}
 }catch(InterruptedException er){Thread.currentThread().interrupt();}}try{p.getOutputStream().close();}catch(IOException ig){}}}}
private static String command(Context x,String t)throws PackageManager.NameNotFoundException{var ro="[ \"$(id -u)\" = 0 ] || exit 20; ";
if(Targets.FRAMEWORK.equals(t))return ro+"exec reboot";var ap=x.getPackageManager().getApplicationInfo(t,0);
var st="am force-stop --user "+(Process.myUid()/100000)+" '"+t+"'";if(!Targets.SYSTEM_UI.equals(t))return ro+"exec "+st;
return ro+"pids=; for pid in $(pidof "+Targets.SYSTEM_UI+"); do "+"while read key uid rest; do if [ \"$key\" = Uid: ] && [ \"$uid\" = "+ap.uid
 +" ]; then pids=\"$pids $pid\"; break; fi; done < /proc/$pid/status; done; "+"if [ -n \"$pids\" ] && kill -9 $pids; then exit 0; fi; exec "+st;
}
public Bundle call(String me,String t,Bundle ex){var x=getContext();ApplicationInfo s;try{
 s=x.getPackageManager().getApplicationInfo(Targets.SETTINGS,0);}catch(PackageManager.NameNotFoundException er){
 throw new SecurityException("System Settings package not found",er);}
if(Binder.getCallingUid()!=s.uid||(s.flags&ApplicationInfo.FLAG_SYSTEM)==0){throw new SecurityException("Only system Settings UID is allowed");
}boolean debug=DebugRoot.METHOD.equals(me),enb=false;if(debug){if(!Targets.SETTINGS.equals(getCallingPackage())){
 throw new SecurityException("Only the Settings package may change debug switches");}
 @SuppressWarnings("deprecation")Object va=ex==null?null:ex.get(ENABLED);if(!(va instanceof Boolean)||ex.size()!=1){
 throw new IllegalArgumentException("Expected exactly one boolean debug switch value");}if(!USB.equals(t))throw new IllegalArgumentException("Unknown debug switch");
 enb=(boolean)va;
}else if(!METHOD.equals(me)||!Targets.canRun(t)||(ex!=null&&!ex.isEmpty())){throw new IllegalArgumentException("Invalid restart request");}
 long i=Binder.clearCallingIdentity();try{
 if(!BUSY.compareAndSet(false,true))return r(30,x.getString(hc_busy));
 try{return debug?sds(x,enb):pr(x,t);}finally{BUSY.set(false);}}finally{
 Binder.restoreCallingIdentity(i);}}
public int delete(Uri ur,String se,String[]a){throw new UnsupportedOperationException();}
public String getType(Uri ur){return null;}
public Uri insert(Uri ur,ContentValues values){throw new UnsupportedOperationException();}
public boolean onCreate(){return true;}
public android.database.Cursor query(Uri ur,String[]co,String se,String[]a,String or){return null;}
public int update(Uri ur,ContentValues values,String se,String[]a){throw new UnsupportedOperationException();}}
