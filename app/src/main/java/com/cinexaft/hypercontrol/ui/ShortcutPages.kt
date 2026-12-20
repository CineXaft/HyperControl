package com.cinexaft.hypercontrol.ui

import android.content.Intent
import com.android.settingslib.miuisettings.preference.Preference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.Targets.DOWNLOADS
import com.cinexaft.hypercontrol.base.Entry.Targets.SECURITY
import com.cinexaft.hypercontrol.base.Entry.Targets.SETTINGS
import com.cinexaft.hypercontrol.base.Entry.Targets.SYSTEM_UI
import com.cinexaft.hypercontrol.base.NativeScreen.Page
import com.cinexaft.hypercontrol.base.PageBridge.Strings

object ShortcutPages {
    private const val MARKET = "com.xiaomi.market"
    private const val EASTER_EGGS = "com.android.egg"

    private fun Page.row(titleRes: Int): Preference {
        val preference = Preference(context)
        preference.title = text(titleRes)
        preference.setIconSpaceReserved(false)
        add(preference)
        return preference
    }

    private fun Page.activity(titleRes: Int, packageName: String, className: String) {
        row(titleRes).intent = Intent().setClassName(packageName, className)
    }

    @JvmStatic
    fun extended(page: Page) = with(page) {
        group(R.string.hc_extended)
        activity(R.string.shortcut_notification_history, SETTINGS,
            "$SETTINGS.notification.history.NotificationHistoryActivity")
        activity(R.string.shortcut_extra_dim, SETTINGS, "$SETTINGS.Settings\$ReduceBrightColorsSettingsActivity")
        activity(R.string.shortcut_hidden_apps, SECURITY, "com.miui.privacyapps.ui.PrivacyAppsManageActivity")
        row(R.string.shortcut_all_apps).fragment = "$SETTINGS.applications.manageapplications.ManageApplications"
        row(R.string.shortcut_privacy_options).intent = Intent("android.settings.PRIVACY_SETTINGS")
        activity(R.string.shortcut_high_refresh_rate_apps, "com.xiaomi.misettings",
            "com.xiaomi.misettings.display.RefreshRate.HighRefreshOptionsActivity")
        activity(R.string.shortcut_device_diagnostics, "com.android.devicediagnostics",
            "com.android.devicediagnostics.MainActivity")
        activity(R.string.shortcut_speaker_cleaning, "com.miui.misound",
            "com.miui.misound.cleanspeaker.CleanSpeakerActivity")

        group(R.string.shortcut_stock_android_features)
        activity(R.string.shortcut_memory_usage, SETTINGS, "$SETTINGS.Settings\$AppMemoryUsageActivity")
        row(R.string.shortcut_night_light).fragment = "$SETTINGS.display.NightDisplaySettings"
        activity(R.string.shortcut_battery_optimization, SETTINGS, "$SETTINGS.Settings\$AppBatteryUsageActivity")
        activity(R.string.shortcut_file_manager, "com.google.android.documentsui", "com.android.documentsui.files.FilesActivity")
        activity(R.string.shortcut_display_size, SETTINGS, "$SETTINGS.Settings\$TextReadingSettingsActivity")
        activity(R.string.shortcut_location_services, SETTINGS, "$SETTINGS.Settings\$ScanningSettingsActivity")
        activity(R.string.shortcut_usage_statistics, SETTINGS, "$SETTINGS.UsageStatsActivity")

        group(R.string.shortcut_easter_eggs)
        activity(R.string.shortcut_android_easter_egg, "android", "com.android.internal.app.PlatLogoActivity")
        activity(R.string.shortcut_paint, EASTER_EGGS, "$EASTER_EGGS.paint.PaintActivity")
        activity(R.string.shortcut_squares, EASTER_EGGS, "$EASTER_EGGS.quares.QuaresActivity")
        activity(R.string.shortcut_dessert_case, SYSTEM_UI, "$SYSTEM_UI.DessertCase")
        activity(R.string.shortcut_spaceship, EASTER_EGGS, "$EASTER_EGGS.landroid.MainActivity")
    }

