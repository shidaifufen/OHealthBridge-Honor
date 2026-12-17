package dev.ohealth.watchlocal;

/** Detects four alternating lateral bursts along the first burst's dominant axis. */
final class WristTurnDetector {
    interface Report { void accept(String message); }

    private static final long MAX_BURST_MS = 700, MIN_BURST_MS = 40, COOLDOWN_MS = 1200;
    private static final float Z_TOLERANCE = 1.4f;
    private final float startThreshold, sustainThreshold;
    private final long maxGap, maxSequence, cooldown;
    private final int burstCount;
    private final long minBurst;
    private final Report report;
    private long previous, sequenceAt, burstAt, lastBurstEnd, blockedUntil, longestGap;
    private int completed, axis, firstSign;
    private boolean inBurst, waitForRelease;
    private float peak, weakest;
    float recognizedStrength;
    long recognizedTiming;

    WristTurnDetector(float threshold, long maxGap, Report report) {
        this(threshold, maxGap, report, false);
    }

    WristTurnDetector(float threshold, long maxGap, Report report, boolean singleCycle) {
        startThreshold = threshold;
        burstCount = singleCycle ? 2 : 4;
        // No dead time between cycles: the next reversing burst can already have started.
        cooldown = singleCycle ? 0 : COOLDOWN_MS;
        minBurst = singleCycle ? 32 : MIN_BURST_MS;
        sustainThreshold = threshold * .55f;
        this.maxGap = singleCycle ? Math.min(maxGap, 520) : maxGap;
        maxSequence = this.maxGap * (burstCount - 1) + 800;
        this.report = report;
    }

    boolean update(long now, float x, float y, float z, float unusedAcceleration, float unusedFaceUp) {
        long dt = previous == 0 ? 0 : now - previous;
        previous = now;
        if (dt <= 0 || dt > 200 || now < blockedUntil) {
            clear();
            waitForRelease = false;
            return false;
        }

        float lateral = Math.max(Math.abs(x), Math.abs(y));
        if (waitForRelease) {
            waitForRelease = lateral >= sustainThreshold;
            return false;
        }
        if (lateral > 25f || Math.abs(z) > lateral + Z_TOLERANCE) {
            if (inBurst && lateral > 25f) waitForRelease = true;
            clear();
            return false;
        }

        if (sequenceAt == 0) {
            if (lateral >= startThreshold) {
                axis = Math.abs(x) >= Math.abs(y) ? 0 : 1;
                firstSign = (axis == 0 ? x : y) >= 0 ? 1 : -1;
                sequenceAt = now;
                weakest = Float.POSITIVE_INFINITY;
                startBurst(now, lateral);
            }
            return false;
        }
        if (now - sequenceAt > maxSequence || (!inBurst && now - lastBurstEnd > maxGap)) {
            clear();
            report("gap timeout");
            return false;
        }

        float raw = axis == 0 ? x : y;
        float signed = raw * (completed % 2 == 0 ? firstSign : -firstSign);
        if (inBurst && signed >= sustainThreshold) {
            if (now - burstAt > MAX_BURST_MS) {
                clear();
                waitForRelease = true;
                report("burst overrun");
            } else {
                peak = Math.max(peak, signed);
            }
            return false;
        }

        if (inBurst) {
            inBurst = false;
            long duration = now - burstAt;
            if (duration < minBurst) {
                if (completed == 0) clear();
                return false;
            }
            if (duration > MAX_BURST_MS) {
                clear();
                report("burst overrun");
                return false;
            }
            weakest = Math.min(weakest, peak);
            lastBurstEnd = now;
            signed = -signed;
            if (++completed == burstCount) {
                recognizedStrength = weakest;
                recognizedTiming = Math.max(longestGap, (now - sequenceAt - 798) / (burstCount - 1));
                clear();
                blockedUntil = now + cooldown;
                if (burstCount == 2 && signed >= startThreshold) {
                    // The third burst is in the same direction as the first.
                    sequenceAt = now;
                    weakest = Float.POSITIVE_INFINITY;
                    startBurst(now, signed);
                }
                return true;
            }
        }

        if (signed >= startThreshold) {
            longestGap = Math.max(longestGap, now - lastBurstEnd);
            startBurst(now, signed);
        } else if (signed <= -startThreshold) {
            clear();
            report("wrong dir");
        }
        return false;
    }

    private void startBurst(long now, float strength) {
        inBurst = true;
        burstAt = now;
        peak = strength;
    }

    void discardSequence() {
        clear();
        waitForRelease = false;
    }

    private void clear() {
        sequenceAt = 0;
        completed = 0;
        longestGap = 0;
        inBurst = false;
    }

    private void report(String message) {
        if (report != null) report.accept(message);
    }
}
