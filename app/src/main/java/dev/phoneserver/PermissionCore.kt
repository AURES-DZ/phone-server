package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin engine for the Permissions Center (PERM-R1): the matrix of every
 * uses-permission in AndroidManifest.xml plus the special accesses that have no manifest entry,
 * each with its real state, what it is for (EN + AR), how to grant it, Android version
 * applicability, and the Grant-All wizard order.
 *
 * The manifest catalog itself is owned by [PermissionAuditCore] (35 entries, guarded against the
 * manifest by tests/permission-audit.test.cjs): this file adds only the human details, the state
 * rules and the wizard order, so the two lists cannot drift. No Android imports: the UI layer
 * supplies the live checks.
 */
object PermissionCore {

    enum class State { GRANTED, DENIED, NOT_ASKED, RESTRICTED, UNSUPPORTED }

    /** How the user grants it: a runtime dialog, a system settings screen, or app info. */
    enum class Grant { RUNTIME, SETTINGS, APP_INFO, NONE }

    data class Item(
        val name: String,
        val group: String,
        val mandatory: Boolean,
        val state: State,
        val purposeEn: String,
        val purposeAr: String,
        val grant: Grant,
        /** Settings screen id the Android layer maps to an intent (never a raw intent from here). */
        val settings: String = "",
        val minSdk: Int = 1,
        val maxSdk: Int = 10000,
        val runtime: Boolean = false,
        val inWizard: Boolean = true,
    ) {
        val applicable get() = state != State.UNSUPPORTED
        val satisfied get() = state == State.GRANTED

        fun json(): JSONObject = JSONObject()
            .put("name", name).put("group", group).put("mandatory", mandatory)
            .put("state", state.name.lowercase()).put("purpose", JSONObject().put("en", purposeEn).put("ar", purposeAr))
            .put("grant", grant.name.lowercase()).put("settings", settings)
            .put("minSdk", minSdk).put("maxSdk", maxSdk).put("runtime", runtime).put("inWizard", inWizard)
    }

    data class Summary(val total: Int, val granted: Int, val mandatoryMissing: Int, val optionalMissing: Int, val unsupported: Int) {
        fun json(): JSONObject = JSONObject().put("total", total).put("granted", granted)
            .put("mandatoryMissing", mandatoryMissing).put("optionalMissing", optionalMissing).put("unsupported", unsupported)
    }

    /** One vendor's documented background-running screens, plus whether a deep link exists. */
    data class OemGuide(val vendor: String, val title: String, val path: String, val deepLink: Boolean)

    private class Detail(val group: String, val en: String, val ar: String,
                         val grant: Grant = Grant.RUNTIME, val settings: String = "")

    private const val P = "android.permission."

    /** Permissions used by calls/SMS mirroring and guarded telephony (only with device control). */
    val DEVICE_CONTROL: Set<String> = setOf(
        "${P}READ_CALL_LOG", "${P}READ_SMS", "${P}RECEIVE_SMS", "${P}SEND_SMS", "${P}CALL_PHONE", "${P}READ_PHONE_STATE")

    /** Real but not required for the server itself: features degrade honestly without them. */
    private val OPTIONAL: Set<String> = setOf(
        "${P}CAMERA", "${P}RECORD_AUDIO", "${P}FOREGROUND_SERVICE_CAMERA", "${P}FOREGROUND_SERVICE_MICROPHONE",
        "${P}NEARBY_WIFI_DEVICES", "${P}ACCESS_FINE_LOCATION", "${P}ACCESS_COARSE_LOCATION",
        "${P}BLUETOOTH_CONNECT", "${P}USE_BIOMETRIC", "${P}READ_EXTERNAL_STORAGE", "${P}WRITE_EXTERNAL_STORAGE",
        "${P}MANAGE_EXTERNAL_STORAGE", "${P}PACKAGE_USAGE_STATS", "${P}USE_FULL_SCREEN_INTENT",
        "${P}REQUEST_INSTALL_PACKAGES", "${P}REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        "special:overlay", "special:notification_listener", "special:accessibility", "special:exact_alarm",
    )

