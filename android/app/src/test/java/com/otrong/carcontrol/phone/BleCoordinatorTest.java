package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM tests for the BLE entry. Dispatch is mocked, so zero/one "click" means the number
 * of calls reaching the dispatcher; no Android widget or real vehicle control is involved.
 */
public final class BleCoordinatorTest {
    private static final String SECRET = "test-shared-secret";
    private static final long NOW = 1_766_500_000_000L;

    private static final class FakeDispatcher implements BleCommandProcessor.Dispatcher {
        final List<String> calls = new ArrayList<>();
        final List<CarAction> actions = new ArrayList<>();
        final List<ControlDirection> directions = new ArrayList<>();
        String replyState = "dispatched";
        String replyNote = "已转交银河，请核对车况";
        boolean holdCallback;
        Consumer<BleCommandProcessor.DispatchResult> held;

        @Override public void dispatch(String id, String action, CarAction carAction,
                                       ControlDirection requiredDirection, String label,
                                       Consumer<BleCommandProcessor.DispatchResult> callback) {
            calls.add(action);
            actions.add(carAction);
            directions.add(requiredDirection);
            if (holdCallback) {
                held = callback;
            } else {
                callback.accept(new BleCommandProcessor.DispatchResult(replyState, replyNote));
            }
        }
    }

    private static String payload(String id, String action, Object timestamp, String nonce, String secret) throws Exception {
        String hmac = BleProtocol.sign(secret, id, action, timestamp.toString(), nonce);
        return new JSONObject()
                .put("id", id)
                .put("action", action)
                .put("timestamp", timestamp)
                .put("nonce", nonce)
                .put("hmac", hmac)
                .toString();
    }

    private record Harness(BleReplayGuard replay, FakeDispatcher dispatcher, AtomicBoolean armed,
                           AtomicInteger testCallbacks, BleCommandProcessor processor) {
        BleCommandProcessor.Outcome handle(String json, long now) {
            List<BleCommandProcessor.Outcome> outcomes = new ArrayList<>();
            processor.handle(json, SECRET, now, outcomes::add);
            assertEquals(1, outcomes.size());
            return outcomes.get(0);
        }
    }

    private static Harness harness() {
        BleReplayGuard replay = new BleReplayGuard();
        FakeDispatcher dispatcher = new FakeDispatcher();
        AtomicBoolean armed = new AtomicBoolean(true);
        AtomicInteger tests = new AtomicInteger();
        BleCommandProcessor processor = new BleCommandProcessor(replay, dispatcher, armed::get, tests::incrementAndGet);
        return new Harness(replay, dispatcher, armed, tests, processor);
    }

    @Test public void signedRefreshIsReadOnlyAndRejectsReplay() throws Exception {
        Harness h = harness();
        String command = payload("read", "REFRESH", NOW, "fresh", SECRET);
        assertEquals("dispatched", h.handle(command, NOW).status());
        assertEquals("rejected", h.handle(command, NOW).status());
        assertTrue(h.dispatcher().calls.isEmpty());
    }

    @Test public void validTestNeverDispatches() throws Exception {
        Harness h = harness();
        BleCommandProcessor.Outcome outcome = h.handle(payload("id-test-1", "TEST", NOW, "nonce-1", SECRET), NOW);
        assertEquals("dispatched", outcome.status());
        assertEquals("TEST 已收到", outcome.reason());
        assertTrue(outcome.test());
        assertEquals(0, h.dispatcher().calls.size());
        assertEquals(1, h.testCallbacks().get());
    }

    @Test public void validClimateDispatchesExactlyOnceAndReplaysAreRejected() throws Exception {
        Harness h = harness();
        String json = payload("id-climate-1", "CLIMATE", NOW, "nonce-climate", SECRET);
        BleCommandProcessor.Outcome first = h.handle(json, NOW + 1_000);
        assertEquals("dispatched", first.status());
        assertEquals("已转交银河，请核对车况", first.reason());
        assertEquals(1, h.dispatcher().calls.size());
        assertEquals(CarAction.CLIMATE, h.dispatcher().actions.get(0));
        assertEquals(null, h.dispatcher().directions.get(0));

        BleCommandProcessor.Outcome replay = h.handle(json, NOW + 2_000);
        assertEquals("rejected", replay.status());
        assertTrue(replay.reason().contains("重复"));
        assertEquals(1, h.dispatcher().calls.size());
    }

