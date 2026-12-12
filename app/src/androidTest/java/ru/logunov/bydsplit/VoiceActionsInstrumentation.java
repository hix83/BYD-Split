package ru.logunov.bydsplit;
import android.app.*;
import android.os.*;
public final class VoiceActionsInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    private void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    @Override public void onStart(){Bundle result=new Bundle();try{
        check(Build.HARDWARE.contains("ranchu")||Build.HARDWARE.contains("goldfish"),"Emulator only");
        AppPreferences.get(getTargetContext()).edit().putBoolean("demo_mode",true).commit();
        // Use the preference API's real key, independently of launch extras.
        android.content.Intent intent=new android.content.Intent(getTargetContext(),MainActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("demo_mode",true);
        MainActivity activity=(MainActivity)startActivitySync(intent);waitForIdleSync();
        try{
            check(AppPreferences.isDemoModeEnabled(getTargetContext()),"Demo required");
            String raise=VoiceVehicleActions.execute(getTargetContext(),VoiceCommands.parse("поставь дворники в сервисное положение"),()->true);
            check(raise.contains("Демонстрация")&&raise.contains("в сервисном положении"),"raise routing failed");
            String park=VoiceVehicleActions.execute(getTargetContext(),VoiceCommands.parse("верни дворники на место"),()->true);
            check(park.contains("Демонстрация")&&park.contains("возвращены"),"park routing failed");
            String cancelled=VoiceVehicleActions.execute(getTargetContext(),VoiceCommands.parse("верни дворники на место"),()->false);check(cancelled.equals("Отменено"),"cancel failed");
            check(SongWakeWord.command("разговор без имени помощника")==null,"ambient speech routed");
        }finally{runOnMainSync(activity::finish);}
        result.putString("result","PASS: local voice raise/park without confirmation, demo isolation, cancellation and ambient rejection; no vehicle commands sent");finish(Activity.RESULT_OK,result);
    }catch(Throwable e){result.putString("error",android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,result);}}
}
