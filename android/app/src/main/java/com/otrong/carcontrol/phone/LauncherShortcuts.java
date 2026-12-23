package com.otrong.carcontrol.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Publishes up to 4 dynamic Android Launcher App Shortcuts (long-press app icon) adapting to the
 * currently selected brand's mapped controls, vehicle refresh, local car ledger, and ColorOS
 * Breeno voice confirmation entry.
 */
final class LauncherShortcuts {
    static final int MAX_VISIBLE_SHORTCUTS = 4;

    static final String ACTION_SHORTCUT_CONTROL = "com.otrong.carcontrol.phone.SHORTCUT_CONTROL";
    static final String ACTION_SHORTCUT_REFRESH = "com.otrong.carcontrol.phone.SHORTCUT_REFRESH";
    static final String ACTION_SHORTCUT_LEDGER = "com.otrong.carcontrol.phone.SHORTCUT_LEDGER";
    static final String EXTRA_BRAND_ID = "shortcut_brand_id";
    static final String EXTRA_CAR_ACTION_ID = "shortcut_car_action_id";

    static final String ID_OPPO_CONFIRM = "oppo-voice-confirmation";
    static final String ID_REFRESH = "shortcut-refresh-status";
    static final String ID_LEDGER = "shortcut-open-ledger";
    static final String CONTROL_ID_PREFIX = "shortcut-ctrl-";

    private static final List<CarAction> PRIORITY_ACTIONS = List.of(
            CarAction.LOCK,
            CarAction.UNLOCK,
            CarAction.CLIMATE,
            CarAction.CLIMATE_TOGGLE,
            CarAction.COOL,
            CarAction.HEAT,
            CarAction.FIND,
            CarAction.TRUNK,
            CarAction.ENGINE,
            CarAction.PURIFY,
            CarAction.DEFROST,
            CarAction.WINDOW_VENT,
            CarAction.WINDOW_OPEN,
            CarAction.SUNROOF,
            CarAction.SENTRY
    );

    enum Kind {
        CAR_CONTROL,
        REFRESH,
        LEDGER,
        OPPO_CONFIRM
    }

    record PlannedShortcut(
            String id,
            Kind kind,
            String shortLabel,
            String longLabel,
            int iconRes,
            String brandId,
            CarAction carAction) {}

    private LauncherShortcuts() {}

    static List<PlannedShortcut> planShortcuts(boolean hasSelectedBrand,
                                               BrandConfig brand,
                                               boolean hasWidgetCard,
                                               boolean isArmed,
                                               Map<CarAction, BrandAdapter.Control> resolvedControls,
                                               boolean oppoVoiceEnabled) {
        List<PlannedShortcut> planned = new ArrayList<>(MAX_VISIBLE_SHORTCUTS);

        // 1. Pick up to 2 ready car-control actions when armed on a controllable brand.
        if (hasSelectedBrand && brand != null && !brand.readOnly() && hasWidgetCard && isArmed
                && resolvedControls != null && !resolvedControls.isEmpty()) {
            int maxControlSlots = 2;
            Set<String> usedLabels = new HashSet<>();
            for (CarAction candidate : PRIORITY_ACTIONS) {
                if (planned.size() >= maxControlSlots) break;
                BrandAdapter.Control ctrl = resolvedControls.get(candidate);
                if (ctrl == null || !ctrl.ready() || ctrl.target() == null) continue;
                String shortText = truncateLabel(actionShortLabel(brand, candidate), 10);
                if (!usedLabels.add(shortText)) continue;
                String longText = truncateLabel(brand.name + " · " + shortText, 25);
                String id = CONTROL_ID_PREFIX + brand.id.toLowerCase(java.util.Locale.ROOT) + "-" + candidate.id;
                planned.add(new PlannedShortcut(
                        id,
                        Kind.CAR_CONTROL,
                        shortText,
                        longText,
                        QuickTiles.iconFor(candidate),
                        brand.id,
                        candidate));
            }
        }

        // 2. Preserve ColorOS Breeno confirmation page shortcut when enabled.
        if (oppoVoiceEnabled && planned.size() < MAX_VISIBLE_SHORTCUTS) {
            planned.add(new PlannedShortcut(
                    ID_OPPO_CONFIRM,
                    Kind.OPPO_CONFIRM,
                    "打开车控确认页",
                    "打开小布车控确认页",
                    R.drawable.ic_garage,
                    brand == null ? "" : brand.id,
                    null));
        }

        // 3. Add Refresh Vehicle Status when a widget card is bound and budget allows.
        if (hasSelectedBrand && hasWidgetCard && planned.size() < MAX_VISIBLE_SHORTCUTS) {
            planned.add(new PlannedShortcut(
                    ID_REFRESH,
                    Kind.REFRESH,
                    "刷新车况",
                    brand != null ? truncateLabel("刷新" + brand.name + "车况", 25) : "刷新最新车况",
                    R.drawable.ic_garage,
                    brand == null ? "" : brand.id,
                    null));
        }

        // 4. Add Car Ledger quick entry if within the 4-shortcut ceiling.
        if (planned.size() < MAX_VISIBLE_SHORTCUTS) {
            planned.add(new PlannedShortcut(
                    ID_LEDGER,
                    Kind.LEDGER,
                    "记一笔账",
                    "打开用车账本记账",
                    R.drawable.ic_ledger_add,
                    "",
                    null));
        }

        return List.copyOf(planned);
    }