    @Test public void tamperedPayloadOrWrongSecretNeverDispatches() throws Exception {
        Harness h = harness();
        String json = payload("id-bad-1", "FIND", NOW, "nonce-bad", SECRET);
        String tampered = json.replace("\"FIND\"", "\"CLIMATE\"");
        BleCommandProcessor.Outcome wrongAction = h.handle(tampered, NOW);
        assertEquals("rejected", wrongAction.status());
        assertEquals("签名校验失败", wrongAction.reason());

        String wrongSecret = payload("id-bad-2", "FIND", NOW, "nonce-bad-2", "other-secret");
        BleCommandProcessor.Outcome mismatch = h.handle(wrongSecret, NOW);
        assertEquals("rejected", mismatch.status());
        assertEquals("签名校验失败", mismatch.reason());

        String malformedHmac = new JSONObject()
                .put("id", "id-bad-3").put("action", "FIND").put("timestamp", NOW)
                .put("nonce", "nonce-bad-3").put("hmac", "not-hex").toString();
        assertEquals("签名校验失败", h.handle(malformedHmac, NOW).reason());
        assertEquals(0, h.dispatcher().calls.size());
    }

    @Test public void expiredAndFutureTimestampsAreRejectedWithinThirtySeconds() throws Exception {
        Harness h = harness();
        long stale = NOW - BleProtocol.MAX_CLOCK_SKEW_MS - 1;
        BleCommandProcessor.Outcome old = h.handle(payload("id-old", "CLIMATE", stale, "nonce-old", SECRET), NOW);
        assertEquals("rejected", old.status());
        assertTrue(old.reason().contains("30 秒"));

        long future = NOW + BleProtocol.MAX_CLOCK_SKEW_MS + 1;
        BleCommandProcessor.Outcome ahead = h.handle(payload("id-future", "CLIMATE", future, "nonce-future", SECRET), NOW);
        assertEquals("rejected", ahead.status());
        assertTrue(ahead.reason().contains("30 秒"));

        // Exactly 30 seconds away is still inside the window, and seconds are normalized to ms.
        long boundarySeconds = (NOW - BleProtocol.MAX_CLOCK_SKEW_MS) / 1000L;
        String secondsPayload = payload("id-boundary", "CLIMATE", boundarySeconds, "nonce-boundary", SECRET);
        assertEquals(boundarySeconds, new JSONObject(secondsPayload).getLong("timestamp"));
        BleCommandProcessor.Outcome edge = h.handle(secondsPayload, NOW);
        assertEquals("dispatched", edge.status());
        assertEquals(1, h.dispatcher().calls.size());
    }

    @Test public void sameIdOrSameNonceReplayIsRejectedEvenAfterRestore() throws Exception {
        Harness h = harness();
        assertEquals("dispatched",
                h.handle(payload("id-replay", "FIND", NOW, "nonce-replay", SECRET), NOW).status());
        assertEquals("rejected",
                h.handle(payload("id-replay", "FIND", NOW + 1, "nonce-new", SECRET), NOW + 1).status());
        assertEquals("rejected",
                h.handle(payload("id-new", "FIND", NOW + 1, "nonce-replay", SECRET), NOW + 1).status());
        assertEquals(1, h.dispatcher().calls.size());

        // A service restart restores the cache and keeps rejecting the same nonce/id.
        BleReplayGuard restoredReplay = new BleReplayGuard();
        restoredReplay.restore(h.replay().serialize(NOW + 2), NOW + 2);
        FakeDispatcher dispatcher = new FakeDispatcher();
        BleCommandProcessor restarted = new BleCommandProcessor(restoredReplay, dispatcher, () -> true, null);
        List<BleCommandProcessor.Outcome> outcomes = new ArrayList<>();
        restarted.handle(payload("id-replay", "FIND", NOW + 3, "nonce-restored", SECRET), SECRET, NOW + 3, outcomes::add);
        assertEquals("rejected", outcomes.get(0).status());
        assertTrue(outcomes.get(0).reason().contains("重复"));
        assertEquals(0, dispatcher.calls.size());
    }

    @Test public void notOpenAndUnknownActionsAreRejectedWithZeroClicks() throws Exception {
        Harness h = harness();
        for (String blocked : new String[]{"WINDOW_OPEN"}) {
            BleCommandProcessor.Outcome outcome =
                    h.handle(payload("id-" + blocked, blocked, NOW, "nonce-" + blocked, SECRET), NOW);
            assertEquals(blocked, "rejected", outcome.status());
            assertTrue(outcome.reason().contains("未开放"));
        }
        BleCommandProcessor.Outcome unknown =
                h.handle(payload("id-honk", "HONK", NOW, "nonce-honk", SECRET), NOW);
        assertEquals("rejected", unknown.status());
        assertTrue(unknown.reason().contains("未知动作"));
        assertEquals(0, h.dispatcher().calls.size());
    }

