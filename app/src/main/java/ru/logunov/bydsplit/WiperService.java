package ru.logunov.bydsplit;

/** Wiper service FIDs and fitted/state values researched in BYDMate v4.7.1.
 * PolyForm Noncommercial 1.0.0, Copyright AndyShaman; see Vehicle-TOOLS-NOTICE.txt. */
final class WiperService {
    static final int DEVICE=1023,HAS=-951058404,STATE=1196425244,SET=1330642972;
    interface Port {
        Integer read(int device,int fid)throws Exception; Double speed()throws Exception; int write(int value)throws Exception; void pause()throws Exception;
        default boolean supported(Integer raw)throws Exception{return raw!=null&&(raw==1||raw==2||raw==3);}
    }
    static final class Result {
        Integer support,state,gear,power;Double speed;boolean sent,equipped,canActuate;String outcome="UNAVAILABLE";
        String text(){switch(outcome){
            case "OK":return "Положение дворников подтверждено";
            case "ALREADY":return "Дворники уже в выбранном положении";
            case "READ":return support==null?"Не удалось проверить поддержку":state!=null&&state==3?"Автомобиль запрещает сервисное положение. Выключите работу дворников и омывание, затем нажмите «Обновить»":!equipped?"Автомобиль не подтвердил поддержку сервисного положения":state!=null&&state==1?"Дворники в сервисном положении":state!=null&&state==2?"Дворники в обычном положении":"Функция доступна, положение неизвестно";
            case "CAR_BLOCKED":return "Автомобиль запрещает сервисное положение. Выключите работу дворников и омывание, затем нажмите «Обновить»";
            case "UNSUPPORTED":return "Автомобиль не подтвердил поддержку сервисного положения";
            case "BLOCKED":return "Нужны включённый автомобиль, P и нулевая скорость";
            case "NO_EFFECT":return "Автомобиль не изменил положение дворников";
            case "UNCONFIRMED":return "Команда отправлена, новое положение не подтверждено";
            default:return "Не удалось получить ответ автомобиля";
        }}
    }
    static Result run(Port port,int target){
        if(target<0||target>2)throw new IllegalArgumentException();Result r=new Result();
        try{
            r.support=port.read(DEVICE,HAS);r.state=known(port.read(DEVICE,STATE));
            r.equipped=port.supported(r.support);
            if(target==0){
                r.power=port.read(DEVICE,315621408);r.speed=port.speed();r.gear=port.read(1011,555745336);
                r.canActuate=allowed(r.support,r.gear,r.speed,r.power)&&(Integer.valueOf(1).equals(r.state)||Integer.valueOf(2).equals(r.state));
                r.outcome=r.equipped&&r.state!=null&&r.state!=3&&r.support!=3&&!r.canActuate?"BLOCKED":"READ";return r;
            }
            if(Integer.valueOf(3).equals(r.state)||Integer.valueOf(3).equals(r.support)){r.outcome="CAR_BLOCKED";return r;}
            if(!r.equipped){r.outcome="UNSUPPORTED";return r;}
            if(r.state==null)return r;
            // Both directions use the same local gate; no automatic park while driving.
            Double speed=port.speed();Integer gear=port.read(1011,555745336),power=port.read(DEVICE,315621408);
            if(!allowed(2,gear,speed,power)){r.outcome="BLOCKED";return r;}
            if(Integer.valueOf(target).equals(r.state)){r.outcome="ALREADY";return r;}
            // Recheck immediately before the only possible write, speed first and gear last.
            Integer freshSupport=port.read(DEVICE,HAS);boolean fitted=port.supported(freshSupport);
            r.state=known(port.read(DEVICE,STATE));
            if(Integer.valueOf(3).equals(r.state)||Integer.valueOf(3).equals(freshSupport)){r.outcome="CAR_BLOCKED";return r;}
            if(r.state==null)return r;
            Integer ready=port.read(DEVICE,315621408);Double atSend=port.speed();Integer park=port.read(1011,555745336);
            if(!allowed(fitted?2:0,park,atSend,ready)){r.outcome="BLOCKED";return r;}
            if(Integer.valueOf(target).equals(r.state)){r.outcome="ALREADY";return r;}
            Integer before=r.state;r.sent=true;port.write(target);
            for(int i=0;i<6;i++){port.pause();r.state=known(port.read(DEVICE,STATE));if(Integer.valueOf(target).equals(r.state)){r.outcome="OK";return r;}}
            r.outcome=Integer.valueOf(3).equals(r.state)?"CAR_BLOCKED":r.state!=null&&r.state.equals(before)?"NO_EFFECT":"UNCONFIRMED";
        }catch(Exception e){r.outcome=r.sent?"UNCONFIRMED":"UNAVAILABLE";}return r;
    }
    static boolean allowed(Integer support,Integer gear,Double speed,Integer power){return support!=null&&(support==1||support==2)&&Integer.valueOf(1).equals(gear)&&speed!=null&&Double.isFinite(speed)&&speed==0.0&&Integer.valueOf(2).equals(power);}
    private static Integer known(Integer n){return n!=null&&(n==1||n==2||n==3)?n:null;}
}
