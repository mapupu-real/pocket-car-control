package com.otrong.carcontrol.phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;

/** Builds the BLE state payload from the parsed widget snapshot. */
final class BleStateBuilder {
    static final List<String> GALAXY_SLOTS = List.of(
            "wgFun1Container", "wgFun2Container", "wgFun3Container", "wgFun4Container");

    private BleStateBuilder() {}

    static String build(VehicleStatus status, Map<CarAction, BrandAdapter.Control> controls,
                        List<String> slots, long publishedAt) {
        return build(status, controls, slots, publishedAt, null);
    }

    static String build(VehicleStatus status, Map<CarAction, BrandAdapter.Control> controls,
                        List<String> slots, long publishedAt, String requestId) {
        return build(status, controls, slots, publishedAt, requestId, false);
    }

    static String build(VehicleStatus status, Map<CarAction, BrandAdapter.Control> controls,
                        List<String> slots, long publishedAt, String requestId, boolean cached) {
        VehicleStatus current = status == null ? VehicleStatus.EMPTY : status;
        JSONObject root = new JSONObject();
        try {
            root.put("rangeKm", current.totalKm() == null ? JSONObject.NULL : current.totalKm());
            root.put("batteryPercent", current.electricPercent() == null ? JSONObject.NULL : current.electricPercent());
            String motion = current.motion() == null ? "" : current.motion();
            root.put("parked", "已驻车".equals(motion));
            root.put("motion", motion);
            JSONArray slotArray = new JSONArray();
            List<String> slotList = slots == null || slots.isEmpty() ? GALAXY_SLOTS : slots;
            for (String slot : slotList) {
                slotArray.put(slotJson(slot, controls));
            }
            root.put("slots", slotArray);
            root.put("widgetUpdatedAt", current.updatedAt() > 0 ? current.updatedAt() : JSONObject.NULL);
            root.put("widgetUpdatedLabel", current.updatedLabel() == null ? "" : current.updatedLabel());
            root.put("publishedAt", publishedAt);
            root.put("readAt", publishedAt);
            root.put("cached", cached);
            if (requestId != null) root.put("requestId", requestId);
        } catch (Exception ignored) {
            // JSONObject.put with primitive/null values above cannot fail for valid keys.
        }
        return root.toString();
    }

    private static JSONObject slotJson(String slot, Map<CarAction, BrandAdapter.Control> controls) {
        JSONObject entry = new JSONObject();
        try {
            entry.put("slot", slot);
            BrandAdapter.Control selected = null;
            CarAction selectedAction = null;
            if (controls != null) {
                for (Map.Entry<CarAction, BrandAdapter.Control> candidate : controls.entrySet()) {
                    BrandAdapter.Control control = candidate.getValue();
                    if (control == null || control.target() == null) continue;
                    if (!slot.equals(control.target().slot())) continue;
                    if (selected == null || (control.ready() && !selected.ready())) {
                        selected = control;
                        selectedAction = candidate.getKey();
                    }
                }
            }
            if (selected == null) {
                entry.put("action", JSONObject.NULL);
                entry.put("label", "");
                entry.put("direction", JSONObject.NULL);
                entry.put("ready", false);
                return entry;
            }
            BrandAdapter.Target target = selected.target();
            entry.put("action", selectedAction == null ? JSONObject.NULL : selectedAction.id);
            entry.put("label", target.title() == null ? "" : target.title());
            ControlDirection direction = selected.wearDirection() != null
                    ? selected.wearDirection() : target.direction();
            entry.put("direction", direction == null ? JSONObject.NULL : direction.id);
            entry.put("ready", selected.ready());
        } catch (Exception ignored) {
            // Keys above are non-null literals; slots remain best effort.
        }
        return entry;
    }
}
