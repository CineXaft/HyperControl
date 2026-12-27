package com.cinexaft.hypercontrol.hook.systemframework.core;
import com.cinexaft.hypercontrol.base.HookScope.Chain;
import com.cinexaft.hypercontrol.base.HookScope.Hooker;
public final class NHook implements Hooker{private volatile boolean d;
private final int fi,k;
private final String l;
public NHook(int i,int i2,String s){this.fi=i;this.k=i2;this.l=s;}
private void f(Throwable th){this.d=true;Audit.error("DISABLED reflection/override failure: ".concat(this.l),th);}
private void hit(){Audit.hit(this.fi,this.l);}
public Object intercept(Chain c)throws Throwable{if(this.d){return c.proceed();}
if(Engine.guarding.get()!=0&&Boolean.TRUE.equals(Engine.origin.get())){return c.proceed();}int i=this.k;
if(!Config.enb(this.fi))return c.proceed();var ao=false;var r=false;try{switch(i){case 0:hit();return null;case 1:hit();return Boolean.TRUE;
 case 2:hit();return Boolean.FALSE;case 3:hit();return Integer.valueOf(0);case 4:byte[]b=(byte[])c.getArg(0);if(b.length>=32){
 byte[]di=java.util.Arrays.copyOfRange(b,0,32);hit();return di;}break;case 5:int ca=((Integer)c.getArg(1)).intValue();if(ca!=4&&ca!=16){hit();
 return Boolean.TRUE;}break;case 6:if(Config.enb(1)&&R.stack("verifySignatures")){hit();return Boolean.TRUE;}break;case 7:
 if((((android.content.pm.ApplicationInfo)c.getThisObject()).flags&129)!=0){hit();return Boolean.TRUE;}break;case 8:var ta=c.getThisObject();
 R.set(ta,"mInstallFlags",Integer.valueOf(((Integer)R.get(ta,"mInstallFlags")).intValue()|524288));hit();break;case 9:ao=true;break;case 10:
 r=!Config.enb(5);break;case 11:case 12:if(R.stack("preparePackage","reconcileInstallPackages","preparePackageLI","installPackageLI")){hit();
 return Boolean.TRUE;}break;case 13:ao=Config.enb(1);break;case 14:r=true;break;case 15:case 16:
 if(Config.enb(1)&&Shared.update(c.getThisObject(),c.getArg(0),i==16)){hit();}break;default:break;}}catch(Throwable t){f(t);}if(ao){
 var re=c.proceed();try{if(i==9){R.set(c.getThisObject(),"signatureSchemeRollbackProtectionsEnforced",Boolean.FALSE);hit();
 }else if(Boolean.FALSE.equals(re)&&java.util.Objects.equals(R.noArgs(c.getArg(1),"getPackageName"),c.getArg(0))){re=Boolean.TRUE;hit();}
 }catch(Throwable t){f(t);}return re;}if(r){Object[]o=new Object[2];try{o[0]=c.proceed();}catch(Throwable t){o[1]=t;}try{if(i==10){
 Recovery.bytes(c,o);}else{Recovery.v1(c,o);}}catch(Throwable t){f(t);}if(o[1]!=null){throw(Throwable)o[1];}return o[0];}return c.proceed();}}
