package ru.logunov.bydsplit;

import android.content.Context;
import android.os.*;
import org.json.*;
import java.util.concurrent.*;

/** A visible tool dialog owns its single operation and cancels it on close/sleep. */
final class VehicleToolsController {
    static volatile boolean diagnosticActive;
    private final Context context;private final Runnable changed;private final boolean tpms;
    private final Handler main=new Handler(Looper.getMainLooper());private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final VehicleSleepController sleep;private HelperSession owner;private volatile int generation;private volatile boolean closed;
    boolean running;JSONObject result,lastOperationResult;VehicleTelemetrySnapshot telemetry=VehicleTelemetrySnapshot.EMPTY;String message="Нажмите «Обновить», чтобы прочитать автомобиль";
    VehicleToolsController(Context c,boolean tpms,Runnable changed){context=c.getApplicationContext();this.tpms=tpms;this.changed=changed;sleep=VehicleSleepController.get(c);}
    void start(String operation){
        if(running||closed)return;
        lastOperationResult=null;
        if(AppPreferences.isDemoModeEnabled(context)){demo(operation);changed.run();return;}
        if(!sleep.diagnosticReadAllowed()){message="Включите автомобиль; селектор должен быть в P";changed.run();return;}
        if(tpms&&(diagnosticActive||DtcScanController.get(context).running)){message="Дождитесь окончания диагностики";changed.run();return;}
        int token=++generation;running=true;message="Проверка доступа к автомобилю…";
        if(tpms){diagnosticActive=true;DtcScanController.get(context).toolsChanged();}
        sleep.addListener(this,()->{if(running&&!sleep.diagnosticReadAllowed())cancel();});
        if(!running||token!=generation)return;
        try{
            owner=HelperSession.observe(line->main.post(()->accept(token,line)),()->main.postDelayed(()->{if(running&&token==generation)finish("Помощник завершён без подтверждённого ответа");},100));
            String arguments=owner.arguments();main.postDelayed(timeout,tpms?40000:12000);changed.run();
            worker.execute(()->{try{
                if(tpms){VehicleTelemetrySnapshot sample=LocalAdbManager.get(context).readVehicleTelemetry();main.post(()->{if(token==generation&&!closed){telemetry=sample;changed.run();}});}
                if(token!=generation||closed)return;
                if(tpms)LocalAdbManager.forDiagnostics(context).startTpmsRead(arguments);else LocalAdbManager.get(context).startWiper(operation,arguments);
            }catch(Exception e){main.post(()->{if(token==generation&&!closed)finish("Нет доступа: проверьте локальное ADB-подключение");});}});
        }catch(Exception e){finish("Не удалось запустить помощник");}
    }
    private final Runnable timeout=()->finish("Проверка остановлена по времени");
    private void accept(int token,String line){
        if(token!=generation||!running||closed||line.length()>8192)return;
        try{
            JSONObject value=new JSONObject(line);if(!"finished".equals(value.optString("kind")))return;
            if(tpms&&!"DONE".equals(value.optString("state"))){finish("Чтение не завершено: "+value.optString("reason","нет ответа"));return;}
            if(tpms){
                JSONArray slots=value.optJSONArray("slots");int valid=0;
                if(slots!=null&&slots.length()==4)for(int i=0;i<4;i++)if(TpmsProtocol.slot(TpmsProtocol.DIDS[i],DtcProtocol.unhex(slots.optString(i)))!=null)valid++;
                if(valid==0){finish("Блок не вернул поддерживаемый формат ID датчиков. Предыдущее чтение сохранено.");return;}
            }
            result=value;lastOperationResult=value;
            if(tpms){context.getSharedPreferences("tyres",0).edit().putString("last_read",value.toString()).apply();finish("Считано "+java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(value.optLong("at"))));}
            else finish(value.optString("message","Нет подтверждения"));
        }catch(Exception e){finish("Некорректный ответ автомобиля");}
    }
    private void finish(String message){
        generation++;running=false;this.message=message;main.removeCallbacks(timeout);if(owner!=null)owner.close();owner=null;sleep.removeListener(this);
        if(tpms){diagnosticActive=false;DtcScanController.get(context).toolsChanged();}if(!closed)changed.run();
    }
    void cancel(){if(running)finish("Операция отменена");}
    void close(){closed=true;cancel();worker.shutdownNow();main.removeCallbacksAndMessages(null);}
    private void demo(String operation){
        try{
            if(tpms){JSONArray slots=new JSONArray();for(int i=0;i<4;i++)slots.put(String.format(java.util.Locale.ROOT,"6233%02X%08X00000000000000",5+i,0x12345001+i));result=new JSONObject().put("slots",slots).put("dtc","5902FF").put("demo",true);telemetry=VehicleTelemetrySnapshot.demo();message="Пример датчиков · автомобиль не опрашивается";}
            else {result=new JSONObject().put("support",2).put("equipped",true).put("position",operation.equals("raise")?1:2).put("canActuate",true).put("power",2).put("gear",1).put("speed",0).put("outcome",operation.equals("read")?"READ":"OK").put("demo",true);message="Демонстрация · дворники автомобиля не перемещаются";}
            lastOperationResult=result;
        }catch(Exception ignored){}
    }
}
