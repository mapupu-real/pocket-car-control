package com.otrong.carcontrol.installer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;

public class WatchAdbTest {
    @Test
    public void installsOntoAndroidAndHarmonyDualFrameworkWatchesWhileRejectingPhones() {
        assertTrue(WatchAdb.isWatch("M2501W1", ""));
        assertTrue(WatchAdb.isWatch("Xiaomi Watch 6", ""));
        assertTrue(WatchAdb.isWatch("Xiaomi Watch 2 Pro", ""));
        assertTrue(WatchAdb.isWatch("Wear OS", "feature:android.hardware.type.watch\r\n"));

        // Huawei WATCH 3 / 4 HarmonyOS 2-4 dual-framework hardware model codes & names (often omit Google watch feature)
        assertTrue(WatchAdb.isWatch("GLL-AL04", ""));
        assertTrue(WatchAdb.isWatch("GLL-AL01", ""));
        assertTrue(WatchAdb.isWatch("MDS-AL00", ""));
        assertTrue(WatchAdb.isWatch("ARC-AL00", ""));
        assertTrue(WatchAdb.isWatch("MDS-AL10", ""));
        assertTrue(WatchAdb.isWatch("LNA-AL00", ""));
        assertTrue(WatchAdb.isWatch("HUAWEI WATCH 3 Pro", ""));
        assertTrue(WatchAdb.isWatch("HUAWEI WATCH 4 Pro", ""));
        assertTrue(WatchAdb.isWatch("Unknown DualOS Watch", "nosdcard,watch", ""));

        // Phones, tablets, and unsupported models must still be strictly rejected
        assertFalse(WatchAdb.isWatch("Android phone", "feature:android.hardware.type.watch.fake\n"));
        assertFalse(WatchAdb.isWatch("ALN-AL10", "default", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI Mate 60 Pro+", "phone,nosdcard", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI WATCH GT 4", "default", ""));
        assertFalse(WatchAdb.isWatch("HUAWEI WATCH 5", "default", ""));
    }

    @Test
    public void acceptsPrivateNumericAdbEndpointsAndLegacyPort5555() throws Exception {
        assertEquals("192.168.1.24", WatchAdb.localIp(" 192.168.1.24 "));
        assertTrue(WatchAdb.localIp("[fd23::9012]").startsWith("fd23:"));
        assertEquals(38155, WatchAdb.port("38155"));
        assertEquals(WatchAdb.LEGACY_ADB_PORT, WatchAdb.port("5555"));
        assertThrows(IOException.class, () -> WatchAdb.localIp("300.168.1.24"));
        assertThrows(IOException.class, () -> WatchAdb.localIp("8.8.8.8"));
        assertThrows(IOException.class, () -> WatchAdb.localIp("watch.example.com"));
        assertThrows(IllegalArgumentException.class, () -> WatchAdb.port("65536"));
    }

    @Test
    public void readsOnlyTheExactInstalledPackageAndDistinguishesCommandErrors() throws Exception {
        assertEquals(53, WatchAdb.installedCode("package:com.otrong.carcontrol.watch.preview versionCode:72\r\n"
                + "package:com.otrong.carcontrol.watch versionCode:53\r\n"));
        assertEquals(0, WatchAdb.installedCode(""));
        assertEquals(0, WatchAdb.installedCode("package:com.otrong.carcontrol.watch.preview versionCode:72\n"
                + "package:com.garage.bandcontrol versionCode:71\n"
                + "package:com.otrong.carcontrol.phone versionCode:70\n"));
        assertThrows(IOException.class, () -> WatchAdb.installedCode("Error: command unavailable\n"));
        assertThrows(IOException.class, () -> WatchAdb.installedCode("package:com.otrong.carcontrol.watch versionCode:unknown\n"));
    }
}
