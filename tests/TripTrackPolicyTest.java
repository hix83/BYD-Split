package ru.logunov.bydsplit;

public final class TripTrackPolicyTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    private static TripTrackPoint sample(TripTrackPolicy p,long now,long elapsed,long fix,double lat,double accuracy){return p.accept(1,now,elapsed,fix,lat,82.92,accuracy,30.,1000.,60.,false);}
    public static void main(String[] args){
        TripTrackPolicy p=new TripTrackPolicy();
        check(sample(p,100000,100000,99000,55,10).breakBefore);
        check(!sample(p,103000,103000,102000,55.0003,10).breakBefore);
        check(sample(p,106000,106000,80000,55.0004,10)==null);
        check(sample(p,109000,109000,108000,55.0005,10).breakBefore);
        check(sample(p,112000,112000,111000,56,10)==null); // impossible GPS teleport
        check(sample(p,115000,115000,114000,55.0006,10).breakBefore);
        check(sample(p,118000,118000,117000,Double.NaN,10)==null);
        check(sample(p,121000,121000,120000,55,51)==null);
        p.reset();check(sample(p,200000,200000,199000,55,10)!=null);
        check(sample(p,203000,203000,202000,55,10)==null); // jitter
        check(!sample(p,230000,230000,229000,55,10).breakBefore); // stationary duration
        check(sample(p,300000,300000,299000,55,10).breakBefore); // time gap
        check(sample(p,303000,500,499,55,10).breakBefore); // reboot
        check(TripTrackPolicy.distance(0,0,0,0)==0);
        check(TripTrackPolicy.distance(0,179.999,0,-179.999)<230);
        System.out.println("TripTrackPolicyTest PASS: freshness, accuracy, gaps, impossible jumps, stops and reboot");
    }
}