    private val DETAILS: Map<String, Detail> = mapOf(
        // Camera and microphone
        "${P}CAMERA" to Detail("camera", "Take photos and record video (IPCam, webcam)", "التقاط الصور وتسجيل الفيديو (IPCam والكاميرا)"),
        "${P}RECORD_AUDIO" to Detail("microphone", "Record audio (IPCam video, voice input)", "تسجيل الصوت (فيديو IPCam والإدخال الصوتي)"),
        "${P}FOREGROUND_SERVICE_CAMERA" to Detail("camera", "Keep the camera running in the foreground service", "إبقاء الكاميرا تعمل في خدمة الواجهة"),
        "${P}FOREGROUND_SERVICE_MICROPHONE" to Detail("microphone", "Keep the microphone running in the foreground service", "إبقاء الميكروفون يعمل في خدمة الواجهة"),
        // Network and Wi-Fi
        "${P}INTERNET" to Detail("network", "Talk to the dashboard and the services you connect", "الاتصال بلوحة التحكم والخدمات التي تربطها", Grant.NONE),
        "${P}ACCESS_NETWORK_STATE" to Detail("network", "Read whether the network is connected", "معرفة حالة اتصال الشبكة", Grant.NONE),
        "${P}ACCESS_WIFI_STATE" to Detail("network", "Read Wi-Fi state (repeater, local addresses)", "قراءة حالة Wi-Fi (المكرر والعناوين المحلية)", Grant.NONE),
        "${P}CHANGE_WIFI_STATE" to Detail("network", "Create the Wi-Fi repeater network", "إنشاء شبكة مكرر Wi-Fi"),
        "${P}NEARBY_WIFI_DEVICES" to Detail("network", "Find nearby Wi-Fi devices for the repeater (Android 13+)", "إيجاد أجهزة Wi-Fi القريبة للمكرر (أندرويد 13+)"),
        "${P}ACCESS_FINE_LOCATION" to Detail("location", "Wi-Fi Direct on Android 12 and older", "Wi-Fi Direct في أندرويد 12 وأقدم"),
        "${P}ACCESS_COARSE_LOCATION" to Detail("location", "Wi-Fi Direct on Android 12 and older", "Wi-Fi Direct في أندرويد 12 وأقدم"),
        "${P}CHANGE_WIFI_MULTICAST_STATE" to Detail("network", "Find other Phone Server phones on the local network", "إيجاد هواتف Phone Server الأخرى في الشبكة المحلية"),
        // Background running
        "${P}WAKE_LOCK" to Detail("background", "Keep the server awake while it works", "إبقاء الخادم مستيقظًا أثناء العمل", Grant.NONE),
        "${P}VIBRATE" to Detail("device", "Vibrate for automation actions", "الاهتزاز لإجراءات الأتمتة", Grant.NONE),
        "${P}KILL_BACKGROUND_PROCESSES" to Detail("device", "Stop other apps from the control panel", "إيقاف التطبيقات الأخرى من لوحة التحكم", Grant.NONE),
        "${P}FOREGROUND_SERVICE" to Detail("background", "Run the server as a foreground service", "تشغيل الخادم كخدمة واجهة", Grant.NONE),
        "${P}FOREGROUND_SERVICE_SPECIAL_USE" to Detail("background", "Declare why the server runs in the background", "تحديد سبب عمل الخادم في الخلفية"),
        "${P}RECEIVE_BOOT_COMPLETED" to Detail("background", "Start the server again after a reboot", "تشغيل الخادم مجددًا بعد إعادة التشغيل", Grant.NONE),
        // Bluetooth, biometrics, notifications
        "${P}BLUETOOTH" to Detail("bluetooth", "Read bonded Bluetooth devices on Android 11 and older", "قراءة أجهزة البلوتوث المقترنة في أندرويد 11 وأقدم", Grant.NONE),
        "${P}BLUETOOTH_CONNECT" to Detail("bluetooth", "Connect to paired Bluetooth devices (Android 12+)", "الاتصال بأجهزة البلوتوث المقترنة (أندرويد 12+)"),
        "${P}USE_BIOMETRIC" to Detail("security", "Unlock the app with fingerprint or face", "فتح التطبيق ببصمة الإصبع أو الوجه"),
        "${P}POST_NOTIFICATIONS" to Detail("notifications", "Show server, job and update notifications", "إظهار إشعارات الخادم والمهام والتحديثات"),
        "${P}USE_FULL_SCREEN_INTENT" to Detail("notifications", "Open Dock mode over the lock screen (Android 14+)", "فتح وضع Dock فوق شاشة القفل (أندرويد 14+)", Grant.SETTINGS, "fullScreenIntent"),
        // Battery, updates, storage, usage
        "${P}REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" to Detail("battery", "Ask to keep running with the screen off", "طلب الاستمرار في العمل مع إطفاء الشاشة", Grant.SETTINGS, "batteryExemption"),
        "${P}REQUEST_INSTALL_PACKAGES" to Detail("updates", "Install Phone Server updates from the dashboard", "تثبيت تحديثات Phone Server من لوحة التحكم", Grant.SETTINGS, "installPackages"),
        "${P}READ_EXTERNAL_STORAGE" to Detail("storage", "Read shared storage on Android 10 and older", "قراءة التخزين المشترك في أندرويد 10 وأقدم"),
        "${P}WRITE_EXTERNAL_STORAGE" to Detail("storage", "Write shared storage on Android 10 and older", "الكتابة في التخزين المشترك في أندرويد 10 وأقدم"),
        "${P}MANAGE_EXTERNAL_STORAGE" to Detail("storage", "Move app data to shared storage, SD cards or USB drives", "نقل بيانات التطبيق إلى التخزين المشترك أو بطاقة SD أو USB", Grant.SETTINGS, "allFiles"),
        "${P}PACKAGE_USAGE_STATS" to Detail("special", "Read app usage for battery and power reports", "قراءة استخدام التطبيقات لتقارير البطارية والطاقة", Grant.SETTINGS, "usageAccess"),
        // Device control (call log, SMS mirror, guarded calls/SMS)
        "${P}READ_CALL_LOG" to Detail("phone", "Mirror the call log (masked, 90-day window)", "عرض سجل المكالمات (مموه، آخر 90 يومًا)"),
        "${P}READ_SMS" to Detail("phone", "Mirror SMS (minimized, OTP stays on the phone)", "عرض الرسائل (بأقل قدر، رمز التحقق يبقى على الهاتف)"),
        "${P}RECEIVE_SMS" to Detail("phone", "Receive SMS for the message mirror", "استقبال الرسائل لعرضها"),
        "${P}SEND_SMS" to Detail("phone", "Send an SMS after on-phone confirmation", "إرسال رسالة بعد تأكيد على الهاتف"),
        "${P}CALL_PHONE" to Detail("phone", "Place a call after on-phone confirmation", "إجراء مكالمة بعد تأكيد على الهاتف"),
        "${P}READ_PHONE_STATE" to Detail("phone", "Read phone state for calls and SIM information", "قراءة حالة الهاتف والمكالمات والشريحة"),
        // Special accesses without a manifest entry
        "${P}SYSTEM_ALERT_WINDOW" to Detail("special", "Draw over other apps (floating controls, Dock)", "الرسم فوق التطبيقات (أزرار عائمة وDock)", Grant.SETTINGS, "overlay"),
        "special:overlay" to Detail("special", "Draw over other apps (floating controls, Dock)", "الرسم فوق التطبيقات (أزرار عائمة وDock)", Grant.SETTINGS, "overlay"),
        "special:notification_listener" to Detail("special", "Read notifications for the notification inbox", "قراءة الإشعارات لصندوق الإشعارات", Grant.SETTINGS, "notificationAccess"),
        "special:accessibility" to Detail("special", "Optional accessibility service for the adaptive-update tier", "خدمة وصول اختيارية لمستوى التحديث التكيفي", Grant.SETTINGS, "accessibility"),
        "special:exact_alarm" to Detail("special", "Schedule exact alarms (Dock, routines)", "جدولة تنبيهات دقيقة (Dock والروتين)", Grant.SETTINGS, "exactAlarm"),
    )

