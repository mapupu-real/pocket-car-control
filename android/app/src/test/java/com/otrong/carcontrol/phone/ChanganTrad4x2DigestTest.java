package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public final class ChanganTrad4x2DigestTest {
    private static final String LOCK_DIGEST =
            "000003c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494103";
    private static final String UNLOCK_DIGEST =
            "000000003c004200c300c30087fe0c030c630c630c030c030c0307fe00000000:2050889036341000";
    private static final String CLIMATE_DIGEST =
            "0000000007e004300c300c6004c007fc7e66426243c26146226c1e3800000000:0816321714cc5100";
    private static final String FIND_DIGEST =
            "0000000000001e6072c0c200823882fc828f828dc2cf627c3e18040000000000:0016d49195d51100";

    private static BrandPack loadChanganPack() throws Exception {
        Path dir = List.of("../../brand-packs", "../brand-packs", "brand-packs").stream()
                .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();
        return BrandPackStore.verified(Files.readAllBytes(dir.resolve("changan-v2.brandpack")));
    }

    @Test public void matchesAllFourChanganTrad4x2IconDigestsExactly() {
        WidgetIcons.Match lock = WidgetIcons.matchChanganTrad4x2Digest16(LOCK_DIGEST);
        assertNotNull(lock);
        assertEquals(CarAction.LOCK, lock.action());
        assertEquals(ControlDirection.LOCK, lock.direction());

        WidgetIcons.Match unlock = WidgetIcons.matchChanganTrad4x2Digest16(UNLOCK_DIGEST);
        assertNotNull(unlock);
        assertEquals(CarAction.UNLOCK, unlock.action());
        assertNull(unlock.direction());

        WidgetIcons.Match climate = WidgetIcons.matchChanganTrad4x2Digest16(CLIMATE_DIGEST);
        assertNotNull(climate);
        assertEquals(CarAction.CLIMATE_TOGGLE, climate.action());

        WidgetIcons.Match find = WidgetIcons.matchChanganTrad4x2Digest16(FIND_DIGEST);
        assertNotNull(find);
        assertEquals(CarAction.FIND, find.action());
    }

    @Test public void acceptsMinorPerturbationAndRejectsUnknownOrMalformedDigests() {
        // Flip 2 bits in alpha and 2 bits in dHash
        String perturbedLock = "000303c007e00c3008100ff03ffc2004218421842004200420043ffc0ff00000:0c12234149494100";
        WidgetIcons.Match match = WidgetIcons.matchChanganTrad4x2Digest16(perturbedLock);
        assertNotNull(match);
        assertEquals(CarAction.LOCK, match.action());

        // Reject unrelated / blank / malformed digests
        String blank = "0".repeat(64) + ":" + "0".repeat(16);
        assertNull(WidgetIcons.matchChanganTrad4x2Digest16(blank));
        assertNull(WidgetIcons.matchChanganTrad4x2Digest16(""));
        assertNull(WidgetIcons.matchChanganTrad4x2Digest16(null));
        assertNull(WidgetIcons.matchChanganTrad4x2Digest16("not-a-digest"));
        assertNull(WidgetIcons.matchChanganTrad4x2Digest16("z".repeat(64) + ":" + "0".repeat(16)));
    }

    @Test public void pureFuelSnapshotNeverMisreadsHiddenBatteryBarOrHybridContainer() throws Exception {
        BrandPack pack = loadChanganPack();
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        long now = Instant.parse("2026-12-23T08:45:00Z").toEpochMilli(); // 2026-12-23 16:45 +08:00
        long expected1643 = Instant.parse("2026-12-23T08:43:00Z").toEpochMilli();

        // Mirrors real com.changan.uni 3.1.0 pure-fuel snapshot (pcc-snapshot-com.changan.uni-20261223-194033):
        // - tv_car_name = "我的爱车", tv_remaining_distance = "280\u00a0" (NBSP/whitespace hardened)
        // - pb_power_percent (vis: G, val: 50/100) and tv_power_percent (vis: G, "--") are hidden
        // - layout_distance2 (vis: G) is hidden even though its children hold "-- km"
        var texts = new HashMap<String, String>();
        texts.put("tv_car_name", "我的爱车");
        texts.put("tv_remaining_distance", "280\u00a0");
        texts.put("tv_update", "更新于2026.12.23 16:43");
        // Simulate caller hiding layout_distance2 / tv_power_percent (WidgetTree.named stops at GONE ancestor)
        var visible = Set.of("layout_content", "pb_fuel_percent");

        VehicleStatus status = pack.read(
                k -> texts.getOrDefault(k, ""),
                visible::contains,
                // Even if a progress lookup were asked for pb_power_percent, it must NOT be used while hidden
                bars -> bars.contains("pb_power_percent") ? 50 : null,
                now, shanghai, true);

        assertEquals(Integer.valueOf(280), status.totalKm());
        assertNull(status.electricKm());
        assertNull(status.fuelKm());
        assertNull("Hidden pb_power_percent=50 must not leak as electricPercent", status.electricPercent());
        assertEquals(expected1643, status.updatedAt());

        // Also verify trailing-space bare digits work without pb_fuel_percent
        texts.put("tv_remaining_distance", "280 ");
        VehicleStatus evFallback = pack.read(
                k -> texts.getOrDefault(k, ""),
                Set.of("layout_content")::contains,
                bars -> bars.contains("pb_power_percent") ? 50 : null,
                now, shanghai, true);
        assertEquals(Integer.valueOf(280), evFallback.electricKm());
        assertNull("Hidden pb_power_percent=50 must not leak", evFallback.electricPercent());
    }
}
