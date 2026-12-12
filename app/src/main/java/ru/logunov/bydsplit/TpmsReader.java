package ru.logunov.bydsplit;

import java.util.function.*;

/** Short manual job sharing the diagnostic transport and lock, without session/security/write services. */
final class TpmsReader {
    static final class Result { String state="DONE",reason="";byte[] identity,dtc;final byte[][] slots=new byte[4][]; }
    private final DtcScanner.Device device;private final DtcScanner.Clock clock;
    private final Supplier<String> guard;private final Supplier<Integer> gear;private final BooleanSupplier ready;private final boolean legacy;
    private long started;
    TpmsReader(DtcScanner.Device device,DtcScanner.Clock clock,Supplier<String> guard,Supplier<Integer> gear,BooleanSupplier ready,boolean legacy){this.device=device;this.clock=clock;this.guard=guard;this.gear=gear;this.ready=ready;this.legacy=legacy;}
    private void gate(){
        String g=guard.get();if((g==null||g.trim().isEmpty())?!legacy:!DtcProtocol.GUARD.equals(g))throw new IllegalStateException("diag_busy");
        if(!Integer.valueOf(1).equals(gear.get())||!ready.getAsBoolean())throw new IllegalStateException("not_park_ready");
        if(clock.now()<started||clock.now()-started>=30000||Thread.currentThread().isInterrupted())throw new IllegalStateException("cancelled_or_timeout");
    }
    Result run(){
        Result r=new Result();started=clock.now();
        try{
            gate();device.register();if(device.poll(2000)!=null)throw new IllegalStateException("passive_traffic");
            r.identity=exchange(TpmsProtocol.readRequest(0xf194),0x22,0xf194);
            for(int i=0;i<4;i++)r.slots[i]=exchange(TpmsProtocol.readRequest(TpmsProtocol.DIDS[i]),0x22,TpmsProtocol.DIDS[i]);
            r.dtc=exchange(TpmsProtocol.dtcRequest(),0x19,2);
        }catch(Exception e){r.state="ABORTED";r.reason=e instanceof IllegalStateException?e.getMessage():e.getClass().getSimpleName();}
        finally{device.close();}return r;
    }
    private byte[] exchange(byte[] request,int service,int sub)throws Exception{
        gate();if(device.send(request)!=0)throw new IllegalStateException("transport_rejected");
        long deadline=Math.min(started+30000,clock.now()+2500);
        while(clock.now()<deadline){
            byte[] raw=device.poll(Math.max(1,deadline-clock.now()));if(raw==null)break;
            DtcProtocol.Match m=DtcProtocol.match(raw,TpmsProtocol.ADDRESS,service,sub);
            if("other".equals(m.kind)){if(legacy)throw new IllegalStateException("foreign_traffic");continue;}
            if("pending".equals(m.kind)){deadline=Math.min(started+30000,clock.now()+6000);continue;}
            clock.sleep(400);device.drain();return "ok".equals(m.kind)?m.uds:null;
        }
        return null;
    }
}
