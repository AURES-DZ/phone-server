package dev.phoneserver

/**
 * The vendor screens that decide whether an app may keep running with the screen off.
 *
 * Funtouch OS (vivo), MIUI, ColorOS and friends suspend background apps on top of stock Android,
 * so a foreground service alone is not enough. These are the documented autostart/background
 * activities; a screen is only offered when the phone actually resolves it, so a wrong guess on
 * another device never produces a dead button.
 */
object OemCore {
    class Screen(val id: String, val pkg: String, val cls: String, val label: String, val vendor: String)

    val SCREENS = listOf(
        Screen("vivo-startup", "com.vivo.permissionmanager",
            "com.vivo.permissionmanager.activity.BgStartUpManagerActivity", "vivo: background start-up", "vivo"),
        Screen("miui-autostart", "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity", "MIUI: autostart", "xiaomi"),
        Screen("coloros-startup", "com.coloros.safecenter",
            "com.coloros.safecenter.startupapp.StartupAppListActivity", "ColorOS: startup apps", "oppo"),
        Screen("oneplus-chain", "com.oneplus.security",
            "com.oneplus.security.chainlaunch.ChainLaunchAppListActivity", "OnePlus: app auto-launch", "oneplus"),
        Screen("emui-startup", "com.huawei.systemmanager",
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity", "EMUI: launch management", "huawei"),
        Screen("samsung-battery", "com.samsung.android.lool",
            "com.samsung.android.sm.ui.battery.BatteryActivity", "Device care: battery", "samsung"),
    )

    /** Extra system screens that exist on stock Android too, after the vendor ones. */
    const val BATTERY_LIST = "battery-list"
    const val APP_DETAILS = "app-details"

    /** The vendor's own screens first, then everyone else's; the caller filters by what resolves. */
    fun ordered(manufacturer: String): List<Screen> {
        val vendor = manufacturer.trim().lowercase()
        return SCREENS.sortedByDescending { it.vendor == vendor }
    }

    /** True when this screen belongs to the phone's own maker. */
    fun isVendor(screen: Screen, manufacturer: String): Boolean =
        screen.vendor == manufacturer.trim().lowercase()
}
