package ru.logunov.bydsplit;

import android.content.Context;
import android.util.Log;

import java.util.regex.Pattern;
import java.util.regex.Matcher;

final class LocalAdbManager {
    private static final String TAG = "BYD_LOCAL_ADB";
    private static final Pattern SAFE_APK_PATH =
            Pattern.compile("[A-Za-z0-9_./=+~-]+");
    private static final Pattern PARCEL_VALUE = Pattern.compile(
            "Parcel\\(00000000\\s+([0-9a-fA-F]{8})");
    private static LocalAdbManager instance;
    private static LocalAdbManager callInstance;
    private static LocalAdbManager statisticsInstance;
    static synchronized LocalAdbManager forStatistics(Context context){if(statisticsInstance==null)statisticsInstance=new LocalAdbManager(context.getApplicationContext());return statisticsInstance;}
    private static LocalAdbManager batteryWatchInstance;
    private static LocalAdbManager powerObserverInstance;
    private static LocalAdbManager diagnosticsInstance;
    private static LocalAdbManager coolantInstance;
    static synchronized LocalAdbManager forCoolant(Context context){if(coolantInstance==null)coolantInstance=new LocalAdbManager(context.getApplicationContext());return coolantInstance;}
    static synchronized LocalAdbManager forDiagnostics(Context context){if(diagnosticsInstance==null)diagnosticsInstance=new LocalAdbManager(context.getApplicationContext());return diagnosticsInstance;}
    static synchronized LocalAdbManager forPowerObserver(Context context) {
        if(powerObserverInstance==null)powerObserverInstance=new LocalAdbManager(context.getApplicationContext());
        return powerObserverInstance;
    }
    static synchronized LocalAdbManager forBatteryWatch(Context context) {
        if(batteryWatchInstance==null)batteryWatchInstance=new LocalAdbManager(context.getApplicationContext());
        return batteryWatchInstance;
    }
    static synchronized LocalAdbManager forCallRouting(Context context) {
        if(callInstance==null)callInstance=new LocalAdbManager(context.getApplicationContext());
        return callInstance;
    }

    private final Context context;
    private final LocalAdbClient client;
    private volatile HelperSession embeddedLaunchSession;
    private HelperSession inputBridgeOwner;
    private volatile Object embeddedLaunchOwner;

    void cancelEmbeddedLaunch(Object owner) {
        HelperSession session = embeddedLaunchSession;
        if (session != null && embeddedLaunchOwner == owner) session.close();
    }

    static synchronized LocalAdbManager get(Context context) {
        if (instance == null) {
            instance = new LocalAdbManager(context.getApplicationContext());
        }
        return instance;
    }

    private LocalAdbManager(Context context) {
        this.context = context;
        client = new LocalAdbClient(new LocalAdbKeyStore(context));
    }

