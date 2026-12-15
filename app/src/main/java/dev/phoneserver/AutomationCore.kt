package dev.phoneserver

import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.system.Os
import android.system.OsConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Automation engine — Tasker-like rules for the phone.
 * A rule has: trigger(s) → condition(s) → action(s)
 * Stored as JSON in Config, executed by a lightweight scheduler.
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

    /** Load rules from Config */
    fun loadRules(cfg: Config): List<JSONObject> {
        val json = cfg.automationRules
        if (json.isBlank()) return emptyList()
        try {
            val arr = JSONArray(json)
            val list = mutableListOf<JSONObject>()
            for (i in 0 until arr.length()) list.add(arr.getJSONObject(i))
            return list
        } catch (_: Exception) {
            return emptyList()
        }
    }

    /** Save rules to Config */
    fun saveRules(cfg: Config, rules: List<JSONObject>) {
        val arr = JSONArray()
        rules.forEach { arr.put(it) }
        cfg.automationRules = arr.toString()
    }

    /** Check if a trigger matches current state */
    fun checkTrigger(ctx: Context, trigger: JSONObject): Boolean {
        val type = trigger.optString("type")
        val config = trigger.optJSONObject("config") ?: JSONObject()
        return when (type) {
            TRIGGER_TIME -> {
                val time = config.optString("time") // HH:mm
                val now = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                time == now
            }
            TRIGGER_BATTERY -> {
                val level = config.optInt("level", -1)
                val op = config.optString("op", "<=") // <=, >=, ==
                val intent = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val current = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (current >= 0) current * 100 / scale else -1
                when (op) {
                    "<=" -> pct <= level
                    ">=" -> pct >= level
                    "==" -> pct == level
                    else -> false
                }
            }
            TRIGGER_CHARGING -> {
                val charging = config.optBoolean("charging", true)
                val intent = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
                val isCharging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                                 status == android.os.BatteryManager.BATTERY_STATUS_FULL
                isCharging == charging
            }
            TRIGGER_WIFI -> {
                val connected = config.optBoolean("connected", true)
                val ssid = config.optString("ssid", "")
                val wifiManager = ctx.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                val info = wifiManager.connectionInfo
                val isConnected = info?.networkId != -1 && info?.ssid != null
                if (!connected) return !isConnected
                if (ssid.isNotBlank()) return info?.ssid?.replace("\"", "") == ssid
                isConnected
            }
            TRIGGER_BLUETOOTH -> {
                val connected = config.optBoolean("connected", true)
                val btManager = ctx.getSystemService(android.content.Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
                val adapter = btManager?.adapter
                val isConnected = try {
                    val granted = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    } else {
                        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    }
                    granted && adapter?.isEnabled == true && adapter.bondedDevices?.isNotEmpty() == true
                } catch (e: SecurityException) {
                    false
                }
                connected == isConnected
            }
            TRIGGER_BOOT -> true // Handled by BootReceiver
            TRIGGER_APP_OPEN -> {
                val pkg = config.optString("package", "")
                pkg.isNotBlank() && isAppRunning(ctx, pkg)
            }
            TRIGGER_APP_CLOSE -> {
                val pkg = config.optString("package", "")
                pkg.isNotBlank() && !isAppRunning(ctx, pkg)
            }
            else -> false
        }
    }

    private fun isAppRunning(ctx: Context, pkg: String): Boolean {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        val processes = am.runningAppProcesses
        return processes?.any { it.processName == pkg } == true
    }

    /** Check if all conditions match */
    fun checkConditions(ctx: Context, conditions: JSONArray): Boolean {
        for (i in 0 until conditions.length()) {
            val cond = conditions.getJSONObject(i)
            if (!checkCondition(ctx, cond)) return false
        }
        return true
    }

    private fun checkCondition(ctx: Context, cond: JSONObject): Boolean {
        val type = cond.optString("type")
        val config = cond.optJSONObject("config") ?: JSONObject()
        return when (type) {
            COND_TIME_RANGE -> {
                val start = config.optString("start", "00:00")
                val end = config.optString("end", "23:59")
                val now = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                now >= start && now <= end
            }
            COND_BATTERY_LEVEL -> {
                val level = config.optInt("level", -1)
                val op = config.optString("op", "<=")
                val intent = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val current = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (current >= 0) current * 100 / scale else -1
                when (op) {
                    "<=" -> pct <= level
                    ">=" -> pct >= level
                    "==" -> pct == level
                    else -> false
                }
            }
            COND_CHARGING -> {
                val charging = config.optBoolean("charging", true)
                val intent = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
                val isCharging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                                 status == android.os.BatteryManager.BATTERY_STATUS_FULL
                isCharging == charging
            }
            COND_WIFI_CONNECTED -> {
                val connected = config.optBoolean("connected", true)
                val ssid = config.optString("ssid", "")
                val wifiManager = ctx.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                val info = wifiManager.connectionInfo
                val isConnected = info?.networkId != -1 && info?.ssid != null
                if (!connected) return !isConnected
                if (ssid.isNotBlank()) return info?.ssid?.replace("\"", "") == ssid
                isConnected
            }
            COND_APP_RUNNING -> {
                val pkg = config.optString("package", "")
                pkg.isNotBlank() && isAppRunning(ctx, pkg)
            }
            else -> true
        }
    }

    /** Execute actions for a rule */
    fun executeActions(ctx: Context, actions: JSONArray, ruleId: String): List<Pair<String, Boolean>> {
        val results = mutableListOf<Pair<String, Boolean>>()
        val phoneControl = PhoneControl(ctx)
        for (i in 0 until actions.length()) {
            val action = actions.getJSONObject(i)
            val type = action.optString("type")
            val config = action.optJSONObject("config") ?: JSONObject()
            val success = try {
                when (type) {
                    ACTION_TOGGLE_WIFI -> phoneControl.setWifi(config.optBoolean("enabled", true)).first
                    ACTION_TOGGLE_BLUETOOTH -> phoneControl.setBluetooth(config.optBoolean("enabled", true)).first
                    ACTION_TOGGLE_HOTSPOT -> phoneControl.setHotspot(config.optBoolean("enabled", true)).first
                    ACTION_TOGGLE_AIRPLANE -> phoneControl.setAirplaneMode(config.optBoolean("enabled", true)).first
                    ACTION_TOGGLE_LOCATION -> phoneControl.setLocation(config.optBoolean("enabled", true)).first
                    ACTION_SET_BRIGHTNESS -> phoneControl.setBrightness(config.optInt("value", 128)).first
                    ACTION_SET_VOLUME -> phoneControl.setVolume(config.optInt("stream", 3), config.optInt("level", 50)).first
                    ACTION_SET_DND -> phoneControl.setDnd(config.optInt("mode", 0)).first
                    ACTION_SET_ROTATION -> phoneControl.setRotation(config.optBoolean("enabled", true)).first
                    ACTION_SET_TIMEOUT -> phoneControl.setScreenTimeout(config.optLong("ms", 30000)).first
                    ACTION_START_APP -> phoneControl.openApp(config.getString("package"))
                    ACTION_STOP_APP -> phoneControl.stopApp(config.getString("package")).first
                    ACTION_CLEAR_CACHE -> phoneControl.clearCache(config.getString("package")).first
                    ACTION_SEND_NOTIFICATION -> {
                        sendNotification(ctx, config.optString("title", "Automation"), config.optString("message", ""), ruleId)
                        true
                    }
                    ACTION_RUN_SHELL -> {
                        ShizukuBridge.exec(config.getString("command"))?.ok == true
                    }
                    ACTION_HTTP_REQUEST -> {
                        // Simple HTTP request
                        val url = config.getString("url")
                        val method = config.optString("method", "GET")
                        val body = config.optString("body", "")
                        val headers = config.optJSONObject("headers") ?: JSONObject()
                        try {
                            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                            conn.requestMethod = method
                            headers.keys().forEach { k -> conn.setRequestProperty(k, headers.getString(k)) }
                            conn.doOutput = body.isNotBlank()
                            if (body.isNotBlank()) conn.outputStream.use { it.write(body.toByteArray()) }
                            conn.responseCode in 200..299
                        } catch (_: Exception) { false }
                    }
                    ACTION_SET_VARIABLE -> {
                        // Store in Config or local storage
                        val key = config.getString("key")
                        val value = config.optString("value", "")
                        Config(ctx).automationVars = Config(ctx).automationVars + " $key=$value"
                        true
                    }
                    ACTION_POWER_PROFILE -> {
                        Power.apply(ctx, config.getString("profile")).optJSONArray("failed")?.length() == 0
                    }
                    ACTION_LOCK_SCREEN -> phoneControl.lockNow().first
                    ACTION_TAKE_SCREENSHOT -> phoneControl.takeScreenshot().first
                    ACTION_TTS -> {
                        // Use Android TTS
                        val text = config.getString("text")
                        val tts = android.speech.tts.TextToSpeech(ctx, object : android.speech.tts.TextToSpeech.OnInitListener {
                            override fun onInit(status: Int) {
                                if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                                    (this as android.speech.tts.TextToSpeech).speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "automation")
                                }
                            }
                        })
                        true
                    }
                    ACTION_VIBRATE -> {
                        val vibrator = ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE) as android.os.Vibrator
                        val pattern = config.optJSONArray("pattern")?.let { arr ->
                            val result = LongArray(arr.length())
                            for (i in 0 until arr.length()) result[i] = arr.getLong(i)
                            result
                        } ?: longArrayOf(0, 100, 50, 100)
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            vibrator.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1))
                        } else {
                            @Suppress("DEPRECATION")
                            vibrator.vibrate(pattern, -1)
                        }
                        true
                    }
                    ACTION_MEDIA_PLAY -> {
                        val intent = Intent(android.content.Intent.ACTION_MEDIA_BUTTON).putExtra(android.content.Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
                        ctx.sendOrderedBroadcast(intent, null)
                        true
                    }
                    ACTION_MEDIA_PAUSE -> {
                        val intent = Intent(android.content.Intent.ACTION_MEDIA_BUTTON).putExtra(android.content.Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE))
                        ctx.sendOrderedBroadcast(intent, null)
                        true
                    }
                    ACTION_MEDIA_NEXT -> {
                        val intent = Intent(android.content.Intent.ACTION_MEDIA_BUTTON).putExtra(android.content.Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_NEXT))
                        ctx.sendOrderedBroadcast(intent, null)
                        true
                    }
                    ACTION_MEDIA_PREV -> {
                        val intent = Intent(android.content.Intent.ACTION_MEDIA_BUTTON).putExtra(android.content.Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                        ctx.sendOrderedBroadcast(intent, null)
                        true
                    }
                    else -> false
                }
            } catch (e: Exception) {
                false
            }
            results.add(Pair(type, success))
        }
        return results
    }

    private fun sendNotification(ctx: Context, title: String, message: String, ruleId: String) {
        // One silent/policy decision for every notifier (NotifyPolicyCore wave 10); channel kept.
        val decision = Notify.decideFor(ctx, "automation", NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.Severity.WARNING)
        if (!decision.notify) return
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val channelId = "automation"
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(channelId, "Automation", android.app.NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(channel)
        }
        val intent = Intent(ctx, android.content.pm.PackageManager::class.java)
        val pi = android.app.PendingIntent.getActivity(ctx, 0, intent, android.app.PendingIntent.FLAG_IMMUTABLE)
        val builder = android.app.Notification.Builder(ctx, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(pi)
            .setAutoCancel(true)
        nm.notify(ruleId.hashCode(), builder.build())
    }

    /** Evaluate all rules - call from scheduler */
    fun evaluateAll(ctx: Context) {
        val cfg = Config(ctx)
        val rules = loadRules(cfg)
        for (rule in rules) {
            if (!rule.optBoolean("enabled", true)) continue
            val triggers = rule.optJSONArray("triggers") ?: continue
            var triggered = false
            for (i in 0 until triggers.length()) {
                if (checkTrigger(ctx, triggers.getJSONObject(i))) {
                    triggered = true
                    break
                }
            }
            if (!triggered) continue
            val conditions = rule.optJSONArray("conditions")
            if (conditions != null && conditions.length() > 0 && !checkConditions(ctx, conditions)) continue
            val actions = rule.optJSONArray("actions") ?: continue
            executeActions(ctx, actions, rule.optString("id"))
        }
    }
}