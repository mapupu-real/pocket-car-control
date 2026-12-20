package com.otrong.carcontrol.installer;

import org.junit.Test;

import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.Assert.assertEquals;

public final class InstallerControllersTest {
    @Test
    public void diagnosticsFilenameFormatsUtcTimestampDeterministically() {
        Instant sample = Instant.parse("2026-12-20T06:05:09Z");
        assertEquals("vela-diagnostics-20261220-060509.txt",
                DiagnosticsExportController.formatDiagnosticsFilename(sample, ZoneOffset.UTC));
    }

    @Test
    public void watchEndpointKeyTrimsHostAndPort() {
        assertEquals("192.168.1.28|38491",
                WatchInstallController.formatEndpointKey(" 192.168.1.28 ", " 38491 "));
        assertEquals("|", WatchInstallController.formatEndpointKey(null, null));
    }

    @Test
    public void releaseNotesTargetSwitchesToWatchWhenUnselectedBandIsCurrentAndWatchHasUpdate() {
        assertEquals(InstallTarget.WATCH,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.BAND, null, false, true));
        assertEquals(InstallTarget.BAND,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.BAND, WearableProfile.BAND_10_PRO, false, true));
        assertEquals(InstallTarget.PHONE,
                ReleaseUpdateController.selectReleaseNotesTarget(InstallTarget.PHONE, null, false, true));
    }

    @Test
    public void releaseNotesHeadingAppendsReleaseNameOnlyWhenDistinctFromTag() {
        assertEquals("更新说明 (wear-v0.6.11) · 腕上车控 0.6.11",
                ReleaseUpdateController.formatReleaseNotesHeading("更新说明 (wear-v0.6.11)", "wear-v0.6.11", "腕上车控 0.6.11"));
        assertEquals("更新说明 (wear-v0.6.11)",
                ReleaseUpdateController.formatReleaseNotesHeading("更新说明 (wear-v0.6.11)", "wear-v0.6.11", "wear-v0.6.11"));
    }

    @Test
    public void failureMessageExposesInstallFailureAndMasksUnexpectedExceptions() {
        assertEquals("自定义安装失败原因",
                InstallerOperationRunner.failureMessage(new InstallFailure("自定义安装失败原因"), "默认错误"));
        assertEquals("默认错误",
                InstallerOperationRunner.failureMessage(new IllegalStateException("内部栈细节"), "默认错误"));
    }
}
