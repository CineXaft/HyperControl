package com.cinexaft.hypercontrol.hook.systemframework.core;
import android.util.Log;
import java.util.concurrent.atomic.AtomicIntegerArray;
final class Audit{private static final String T="HyperControl.Core";
private static final AtomicIntegerArray h=new AtomicIntegerArray(10);static void error(String m,Throwable error){Log.e(T,m,error);}
static void hit(int fx,String l){int count=h.incrementAndGet(fx);if(((count-1)&count)==0){
 note("HIT "+com.cinexaft.hypercontrol.base.Entry.Keys.name(fx)+" #"+count+" "+l);}}static void note(String m){Log.i(T,m);}}
