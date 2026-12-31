package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Automation rules — pure part (schemas, validation, time/battery/SSID matching).
 *
 * Zero Android imports so the JVM tests in AutomationCoreTest.kt can exercise it
 * (v1.3 W2, CM-01). The Android side (trigger reading, action execution, scheduler)
 * lives in [AutomationAndroid].
 */
object AutomationCore {

    // Trigger types
    const val TRIGGER_TIME = "time"
    const val TRIGGER_BATTERY = "battery"
    const val TRIGGER_CHARGING = "charging"
    const val TRIGGER_WIFI = "wifi"
    const val TRIGGER_BLUETOOTH = "bluetooth"
    const val TRIGGER_LOCATION = "location"
    const val TRIGGER_APP_OPEN = "app_open"
    const val TRIGGER_APP_CLOSE = "app_close"
    const val TRIGGER_NETWORK = "network"
    const val TRIGGER_BOOT = "boot"
    const val TRIGGER_SHORTCUT = "shortcut"
    const val TRIGGER_MQTT = "mqtt"
    const val TRIGGER_WEBHOOK = "webhook"
    const val TRIGGER_SMS = "sms"
    const val TRIGGER_CALL = "call"

    // Condition types
    const val COND_TIME_RANGE = "time_range"
    const val COND_BATTERY_LEVEL = "battery_level"
    const val COND_CHARGING = "charging"
    const val COND_WIFI_CONNECTED = "wifi_connected"
    const val COND_BLUETOOTH_CONNECTED = "bluetooth_connected"
    const val COND_APP_RUNNING = "app_running"
    const val COND_NETWORK_TYPE = "network_type"
    const val COND_DAY_OF_WEEK = "day_of_week"
    const val COND_VARIABLE = "variable"

    // Action types
    const val ACTION_TOGGLE_WIFI = "toggle_wifi"
    const val ACTION_TOGGLE_BLUETOOTH = "toggle_bluetooth"
    const val ACTION_TOGGLE_HOTSPOT = "toggle_hotspot"
    const val ACTION_TOGGLE_AIRPLANE = "toggle_airplane"
    const val ACTION_TOGGLE_LOCATION = "toggle_location"
    const val ACTION_SET_BRIGHTNESS = "set_brightness"
    const val ACTION_SET_VOLUME = "set_volume"
    const val ACTION_SET_DND = "set_dnd"
    const val ACTION_SET_ROTATION = "set_rotation"
    const val ACTION_SET_TIMEOUT = "set_timeout"
    const val ACTION_START_APP = "start_app"
    const val ACTION_STOP_APP = "stop_app"
    const val ACTION_CLEAR_CACHE = "clear_cache"
    const val ACTION_SEND_NOTIFICATION = "send_notification"
    const val ACTION_RUN_SHELL = "run_shell"
    const val ACTION_HTTP_REQUEST = "http_request"
    const val ACTION_MQTT_PUBLISH = "mqtt_publish"
    const val ACTION_SET_VARIABLE = "set_variable"
    const val ACTION_POWER_PROFILE = "power_profile"
    const val ACTION_LOCK_SCREEN = "lock_screen"
    const val ACTION_TAKE_SCREENSHOT = "take_screenshot"
    const val ACTION_TTS = "tts"
    const val ACTION_VIBRATE = "vibrate"
    const val ACTION_MEDIA_PLAY = "media_play"
    const val ACTION_MEDIA_PAUSE = "media_pause"
    const val ACTION_MEDIA_NEXT = "media_next"
    const val ACTION_MEDIA_PREV = "media_prev"

    /** Schema for a single rule */
    fun ruleSchema(): JSONObject {
        return JSONObject().put("type", "object").put("properties", JSONObject()
            .put("id", JSONObject().put("type", "string").put("description", "Unique rule ID"))
            .put("name", JSONObject().put("type", "string").put("description", "Display name"))
            .put("enabled", JSONObject().put("type", "boolean").put("default", true))
            .put("triggers", JSONObject().put("type", "array").put("items", triggerSchema()).put("minItems", 1))
            .put("conditions", JSONObject().put("type", "array").put("items", conditionSchema()))
            .put("actions", JSONObject().put("type", "array").put("items", actionSchema()).put("minItems", 1))
            .put("description", JSONObject().put("type", "string"))
        ).put("required", JSONArray().put("id").put("name").put("triggers").put("actions"))
    }

    fun triggerSchema(): JSONObject {
        return JSONObject().put("type", "object").put("properties", JSONObject()
            .put("type", JSONObject().put("type", "string").put("enum", JSONArray()
                .put(TRIGGER_TIME).put(TRIGGER_BATTERY).put(TRIGGER_CHARGING)
                .put(TRIGGER_WIFI).put(TRIGGER_BLUETOOTH).put(TRIGGER_LOCATION)
                .put(TRIGGER_APP_OPEN).put(TRIGGER_APP_CLOSE).put(TRIGGER_NETWORK)
                .put(TRIGGER_BOOT).put(TRIGGER_SHORTCUT).put(TRIGGER_MQTT)
                .put(TRIGGER_WEBHOOK).put(TRIGGER_SMS).put(TRIGGER_CALL)
            ))
            .put("config", JSONObject().put("type", "object"))
        ).put("required", JSONArray().put("type"))
    }

