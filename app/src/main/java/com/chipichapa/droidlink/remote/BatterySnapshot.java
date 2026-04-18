package com.chipichapa.droidlink.remote;

import android.content.Intent;
import android.os.BatteryManager;

import org.json.JSONException;
import org.json.JSONObject;

final class BatterySnapshot {
    private final int level;
    private final int scale;
    private final int percent;
    private final int status;
    private final int plugged;
    private final int health;
    private final int voltageMillivolts;
    private final int temperatureTenthsCelsius;
    private final boolean present;
    private final String technology;

    private BatterySnapshot(
            int level,
            int scale,
            int percent,
            int status,
            int plugged,
            int health,
            int voltageMillivolts,
            int temperatureTenthsCelsius,
            boolean present,
            String technology
    ) {
        this.level = level;
        this.scale = scale;
        this.percent = percent;
        this.status = status;
        this.plugged = plugged;
        this.health = health;
        this.voltageMillivolts = voltageMillivolts;
        this.temperatureTenthsCelsius = temperatureTenthsCelsius;
        this.present = present;
        this.technology = technology;
    }

    static BatterySnapshot unknown() {
        return new BatterySnapshot(
                -1,
                -1,
                -1,
                BatteryManager.BATTERY_STATUS_UNKNOWN,
                0,
                BatteryManager.BATTERY_HEALTH_UNKNOWN,
                -1,
                -1,
                false,
                ""
        );
    }

    static BatterySnapshot fromIntent(Intent intent) {
        if (intent == null) {
            return unknown();
        }

        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int percent = -1;
        if (level >= 0 && scale > 0) {
            percent = Math.round((level * 100f) / scale);
        }

        return new BatterySnapshot(
                level,
                scale,
                percent,
                intent.getIntExtra(
                        BatteryManager.EXTRA_STATUS,
                        BatteryManager.BATTERY_STATUS_UNKNOWN
                ),
                intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                intent.getIntExtra(
                        BatteryManager.EXTRA_HEALTH,
                        BatteryManager.BATTERY_HEALTH_UNKNOWN
                ),
                intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1),
                intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1),
                intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false),
                intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
        );
    }

    JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("level", level);
        json.put("scale", scale);
        json.put("percent", percent);
        json.put("status", statusToString(status));
        json.put("statusCode", status);
        json.put("plugged", pluggedToString(plugged));
        json.put("pluggedCode", plugged);
        json.put("charging", isCharging());
        json.put("health", healthToString(health));
        json.put("healthCode", health);
        json.put("voltageMillivolts", voltageMillivolts);
        json.put("temperatureTenthsCelsius", temperatureTenthsCelsius);
        json.put("present", present);
        json.put("technology", technology == null ? "" : technology);
        return json;
    }

    String statusAndValueKey() {
        return percent + ":" + status + ":" + plugged;
    }

    private boolean isCharging() {
        return status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
    }

    private static String statusToString(int status) {
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                return "charging";
            case BatteryManager.BATTERY_STATUS_DISCHARGING:
                return "discharging";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING:
                return "not_charging";
            case BatteryManager.BATTERY_STATUS_FULL:
                return "full";
            case BatteryManager.BATTERY_STATUS_UNKNOWN:
            default:
                return "unknown";
        }
    }

    private static String pluggedToString(int plugged) {
        if ((plugged & BatteryManager.BATTERY_PLUGGED_AC) != 0) {
            return "ac";
        }
        if ((plugged & BatteryManager.BATTERY_PLUGGED_USB) != 0) {
            return "usb";
        }
        if ((plugged & BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0) {
            return "wireless";
        }
        return "none";
    }

    private static String healthToString(int health) {
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD:
                return "good";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                return "overheat";
            case BatteryManager.BATTERY_HEALTH_DEAD:
                return "dead";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:
                return "over_voltage";
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE:
                return "unspecified_failure";
            case BatteryManager.BATTERY_HEALTH_COLD:
                return "cold";
            case BatteryManager.BATTERY_HEALTH_UNKNOWN:
            default:
                return "unknown";
        }
    }
}
