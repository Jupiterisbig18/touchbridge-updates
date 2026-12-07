package com.touchbridge;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DtmfDetectorTest {
    @Test
    public void detectsRescueSequence() {
        String sequence = "*#2580#";
        short[] audio = synthesize(sequence, 0.28);
        DtmfDetector detector = new DtmfDetector();
        StringBuilder detected = new StringBuilder();
        for (int offset = 0; offset + DtmfDetector.BLOCK_SIZE <= audio.length; offset += DtmfDetector.BLOCK_SIZE) {
            short[] block = new short[DtmfDetector.BLOCK_SIZE];
            System.arraycopy(audio, offset, block, 0, block.length);
            detected.append(detector.process(block, block.length));
        }
        assertEquals(sequence, detected.toString());
    }

    @Test
    public void detectsRepeatedDigits() {
        String sequence = "*#1122#";
        short[] audio = synthesize(sequence, 0.28);
        DtmfDetector detector = new DtmfDetector();
        StringBuilder detected = new StringBuilder();
        for (int offset = 0; offset + DtmfDetector.BLOCK_SIZE <= audio.length; offset += DtmfDetector.BLOCK_SIZE) {
            short[] block = new short[DtmfDetector.BLOCK_SIZE];
            System.arraycopy(audio, offset, block, 0, block.length);
            detected.append(detector.process(block, block.length));
        }
        assertEquals(sequence, detected.toString());
    }

    @Test
    public void ignoresLowLevelNoise() {
        short[] audio = new short[DtmfDetector.BLOCK_SIZE * 20];
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < audio.length; i++) {
            audio[i] = (short) (random.nextGaussian() * 180);
        }
        DtmfDetector detector = new DtmfDetector();
        StringBuilder detected = new StringBuilder();
        for (int offset = 0; offset + DtmfDetector.BLOCK_SIZE <= audio.length; offset += DtmfDetector.BLOCK_SIZE) {
            short[] block = new short[DtmfDetector.BLOCK_SIZE];
            System.arraycopy(audio, offset, block, 0, block.length);
            detected.append(detector.process(block, block.length));
        }
        assertEquals("", detected.toString());
    }

    private static short[] synthesize(String digits, double amplitude) {
        int leadSilence = (int) (DtmfDetector.SAMPLE_RATE * 0.20);
        int toneSamples = (int) (DtmfDetector.SAMPLE_RATE * 0.18);
        int gapSamples = (int) (DtmfDetector.SAMPLE_RATE * 0.20);
        int total = leadSilence + digits.length() * (toneSamples + gapSamples) + DtmfDetector.BLOCK_SIZE;
        short[] out = new short[total];
        int cursor = leadSilence;
        for (int d = 0; d < digits.length(); d++) {
            double[] f = DtmfTone.frequencies(digits.charAt(d));
            if (f == null) {
                cursor += toneSamples + gapSamples;
                continue;
            }
            for (int i = 0; i < toneSamples; i++) {
                double t = i / (double) DtmfDetector.SAMPLE_RATE;
                double fade = 1.0;
                int fadeSamples = 80;
                if (i < fadeSamples) {
                    fade = i / (double) fadeSamples;
                } else if (i > toneSamples - fadeSamples) {
                    fade = Math.max(0.0, (toneSamples - i) / (double) fadeSamples);
                }
                double value = amplitude * fade
                        * (Math.sin(2.0 * Math.PI * f[0] * t) + Math.sin(2.0 * Math.PI * f[1] * t));
                value = Math.max(-1.0, Math.min(1.0, value));
                out[cursor + i] = (short) (value * 32767.0);
            }
            cursor += toneSamples + gapSamples;
        }
        return out;
    }
}
