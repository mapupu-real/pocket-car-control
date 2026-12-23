package com.otrong.carcontrol.phone;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class BleReadbackTest {
    @org.junit.Test public void staleRepaintCannotCertifyRefresh() {
        org.junit.Assert.assertFalse(BleReadback.freshMinute(60000, 60000, 122000, 123000));
        org.junit.Assert.assertFalse(BleReadback.freshMinute(60000, 180000, 122000, 123000));
        org.junit.Assert.assertTrue(BleReadback.freshMinute(60000, 120000, 122000, 123000));
        org.junit.Assert.assertTrue(BleReadback.freshMinute(120000, 120000, 122000, 123000));
    }
    final TreeMap<Long,Runnable> jobs = new TreeMap<>();
    final BleReadback reads = new BleReadback((r, ms) -> jobs.put(ms, r));
    final List<Boolean> results = new ArrayList<>();
    @Test public void timeoutWinsOverLateReply() {
        reads.request(finish -> jobs.put(10000L, () -> finish.accept(true)), results::add);
        jobs.values().forEach(Runnable::run);
        assertEquals(List.of(false), results);
    }
    @Test public void refreshTriggersAndRepliesOnce() {
        reads.request(finish -> finish.accept(true), results::add);
        jobs.values().forEach(Runnable::run);
        assertEquals(List.of(true), results);
    }
    @Test public void flipPushesOnceAndCancelsRetries() {
        boolean[] flipped = {false};
        reads.watch(() -> flipped[0], () -> results.add(false), () -> results.add(true));
        jobs.get(3000L).run(); jobs.get(8000L).run();
        flipped[0] = true; reads.changed(); reads.changed(); jobs.get(15000L).run();
        assertEquals(List.of(false,false,true), results);
    }
}
