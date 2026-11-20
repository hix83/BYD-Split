package ru.logunov.bydsplit;
import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.*;
import java.lang.reflect.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Emulator-only wake regression: missing readiness, stale queued work and foreground/sleep gates. */
public final class EmbeddedWakeInstrumentation extends Instrumentation {
 private MainActivity activity;private EmbeddedAppPane pane;private ShellBridgeClient bridge;
 @Override public void onCreate(Bundle args){super.onCreate(args);start();}
 @Override public void onStart(){Bundle out=new Bundle();try{
  check(Build.HARDWARE.contains("ranchu")||Build.HARDWARE.contains("goldfish"),"Emulator only");
  cancellation();wakePane();foregroundModes();
  out.putString("result","PASS: cancelled pre-wake requests stay cancelled; same-active pane restores after readiness; charging foreground allowed; sleep/hidden charging closes helpers");
  finish(Activity.RESULT_OK,out);
 }catch(Throwable e){out.putString("error",android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,out);}finally{
  runOnMainSync(()->{if(pane!=null)pane.release();if(activity!=null)activity.finish();});if(bridge!=null)bridge.close();
 }}
 private void cancellation()throws Exception{
  CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(1);AtomicInteger calls=new AtomicInteger();AtomicBoolean accepted=new AtomicBoolean(true);
  bridge=new ShellBridgeClient(getTargetContext(),(c,p,d,a,o)->{calls.incrementAndGet();entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return true;});
  bridge.launchOnDisplay("com.android.settings/.Settings",1,value->{accepted.set(value);finished.countDown();});check(entered.await(2,TimeUnit.SECONDS),"request entered");
  bridge.setHostActive(false);bridge.setHostActive(true);release.countDown();check(finished.await(3,TimeUnit.SECONDS),"cancel completes");check(!accepted.get()&&calls.get()==1,"stale request succeeded after wake");bridge.close();
 }
 private void wakePane()throws Exception{
  Context c=getTargetContext();AppPreferences.get(c).edit().putBoolean(AppPreferences.KEY_DEMO_MODE,true).commit();
  set(VehicleSleepController.get(c),"mode",VehicleSleepState.Mode.SLEEP);
  activity=(MainActivity)startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("demo_mode",true));
  AtomicInteger calls=new AtomicInteger();bridge=new ShellBridgeClient(c,(component,pkg,display,allowed,owner)->{calls.incrementAndGet();return allowed.getAsBoolean();});bridge.setHostActive(false);
  runOnMainSync(()->{
   AppEntry entry=new AppEntry("Settings",new ComponentName("com.android.settings","com.android.settings.Settings"),null);
   pane=new EmbeddedAppPane(activity,entry,"wake-regression",bridge,()->{},x->{},x->{},()->{},x->{},x->entry,x->{},()->{},false,0,1);
   pane.setHostActive(false);((FrameLayout)activity.findViewById(android.R.id.content)).addView(pane,new FrameLayout.LayoutParams(600,400));
  });SystemClock.sleep(300);
  runOnMainSync(()->pane.setHostActive(true));SystemClock.sleep(1000);
  check((boolean)get(pane,"needsTaskRestore")&&calls.get()==0,"failed startup was forgotten");
  bridge.setHostActive(true);runOnMainSync(()->pane.setHostActive(true));SystemClock.sleep(600);
  check(!(boolean)get(pane,"needsTaskRestore")&&calls.get()==1,"same-active readiness did not restore exactly once");
  runOnMainSync(()->pane.setHostActive(false));int before=calls.get();SystemClock.sleep(600);check(calls.get()==before,"launch work continued while inactive");
 }
 private void foregroundModes()throws Exception{
  VehicleSleepController sleep=VehicleSleepController.get(activity);
  runOnMainSync(()->{set(sleep,"mode",VehicleSleepState.Mode.CHARGING);invoke(activity,"applyVehicleSleep");});
  check(MainActivity.foregroundInputAllowed()&&!sleep.automationAllowed(),"charging foreground wrongly needs READY");
  HelperSession owner=(HelperSession)get(activity,"helperSession");check(owner!=null&&owner.isOpen(),"foreground input owner missing");
  runOnMainSync(()->{set(sleep,"mode",VehicleSleepState.Mode.SLEEP);invoke(activity,"applyVehicleSleep");});
  check(!MainActivity.foregroundInputAllowed()&&!owner.isOpen(),"sleep did not close input owner");
  runOnMainSync(()->{set(sleep,"mode",VehicleSleepState.Mode.CHARGING);set(activity,"resumed",false);invoke(activity,"applyVehicleSleep");});
  check(!MainActivity.foregroundInputAllowed()&&!((HelperSession)get(activity,"helperSession")).isOpen(),"hidden charging retained input owner");
 }
 private static Object get(Object o,String name){try{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}catch(Exception e){throw new RuntimeException(e);}}
 private static void set(Object o,String name,Object value){try{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,value);}catch(Exception e){throw new RuntimeException(e);}}
 private static void invoke(Object o,String name){try{Method m=o.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(o);}catch(Exception e){throw new RuntimeException(e);}}
 private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
}
