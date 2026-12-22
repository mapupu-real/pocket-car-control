package com.otrong.carcontrol.installer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class QuarkSoftPromptTest {
    @Test
    public void urlForSourceSanitizesAndAppendsParam() {
        assertEquals("https://otrong.com/quark?src=installer_share",
                QuarkSoftPrompt.urlForSource(QuarkSoftPrompt.SRC_SHARE));
        assertEquals("https://otrong.com/quark?src=installer_first_install",
                QuarkSoftPrompt.urlForSource("Installer First Install!"));
        assertEquals("https://otrong.com/quark?src=direct",
                QuarkSoftPrompt.urlForSource("   "));
    }

    @Test
    public void detectsMajorAndMinorUpgradesOnly() {
        assertTrue(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.6.3", "0.7.0"));
        assertTrue(QuarkSoftPrompt.isMajorOrMinorUpgrade("v0.7.5", "v1.0.0"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.7.4", "0.7.5"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.7.5", "0.7.5"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("0.8.0", "0.7.5"));
        assertFalse(QuarkSoftPrompt.isMajorOrMinorUpgrade("", "0.7.5"));
    }

    @Test
    public void evaluatesFirstInstallCooldownAndDismiss() {
        long t0 = 1_700_000_000_000L;
        assertEquals(QuarkSoftPrompt.Trigger.FIRST_INSTALL,
                QuarkSoftPrompt.evaluate(false, 0L, "", "", "0.7.5", t0));

        // Permanent dismiss always suppresses.
        assertNull(QuarkSoftPrompt.evaluate(true, 0L, "", "", "0.7.5", t0));

        // Same version never re-prompts.
        assertNull(QuarkSoftPrompt.evaluate(false, t0, "0.7.5", "0.7.5", "0.7.5",
                t0 + QuarkSoftPrompt.COOLDOWN_MS + 1000L));

        // Patch bump never prompts.
        assertNull(QuarkSoftPrompt.evaluate(false, t0, "0.7.4", "0.7.4", "0.7.5",
                t0 + QuarkSoftPrompt.COOLDOWN_MS + 1000L));

        // Major/minor bump inside cooldown window is suppressed.
        assertNull(QuarkSoftPrompt.evaluate(false, t0, "0.6.3", "0.6.3", "0.7.0",
                t0 + 1000L));

        // Major/minor bump after cooldown window is allowed.
        assertEquals(QuarkSoftPrompt.Trigger.MAJOR_UPDATE,
                QuarkSoftPrompt.evaluate(false, t0, "0.6.3", "0.6.3", "0.7.0",
                        t0 + QuarkSoftPrompt.COOLDOWN_MS + 1000L));
    }

    @Test
    public void shareTextContainsAttributedQuarkUrl() {
        String text = QuarkSoftPrompt.shareText();
        assertTrue(text.contains("https://otrong.com/quark?src=installer_share"));
        assertTrue(text.contains("先保存整包再下载安装"));
    }
}
