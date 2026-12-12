package ru.logunov.bydsplit;

import android.app.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** Local Leaflet UI: only visible base-map tiles leave the device, no native JS bridge. */
final class TripMapDialog {
    static AlertDialog show(Activity activity,StatisticsStore.Entry entry){return show(activity,entry,"song_statistics.db");}
    static AlertDialog show(Activity activity,StatisticsStore.Entry entry,String database){
        LinearLayout body=StatisticsUi.column(activity);body.setPadding(16,8,16,8);
        TextView status=StatisticsUi.text(activity,"Читаю маршрут…",16);body.addView(status);
        WebView web=new WebView(activity);web.getSettings().setJavaScriptEnabled(true);web.getSettings().setAllowFileAccess(false);web.getSettings().setAllowContentAccess(false);
        web.getSettings().setUserAgentString(web.getSettings().getUserAgentString()+" BYDSplit/TripMap (+https://github.com/hix83/BYD-Split)");
        web.setWebViewClient(new WebViewClient(){@Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request){
            if(request.isForMainFrame()&&"https://www.openstreetmap.org/copyright".equals(request.getUrl().toString()))try{activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,request.getUrl()));}catch(Exception ignored){}
            return true;
        }});
        body.addView(web,new LinearLayout.LayoutParams(-1,Math.round(activity.getResources().getDisplayMetrics().heightPixels*.64f)));
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("Маршрут поездки · "+new java.text.SimpleDateFormat("dd.MM HH:mm",Locale.getDefault()).format(new Date(entry.start))).setView(body).setPositiveButton("Закрыть",null).create();
        ExecutorService worker=Executors.newSingleThreadExecutor();java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
        DialogScope.add(activity,dialog);
        dialog.setOnDismissListener(d->{DialogScope.remove(activity,dialog);closed.set(true);worker.shutdownNow();web.stopLoading();web.destroy();});
        dialog.show();dialog.getWindow().setLayout((int)(activity.getResources().getDisplayMetrics().widthPixels*.94),(int)(activity.getResources().getDisplayMetrics().heightPixels*.94));
        worker.execute(()->{
            try(StatisticsStore store=new StatisticsStore(activity,database)){
                List<TripTrackPoint> points=store.track(entry);JSONArray data=encode(points);
                if(points.isEmpty()){activity.runOnUiThread(()->{if(!closed.get())status.setText("Для этой поездки маршрут не записан. Запись включается в настройках поездок; координаты хранятся 30 дней.");});return;}
                String html=read(activity,"maps/trip.html").replace("/*LEAFLET_CSS*/",read(activity,"maps/leaflet.css")).replace("/*LEAFLET_JS*/",read(activity,"maps/leaflet.js")).replace("/*TRACK_DATA*/",data.toString());
                activity.runOnUiThread(()->{if(!closed.get()){status.setText("Скорость, мощность HV и работа ДВС · точки GPS ±50 м или точнее");web.loadDataWithBaseURL("https://appassets.androidplatform.net/bydsplit/trip/",html,"text/html","UTF-8",null);}});
            }catch(Exception e){activity.runOnUiThread(()->{if(!closed.get())status.setText("Не удалось открыть сохранённый маршрут");});}
        });
        return dialog;
    }
    static JSONArray encode(List<TripTrackPoint> points)throws JSONException{
        JSONArray out=new JSONArray();int step=Math.max(1,(points.size()+4999)/5000);boolean gap=true;long previousTrip=-1;
        for(int i=0;i<points.size();i++){
            TripTrackPoint p=points.get(i);gap|=p.breakBefore||p.trip!=previousTrip;previousTrip=p.trip;
            // Accumulate skipped gaps so thinning can never join disconnected GPS sections.
            if(i%step!=0&&i!=points.size()-1)continue;
            out.put(new JSONArray().put(p.at).put(p.latitude).put(p.longitude).put(p.speed).put(p.watts==null?JSONObject.NULL:p.watts/1000).put(p.soc).put(p.engine==null?JSONObject.NULL:p.engine?1:0).put(gap));gap=false;
        }
        return out;
    }
    private static String read(android.content.Context c,String path)throws Exception{try(java.io.InputStream in=c.getAssets().open(path);java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toString("UTF-8");}}
}
