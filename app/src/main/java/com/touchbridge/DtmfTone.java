package com.touchbridge;

public final class DtmfTone {
    private static final double[] ROW = {697.0, 770.0, 852.0, 941.0};
    private static final double[] COL = {1209.0, 1336.0, 1477.0};

    private DtmfTone() {
    }

    /**
     * @return the low and high frequencies for a DTMF digit, or null.
     */
    public static double[] frequencies(char digit) {
        int row;
        int col;
        switch (digit) {
            case '1': row = 0; col = 0; break;
            case '2': row = 0; col = 1; break;
            case '3': row = 0; col = 2; break;
            case '4': row = 1; col = 0; break;
            case '5': row = 1; col = 1; break;
            case '6': row = 1; col = 2; break;
            case '7': row = 2; col = 0; break;
            case '8': row = 2; col = 1; break;
            case '9': row = 2; col = 2; break;
            case '*': row = 3; col = 0; break;
            case '0': row = 3; col = 1; break;
            case '#': row = 3; col = 2; break;
            default: return null;
        }
        return new double[]{ROW[row], COL[col]};
    }

    public static boolean isValidSequence(String sequence) {
        if (sequence == null || sequence.isEmpty()) {
            return false;
        }
        for (int i = 0; i < sequence.length(); i++) {
            if (frequencies(sequence.charAt(i)) == null) {
                return false;
            }
        }
        return true;
    }
}
