package ru.logunov.bydsplit;
import java.util.*;
public final class TpmsReaderTest {
    static class Clock implements DtcScanner.Clock {long at;public long now(){return at;}public void sleep(long ms){at+=ms;}}
    static class Device implements DtcScanner.Device {
        final Clock clock;final ArrayDeque<byte[]> queue=new ArrayDeque<>();final List<byte[]> sent=new ArrayList<>();boolean closed,foreign;
        Device(Clock c){clock=c;}
        public void register(){}
        public int send(byte[] p){sent.add(p);byte[] uds=p[4]==0x19?DtcProtocol.unhex("5902FF"):p[5]==0x33?new byte[]{0x62,0x33,p[6],0x12,0x34,0x50,1,0,0,0,0,0,0,0}:DtcProtocol.unhex("62F1944845000000F0000000");byte[] raw=new byte[7+uds.length];raw[0]=10;raw[1]=7;raw[2]=0x28;raw[3]=(byte)uds.length;raw[6]=1;System.arraycopy(uds,0,raw,7,uds.length);if(foreign)raw[2]=0x29;queue.add(raw);return 0;}
        public byte[] poll(long ms){if(queue.isEmpty()){clock.at+=ms;return null;}return queue.removeFirst();}
        public void drain(){queue.clear();}
        public void close(){closed=true;}
    }
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        Clock c=new Clock();Device d=new Device(c);
        TpmsReader.Result r=new TpmsReader(d,c,()->DtcProtocol.GUARD,()->1,()->true,false).run();
        check(r.state.equals("DONE")&&d.sent.size()==6&&d.closed&&TpmsProtocol.slot(0x3305,r.slots[0])!=null);
        for(byte[] request:d.sent)check(request.length==7&&(request[4]==0x22||request[4]==0x19)); // no session/security/write services
        c=new Clock();d=new Device(c);r=new TpmsReader(d,c,()->"other",()->1,()->true,false).run();check(r.state.equals("ABORTED")&&d.sent.isEmpty()&&d.closed);
        c=new Clock();d=new Device(c);r=new TpmsReader(d,c,()->"",()->1,()->true,false).run();check(r.state.equals("ABORTED")&&d.sent.isEmpty());
        c=new Clock();d=new Device(c);r=new TpmsReader(d,c,()->"",()->2,()->true,true).run();check(r.state.equals("ABORTED")&&d.sent.isEmpty());
        c=new Clock();d=new Device(c);d.foreign=true;r=new TpmsReader(d,c,()->"",()->1,()->true,true).run();check(r.reason.equals("foreign_traffic")&&d.sent.size()==1&&d.closed);
        System.out.println("TpmsReaderTest PASS: fixed six reads, no write/security/session, P/guard gates, foreign traffic and cleanup");
    }
}
