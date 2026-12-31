package dev.phoneserver

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Automation engine — Android side (v1.3 W2, CM-01): reads phone state for triggers and
 * conditions and executes actions. Pure matching, schemas and validation live in
 * [AutomationCore] (zero Android imports, JVM-tested).
 */
object AutomationAndroid {

    /** Load rules from Config */
    fun loadRules(cfg: Config): List<JSONObject> = AutomationCore.parseRules(cfg.automationRules)

    /** Save rules to Config */
    fun saveRules(cfg: Config, rules: List<JSONObject>) {
        cfg.automationRules = AutomationCore.serializeRules(rules)
    }

    private fun nowHm(): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())

    private fun batteryPercent(ctx: Context): Int {
        val intent = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val current = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (current >= 0 && scale > 0) current * 100 / scale else -1
    }

    private fun isCharging(ctx: Context): Boolean {
        val intent = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
    }

    /** Current Wi-Fi connection state: (connected, ssid without quotes). */
    private fun wifiState(ctx: Context): Pair<Boolean, String> {
        val wifiManager = ctx.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        val info = try { wifiManager?.connectionInfo } catch (_: SecurityException) { null }
        val ssid = info?.ssid?.replace("\"", "").orEmpty()
        val connected = info != null && info.networkId != -1 && info.ssid != null
        return Pair(connected, ssid)
    }

    private fun bluetoothConnected(ctx: Context): Boolean {
        val btManager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val adapter = btManager?.adapter
        return try {
            val granted = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
            } else {
                ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            granted && adapter?.isEnabled == true && adapter.bondedDevices?.isNotEmpty() == true
        } catch (_: SecurityException) {
            false
        }
    }

    /** Check if a trigger matches current state */
    fun checkTrigger(ctx: Context, trigger: JSONObject): Boolean {
        val config = trigger.optJSONObject("config") ?: JSONObject()
        return when (trigger.optString("type")) {
            AutomationCore.TRIGGER_TIME -> config.optString("time") == nowHm()
            AutomationCore.TRIGGER_BATTERY ->
                AutomationCore.batteryMatches(batteryPercent(ctx), config.optInt("level", -1), config.optString("op", "<="))
            AutomationCore.TRIGGER_CHARGING -> isCharging(ctx) == config.optBoolean("charging", true)
            AutomationCore.TRIGGER_WIFI -> {
                val (connected, ssid) = wifiState(ctx)
                AutomationCore.wifiMatches(connected, ssid, config.optBoolean("connected", true), config.optString("ssid", ""))
            }
            AutomationCore.TRIGGER_BLUETOOTH -> bluetoothConnected(ctx) == config.optBoolean("connected", true)
            AutomationCore.TRIGGER_BOOT -> true // Handled by BootReceiver
            AutomationCore.TRIGGER_APP_OPEN -> {
                val pkg = config.optString("package", "")
                pkg.isNotBlank() && isAppRunning(ctx, pkg)
            }
            AutomationCore.TRIGGER_APP_CLOSE -> {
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
            if (!checkCondition(ctx, conditions.getJSONObject(i))) return false
        }
        return true
    }

    private fun checkCondition(ctx: Context, cond: JSONObject): Boolean {
        val config = cond.optJSONObject("config") ?: JSONObject()
        return when (cond.optString("type")) {
            AutomationCore.COND_TIME_RANGE -> AutomationCore.timeRangeMatches(
                nowHm(), config.optString("start", "00:00"), config.optString("end", "23:59"))
            AutomationCore.COND_BATTERY_LEVEL ->
                AutomationCore.batteryMatches(batteryPercent(ctx), config.optInt("level", -1), config.optString("op", "<="))
            AutomationCore.COND_CHARGING -> isCharging(ctx) == config.optBoolean("charging", true)
            AutomationCore.COND_WIFI_CONNECTED -> {
                val (connected, ssid) = wifiState(ctx)
                AutomationCore.wifiMatches(connected, ssid, config.optBoolean("connected", true), config.optString("ssid", ""))
            }
            AutomationCore.COND_BLUETOOTH_CONNECTED -> bluetoothConnected(ctx) == config.optBoolean("connected", true)
            AutomationCore.COND_APP_RUNNING -> {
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
                    AutomationCore.ACTION_TOGGLE_WIFI -> phoneControl.setWifi(config.optBoolean("enabled", true)).first
                    AutomationCore.ACTION_TOGGLE_BLUETOOTH -> phoneControl.setBluetooth(config.optBoolean("enabled", true)).first
                    AutomationCore.ACTION_TOGGLE_HOTSPOT -> phoneControl.setHotspot(config.optBoolean("enabled", true)).first
                    AutomationCore.ACTION_TOGGLE_AIRPLANE -> phoneControl.setAirplaneMode(config.optBoolean("enabled", true)).first
                    AutomationCore.ACTION_TOGGLE_LOCATION -> phoneControl.setLocation(config.optBoolean("enabled", true)).first
                    AutomationCore.ACTION_SET_BRIGHTNESS -> phoneControl.setBrightness(config.optInt("value", 128)).first
                    AutomationCore.ACTION_SET_VOLUME -> phoneControl.setVolume(config.optInt("stream", 3), config.optInt("level", 50)).first
                    AutomationCore.ACTION_SET_DND -> phoneControl.setDnd(config.optInt("mode", 0)).first
                    AutomationCore.ACTION_SET_ROTATION -> phoneControl.setRotation(config.optBoolean("enabled", true)).first
                    AutomationCore.ACTION_SET_TIMEOUT -> phoneControl.setScreenTimeout(config.optLong("ms", 30000)).first
                    AutomationCore.ACTION_START_APP -> phoneControl.openApp(config.getString("package"))
                    AutomationCore.ACTION_STOP_APP -> phoneControl.stopApp(config.getString("package")).first
                    AutomationCore.ACTION_CLEAR_CACHE -> phoneControl.clearCache(config.getString("package")).first
                    AutomationCore.ACTION_SEND_NOTIFICATION -> {
                        sendNotification(ctx, config.optString("title", "Automation"), config.optString("message", ""), ruleId)
                        true
                    }
                    AutomationCore.ACTION_RUN_SHELL -> {
                        ShizukuBridge.exec(config.getString("command"))?.ok == true
                    }
                    AutomationCore.ACTION_HTTP_REQUEST -> {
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
                    AutomationCore.ACTION_SET_VARIABLE -> {
                        val key = config.getString("key")
                        val value = config.optString("value", "")
                        val cfg = Config(ctx)
                        cfg.automationVars = cfg.automationVars + " $key=$value"
                        true
                    }
                    AutomationCore.ACTION_POWER_PROFILE -> {
                        Power.apply(ctx, config.getString("profile")).optJSONArray("failed")?.length() == 0
                    }
                    AutomationCore.ACTION_LOCK_SCREEN -> phoneControl.lockNow().first
                    AutomationCore.ACTION_TAKE_SCREENSHOT -> phoneControl.takeScreenshot().first
                    AutomationCore.ACTION_TTS -> {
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
                    AutomationCore.ACTION_VIBRATE -> {
                        val vibrator = ctx.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
                        val pattern = config.optJSONArray("pattern")?.let { arr ->
                            val result = LongArray(arr.length())
                            for (j in 0 until arr.length()) result[j] = arr.getLong(j)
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
                    AutomationCore.ACTION_MEDIA_PLAY -> mediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
                    AutomationCore.ACTION_MEDIA_PAUSE -> mediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)
                    AutomationCore.ACTION_MEDIA_NEXT -> mediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
                    AutomationCore.ACTION_MEDIA_PREV -> mediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    else -> false
                }
            } catch (_: Exception) {
                false
            }
            results.add(Pair(type, success))
        }
        return results
    }

    private fun mediaKey(ctx: Context, keyCode: Int): Boolean {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
            Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
        ctx.sendOrderedBroadcast(intent, null)
        return true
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

    /** Evaluate all rules — call from scheduler */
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