    private static String actionShortLabel(BrandConfig brand, CarAction action) {
        if (brand != null && brand.controls != null && brand.controls.isIconButtons()) {
            String custom = brand.controls.actionLabels().get(action);
            if (custom != null && !custom.isBlank()) return custom.trim();
        }
        return action.label;
    }

    static String truncateLabel(String raw, int maxCodePoints) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.codePointCount(0, trimmed.length()) <= maxCodePoints) return trimmed;
        int endIndex = trimmed.offsetByCodePoints(0, maxCodePoints);
        return trimmed.substring(0, endIndex);
    }

    static void sync(Context context, GarageApp app) {
        if (context == null || app == null) return;
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) return;
        try {
            Intent launcher = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (launcher == null || launcher.getComponent() == null) return;
            ComponentName activityComponent = launcher.getComponent();

            boolean hasBrand = !app.needsBrandSelection();
            boolean hasCard = hasBrand && app.widgets != null && app.widgets.primary() != null;
            Map<CarAction, BrandAdapter.Control> controls = hasCard ? app.widgets.resolve() : Map.of();
            List<PlannedShortcut> planned = planShortcuts(
                    hasBrand,
                    app.brand,
                    hasCard,
                    app.isArmed(),
                    controls,
                    app.oppoEnabled());

            Set<String> activeIds = new HashSet<>();
            List<ShortcutInfo> infos = new ArrayList<>(planned.size());
            int rank = 0;
            for (PlannedShortcut item : planned) {
                activeIds.add(item.id());
                infos.add(new ShortcutInfo.Builder(context, item.id())
                        .setActivity(activityComponent)
                        .setRank(rank++)
                        .setShortLabel(item.shortLabel())
                        .setLongLabel(item.longLabel())
                        .setIcon(Icon.createWithResource(context, item.iconRes()))
                        .setIntent(buildIntent(context, item))
                        .build());
            }

            manager.setDynamicShortcuts(infos);

            // Reconcile pinned shortcuts: re-enable active ones and disable stale/switched-brand ones.
            List<String> toEnable = new ArrayList<>();
            List<String> toDisable = new ArrayList<>();
            for (ShortcutInfo pinned : manager.getPinnedShortcuts()) {
                String id = pinned.getId();
                if (activeIds.contains(id)) {
                    if (!pinned.isEnabled()) toEnable.add(id);
                } else if (id.equals(ID_OPPO_CONFIRM) || id.equals(ID_REFRESH) || id.startsWith(CONTROL_ID_PREFIX)) {
                    if (pinned.isEnabled()) toDisable.add(id);
                }
            }
            if (!toEnable.isEmpty()) manager.enableShortcuts(toEnable);
            if (!toDisable.isEmpty()) manager.disableShortcuts(toDisable);
        } catch (RuntimeException unavailable) {
            Log.i("LauncherShortcuts", "Launcher shortcuts unavailable");
        }
    }

    private static Intent buildIntent(Context context, PlannedShortcut item) {
        Intent base = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return switch (item.kind()) {
            case OPPO_CONFIRM -> base.setAction(MainActivity.SHOW_OPPO_CONFIRMATION);
            case REFRESH -> base.setAction(ACTION_SHORTCUT_REFRESH);
            case LEDGER -> base.setAction(ACTION_SHORTCUT_LEDGER);
            case CAR_CONTROL -> base.setAction(ACTION_SHORTCUT_CONTROL)
                    .putExtra(EXTRA_BRAND_ID, item.brandId())
                    .putExtra(EXTRA_CAR_ACTION_ID, item.carAction().id);
        };
    }
}
