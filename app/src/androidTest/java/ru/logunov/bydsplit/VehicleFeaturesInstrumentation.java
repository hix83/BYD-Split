package ru.logunov.bydsplit;

import android.app.*;
import android.content.*;
import android.database.sqlite.SQLiteDatabase;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Emulator-only fixture database. Never changes real vehicle snapshots or sensor sets. */
public final class VehicleFeaturesInstrumentation extends Instrumentation {
    private static final String DB="vehicle_features_test.db";
    private MainActivity activity;private AlertDialog popup;
    private void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            check(Build.HARDWARE.contains("ranchu")||Build.HARDWARE.contains("goldfish"),"Emulator required");
            Context c=getTargetContext();c.deleteDatabase(DB);
            long start=(System.currentTimeMillis()/1000)*1000-600000;
            long id;
            try(StatisticsStore s=new StatisticsStore(c,DB)){
                id=s.begin("trip",start,6,60);
                TripAccumulator math=new TripAccumulator();math.start=start;math.end=start+357000;math.km=3;math.observedMs=357000;math.usedKwh=.3;
                s.checkpoint(id,math,false,"Тестовая поездка");
                // Reopen an actual v6 schema containing an existing journal entry.
                SQLiteDatabase db=s.getWritableDatabase();db.execSQL("DROP TABLE trip_track");db.setVersion(6);
            }
            StatisticsStore.Entry entry;
            try(StatisticsStore s=new StatisticsStore(c,DB)){
                check(s.getWritableDatabase().getVersion()==7,"schema not migrated");
                check(s.list(0).size()==1&&s.list(0).get(0).km==3,"journal lost in migration");
                entry=s.list(0).get(0);
                for(int i=0;i<120;i++){
                    double lat=55.030+Math.min(i,30)*.000025+Math.max(0,i-55)*.000025;
                    double lon=82.920+Math.sin(i/15.)*.0006;
                    if(i>=30&&i<=55)lon=82.920+Math.sin(30/15.)*.0006;
                    s.recordTrack(new TripTrackPoint(id,start+i*3000,100000+i*3000,lat,lon,8,i>=30&&i<=55?0.:40.,i<60?18000.:-5000.,75.-i*.01,i>=60,i==0||i==85));
                }
                check(s.track(entry).size()==120,"track rows missing");
                org.json.JSONArray nativeRows=new org.json.JSONArray().put(new org.json.JSONArray().put(9001).put(start/1000).put((start+357000)/1000).put(0).put(3).put(.3).put(0).put(0));
                s.importNative(nativeRows,6,60);
                StatisticsStore.Entry nativeEntry=s.list(0).get(0);
                check(nativeEntry.nativeRecord()&&s.track(nativeEntry).size()==120,"native import hid GPS history");
                org.json.JSONArray encoded=TripMapDialog.encode(s.track(entry));
                check(encoded.length()==120&&encoded.getJSONArray(85).getBoolean(7),"track gap lost");
                s.recordTrack(new TripTrackPoint(id,start-31L*86400000,1,55,82,8,0.,0.,75.,false,true));
                s.pruneTracks(System.currentTimeMillis());check(s.track(entry).size()==120,"retention removed fresh points");
            }
            String saved=c.getSharedPreferences("tyres",0).getAll().toString();
            activity=(MainActivity)startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("demo_mode",true));
            runOnMainSync(()->popup=VehicleToolsDialog.tyres(activity));waitForIdleSync();
            check(find(popup.getWindow().getDecorView(),"Переднее левое · 2.40 бар · 24 °C")!=null||findContains(popup.getWindow().getDecorView(),"Переднее левое")!=null,"tyre layout missing");
            check(findContains(popup.getWindow().getDecorView(),"12345001")!=null,"TPMS demo ID missing");
            check(findContains(popup.getWindow().getDecorView(),"активного кода низкого заряда нет")!=null,"battery status missing");
            shot("tyres");runOnMainSync(popup::dismiss);
            check(saved.equals(c.getSharedPreferences("tyres",0).getAll().toString()),"demo overwrote owner data");
            runOnMainSync(()->popup=VehicleToolsDialog.wipers(activity));waitForIdleSync();
            View up=find(popup.getWindow().getDecorView(),"Поднять в сервисное положение");check(up!=null&&up.isEnabled(),"wiper demo support missing");
            shot("wipers");runOnMainSync(popup::dismiss);
            final StatisticsStore.Entry fixture=entry;
            runOnMainSync(()->popup=TripMapDialog.show(activity,fixture,DB));
            WebView web=null;
            for(int i=0;i<40;i++){Thread.sleep(150);waitForIdleSync();web=findWeb(popup.getWindow().getDecorView());if(web!=null&&"true".equals(js(web,"typeof points!=='undefined' && points.length===120 && typeof map!=='undefined'")))break;}
            check(web!=null&&web.getHeight()>300,"map WebView missing or collapsed");
            check("true".equals(js(web,"document.getElementById('map').clientHeight>100")),"map viewport collapsed");
            check("true".equals(js(web,"points.length===120 && lines.getLayers().length===118")),"route rendering or gap failed");
            check("true".equals(js(web,"markers.getLayers().length>=1")),"stationary stop missing");
            check("true".equals(js(web,"choose(60,false); marker.getLatLng().lat===points[60][1]")),"graph cursor not synchronized");
            js(web,"document.getElementById('power').click();true");
            Thread.sleep(1200);shot("trip-map");
            runOnMainSync(popup::dismiss);
            try(StatisticsStore s=new StatisticsStore(c,DB)){
                StatisticsStore.Entry nativeEntry=s.list(0).get(0);
                s.delete(nativeEntry.id);check(s.track(entry).isEmpty(),"deleting native trip retained private GPS");
                s.recordTrack(new TripTrackPoint(id,start,1,55,82,10,0.,0.,50.,false,true));s.clearTracks();
                check(s.track(entry).isEmpty()&&s.archivedObservations()==1,"clearTracks damaged journal");
            }
            result.putString("result","PASS: v6 migration, retention, native-history linkage, GPS gaps, deletion, TPMS demo isolation, wiper UI and rendered map/graph cursor");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable e){result.putString("error",android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,result);}
        finally{if(popup!=null)runOnMainSync(()->{if(popup.isShowing())popup.dismiss();});if(activity!=null)runOnMainSync(activity::finish);getTargetContext().deleteDatabase(DB);}
    }
    private String js(WebView web,String script)throws Exception{
        CountDownLatch latch=new CountDownLatch(1);AtomicReference<String> result=new AtomicReference<>();
        runOnMainSync(()->web.evaluateJavascript(script,value->{result.set(value);latch.countDown();}));
        check(latch.await(5,TimeUnit.SECONDS),"JS timeout");return result.get();
    }
    private WebView findWeb(View v){if(v instanceof WebView)return (WebView)v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){WebView w=findWeb(g.getChildAt(i));if(w!=null)return w;}}return null;}
    private View find(View v,String text){if(v instanceof TextView&&((TextView)v).getText().toString().equals(text))return v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View r=find(g.getChildAt(i),text);if(r!=null)return r;}}return null;}
    private View findContains(View v,String text){if(v instanceof TextView&&((TextView)v).getText().toString().contains(text))return v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View r=findContains(g.getChildAt(i),text);if(r!=null)return r;}}return null;}
    private void shot(String name)throws Exception{waitForIdleSync();Thread.sleep(200);File file=new File(getTargetContext().getExternalFilesDir(null),"features-"+name+".png");try(FileOutputStream out=new FileOutputStream(file)){getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);}}
}
