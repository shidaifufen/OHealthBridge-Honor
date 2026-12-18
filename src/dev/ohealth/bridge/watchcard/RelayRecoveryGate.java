package dev.ohealth.bridge.watchcard;

/** Limit work done by existing status events, including bursts after reconnects. */
final class RelayRecoveryGate {
    private long last = -1;
    private boolean offline, busy;

    synchronized boolean begin(long now) {
        if (busy || last >= 0 && now - last < (offline ? 10_000L : 120_000L)) return false;
        busy = true;
        offline = false;
        last = now;
        return true;
    }
    synchronized void finish() { busy = false; }
    synchronized void offline() { offline = true; }
}
