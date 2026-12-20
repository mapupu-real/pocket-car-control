package com.otrong.carcontrol.watch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A manual address filters; an automatically remembered address sorts first and skips obvious peripherals. */
final class PhoneCandidates {
    private static final int MAJOR_PHONE = 0x0200;
    private static final int MAJOR_AUDIO_VIDEO = 0x0400;
    private static final int MAJOR_PERIPHERAL = 0x0500;
    private static final int MAJOR_IMAGING = 0x0600;
    private static final int MAJOR_WEARABLE = 0x0700;
    private static final int MAJOR_TOY = 0x0800;
    private static final int MAJOR_HEALTH = 0x0900;
    private static final int MAJOR_UNCATEGORIZED = 0x1F00;

    private static final List<String> PHONE_BRAND_TOKENS = List.of(
            "xiaomi", "redmi", "poco", "mi ", "小米", "红米",
            "oppo", "oneplus", "一加", "realme", "真我", "find x", "reno",
            "vivo", "iqoo",
            "huawei", "华为", "honor", "荣耀", "mate ", "pura ",
            "galaxy", "samsung", "三星", "pixel", "iphone",
            "meizu", "魅族", "nubia", "红魔", "motorola", "moto ", "nothing", "xperia", "phone", "手机"
    );

    private static final List<String> NON_PHONE_NAME_TOKENS = List.of(
            "watch", "手表", "band", "手环", "buds", "airpods", "earbuds", "headphone", "headset", "耳机", "音箱", "speaker"
    );

    record Device(String address, String name, boolean phoneLikely, boolean peripheral) {
        Device(String address, String name, boolean phoneLikely) {
            this(address, name, phoneLikely, false);
        }
    }

    static boolean isPeripheralMajor(int majorClass, boolean hasBtClass) {
        if (!hasBtClass) return false;
        return switch (majorClass) {
            case MAJOR_AUDIO_VIDEO, MAJOR_PERIPHERAL, MAJOR_IMAGING,
                 MAJOR_WEARABLE, MAJOR_TOY, MAJOR_HEALTH -> true;
            default -> false;
        };
    }

    static boolean isPhoneLikely(int majorClass, boolean hasBtClass, String name) {
        if (hasBtClass && majorClass == MAJOR_PHONE) return true;
        if (isPeripheralMajor(majorClass, hasBtClass)) return false;
        return (!hasBtClass || majorClass == MAJOR_UNCATEGORIZED) && looksLikePhoneName(name);
    }

    static boolean looksLikePhoneName(String name) {
        if (name == null || name.trim().isEmpty()) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        for (String excluded : NON_PHONE_NAME_TOKENS) {
            if (lower.contains(excluded)) return false;
        }
        for (String token : PHONE_BRAND_TOKENS) {
            if (lower.contains(token)) return true;
        }
        return false;
    }

    static List<Device> order(List<Device> paired, String manual, String remembered) {
        List<Device> result = new ArrayList<>();
        for (Device device : paired) {
            if (manual.isEmpty() || manual.equals(device.address())) result.add(device);
        }
        result.sort((a, b) -> {
            boolean first = a.address().equals(remembered);
            boolean second = b.address().equals(remembered);
            if (first != second) return first ? -1 : 1;
            if (a.phoneLikely() != b.phoneLikely()) return a.phoneLikely() ? -1 : 1;
            if (a.peripheral() != b.peripheral()) return a.peripheral() ? 1 : -1;
            return a.name().compareToIgnoreCase(b.name());
        });
        return result;
    }

    static List<Device> connectOrder(List<Device> paired, String manual, String remembered) {
        List<Device> ordered = order(paired, manual, remembered);
        if (!manual.isEmpty() || ordered.size() <= 1) return ordered;
        List<Device> nonPeripherals = new ArrayList<>(ordered.size());
        for (Device device : ordered) {
            if (device.address().equals(remembered) || !device.peripheral()) {
                nonPeripherals.add(device);
            }
        }
        return nonPeripherals.isEmpty() ? ordered : nonPeripherals;
    }
}
