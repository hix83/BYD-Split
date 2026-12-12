package ru.logunov.bydsplit;

/** Local observation. Power is HV battery power, not instantaneous fuel consumption. */
final class TripTrackPoint {
    final long trip,at,elapsed;
    final double latitude,longitude,accuracy;
    final Double speed,watts,soc;
    final Boolean engine;
    final boolean breakBefore;
    TripTrackPoint(long trip,long at,long elapsed,double lat,double lon,double accuracy,Double speed,Double watts,Double soc,Boolean engine,boolean gap){
        this.trip=trip;this.at=at;this.elapsed=elapsed;latitude=lat;longitude=lon;this.accuracy=accuracy;
        this.speed=finite(speed);this.watts=finite(watts);this.soc=finite(soc);this.engine=engine;breakBefore=gap;
    }
    private static Double finite(Double n){return n!=null&&Double.isFinite(n)?n:null;}
}