    fun conditionSchema(): JSONObject {
        return JSONObject().put("type", "object").put("properties", JSONObject()
            .put("type", JSONObject().put("type", "string").put("enum", JSONArray()
                .put(COND_TIME_RANGE).put(COND_BATTERY_LEVEL).put(COND_CHARGING)
                .put(COND_WIFI_CONNECTED).put(COND_BLUETOOTH_CONNECTED).put(COND_APP_RUNNING)
                .put(COND_NETWORK_TYPE).put(COND_DAY_OF_WEEK).put(COND_VARIABLE)
            ))
            .put("config", JSONObject().put("type", "object"))
        ).put("required", JSONArray().put("type"))
    }

    fun actionSchema(): JSONObject {
        return JSONObject().put("type", "object").put("properties", JSONObject()
            .put("type", JSONObject().put("type", "string").put("enum", JSONArray()
                .put(ACTION_TOGGLE_WIFI).put(ACTION_TOGGLE_BLUETOOTH).put(ACTION_TOGGLE_HOTSPOT)
                .put(ACTION_TOGGLE_AIRPLANE).put(ACTION_TOGGLE_LOCATION).put(ACTION_SET_BRIGHTNESS)
                .put(ACTION_SET_VOLUME).put(ACTION_SET_DND).put(ACTION_SET_ROTATION)
                .put(ACTION_SET_TIMEOUT).put(ACTION_START_APP).put(ACTION_STOP_APP)
                .put(ACTION_CLEAR_CACHE).put(ACTION_SEND_NOTIFICATION).put(ACTION_RUN_SHELL)
                .put(ACTION_HTTP_REQUEST).put(ACTION_MQTT_PUBLISH).put(ACTION_SET_VARIABLE)
                .put(ACTION_POWER_PROFILE).put(ACTION_LOCK_SCREEN).put(ACTION_TAKE_SCREENSHOT)
                .put(ACTION_TTS).put(ACTION_VIBRATE).put(ACTION_MEDIA_PLAY)
                .put(ACTION_MEDIA_PAUSE).put(ACTION_MEDIA_NEXT).put(ACTION_MEDIA_PREV)
            ))
            .put("config", JSONObject().put("type", "object"))
        ).put("required", JSONArray().put("type"))
    }

    /** Validate a rule */
    fun validateRule(rule: JSONObject): Pair<Boolean, String> {
        try {
            val id = rule.optString("id")
            if (id.isBlank()) return Pair(false, "Rule ID is required")
            val name = rule.optString("name")
            if (name.isBlank()) return Pair(false, "Rule name is required")
            val triggers = rule.optJSONArray("triggers")
            if (triggers == null || triggers.length() == 0) return Pair(false, "At least one trigger required")
            val actions = rule.optJSONArray("actions")
            if (actions == null || actions.length() == 0) return Pair(false, "At least one action required")
            return Pair(true, "Valid")
        } catch (e: Exception) {
            return Pair(false, "Validation error: ${e.message}")
        }
    }

    /** Parses the stored rules JSON; blank or malformed input yields an empty list, never a throw. */
    fun parseRules(json: String): List<JSONObject> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Serializes rules for Config.automationRules. */
    fun serializeRules(rules: List<JSONObject>): String {
        val arr = JSONArray()
        rules.forEach { arr.put(it) }
        return arr.toString()
    }

    /** Battery level comparison (`<=`, `>=`, `==`); a negative pct (unreadable) never matches. */
    fun batteryMatches(pct: Int, level: Int, op: String): Boolean {
        if (pct < 0) return false
        return when (op) {
            "<=" -> pct <= level
            ">=" -> pct >= level
            "==" -> pct == level
            else -> false
        }
    }

    /**
     * "HH:mm" window match. Supports a window that crosses midnight (`22:00`–`06:00`):
     * the earlier plain `now >= start && now <= end` form could never match one.
     */
    fun timeRangeMatches(now: String, start: String, end: String): Boolean = when {
        start <= end -> now >= start && now <= end
        else -> now >= start || now <= end
    }

    /** Wi-Fi trigger/condition test; `wantSsid` empty means any connected network. */
    fun wifiMatches(connected: Boolean, ssid: String, wantConnected: Boolean, wantSsid: String): Boolean {
        if (!wantConnected) return !connected
        if (wantSsid.isNotBlank()) return connected && ssid == wantSsid
        return connected
    }
}
