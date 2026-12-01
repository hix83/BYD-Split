package ru.logunov.bydsplit;

import android.app.*;
import android.content.Intent;
import android.os.*;

/** Explicit read-only, parked-car check. Never clears codes or substitutes telemetry. */
public final class DtcVehicleInstrumentation extends Instrumentation {
    private Bundle options;
    public void onCreate(Bundle args){super.onCreate(args);options=args;start();}
    private void main(Runnable action){runOnMainSync(action);waitForIdleSync();}
    public void onStart(){
        Bundle result=new Bundle();
        try{
            if(!"true".equals(options.getString("readOnlyOnVehicle")))throw new IllegalStateException("Explicit vehicle check required");
            Activity activity=startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            long until=SystemClock.elapsedRealtime()+15000;
            while(!VehicleSleepController.get(activity).diagnosticReadAllowed()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100);
            if(AppPreferences.isDemoModeEnabled(activity)||!VehicleSleepController.get(activity).diagnosticReadAllowed())throw new IllegalStateException("Real vehicle in READY or charging required");
            Dialog[] diagnostics = {null};
            main(() -> diagnostics[0] = DtcUiInstrumentation.openDiagnostics(activity));
            DtcScanController controller=DtcScanController.get(activity);
            boolean firmware = "firmware".equals(options.getString("mode"));
            org.json.JSONObject previous = firmware ? controller.displayedFirmware() : controller.report;
            long started = System.currentTimeMillis();
            boolean inventory = "inventory".equals(options.getString("mode"));
            SystemClock.sleep(700);
            main(firmware ? controller::scanFirmware : inventory ? controller::scanAllAddresses : controller::start);
            if("cancel".equals(options.getString("mode"))){
                SystemClock.sleep(1500);
                main(diagnostics[0]::dismiss);
                if(controller.running)throw new AssertionError("page close did not cancel scan");
                Bundle phase=new Bundle();phase.putString("phase","page_closed_owner_alive");sendStatus(0,phase);
                SystemClock.sleep(6000);
                result.putString("result","PASS: closing the diagnostic page cancelled scan");
            }else{
                until=SystemClock.elapsedRealtime()+185000;
                while(controller.running&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(100);
                if(controller.running)throw new AssertionError("UI scan timeout did not finish");
                result.putString("message",controller.message);
                org.json.JSONObject report = firmware ? controller.displayedFirmware() : controller.report;
                if (report == null || report == previous || report.optLong("at") < started)
                    throw new AssertionError("No fresh completed report: " + controller.message);
                result.putInt("checked", report.getJSONArray("results").length());
                result.putInt("confirmed", controller.confirmedAddressCount());
                SystemClock.sleep(600);
                result.putString("result","PASS: real manual read-only scan completed");
            }
        }catch(Throwable error){result.putString("error",android.util.Log.getStackTraceString(error));}
        finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
    }
}
