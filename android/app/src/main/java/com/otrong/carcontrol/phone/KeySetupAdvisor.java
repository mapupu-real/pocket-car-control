package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure UX decision helpers for Bluetooth Key 2.0:
 * (1) Smart brand BLE candidate scoring & vehicle recommendation badges,
 * (2) 3-preset human-readable distance tiers & live 3-second RSSI median stand-here calibration
 *     with automatic walk-away lock hysteresis pushing, and
 * (3) Quick car-wash pause countdown & onboarding step labels.
 */
final class KeySetupAdvisor {
    static final int RECOMMENDED_HYSTERESIS_DBM = 10;

    enum DistancePreset {
        CLOSE("贴身 (1–2米)", "适合过道旁或紧凑车位，防路过误开", -68, -80),
        STANDARD("标准 (2–4米 · 推荐)", "走到门把前一步解锁，离开约 6 米上锁", -75, -85),
        FAR("较远 (4–6米)", "适合卡片唤醒偏慢车型或常放深背包", -82, -92);

        final String title;
        final String subtitle;
        final int unlockDbm;
        final int lockDbm;

        DistancePreset(String title, String subtitle, int unlockDbm, int lockDbm) {
            this.title = title;
            this.subtitle = subtitle;
            this.unlockDbm = unlockDbm;
            this.lockDbm = lockDbm;
        }

        static DistancePreset matching(int unlockDbm, int lockDbm) {
            for (DistancePreset preset : values()) {
                if (Math.abs(preset.unlockDbm - unlockDbm) <= 1
                        && Math.abs(preset.lockDbm - lockDbm) <= 1) {
                    return preset;
                }
            }
            return null;
        }
    }

    enum ActionPreset {
        UNLOCK_AND_LOCK(
                "靠近自动解锁 + 离开自动上锁（推荐）",
                "走到车门边自动解锁，下车走远约 6 米自动上锁",
                true, true, false),
        LOCK_AND_NOTICE(
                "仅离开自动上锁 + 近距离车锁通知（稳妥）",
                "不怕路过车旁误开锁；靠近时点锁屏或实况通知一键解锁",
                false, true, true),
        NOTICE_ONLY(
                "仅近距离车锁通知（半自动）",
                "不自动触发车锁，仅在蓝牙范围内常驻上锁/解锁快捷通知",
                false, false, true);

        final String title;
        final String subtitle;
        final boolean unlock;
        final boolean lock;
        final boolean quickNotice;

        ActionPreset(String title, String subtitle, boolean unlock, boolean lock, boolean quickNotice) {
            this.title = title;
            this.subtitle = subtitle;
            this.unlock = unlock;
            this.lock = lock;
            this.quickNotice = quickNotice;
        }

        static ActionPreset fromCurrent(boolean unlock, boolean lock, boolean quickNotice, boolean firstTimeBind) {
            if (firstTimeBind) return UNLOCK_AND_LOCK;
            if (!unlock && lock && quickNotice) return LOCK_AND_NOTICE;
            if (!unlock && !lock && quickNotice) return NOTICE_ONLY;
            return UNLOCK_AND_LOCK;
        }
    }

    record CalibrationResult(int unlockDbm, int lockDbm, boolean adjustedCompanion, String message) {}

    private static final List<String> NON_CAR_PERIPHERAL_TOKENS = List.of(
            "airpods", "earbuds", "buds", "headphone", "headset", "watch", "mi band", "smart band",
            "amazfit", "garmin", "coros", "pencil", "mouse", "keyboard", "gamepad", "controller",
            "printer", "tv ", "bravia", "mi tv", "soundbar", "homepod", "tile", "airtag"
    );

    private static final List<String> GENERIC_VEHICLE_BLE_TOKENS = List.of(
            "vehicle", "carkey", "car_key", "blekey", "ble_key", "dk_", "peps", "bkey", "digikey", "smartkey"
    );

    private KeySetupAdvisor() {}

