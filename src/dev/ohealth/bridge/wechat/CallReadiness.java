package dev.ohealth.bridge.wechat;

/** Only suppress a stock invitation when both controls have a route. No HFP delivery claim. */
final class CallReadiness {
    private boolean stable, failed;
    void ringingStable() { stable = true; }
    void failed() { failed = true; }
    boolean canHold(boolean direct, boolean answer, boolean decline) {
        return !failed && stable && (direct || (answer && decline));
    }
}
