package ru.logunov.bydsplit;

/** Fixed, confirmed Song PID; unknown power and stale samples never permit diagnostic polling. */
final class CoolantData {
    static final long INTERVAL_MS = 10000, STALE_MS = 20000;
    private Integer value;
    private long at = -1;

    static boolean allowed(boolean visible, boolean ready, boolean demo, boolean diagnostics) {
        return visible && ready && !demo && !diagnostics;
    }

    static byte[] request() { return new byte[]{10, 7, (byte)0xe0, 2, 1, 5}; }

    static Integer decode(byte[] frame) {
        // OEM messages contain stale padding: decode only the declared three-byte OBD reply.
        if (frame == null || frame.length < 10 || (frame[0]&255)!=10
                || (frame[1]&255)!=7 || (frame[2]&255)!=0xe8 || (frame[3]&255)!=3
                || (frame[4]&255)!=1 || (frame[5]&255)!=1 || (frame[6]&255)!=1
                || (frame[7]&255)!=0x41 || (frame[8]&255)!=5) return null;
        int celsius=(frame[9]&255)-40;
        return celsius>=-40 && celsius<=150 ? celsius : null;
    }

    synchronized boolean accept(int celsius, long now) {
        if(celsius < -40 || celsius > 150 || now < 0){clear();return false;}
        value=celsius;at=now;return true;
    }
    synchronized Integer current(long now) {
        return at>=0 && now>=at && now-at<STALE_MS ? value : null;
    }
    synchronized void clear(){value=null;at=-1;}
}
