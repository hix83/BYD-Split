package ru.logunov.bydsplit;

import java.util.Arrays;

public final class CoolantDataTest {
    public static void main(String[] args){
        byte[] response={10,7,(byte)0xe8,3,1,1,1,0x41,5,0x66};
        check(CoolantData.decode(response)==62,"confirmed PID response");
        byte[] padded=Arrays.copyOf(response,400);Arrays.fill(padded,10,400,(byte)255);
        check(CoolantData.decode(padded)==62,"OEM stale padding must be ignored");
        for(int at:new int[]{0,1,2,3,4,5,6,7,8}){
            byte[] wrong=response.clone();wrong[at]++;
            check(CoolantData.decode(wrong)==null,"wrong frame accepted at "+at);
        }
        check(CoolantData.decode(null)==null&&CoolantData.decode(new byte[9])==null,"truncated frame");
        response[9]=(byte)255;check(CoolantData.decode(response)==null,"out-of-range temperature");
        response[9]=0;check(CoolantData.decode(response)==-40,"negative coolant is valid");
        check(Arrays.equals(CoolantData.request(),new byte[]{10,7,(byte)0xe0,2,1,5}),"only fixed read-only PID");
        CoolantData sample=new CoolantData();
        check(sample.current(100)==null,"empty cache");sample.accept(74,100);
        check(sample.current(20099)==74&&sample.current(20100)==null,"freshness deadline");
        check(sample.current(99)==null,"backwards monotonic clock");
        sample.accept(74,100);sample.clear();check(sample.current(101)==null,"OFF clears data immediately");
        sample.accept(74,100);check(!sample.accept(-10011,101)&&sample.current(102)==null,"sentinel clears old data");
        check(CoolantData.allowed(true,true,false,false),"visible READY reader");
        check(!CoolantData.allowed(false,true,false,false),"hidden READY parking");
        check(!CoolantData.allowed(true,false,false,false),"OFF/ACC/UNKNOWN/charging");
        check(!CoolantData.allowed(true,true,true,false),"demo must never query vehicle");
        check(!CoolantData.allowed(true,true,false,true),"manual diagnostic priority");
        VehicleTelemetrySnapshot base=VehicleTelemetrySnapshot.demo();
        VehicleTelemetrySnapshot with=base.withCoolant(74);
        check(with.coolantTempC==74&&with.engineRpm.equals(base.engineRpm)
                &&with.speedKmh.equals(base.speedKmh)&&with.climate==base.climate,"snapshot preservation");
        check(with.withCoolant(null).coolantTempC==null,"UI invalidation");
        System.out.println("CoolantDataTest PASS: real/padded/corrupt replies, expiry, OFF, hidden, demo, diagnostics and UI invalidation");
    }
    private static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
}