    private val EXTRA_NAMES = listOf("special:overlay", "special:notification_listener", "special:accessibility", "special:exact_alarm")

    /** Wizard order: notifications and background first, then the rest. */
    private val GROUP_ORDER = listOf("notifications", "background", "battery", "network", "camera", "microphone",
        "location", "bluetooth", "storage", "phone", "special", "security", "updates", "device")

    private fun fallback(name: String, kind: PermissionAuditCore.Kind): Detail = when (kind) {
        PermissionAuditCore.Kind.NORMAL -> Detail("other", name, name, Grant.NONE)
        PermissionAuditCore.Kind.SPECIAL -> Detail("special", name, name, Grant.SETTINGS)
        PermissionAuditCore.Kind.RUNTIME -> Detail("other", name, name)
    }

    /**
     * The state rule: unsupported by this Android version, granted, restricted by policy,
     * denied after asking, or never asked.
     */
    fun stateFor(granted: Boolean?, asked: Boolean, supported: Boolean, restricted: Boolean = false): State = when {
        !supported -> State.UNSUPPORTED
        granted == true -> State.GRANTED
        restricted -> State.RESTRICTED
        granted == null -> State.NOT_ASKED
        asked -> State.DENIED
        else -> State.NOT_ASKED
    }

    /**
     * Builds the matrix for this device.
     * [runtimeGranted] = checkSelfPermission() == granted; [asked] = permissions already requested;
     * [special] = platform checks by name (absent = not checked yet); [features] may contain
     * "deviceControl" to include call/SMS permissions (they stay optional otherwise).
     */
    fun matrix(
        sdk: Int,
        runtimeGranted: Set<String> = emptySet(),
        asked: Set<String> = emptySet(),
        special: Map<String, Boolean> = emptyMap(),
        restricted: Set<String> = emptySet(),
        features: Set<String> = emptySet(),
    ): List<Item> {
        val deviceControl = "deviceControl" in features
        val out = mutableListOf<Item>()
        for (e in PermissionAuditCore.CATALOG) {
            // The manifest SYSTEM_ALERT_WINDOW entry is shown once through special:overlay below.
            if (e.name == "${P}SYSTEM_ALERT_WINDOW") continue
            val d = DETAILS[e.name] ?: fallback(e.name, e.kind)
            val supported = sdk in e.minSdk..e.maxSdk
            val granted: Boolean? = when (e.kind) {
                PermissionAuditCore.Kind.NORMAL -> true
                PermissionAuditCore.Kind.RUNTIME -> e.name in runtimeGranted
                PermissionAuditCore.Kind.SPECIAL -> special[e.name]
            }
            val gated = e.name in DEVICE_CONTROL && !deviceControl
            out += Item(e.name, d.group, e.core && e.name !in OPTIONAL && !gated,
                stateFor(granted, e.name in asked, supported, e.name in restricted),
                d.en, d.ar, d.grant, d.settings, e.minSdk, e.maxSdk,
                runtime = e.kind == PermissionAuditCore.Kind.RUNTIME,
                inWizard = supported && !(e.name in DEVICE_CONTROL && !deviceControl))
        }
        for (name in EXTRA_NAMES) {
            val d = DETAILS.getValue(name)
            val supported = sdk >= 23
            out += Item(name, d.group, false, stateFor(special[name], name in asked, supported, name in restricted),
                d.en, d.ar, d.grant, d.settings, 23, 10000, runtime = false, inWizard = supported)
        }
        return out
    }

