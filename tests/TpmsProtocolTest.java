package ru.logunov.bydsplit;
import java.util.Arrays;
public final class TpmsProtocolTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        byte[] raw=DtcProtocol.unhex("6233051234500100000000000000");
        TpmsProtocol.Slot slot=TpmsProtocol.slot(0x3305,raw);check(slot!=null&&slot.id==0x12345001L&&slot.heard&&slot.registered());
        check(TpmsProtocol.slot(0x3306,raw)==null);
        check(TpmsProtocol.slot(0x3305,Arrays.copyOf(raw,13))==null);
        raw[7]=2;check(TpmsProtocol.slot(0x3305,raw)==null);
        check(TpmsProtocol.lowBattery(0,DtcProtocol.unhex("5902FF500D0001")));
        check(!TpmsProtocol.lowBattery(0,DtcProtocol.unhex("5902FF500D0008")));
        check(!TpmsProtocol.lowBattery(3,DtcProtocol.unhex("5902FF50100801")));
        check(TpmsProtocol.lowBattery(3,DtcProtocol.unhex("5902FF50100001")));
        check(TpmsProtocol.lowBattery(0,DtcProtocol.unhex("590200"))==null);
        check(TpmsProtocol.lowBattery(0,DtcProtocol.unhex("5902FF50"))==null);
        check(Arrays.equals(TpmsProtocol.readRequest(0x3305),DtcProtocol.unhex("0A072003223305")));
        try{TpmsProtocol.readRequest(0x3309);throw new AssertionError();}catch(IllegalArgumentException expected){}
        for(String invalid:new String[]{"00000000","FFFFFFFF","0x123456","1234","1234567Z"})try{TpmsProtocol.normalizeId(invalid);throw new AssertionError();}catch(IllegalArgumentException expected){}
        try{TpmsProtocol.set(new String[]{"12345001","12345001","12345003","12345004"});throw new AssertionError();}catch(IllegalArgumentException expected){}
        check(TpmsProtocol.set(new String[]{"abcdef01","ABCDEF02","ABCDEF03","ABCDEF04"})[0].equals("ABCDEF01"));
        System.out.println("TpmsProtocolTest PASS: exact DID/length, status, active battery DTCs, read allowlist and unique sets");
    }
}
