package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BrandAdapterContractTest {
    private static BrandAdapter.Target target(String lockState, ControlDirection direction,
                                               LynkWidgetIcons.Kind icon, long slotGeneration) {
        return new BrandAdapter.Target(
                BrandConfig.Brand.LYNKCO, 1, 10L, "slot_0", "fp", "title",
                lockState, direction, icon, slotGeneration);
    }

    @Test
    @SuppressWarnings("deprecation")
    public void classifiesCategoriesFromStateTextAndIconFallbackWithFullLegacyParity() {
        BrandAdapter.Target lock = target("车锁", ControlDirection.LOCK, null, 0L);
        assertEquals(BrandAdapter.ControlCategory.LOCK, lock.category());
        assertTrue(lock.isCategory(BrandAdapter.ControlCategory.LOCK));
        assertTrue(lock.isLynkLock());
        assertEquals("上锁", lock.shortLabel());
        assertEquals(lock.shortLabel(), lock.lynkShortLabel());

        BrandAdapter.Target vent = target("", ControlDirection.OPEN, LynkWidgetIcons.Kind.WINDOW_VENT, 0L);
        assertEquals(BrandAdapter.ControlCategory.WINDOW, vent.category());
        assertTrue(vent.isLynkWindow());
        assertEquals("车窗微开", vent.categoryLabel());
        assertEquals(vent.categoryLabel(), vent.lynkCategory());
        assertEquals("窗微开", vent.shortLabel());

        BrandAdapter.Target closeWin = target("车窗全开", ControlDirection.CLOSE, null, 0L);
        assertEquals(BrandAdapter.ControlCategory.WINDOW, closeWin.category());
        assertEquals("关窗", closeWin.shortLabel());

        BrandAdapter.Target sentry = target("哨兵模式", null, null, 0L);
        assertEquals(BrandAdapter.ControlCategory.SENTRY, sentry.category());
        assertTrue(sentry.isLynkSentry());
        assertEquals("哨兵", sentry.shortLabel());

        BrandAdapter.Target trunk = target("", null, LynkWidgetIcons.Kind.TRUNK, 0L);
        assertEquals(BrandAdapter.ControlCategory.TRUNK, trunk.category());
        assertTrue(trunk.isLynkTrunk());

        for (LynkWidgetIcons.Kind kind : LynkWidgetIcons.Kind.values()) {
            BrandAdapter.Target fromIcon = target("", null, kind, 0L);
            assertFalse("unclassified icon: " + kind,
                    fromIcon.category() == BrandAdapter.ControlCategory.OTHER);
        }
        assertEquals(BrandAdapter.ControlCategory.LOCK,
                target("", ControlDirection.UNLOCK, LynkWidgetIcons.Kind.CLOSED_LOCK, 0L).category());
        assertEquals(BrandAdapter.ControlCategory.LOCK,
                target("", ControlDirection.LOCK, LynkWidgetIcons.Kind.OPEN_LOCK, 0L).category());

        BrandAdapter.Target unknown = target("", null, null, 0L);
        assertEquals(BrandAdapter.ControlCategory.OTHER, unknown.category());
        assertFalse(unknown.isCategory(null));
        assertEquals("", unknown.shortLabel());
    }

    @Test
    public void buildsStableTargetKeyAndControlWearDirection() {
        BrandAdapter.Target gen0 = target("车锁", ControlDirection.UNLOCK, null, 0L);
        BrandAdapter.Target gen2 = target("车锁", ControlDirection.UNLOCK, null, 2L);
        assertFalse(gen0.key().startsWith("0:"));
        assertTrue(gen2.key().startsWith("2:"));

        BrandAdapter.Control ready = new BrandAdapter.Control(gen0, "", "已解锁", "解锁", ControlDirection.UNLOCK);
        assertTrue(ready.ready());
        assertEquals(ControlDirection.UNLOCK, ready.wearDirection());

        BrandAdapter.Control blocked = new BrandAdapter.Control(gen0, "未授权", "未知", "车锁", ControlDirection.UNLOCK);
        assertFalse(blocked.ready());
        assertNull(blocked.wearDirection());
    }
}
