package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.GalaxyKeyAcl.GattState;
import com.otrong.carcontrol.phone.GalaxyProximity.AddressDecision;
import com.otrong.carcontrol.phone.GalaxyProximity.Binding;
import com.otrong.carcontrol.phone.GalaxyProximity.SignatureState;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class GalaxyAddressAutoConfirmTest {
    private static final String OLD_MAC = "AA:BB:CC:DD:EE:01";
    private static final String ROTATED_MAC = "64:F8:E7:55:F4:6D";
    private static final String THIRD_MAC = "64:F8:E7:55:F4:7E";
    private static final String WATCH_MAC = "11:22:33:44:55:66";
    private static final Binding SELECTED = new Binding(42, "100:200:car-hash", OLD_MAC);

    private static CarKeyConnections connected(GalaxyKeyPeer... peers) {
        return new CarKeyConnections(CarKeyConnections.State.READY, List.of(peers));
    }

    @Test
    public void officialKeyReadyAutoConfirmsUniqueRotatedGenericPeerWhenSingleSlotStopsAdvertising() {
        // Reproduces user screenshot: car rotated its BLE MAC, official Galaxy App connected ("钥匙已就绪",
        // without EXTRA_DEVICE), single BLE slot stopped advertising ("扫描暂无回调" -> advertisedNamedAddress=""),
        // and Android GATT cached generic "GeelyAuto" (while savedName is "GeelyVehicle464" or "Geely_Auto").
        GalaxyKeyPeer rotatedGeneric = new GalaxyKeyPeer(ROTATED_MAC, "GeelyAuto", true);
        GalaxyKeyPeer watch = new GalaxyKeyPeer(WATCH_MAC, "Xiaomi Watch S5", true);
        CarKeyConnections snapshot = connected(watch, rotatedGeneric);
        GalaxyKeyAddresses confirmed = new GalaxyKeyAddresses(OLD_MAC, "");

        for (String savedName : List.of("GeelyVehicle464", "Geely_Auto", "")) {
            AddressDecision first = GalaxyProximity.evaluateConnectedAddress(
                    SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, savedName,
                    1_000L, "", addr -> false, true, true, () -> false, addr -> false,
                    null, -1L);
            assertNull(first.activatedPeer());
            assertEquals("正在结合官方钥匙复核车机连接", first.check().detail());
            assertEquals(GattState.ABSENT, first.check().boundLink());
            assertTrue(first.check().checkingName());
            assertNotNull(first.nextObservation());
            assertEquals(-1L, first.nextWaitSince());

            AddressDecision second = GalaxyProximity.evaluateConnectedAddress(
                    SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, savedName,
                    2_000L, "", addr -> false, true, true, () -> false, addr -> false,
                    first.nextObservation(), first.nextWaitSince());
            assertEquals(rotatedGeneric, second.activatedPeer());
            assertTrue(second.independentlyReviewed());
            assertEquals("已结合官方钥匙就绪更新车机地址", second.check().detail());
            assertEquals(GattState.PRESENT, second.check().boundLink());
            assertNull(second.nextObservation());
            assertEquals(-1L, second.nextWaitSince());
        }
    }

    @Test
    public void sameFullVehicleNameAutoConfirmsRotatedPeerWithoutAdvertisementsOrOfficialNotification() {
        // When notification access is off and single-slot GATT connection stops advertisements,
        // exact 3-char suffix match (GeelyVehicle948) still auto-confirms after 1s stability check.
        String savedName = "GeelyVehicle948";
        GalaxyKeyPeer rotatedNamed = new GalaxyKeyPeer(ROTATED_MAC, "GEELYVEHICLE948", true);
        CarKeyConnections snapshot = connected(rotatedNamed);
        GalaxyKeyAddresses confirmed = new GalaxyKeyAddresses(OLD_MAC, "");

        AddressDecision first = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, savedName,
                5_000L, "", addr -> false, false, true, () -> false, addr -> false,
                null, -1L);
        assertNull(first.activatedPeer());
        assertEquals("正在复核同名车机的连接", first.check().detail());
        assertTrue(first.check().checkingName());
        assertNotNull(first.nextObservation());

        AddressDecision tooEarly = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, savedName,
                5_999L, "", addr -> false, false, true, () -> false, addr -> false,
                first.nextObservation(), first.nextWaitSince());
        assertNull(tooEarly.activatedPeer());
        assertEquals("正在复核同名车机的连接", tooEarly.check().detail());

        AddressDecision confirmedTick = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, savedName,
                6_000L, "", addr -> false, false, true, () -> false, addr -> false,
                tooEarly.nextObservation(), tooEarly.nextWaitSince());
        assertEquals(rotatedNamed, confirmedTick.activatedPeer());
        assertFalse(confirmedTick.independentlyReviewed());
        assertEquals("已按同名车机更新地址", confirmedTick.check().detail());
        assertEquals(GattState.PRESENT, confirmedTick.check().boundLink());
    }

    @Test
    public void previouslyConfirmedAddressRestoresImmediatelyWithoutBeaconOrNotification() {
        GalaxyKeyPeer previouslyConfirmed = new GalaxyKeyPeer(ROTATED_MAC, "GeelyAuto", true);
        GalaxyKeyAddresses confirmed = new GalaxyKeyAddresses(OLD_MAC, ROTATED_MAC);

        AddressDecision restored = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, connected(previouslyConfirmed), confirmed, "GeelyVehicle464",
                1_000L, "", addr -> false, false, true, () -> false, addr -> false,
                null, -1L);
        assertEquals(previouslyConfirmed, restored.activatedPeer());
        assertEquals("已切换到核实的同车地址", restored.check().detail());
        assertEquals(GattState.PRESENT, restored.check().boundLink());
    }

    @Test
    public void genericPeerWithoutOfficialReadyWaitsSafelyAndRecoversAsSoonAsOfficialReadyArrives() {
        GalaxyKeyPeer genericRotated = new GalaxyKeyPeer(ROTATED_MAC, "Geely_Auto", true);
        CarKeyConnections snapshot = connected(genericRotated);
        GalaxyKeyAddresses confirmed = new GalaxyKeyAddresses(OLD_MAC, "");

        AddressDecision waitingStart = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, "Geely_Auto",
                1_000L, "", addr -> false, false, true, () -> false, addr -> false,
                null, -1L);
        assertNull(waitingStart.activatedPeer());
        assertEquals("检测到车机地址更新，正在自动确认信号", waitingStart.check().detail());
        assertTrue(waitingStart.check().checkingName());
        assertTrue(waitingStart.check().waitingForOfficial());
        assertEquals(1_000L, waitingStart.nextWaitSince());

        AddressDecision slowFallback = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, "Geely_Auto",
                31_500L, "", addr -> false, false, true, () -> false, addr -> false,
                waitingStart.nextObservation(), waitingStart.nextWaitSince());
        assertNull(slowFallback.activatedPeer());
        assertEquals("检测到车机地址更新，信号确认较慢，可在「自动车锁方案」中核对车机", slowFallback.check().detail());
        assertEquals(1_000L, slowFallback.nextWaitSince());

        // Official Galaxy App key finishes connecting -> notification posts "钥匙已就绪"
        AddressDecision readyTick1 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, "Geely_Auto",
                32_000L, "", addr -> false, true, true, () -> false, addr -> false,
                slowFallback.nextObservation(), slowFallback.nextWaitSince());
        assertNull(readyTick1.activatedPeer());
        assertEquals("正在结合官方钥匙复核车机连接", readyTick1.check().detail());
        assertEquals(-1L, readyTick1.nextWaitSince());

        AddressDecision readyTick2 = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, snapshot, confirmed, "Geely_Auto",
                33_000L, "", addr -> false, true, true, () -> false, addr -> false,
                readyTick1.nextObservation(), readyTick1.nextWaitSince());
        assertEquals(genericRotated, readyTick2.activatedPeer());
        assertTrue(readyTick2.independentlyReviewed());
        assertEquals("已结合官方钥匙就绪更新车机地址", readyTick2.check().detail());
        assertEquals(GattState.PRESENT, readyTick2.check().boundLink());
    }

    @Test
    public void blocksMultiVehicleConflictingSuffixOldBondOnlineAndChangedWidgetSignature() {
        GalaxyKeyAddresses confirmed = new GalaxyKeyAddresses(OLD_MAC, "");
        GalaxyKeyPeer ownRotated = new GalaxyKeyPeer(ROTATED_MAC, "GeelyVehicle464", true);
        GalaxyKeyPeer otherVehicle = new GalaxyKeyPeer(THIRD_MAC, "GeelyVehicle999", true);

        // 1. Multiple Geely vehicles connected simultaneously -> blocked even if officialKeyReady is true
        AddressDecision multiple = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, connected(ownRotated, otherVehicle), confirmed, "GeelyVehicle464",
                1_000L, "", addr -> false, true, true, () -> false, addr -> false,
                null, -1L);
        assertNull(multiple.activatedPeer());
        assertEquals("检测到多个车机连接，等待唯一的本车连接", multiple.check().detail());

        // 2. Different GeelyVehicle suffix -> blocked even if officialKeyReady is true
        AddressDecision conflict = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, connected(otherVehicle), confirmed, "GeelyVehicle464",
                1_000L, "", addr -> false, true, true, () -> false, addr -> false,
                null, -1L);
        assertNull(conflict.activatedPeer());
        assertEquals("检测到不同车机，等待已绑定车辆", conflict.check().detail());

        // 3. Old address still connected on GATT_SERVER -> blocked
        AddressDecision oldOnline = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.MATCHED, connected(ownRotated), confirmed, "GeelyVehicle464",
                1_000L, "", addr -> false, true, true, () -> false, OLD_MAC::equalsIgnoreCase,
                null, -1L);
        assertNull(oldOnline.activatedPeer());
        assertEquals("原车机仍在线，等待唯一的本车连接", oldOnline.check().detail());

        // 4. Card signature LOADING preserves observation without false-claiming card change
        KeyAddressObservation obs = new KeyAddressObservation(ROTATED_MAC, 1_000L);
        AddressDecision loading = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.LOADING, connected(ownRotated), confirmed, "GeelyVehicle464",
                1_500L, "", addr -> false, true, true, () -> false, addr -> false,
                obs, -1L);
        assertNull(loading.activatedPeer());
        assertEquals("等待官方卡片同步车况后再确认车机地址", loading.check().detail());
        assertEquals(obs, loading.nextObservation());

        // 5. Card signature CHANGED blocks auto-confirm
        AddressDecision changed = GalaxyProximity.evaluateConnectedAddress(
                SELECTED, true, SignatureState.CHANGED, connected(ownRotated), confirmed, "GeelyVehicle464",
                2_500L, "", addr -> false, true, true, () -> false, addr -> false,
                obs, -1L);
        assertNull(changed.activatedPeer());
        assertEquals("车辆卡片已变化，请重新核对绑定", changed.check().detail());
    }
}
