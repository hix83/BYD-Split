package ru.logunov.bydsplit;

import android.content.Context;
import android.os.*;
import android.util.Log;
import org.json.JSONObject;
import java.util.*;
import java.util.concurrent.*;

/** Foreground consumers alone own the helper. No service, alarm, wake lock or parked retry. */
final class CoolantController {
    private static CoolantController instance;
    private static volatile long quietUntil;
    static synchronized CoolantController get(Context c){
        if(instance==null)instance=new CoolantController(c.getApplicationContext());
        return instance;
    }
    static void awaitDiagnosticQuiet()throws InterruptedException {
        long remaining=quietUntil-SystemClock.elapsedRealtime();
        if(remaining>0)Thread.sleep(Math.min(2100,remaining));
    }
    private final Context context;
    private final VehicleSleepController sleep;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<Object,Runnable> consumers=new LinkedHashMap<>();
    private final CoolantData data=new CoolantData();
    private final Runnable diagnosticsChanged=this::sync;
    private final Runnable retry=this::sync;
    private HelperSession owner;
    private int generation, failures;
    private boolean blocked;
    private volatile boolean permitted;
    private final Runnable expiry=()->{data.clear();publish();};
    private final Runnable startupTimeout=()->lost(generation);

    private CoolantController(Context c){context=c;sleep=VehicleSleepController.get(c);}

    void acquire(Object consumer,Runnable changed){
        boolean first=consumers.isEmpty();consumers.put(consumer,changed);
        if(first){failures=0;blocked=false;
            sleep.addListener(this,this::stateChanged);
            DtcScanController.get(context).addListener(diagnosticsChanged);
        }
        sync();changed.run();
    }
    void release(Object consumer){
        consumers.remove(consumer);
        if(consumers.isEmpty()){
            stop();sleep.removeListener(this);
            DtcScanController.get(context).removeListener(diagnosticsChanged);
        }
    }
    private void stateChanged(){
        // A new power-state event can rearm a failed helper; a timer cannot wake an OFF car.
        blocked=false;failures=0;sync();
    }
    private boolean allowed(){return CoolantData.allowed(!consumers.isEmpty(),sleep.automationAllowed(),
            AppPreferences.isDemoModeEnabled(context),DtcScanController.get(context).running);}
    private void sync(){
        if(!allowed()){stop();return;}
        if(blocked||owner!=null)return;
        permitted=true;
        final int token=++generation;
        try{
            owner=HelperSession.observe(line->main.post(()->accept(token,line)),
                    ()->main.post(()->lost(token)));
            HelperSession lease=owner;String arguments=lease.arguments();
            main.postDelayed(startupTimeout,10000);
            worker.execute(()->{
                try{if(lease.isOpen())LocalAdbManager.forCoolant(context).startCoolantReader(arguments);}
                catch(Exception e){Log.w("BYD_COOLANT","Reader unavailable",e);main.post(()->lost(token));}
            });
        }catch(Exception e){lost(token);}
    }
    private void accept(int token,String line){
        if(token!=generation||owner==null||!allowed()||line.length()>512)return;
        try{
            JSONObject message=new JSONObject(line);
            if("sample".equals(message.optString("kind"))){
                long now=SystemClock.elapsedRealtime(),at=message.getLong("at");
                if(at<0||now<at||now-at>=CoolantData.STALE_MS)return;
                main.removeCallbacks(startupTimeout);failures=0;
                data.accept(message.getInt("celsius"),at);
                main.removeCallbacks(expiry);main.postDelayed(expiry,Math.max(1,CoolantData.STALE_MS-(now-at)));
                publish();
            }else if("unavailable".equals(message.optString("kind"))){
                main.removeCallbacks(startupTimeout);data.clear();main.removeCallbacks(expiry);publish();
            }else if("stopped".equals(message.optString("kind"))){
                blocked=true;stop();
            }
        }catch(Exception e){Log.w("BYD_COOLANT","Invalid reader response",e);}
    }
    private void lost(int token){
        if(token!=generation||owner==null)return;
        stop();failures++;
        if(allowed()&&!blocked&&failures<3)main.postDelayed(retry,30000);
    }
    private void stop(){
        permitted=false;
        generation++;
        main.removeCallbacks(retry);main.removeCallbacks(startupTimeout);main.removeCallbacks(expiry);
        if(owner!=null){owner.close();owner=null;quietUntil=SystemClock.elapsedRealtime()+2100;}
        data.clear();publish();
    }
    Integer current(){return permitted&&sleep.automationAllowed()?data.current(SystemClock.elapsedRealtime()):null;}
    private void publish(){for(Runnable listener:new ArrayList<>(consumers.values()))listener.run();}
}
