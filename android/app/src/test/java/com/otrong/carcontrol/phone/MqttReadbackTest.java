package com.otrong.carcontrol.phone;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class MqttReadbackTest {
    final TreeMap<Long,Runnable> jobs = new TreeMap<>();
    final List<String> frames = new ArrayList<>();
    long now = 100000;
    ControlDirection direction = ControlDirection.UNLOCK;
    final MqttReadback reads = new MqttReadback((task,ms) -> jobs.put(now+ms,task), id -> {
        var target = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 7, 3,
                "wgFun1Container", "fp", "门锁", "", direction, null, 0);
        var controls = Map.of(CarAction.LOCK, new BrandAdapter.Control(target, "", "", "门锁", direction, false));
        var status = new VehicleStatus(364,300,64,37,50,"已驻车",90000,"旧");
        frames.add(MqttStateBuilder.build(status, controls, List.of(), now, id));
        return MqttReadback.confirmed("UNLOCK", controls);
    }, Runnable::run);
    void tick() { now = jobs.firstKey(); jobs.pollFirstEntry().getValue().run(); }
    JSONObject last() throws Exception { return new JSONObject(frames.get(frames.size()-1)); }
    @Test public void dispatchedReadsAndStopsOnFlip() throws Exception {
        reads.start();
        reads.result(new MqttCommandProcessor.Outcome("a","UNLOCK","dispatched",""));
        tick(); assertEquals(103000,last().getLong("readAt"));
        assertEquals("unlock",last().getJSONArray("slots").getJSONObject(0).getString("direction"));
        direction = ControlDirection.LOCK;
        tick(); assertEquals(108000,last().getLong("publishedAt"));
        assertEquals("lock",last().getJSONArray("slots").getJSONObject(0).getString("direction"));
        int count = frames.size(); tick(); assertEquals(count,frames.size());
    }
    @Test public void heartbeatDoesNotInventWidgetUpdate() throws Exception {
        reads.start(); tick(); tick(); assertEquals(220000,last().getLong("readAt"));
        assertEquals(90000,last().getLong("widgetUpdatedAt"));
        reads.stop(); tick(); assertEquals(3,frames.size());
    }
    @Test public void correlatedTestAndNoRejectedReads() throws Exception {
        reads.start(); reads.result(new MqttCommandProcessor.Outcome("t","TEST","dispatched",""));
        assertEquals("t",last().getString("requestId"));
        reads.result(new MqttCommandProcessor.Outcome("r","TEST","rejected",""));
        assertEquals(2,frames.size()); assertEquals(1,jobs.size());
    }
}
