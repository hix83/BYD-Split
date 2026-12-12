package ru.logunov.bydsplit;

import android.os.IBinder;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Single owner-bound operation, no listener, wake lock, retry job or automatic movement. */
public final class WiperBridge {
    public static void main(String[] args){
        try{
            HelperLifetime.limit(10000);Socket owner=HelperLifetime.attach(args);
            if(args.length!=4)throw new IllegalArgumentException();
            int target="read".equals(args[0])?0:"raise".equals(args[0])?1:"park".equals(args[0])?2:-1;
            if(target<0)throw new IllegalArgumentException();
            IBinder service=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"autoservice");
            if(service==null)throw new IllegalStateException();
            WiperService.Result r=WiperService.run(new WiperService.Port(){
                public Integer read(int dev,int fid)throws Exception{return ComfortCommandWriter.transact(service,5,dev,fid,0);}
                public Double speed()throws Exception{return (double)Float.intBitsToFloat(ComfortCommandWriter.transact(service,7,1013,-1807745016,0));}
                public int write(int value)throws Exception{return ComfortCommandWriter.transact(service,6,WiperService.DEVICE,WiperService.SET,value);}
                public void pause()throws Exception{Thread.sleep(500);}
            },target);
            JSONObject reply=new JSONObject().put("kind","finished").put("mode","wiper").put("outcome",r.outcome).put("sent",r.sent).put("message",r.text()).put("support",r.support).put("equipped",r.equipped).put("position",r.state).put("canActuate",r.canActuate).put("gear",r.gear).put("power",r.power).put("speed",r.speed!=null&&Double.isFinite(r.speed)?r.speed:JSONObject.NULL).put("at",System.currentTimeMillis());
            owner.getOutputStream().write((reply+"\n").getBytes(StandardCharsets.UTF_8));owner.getOutputStream().flush();
        }catch(Throwable e){android.util.Log.w("BYD_WIPER","Wiper operation unavailable: "+e.getClass().getSimpleName());}
        HelperLifetime.exit();
    }
}