    synchronized String writeClusterMusic(String args) throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(!SAFE_APK_PATH.matcher(apk).matches()||!args.matches("[A-Za-z0-9+/= ]+"))return "ERROR";
        client.connect();
        return client.shell("CLASSPATH="+apk+" app_process /system/bin ru.logunov.bydsplit.ClusterMusicWriter "+args);
    }

    synchronized boolean isConnected() {
        return client.isConnected();
    }

    synchronized void startPowerObserver(String arguments) throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches()
                ||!arguments.matches(" --owner [0-9]+ [a-f0-9]{32}"))throw new IllegalArgumentException();
        try {
            client.shellV2(daemonCommand(apk,"ru.logunov.bydsplit.VehiclePowerBridge",
                    "byd-split-power.log",arguments.trim()));
        } finally { client.close(); }
    }
    synchronized void startDtcScan(int[] addresses, boolean firmware, String arguments)throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches()||!arguments.matches(" --owner [0-9]+ [a-f0-9]{32}"))throw new IllegalArgumentException();
        CoolantController.awaitDiagnosticQuiet();
        try{client.shellV2(daemonCommand(apk,"ru.logunov.bydsplit.DtcBridge","byd-split-dtc.log", (firmware ? "--firmware " : "--read ") + DtcProtocol.scanAddressArgument(addresses) + arguments));}
        finally{client.close();}
    }
    synchronized void startDtcErase(int[] addresses,int model,String arguments)throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches()||!arguments.matches(" --owner [0-9]+ [a-f0-9]{32}")
                ||addresses.length==0||addresses.length>DtcProtocol.maxEraseTargets(model))throw new IllegalArgumentException();
        java.util.Set<Integer> unique=new java.util.HashSet<>();StringBuilder targets=new StringBuilder();
        for(int address:addresses){if(!DtcProtocol.eraseAddressAllowed(address,model)||!unique.add(address))throw new IllegalArgumentException();if(targets.length()>0)targets.append(',');targets.append(Integer.toHexString(address));}
        CoolantController.awaitDiagnosticQuiet();
        try{client.shellV2(daemonCommand(apk,"ru.logunov.bydsplit.DtcBridge","byd-split-dtc.log","--erase "+targets+arguments));}
        finally{client.close();}
    }

    synchronized void startTpmsRead(String arguments)throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches()||!arguments.matches(" --owner [0-9]+ [a-f0-9]{32}"))throw new IllegalArgumentException();
        CoolantController.awaitDiagnosticQuiet();
        try{client.shellV2(daemonCommand(apk,"ru.logunov.bydsplit.DtcBridge","byd-split-dtc.log","--tpms"+arguments));}finally{client.close();}
    }
    synchronized void startWiper(String operation,String arguments)throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches()||!operation.matches("read|raise|park")||!arguments.matches(" --owner [0-9]+ [a-f0-9]{32}"))throw new IllegalArgumentException();
        try{client.shellV2(daemonCommand(apk,"ru.logunov.bydsplit.WiperBridge","byd-split-wiper.log",operation+arguments));}finally{client.close();}
    }

    synchronized void startSongBody(SongBodyControl.Target target, boolean open, String owner) throws Exception {
        String apk = context.getApplicationInfo().sourceDir;
        if (apk == null || !SAFE_APK_PATH.matcher(apk).matches() || !owner.matches(" --owner [0-9]+ [a-f0-9]{32}")) {
            throw new IllegalArgumentException("Body control helper");
        }
        String operation = target.name() + (open ? " open" : " close");
        try {
            client.shellV2(daemonCommand(apk, "ru.logunov.bydsplit.SongBodyBridge", "byd-split-body.log", operation + owner));
        } finally {
            client.close();
        }
    }

    synchronized void startCoolantReader(String arguments)throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches()
                ||!arguments.matches(" --owner [0-9]+ [a-f0-9]{32}"))throw new IllegalArgumentException();
        try{client.shellV2(daemonCommand(apk,"ru.logunov.bydsplit.CoolantBridge","byd-split-coolant.log",arguments.trim()));}
        finally{client.close();}
    }

    synchronized String readPowerState() throws Exception {
        try {
            String output=client.shell("service call autoservice 5 i32 1023 i32 315621408; "
                    +"service call autoservice 5 i32 1009 i32 876609586");
            Matcher m=PARCEL_VALUE.matcher(output);
            int power=m.find()?(int)Long.parseLong(m.group(1),16):-1;
            int cable=m.find()?(int)Long.parseLong(m.group(1),16):-1;
            return "STATE "+power+" "+cable;
        } finally { client.close(); }
    }

    static void closeIdleConnections(Context context) {
        VehicleSleepController sleep=VehicleSleepController.get(context);
        LocalAdbManager[] readers;
        synchronized(LocalAdbManager.class){readers=new LocalAdbManager[]{instance,statisticsInstance,batteryWatchInstance,callInstance,powerObserverInstance,coolantInstance};}
        for(LocalAdbManager reader:readers)if(reader!=null&&sleep.mode()==VehicleSleepState.Mode.SLEEP)reader.closeConnection();
    }
    private synchronized void closeConnection(){client.close();}

    synchronized boolean restartHelpersAfterRecovery() {
        client.close();
        return startHelpers(true);
    }

    synchronized boolean connect() {
        try {
            client.connect();
            return true;
        } catch (Exception error) {
            client.close();
            Log.e(TAG, "Local ADB authorization failed", error);
            return false;
        }
    }

    synchronized boolean startHelpers(boolean includeSteering) {
        if(!AppPreferences.isDemoModeEnabled(context)
                &&!VehicleSleepController.get(context).automationAllowed()
                &&(includeSteering||!MainActivity.foregroundInputAllowed()))return false;
        HelperSession owner = HelperSession.current();
        if (owner == null || !owner.isOpen()) return false;
        String apk = context.getApplicationInfo().sourceDir;
        if (apk == null || !SAFE_APK_PATH.matcher(apk).matches()) {
            Log.e(TAG, "Unsafe APK path");
            return false;
        }
        try {
            String command = "";
            if(inputBridgeOwner!=owner || !inputBridgeAlive())command=daemonCommand(apk,
                    "ru.logunov.bydsplit.ShellInputDaemon",
                    "byd-split-input.log", owner.arguments().trim());
            if (includeSteering) {
                String steeringArgs =
                        AppPreferences.getSteeringShortScan(context)
                                + " "
                                + AppPreferences.getSteeringLongScan(context);
                command += " " + daemonCommand(apk,
                        "ru.logunov.bydsplit.SteeringInputDaemon",
                        "byd-split-steering.log", steeringArgs + owner.arguments());
                command += " " + accessibilityCommand();
            }
            command = "wm set-ignore-orientation-request -d 0 true; "
                    + "cmd notification allow_listener ru.logunov.bydsplit/ru.logunov.bydsplit.MaxCallNotificationService; "
                    + command;
            client.shellV2(command);
            inputBridgeOwner=owner;
            return owner.isOpen();
        } catch (Exception error) {
            client.close();
            Log.e(TAG, "Cannot start embedded helpers", error);
            return false;
        }
    }

    private boolean inputBridgeAlive() {
        try(java.net.Socket socket=new java.net.Socket()){
            socket.connect(new java.net.InetSocketAddress("127.0.0.1",37528),200);
            socket.setSoTimeout(300);
            socket.getOutputStream().write("BYD_FAST_PING_V1 d5c7a1429b68460e\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return "OK".equals(new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream())).readLine());
        }catch(Exception error){return false;}
    }

    synchronized boolean launchOnDisplay(
            String component, String packageName, int displayId) {
        return launchOnDisplay(component, packageName, displayId, () -> true, null);
    }

    synchronized boolean launchOnDisplay(String component, String packageName, int displayId,
                                        java.util.function.BooleanSupplier allowed, Object owner) {
        if (!allowed.getAsBoolean()) return false;
        try {
            client.connect();
            if("ru.oneme.app".equals(packageName)&&MaxCallRouter.active()
                    && moveMaxTasksToDisplay(displayId))return true;
            // A launcher activity may reuse its task on display 0 before Android
            // honours --display. Move an existing task first, without opening it
            // full-screen (and without restarting playback or the activity).
            TaskRestoreResult restored = restoreTask(packageName, displayId);
            if (restored == TaskRestoreResult.RESTORED) return true;
            // An ADB/reflection error is not evidence that the task is absent.
            // Retry the connection instead of creating a duplicate activity.
            if (restored == TaskRestoreResult.ERROR) return false;
            if (!allowed.getAsBoolean()) return false;
            String apk=context.getApplicationInfo().sourceDir;
            if(apk==null||!SAFE_APK_PATH.matcher(apk).matches())return false;
            String output;
            try(HelperSession operation=HelperSession.observe(null,null)){
                embeddedLaunchOwner = owner;
                embeddedLaunchSession = operation;
                if (!allowed.getAsBoolean()) return false;
                output=client.shell("CLASSPATH="+apk+" app_process /system/bin ru.logunov.bydsplit.EmbeddedLaunchBridge "
                        +component+" "+displayId+operation.arguments());
            } finally {
                embeddedLaunchSession = null;
                embeddedLaunchOwner = null;
            }
            boolean success = output.contains("BYD_SPLIT_LAUNCH_OK");
            if (!success) client.close();
            return success;
        } catch (Exception error) {
            client.close();
            Log.e(TAG, "Cannot launch on virtual display", error);
            return false;
        }
    }

    private enum TaskRestoreResult { RESTORED, ABSENT, ERROR }

    private TaskRestoreResult restoreTask(String packageName,int displayId){
        if(displayId<1||displayId>999||!packageName.matches("[A-Za-z0-9_.]+"))return TaskRestoreResult.ERROR;
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches())return TaskRestoreResult.ERROR;
        try(HelperSession operation=HelperSession.observe(null,null)){
            String result=client.shell("CLASSPATH="+apk+" app_process /system/bin ru.logunov.bydsplit.TaskDisplayBridge restore "+displayId+" "+packageName+operation.arguments());
            java.util.regex.Matcher count=Pattern.compile("RESTORED:([0-9]+)").matcher(result);
            if(count.find())return Integer.parseInt(count.group(1))>0?TaskRestoreResult.RESTORED:TaskRestoreResult.ABSENT;
            client.close();
            Log.w(TAG,"Embedded task restore returned no result: "+result);
            return TaskRestoreResult.ERROR;
        }catch(Exception error){client.close();Log.w(TAG,"Embedded task restore failed",error);return TaskRestoreResult.ERROR;}
    }

    synchronized boolean handoffDisplay(int displayId){
        if(displayId<1||displayId>999)return false;
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches())return false;
        try(HelperSession operation=HelperSession.observe(null,null)){
            String result=client.shell("CLASSPATH="+apk+" app_process /system/bin ru.logunov.bydsplit.TaskDisplayBridge "+displayId+operation.arguments());
            return result.contains("HANDED_OFF:");
        }catch(Exception error){client.close();Log.w(TAG,"Embedded task handoff failed",error);return false;}
    }

    synchronized boolean moveMaxTasksToDisplay(int displayId) {
        if(displayId<1||displayId>999)return false;
        try {
            client.connect();
            String output=client.shell("am stack list");
            java.util.List<Integer> roots=MaxTaskParser.rootsToMove(output,displayId);
            boolean found=MaxTaskParser.hasMaxOnDisplay(output,displayId);
            for(int root:roots) {
                client.shell("am display move-stack "+root+" "+displayId);
            }
            if(!roots.isEmpty()) {
                found=MaxTaskParser.hasMaxOnDisplay(client.shell("am stack list"),displayId);
                if(found)client.shell("am start -n ru.logunov.bydsplit/.MainActivity");
            }
            return found;
        } catch(Exception error) {Log.w(TAG,"MAX call routing failed",error);return false;}
    }

    synchronized boolean closeApp(
            String packageName, int displayId) {
        if (!packageName.matches("[A-Za-z0-9._]+")
                || displayId < 1 || displayId > 999) {
            return false;
        }
        try {
            client.connect();
            String output = client.shell(
                    "task_id=$(am stack list | awk -v target='"
                            + packageName
                            + "/' -v display='displayId="
                            + displayId
                            + "' '/^RootTask id=/{split($2,p,\"=\");"
                            + "root=p[2]; on_display=index($0,display)>0} "
                            + "on_display && index($0,target)>0{print root;"
                            + "exit}'); [ -z \"$task_id\" ] || "
                            + "am stack remove \"$task_id\" "
                            + ">/dev/null 2>&1; am force-stop "
                            + packageName + "; sleep 0.25; "
                            + "alive=$(ps -A | awk -v pkg='"
                            + packageName
                            + "' '$NF==pkg || index($NF,pkg \":\")==1"
                            + "{print 1; exit}'); [ -n \"$alive\" ] || "
                            + "echo BYD_SPLIT_CLOSE_OK");
            return output.contains("BYD_SPLIT_CLOSE_OK");
        } catch (Exception error) {
            client.close();
            Log.e(TAG, "Cannot fully close embedded app", error);
            return false;
        }
    }

    synchronized boolean injectBack(int displayId) {
        try {
            client.connect();
            client.shell("input -d " + displayId + " keyevent 4");
            return true;
        } catch (Exception error) {
            client.close();
            Log.e(TAG, "Cannot inject Back", error);
            return false;
        }
    }

    synchronized boolean startMainActivity() {
        try {
            client.connect();
            String output = client.shell(
                    "am start -n ru.logunov.bydsplit/.MainActivity");
            return !output.contains("Error:")
                    && !output.contains("Exception");
        } catch (Exception error) {
            client.close();
            Log.e(TAG, "Cannot foreground BYD Split", error);
            return false;
        }
    }

    synchronized Float[] readAutomationTemperatures() {
        Float[] result = new Float[2];
        try {
            client.connect();
            int[] fids = {1077936184, 1031798832};
            for (int i=0;i<2;i++) {
                Integer value = readAutomationInt(1000, fids[i]);
                if(value != null && value >= -60 && value <= 80) result[i]=value.floatValue();
            }
        } catch(Exception error) { Log.w(TAG,"Automation temperature unavailable",error); }
        return result;
    }

    private Integer readAutomationInt(int device, int fid) throws Exception {
        Matcher m=PARCEL_VALUE.matcher(client.shell("service call autoservice 5 i32 "+device+" i32 "+fid));
        return m.find() ? (int)Long.parseLong(m.group(1),16) : null;
    }

    // Song L setting API from the installed framework, not Leopard climate switches.
    synchronized String applyComfortRule(int action, int level) {
        if(action<0||action>=5||level<0||level>(action==0?1:3))return "Недопустимый уровень";
        try{
            client.connect();String apk=context.getApplicationInfo().sourceDir;
            if(!SAFE_APK_PATH.matcher(apk).matches())return "Путь приложения недоступен";
            String result=client.shell("CLASSPATH="+apk+" app_process /system/bin ru.logunov.bydsplit.ComfortCommandWriter "+action+" "+level).trim();
            if(result.contains("OK:"+(level+1)))return null;
            Log.w(TAG,"Comfort action "+action+": "+result);
            if(result.contains("UNAVAILABLE"))return "Показание функции недоступно";
            if(result.contains("REFUSED"))return "Автомобиль отклонил команду";
            return "Изменение не подтверждено автомобилем";
        }catch(Exception e){return "Нет связи с автомобилем";}
    }

    synchronized ComfortState readComfortPanel() {
        try { return ComfortState.parse(comfortPanelCommand("read")); }
        catch (Exception error) { return ComfortState.parse(""); }
    }

    synchronized String writeComfortPanel(ComfortState.Field field, int value) {
        try {
            String result = comfortPanelCommand("write " + field.name() + " " + value).trim();
            for (String line : result.split("[\\r\\n]+")) if (line.matches("OK:[0-9]+")) {
                Log.i("BYD_COMFORT", "Confirmed " + field.name() + ": " + value);
                return null;
            }
            Log.w("BYD_COMFORT", "Unconfirmed " + field.name() + ": " + result);
            if (result.contains("REFUSED")) return "Автомобиль отклонил команду";
            if (result.contains("UNAVAILABLE")) return "Функция сейчас недоступна";
            return "Автомобиль не подтвердил изменение";
        } catch (Exception error) { return "Нет связи с автомобилем"; }
    }

    private String comfortPanelCommand(String args) throws Exception {
        String apk = context.getApplicationInfo().sourceDir;
        if (!SAFE_APK_PATH.matcher(apk).matches() || !args.matches("[A-Za-z0-9_ -]+"))
            throw new IllegalArgumentException("command");
        client.connect();
        return client.shell("CLASSPATH=" + apk + " app_process /system/bin ru.logunov.bydsplit.ComfortPanelBridge " + args);
    }

    synchronized org.json.JSONArray readNativeHistory() throws Exception {
        String apk=context.getApplicationInfo().sourceDir;
        if(!SAFE_APK_PATH.matcher(apk).matches())throw new IllegalArgumentException("apk");
        client.connect();String reply=client.shell("CLASSPATH="+apk+" app_process /system/bin ru.logunov.bydsplit.NativeEnergyHistoryBridge");
        for(String line:reply.split("\r?\n"))if(line.startsWith("BYD_HISTORY="))return new org.json.JSONArray(line.substring(12));
        throw new java.io.IOException("Штатная история BYD пока недоступна");
    }
    synchronized StatisticsSample readStatistics() {
        VehicleTelemetrySnapshot vehicle = readVehicleTelemetry();
        if (vehicle == null) return null;
        try {
            // Read battery power at HV terminals, not traction motor power.
            String[] commands = {
                "service call autoservice 5 i32 1009 i32 1145045000",
                "service call autoservice 7 i32 1009 i32 1145045016",
                "service call autoservice 5 i32 1014 i32 1246765072"};
            Double[] values = new Double[3];
            for (int i = 0; i < commands.length; i++) {
                Matcher match = PARCEL_VALUE.matcher(client.shell(commands[i]));
                if (!match.find()) continue;
                int raw = (int) Long.parseLong(match.group(1), 16);
                values[i] = StatisticsSensorDecoder.decode(i, raw);
            }
            Double watts = values[0] != null && values[0] > 50 && values[1] != null
                    ? values[0] * values[1] : null;
            Double fuel = null;
            try {
                fuel = TripFuelCounter.readReply(client.shell("service call autoservice "
                        + TripFuelCounter.TRANSACTION + " i32 " + TripFuelCounter.DEVICE
                        + " i32 " + TripFuelCounter.FID));
            } catch (Exception error) {
                Log.w(TAG, "Fuel counter unavailable", error);
            }
            Double energy = null;
            try {
                energy = TripEnergyCounter.readReply(client.shell("service call autoservice "
                        + TripEnergyCounter.TRANSACTION + " i32 " + TripEnergyCounter.DEVICE
                        + " i32 " + TripEnergyCounter.FID));
            } catch (Exception error) { Log.w(TAG, "BMS energy counter unavailable", error); }
            Integer powerState=null;
            Matcher power=PARCEL_VALUE.matcher(client.shell("service call autoservice 5 i32 1023 i32 315621408"));
            if(power.find()){int raw=(int)Long.parseLong(power.group(1),16);if(raw>=0&&raw<=2)powerState=raw;}
            return new StatisticsSample(vehicle, watts, values[2], fuel, energy, powerState);
        } catch (Exception error) {
            Log.w(TAG, "Statistics unavailable", error);
            return null;
        }
    }

    synchronized TechSnapshot readTechDetails() {
        BatteryDetailsSnapshot battery=readBatteryDetails();
        if(battery==null)return null;
        try {
            StringBuilder commands=new StringBuilder();
            for(Object[] f:TechSnapshot.FIELDS) {
                if(commands.length()>0)commands.append("; ");
                commands.append("service call autoservice ").append(f[3]).append(" i32 ").append(f[1]).append(" i32 ").append(f[2]);
            }
            Matcher m=PARCEL_VALUE.matcher(client.shell(commands.toString()));
            int[] raw=new int[TechSnapshot.FIELDS.length];int n=0;
            while(m.find()&&n<raw.length)raw[n++]=(int)Long.parseLong(m.group(1),16);
            return n==raw.length?new TechSnapshot(battery,raw):null;
        } catch(Exception error) { Log.w(TAG,"Tech panel unavailable",error);return null; }
    }

    synchronized BatteryDetailsSnapshot readBatteryDetails() {
        VehicleTelemetrySnapshot vehicle = readVehicleTelemetry();
        if (vehicle == null) return null;
        try {
            String output = client.shell(
                    "service call autoservice 5 i32 1014 i32 1147142160; "
                    + "service call autoservice 5 i32 1014 i32 1147142192; "
                    + "service call autoservice 7 i32 1014 i32 1032871984; "
                    + "service call autoservice 7 i32 1009 i32 666894360; "
                    + "service call autoservice 5 i32 1009 i32 876609560; "
                    + "service call autoservice 5 i32 1001 i32 1134559240; "
                    + "service call autoservice 5 i32 1009 i32 1132462136; "
                    + "service call autoservice 5 i32 1039 i32 1134559248");
            Matcher matcher = PARCEL_VALUE.matcher(output);
            int[] raw = new int[8];
            int count = 0;
            while (matcher.find() && count < raw.length)
                raw[count++] = (int) Long.parseLong(matcher.group(1), 16);
            return count == raw.length ? new BatteryDetailsSnapshot(vehicle, raw) : null;
        } catch (Exception error) {
            Log.w(TAG, "Cannot read battery details", error);
            return null;
        }
    }

    static BatteryCellReadings readBatteryCells(Context context,HelperSession owner) {
        if(owner==null||!owner.isOpen())return null;
        String apk=context.getApplicationInfo().sourceDir;
        if(apk==null||!SAFE_APK_PATH.matcher(apk).matches())return null;
        // A full numbered sweep takes several seconds. Never hold the shared control connection.
        try(LocalAdbClient dedicated=new LocalAdbClient(new LocalAdbKeyStore(context.getApplicationContext()))) {
            return BatteryCellReadings.parse(dedicated.shell("CLASSPATH="+apk
                    +" app_process /system/bin ru.logunov.bydsplit.BatteryCellBridge"+owner.arguments()));
        } catch(Exception error){Log.w(TAG,"Cannot read individual BMS measurements",error);return null;}
    }

    synchronized Integer readCellVoltageDelta() {
        try {
            String output=client.shell("service call autoservice 5 i32 1014 i32 1147142160; "
                    +"service call autoservice 5 i32 1014 i32 1147142192");
            Matcher values=PARCEL_VALUE.matcher(output);int[] pair=new int[2];int count=0;
            while(values.find()&&count<2)pair[count++]=(int)Long.parseLong(values.group(1),16);
            return count==2&&pair[0]>=1500&&pair[1]<=4500&&pair[0]<=pair[1]?pair[1]-pair[0]:null;
        } catch(Exception error){client.close();Log.w(TAG,"Battery watch read failed",error);return null;}
    }

    /** Read-only Song front-zone palette and selection, also used by BydMyCar. */
    synchronized AmbientLightState readAmbientLightColor() {
        try {
            client.connect();
            String output=client.shell("service call autoservice 5 i32 1012 i32 1072693258; "
                    +"service call autoservice 5 i32 1012 i32 1121976336; "
                    +"service call autoservice 5 i32 1012 i32 1121976384; "
                    +"service call autoservice 5 i32 1012 i32 679477578");
            Matcher matcher=PARCEL_VALUE.matcher(output);
            if(!matcher.find())return null;
            int config=(int)Long.parseLong(matcher.group(1),16);
            if(!matcher.find())return null;
            int index=(int)Long.parseLong(matcher.group(1),16);
            Integer color=AmbientPalette.color(config,index);
            if(color==null)return null;
            boolean music=matcher.find()&&Long.parseLong(matcher.group(1),16)==1;
            boolean dynamic=matcher.find()&&Long.parseLong(matcher.group(1),16)==1;
            return new AmbientLightState(color,music,dynamic);
        }catch(Exception error){return null;}
    }

    /** BYDMate hybrid FidMap: Statistic SOC / electric range / fuel range. Reads only. */
    synchronized int[] readEvRange(java.util.function.BooleanSupplier allowed) {
        if(!allowed.getAsBoolean())return null;
        try {
            String output=client.shell("service call autoservice 7 i32 1014 i32 1246777400; "
                    +"service call autoservice 5 i32 1014 i32 1246765118; "
                    +"service call autoservice 5 i32 1014 i32 1246773304; "
                    +"service call autoservice 5 i32 1014 i32 1246785600; "
                    +"service call autoservice 5 i32 1014 i32 1148190736; "
                    +"service call autoservice 5 i32 1014 i32 1148190752; "
                    +"service call autoservice 7 i32 1001 i32 1128267816; "
                    +"service call autoservice 5 i32 1000 i32 1031798832");
            // Parse each reply independently: one unavailable field must not shift the rest.
            return EvRangeMath.decodeBatch(output,8);
        } catch(Exception error){client.close();Log.w(TAG,"Cannot read EV range",error);return null;}
    }

    synchronized VehicleTelemetrySnapshot readVehicleTelemetry() {
        try {
            client.connect();
            String output = client.shell(
                    "service call autoservice 7 i32 1013 i32 -1807745016; "
                            + "service call autoservice 5 i32 1016 i32 -1728052956; "
                            + "service call autoservice 5 i32 1016 i32 -1728052952; "
                            + "service call autoservice 5 i32 1016 i32 -1728052948; "
                            + "service call autoservice 5 i32 1016 i32 -1728052944; "
                            + "service call autoservice 5 i32 1007 i32 1246797848; "
                            + "service call autoservice 5 i32 1007 i32 1246797860; "
                            + "service call autoservice 5 i32 1007 i32 1246797872; "
                            + "service call autoservice 5 i32 1007 i32 1246797884; "
                            + "service call autoservice 5 i32 1006 i32 555745294; "
                            + "service call autoservice 5 i32 1006 i32 874512420; "
                            + "service call autoservice 7 i32 1014 i32 1246777400; "
                            + "service call autoservice 5 i32 1012 i32 339738656; "
                            + "service call autoservice 5 i32 1009 i32 876609586; "
                            + "service call autoservice 5 i32 1009 i32 876609592; "
                            + "service call autoservice 5 i32 1014 i32 1246785600; "
                            + "service call autoservice 5 i32 1014 i32 1145045032; "
                            + "service call autoservice 5 i32 1014 i32 1148190736; "
                            + "service call autoservice 5 i32 1014 i32 1148190752; "
                            + "service call autoservice 5 i32 1012 i32 282066952; "
                            + "service call autoservice 5 i32 1012 i32 1141899272; "
                            + "service call autoservice 5 i32 1014 i32 1033199672; "
                            + "service call autoservice 7 i32 1001 i32 1128267816; "
                            + "service call autoservice 5 i32 1000 i32 1077936144; "
                            + "service call autoservice 5 i32 1000 i32 1077936156; "
                            + "service call autoservice 5 i32 1000 i32 1077936152; "
                            + "service call autoservice 5 i32 1006 i32 873463832; "
                            + "service call autoservice 5 i32 1006 i32 603979827");
            int[] raw = new int[28];
            Matcher matcher = PARCEL_VALUE.matcher(output);
            int count = 0;
            while (matcher.find() && count < raw.length) {
                raw[count++] = (int) Long.parseLong(matcher.group(1), 16);
            }
            if (count != raw.length) {
                return null;
            }
            Float speed = decodeFloat(raw[0]);
            Integer speedKmh = speed != null && speed >= 0f && speed <= 300f
                    ? Math.round(speed) : null;
            return new VehicleTelemetrySnapshot(
                    speedKmh,
                    decodePressure(raw[1]), decodePressure(raw[2]),
                    decodePressure(raw[3]), decodePressure(raw[4]),
                    decodeTemperature(raw[5]), decodeTemperature(raw[6]),
                    decodeTemperature(raw[7]), decodeTemperature(raw[8]),
                    effectiveDriveMode(raw[9], raw[27]), decodeEnum(raw[10]), null,
                    decodePercent(raw[11]), decodePower(raw[12]),
                    decodeRpm(raw[19]), null, null,
                    decodeEnum(raw[13]), decodeEnum(raw[14]),
                    decodeIntPercent(raw[15]), decodeIntPercent(raw[16]),
                    decodeBatteryTemperature(raw[17]), decodeBatteryTemperature(raw[18]),
                    decodeRpm(raw[20]), CoolantController.get(context).current(), decodeAuxiliaryVoltage(raw[22]),
                    ClimateIconState.decode(raw[23], raw[24], raw[25]), decodeEnergyState(raw[26]));
        } catch (Exception error) {
            client.close();
            Log.w(TAG, "Cannot read vehicle telemetry", error);
            return null;
        }
    }

    private static Integer decodeEnergyState(int raw) {
        return raw >= 0 && raw <= 33 ? raw : null;
    }

    /** Snowfield is a road-surface overlay; operation mode can still report SPORT. */
    private static Integer effectiveDriveMode(int operationMode, int roadSurfaceMode) {
        if (roadSurfaceMode == 2) {
            return 4;
        }
        return decodeEnum(operationMode);
    }

    private static Integer decodeCoolantTemperature(int raw) {
        return raw >= -40 && raw <= 150 ? raw : null;
    }

    private static Float decodeAuxiliaryVoltage(int raw) {
        Float value = decodeFloat(raw);
        return value != null && value >= 5f && value <= 20f ? value : null;
    }

    private static Integer decodeIntPercent(int raw) {
        return raw >= 0 && raw <= 100 ? raw : null;
    }

    private static Integer decodeBatteryTemperature(int raw) {
        return raw >= 0 && raw <= 165 ? raw - 40 : null;
    }

    private static Integer decodeRpm(int raw) {
        return raw >= 0 && raw <= 25000 ? raw : null;
    }

    private static Float decodeFloat(int raw) {
        if (isSentinel(raw)) {
            return null;
        }
        float value = Float.intBitsToFloat(raw);
        return Float.isFinite(value) && value != -1f ? value : null;
    }

    private static Integer decodePressure(int raw) {
        return !isSentinel(raw) && raw >= 100 && raw <= 500 ? raw : null;
    }

    private static Integer decodeTemperature(int raw) {
        return !isSentinel(raw) && raw >= -50 && raw <= 120 ? raw : null;
    }

    private static Integer decodeEnum(int raw) {
        return !isSentinel(raw) && raw >= 0 && raw <= 255 ? raw : null;
    }

    private static Float decodePercent(int raw) {
        Float value = decodeFloat(raw);
        return value != null && value >= 0f && value <= 100f ? value : null;
    }

    private static Integer decodePower(int raw) {
        return !isSentinel(raw) && raw >= -300 && raw <= 500 ? raw : null;
    }

    private static boolean isSentinel(int raw) {
        return raw == 0x0000FFFF || raw == 0x000FFFFF
                || raw == -10013 || raw == -10011;
    }

    private static String daemonCommand(
            String apk, String className, String logName, String arguments) {
        return "for pid in $(pidof app_process); do "
                + "cmd=$(tr '\\0' ' ' </proc/$pid/cmdline); "
                + "case \"$cmd\" in "
                + "\"app_process /system/bin " + className + "\"*"
                + "|\"/system/bin/app_process /system/bin "
                + className + "\"*) "
                + "kill \"$pid\" 2>/dev/null;; esac; done; "
                + "nohup env CLASSPATH=" + apk
                + " app_process /system/bin " + className
                + (arguments.isEmpty() ? "" : " " + arguments)
                + " </dev/null >/data/local/tmp/" + logName
                + " 2>&1 &";
    }

    private static String accessibilityCommand() {
        String service = "ru.logunov.bydsplit/"
                + "ru.logunov.bydsplit.SteeringAccessibilityService";
        return "service='" + service + "'; "
                + "enabled=$(settings get secure "
                + "enabled_accessibility_services); "
                + "case \":$enabled:\" in "
                + "*\":$service:\"*) ;; "
                + "\":null:\"|\"::\") enabled=\"$service\" ;; "
                + "*) enabled=\"$enabled:$service\" ;; "
                + "esac; "
                + "settings put secure enabled_accessibility_services "
                + "\"$enabled\"; "
                + "settings put secure accessibility_enabled 1;";
    }
}