    static String describeSignalDistance(int dbm) {
        if (dbm >= -63) return "紧贴车旁 (<1 米)";
        if (dbm >= -70) return "贴身距离 (约 1–2 米)";
        if (dbm >= -78) return "标准距离 (约 2–4 米)";
        if (dbm >= -86) return "较远距离 (约 4–6 米)";
        if (dbm >= -93) return "远离距离 (约 6–9 米)";
        return "极远距离 (>9 米)";
    }

    static String shortMeterHint(int dbm) {
        if (dbm >= -63) return "约 <1 米";
        if (dbm >= -70) return "约 1–2 米";
        if (dbm >= -78) return "约 2–4 米";
        if (dbm >= -86) return "约 4–6 米";
        if (dbm >= -93) return "约 6–9 米";
        return "约 >9 米";
    }

    static String formatThresholdLabel(int dbm) {
        String minusDbm = String.valueOf(dbm).replace('-', '−') + " dBm";
        return shortMeterHint(dbm) + " (" + minusDbm + ")";
    }

    static int medianValidRssi(List<Integer> samples) {
        if (samples == null || samples.isEmpty()) return Integer.MIN_VALUE;
        List<Integer> valid = new ArrayList<>(samples.size());
        for (Integer rssi : samples) {
            if (rssi != null && rssi >= -115 && rssi <= -25) {
                valid.add(rssi);
            }
        }
        if (valid.isEmpty()) return Integer.MIN_VALUE;
        Collections.sort(valid);
        int mid = valid.size() / 2;
        if ((valid.size() & 1) == 1) {
            return valid.get(mid);
        }
        return Math.round((valid.get(mid - 1) + valid.get(mid)) / 2.0f);
    }

    static CalibrationResult calibrateUnlockFromSamples(List<Integer> samples, int currentLockDbm) {
        int median = medianValidRssi(samples);
        if (median == Integer.MIN_VALUE) return null;
        int nextUnlock = Math.max(GalaxyUnlockProfiles.MIN_DBM,
                Math.min(GalaxyUnlockProfiles.MAX_DBM, median));
        int safeLockCeiling = Math.min(GalaxyUnlockProfiles.maxLockDbm(nextUnlock),
                Math.max(GalaxyUnlockProfiles.MIN_LOCK_DBM, nextUnlock - RECOMMENDED_HYSTERESIS_DBM));
        int clampedCurrentLock = Math.max(GalaxyUnlockProfiles.MIN_LOCK_DBM,
                Math.min(GalaxyUnlockProfiles.MAX_LOCK_DBM, currentLockDbm));
        boolean adjustedLock = clampedCurrentLock > safeLockCeiling;
        int nextLock = adjustedLock ? safeLockCeiling : clampedCurrentLock;
        String msg = "已按当前站位标定解锁距离：" + formatThresholdLabel(nextUnlock)
                + (adjustedLock ? "，并自动将上锁距离推远至 " + formatThresholdLabel(nextLock) + " 防跳锁" : "");
        return new CalibrationResult(nextUnlock, nextLock, adjustedLock, msg);
    }

    static CalibrationResult calibrateLockFromSamples(List<Integer> samples, int currentUnlockDbm) {
        int median = medianValidRssi(samples);
        if (median == Integer.MIN_VALUE) return null;
        int nextLock = Math.max(GalaxyUnlockProfiles.MIN_LOCK_DBM,
                Math.min(GalaxyUnlockProfiles.MAX_LOCK_DBM, median));
        int clampedCurrentUnlock = Math.max(GalaxyUnlockProfiles.MIN_DBM,
                Math.min(GalaxyUnlockProfiles.MAX_DBM, currentUnlockDbm));
        int minRequiredUnlock = Math.min(GalaxyUnlockProfiles.MAX_DBM,
                nextLock + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM);
        int recommendedUnlock = Math.min(GalaxyUnlockProfiles.MAX_DBM,
                nextLock + RECOMMENDED_HYSTERESIS_DBM);
        boolean adjustedUnlock = clampedCurrentUnlock < minRequiredUnlock;
        int nextUnlock = adjustedUnlock ? Math.max(minRequiredUnlock, recommendedUnlock) : clampedCurrentUnlock;
        // Final guarantee against MIN_DBM / MAX_LOCK_DBM boundary edge cases:
        if (nextLock > GalaxyUnlockProfiles.maxLockDbm(nextUnlock)) {
            nextLock = GalaxyUnlockProfiles.maxLockDbm(nextUnlock);
        }
        String msg = "已按当前站位标定离开上锁距离：" + formatThresholdLabel(nextLock)
                + (adjustedUnlock ? "，并自动将靠近解锁调近至 " + formatThresholdLabel(nextUnlock) : "");
        return new CalibrationResult(nextUnlock, nextLock, adjustedUnlock, msg);
    }

