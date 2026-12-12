package ru.logunov.bydsplit;

import java.util.*;

/** Read-only TPMS wire layout adapted from BYDMate v4.7.1 TpmsWire/TyreWheelStatuses.
 * PolyForm Noncommercial 1.0.0, Copyright AndyShaman; see Vehicle-TOOLS-NOTICE.txt. */
final class TpmsProtocol {
    static final int ADDRESS=0x720;
    static final int[] DIDS={0x3305,0x3306,0x3307,0x3308};
    static final class Slot {
        final long id;final boolean heard;
        Slot(long id,boolean heard){this.id=id;this.heard=heard;}
        boolean registered(){return id!=0&&id!=0xffffffffL;}
        String hex(){return String.format(Locale.ROOT,"%08X",id);}
    }
    static Slot slot(int did,byte[] uds){
        if(!allowedDid(did)||did==0xf194||uds==null||uds.length!=14||(uds[0]&255)!=0x62
                ||((uds[1]&255)<<8|(uds[2]&255))!=did||(uds[7]&255)>1)return null;
        long id=0;for(int i=3;i<7;i++)id=(id<<8)|(uds[i]&255);
        return new Slot(id,uds[7]==0);
    }
    static Boolean lowBattery(int wheel,byte[] dtc){
        if(wheel<0||wheel>3||dtc==null||dtc.length<3||(dtc[0]&255)!=0x59||dtc[1]!=2||(dtc.length-3)%4!=0||(dtc[2]&1)==0)return null;
        for(int i=3;i<dtc.length;i+=4)if((dtc[i]&255)==0x50&&(dtc[i+1]&255)==0x0d+wheel&&dtc[i+2]==0&&(dtc[i+3]&1)!=0)return true;
        return false;
    }
    static boolean allowedDid(int did){return did==0xf194||did>=0x3305&&did<=0x3308;}
    static byte[] readRequest(int did){
        if(!allowedDid(did))throw new IllegalArgumentException("TPMS read DID");
        return new byte[]{10,7,0x20,3,0x22,(byte)(did>>8),(byte)did};
    }
    static byte[] dtcRequest(){return new byte[]{10,7,0x20,3,0x19,2,(byte)255};}
    static String normalizeId(String text){
        if(text==null)throw new IllegalArgumentException("Введите ID");String id=text.trim().toUpperCase(Locale.ROOT);
        if(!id.matches("[0-9A-F]{8}")||id.equals("00000000")||id.equals("FFFFFFFF"))throw new IllegalArgumentException("ID — 8 HEX-символов, кроме 00000000 и FFFFFFFF");return id;
    }
    static String[] set(String[] ids){
        if(ids==null||ids.length!=4)throw new IllegalArgumentException("Нужны четыре ID");
        String[] result=new String[4];Set<String> unique=new HashSet<>();
        for(int i=0;i<4;i++){result[i]=normalizeId(ids[i]);if(!unique.add(result[i]))throw new IllegalArgumentException("ID датчиков не должны повторяться");}return result;
    }
}
