package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.*;

public final class ForegroundLaunchPolicyTest {
    @Test public void defaultsToDisabledForBackwardCompatibility() {
        assertFalse(ForegroundLaunchPolicy.defaultEnabled());
    }

    @Test public void checkReadinessPrioritizesDisabledThenScreenThenKeyguard() {
        assertEquals(ForegroundLaunchPolicy.Readiness.DISABLED,
                ForegroundLaunchPolicy.checkReadiness(false, true, false));
        assertEquals(ForegroundLaunchPolicy.Readiness.DISABLED,
                ForegroundLaunchPolicy.checkReadiness(false, false, true));
        assertEquals(ForegroundLaunchPolicy.Readiness.SCREEN_OFF,
                ForegroundLaunchPolicy.checkReadiness(true, false, false));
        assertEquals(ForegroundLaunchPolicy.Readiness.SCREEN_OFF,
                ForegroundLaunchPolicy.checkReadiness(true, false, true));
        assertEquals(ForegroundLaunchPolicy.Readiness.LOCKED,
                ForegroundLaunchPolicy.checkReadiness(true, true, true));
        assertEquals(ForegroundLaunchPolicy.Readiness.READY,
                ForegroundLaunchPolicy.checkReadiness(true, true, false));
    }

    @Test public void blockedHintsNameAppAndActionablePrerequisites() {
        assertTrue(ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.DISABLED, "奇瑞汽车")
                .contains("允许跳转官方 App 执行"));
        assertTrue(ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.SCREEN_OFF, "奇瑞汽车")
                .contains("点亮并解锁"));
        assertTrue(ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.LOCKED, "奇瑞汽车")
                .contains("解锁手机"));
        assertEquals("", ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.READY, "奇瑞汽车"));
        assertTrue(ForegroundLaunchPolicy.blockedHint(ForegroundLaunchPolicy.Readiness.LOCKED, "")
                .contains("官方 App"));
    }

    @Test public void settingsAndTimeoutCopyClarifyForegroundSemantics() {
        String declared = ForegroundLaunchPolicy.settingsHint(true, "奇瑞汽车");
        assertTrue(declared.contains("奇瑞汽车"));
        assertTrue(declared.contains("默认关闭"));
        assertTrue(declared.contains("后台弹出界面 / 悬浮窗"));
        assertTrue(declared.contains("无状态回传"));

        String undeclared = ForegroundLaunchPolicy.settingsHint(false, "深蓝汽车");
        assertTrue(undeclared.contains("纯后台广播车型无需开启"));
        assertTrue(undeclared.contains("后台弹出界面 / 悬浮窗"));

        assertTrue(ForegroundLaunchPolicy.dispatchedNote("奇瑞汽车").contains("前台执行"));
        assertTrue(ForegroundLaunchPolicy.timeoutNote("奇瑞汽车").contains("暂未收到小组件状态回传"));
    }

    @Test public void confirmationKeyIsScopedPerBrand() {
        assertEquals("confirm.GALAXY.foreground_launch",
                ConfirmationCoordinator.foregroundLaunchKey(BrandConfig.GALAXY));
        assertEquals("confirm.LYNKCO.foreground_launch",
                ConfirmationCoordinator.foregroundLaunchKey(BrandConfig.LYNKCO));
    }
}
