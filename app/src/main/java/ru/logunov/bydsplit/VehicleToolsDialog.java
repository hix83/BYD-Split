package ru.logunov.bydsplit;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;

final class VehicleToolsDialog {
    private static final String[] WHEELS={"Переднее левое","Переднее правое","Заднее левое","Заднее правое"};
    private final Activity activity;private final boolean tpms;private final LinearLayout body;private final VehicleToolsController controller;private final AlertDialog dialog;
    private VehicleToolsDialog(Activity a,boolean tyres){
        activity=a;tpms=tyres;body=StatisticsUi.column(a);body.setPadding(20,12,20,12);
        controller=new VehicleToolsController(a,tyres,this::render);
        if(tyres&&!AppPreferences.isDemoModeEnabled(a))try{String saved=a.getSharedPreferences("tyres",0).getString("last_read","");if(!saved.isEmpty()){controller.result=new JSONObject(saved);controller.message="Сохранённое чтение · "+java.text.DateFormat.getDateTimeInstance().format(new Date(controller.result.optLong("at")));}}catch(Exception ignored){}
        dialog=new AlertDialog.Builder(a).setTitle(tyres?"Датчики колёс":"Сервисное положение дворников").setView(StatisticsUi.scroll(a,body)).setNegativeButton("Закрыть",null).create();
        DialogScope.add(a,dialog);
        dialog.setOnDismissListener(d->{DialogScope.remove(a,dialog);controller.close();});dialog.setOnShowListener(d->dialog.getWindow().setLayout(Math.min(StatisticsUi.dp(a,850),(int)(a.getResources().getDisplayMetrics().widthPixels*.9)),(int)(a.getResources().getDisplayMetrics().heightPixels*.85)));
        render();dialog.show();
        // Demo data is generated only for a demo installation, never saved over a real snapshot.
        if(AppPreferences.isDemoModeEnabled(a))controller.start("read");
    }
    static AlertDialog tyres(Activity a){return new VehicleToolsDialog(a,true).dialog;}
    static AlertDialog wipers(Activity a){return new VehicleToolsDialog(a,false).dialog;}
    private void label(String text,int size){StatisticsUi.add(body,StatisticsUi.text(activity,text,size));}
    private void button(String text,Runnable action,boolean enabled){Button b=StatisticsUi.button(activity,text,action);b.setEnabled(enabled);StatisticsUi.add(body,b);}
    private void render(){
        body.removeAllViews();label(controller.message,16);
        button(controller.running?"Чтение…":"Обновить",()->controller.start("read"),!controller.running);
        if(controller.running)button("Отменить",controller::cancel,true);
        if(tpms)renderTyres();else renderWipers();
    }
    private TpmsProtocol.Slot[] slots(){
        TpmsProtocol.Slot[] result=new TpmsProtocol.Slot[4];JSONArray raw=controller.result==null?null:controller.result.optJSONArray("slots");
        for(int i=0;i<4;i++)try{result[i]=TpmsProtocol.slot(TpmsProtocol.DIDS[i],raw==null?null:DtcProtocol.unhex(raw.optString(i)));}catch(Exception ignored){}return result;
    }
    private void renderTyres(){
        TpmsProtocol.Slot[] slots=slots();byte[] dtc=null;try{dtc=controller.result==null?null:DtcProtocol.unhex(controller.result.optString("dtc"));}catch(Exception ignored){}
        VehicleTelemetrySnapshot v=controller.telemetry;
        Integer[] pressures={v.tirePressFlKpa,v.tirePressFrKpa,v.tirePressRlKpa,v.tirePressRrKpa},temps={v.tireTempFlC,v.tireTempFrC,v.tireTempRlC,v.tireTempRrC};
        boolean complete=true;
        GridLayout grid=new GridLayout(activity);grid.setColumnCount(2);grid.setUseDefaultMargins(true);body.addView(grid,new LinearLayout.LayoutParams(-1,-2));
        for(int i=0;i<4;i++){
            LinearLayout wheel=StatisticsUi.column(activity);wheel.setPadding(12,10,12,10);
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(activity.getColor(R.color.surface_light));bg.setCornerRadius(12);wheel.setBackground(bg);
            GridLayout.LayoutParams cell=new GridLayout.LayoutParams(GridLayout.spec(i/2),GridLayout.spec(i%2,1f));cell.width=0;cell.setMargins(4,4,4,4);grid.addView(wheel,cell);
            TpmsProtocol.Slot slot=slots[i];if(slot==null||!slot.registered())complete=false;
            wheel.addView(StatisticsUi.text(activity,WHEELS[i],18));
            wheel.addView(StatisticsUi.text(activity,(pressures[i]==null?"—":String.format(Locale.ROOT,"%.2f бар",pressures[i]/100.))+" · "+(temps[i]==null?"—":temps[i]+" °C"),18));
            wheel.addView(StatisticsUi.text(activity,"ID: "+(slot==null?"не прочитан":slot.hex()),15));
            wheel.addView(StatisticsUi.text(activity,slot==null?"сигнал неизвестен":!slot.registered()?"не зарегистрирован":slot.heard?"блок слышит датчик":"нет сигнала",14));
            Boolean low=TpmsProtocol.lowBattery(i,dtc);
            wheel.addView(StatisticsUi.text(activity,"Батарейка: "+(slot!=null&&!slot.registered()?"нет датчика":low==null?"данных нет":low?"низкий заряд — активный код блока":"активного кода низкого заряда нет"),13));
            for(int j=0;j<wheel.getChildCount();j++){TextView text=(TextView)wheel.getChildAt(j);text.setPadding(0,3,0,3);text.setIncludeFontPadding(false);}
        }
        final boolean canSave=complete&&!controller.running;
        for(String season:new String[]{"winter","summer"}){
            String title=season.equals("winter")?"Зима":"Лето";String[] saved=loadSet(season);boolean matches=complete&&saved!=null;
            if(matches)for(int i=0;i<4;i++)matches&=saved[i].equals(slots[i].hex());
            label(title+(matches?" · совпадает с прочитанным комплектом":saved==null?" · комплект не сохранён":" · сохранён локально"),18);
            if(saved!=null)label(String.join(" · ",saved),14);
            button("Сохранить прочитанные ID → "+title,()->{String[] ids=new String[4];TpmsProtocol.Slot[] current=slots();for(int i=0;i<4;i++)ids[i]=current[i].hex();saveSet(season,ids);},canSave);
            button("Изменить комплект «"+title+"»",()->editSet(season),!controller.running);
        }
        label("Комплекты хранятся в приложении. Запись ID в автомобиль пока недоступна: совместимость Song L DM-i не подтверждена. Батарейка определяется по активным диагностическим кодам, процент её заряда не измеряется.",13);
        label("Давление и температура — разовое чтение при обновлении. Сохранённые ID и сигнал относятся ко времени указанного чтения; без обновления это не текущие показания.",13);
    }
    private SharedPreferences seasonPreferences(){return activity.getSharedPreferences(AppPreferences.isDemoModeEnabled(activity)?"tyres_demo":"tyres",0);}
    private String[] loadSet(String key){try{JSONArray a=new JSONArray(seasonPreferences().getString(key,""));if(a.length()!=4)return null;String[] ids=new String[4];for(int i=0;i<4;i++)ids[i]=a.getString(i);return TpmsProtocol.set(ids);}catch(Exception e){return null;}}
    private void saveSet(String key,String[] ids){try{String[] valid=TpmsProtocol.set(ids);seasonPreferences().edit().putString(key,new JSONArray(valid).toString()).apply();render();}catch(Exception e){Toast.makeText(activity,e.getMessage(),Toast.LENGTH_LONG).show();}}
    private void editSet(String key){
        LinearLayout form=StatisticsUi.column(activity);form.setPadding(24,12,24,12);String[] previous=loadSet(key);EditText[] fields=new EditText[4];
        for(int i=0;i<4;i++){form.addView(StatisticsUi.text(activity,WHEELS[i],14));fields[i]=new EditText(activity);fields[i].setSingleLine(true);fields[i].setHint("8 символов HEX");fields[i].setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);if(previous!=null)fields[i].setText(previous[i]);form.addView(fields[i]);}
        TextView error=StatisticsUi.text(activity,"Меняются только данные приложения",14);form.addView(error);
        AlertDialog editor=new AlertDialog.Builder(activity).setTitle(key.equals("winter")?"Зимний комплект":"Летний комплект").setView(StatisticsUi.scroll(activity,form)).setPositiveButton("Сохранить",null).setNegativeButton("Отмена",null).create();
        DialogScope.add(activity,editor);editor.setOnDismissListener(d->DialogScope.remove(activity,editor));
        editor.setOnShowListener(d->editor.getButton(-1).setOnClickListener(v->{String[] ids=new String[4];for(int i=0;i<4;i++)ids[i]=fields[i].getText().toString();try{ids=TpmsProtocol.set(ids);saveSet(key,ids);editor.dismiss();}catch(Exception e){error.setText(e.getMessage());}}));editor.show();
    }
    private void renderWipers(){
        int support=controller.result==null?-1:controller.result.optInt("support",-1),position=controller.result==null?-1:controller.result.optInt("position",-1);
        boolean equipped=controller.result!=null&&controller.result.optBoolean("equipped",support==1||support==2||support==3);
        label(equipped?(AppPreferences.isDemoModeEnabled(activity)?"Пример: функция поддерживается":"Автомобиль подтвердил доступность функции"):position==3?"Автомобиль сейчас запрещает обслуживание дворников":"Сначала проверьте поддержку кнопкой «Обновить»",19);
        label("Положение: "+(position==1?"сервисное":position==2?"обычное":position==3?"обслуживание сейчас запрещено автомобилем":"неизвестно"),17);
        if(position==3)label("Выключите работу дворников и омывание, затем нажмите «Обновить».",16);
        boolean enabled=equipped&&support!=3&&(position==1||position==2)&&!controller.running;
        button("Поднять в сервисное положение",()->confirmWiper("raise"),enabled);
        button("Вернуть в обычное положение",()->confirmWiper("park"),enabled);
        label("Обе команды доступны только на включённой стоящей машине в P. Поддержка, скорость и передача проверяются заново перед отправкой. Результат подтверждается повторным чтением положения. Автоматического подъёма при выключении пока нет.",14);
    }
    private void confirmWiper(String action){
        AlertDialog confirm=new AlertDialog.Builder(activity).setTitle(action.equals("raise")?"Поднять дворники?":"Вернуть дворники?").setMessage(action.equals("raise")?"Убедитесь, что щётки свободны от льда и ничто не мешает их движению.":"Перед возвратом опустите поднятые вручную поводки на стекло и убедитесь, что движению ничего не мешает.").setNegativeButton("Отмена",null).setPositiveButton("Выполнить",(d,w)->{if(dialog.isShowing())controller.start(action);}).create();
        DialogScope.add(activity,confirm);confirm.setOnDismissListener(d->DialogScope.remove(activity,confirm));confirm.show();
    }
}
