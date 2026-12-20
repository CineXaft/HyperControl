package com.cinexaft.hypercontrol.hook.xms;
import android.os.Bundle;
import android.util.Log;
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect;
import java.lang.reflect.Method;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.result.ClassData;
import com.cinexaft.hypercontrol.base.Entry.*;
public final class XmsAuth{private static final String T="HyperControl.XMS",S="Auth is successful",B=Bundle.class.getName();
private static boolean ok;
private XmsAuth(){}
public static synchronized void install(ClassLoader l){if(ok)return;try{com.cinexaft.hypercontrol.base.Entry.loadDK();
 try(DexKitBridge d=DexKitBridge.create(l,false)){for(ClassData s:d.findClass(new org.luckypray.dexkit.query.FindClass()
 .matcher(new org.luckypray.dexkit.query.matchers.ClassMatcher().usingStrings(S)))){var su=find(s,l,0);var f=find(s,l,1);
 if(su==null||f==null)continue;if(!Hooks.install(f,c->{if(!State.enb(13))return c.proceed();var e=c.getArg(0);
 if(e==null||e instanceof Bundle||e instanceof CharSequence){return c.proceed();}try{return su.invoke(c.getThisObject());
 }catch(ReflectiveOperationException ewbs){Reflect.log(ewbs);return c.proceed();}}))continue;ok=true;
 Log.i(T,"focus-auth result hook installed: "+f);return;}Log.w(T,"auth session not found; feature inactive");}}catch(Throwable e){
 Reflect.log(e);}}
private static Method find(ClassData o,ClassLoader l,int pc)throws ReflectiveOperationException{Method fo=null;
for(org.luckypray.dexkit.result.MethodData data:o.getMethods()){if(!B.equals(data.getReturnTypeName())
 ||data.getParamTypes().size()!=pc)continue;if(fo!=null)return null;fo=data.getMethodInstance(l);}return fo;}}
