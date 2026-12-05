/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.engine;

/**
 * 1D One-Euro adaptive low-pass filter that suppresses tremor jitter at rest
 * while preserving responsiveness during rapid hand movement.
 */
public final class OneEuroFilter {
    private final double minCutoff;
    private final double beta;
    private final double dCutoff;

    private boolean initialized = false;
    private double prevRaw;
    private double prevFiltered;
    private double prevDeriv;
    private long prevTimeMs;

    public OneEuroFilter(double minCutoff, double beta, double dCutoff) {
        this.minCutoff = minCutoff;
        this.beta = beta;
        this.dCutoff = dCutoff;
    }

    public OneEuroFilter(double minCutoff, double beta) {
        this(minCutoff, beta, 1.0);
    }

    public void reset() {
        initialized = false;
        prevDeriv = 0.0;
    }

    public double filter(double value, long timestampMs) {
        if (!initialized) {
            initialized = true;
            prevRaw = value;
            prevFiltered = value;
            prevDeriv = 0.0;
            prevTimeMs = timestampMs;
            return value;
        }

        double dtSec = Math.max((timestampMs - prevTimeMs) / 1000.0, 1.0 / 240.0);
        prevTimeMs = timestampMs;

        double rawDeriv = (value - prevRaw) / dtSec;
        prevRaw = value;

        double alphaD = alpha(dCutoff, dtSec);
        prevDeriv = alphaD * rawDeriv + (1.0 - alphaD) * prevDeriv;

        double cutoff = minCutoff + beta * Math.abs(prevDeriv);
        double a = alpha(cutoff, dtSec);
        prevFiltered = a * value + (1.0 - a) * prevFiltered;
        return prevFiltered;
    }

    private static double alpha(double cutoffHz, double dtSec) {
        double tau = 1.0 / (2.0 * Math.PI * cutoffHz);
        return 1.0 / (1.0 + tau / dtSec);
    }
}

