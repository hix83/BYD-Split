package ru.logunov.bydsplit;

import android.content.Context;
import android.hardware.bydauto.BYDAutoEventValue;
import android.hardware.bydauto.mqtt.AbsBYDAutoMqttListener;
import android.os.*;
import org.json.JSONObject;
import java.io.RandomAccessFile;
import java.lang.reflect.*;
import java.net.Socket;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Fixed read-only OBD PID 05. Exits on OFF, unknown power, service death or owner loss. */
public final class CoolantBridge {
    private static final int POWER_DEVICE=1023,POWER=315621408,RX=0x9900010a,TX=0xaa00010a;
    private static Socket owner;
    private static IBinder auto;
    private static Object device,manager,powerListener;
    private static Class<?> powerListenerType;
    private static volatile boolean mqttRegistered,powerRegistered;
    private static final LinkedBlockingQueue<byte[]> frames=new LinkedBlockingQueue<>(32);
    private static final AbsBYDAutoMqttListener mqtt=new AbsBYDAutoMqttListener(){
        @Override public void onDataEventChanged(int type,BYDAutoEventValue value){
            if(type==RX&&value!=null&&value.bufferDataValue!=null&&value.bufferDataValue.length<=2048)
                frames.offer(value.bufferDataValue.clone());
        }
        @Override public void onError(int code,String message){stop("transport_error");}
    };

    private static synchronized void emit(String kind,Integer value,String reason)throws Exception{
        JSONObject message=new JSONObject().put("kind",kind).put("at",SystemClock.elapsedRealtime());
        if(value!=null)message.put("celsius",value);
        if(reason!=null)message.put("reason",reason);
        owner.getOutputStream().write((message+"\n").getBytes(StandardCharsets.UTF_8));
        owner.getOutputStream().flush();
    }
    private static void stop(String reason){
        try{emit("stopped",null,reason);}catch(Exception ignored){}
        HelperLifetime.exit();
    }
    private static String property(String name)throws Exception{
        return (String)Class.forName("android.os.SystemProperties").getMethod("get",String.class).invoke(null,name);
    }
    private static boolean ready()throws Exception{
        return ComfortCommandWriter.transact(auto,5,POWER_DEVICE,POWER,0)==2;
    }
    private static Method mqttMethod(String name,int count)throws Exception{
        for(Method m:device.getClass().getMethods())
            if(m.getName().equals(name)&&m.getParameterCount()==count&&m.getParameterTypes()[0].isInstance(mqtt))return m;
        throw new NoSuchMethodException(name);
    }
    private static void cleanup(){
        if(mqttRegistered)try{mqttMethod("unregisterListener",1).invoke(device,mqtt);}catch(Exception ignored){}
        if(powerRegistered){
            try{manager.getClass().getMethod("disableDevice",int.class).invoke(manager,POWER_DEVICE);}catch(Exception ignored){}
            try{manager.getClass().getMethod("unregisterListener",powerListenerType).invoke(manager,powerListener);}catch(Exception ignored){}
        }
    }

    @android.annotation.SuppressLint("WrongConstant")
    public static void main(String[] args){
        try{
            owner=HelperLifetime.attach(args);
            if(!"161".equals(property("persist.sys.AutoType"))||!"DiLink5.0".equals(property("ro.product.device"))){stop("unsupported_model");return;}
            Looper.prepareMainLooper();
            Object thread=Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
            Context context=(Context)thread.getClass().getMethod("getSystemContext").invoke(thread);
            auto=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"autoservice");
            auto.linkToDeath(()->stop("vehicle_service_lost"),0);
            if(!ready()){stop("not_ready");return;}
            Runtime.getRuntime().addShutdownHook(new Thread(CoolantBridge::cleanup,"coolant-cleanup"));
            manager=context.getSystemService("auto");
            powerListenerType=Class.forName("android.hardware.BYDAutoManager$OnBYDAutoListener");
            powerListener=Proxy.newProxyInstance(powerListenerType.getClassLoader(),new Class<?>[]{powerListenerType},(p,m,v)->{
                if(m.getName().equals("hashCode"))return System.identityHashCode(p);
                if(m.getName().equals("equals"))return p==v[0];
                if(m.getName().equals("toString"))return "BYDSplitCoolantPowerGuard";
                if(m.getName().equals("onChanged")&&v!=null&&v.length==4
                        &&Integer.valueOf(POWER_DEVICE).equals(v[0])&&Integer.valueOf(POWER).equals(v[1])){
                    Object raw=v[2];Integer power=raw instanceof Integer?(Integer)raw:
                            raw instanceof int[]&&((int[])raw).length>0?((int[])raw)[0]:null;
                    if(!Integer.valueOf(2).equals(power))stop("power_changed");
                }
                return null;
            });
            manager.getClass().getMethod("registerListener",powerListenerType).invoke(manager,powerListener);powerRegistered=true;
            int enabled=(Integer)manager.getClass().getMethod("enableDevice",int.class,int[].class)
                    .invoke(manager,POWER_DEVICE,new int[]{POWER});
            if(enabled!=0||!ready()){stop("power_guard_unavailable");return;}
            Class<?> type=Class.forName("android.hardware.bydauto.mqtt.BYDAutoMqttDevice");
            device=type.getMethod("getInstance",Context.class).invoke(null,context);
            mqttMethod("registerListener",2).invoke(device,mqtt,new int[]{RX});mqttRegistered=true;
            new Thread(CoolantBridge::poll,"coolant-obd-reader").start();
            Looper.loop();
        }catch(Throwable error){System.err.println("Coolant reader stopped: "+error);}
        stop("startup_failed");
    }

    private static void poll(){
        try{
            while(true){
                if(!ready()){stop("not_ready");return;}
                Integer sample=null;
                try(RandomAccessFile file=new RandomAccessFile("/data/local/tmp/byd-split-dtc.lock","rw");
                        FileLock lock=file.getChannel().tryLock()){
                    String guard=property("sys.diagmgrsrv.task_bk");
                    if(lock!=null&&(guard.isEmpty()||DtcProtocol.GUARD.equals(guard))){
                        // Other OEM diagnostic activity has priority, including activity outside our file lock.
                        if(frames.poll(250,TimeUnit.MILLISECONDS)==null){
                            if(!ready()){stop("not_ready");return;}
                            BYDAutoEventValue value=new BYDAutoEventValue();value.bufferDataValue=CoolantData.request();
                            System.out.println("COOLANT_QUERY at="+SystemClock.elapsedRealtime());
                            int result=(Integer)device.getClass().getMethod("set",int[].class,BYDAutoEventValue.class)
                                    .invoke(device,new int[]{TX},value);
                            if(result==0){byte[] reply=frames.poll(2000,TimeUnit.MILLISECONDS);sample=CoolantData.decode(reply);}
                        }
                    }
                }
                frames.clear();
                if(!ready()){stop("not_ready");return;}
                emit(sample==null?"unavailable":"sample",sample,null);
                Thread.sleep(CoolantData.INTERVAL_MS);
            }
        }catch(Throwable error){System.err.println("Coolant polling stopped: "+error);}
        stop("reader_failed");
    }
}