    static boolean isLikelyNonCarPeripheralName(String name) {
        if (name == null || name.isBlank()) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        for (String token : NON_CAR_PERIPHERAL_TOKENS) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    static boolean matchesBrandKeyName(BrandConfig brand, String rawName) {
        if (rawName == null || rawName.isBlank() || isLikelyNonCarPeripheralName(rawName)) return false;
        String lower = rawName.trim().toLowerCase(Locale.ROOT);
        for (String genericToken : GENERIC_VEHICLE_BLE_TOKENS) {
            if (lower.contains(genericToken)) return true;
        }
        if (brand == null) return false;
        String id = brand.id == null ? "" : brand.id.trim().toLowerCase(Locale.ROOT);
        if (id.length() >= 3 && lower.contains(id)) return true;
        if (brand.name != null && brand.name.length() >= 2 && lower.contains(brand.name.toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (String token : brandSpecificTokens(id)) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    private static List<String> brandSpecificTokens(String brandIdLower) {
        return switch (brandIdLower) {
            case "galaxy", "geely" -> List.of("geely", "galaxy", "yinhe", "zeekr");
            case "lynkco" -> List.of("lynk", "co_vehicle", "geelyvehicle", "08", "07", "09", "z10", "z20");
            case "zeekr" -> List.of("zeekr", "geelyvehicle");
            case "byd", "denza", "fangchengbao" -> List.of("byd", "denza", "fcb", "yangwang", "qin", "seal", "han", "tang", "song", "yuan");
            case "deepal", "changan", "qiyuan", "avatr" -> List.of("deepal", "shenlan", "changan", "qiyuan", "avatr", "sl03", "s07", "s05", "l07", "g318");
            case "xiaomi" -> List.of("xiaomi", "su7", "yu7", "mijia");
            case "xpeng" -> List.of("xpeng", "xiaopeng", "mona");
            case "nio", "onvo", "firefly" -> List.of("nio", "onvo", "ledao", "firefly", "alps");
            case "liauto", "li_auto", "li" -> List.of("liauto", "lixiang", "li_");
            case "leapmotor" -> List.of("leap", "lingpao");
            case "chery", "exeed", "icar", "jetour" -> List.of("chery", "exeed", "xingtu", "icar", "jetour", "jietu");
            case "haval", "tank", "wey", "ora", "gwm" -> List.of("gwm", "haval", "tank", "wey", "ora");
            case "aion", "gac", "trumpchi" -> List.of("aion", "gac", "trumpchi", "hyper", "hyptec");
            case "volvo" -> List.of("volvo");
            case "mercedes" -> List.of("mercedes", "mb_");
            case "buick" -> List.of("buick");
            case "nissan" -> List.of("nissan");
            case "roewe", "mg", "zhiji" -> List.of("roewe", "mg_", "zhiji", "im_");
            case "hongqi" -> List.of("hongqi", "faw");
            case "yipai", "voyah" -> List.of("yipai", "epi", "voyah", "dongfeng");
            case "arcfox" -> List.of("arcfox", "bjev");
            case "jiyue" -> List.of("jiyue", "robocar");
            case "vw", "svw", "fawvw" -> List.of("vw", "volkswagen", "id.");
            default -> List.of();
        };
    }

    static boolean isRecommendedVehicleCandidate(BrandConfig brand, String name,
                                                 boolean connectedGatt, boolean bonded, int rssi) {
        if (isLikelyNonCarPeripheralName(name)) return false;
        if (matchesBrandKeyName(brand, name)) return true;
        if (connectedGatt && name != null && !name.isBlank()) return true;
        return connectedGatt && rssi > -78;
    }

    static int scoreBleCandidate(BrandConfig brand, String name, int rssi,
                                 boolean connectedGatt, boolean bonded, boolean hasHardwareFilter) {
        int clampedRssi = (rssi > -127 && rssi < 0) ? Math.max(-105, Math.min(-35, rssi)) : -105;
        if (isLikelyNonCarPeripheralName(name)) {
            // Wrist wearables and earbuds are frequently GATT-connected and bonded at strong RSSI;
            // keep them strictly below all plausible vehicle candidates.
            return -1_000 + (clampedRssi + 105);
        }
        int score = 0;
        boolean hasName = name != null && !name.isBlank();
        if (matchesBrandKeyName(brand, name)) score += 1_000;
        if (connectedGatt) score += 600;
        if (bonded) score += 180;
        if (hasName) score += 140;
        if (hasHardwareFilter) score += 60;
        score += (clampedRssi + 105) * 4;
        return score;
    }

    static String candidateSignalHint(int rssi, boolean connectedGatt) {
        if (rssi > -127 && rssi < 0) {
            return shortMeterHint(rssi) + " (" + rssi + " dBm)";
        }
        return connectedGatt ? "当前已直连 BLE" : "已记录设备";
    }

    static String washQuickButtonLabel(long washState, int configuredMinutes, long nowWallMs) {
        if (washState == GalaxyWashMode.MANUAL) {
            return "洗车暂停中（手动恢复）· 点击恢复";
        }
        if (washState > 0L) {
            long remainingMinutes = Math.max(1L, (washState - nowWallMs + 59_999L) / 60_000L);
            return "洗车暂停中（剩 " + remainingMinutes + " 分钟）· 点击恢复";
        }
        if (washState == GalaxyWashMode.WAIT_FOR_EXIT) {
            return "洗车已到期 · 远离一次后自动恢复（点击立即重置）";
        }
        int mins = configuredMinutes <= 0 ? GalaxyWashMode.DEFAULT_MINUTES : configuredMinutes;
        return configuredMinutes == 0 ? "洗车暂停（手动恢复）" : "洗车暂停 " + mins + " 分钟";
    }

    static String washNotificationActionLabel(long washState) {
        return washState > 0L ? "结束洗车" : "洗车暂停";
    }

    static String onboardingStepBanner(MainActivity.KeyStep step, boolean missingOfficialApp, String brandName) {
        String safeBrand = (brandName == null || brandName.isBlank()) ? "官方" : brandName;
        return switch (step) {
            case CARD -> "进度 1/3 · 添加官方小组件\n"
                    + (missingOfficialApp
                    ? "请先在手机安装并登录「" + safeBrand + "」官方 App，再回到此处添加小组件作为控锁通道。"
                    : "蓝牙钥匙需要借用首页顶部的「" + safeBrand + "」官方小组件执行上锁与解锁，请点下方按钮一键添加。");
            case AUTHORIZATION -> "进度 2/3 · 开启允许车控\n"
                    + "顶部车卡已就绪！请点下方「开启允许车控」，授权口袋车控在走近/离开时帮您触发车锁。";
            case KEY -> "进度 3/3 · 车旁绑定蓝牙钥匙\n"
                    + "请站在爱车旁 1–3 米内点击下方按钮，按 3 步向导点选爱车即可自动开启无感解闭锁。";
            case LOADING -> "正在读取顶部官方车卡信息，加载完成后即可继续…";
            default -> "";
        };
    }
}