    fun summary(items: List<Item>): Summary = Summary(
        total = items.size,
        granted = items.count { it.state == State.GRANTED },
        mandatoryMissing = items.count { it.mandatory && it.applicable && it.state != State.GRANTED },
        optionalMissing = items.count { !it.mandatory && it.applicable && it.state != State.GRANTED },
        unsupported = items.count { it.state == State.UNSUPPORTED },
    )

    /** The Grant-All order: runtime permissions first, then special accesses, each in group order. */
    fun wizard(items: List<Item>): List<Item> = items
        .filter { it.inWizard && it.applicable && it.state != State.GRANTED }
        .sortedWith(compareBy({ if (it.runtime) 0 else 1 }, { GROUP_ORDER.indexOf(it.group).let { i -> if (i < 0) 99 else i } }))

    /** "still missing: X, Y" input: mandatory names that are applicable and not granted. */
    fun stillMissing(items: List<Item>): List<String> =
        items.filter { it.mandatory && it.applicable && it.state != State.GRANTED }.map { it.name }

    private val OEM_TITLES = linkedMapOf(
        "xiaomi" to "Xiaomi / Redmi / POCO",
        "huawei" to "Huawei / Honor",
        "samsung" to "Samsung",
        "oppo" to "OPPO / OnePlus (older ColorOS)",
        "vivo" to "vivo / iQOO",
        "oneplus" to "OnePlus",
        "realme" to "Realme",
    )