    @Test public void highRiskDefaultOffAndCooldownAreClickFree() throws Exception {
        Harness h = harness();
        for (String a : List.of("TRUNK", "UNLOCK")) assertEquals("高风险动作开关关闭", h.handle(payload(a,a,NOW,a,SECRET),NOW).reason());
        assertEquals(0,h.dispatcher.calls.size());
        for (String a : List.of("WINDOW_VENT", "HEAT_ON", "HEAT_OFF")) {
            assertEquals("dispatched",h.handle(payload(a,a,NOW,a,SECRET),NOW).status());
            assertEquals("rejected",h.handle(payload(a+"2",a,NOW+9999,a+"2",SECRET),NOW+9999).status());
        }
        assertEquals(3,h.dispatcher.calls.size());
        assertEquals(List.of(ControlDirection.OPEN,ControlDirection.OPEN,ControlDirection.CLOSE),h.dispatcher.directions);
    }
    @Test public void bleControlHeatOffRejectsOpenSlotWithoutLocalSwitchCheck() throws Exception {
        AtomicInteger clicks = new AtomicInteger();
        boolean switchStateCheckEnabled = false;
        BleCommandProcessor processor = new BleCommandProcessor(new BleReplayGuard(), (id, action, slot, required, label, done) -> {
            assertFalse(switchStateCheckEnabled);
            assertEquals(CarAction.HEAT, slot);
            if (ActionRouter.bleControlDirectionBlocked(required, ControlDirection.OPEN)) {
                done.accept(new BleCommandProcessor.DispatchResult("blocked", "方向不符")); return;
            }
            clicks.incrementAndGet();
            done.accept(new BleCommandProcessor.DispatchResult("dispatched", ""));
        }, () -> true, null);
        List<BleCommandProcessor.Outcome> outcomes = new ArrayList<>();
        processor.handle(payload("heat-off", "HEAT_OFF", NOW, "n-off", SECRET), SECRET, NOW, outcomes::add);
        assertEquals("rejected", outcomes.get(0).status());
        assertEquals(0, clicks.get());
    }
    @Test public void masterSwitchOffRejectsEveryCommandIncludingTest() throws Exception {
        Harness h = harness();
        h.armed().set(false);
        BleCommandProcessor.Outcome test = h.handle(payload("id-off-test", "TEST", NOW, "nonce-off-1", SECRET), NOW);
        assertEquals("rejected", test.status());
        assertEquals("车控总开关未开启", test.reason());
        assertEquals(0, h.testCallbacks().get());

        BleCommandProcessor.Outcome control = h.handle(payload("id-off-lock", "LOCK", NOW, "nonce-off-2", SECRET), NOW);
        assertEquals("rejected", control.status());
        assertEquals("车控总开关未开启", control.reason());
        assertEquals(0, h.dispatcher().calls.size());

        // Once re-armed, the rejected (never-recorded) command id can be used with a fresh nonce.
        h.armed().set(true);
        BleCommandProcessor.Outcome retried = h.handle(payload("id-off-lock", "LOCK", NOW, "nonce-off-3", SECRET), NOW);
        assertEquals("dispatched", retried.status());
        assertEquals(CarAction.LOCK, h.dispatcher().actions.get(0));
        assertEquals(ControlDirection.LOCK, h.dispatcher().directions.get(0));
    }

    @Test public void whitelistedControlsMapToExistingCarActionsAndDirections() throws Exception {
        Harness h = harness();
        assertEquals("dispatched",
                h.handle(payload("id-lock", "LOCK", NOW, "n-lock", SECRET), NOW).status());
        assertEquals("dispatched",
                h.handle(payload("id-close", "WINDOW_CLOSE", NOW, "n-close", SECRET), NOW).status());
        assertEquals("dispatched",
                h.handle(payload("id-find", "FIND", NOW, "n-find", SECRET), NOW).status());
        assertEquals(List.of(CarAction.LOCK, CarAction.WINDOW_OPEN, CarAction.FIND), h.dispatcher().actions);
        assertEquals(ControlDirection.LOCK, h.dispatcher().directions.get(0));
        assertEquals(ControlDirection.CLOSE, h.dispatcher().directions.get(1));
        assertEquals(null, h.dispatcher().directions.get(2));
    }

