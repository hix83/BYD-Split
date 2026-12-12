package ru.logunov.bydsplit;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;

/** Foreground telemetry journal, independent of which launcher pane is visible. */
public final class StatisticsService extends Service {
    static final String ENABLED = "statistics_enabled";
    static final String TRACK_ENABLED="trip_track_enabled", LOCATION_ACTION="ru.logunov.bydsplit.TRACK_LOCATION";
    static volatile String trackStatus="Трек: ожидание геопозиции";
    private final Handler main=new Handler(Looper.getMainLooper());
    private android.location.LocationManager locations;
    private volatile android.location.Location lastFix;
    private volatile boolean trackWanted;
    private boolean locationForeground,locationSubscribed;
    private long lastPrune;
    private final TripTrackPolicy trackPolicy=new TripTrackPolicy();
    private android.app.Notification notification;
    private final android.location.LocationListener locationListener=new android.location.LocationListener(){
        public void onLocationChanged(android.location.Location fix){lastFix=new android.location.Location(fix);}
        public void onProviderDisabled(String provider){lastFix=null;trackStatus="Трек: GPS выключен";}
        public void onProviderEnabled(String provider){}
        public void onStatusChanged(String provider,int status,Bundle extras){}
    };
    /** Called only by a visible activity; background restart must not promote a location FGS. */
    static void enableLocation(android.app.Activity activity){
        if(AppPreferences.get(activity).getBoolean(ENABLED,true)&&!AppPreferences.isDemoModeEnabled(activity))
            activity.startForegroundService(new Intent(activity,StatisticsService.class).setAction(LOCATION_ACTION));
    }
    private ScheduledExecutorService worker;
    private ScheduledFuture<?> polling;
    private VehicleSleepController sleep;
    private final Runnable sleepListener=this::syncPolling;
    private volatile long polls,historyReads;
    private StatisticsStore store;
    private TripAccumulator trip, charge;
    private long tripId, chargeId, lastGood, lastSave;
    private int chargeIdleSamples;
    private long lastHistory;
    private final VehicleSessionState session=new VehicleSessionState();
    private final EvConsumption.Integrator evIntegrator=new EvConsumption.Integrator();
    private double evKm,evKwh;
    private long evMs,evTrip,evAt;
    static volatile StatisticsSample latest;
    static volatile long lastSampleAt;
    static volatile String historyStatus="Штатная история BYD: ожидание чтения";
    static volatile String status = "Запись остановлена";
    static void sync(Context context) {
        boolean enabled=AppPreferences.get(context).getBoolean(ENABLED,true)
                && !AppPreferences.isDemoModeEnabled(context);
        Intent intent=new Intent(context,StatisticsService.class);
        if(enabled) context.startForegroundService(intent); else context.stopService(intent);
    }
    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("trip_journal","Учёт поездок",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).putExtra("open_statistics",true),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        notification=new Notification.Builder(this,"trip_journal").setSmallIcon(R.drawable.ui7_tech)
                .setContentTitle("BYD Split · учёт поездок").setContentText("Поездки и зарядки сохраняются на устройстве")
                .setContentIntent(open).setOngoing(true).build();
        if(Build.VERSION.SDK_INT>=34)startForeground(41,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else if(Build.VERSION.SDK_INT>=29)startForeground(41,notification,0);
        else startForeground(41,notification);
        locations=getSystemService(android.location.LocationManager.class);
        store=new StatisticsStore(this);
        long now=System.currentTimeMillis();
        for(StatisticsStore.Entry e:store.list(0))if(e.active&&e.type.equals("trip")&&now>=e.end&&now-e.end<=120000){trip=e.resume();tripId=e.id;lastGood=e.end;session.resume(e.end);break;}
        store.recoverInterruptedExcept(trip==null?-1:tripId);
        worker=Executors.newSingleThreadScheduledExecutor();
        sleep=VehicleSleepController.get(this);
        sleep.addListener(this,sleepListener);
    }
    private void syncPolling() {
        if(sleep.pollingAllowed()) {
            if(polling==null||polling.isCancelled())polling=worker.scheduleWithFixedDelay(this::poll,0,3,TimeUnit.SECONDS);
        } else {
            if(polling!=null)polling.cancel(false);polling=null;
            worker.execute(()->{finishAll("Машина выключена · наблюдение приостановлено",false);latest=null;lastSampleAt=0;status="Машина спит · ожидание включения или зарядки";});
        }
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&LOCATION_ACTION.equals(intent.getAction())){
            boolean granted=checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED;
            if(granted&&AppPreferences.get(this).getBoolean(TRACK_ENABLED,true)){
                try{
                    if(Build.VERSION.SDK_INT>=29)startForeground(41,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION|(Build.VERSION.SDK_INT>=34?android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE:0));
                    locationForeground=true;
                }catch(SecurityException e){trackStatus="Трек: откройте лаунчер для доступа к геопозиции";}
            }else trackStatus=granted?"Запись треков выключена":"Трек: разрешите точную геопозицию";
            syncLocation();
        }
        return START_STICKY;
    }
    private void syncLocation(){
        boolean want=trackWanted&&locationForeground&&AppPreferences.get(this).getBoolean(TRACK_ENABLED,true);
        if(!want){if(locationSubscribed)locations.removeUpdates(locationListener);locationSubscribed=false;lastFix=null;return;}
        if(locationSubscribed)return;
        try{
            if(!locations.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)){trackStatus="Трек: GPS выключен";return;}
            locations.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER,3000,0,locationListener,Looper.getMainLooper());
            locationSubscribed=true;trackStatus="Трек: ожидание GPS";
        }catch(SecurityException|IllegalArgumentException e){trackStatus="Трек: нет доступа к GPS";}
    }
    private void recordTrack(StatisticsSample sample,long now){
        trackWanted=trip!=null&&session.evidence&&!sample.charging&&sleep.pollingAllowed()&&AppPreferences.get(this).getBoolean(TRACK_ENABLED,true);
        main.post(this::syncLocation);
        if(!trackWanted){trackPolicy.gap();return;}
        android.location.Location fix=lastFix;
        if(fix==null){trackPolicy.gap();return;}
        TripTrackPoint point=trackPolicy.accept(tripId,now,SystemClock.elapsedRealtime(),fix.getElapsedRealtimeNanos()/1000000,
                fix.getLatitude(),fix.getLongitude(),fix.hasAccuracy()?fix.getAccuracy():Double.NaN,sample.speed,sample.watts,sample.soc,sample.engineKnown?sample.engine:null);
        if(point!=null){store.recordTrack(point);trackStatus="Трек записывается · GPS ±"+Math.round(point.accuracy)+" м";}
        else if(SystemClock.elapsedRealtime()-fix.getElapsedRealtimeNanos()/1000000>15000)trackStatus="Трек: потеря GPS, участок будет разорван";
    }
    private void poll() {
        try {
            if(!sleep.pollingAllowed())return;
            polls++;
            if(!AppPreferences.get(this).getBoolean(ENABLED,true)||AppPreferences.isDemoModeEnabled(this)){stopSelf();return;}
            long now=System.currentTimeMillis();
            if(now-lastPrune>=86400000||now<lastPrune){store.pruneTracks(now);lastPrune=now;}
            LocalAdbManager adb=LocalAdbManager.forStatistics(this);
            if(now-lastHistory>=60000){
                lastHistory=now;
                historyReads++;
                try{org.json.JSONArray rows=adb.readNativeHistory();android.content.SharedPreferences p=AppPreferences.get(this);int added=store.importNative(rows,p.getFloat("electricity_price",6),p.getFloat("fuel_price",60));historyStatus="Штатная история BYD: "+rows.length()+" записей";android.util.Log.i("BYD_STATISTICS","BYD history read="+rows.length()+" added="+added);}
                catch(Exception e){historyStatus="Штатная история BYD временно недоступна";android.util.Log.w("BYD_STATISTICS",historyStatus,e);}
            }
            if(!sleep.pollingAllowed())return;
            StatisticsSample sample=adb.readStatistics();
            if(!sleep.pollingAllowed())return;
            now=System.currentTimeMillis();
            if(sample==null) {
                trackPolicy.gap();
                breakEvObservation();
                status="Нет телеметрии · ожидание ADB";
                if(lastGood>0&&now-lastGood>120000) finishAll("Потеря связи · поездка неполная",true);
                return;
            }
            if(lastGood>0&&(now-lastGood>120000||now<lastGood)) finishAll("Разрыв телеметрии",true);
            lastGood=now;latest=sample;lastSampleAt=now;
            boolean running=session.update(now,sample.powerState,sample.speed,sample.engine,sample.charging);
            if(sample.charging && trip!=null) {
                // The charging tick belongs to a new energy session. Close at the last drive sample.
                finishTrip("Перед зарядкой",false);
            }
            if(session.evidence && !sample.charging) {
                if(trip==null){trip=new TripAccumulator();tripId=begin("trip",now,sample);}
            }
            learnEv(sample,now);
            if(trip!=null && session.evidence) {
                trip.electricity.sample(sample.lifetimeElectricityKwh);
                trip.fuel.sample(sample.lifetimeFuelLitres);
                if (trip.fuel.litres() != null && trip.fuel.litres() > 0) trip.engineSeen = true;
                trip.add(now,sample.speed,sample.watts,sample.odometer,sample.engine);
                if (!sample.engineKnown) trip.engineSeen = true; // Unknown engine state also requires manual cost inputs.

            }
            if(trip!=null&&!running&&!sample.charging)finishTrip("Выключение машины подтверждено · конец по последнему рабочему показанию",false);
            recordTrack(sample,now);
            if(sample.charging) {
                chargeIdleSamples=0;
                if(charge==null){charge=new TripAccumulator();chargeId=begin("charge",now,sample);}
                charge.add(now,0.,sample.watts,null,false);
            } else if(charge!=null) {
                charge.add(now,0.,sample.watts,null,false);
                if(++chargeIdleSamples>=3){store.checkpoint(chargeId,charge,false,"Зарядка завершена");charge=null;}
            }
            if(now-lastSave>=5000) {
                if(trip!=null)store.checkpoint(tripId,trip,true,"Сеанс наблюдения лаунчера · учёт с момента подключения, включая стоянку");
                if(charge!=null)store.checkpoint(chargeId,charge,true,"");
                lastSave=now;
            }
            status=sample.watts==null&&sample.lifetimeElectricityKwh==null?"Нет показаний мощности и BMS · энергия неполная":trip!=null?(sample.speed!=null&&sample.speed>1?"Записывается поездка · BMS":"Записывается расход на стоянке · BMS"):charge!=null?"Записывается зарядка":"Машина выключена · ожидание включения или зарядки";
            if (sample.watts == null && sample.lifetimeElectricityKwh != null) status += " · шаг 0,1 кВт·ч";
            if (trip != null) status += sample.lifetimeFuelLitres == null ? " · счётчик топлива недоступен" : trip.fuel.invalid ? " · сбой счётчика топлива" : " · топливо: авто";
        } catch(Exception error) {trackPolicy.gap();evIntegrator.reset();android.util.Log.w("BYD_STATISTICS","Journal read failed",error);status="Не удалось прочитать телеметрию";}
    }
    private void learnEv(StatisticsSample sample,long now){
        if(trip==null){breakEvObservation();return;}
        if(evTrip!=tripId){breakEvObservation();evTrip=tripId;}
        EvConsumption.Segment interval=evIntegrator.add(SystemClock.elapsedRealtime(),sample.speed,sample.watts,sample.odometer,
                sample.engineKnown,sample.engine,sample.plugged||!sample.chargeConnectionKnown,sample.powerState);
        if(interval==null){flushEv();return;}
        evKm+=interval.km;evKwh+=interval.kwh;evMs+=interval.ms;evAt=now;
        if(evMs>=30000)flushEv();
    }
    private void flushEv(){
        if(evMs==0)return;
        store.recordEvConsumption(evTrip,evAt,evKm,evKwh,evMs);evKm=0;evKwh=0;evMs=0;
    }
    private void breakEvObservation(){flushEv();evIntegrator.reset();evTrip=0;}
    private long begin(String type,long now,StatisticsSample sample) {
        lastSave=0;
        android.content.SharedPreferences preferences=AppPreferences.get(this);
        double rate=preferences.getFloat("electricity_price",6);
        if(type.equals("charge")&&sample.chargeMode.equals("DC")) rate=preferences.getFloat("dc_electricity_price",(float)rate);
        BatteryPriceHistory.Price price=type.equals("trip")
                ?store.tripPrice(now,getSharedPreferences("tech",0).getFloat("capacity",0),rate,
                    preferences.getBoolean("trip_price_from_charges",true))
                :new BatteryPriceHistory.Price(rate,sample.chargeMode.equals("UNKNOWN")?"настроенный тариф":"тариф "+sample.chargeMode);
        return store.begin(type,now,price.rate,preferences.getFloat("fuel_price",60),price.source,sample.soc,
                type.equals("charge")?preferences.getFloat("charge_loss_percent",0):0);
    }
    private void finishTrip(String note,boolean incomplete) {
        trackWanted=false;lastFix=null;trackPolicy.reset();main.post(this::syncLocation);
        breakEvObservation();
        if(trip==null)return;
        if(incomplete){trip.missingMs+=1000;trip.fuel.loseClosingEdge();trip.electricity.loseClosingEdge();}
        store.checkpoint(tripId,trip,false,note);trip=null;
    }
    private void finishAll(String note,boolean incomplete) {
        finishTrip(note,incomplete);
        if(charge!=null){if(incomplete)charge.missingMs+=1000;store.checkpoint(chargeId,charge,false,note);charge=null;}
    }
    @Override public void onDestroy() {
        trackWanted=false;main.removeCallbacksAndMessages(null);if(locations!=null)locations.removeUpdates(locationListener);locationSubscribed=false;lastFix=null;
        if(sleep!=null)sleep.removeListener(this);
        if(polling!=null)polling.cancel(false);
        if(worker!=null) {
            worker.execute(()->{finishAll("Наблюдение остановлено · конец по последнему полученному показанию",false);store.close();});
            worker.shutdown();
        }
        latest=null;lastSampleAt=0;status="Запись остановлена";super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override protected void dump(java.io.FileDescriptor fd,java.io.PrintWriter writer,String[] args){
        writer.println("Statistics: polls="+polls+" historyReads="+historyReads+" status="+status);
        if(sleep!=null)writer.println("Vehicle sleep: "+sleep.describe());
    }
}
