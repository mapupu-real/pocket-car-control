package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import com.otrong.carcontrol.phone.GalaxyKeyAcl.GattState;
import com.otrong.carcontrol.phone.GalaxyProximity.AddressDecision;
import com.otrong.carcontrol.phone.GalaxyProximity.Binding;
import com.otrong.carcontrol.phone.GalaxyProximity.SignatureState;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class GeelyStarwishRotatingMacTest {
    private static final String MAC_A = "AA:BB:CC:11:22:01";
    private static final String MAC_B = "7E:AE:C8:5F:AB:1A";
    private static final String MAC_C = "5C:31:92:10:44:8B";
    private static final String WATCH_MAC = "C2:A0:18:AF:24:3B";
    private static final Binding SELECTED = new Binding(77, "15900:1700000000:starwish-hash", MAC_A);

    @Test
    public void miuiKeyServiceAndBridgeUseRealOfficialComponentsActionsAndNonEmptyCarId() {
        assertEquals("com.ecarx.blekey.thirdadapter.service.MiuiService", GalaxyKeyBridge.MIUI_SERVICE_CLASS);
        assertEquals("com.geely.snc.digitalkey.base.service.DigitalKeyBgService", GalaxyKeyBridge.DK_BG_SERVICE_CLASS);
        assertEquals("com.zeekr.snc.service.action.DK_START", GalaxyKeyBridge.ACTION_DK_START);
        assertEquals("com.geely.geometry.miuiservice.action",
                GalaxyKeyBridge.primaryMiuiActionForPackage(BrandConfig.GALAXY.packageName));
        assertEquals("com.geely.consumer.miuiservice.action",
                GalaxyKeyBridge.primaryMiuiActionForPackage(BrandConfig.GEELY.packageName));

        assertEquals("Geely_Auto", MiuiKeyService.resolveCarId("  Geely_Auto  ", null));
        assertEquals(MiuiKeyService.DEFAULT_CAR_ID, MiuiKeyService.resolveCarId("", null));
        assertEquals(MiuiKeyService.DEFAULT_CAR_ID, MiuiKeyService.resolveCarId(null, null));
        assertFalse(MiuiKeyService.resolveCarId(null, null).isEmpty());
    }

    @Test
    public void starwishDualSpellingMatchesAcrossReconnectDiscoveryAndFiltersWeakNeighborBeacons() {
        assertTrue(GalaxyKeyPeer.isGenericGeelyAutoName("Geely_Auto"));
        assertTrue(GalaxyKeyPeer.isGenericGeelyAutoName("GeelyAuto"));
        assertTrue(GalaxyKeyPeer.isGenericGeelyAutoName(" geely_auto "));
        assertFalse(GalaxyKeyPeer.isGenericGeelyAutoName("GeelyVehicle866"));
        assertTrue(GalaxyKeyPeer.hasRotatableGalaxyName("Geely_Auto"));
        assertTrue(GalaxyKeyPeer.hasRotatableGalaxyName("GeelyAuto"));
        assertTrue(GalaxyKeyPeer.hasRotatableGalaxyName("GeelyVehicle866"));

        assertTrue(KeyReconnectDiscovery.matchesName("GeelyAuto", "Geely_Auto"));
        assertTrue(KeyReconnectDiscovery.matchesName("Geely_Auto", "GeelyAuto"));
        assertFalse(KeyReconnectDiscovery.matchesName("Geely_Auto", "GeelyAuto accessory"));

        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnGenericAutoBeacon(false, false, -86, 0L, 10_000L));
        assertTrue(GalaxyKeyWakePolicy.shouldWakeOnGenericAutoBeacon(false, false, -85, 0L, 10_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnGenericAutoBeacon(false, false, -72, 8_000L, 10_000L));
        assertTrue(GalaxyKeyWakePolicy.shouldWakeOnGenericAutoBeacon(false, false, -72, 5_000L, 10_000L));

        KeyReconnectDiscovery discovery = new KeyReconnectDiscovery();
        // Far-field neighbor Starwish (-88 dBm) must never enter candidate tracking
        assertFalse(discovery.observeGenericAuto(MAC_C, -88, 1_000L, 1_000L));
        assertFalse(discovery.tracksAddress(MAC_C, 1_000L));

        // Own Starwish approaching at >= -85 dBm confirms candidate after 1,000ms
        assertFalse(discovery.observeGenericAuto(MAC_B, -82, 2_000L, 2_000L));
        assertTrue(discovery.tracksAddress(MAC_B, 2_200L));
        assertTrue(discovery.observeGenericAuto(MAC_B, -74, 3_050L, 3_050L));
        assertEquals(MAC_B, discovery.candidate(3_050L));
    }

    @Test
    public void starwishOfficialWakeDefaultsToTrueForUpgradedAndNewBindingsWhileRespectingExplicitUserOptOut() {
        Map<String, Object> store = new HashMap<>();
        SharedPreferences prefs = mapPreferences(store);

        // 1. Existing Starwish user upgrading from older version (where bind() wrote sharedWakeOfficial=false without userSet)
        store.put("galaxyProximity.sharedWakeOfficial", false);
        assertTrue(GalaxyProximity.resolveOfficialWakeEnabled(prefs, "Geely_Auto"));
        assertTrue(GalaxyProximity.resolveOfficialWakeEnabled(prefs, "GeelyAuto"));

        // 2. Non-Starwish vehicle with sharedWakeOfficial=false remains false unless user turned it on
        assertFalse(GalaxyProximity.resolveOfficialWakeEnabled(prefs, "GeelyVehicle464"));

        // 3. Explicit user toggle OFF on Starwish is strictly honored
        store.put(GalaxyProximity.WAKE_OFFICIAL_USER_SET, true);
        store.put("galaxyProximity.sharedWakeOfficial", false);
        assertFalse(GalaxyProximity.resolveOfficialWakeEnabled(prefs, "Geely_Auto"));

        store.put("galaxyProximity.sharedWakeOfficial", true);
        assertTrue(GalaxyProximity.resolveOfficialWakeEnabled(prefs, "Geely_Auto"));
    }

    @Test
    public void galaxyStarwishAutoConfirmsRotatedMacViaGattDeltaOrNearBeaconWithoutNotificationAccess() {
        GalaxyKeyPeer band = new GalaxyKeyPeer(WATCH_MAC, "OPPO Band 243B", true);
        GalaxyKeyPeer rotatedGatt = new GalaxyKeyPeer(MAC_B, "GeelyAuto", true);
        CarKeyConnections snapshot = new CarKeyConnections(CarKeyConnections.State.READY, List.of(band, rotatedGatt));
        GalaxyKeyAddresses confirmed = new GalaxyKeyAddresses(MAC_A, "");
        Set<String> baseline = Set.of(WATCH_MAC);

        // 1. Widget-only mode (officialKeyReady=false) + GATT connection delta (advertising already stopped)
        AddressDecision deltaTick1 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, "Geely_Auto",
                1_000L, "", addr -> false, false, false, () -> false, addr -> false,
                null, -1L, true, baseline);
        assertNull(deltaTick1.activatedPeer());
        assertEquals("正在复核同车新蓝牙地址连接", deltaTick1.check().detail());
        assertNotNull(deltaTick1.nextObservation());

        AddressDecision deltaTick2 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, "Geely_Auto",
                2_000L, "", addr -> false, false, false, () -> false, addr -> false,
                deltaTick1.nextObservation(), deltaTick1.nextWaitSince(), true, baseline);
        assertEquals(rotatedGatt, deltaTick2.activatedPeer());
        assertTrue(deltaTick2.independentlyReviewed());
        assertEquals("已按同车蓝牙连接更新地址", deltaTick2.check().detail());
        assertEquals(GattState.PRESENT, deltaTick2.check().boundLink());

        // 2. Unbonded rotated MAC connected in OS GATT with empty cached name, promoted by recent near-field Geely_Auto beacon
        GalaxyKeyPeer unnamedLe = new GalaxyKeyPeer(MAC_B, "", true);
        CarKeyConnections unnamedSnapshot = new CarKeyConnections(
                CarKeyConnections.State.READY, List.of(band, unnamedLe));
        AddressDecision beaconTick1 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, unnamedSnapshot, confirmed, "Geely_Auto",
                5_000L, MAC_B, addr -> false, false, false, () -> false, addr -> false,
                null, -1L, false, null);
        assertNull(beaconTick1.activatedPeer());
        assertNotNull(beaconTick1.nextObservation());

        AddressDecision beaconTick2 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, unnamedSnapshot, confirmed, "Geely_Auto",
                6_000L, MAC_B, addr -> false, false, false, () -> false, addr -> false,
                beaconTick1.nextObservation(), beaconTick1.nextWaitSince(), false, null);
        assertEquals(new GalaxyKeyPeer(MAC_B, "Geely_Auto", true), beaconTick2.activatedPeer());
        assertTrue(beaconTick2.independentlyReviewed());
        assertEquals(GattState.PRESENT, beaconTick2.check().boundLink());

        // 3. Official notification ready + unnamed newly-connected GATT delta peer (Panda / uncached GATT name)
        AddressDecision notifDelta1 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, unnamedSnapshot, confirmed, "Geely_Auto",
                8_000L, "", addr -> false, true, false, () -> false, addr -> false,
                null, -1L, false, baseline);
        assertNotNull(notifDelta1.nextObservation());
        AddressDecision notifDelta2 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, unnamedSnapshot, confirmed, "Geely_Auto",
                9_000L, "", addr -> false, true, false, () -> false, addr -> false,
                notifDelta1.nextObservation(), notifDelta1.nextWaitSince(), false, baseline);
        assertEquals(new GalaxyKeyPeer(MAC_B, "Geely_Auto", true), notifDelta2.activatedPeer());
        assertTrue(notifDelta2.independentlyReviewed());
    }

    @Test
    public void enginePreservesConfirmedDepartureAcrossAutomaticMacRotationAndUnlocksOnNearReturn() {
        GalaxyUnlockProfiles.Choice plan = GalaxyUnlockProfiles.fallback(-72);
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        long now = 1_000L;
        engine.syncSettings(1, now);
        engine.syncUnlockSelection(1);
        engine.setAclConnected(true, now);

        // 1. Confirm departure on MAC_A and disconnect
        for (int i = 0; i < 22; i++) {
            now += 500L;
            CarTransport.Sample sample = new CarTransport.Sample(MAC_A, -90, now, now, "CONNECTION");
            assertTrue(engine.recordSample(sample, true, true, true, () -> plan));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        engine.setAclConnected(false, now);
        engine.resetRangingAfterDisconnect(now);

        // 2. Owner returns 90s later; Starwish rotated from MAC_A to MAC_B and selectRangingTarget calls 3-arg reset
        now += 90_000L;
        engine.resetRangingForAddressChange(2, now, MAC_B);
        engine.setAclConnected(true, now);

        // 3. Connected RSSI samples on MAC_B in near-field (-66 dBm) must produce RECONNECTED_RETURN UNLOCK proposal
        GalaxyProximityPolicy.Proposal proposal = null;
        for (int i = 0; i < 5; i++) {
            now += 500L;
            CarTransport.Sample sample = new CarTransport.Sample(MAC_B, -66, now, now, "CONNECTION");
            assertTrue(engine.recordSample(sample, true, true, true, () -> plan));
            engine.offerLateConnectionUnlock(sample, plan, () -> true);
            proposal = engine.nextProposal(now);
            if (proposal != null) break;
        }
        assertNotNull(proposal);
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
        assertTrue(proposal.reconnectedReturn());
    }

    @Test
    public void genericKeySupportsStarwishDualSpellingHardwareFiltersAndVerifiedGattAddressPromotion() {
        GenericKeyProfile starwish = new GenericKeyProfile(
                MAC_A, "GeelyAuto", GenericKeyProfile.MatchMode.EXACT_NAME,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");
        assertTrue(starwish.isValid());
        assertTrue(starwish.isGenericGeelyAutoRule());
        assertTrue(starwish.matchesName("Geely_Auto"));
        assertTrue(starwish.matchesName("geelyauto"));
        assertTrue(starwish.matchesAdvertisement(MAC_B, "Geely_Auto"));
        assertFalse(starwish.matchesAdvertisement(MAC_B, "GeelyVehicle888"));

        // Screen-off hardware filters must include bound MAC + BOTH GeelyAuto and Geely_Auto
        List<GenericKeyBroadcastParser.FilterSpec> specs =
                GenericKeyBroadcastParser.buildFilterSpecs(starwish, false);
        assertEquals(3, specs.size());
        assertTrue(specs.stream().anyMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.DEVICE_ADDRESS && MAC_A.equals(s.value())));
        assertTrue(specs.stream().anyMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.DEVICE_NAME && "GeelyAuto".equals(s.value())));
        assertTrue(specs.stream().anyMatch(
                s -> s.kind() == GenericKeyBroadcastParser.FilterKind.DEVICE_NAME && "Geely_Auto".equals(s.value())));

        // Unique connected rotated Geely_Auto / GeelyAuto LE GATT peer is discovered & promoted to primary MAC
        CarKeyConnections singleRotated = new CarKeyConnections(CarKeyConnections.State.READY, List.of(
                new GalaxyKeyPeer(WATCH_MAC, "Xiaomi Watch S5", true),
                new GalaxyKeyPeer(MAC_B, "Geely_Auto", true)));
        assertEquals(MAC_B, GenericKeyAutomation.selectUniqueConnectedMatchingPeer(
                starwish, singleRotated, addr -> false));

        GenericKeyProfile promoted = starwish.withVerifiedConnectedAddress(MAC_B);
        assertEquals(MAC_B, promoted.activeScanAddress());
        assertEquals(List.of(MAC_B, MAC_A), promoted.knownKeyAddresses());

        // Ambiguous dual connected GeelyAuto peers must be rejected
        CarKeyConnections ambiguous = new CarKeyConnections(CarKeyConnections.State.READY, List.of(
                new GalaxyKeyPeer(MAC_B, "GeelyAuto", true),
                new GalaxyKeyPeer(MAC_C, "Geely_Auto", true)));
        assertEquals("", GenericKeyAutomation.selectUniqueConnectedMatchingPeer(
                starwish, ambiguous, addr -> false));

        // Unique-named non-Starwish profile also promotes latest broadcast RPA MAC to activeScanAddress
        GenericKeyProfile namedRpa = new GenericKeyProfile(
                MAC_A, "Xiaomi_Car_01", GenericKeyProfile.MatchMode.EXACT_NAME,
                "", GenericKeyProfile.NO_MANUFACTURER_ID, "", "", "");
        assertFalse(namedRpa.isGenericGeelyAutoRule());
        GenericKeyProfile learnedRpa = namedRpa.withLearnedObservation(MAC_B, "", -1);
        assertEquals(MAC_B, learnedRpa.activeScanAddress());
        assertEquals(List.of(MAC_B, MAC_A), learnedRpa.knownKeyAddresses());
    }

    private static SharedPreferences mapPreferences(Map<String, Object> data) {
        return (SharedPreferences) Proxy.newProxyInstance(
                GeelyStarwishRotatingMacTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "contains" -> data.containsKey(args[0]);
                    case "getBoolean" -> data.get(args[0]) instanceof Boolean b ? b : args[1];
                    case "getString" -> data.get(args[0]) instanceof String s ? s : args[1];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test public void isSameVehicleNameSupportsGeelyAutoCrossSpellingWithoutWeakeningVinMatching() {
        var gattAuto = new GalaxyKeyPeer("11:22:33:44:55:66", "GeelyAuto", true);
        var bleAuto = new GalaxyKeyPeer("11:22:33:44:55:66", "Geely_Auto", true);
        var classicAuto = new GalaxyKeyPeer("11:22:33:44:55:66", "GeelyAuto", false);
        var galaxy464 = new GalaxyKeyPeer("11:22:33:44:55:66", "GeelyVehicle464", true);
        var galaxy999 = new GalaxyKeyPeer("11:22:33:44:55:66", "GeelyVehicle999", true);

        assertTrue(GalaxyProximity.isSameVehicleName("Geely_Auto", gattAuto));
        assertTrue(GalaxyProximity.isSameVehicleName("GeelyAuto", bleAuto));
        assertTrue(GalaxyProximity.isSameVehicleName("GeelyVehicle464", galaxy464));

        assertFalse(GalaxyProximity.isSameVehicleName("Geely_Auto", classicAuto));
        assertFalse(GalaxyProximity.isSameVehicleName("GeelyVehicle464", galaxy999));
        assertFalse(GalaxyProximity.isSameVehicleName("GeelyVehicle464", bleAuto));
    }
}
