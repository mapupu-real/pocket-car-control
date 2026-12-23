package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class DemoVehicleSimulatorTest {

    @Test
    public void inlineDemoAutomaticallyYieldsWheneverRealWidgetCardIsBound() {
        assertTrue(DemoVehicleSimulator.shouldShowInlineOnHome(true, false));
        assertFalse(DemoVehicleSimulator.shouldShowInlineOnHome(false, false));
        assertFalse(DemoVehicleSimulator.shouldShowInlineOnHome(true, true));
    }

    @Test
    public void presetsCompileExpectedCockpitToneEnergyBarsAndTiles() {
        DemoVehicleSimulator sim = new DemoVehicleSimulator();

        // 1. Default PARKED_FULL preset
        PhoneCockpitCard.Model parked = sim.compileCockpitModel(
                BrandConfig.ZEEKR, "极氪 001", WearDialConfig.Snapshot.DEFAULT);
        assertEquals("468", parked.heroNumber());
        assertEquals("km", parked.heroUnit());
        assertEquals(PhoneCockpitCard.StatusTone.NORMAL, parked.statusTone());
        assertTrue(parked.armed());
        assertFalse(parked.tiles().isEmpty());

        // 2. FAST_CHARGING preset triggers CHARGING tone and simulated refresh increments SOC
        sim.applyPreset(DemoVehicleSimulator.Preset.FAST_CHARGING, 1_700_000_000_000L);
        PhoneCockpitCard.Model charging = sim.compileCockpitModel(
                BrandConfig.ZEEKR, "极氪 001", WearDialConfig.Snapshot.DEFAULT);
        assertEquals(PhoneCockpitCard.StatusTone.CHARGING, charging.statusTone());
        assertEquals(1, charging.energyBars().size());
        assertEquals(54, charging.energyBars().get(0).percent());

        String refreshFeedback = sim.simulateRefresh(1_700_000_060_000L);
        assertTrue(refreshFeedback.contains("56%"));
        PhoneCockpitCard.Model afterRefresh = sim.compileCockpitModel(
                BrandConfig.ZEEKR, "极氪 001", WearDialConfig.Snapshot.DEFAULT);
        assertEquals(56, afterRefresh.energyBars().get(0).percent());

        // 3. HYBRID_DUAL preset compiles dual electric + fuel energy bars and combined range
        sim.applyPreset(DemoVehicleSimulator.Preset.HYBRID_DUAL, 1_700_000_120_000L);
        PhoneCockpitCard.Model hybrid = sim.compileCockpitModel(
                BrandConfig.GALAXY, "银河 L7", WearDialConfig.Snapshot.DEFAULT);
        assertEquals("925", hybrid.heroNumber());
        assertEquals("综合续航", hybrid.heroCaption());
        assertEquals(2, hybrid.energyBars().size());

        // 4. DEPARTURE_ALERT preset triggers ALERT tone and unlocked lock tile
        sim.applyPreset(DemoVehicleSimulator.Preset.DEPARTURE_ALERT, 1_700_000_180_000L);
        PhoneCockpitCard.Model alert = sim.compileCockpitModel(
                BrandConfig.GALAXY, "银河 E5", WearDialConfig.Snapshot.DEFAULT);
        assertEquals(PhoneCockpitCard.StatusTone.ALERT, alert.statusTone());
        PhoneCockpitCard.TileModel lockTile = alert.tiles().stream()
                .filter(t -> t.iconAction() == CarAction.LOCK)
                .findFirst()
                .orElse(null);
        assertNotNull(lockTile);
        assertTrue(lockTile.unlockedIcon());
        assertTrue(lockTile.active());
    }

    @Test
    public void simulatedTileTapsToggleStateAcrossStandardAndLynkBrandsWithoutRealSideEffects() {
        DemoVehicleSimulator sim = new DemoVehicleSimulator();
        assertTrue(sim.isLocked());
        assertFalse(sim.isClimateOn());

        String unlockNote = sim.simulateTileTap(BrandConfig.GALAXY, CarAction.LOCK, 1_700_000_200_000L);
        assertFalse(sim.isLocked());
        assertTrue(unlockNote.contains("未发送任何实车指令"));

        sim.simulateTileTap(BrandConfig.GALAXY, CarAction.CLIMATE, 1_700_000_210_000L);
        assertTrue(sim.isClimateOn());

        // Lynk & Co slot mapping (LYNK_UNLOCK = lock, LYNK_WINDOW = window vent)
        PhoneCockpitCard.Model lynkModel = sim.compileCockpitModel(
                BrandConfig.LYNKCO, "领克 08", WearDialConfig.Snapshot.DEFAULT);
        assertEquals(4, lynkModel.tiles().size());
        sim.simulateTileTap(BrandConfig.LYNKCO, CarAction.LYNK_UNLOCK, 1_700_000_220_000L);
        assertTrue(sim.isLocked());
        sim.simulateTileTap(BrandConfig.LYNKCO, CarAction.LYNK_WINDOW, 1_700_000_230_000L);
        assertTrue(sim.isWindowVented());
    }
}
