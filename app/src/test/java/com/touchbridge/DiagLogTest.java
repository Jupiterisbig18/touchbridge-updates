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
    public void redactMacsLeavesOtherTextAlone() {
        assertEquals("12:34:56 not a mac", DiagLog.redactMacs("12:34:56 not a mac"));
        assertEquals("", DiagLog.redactMacs(null));
    }
}
