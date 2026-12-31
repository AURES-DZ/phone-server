package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** User settings, persisted in private SharedPreferences. */
class Config(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
    /** Tokens and passwords, encrypted with a keystore key (older plaintext values move over on read). */
    private val secrets = SecretStore(prefs)

    /**
     * App language: [LocaleCore.SYSTEM] follows the phone, [LocaleCore.ENGLISH] and
     * [LocaleCore.PORTUGUESE_BRAZIL] pin it. Read by [MobileActivity] before the screen is built.
     */
    var language: String
        get() = LocaleCore.normalize(prefs.getString("language", LocaleCore.DEFAULT))
        set(v) = prefs.edit().putString("language", LocaleCore.normalize(v)).apply()

    /**
     * Native appearance mirror: system, light, dark or oled (true black for OLED screens).
     * Normalized through AppearanceCore; ui-prefs.json stays canonical (REQ-140 Phase 1).
     */
    var appearance: String
        get() = AppearanceCore.normalizeConfigAppearance(prefs.getString("appearance", "system"))
        set(v) = prefs.edit().putString("appearance", AppearanceCore.normalizeConfigAppearance(v)).apply()

    /**
     * Runtime edition: "full" or "lite" (see [EditionCore]). Lite hides the heavy catalog
     * modules without stopping anything; the whole cluster can be switched at once through
     * [Cluster.setEdition], so the host never notices.
     */
    var editionMode: String
        get() = EditionCore.normalize(prefs.getString("edition_mode", EditionCore.FULL))
        set(v) = prefs.edit().putString("edition_mode", EditionCore.normalize(v)).apply()

    /** Native phone interface only: colours from the wallpaper on Android 12+. */
    var dynamicColor: Boolean
        get() = prefs.getBoolean("dynamic_color", true)
        set(v) = prefs.edit().putBoolean("dynamic_color", v).apply()

    /** Overview only: hold the screen on, for a phone used as a status display. Off lets it time out. */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(v) = prefs.edit().putBoolean("keep_screen_on", v).apply()

    /**
     * Ask for the dashboard password before the device administrator is turned off, so the app
     * cannot be uninstalled casually. Android already blocks the uninstall while the administrator
     * is active; this gates the in-app deactivation and, on a device owner, the system uninstall
     * block ([android.app.admin.DevicePolicyManager.setUninstallBlocked]).
     */
    var uninstallLock: Boolean
        get() = prefs.getBoolean("uninstall_lock", true)
        set(v) = prefs.edit().putBoolean("uninstall_lock", v).apply()

    /** Switch an untouched Overview to a dim, drifting standby view (see [BurnIn]). */
    var burnInProtection: Boolean
        get() = prefs.getBoolean("burn_in", true)
        set(v) = prefs.edit().putBoolean("burn_in", v).apply()

    /** Minutes without a touch before the standby view. */
    var standbyMinutes: Int
        get() = prefs.getInt("standby_minutes", BurnIn.DEFAULT_MINUTES).coerceIn(1, 60)
        set(v) = prefs.edit().putInt("standby_minutes", v.coerceIn(1, 60)).apply()

    /** How standby protects the screen (see [BurnIn.Mode]): move, dim or both. */
    var burnInMode: String
        get() = BurnIn.mode(prefs.getString("burn_in_mode", null)).name.lowercase()
        set(v) = prefs.edit().putString("burn_in_mode", BurnIn.mode(v).name.lowercase()).apply()

    /** Minutes between drift steps and how far/dark it goes (clamped by [BurnIn]). */
    var burnInInterval: Int
        get() = BurnIn.interval(prefs.getInt("burn_in_interval", BurnIn.DEFAULT_INTERVAL))
        set(v) = prefs.edit().putInt("burn_in_interval", BurnIn.interval(v)).apply()

    var burnInIntensity: Int
        get() = BurnIn.intensity(prefs.getInt("burn_in_intensity", BurnIn.DEFAULT_INTENSITY))
        set(v) = prefs.edit().putInt("burn_in_intensity", BurnIn.intensity(v)).apply()

    var cameraEnabled: Boolean
        get() = prefs.getBoolean("camera", false)
        set(v) = prefs.edit().putBoolean("camera", v).apply()

    /** Which [PowerCore] profile is active: extreme, balanced (default), saver or max. */
    var powerProfile: String
        get() = PowerCore.normalize(prefs.getString("power_profile", PowerCore.BALANCED))
        set(v) = prefs.edit().putString("power_profile", PowerCore.normalize(v)).apply()

    /** When set, the profile's low-power and screen settings are re-applied on every server start. */
    var powerAuto: Boolean
        get() = prefs.getBoolean("power_auto", true)
        set(v) = prefs.edit().putBoolean("power_auto", v).apply()

    /** Epoch millis of the last successful profile application, for the dashboard. */
    var powerAppliedAt: Long
        get() = prefs.getLong("power_applied_at", 0L)
        set(v) = prefs.edit().putLong("power_applied_at", v).apply()

    /** Whether the user has seen the Shizuku setup hint. */
    var shizukuAsked: Boolean
        get() = prefs.getBoolean("shizuku_asked", false)
        set(v) = prefs.edit().putBoolean("shizuku_asked", v).apply()

    var wolEnabled: Boolean
        get() = prefs.getBoolean("wol", false)
        set(v) = prefs.edit().putBoolean("wol", v).apply()

    /**
     * One-time approval for outbound calls and messages (APPROVE-R1): "ask" (default)
     * confirms every action on the phone; "approved" runs it directly after the same
     * permission, placement and rate checks. Read per request, so switching back applies
     * immediately.
     */
    /** Alert (through the Alerts inbox) when a source outside loopback/LAN/CGNAT knocks. */
    var connAlertsEnabled: Boolean
        get() = prefs.getBoolean("conn_alerts", true)
        set(v) = prefs.edit().putBoolean("conn_alerts", v).apply()

    var sensitiveApproval: String
        get() = ApprovalCore.normalize(prefs.getString("sensitive_approval", ApprovalCore.ASK))
        set(v) = prefs.edit().putString("sensitive_approval", ApprovalCore.normalize(v)).apply()

    /** The Cloudflare solver (see [Solver]): a FlareSolverr-compatible service for Prowlarr, on this phone only. */
    var solverEnabled: Boolean
        get() = prefs.getBoolean("solver", false)
        set(v) = prefs.edit().putBoolean("solver", v).apply()

    /** The Wi-Fi repeater (see [WifiRepeater]); it starts and stops with the server while this is on. */
    var repeaterEnabled: Boolean
        get() = prefs.getBoolean("repeater", false)
        set(v) = prefs.edit().putBoolean("repeater", v).apply()

    var repeaterName: String
        get() = RepeaterCore.networkName(prefs.getString("repeater_name", "").orEmpty())
        set(v) = prefs.edit().putString("repeater_name", RepeaterCore.networkName(v)).apply()

    /** The group's WPA2 passphrase, made on first use. */
    var repeaterPassphrase: String
        get() = secrets.get("repeater_passphrase")?.takeIf(RepeaterCore::validPassphrase)
            ?: RepeaterCore.newPassphrase().also { secrets.put("repeater_passphrase", it) }
        set(v) = secrets.put("repeater_passphrase", v)

    /** "auto", "2.4" or "5". */
    var repeaterBand: String
        get() = prefs.getString("repeater_band", "auto")!!.let { RepeaterCore.bandName(RepeaterCore.bandCode(it) ?: 0) }
        set(v) = prefs.edit().putString("repeater_band", RepeaterCore.bandName(RepeaterCore.bandCode(v) ?: 0)).apply()

    /** Whether repeater clients may also reach devices on the home network (they only reach the internet otherwise). */
    var repeaterAllowLan: Boolean
        get() = prefs.getBoolean("repeater_lan", false)
        set(v) = prefs.edit().putBoolean("repeater_lan", v).apply()

    /** Set while an update from the dashboard installs, so the server comes back afterwards. */
    var resumeAfterUpdate: Boolean
        get() = prefs.getBoolean("resume_after_update", false)
        // commit(), not apply(): the process is killed as soon as the update installs.
        set(v) { prefs.edit().putBoolean("resume_after_update", v).commit() }

    var autostart: Boolean
        get() = prefs.getBoolean("autostart", true)
        set(v) = prefs.edit().putBoolean("autostart", v).apply()

    /** Scheduled backups (BackupScheduleCore): on/off, interval hours (1h–1y), scope preset, last run. */
    var backupScheduleEnabled: Boolean
        get() = prefs.getBoolean("backup_schedule_enabled", false)
        set(v) = prefs.edit().putBoolean("backup_schedule_enabled", v).apply()
    var backupIntervalHours: Int
        get() = prefs.getInt("backup_interval_hours", 168).coerceIn(1, 8760)
        set(v) = prefs.edit().putInt("backup_interval_hours", v.coerceIn(1, 8760)).apply()
    var backupScopePreset: String
        get() = prefs.getString("backup_scope_preset", "full") ?: "full"
        set(v) = prefs.edit().putString("backup_scope_preset", v).apply()
    var backupLastRunAt: Long
        get() = prefs.getLong("backup_last_run_at", 0L)
        set(v) = prefs.edit().putLong("backup_last_run_at", v).apply()
    /** Copy each scheduled backup to one cluster peer (off-phone copy, 3-2-1). Default on when clustered. */
    var backupPeerCopy: Boolean
        get() = prefs.getBoolean("backup_peer_copy", true)
        set(v) = prefs.edit().putBoolean("backup_peer_copy", v).apply()

    /** Timed stop (TimedStopCore/TimedStop, REQ-20261223-120): default OFF until confirmed. */
    var timedStopEnabled: Boolean
        get() = prefs.getBoolean("timed_stop_enabled", false)
        set(v) = prefs.edit().putBoolean("timed_stop_enabled", v).apply()
    var timedStopMode: String
        get() = prefs.getString("timed_stop_mode", TimedStopCore.MODE_DAILY) ?: TimedStopCore.MODE_DAILY
        set(v) = prefs.edit().putString("timed_stop_mode", v).apply()
    var timedStopTime: String
        get() = prefs.getString("timed_stop_time", "23:00") ?: "23:00"
        set(v) = prefs.edit().putString("timed_stop_time", v).apply()
    /** Absolute next stop instant (epoch ms); rolled forward after each daily fire. */
    var timedStopAtMs: Long
        get() = prefs.getLong("timed_stop_at_ms", 0L)
        set(v) = prefs.edit().putLong("timed_stop_at_ms", v).apply()
    var timedStopResumeMinutes: Int
        get() = prefs.getInt("timed_stop_resume_minutes", 0).coerceIn(0, TimedStopCore.MAX_RESUME_MINUTES)
        set(v) = prefs.edit().putInt("timed_stop_resume_minutes", v.coerceIn(0, TimedStopCore.MAX_RESUME_MINUTES)).apply()
    var timedStopLastFireAt: Long
        get() = prefs.getLong("timed_stop_last_fire_at", 0L)
        set(v) = prefs.edit().putLong("timed_stop_last_fire_at", v).apply()
    var timedStopLastAction: String
        get() = prefs.getString("timed_stop_last_action", "") ?: ""
        set(v) = prefs.edit().putString("timed_stop_last_action", v).apply()
    /** Pending optional auto-resume instant (epoch ms); 0 when none. Survives a one-shot stop. */
    var timedStopResumeAtMs: Long
        get() = prefs.getLong("timed_stop_resume_at_ms", 0L)
        set(v) = prefs.edit().putLong("timed_stop_resume_at_ms", v).apply()

    /** Immich face/object recognition opt-in (REQ-20261223-089): default OFF; requires immich-ml. */
    var immichMlEnabled: Boolean
        get() = prefs.getBoolean("immich_ml_enabled", false)
        set(v) = prefs.edit().putBoolean("immich_ml_enabled", v).apply()

    /** Silent mode: background work posts no notifications or popups; results stay in the app. */
    var silentMode: Boolean
        get() = prefs.getBoolean("silent_mode", false)
        set(v) = prefs.edit().putBoolean("silent_mode", v).apply()

    /** Service names the user stopped from the dashboard; the supervisor keeps them stopped. */
    var servicesStopped: Set<String>
        get() = prefs.getStringSet("services_stopped", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("services_stopped", v).apply()

    /**
     * Daemon (supervisor spec) names the user designated as protected: the dashboard asks for
     * the service password before it will start/stop/restart one of them. Stored sorted,
     * comma-joined, like [haApps].
     */
    var protectedServices: Set<String>
        get() = prefs.getString("protected_services", "").orEmpty().split(',')
            .map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("protected_services",
            v.map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString(",")).apply()

    /**
     * PBKDF2 hash of the password protecting [protectedServices], in [AccountsCore] storage
     * form (`pbkdf2:<iterations>:<saltHex>:<hashHex>`, salt included); empty when protection
     * is off. The password itself is never stored.
     */
    var protectedServicePasswordHash: String
        get() = prefs.getString("protected_service_password_hash", "").orEmpty()
        set(v) = prefs.edit().putString("protected_service_password_hash", v).apply()

    /** Sets a new service password with a fresh salt; the plaintext is never stored. */
    fun setProtectedServicePassword(password: String) {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        protectedServicePasswordHash = AccountsCore.hashPassword(password, salt)
    }

    /** Constant-time check of [given] against the stored hash; false when no password is set. */
    fun protectedServicePasswordMatches(given: String?): Boolean {
        val stored = protectedServicePasswordHash
        if (given.isNullOrEmpty() || stored.isEmpty()) return false
        val account = AccountsCore.Account("", "", AccountsCore.ROLE_VIEWER, stored)
        return AccountsCore.verify(account, given)
    }

    /** Clears the designated set and its password (protection off). */
    fun clearProtectedServices() {
        prefs.edit().putString("protected_services", "")
            .putString("protected_service_password_hash", "").apply()
    }

    /** How app updates are checked, downloaded and offered. See [UpdatePrefsCore]. */
    var updatePrefs: UpdatePrefs
        get() = UpdatePrefsCore.normalize(
            UpdatePrefs(
                channel = prefs.getString("update_channel", UpdatePrefs.CHANNEL_STABLE)!!,
                checkEveryHours = prefs.getInt("update_every_hours", 6),
                notify = prefs.getBoolean("update_notify", true),
                autoDownload = prefs.getBoolean("update_auto_download", false),
                autoInstall = prefs.getBoolean("update_auto_install", false),
                checkOnStart = prefs.getBoolean("update_check_start", true),
                checkOnWifi = prefs.getBoolean("update_check_wifi", true),
                wifiOnly = prefs.getBoolean("update_wifi_only", true),
                keepApk = prefs.getBoolean("update_keep_apk", true),
                sound = prefs.getBoolean("update_sound", true),
                allowMeteredDownload = prefs.getBoolean("update_allow_metered", false),
            ),
        )
        set(v) = prefs.edit()
            .putString("update_channel", v.channel)
            .putInt("update_every_hours", v.checkEveryHours)
            .putBoolean("update_notify", v.notify)
            .putBoolean("update_auto_download", v.autoDownload)
            .putBoolean("update_auto_install", v.autoInstall)
            .putBoolean("update_check_start", v.checkOnStart)
            .putBoolean("update_check_wifi", v.checkOnWifi)
            .putBoolean("update_wifi_only", v.wifiOnly)
            .putBoolean("update_keep_apk", v.keepApk)
            .putBoolean("update_sound", v.sound)
            .putBoolean("update_allow_metered", v.allowMeteredDownload)
            .apply()

    var sshEnabled: Boolean
        get() = prefs.getBoolean("ssh", true)
        set(v) = prefs.edit().putBoolean("ssh", v).apply()

    var webEnabled: Boolean
        get() = prefs.getBoolean("web", true)
        set(v) = prefs.edit().putBoolean("web", v).apply()

    var tunnelToken: String
        get() = secrets.get("tunnel_token").orEmpty()
        set(v) = secrets.put("tunnel_token", v)

    var tailscaleEnabled: Boolean
        get() = prefs.getBoolean("tailscale", false)
        set(v) = prefs.edit().putBoolean("tailscale", v).apply()

    /** Optional; without one, the dashboard shows a login link instead. */
    var tailscaleAuthKey: String
        get() = secrets.get("tailscale_authkey").orEmpty()
        set(v) = secrets.put("tailscale_authkey", v)

    var tailscaleHostname: String
        get() = prefs.getString("tailscale_hostname", null) ?: "phone-server"
        set(v) = prefs.edit().putString("tailscale_hostname", v).apply()

    var tailscaleExitNode: Boolean
        get() = prefs.getBoolean("tailscale_exit_node", false)
        set(v) = prefs.edit().putBoolean("tailscale_exit_node", v).apply()

    /** Subnets to advertise, comma-separated CIDRs, e.g. the home LAN. */
    var tailscaleRoutes: String
        get() = prefs.getString("tailscale_routes", "")!!
        set(v) = prefs.edit().putString("tailscale_routes", v).apply()

    var tailscaleTags: String
        get() = prefs.getString("tailscale_tags", "")!!
        set(v) = prefs.edit().putString("tailscale_tags", v).apply()

    /** How the dashboard is published over HTTPS: "off", "tailnet" (Serve) or "funnel". */
    var tailscaleServe: String
        get() = prefs.getString("tailscale_serve", "off")!!
        set(v) = prefs.edit().putString("tailscale_serve", v).apply()

    /** A SOCKS5 and HTTP proxy on localhost so programs on the phone can reach the tailnet. */
    var tailscaleProxy: Boolean
        get() = prefs.getBoolean("tailscale_proxy", false)
        set(v) = prefs.edit().putBoolean("tailscale_proxy", v).apply()

    /** Also publish DNS-over-HTTPS on the tailnet name (through Tailscale Serve). */
    var tailscaleDoh: Boolean
        get() = prefs.getBoolean("tailscale_doh", false)
        set(v) = prefs.edit().putBoolean("tailscale_doh", v).apply()

    /** Host folder for an app's bulk data, or null to keep it inside Alpine. */
    fun storageDir(app: AppDef): String? = prefs.getString("storage.${app.storageKey}", null)

    fun setStorageDir(app: AppDef, dir: String?) =
        prefs.edit().apply {
            if (dir == null) remove("storage.${app.storageKey}") else putString("storage.${app.storageKey}", dir)
        }.apply()

    /** Installed apps the user switched off; they stay installed but don't run. */
    fun isDisabled(id: String) = prefs.getBoolean("disabled.$id", false)

    fun setDisabled(id: String, off: Boolean) = prefs.edit().putBoolean("disabled.$id", off).apply()

    /** An optional shared folder (for example /sdcard/Projects) the developer tools may also use. */
    var sharedProjectsDir: String?
        get() = prefs.getString("projects_shared", null)?.trim()?.ifEmpty { null }
        set(v) = prefs.edit().putString("projects_shared", v?.trim().orEmpty()).apply()


    /** Whether AdGuard Home serves encrypted DNS (HTTPS admin, DoH, DoT) with a Tailscale cert. */
    var adguardTls: Boolean
        get() = prefs.getBoolean("adguard_tls", false)
        set(v) = prefs.edit().putBoolean("adguard_tls", v).apply()

    /** Apps the cluster runs highly-available: one active node, automatic failover to the next. */
    var haApps: Set<String>
        get() = prefs.getString("ha_apps", "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("ha_apps", v.joinToString(",")).apply()

    /** Stop HA apps on follower phones, so only the leader serves them (opt-in; off by default). */
    var haSingleActive: Boolean
        get() = prefs.getBoolean("ha_single_active", false)
        set(v) = prefs.edit().putBoolean("ha_single_active", v).apply()

    /**
     * Nearby-device cluster join privacy gate: advertise this phone over mDNS
     * (`_phoneserver._tcp` plus the legacy type) so other phones can discover it.
     * Default OFF. While off, `Discovery.advertise()` registers nothing (and unregisters
     * both types if they were registered), so the phone is invisible to browsers.
     *
     * Compat note (behaviour change): before this preference existed, advertise ran
     * unconditionally at cluster start. An upgrading, previously discoverable-but-unpaired
     * phone therefore stops appearing in other phones' discovery lists until the owner
     * turns this on. Already-paired members are unaffected either way: hiding stops only
     * new discovery — heartbeat/replication to members use pinned addresses and continue,
     * and browsing for other phones (`Discovery.discover()`) is a separate path.
     */
    var clusterDiscoverable: Boolean
        get() = prefs.getBoolean("cluster_discoverable", false)
        set(v) = prefs.edit().putBoolean("cluster_discoverable", v).apply()

    /**
     * Nearby-device cluster join privacy gate: accept signed join requests
     * (`POST /cluster/pair`). Default OFF. While off, a pairing request from a phone that
     * is not already a member is refused loudly with the `accept-disabled` reason, no
     * pending entry is created, and the refusal is audit-logged (see `JoinGate`).
     * Already-paired members are unaffected (their pair re-checks answer `approved`
     * exactly as before, and heartbeat/replication continue); manual host/port pairing
     * is unchanged in shape — it is this same pair flow, now signing its request.
     */
    var clusterAcceptJoins: Boolean
        get() = prefs.getBoolean("cluster_accept_joins", false)
        set(v) = prefs.edit().putBoolean("cluster_accept_joins", v).apply()

    /** Apps this phone stopped only because it was a follower, so they can be started again. */
    var haStopped: Set<String>
        get() = prefs.getString("ha_stopped", "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("ha_stopped", v.joinToString(",")).apply()

    fun markHaStopped(app: String, stopped: Boolean) {
        val set = haStopped.toMutableSet()
        if (stopped) set.add(app) else set.remove(app)
        haStopped = set
    }

    fun setHa(app: String, on: Boolean) {
        prefs.edit().apply {
            val set = haApps.toMutableSet(); if (on) set.add(app) else set.remove(app); putString("ha_apps", set.joinToString(","))
        }.apply()
        // A phone chosen for an app that is no longer highly available would come back stale.
        if (!on && app in haPrimary) setHaPrimary(app, null)
    }

    /**
     * The phone the user chose to run each HA app. Stored as `app=nodeId` pairs. An app with no
     * entry falls back to the smallest online node id, so existing clusters keep working.
     */
    var haPrimary: Map<String, String>
        get() = prefs.getString("ha_primary", "").orEmpty().split(',').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i <= 0) null else pair.substring(0, i).trim() to pair.substring(i + 1).trim()
        }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.toMap()
        set(v) = prefs.edit().putString("ha_primary",
            v.filterKeys { it.isNotEmpty() }.filterValues { it.isNotEmpty() }
                .entries.joinToString(",") { "${it.key}=${it.value}" }).apply()

    fun setHaPrimary(app: String, node: String?) {
        val map = haPrimary.toMutableMap()
        if (node.isNullOrBlank()) map.remove(app) else map[app] = node.trim()
        haPrimary = map
    }

    /**
     * The lease term this phone holds for each HA app, stored as `app=term` pairs. A promotion
     * moves it forward, and an older term is refused, so a phone that was cut off cannot take an
     * app back just because it booted first.
     */
    var haTerms: Map<String, Long>
        get() = prefs.getString("ha_terms", "").orEmpty().split(',').mapNotNull { pair ->
            val i = pair.indexOf('=')
            val term = if (i <= 0) null else pair.substring(i + 1).trim().toLongOrNull()
            if (i <= 0 || term == null) null else pair.substring(0, i).trim() to term
        }.filter { it.first.isNotEmpty() && it.second >= 0 }.toMap()
        set(v) = prefs.edit().putString("ha_terms",
            v.filterKeys { it.isNotEmpty() }.entries.joinToString(",") { "${it.key}=${it.value}" }).apply()

    fun haTerm(app: String): Long = haTerms[app] ?: 0L

    fun setHaTerm(app: String, term: Long) {
        if (term < 0) return
        val map = haTerms.toMutableMap()
        map[app] = term
        haTerms = map
    }

    // --- Module hibernation (ROADMAP "Module hibernation: idle sleep with
    // wake-on-first-request"): policy is decided in IdlePolicyCore; these prefs only
    // persist the user's choices. Global master defaults OFF (opt-in until the device
    // sleep/wake check passes); per-element opt-ins are explicit because no catalog
    // entry declares safe-stop support yet.

    /** Master switch for idle sleep. Off (the default) means nothing ever sleeps. */
    var hibernationEnabled: Boolean
        get() = prefs.getBoolean("hibernation_on", false)
        set(v) = prefs.edit().putBoolean("hibernation_on", v).apply()

    /** Element ids (catalog app ids) the user opted into hibernation, comma-joined. */
    var hibernationElements: Set<String>
        get() = prefs.getString("hibernation_elements", "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("hibernation_elements", v.joinToString(",")).apply()

    /** Per-element idle thresholds in ms (`id=ms` pairs, like [haTerms]); absent means the 30-minute default. */
    var hibernationThresholds: Map<String, Long>
        get() = prefs.getString("hibernation_thresholds", "").orEmpty().split(',').mapNotNull { pair ->
            val i = pair.indexOf('=')
            val ms = if (i <= 0) null else pair.substring(i + 1).trim().toLongOrNull()
            if (i <= 0 || ms == null) null else pair.substring(0, i).trim() to ms
        }.filter { it.first.isNotEmpty() && it.second >= 0 }.toMap()
        set(v) = prefs.edit().putString("hibernation_thresholds",
            v.filterKeys { it.isNotEmpty() }.filterValues { it >= 0 }
                .entries.joinToString(",") { "${it.key}=${it.value}" }).apply()

    /** Element ids the user pinned awake: they can never sleep (enforced in IdlePolicyCore). */
    var hibernationPinned: Set<String>
        get() = prefs.getString("hibernation_pinned", "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString("hibernation_pinned", v.joinToString(",")).apply()

    /** The owner this phone last saw for each HA app, stored as `app=nodeId` pairs. */
    var haOwners: Map<String, String>
        get() = prefs.getString("ha_owners", "").orEmpty().split(',').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i <= 0) null else pair.substring(0, i).trim() to pair.substring(i + 1).trim()
        }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.toMap()
        set(v) = prefs.edit().putString("ha_owners",
            v.filterKeys { it.isNotEmpty() }.filterValues { it.isNotEmpty() }
                .entries.joinToString(",") { "${it.key}=${it.value}" }).apply()

    fun haOwner(app: String): String? = haOwners[app]?.takeIf { it.isNotBlank() }

    fun setHaOwner(app: String, node: String?) {
        val map = haOwners.toMutableMap()
        if (node.isNullOrBlank()) map.remove(app) else map[app] = node.trim()
        haOwners = map
    }

    /**
     * The term another member last reported for an app, as `app@node=term`. Used to decide whether
     * a returning primary has caught up before it may take the app back.
     */
    private var haPeerTerms: Map<String, Long>
        get() = prefs.getString("ha_peer_terms", "").orEmpty().split(',').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            val at = pair.indexOf('@')
            if (eq <= 0 || at <= 0 || eq <= at) return@mapNotNull null
            val term = pair.substring(eq + 1).trim().toLongOrNull() ?: return@mapNotNull null
            val app = pair.substring(0, at).trim()
            val node = pair.substring(at + 1, eq).trim()
            if (app.isEmpty() || node.isEmpty()) null else "$app@$node" to term
        }.toMap()
        set(v) = prefs.edit().putString("ha_peer_terms",
            v.entries.joinToString(",") { "${it.key}=${it.value}" }).apply()

    fun haPeerTerm(app: String, node: String): Long = haPeerTerms["$app@$node"] ?: 0L

    fun setHaPeerTerm(app: String, node: String, term: Long) {
        if (app.isBlank() || node.isBlank() || term < 0) return
        val map = haPeerTerms.toMutableMap()
        map["$app@$node"] = term
        haPeerTerms = map
    }

    /** Seconds without an answer before an HA member counts as down (15-300, default 45). */
    var haFailAfter: Int
        get() = prefs.getInt("ha_fail_after", 45).coerceIn(15, 300)
        set(v) = prefs.edit().putInt("ha_fail_after", v.coerceIn(15, 300)).apply()

    /**
     * How a promotion is allowed to happen: `auto` needs a real majority (three phones or more),
     * `manual` always waits for the user, and `witness` accepts an external witness grant.
     */
    var haFailover: String
        get() = prefs.getString("ha_failover", "auto").orEmpty().ifEmpty { "auto" }
        set(v) = prefs.edit().putString("ha_failover", if (v in setOf("auto", "manual", "witness")) v else "auto").apply()

    /** Witness mode: promotion may be granted by the witness phone's term (see [haWitnessPhone]). */
    var haWitness: Boolean
        get() = prefs.getBoolean("ha_witness", false)
        set(v) = prefs.edit().putBoolean("ha_witness", v).apply()

    /** The phone whose reported HA terms count as the witness grant; empty for none. */
    var haWitnessPhone: String?
        get() = prefs.getString("ha_witness_phone", "")?.ifEmpty { null }
        set(v) = prefs.edit().putString("ha_witness_phone", v ?: "").apply()

    /** Whether AdGuard Home is installed and enabled. */
    val isAdguardEnabled: Boolean
        get() = !isDisabled("adguard") && prefs.getBoolean("adguard_enabled", false)

    fun setAdguardEnabled(enabled: Boolean) = prefs.edit().putBoolean("adguard_enabled", enabled).apply()

    /** Password for the web dashboard, generated on first use. */
    var dashboardPassword: String
        // An unreadable one is not replaced: no password matches "" until the keystore recovers
        // or the user sets a new password on the phone.
        get() = secrets.get("dashboard_password")
            ?: if (secrets.unreadable("dashboard_password")) "" else randomPassword().also { secrets.put("dashboard_password", it) }
        set(value) = secrets.put("dashboard_password", value)

    private fun randomPassword(): String {
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
        val rnd = java.security.SecureRandom()
        return (1..12).map { alphabet[rnd.nextInt(alphabet.length)] }.chunked(4)
            .joinToString("-") { it.joinToString("") }
    }

    /** Expiring hashed sessions and failed-password counters. Legacy sessions require a new login. */
    var dashboardAuth: String
        get() = prefs.getString("dashboard_auth_v2", "{}")!!
        set(v) {
            // Persist before accepting a new session or another attempt, including across process death.
            check(prefs.edit().remove("dashboard_sessions").putString("dashboard_auth_v2", v).commit()) {
                "Could not persist authentication state"
            }
        }

    /**
     * Default dashboard session lifetime in hours (Settings → Server → security), clamped to
     * 1h–30d. The login form may pick a shorter/longer remembered duration up to the same cap;
     * see AuthSecurity.MAX_SESSION_MS.
     */
    var sessionTimeoutHours: Int
        get() = prefs.getInt("session_timeout_hours", 24).coerceIn(1, 720)
        set(v) = prefs.edit().putInt("session_timeout_hours", v.coerceIn(1, 720)).apply()

    /** The built-in MCP server (see [Mcp]); off until the user turns it on. */
    var mcpEnabled: Boolean
        get() = prefs.getBoolean("mcp", false)
        set(v) = prefs.edit().putBoolean("mcp", v).apply()

    /** Lets MCP clients use tools that change things (restarts, redeploys, wake on LAN). */
    var mcpAllowWrite: Boolean
        get() = prefs.getBoolean("mcp_write", false)
        set(v) = prefs.edit().putBoolean("mcp_write", v).apply()

    /** MCP tools the user switched off in the permission matrix; everything else stays available. */
    var mcpDisabledTools: Set<String>
        get() = (prefs.getString("mcp_disabled", "") ?: "").split(',').map(String::trim).filter(String::isNotEmpty).toSet()
        set(v) = prefs.edit().putString("mcp_disabled", v.sorted().joinToString(",")).apply()

    /** Requests per minute a single MCP client may make; 0 turns the limit off. */
    var mcpRateLimit: Int
        get() = prefs.getInt("mcp_rate", 0)
        set(v) = prefs.edit().putInt("mcp_rate", v.coerceIn(0, 600)).apply()

    /**
     * The trusted MCP gateway (see [PhoneCa]): when on, the phone CA may issue per-project
     * mTLS client certificates and presented certificates are checked against the registry.
     * Off (the default) creates no CA files and changes no MCP behavior. When on (with MCP
     * itself on), [Mcp] also listens for mTLS on [mcpGatewayPort]; the plain dashboard port's
     * Bearer and account paths are unchanged either way.
     */
    var mcpGatewayEnabled: Boolean
        get() = prefs.getBoolean("mcp_gateway", false)
        set(v) = prefs.edit().putBoolean("mcp_gateway", v).apply()

    /**
     * The trusted gateway's dedicated mTLS port (see [PhoneCa.GATEWAY_DEFAULT_PORT], 8446):
     * checked free of the dashboard (8800), cluster (8801), web (8080) and SSH ports. Bound
     * only while the gateway and MCP are both on; a port already taken at bind time is a
     * named, audited listener failure and never stops plain MCP.
     */
    var mcpGatewayPort: Int
        get() = prefs.getInt("mcp_gateway_port", PhoneCa.GATEWAY_DEFAULT_PORT)
            .takeIf { PhoneCa.validGatewayPort(it, sshPort) } ?: PhoneCa.GATEWAY_DEFAULT_PORT
        set(v) {
            require(PhoneCa.validGatewayPort(v, sshPort)) {
                "gateway port must be between 1024 and 65535, not 8800, 8801, 8080 or the SSH port"
            }
            prefs.edit().putInt("mcp_gateway_port", v).apply()
        }

    /** The MCP clients' bearer token, made on first use. */
    var mcpToken: String
        get() {
            val saved = secrets.get("mcp_token") ?: run {
                if (secrets.unreadable("mcp_token")) return ""
                McpCore.newToken().also { secrets.put("mcp_token", it) }
            }
            return saved
        }
        set(v) = secrets.put("mcp_token", v)

    /**
     * Scoped MCP tokens (hashes only; the token is shown once). A non-empty [McpCore.ScopedToken.project]
     * limits the token to one project's developer tools; an empty project means server-wide, limited by scopes.
     */
    val scopedTokens: List<McpCore.ScopedToken>
        get() = runCatching {
            val arr = JSONArray(prefs.getString("mcp_scoped", "[]"))
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(McpCore.ScopedToken::fromJson) }
        }.getOrDefault(emptyList())

    /** Adds a token unless its label is already used; false when the label exists. */
    fun addScopedToken(token: McpCore.ScopedToken): Boolean {
        val list = scopedTokens
        if (list.any { it.label == token.label }) return false
        setScopedTokens(list + token)
        return true
    }

    fun removeScopedToken(label: String): Boolean {
        val list = scopedTokens
        if (list.none { it.label == label }) return false
        setScopedTokens(list.filterNot { it.label == label })
        return true
    }

    /** Edits scopes/project/expiry/lastUsed of one token; false when the label doesn't exist. */
    fun updateScopedToken(label: String, scopes: List<String>? = null, project: String? = null,
                          expiresAt: Long? = null, clearExpiry: Boolean = false, lastUsed: Long? = null): Boolean {
        val list = scopedTokens.toMutableList()
        val i = list.indexOfFirst { it.label == label }
        if (i < 0) return false
        val old = list[i]
        list[i] = old.copy(
            scopes = scopes ?: old.scopes,
            project = project ?: old.project,
            expiresAt = when { clearExpiry -> null; expiresAt != null -> expiresAt; else -> old.expiresAt },
            lastUsed = lastUsed ?: old.lastUsed)
        setScopedTokens(list)
        return true
    }

    private fun setScopedTokens(list: List<McpCore.ScopedToken>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("label", it.label).put("project", it.project)
            .put("hash", it.hash).put("created", it.created)
            .put("scopes", JSONArray(it.scopes)).put("lastUsed", it.lastUsed)
            .put("expiresAt", it.expiresAt ?: JSONObject.NULL)) }
        prefs.edit().putString("mcp_scoped", arr.toString()).apply()
    }

    /**
     * Stored MCP accounts (see [AccountsCore]): a storage-form JSON array of PBKDF2 password
     * hashes ([AccountsCore.accountsToJson]/[AccountsCore.parseAccounts]), never plaintext
     * passwords; "" means no accounts. Plain prefs, like the scoped-token hashes above.
     */
    var accountsJson: String
        get() = prefs.getString("mcp_accounts", "").orEmpty()
        set(v) = prefs.edit().putString("mcp_accounts", v).apply()

    val dashboardPort: Int get() = 8800

    /** DNS servers for Alpine and apps, comma-separated; empty uses the network's (see [DnsConfig]). */
    var appsDns: String
        get() = prefs.getString("apps_dns", "")!!
        set(v) = prefs.edit().putString("apps_dns", v).apply()

    /**
     * How often (minutes) AdGuard Home's device names and service names are reconciled. 0 turns
     * the periodic pass off; the immediate republish when AdGuard Home starts still runs.
     */
    var adguardNameSyncMinutes: Int
        get() = prefs.getInt("adguard_name_sync_min", 60).coerceIn(0, 1440)
        set(v) = prefs.edit().putInt("adguard_name_sync_min", v.coerceIn(0, 1440)).apply()

    /** Another SSH server on the phone (Termux's, for one) may already hold 8022. */
    var sshPort: Int
        get() = prefs.getInt("ssh_port", DEFAULT_SSH_PORT).takeIf { validPort(it) } ?: DEFAULT_SSH_PORT
        set(v) {
            require(validPort(v)) { "port must be between 1024 and 65535" }
            prefs.edit().putInt("ssh_port", v).apply()
        }
    val webPort: Int get() = 8080

    // --- File Transfer hub (REQ-20261230-011) — default off, every protocol gated separately ---
    var fileTransferEnabled: Boolean
        get() = prefs.getBoolean("filetransfer_enabled", false)
        set(v) = prefs.edit().putBoolean("filetransfer_enabled", v).apply()

    var fileTransferFtpEnabled: Boolean
        get() = prefs.getBoolean("filetransfer_ftp", false)
        set(v) = prefs.edit().putBoolean("filetransfer_ftp", v).apply()

    var fileTransferFtpPlainEnabled: Boolean
        get() = prefs.getBoolean("filetransfer_ftp_plain", false)
        set(v) = prefs.edit().putBoolean("filetransfer_ftp_plain", v).apply()

    var fileTransferWebdavEnabled: Boolean
        get() = prefs.getBoolean("filetransfer_webdav", false)
        set(v) = prefs.edit().putBoolean("filetransfer_webdav", v).apply()

    var fileTransferFtpPort: Int
        get() = prefs.getInt("filetransfer_ftp_port", FileTransferCore.DEFAULT_FTP_PORT)
            .takeIf { FileTransferCore.validPort(it) } ?: FileTransferCore.DEFAULT_FTP_PORT
        set(v) {
            require(FileTransferCore.validPort(v)) { "port must be between 1024 and 65535 and not reserved" }
            prefs.edit().putInt("filetransfer_ftp_port", v).apply()
        }

    var fileTransferWebdavPort: Int
        get() = prefs.getInt("filetransfer_webdav_port", FileTransferCore.DEFAULT_WEBDAV_PORT)
            .takeIf { FileTransferCore.validPort(it) } ?: FileTransferCore.DEFAULT_WEBDAV_PORT
        set(v) {
            require(FileTransferCore.validPort(v)) { "port must be between 1024 and 65535 and not reserved" }
            prefs.edit().putInt("filetransfer_webdav_port", v).apply()
        }

    var fileTransferBindHost: String
        get() = prefs.getString("filetransfer_bind_host", FileTransferCore.DEFAULT_BIND_HOST)
            ?.takeIf { FileTransferCore.validBindHost(it) } ?: FileTransferCore.DEFAULT_BIND_HOST
        set(v) {
            require(FileTransferCore.validBindHost(v)) { "bind host must be 127.0.0.1, 0.0.0.0, an IP or a hostname" }
            prefs.edit().putString("filetransfer_bind_host", v.trim()).apply()
        }

    var fileTransferPassiveMin: Int
        get() = prefs.getInt("filetransfer_passive_min", FileTransferCore.DEFAULT_PASSIVE_MIN)
            .takeIf { it in 1024..65535 } ?: FileTransferCore.DEFAULT_PASSIVE_MIN
        set(v) = prefs.edit().putInt("filetransfer_passive_min", v).apply()

    var fileTransferPassiveMax: Int
        get() = prefs.getInt("filetransfer_passive_max", FileTransferCore.DEFAULT_PASSIVE_MAX)
            .takeIf { it in 1024..65535 } ?: FileTransferCore.DEFAULT_PASSIVE_MAX
        set(v) = prefs.edit().putInt("filetransfer_passive_max", v).apply()

    var fileTransferReadOnly: Boolean
        get() = prefs.getBoolean("filetransfer_readonly", true)
        set(v) = prefs.edit().putBoolean("filetransfer_readonly", v).apply()

    var fileTransferRoots: String
        get() = prefs.getString("filetransfer_roots", "home,www") ?: "home,www"
        set(v) = prefs.edit().putString("filetransfer_roots", v).apply()

    fun fileTransferSettings(): FileTransferSettings = FileTransferSettings(
        enabled = fileTransferEnabled,
        ftpEnabled = fileTransferFtpEnabled,
        ftpPlainEnabled = fileTransferFtpPlainEnabled,
        webdavEnabled = fileTransferWebdavEnabled,
        ftpPort = fileTransferFtpPort,
        webdavPort = fileTransferWebdavPort,
        bindHost = fileTransferBindHost,
        passiveMin = fileTransferPassiveMin,
        passiveMax = fileTransferPassiveMax,
        readOnly = fileTransferReadOnly,
        roots = fileTransferRoots.split(',').map { it.trim() }.filter { it.isNotEmpty() },
    )

    fun saveFileTransferSettings(s: FileTransferSettings) {
        fileTransferEnabled = s.enabled
        fileTransferFtpEnabled = s.ftpEnabled
        fileTransferFtpPlainEnabled = s.ftpPlainEnabled
        fileTransferWebdavEnabled = s.webdavEnabled
        fileTransferFtpPort = s.ftpPort
        fileTransferWebdavPort = s.webdavPort
        fileTransferBindHost = s.bindHost
        fileTransferPassiveMin = s.passiveMin
        fileTransferPassiveMax = s.passiveMax
        fileTransferReadOnly = s.readOnly
        fileTransferRoots = s.roots.joinToString(",")
    }

    // --- Nginx path proxy (REQ-20261230-021) — default off, unprivileged port 8090 ---
    var nginxProxyEnabled: Boolean
        get() = prefs.getBoolean("nginx_proxy_enabled", false)
        set(v) = prefs.edit().putBoolean("nginx_proxy_enabled", v).apply()

    var nginxProxyPort: Int
        get() = prefs.getInt("nginx_proxy_port", NginxProxyCore.DEFAULT_PORT)
            .takeIf { NginxProxyCore.validListenPort(it) } ?: NginxProxyCore.DEFAULT_PORT
        set(v) {
            require(NginxProxyCore.validListenPort(v)) { "port must be 1024-65535 and not reserved" }
            prefs.edit().putInt("nginx_proxy_port", v).apply()
        }

    var nginxProxyBindHost: String
        get() = prefs.getString("nginx_proxy_bind_host", NginxProxyCore.DEFAULT_BIND_HOST)
            ?.takeIf { NginxProxyCore.bindHostError(it) == null } ?: NginxProxyCore.DEFAULT_BIND_HOST
        set(v) {
            require(NginxProxyCore.bindHostError(v) == null) { "bind address must be an IP or hostname" }
            prefs.edit().putString("nginx_proxy_bind_host", v.trim()).apply()
        }

    var nginxProxyMaxBodyMb: Int
        get() = prefs.getInt("nginx_proxy_max_body_mb", NginxProxyCore.DEFAULT_MAX_BODY_MB)
        set(v) {
            require(v in 1..16384) { "max body size must be 1-16384 MiB" }
            prefs.edit().putInt("nginx_proxy_max_body_mb", v).apply()
        }

    var nginxBlockPageEnabled: Boolean
        get() = prefs.getBoolean("nginx_block_page_enabled", false)
        set(v) = prefs.edit().putBoolean("nginx_block_page_enabled", v).apply()

    var nginxBlockPagePort: Int
        get() = prefs.getInt("nginx_block_page_port", NginxProxyCore.DEFAULT_BLOCK_PAGE_PORT)
            .takeIf { NginxProxyCore.validListenPort(it) } ?: NginxProxyCore.DEFAULT_BLOCK_PAGE_PORT
        set(v) {
            require(NginxProxyCore.validListenPort(v)) { "block page port must be 1024-65535 and not reserved" }
            prefs.edit().putInt("nginx_block_page_port", v).apply()
        }

    var nginxBlockPageBindHost: String
        get() = prefs.getString("nginx_block_page_bind_host", NginxProxyCore.DEFAULT_BIND_HOST)
            ?.takeIf { NginxProxyCore.bindHostError(it) == null } ?: NginxProxyCore.DEFAULT_BIND_HOST
        set(v) {
            require(NginxProxyCore.bindHostError(v) == null) { "bind address must be an IP or hostname" }
            prefs.edit().putString("nginx_block_page_bind_host", v.trim()).apply()
        }

    fun nginxProxySettings(): NginxProxySettings = NginxProxySettings(
        enabled = nginxProxyEnabled,
        port = nginxProxyPort,
        bindHost = nginxProxyBindHost,
        routes = emptyList(), // routes are managed via POST /api/nginx-proxy/routes
        maxBodyMb = nginxProxyMaxBodyMb,
        blockPageEnabled = nginxBlockPageEnabled,
        blockPagePort = nginxBlockPagePort,
        blockPageBind = nginxBlockPageBindHost,
    )

    fun saveNginxProxySettings(s: NginxProxySettings) {
        nginxProxyEnabled = s.enabled
        nginxProxyPort = s.port
        nginxProxyBindHost = s.bindHost
        nginxProxyMaxBodyMb = s.maxBodyMb
        nginxBlockPageEnabled = s.blockPageEnabled
        nginxBlockPagePort = s.blockPagePort
        nginxBlockPageBindHost = s.blockPageBind
    }

    // Dock 2.0
    private var _dockLayout: String? = null
    var dockLayout: String
        get() = computeDockLayout()
        set(v) {
            _dockLayout = v
            prefs.edit().putString("dock_layout", v).apply()
        }

    // HA Replication
    private var _lastReplicationSync: Long = 0
    var lastReplicationSync: Long
        get() = computeLastReplicationSync()
        set(v) {
            _lastReplicationSync = v
            prefs.edit().putLong("last_replication_sync", v).apply()
        }

    /** Seconds between incremental syncs. Floor 5 minutes, default 15 minutes (the 1.1 plan). */
    private var _replicationInterval: Int = 0
    var replicationInterval: Int
        get() = computeReplicationInterval()
        set(v) {
            val safe = v.coerceIn(HaReplicationCore.MIN_INTERVAL_MINUTES * 60, 86_400)
            _replicationInterval = safe
            prefs.edit().putInt("replication_interval", safe).apply()
        }

    /** Kept as a convenience for the dashboard and the core's minute-based policy. */
    val replicationIntervalMinutes: Int
        get() = (replicationInterval / 60).coerceAtLeast(HaReplicationCore.MIN_INTERVAL_MINUTES)

    /** Snapshots kept per app; pinned snapshots are always kept in addition. */
    var haReplicationRetention: Int
        get() = prefs.getInt("ha_replication_retention", HaReplicationCore.DEFAULT_RETENTION)
            .let { HaReplicationCore.retentionCount(it) }
        set(v) = prefs.edit().putInt("ha_replication_retention", HaReplicationCore.retentionCount(v)).apply()

    /** Pinned snapshots as `app@snapshotId`, so a migration can keep a known-good copy. */
    var haReplicationPins: Set<String>
        get() = prefs.getString("ha_replication_pins", "").orEmpty().split(',')
            .map { it.trim() }.filter { it.contains('@') }.toSet()
        set(v) = prefs.edit().putString("ha_replication_pins",
            v.map { it.trim() }.filter { it.contains('@') }.joinToString(",")).apply()

    fun isReplicationPinned(appId: String, snapshotId: String): Boolean =
        HaReplicationCore.isPinned(haReplicationPins, appId, snapshotId)

    fun setReplicationPinned(appId: String, snapshotId: String, pinned: Boolean) {
        val key = HaReplicationCore.pinKey(appId, snapshotId)
        val set = haReplicationPins.toMutableSet()
        if (pinned) set.add(key) else set.remove(key)
        haReplicationPins = set
    }

    /** Off by default: idle sync never runs on battery unless the user explicitly allows it. */
    var haReplicationAllowOnBattery: Boolean
        get() = prefs.getBoolean("ha_replication_on_battery", false)
        set(v) = prefs.edit().putBoolean("ha_replication_on_battery", v).apply()

    /** Whether chunks are encrypted at rest with the Android Keystore key. */
    var haReplicationEncrypt: Boolean
        get() = prefs.getBoolean("ha_replication_encrypt", true)
        set(v) = prefs.edit().putBoolean("ha_replication_encrypt", v).apply()

    /** Short TTL for the stable `ha.<cluster>.home.arpa` record (30 s by default). */
    var haEndpointTtl: Int
        get() = HaReplicationCore.ttlSeconds(prefs.getInt("ha_endpoint_ttl", HaReplicationCore.DEFAULT_TTL_SECONDS))
        set(v) = prefs.edit().putInt("ha_endpoint_ttl", HaReplicationCore.ttlSeconds(v)).apply()

    // AI Routing
    private var _aiRoutingChain: String? = null
    var aiRoutingChain: String
        get() = computeAiRoutingChain()
        set(v) {
            _aiRoutingChain = v
            prefs.edit().putString("ai_routing_chain", v).apply()
        }
    private var _aiTaskOverrides: String? = null
    var aiTaskOverrides: String
        get() = computeAiTaskOverrides()
        set(v) {
            _aiTaskOverrides = v
            prefs.edit().putString("ai_task_overrides", v).apply()
        }

    // Automation
    private var _automationRules: String? = null
    var automationRules: String
        get() = computeAutomationRules()
        set(v) {
            _automationRules = v
            prefs.edit().putString("automation_rules", v).apply()
        }
    private var _automationVars: String? = null
    var automationVars: String
        get() = computeAutomationVars()
        set(v) {
            _automationVars = v
            prefs.edit().putString("automation_vars", v).apply()
        }

    // Helper functions for Config properties
    @Suppress("UNUSED_PARAMETER")
    private fun computeDockLayout(): String {
        val stored = prefs.getString("dock_layout", "")
        var result: String? = _dockLayout
        if (result == null) result = stored
        if (result == null) {
            val defaultLayout = Dock2.defaultLayout()
            val json = defaultLayout.toJson()
            result = json.toString()
        }
        return result ?: ""
    }

    private fun computeLastReplicationSync(): Long {
        if (_lastReplicationSync != 0L) return _lastReplicationSync
        return prefs.getLong("last_replication_sync", 0)
    }

    private fun computeReplicationInterval(): Int {
        if (_replicationInterval != 0) return _replicationInterval
        return prefs.getInt("replication_interval", HaReplicationCore.DEFAULT_INTERVAL_MINUTES * 60)
            .coerceIn(HaReplicationCore.MIN_INTERVAL_MINUTES * 60, 86_400)
    }

    private fun computeAiRoutingChain(): String {
        val stored = prefs.getString("ai_routing_chain", "")
        var result: String? = _aiRoutingChain
        if (result == null) result = stored
        return result ?: ""
    }

    private fun computeAiTaskOverrides(): String {
        val stored = prefs.getString("ai_task_overrides", "")
        var result: String? = _aiTaskOverrides
        if (result == null) result = stored
        return result ?: ""
    }

    private fun computeAutomationRules(): String {
        val stored = prefs.getString("automation_rules", "")
        var result: String? = _automationRules
        if (result == null) result = stored
        return result ?: ""
    }

    private fun computeAutomationVars(): String {
        val stored = prefs.getString("automation_vars", "")
        var result: String? = _automationVars
        if (result == null) result = stored
        return result ?: ""
    }

    companion object {
        const val DEFAULT_SSH_PORT = 8022

        /** Ports an app may listen on, minus the ones Phone Server itself uses. */
        fun validPort(port: Int) = port in 1024..65535 && port != 8800 && port != 8801 && port != 8080
    }
}

