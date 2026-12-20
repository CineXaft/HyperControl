package com.cinexaft.hypercontrol.hook.systemframework.core;
public final class R{public static boolean a(Class<?>ty,Object v){if(!ty.isPrimitive())return v==null||ty.isInstance(v);
if(ty==int.class)return v instanceof Integer;if(ty==boolean.class)return v instanceof Boolean;return ty==long.class&&v instanceof Long;}
@SuppressWarnings("unchecked")private static<T extends Throwable>void rethrow(Throwable e)throws T{throw(T)e;}
public static Object call(Object t,String name,Object[]arguments){try{for(Class<?>o=t.getClass();o!=null;o=o.getSuperclass()){
 methods:for(java.lang.reflect.Method m:o.getDeclaredMethods()){if(!name.equals(m.getName()))continue;Class<?>[]args=m.getParameterTypes();
 if(args.length!=arguments.length)continue;for(int idx=0;idx<args.length;idx++){if(!a(args[idx],arguments[idx]))continue methods;}
 m.setAccessible(true);return m.invoke(t,arguments);}}throw new NoSuchMethodException(t.getClass().getName()+"#"+name);}catch(Throwable e){
 rethrow(e);return null;}}
public static java.lang.reflect.Field getF(Class<?>ty,String name)throws NoSuchFieldException{for(Class<?>o=ty;o!=null;o=o.getSuperclass()){
 try{var fld=o.getDeclaredField(name);fld.setAccessible(true);return fld;}catch(NoSuchFieldException ig){}}
throw new NoSuchFieldException(ty==null?name:ty.getName()+"#"+name);}
public static Object get(Object t,String name){try{return getF(t.getClass(),name).get(t);}catch(Throwable e){rethrow(e);return null;}}
public static Object noArgs(Object t,String name){return call(t,name,new Object[0]);}
public static void set(Object t,String name,Object v){try{getF(t.getClass(),name).set(t,v);}catch(Throwable e){rethrow(e);}}
public static boolean stack(String...names){for(StackTraceElement fr:Thread.currentThread().getStackTrace()){for(String name:names){
 if(name.equals(fr.getMethodName()))return true;}}return false;}}
