package ru.logunov.bydsplit;

import android.app.*;
import android.content.*;
import android.os.*;
import java.lang.reflect.*;

/** Parked read-only verification. Simulated app power states never change vehicle power. */
public final class CoolantVehicleInstrumentation extends Instrumentation {
    private Bundle options;
    @Override public void onCreate(Bundle args){options=args;super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();VehicleSleepController sleep=null;VehicleSleepState.Mode original=null;
        try{
            if(!"true".equals(options.getString("readOnlyOnVehicle")))throw new IllegalStateException("Explicit read-only vehicle check required");
            Context c=getTargetContext();
            if(AppPreferences.isDemoModeEnabled(c))throw new IllegalStateException("Real mode required");
            Activity activity=startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            main(()->invoke(activity,"showVehicleDashboard",new Class<?>[]{boolean.class},false));
            sleep=VehicleSleepController.get(c);long until=SystemClock.elapsedRealtime()+15000;
            while(sleep.mode()!=VehicleSleepState.Mode.RUNNING&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100);
            check(sleep.mode()==VehicleSleepState.Mode.RUNNING,"READY vehicle required");
            CoolantController reader=CoolantController.get(c);awaitSample(reader);
            result.putInt("coolantBefore",reader.current());original=sleep.mode();
            for(VehicleSleepState.Mode mode:new VehicleSleepState.Mode[]{VehicleSleepState.Mode.OFF_PENDING,VehicleSleepState.Mode.UNKNOWN,VehicleSleepState.Mode.CHARGING,VehicleSleepState.Mode.SLEEP}){
                final VehicleSleepController state=sleep;
                HelperSession owner=(HelperSession)get(reader,"owner");
                main(()->{set(state,"mode",mode);invoke(reader,"stateChanged",new Class<?>[0]);});
                check(reader.current()==null,"stale coolant retained in "+mode);
                check(owner==null||!owner.isOpen(),"owner retained in "+mode);
                check(get(reader,"owner")==null,"helper was started in "+mode);
            }
            Bundle phase=new Bundle();phase.putString("phase","OFF policy active; helper owner closed");sendStatus(0,phase);
            SystemClock.sleep(12000);
            check(get(reader,"owner")==null&&reader.current()==null,"parked retry restarted helper");
            final VehicleSleepController state=sleep;
            main(()->{set(state,"mode",VehicleSleepState.Mode.RUNNING);invoke(reader,"stateChanged",new Class<?>[0]);});
            awaitSample(reader);
            main(()->activity.moveTaskToBack(true));SystemClock.sleep(3000);
            check(get(reader,"owner")==null&&reader.current()==null,"hidden UI kept diagnostic reader");
            Bundle hidden=new Bundle();hidden.putString("phase","hidden UI owner closed");sendStatus(0,hidden);
            SystemClock.sleep(11000);check(get(reader,"owner")==null,"hidden UI retry");
            main(()->c.startActivity(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            awaitSample(reader);
            result.putInt("coolantAfter",reader.current());
            result.putString("result","PASS: live PID05; immediate OFF/UNKNOWN/CHARGING/SLEEP owner close; no parked/hidden retry; foreground recovery");
        }catch(Throwable error){result.putString("error",android.util.Log.getStackTraceString(error));}
        finally{
            if(sleep!=null&&original!=null){final VehicleSleepController state=sleep;final VehicleSleepState.Mode restore=original;main(()->{set(state,"mode",restore);invoke(CoolantController.get(getTargetContext()),"stateChanged",new Class<?>[0]);});}
        }
        finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
    }
    private void main(Runnable r){runOnMainSync(r);waitForIdleSync();}
    private static void awaitSample(CoolantController reader){long end=SystemClock.elapsedRealtime()+15000;while(reader.current()==null&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(100);check(reader.current()!=null,"No live coolant reply");}
    private static Object get(Object o,String name){try{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}catch(Exception e){throw new RuntimeException(e);}}
    private static void set(Object o,String name,Object value){try{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,value);}catch(Exception e){throw new RuntimeException(e);}}
    private static void invoke(Object o,String name,Class<?>[] types,Object...args){try{Method m=o.getClass().getDeclaredMethod(name,types);m.setAccessible(true);m.invoke(o,args);}catch(Exception e){throw new RuntimeException(e);}}
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
}