    private val OEM_PATHS = mapOf(
        "xiaomi" to "Settings → Apps → Manage apps → Phone Server → Autostart, then Battery saver → No restrictions",
        "huawei" to "Settings → Battery → App launch → Phone Server → Manage manually (enable all)",
        "samsung" to "Settings → Battery → Background usage limits → Never sleeping apps → add Phone Server",
        "oppo" to "Settings → Battery → App battery management → Phone Server → Allow background activity",
        "vivo" to "Settings → Battery → Background power consumption management → Phone Server → Allow",
        "oneplus" to "Settings → Apps → Phone Server → Battery → Unrestricted",
        "realme" to "Settings → Battery → More settings → Optimize app battery use → Phone Server → Don't optimize",
    )

    /**
     * The vendor guidance for [vendor]. [deepLink] is true only when [OemCore] knows a real
     * vendor screen; the Android layer still resolves it and falls back to app info honestly.
     */
    fun oemGuide(vendor: String): OemGuide {
        val v = vendor.trim().lowercase()
        val title = OEM_TITLES[v] ?: "Other phones"
        val path = OEM_PATHS[v] ?: "Settings → Apps → Phone Server → Battery → Unrestricted (allow autostart too if your phone has it)"
        return OemGuide(v, title, path, OemCore.SCREENS.any { it.vendor == v })
    }

    fun oemGuides(): List<OemGuide> = OEM_TITLES.keys.map { oemGuide(it) }

    /** Everything the dashboard needs: items, summary, wizard order and OEM guidance. */
    fun toJson(items: List<Item>, manufacturer: String = ""): JSONObject = JSONObject()
        .put("items", JSONArray().apply { items.forEach { put(it.json()) } })
        .put("summary", summary(items).json())
        .put("wizard", JSONArray(wizard(items).map { it.name }))
        .put("stillMissing", JSONArray(stillMissing(items)))
        .put("oem", JSONArray().apply { put(oemGuide(manufacturer).let { g ->
            JSONObject().put("vendor", g.vendor).put("title", g.title).put("path", g.path).put("deepLink", g.deepLink)
        }) })
}
