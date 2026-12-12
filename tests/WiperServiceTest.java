package ru.logunov.bydsplit;

public final class WiperServiceTest {
    static class Port implements WiperService.Port {
        int support=2,gear=1,power=2,position=2,writes,reads;double kmh;boolean confirm=true,shift;
        public Integer read(int dev,int fid){if(fid==WiperService.HAS)return support;if(fid==WiperService.STATE)return position;if(fid==315621408)return power;if(fid==555745336){reads++;return shift&&reads>1?2:gear;}return null;}
        public Double speed(){return kmh;}
        public int write(int value){writes++;if(confirm)position=value;return 0;}
        public void pause(){}
    }
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        Port p=new Port();check(WiperService.run(p,0).outcome.equals("READ")&&p.writes==0);
        p=new Port();check(WiperService.run(p,1).outcome.equals("OK")&&p.writes==1);
        check(WiperService.run(p,1).outcome.equals("ALREADY")&&p.writes==1);
        check(WiperService.run(p,2).outcome.equals("OK")&&p.writes==2);
        for(int flag:new int[]{-1,0,255,65535}){p=new Port();p.support=flag;check(WiperService.run(p,1).outcome.equals("UNSUPPORTED")&&p.writes==0);}
        for(double speed:new double[]{Double.NaN,0.01,-0.01,2}){p=new Port();p.kmh=speed;check(WiperService.run(p,1).outcome.equals("BLOCKED")&&p.writes==0);}
        p=new Port();p.shift=true;check(WiperService.run(p,1).outcome.equals("BLOCKED")&&p.writes==0);
        p=new Port();p.power=1;check(WiperService.run(p,1).outcome.equals("BLOCKED")&&p.writes==0);
        p=new Port();p.support=1;p.position=1;check(WiperService.run(p,2).outcome.equals("OK")&&p.writes==1);
        p=new Port();p.support=3;check(WiperService.run(p,1).outcome.equals("CAR_BLOCKED")&&p.writes==0);
        p=new Port();p.confirm=false;check(WiperService.run(p,1).outcome.equals("NO_EFFECT")&&p.writes==1);
        p=new Port();p.position=3;
        WiperService.Result read=WiperService.run(p,0);check(read.equipped&&read.state==3&&read.text().contains("Выключите")&&p.writes==0);
        check(WiperService.run(p,1).outcome.equals("CAR_BLOCKED")&&p.writes==0);
        check(WiperService.run(p,2).outcome.equals("CAR_BLOCKED")&&p.writes==0);
        p.support=3;check(WiperService.run(p,1).outcome.equals("CAR_BLOCKED")&&p.writes==0);
        p.support=2;p.position=2;check(WiperService.run(p,1).outcome.equals("OK")&&p.writes==1);
        p=new Port(){int states;public Integer read(int dev,int fid){if(fid==WiperService.STATE&&++states>1)return 3;return super.read(dev,fid);}};
        check(WiperService.run(p,1).outcome.equals("CAR_BLOCKED")&&p.writes==0);
        check(!WiperService.allowed(2,null,0.,2)&&!WiperService.allowed(2,1,null,2));
        System.out.println("WiperServiceTest PASS: support, P/READY/exact speed, at-send recheck, idempotency and readback");
    }
}