    @JvmStatic
    fun ads(page: Page) = with(page) {
        group(Strings.appLabel(context, SECURITY))
        activity(R.string.shortcut_recommendation_ads, SECURITY, "com.miui.securityscan.ui.settings.SettingsPrivacyActivity")
        activity(R.string.shortcut_app_ads, SECURITY, "com.miui.appmanager.AppManagerSettings")

        group(Strings.appLabel(context, MARKET))
        activity(R.string.shortcut_rewards_ads, MARKET,
            "$MARKET.business_ui.settings.function.FunctionSettingsFragmentActivity")
        activity(R.string.shortcut_service_ads, MARKET,
            "$MARKET.business_ui.settings.recommend.RecommendSettingsFragmentActivity")
        activity(R.string.shortcut_notification_ads, MARKET, "$MARKET.ui.NotificationSettingsActivity")

        group(R.string.shortcut_system_and_app_ads)
        activity(R.string.shortcut_system_ads, "com.xiaomi.account", "com.xiaomi.account.settings.SystemAdActivity")
        activity(R.string.shortcut_cleaner_ads, "com.miui.cleanmaster", "com.miui.optimizecenter.settings.SettingsActivity")
        activity(R.string.shortcut_download_ads, "$DOWNLOADS.ui", "$DOWNLOADS.ui.activity.InfoFlowSettingActivity")
        activity(R.string.shortcut_calendar_ads, "com.android.calendar",
            "com.android.calendar.settings.UserExperienceActionBarActivity")
        activity(R.string.shortcut_themes_ads, "com.android.thememanager",
            "com.android.thememanager.activity.PrivacySettingsActivity")
        activity(R.string.shortcut_wallet_ads, "com.mipay.wallet", "com.mipay.wallet.app.settings.MiuiStyleSettingActivity")
        activity(R.string.shortcut_community_ads, "com.xiaomi.vipaccount",
            "com.xiaomi.vipaccount.ui.setting.HighSettingsActivity")
        activity(R.string.shortcut_business_hall_ads, "com.android.contacts", "com.mobile.businesshall.ui.about.BhAboutActivity")
        activity(R.string.shortcut_app_vault_ads, "com.miui.personalassistant",
            "com.miui.personalassistant.settings.PASettingActivity")
        activity(R.string.shortcut_package_installer_ads, "com.miui.packageinstaller",
            "com.android.packageinstaller.SettingsActivity")
        activity(R.string.shortcut_browser_ads, "com.android.browser",
            "com.android.browser.preferences.activity.CustomizationPreferenceActivity")
        activity(R.string.shortcut_mi_music_ads, "com.miui.player", "com.miui.player.phone.ui.MusicSettings")
        activity(R.string.shortcut_voice_assistant_ads, "com.miui.voiceassist",
            "com.xiaomi.voiceassistant.settings.PrivacySettingsActivity")
        activity(R.string.shortcut_sogou_keyboard_ads, "com.sohu.inputmethod.sogou.xiaomi",
            "com.sohu.inputmethod.settings.activity.AdvertisementSettings")
        activity(R.string.shortcut_mi_video_service, "com.miui.video",
            "com.miui.video.feature.mine.setting.DevelopSettingActivity")
        activity(R.string.shortcut_youpin_ads, "com.xiaomi.youpin", "com.xiaomi.profile.model.setting.SettingActivity")
        activity(R.string.shortcut_hyperos_engine_ads, "com.xiaomi.aicr", "com.xiaomi.aicr.PrivacyManagerActivity")
        activity(R.string.shortcut_mi_video_ads, "com.miui.video", "com.miui.video.feature.mine.setting.SettingActivity")
        activity(R.string.shortcut_global_search_ads, "com.android.quicksearchbox",
            "com.android.quicksearchbox.preferences.SearchSettingsPreferenceActivity")
    }
}
