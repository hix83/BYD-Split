package ru.logunov.bydsplit;

/** Fresh fixes only. GPS gaps and process/clock discontinuities split the displayed line. */
final class TripTrackPolicy {
    private TripTrackPoint last;
    private boolean gap=true;
    void reset(){last=null;gap=true;}
    void gap(){gap=true;}
    TripTrackPoint accept(long trip,long now,long elapsed,long fixElapsed,double lat,double lon,double accuracy,Double speed,Double watts,Double soc,Boolean engine){
        if(trip<=0||!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180
                ||!Double.isFinite(accuracy)||accuracy<=0||accuracy>50||fixElapsed<=0||elapsed<fixElapsed||elapsed-fixElapsed>15000){gap=true;return null;}
        boolean split=gap||last==null||last.trip!=trip||elapsed<=last.elapsed||now<=last.at||elapsed-last.elapsed>45000
                ||Math.abs((now-last.at)-(elapsed-last.elapsed))>5000;
        if(last!=null&&!split){
            double distance=distance(last.latitude,last.longitude,lat,lon);
            if(distance>75*(elapsed-last.elapsed)/1000.+last.accuracy+accuracy){gap=true;return null;}
            // Still record a stationary checkpoint every 30s for stop duration, but suppress GPS jitter.
            if(distance<Math.max(3,Math.min(last.accuracy,accuracy))&&elapsed-last.elapsed<30000)return null;
        }
        TripTrackPoint point=new TripTrackPoint(trip,now,elapsed,lat,lon,accuracy,speed,watts,soc,engine,split);
        last=point;gap=false;return point;
    }
    static double distance(double lat1,double lon1,double lat2,double lon2){
        double a=Math.toRadians(lat2-lat1),b=Math.toRadians(lon2-lon1);
        double h=Math.sin(a/2)*Math.sin(a/2)+Math.cos(Math.toRadians(lat1))*Math.cos(Math.toRadians(lat2))*Math.sin(b/2)*Math.sin(b/2);
        return 6371000*2*Math.atan2(Math.sqrt(Math.min(1,h)),Math.sqrt(Math.max(0,1-h)));
    }
}
