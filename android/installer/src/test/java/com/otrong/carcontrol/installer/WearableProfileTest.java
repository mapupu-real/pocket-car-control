package com.otrong.carcontrol.installer;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class WearableProfileTest {
    @Test
    public void manualChoicesCoverEachWearablePackageOnce() {
        WearableProfile[] choices = WearableProfile.manualChoices();
        assertEquals(3, choices.length);
        assertEquals(InstallTarget.BAND_LITE, choices[0].target);
        assertEquals(InstallTarget.BAND, choices[1].target);
        assertEquals(WearableProfile.WATCH_5, choices[2]);
    }

    @Test
    public void recognizesXiaomiWatch5AndWatch6ForWatchApk() {
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("Xiaomi Watch 5"));
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("Xiaomi Watch 6"));
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("小米 Watch 6 eSIM"));
        assertEquals(WearableProfile.WATCH_5, WearableProfile.fromBluetoothName("小米手表6_1a2b"));
    }
}
