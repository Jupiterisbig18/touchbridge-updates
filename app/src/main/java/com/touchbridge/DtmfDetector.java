package com.touchbridge;

/**
 * Small, dependency-free DTMF detector. It works on 1024-sample blocks of
 * 16-bit mono audio at 44.1 kHz and emits a digit only after the tone has been
 * stable for two blocks. The receiver uses the sequence "*#<pin>#" as a rescue
 * beacon.
 */
public final class DtmfDetector {
    public static final int SAMPLE_RATE = 44100;
    public static final int BLOCK_SIZE = 2048;

    private static final double[] ROW_FREQS = {697.0, 770.0, 852.0, 941.0};
    private static final double[] COL_FREQS = {1209.0, 1336.0, 1477.0};
    private static final char[][] DIGITS = {
            {'1', '2', '3'},
            {'4', '5', '6'},
            {'7', '8', '9'},
            {'*', '0', '#'}
    };

    private static final double MIN_RMS = 0.012;
    private static final double MIN_TONE_POWER = 0.0010;
    private static final double MIN_DOMINANCE = 1.35;

    private final double[] rowCoeffs = new double[ROW_FREQS.length];
    private final double[] colCoeffs = new double[COL_FREQS.length];

    private char stableDigit;
    private int stableCount;
    private char lastEmitted;
    private int silenceBlocks;
    private int noToneBlocks;

    public DtmfDetector() {
        for (int i = 0; i < ROW_FREQS.length; i++) {
            rowCoeffs[i] = 2.0 * Math.cos(2.0 * Math.PI * ROW_FREQS[i] / SAMPLE_RATE);
        }
        for (int i = 0; i < COL_FREQS.length; i++) {
            colCoeffs[i] = 2.0 * Math.cos(2.0 * Math.PI * COL_FREQS[i] / SAMPLE_RATE);
        }
    }

    public void reset() {
        stableDigit = 0;
        stableCount = 0;
        lastEmitted = 0;
        silenceBlocks = 0;
        noToneBlocks = 0;
    }

    /**
     * @return newly emitted digits, or an empty string. Usually one character.
     */
    public String process(short[] samples, int length) {
        if (length <= 0) {
            return "";
        }
        int n = Math.min(length, samples.length);
        double sumSquares = 0.0;
        for (int i = 0; i < n; i++) {
            double v = samples[i] / 32768.0;
            sumSquares += v * v;
        }
        double rms = Math.sqrt(sumSquares / n);
        if (rms < MIN_RMS) {
            silenceBlocks++;
            stableDigit = 0;
            stableCount = 0;
            if (silenceBlocks >= 2) {
                lastEmitted = 0;
            }
            return "";
        }
        silenceBlocks = 0;

        double[] rowPowers = new double[ROW_FREQS.length];
        double[] colPowers = new double[COL_FREQS.length];
        for (int i = 0; i < rowPowers.length; i++) {
            rowPowers[i] = goertzelPower(samples, n, rowCoeffs[i]);
        }
        for (int i = 0; i < colPowers.length; i++) {
            colPowers[i] = goertzelPower(samples, n, colCoeffs[i]);
        }

        int row = indexOfMax(rowPowers);
        int col = indexOfMax(colPowers);
        double rowPower = rowPowers[row];
        double colPower = colPowers[col];
        double rowSecond = secondMax(rowPowers, row);
        double colSecond = secondMax(colPowers, col);

        boolean tonePresent = rowPower >= MIN_TONE_POWER
                && colPower >= MIN_TONE_POWER
                && rowPower >= rowSecond * MIN_DOMINANCE
                && colPower >= colSecond * MIN_DOMINANCE;

        if (!tonePresent) {
            stableDigit = 0;
            stableCount = 0;
            if (++noToneBlocks >= 2) {
                lastEmitted = 0;
            }
            return "";
        }
        noToneBlocks = 0;

        char digit = DIGITS[row][col];
        if (digit == stableDigit) {
            stableCount++;
        } else {
            stableDigit = digit;
            stableCount = 1;
        }

        if (stableCount == 2 && digit != lastEmitted) {
            lastEmitted = digit;
            return String.valueOf(digit);
        }
        return "";
    }

    private static double goertzelPower(short[] samples, int n, double coeff) {
        double q0 = 0.0;
        double q1 = 0.0;
        double q2 = 0.0;
        for (int i = 0; i < n; i++) {
            q0 = coeff * q1 - q2 + (samples[i] / 32768.0);
            q2 = q1;
            q1 = q0;
        }
        double power = q1 * q1 + q2 * q2 - coeff * q1 * q2;
        return power / ((double) n * n);
    }

    private static int indexOfMax(double[] values) {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (values[i] > values[best]) {
                best = i;
            }
        }
        return best;
    }

    private static double secondMax(double[] values, int skip) {
        double best = 0.0;
        for (int i = 0; i < values.length; i++) {
            if (i != skip && values[i] > best) {
                best = values[i];
            }
        }
        return best;
    }
}