    @Test public void dispatchOutcomesMapToRejectedOrUnknownAndReplyOnlyOnce() throws Exception {
        Harness h = harness();
        h.dispatcher().replyState = "blocked";
        h.dispatcher().replyNote = "请在手机点击「允许车控」";
        BleCommandProcessor.Outcome blocked = h.handle(payload("id-blocked", "FIND", NOW, "n-blocked", SECRET), NOW);
        assertEquals("rejected", blocked.status());
        assertEquals("请在手机点击「允许车控」", blocked.reason());

        h.dispatcher().replyState = "unknown";
        h.dispatcher().replyNote = "转交结果未知";
        BleCommandProcessor.Outcome unknown = h.handle(payload("id-unknown", "FIND", NOW, "n-unknown", SECRET), NOW);
        assertEquals("unknown", unknown.status());
        assertEquals("转交结果未知", unknown.reason());

        h.dispatcher().holdCallback = true;
        List<BleCommandProcessor.Outcome> outcomes = new ArrayList<>();
        h.processor().handle(payload("id-dup-callback", "CLIMATE", NOW, "n-dup", SECRET), SECRET, NOW, outcomes::add);
        h.dispatcher().held.accept(new BleCommandProcessor.DispatchResult("dispatched", "ok"));
        h.dispatcher().held.accept(new BleCommandProcessor.DispatchResult("blocked", "late"));
        assertEquals(1, outcomes.size());
        assertEquals("dispatched", outcomes.get(0).status());
    }

    @Test public void missingFieldsAndMalformedJsonAreRejected() throws Exception {
        Harness h = harness();
        assertEquals("JSON 解析失败", h.handle("{not-json", NOW).reason());
        assertEquals("缺少字段: nonce", h.handle(new JSONObject()
                .put("id", "id-x").put("action", "TEST").put("timestamp", NOW).toString(), NOW).reason());
        assertEquals("缺少字段: hmac", h.handle(new JSONObject()
                .put("id", "id-x").put("action", "TEST").put("timestamp", NOW).put("nonce", "n-x").toString(), NOW).reason());
        assertEquals(0, h.dispatcher().calls.size());
    }

    @Test public void resultJsonHasTheDocumentedFields() throws Exception {
        JSONObject result = new JSONObject(BleProtocol.resultJson("abc", "rejected", "签名校验失败"));
        assertEquals("abc", result.getString("id"));
        assertEquals("rejected", result.getString("status"));
        assertEquals("签名校验失败", result.getString("reason"));
    }

    @Test public void stateSnapshotCarriesReadingsAndFourGalaxySlots() throws Exception {
        VehicleStatus status = new VehicleStatus(364, 300, 64, 37, 50, "已驻车", 1_766_499_000_000L, "12-24 00:40");
        BrandAdapter.Target climate = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 3,
                "wgFun1Container", "fp-climate", "空调", "", ControlDirection.OPEN, null, 0);
        BrandAdapter.Target window = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 3,
                "wgFun3Container", "fp-window", "关闭车窗", "", ControlDirection.CLOSE, null, 0);
        Map<CarAction, BrandAdapter.Control> controls = Map.of(
                CarAction.CLIMATE, new BrandAdapter.Control(climate, "", "", "空调", ControlDirection.OPEN, false),
                CarAction.WINDOW_OPEN, new BrandAdapter.Control(window, "", "", "关闭车窗", ControlDirection.CLOSE, false));
        JSONObject state = new JSONObject(BleStateBuilder.build(status, controls,
                BleStateBuilder.GALAXY_SLOTS, NOW));
        assertEquals(364, state.getInt("rangeKm"));
        assertEquals(37, state.getInt("batteryPercent"));
        assertTrue(state.getBoolean("parked"));
        assertEquals("已驻车", state.getString("motion"));
        assertEquals(1_766_499_000_000L, state.getLong("widgetUpdatedAt"));
        assertEquals("12-24 00:40", state.getString("widgetUpdatedLabel"));
        assertEquals(NOW, state.getLong("publishedAt"));
        JSONArray slots = state.getJSONArray("slots");
        assertEquals(4, slots.length());
        assertEquals("wgFun1Container", slots.getJSONObject(0).getString("slot"));
        assertEquals("climate", slots.getJSONObject(0).getString("action"));
        assertEquals("open", slots.getJSONObject(0).getString("direction"));
        assertTrue(slots.getJSONObject(0).getBoolean("ready"));
        assertTrue(slots.getJSONObject(1).isNull("action"));
        assertFalse(slots.getJSONObject(1).getBoolean("ready"));
        assertEquals("window_open", slots.getJSONObject(2).getString("action"));
        assertEquals("close", slots.getJSONObject(2).getString("direction"));
        assertTrue(slots.getJSONObject(3).isNull("direction"));
    }
}
