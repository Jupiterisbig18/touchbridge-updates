package com.touchbridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public final class DiagLogTest {
    @Test
    public void redactMacsRemovesBluetoothAddresses() {
        String input = "controller RMX2202 (AA:BB:CC:DD:EE:FF) connected, lower aa:bb:cc:dd:ee:ff";
        String output = DiagLog.redactMacs(input);
        assertFalse(output.contains("AA:BB:CC:DD:EE:FF"));
        assertFalse(output.contains("aa:bb:cc:dd:ee:ff"));
        assertEquals("controller RMX2202 ([BT-MAC]) connected, lower [BT-MAC]", output);
    }

    @Test
    public void chunkTextRespectsByteLimit() {
        String longText = "a".repeat(6000);
        java.util.List<String> chunks = DiagLog.chunkText(longText, 2500);
        org.junit.Assert.assertEquals(3, chunks.size());
        for (String chunk : chunks) {
            org.junit.Assert.assertTrue(
                    chunk.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 2500);
        }
        org.junit.Assert.assertEquals(longText, String.join("", chunks));
    }

    @Test
    public void chunkTextShortTextIsOneChunk() {
        org.junit.Assert.assertEquals(1, DiagLog.chunkText("hello", 2500).size());
    }

    @Test
    public void redactMacsLeavesOtherTextAlone() {
        assertEquals("12:34:56 not a mac", DiagLog.redactMacs("12:34:56 not a mac"));
        assertEquals("", DiagLog.redactMacs(null));
    }
}
