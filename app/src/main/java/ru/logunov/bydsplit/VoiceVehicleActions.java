package ru.logunov.bydsplit;

import android.content.Context;
import android.os.*;
import org.json.JSONObject;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Same guarded actions for button speech and «Сон». Call on a worker, never the main thread. */
final class VoiceVehicleActions {
    static boolean handles(VoiceCommands.Command c){return c.action==VoiceCommands.Action.BODY||c.action==VoiceCommands.Action.COMFORT||c.action==VoiceCommands.Action.SOC||c.action==VoiceCommands.Action.FUEL||c.action==VoiceCommands.Action.VOLTAGE||c.action==VoiceCommands.Action.WIPER_RAISE||c.action==VoiceCommands.Action.WIPER_PARK;}
    static String execute(Context context,VoiceCommands.Command c,BooleanSupplier active){
        if(!active.getAsBoolean())return "Отменено";
        if(c.action==VoiceCommands.Action.WIPER_RAISE||c.action==VoiceCommands.Action.WIPER_PARK)return wiper(context,c.action==VoiceCommands.Action.WIPER_RAISE,active);
        if(!VehicleSleepController.get(context).pollingAllowed())return "Автомобиль спит";
        if(AppPreferences.isDemoModeEnabled(context))return "Демонстрационный режим: команды машине не отправляются";
        LocalAdbManager adb=LocalAdbManager.get(context);
        if (c.action == VoiceCommands.Action.BODY) return body(adb, c.body, c.value == 1, active);
        if(c.action==VoiceCommands.Action.COMFORT){
            ComfortState state=adb.readComfortPanel();
            if(c.field==ComfortState.Field.DRIVER_TEMP&&!Integer.valueOf(1).equals(state.get(ComfortState.Field.UNIT)))return "Для этой команды выберите градусы Цельсия";
            try{state.command(c.field,c.value);}catch(IllegalArgumentException e){return "Функция сейчас недоступна";}
            if(!active.getAsBoolean()||!VehicleSleepController.get(context).pollingAllowed())return "Отменено";
            String error=adb.writeComfortPanel(c.field,c.value);return error==null?"Готово":error;
        }
        VehicleTelemetrySnapshot s=adb.readVehicleTelemetry();
        if(c.action==VoiceCommands.Action.SOC)return s.batterySocPercent==null?"Заряд сейчас недоступен":String.format(Locale.ROOT,"Заряд батареи %.0f процентов",s.batterySocPercent);
        if(c.action==VoiceCommands.Action.FUEL)return s.fuelPercent==null?"Уровень топлива недоступен":"Топливо: "+s.fuelPercent+" процентов";
        return s.auxiliaryVoltage==null?"Напряжение недоступно":String.format(Locale.ROOT,"Напряжение аккумулятора %.1f вольт",s.auxiliaryVoltage);
    }
    private static String body(LocalAdbManager adb, SongBodyControl.Target target, boolean open, BooleanSupplier active) {
        CompletableFuture<SongBodyControl.Result> result = new CompletableFuture<>();
        try (HelperSession owner = HelperSession.observe(line -> {
            try {
                result.complete(SongBodyControl.Result.valueOf(line));
            } catch (IllegalArgumentException ignored) {
                result.complete(SongBodyControl.Result.UNCONFIRMED);
            }
        }, () -> result.complete(SongBodyControl.Result.UNCONFIRMED))) {
            if (!active.getAsBoolean()) return "Отменено";
            adb.startSongBody(target, open, owner.arguments());
            long deadline = SystemClock.elapsedRealtime() + 18000;
            while (active.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) {
                try {
                    switch (result.get(100, TimeUnit.MILLISECONDS)) {
                        case CONFIRMED: return target.message(open);
                        case PARK_REQUIRED: return "Поставьте автомобиль в P. Скорость должна быть нулевой";
                        case REFUSED: return "Автомобиль отклонил команду";
                        case UNAVAILABLE: return "Автомобиль не подтвердил доступность этой функции";
                        default: return "Автомобиль не подтвердил конечное положение. Проверьте его";
                    }
                } catch (TimeoutException ignored) { }
            }
            return active.getAsBoolean() ? "Автомобиль не подтвердил конечное положение. Проверьте его" : "Отменено";
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return "Отменено";
        } catch (Exception error) {
            return "Нет связи с автомобилем";
        }
    }

    private static String wiper(Context c,boolean raise,BooleanSupplier active){
        Handler main=new Handler(Looper.getMainLooper());CountDownLatch done=new CountDownLatch(1);
        AtomicReference<VehicleToolsController> owner=new AtomicReference<>();AtomicReference<String> answer=new AtomicReference<>("Команда дворникам не подтверждена");
        main.post(()->{
            if(!active.getAsBoolean()){done.countDown();return;}
            VehicleToolsController controller=new VehicleToolsController(c,false,()->{
                VehicleToolsController current=owner.get();if(current==null||current.running)return;
                JSONObject r=current.lastOperationResult;
                if(r!=null&&(r.optString("outcome").equals("OK")||r.optString("outcome").equals("ALREADY"))&&r.optInt("position")== (raise?1:2))
                    answer.set((r.optBoolean("demo")?"Демонстрация. ":"")+(raise?"Дворники в сервисном положении":"Дворники возвращены в обычное положение"));
                else answer.set(current.message);
                done.countDown();
            });owner.set(controller);controller.start(raise?"raise":"park");
        });
        try{
            long deadline=SystemClock.elapsedRealtime()+15000;
            while(active.getAsBoolean()&&SystemClock.elapsedRealtime()<deadline){if(done.await(100,TimeUnit.MILLISECONDS))return answer.get();}
            return active.getAsBoolean()?"Время ожидания ответа автомобиля истекло":"Отменено";
        }catch(InterruptedException e){Thread.currentThread().interrupt();return "Отменено";}
        finally{main.post(()->{VehicleToolsController controller=owner.getAndSet(null);if(controller!=null)controller.close();});}
    }
}
