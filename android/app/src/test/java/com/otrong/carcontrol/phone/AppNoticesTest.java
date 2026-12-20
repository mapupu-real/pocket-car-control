package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class AppNoticesTest {
    private final Map<String, Object> saved = new HashMap<>();

    @Test public void freeNoticeShowsOnceUntilMarkedShown() {
        SharedPreferences prefs = preferences();
        assertFalse(AppNotices.hasSeenFreeNotice(prefs));
        assertTrue(AppNotices.shouldShowFreeNotice(
                AppNotices.hasSeenFreeNotice(prefs), true, false, false));

        AppNotices.markFreeNoticeShown(prefs);

        assertTrue(AppNotices.hasSeenFreeNotice(prefs));
        assertEquals(true, saved.get(AppNotices.KEY_FREE_NOTICE_SHOWN));
        assertFalse(AppNotices.shouldShowFreeNotice(
                AppNotices.hasSeenFreeNotice(prefs), true, false, false));
    }

    @Test public void freeNoticeWaitsWhenScreenNotReadyOrBlockedByDialogOrOverlay() {
        assertFalse(AppNotices.shouldShowFreeNotice(false, false, false, false));
        assertFalse(AppNotices.shouldShowFreeNotice(false, true, true, false));
        assertFalse(AppNotices.shouldShowFreeNotice(false, true, false, true));
        assertTrue(AppNotices.shouldShowFreeNotice(false, true, false, false));
    }

    @Test public void nullPreferencesFailSafeWithoutCrashing() {
        assertFalse(AppNotices.hasSeenFreeNotice(null));
        AppNotices.markFreeNoticeShown(null);
    }

    @Test public void copyAndSupportLinkConstantsMatchRequirements() {
        assertEquals("free_notice_shown_v1", AppNotices.KEY_FREE_NOTICE_SHOWN);
        assertEquals("重要提醒：本软件完全免费", AppNotices.FREE_NOTICE_TITLE);
        assertEquals("口袋车控是完全免费且开源的工具，从未在任何渠道收费。如果你是通过付费购买或代安装获得的，请立即联系卖家退款。",
                AppNotices.FREE_NOTICE_MESSAGE);
        assertEquals("我知道了", AppNotices.FREE_NOTICE_CONFIRM);

        assertEquals("支持与捐助", AppNotices.SUPPORT_ROW_TITLE);
        assertEquals("开发不易，请作者喝杯咖啡", AppNotices.SUPPORT_ROW_SUBTITLE);
        assertEquals("支持与捐助", AppNotices.SUPPORT_DIALOG_TITLE);
        assertEquals("适配不同车型和手表非常耗费时间与精力，日常开发、排查和调试也会持续产生 AI Token 等费用。如果这个工具帮到了你，欢迎在能力范围内随缘支持，所有基础功能永久免费。",
                AppNotices.SUPPORT_DIALOG_MESSAGE);
        assertEquals("前往支持页面", AppNotices.SUPPORT_DIALOG_CONFIRM);
        assertEquals("https://otrong.com/support", AppNotices.SUPPORT_URL);
        assertTrue(AppNotices.SUPPORT_OPEN_FAILED_TOAST.contains(AppNotices.SUPPORT_URL));
    }

    private SharedPreferences preferences() {
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getBoolean" -> saved.getOrDefault(args[0], args[1]);
                    case "edit" -> editor();
                    default -> null;
                });
    }

    private SharedPreferences.Editor editor() {
        Map<String, Object> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "putBoolean" -> {
                        pending.put((String) args[0], args[1]);
                        yield proxy;
                    }
                    case "apply" -> {
                        saved.putAll(pending);
                        pending.clear();
                        yield null;
                    }
                    case "commit" -> {
                        saved.putAll(pending);
                        pending.clear();
                        yield true;
                    }
                    default -> proxy;
                });
    }
}
