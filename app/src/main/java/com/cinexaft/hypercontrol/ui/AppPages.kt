package com.cinexaft.hypercontrol.ui

import android.content.Intent
import com.android.settingslib.miuisettings.preference.Preference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.Keys
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.ModuleStrings
import com.cinexaft.hypercontrol.ui.NativeScreen.Pages

object AppPages {
    @JvmStatic
    fun frameworkGeneral(page: Page) {
        page.group(null)
            .option("system_framework_flag_secure", R.string.hc_secure, R.string.hc_secure_desc)
            .option("system_framework_passkey", R.string.hc_passkey, R.string.hc_passkey_desc)
            .option("system_framework_safe_volume", R.string.hc_safe_volume, R.string.hc_safe_volume_desc)
            .option(State.key(State.CLEANER), R.string.hc_disable_cleaner, R.string.hc_disable_cleaner_desc)
            .feature(State.RUNNING_RECENTS, R.string.hc_running_recents, R.string.hc_running_recents_desc)
            .feature(State.FREEFORM_UNLIMITED, R.string.hc_freeform_unlimited, R.string.hc_freeform_unlimited_desc)
    }

    @JvmStatic
    fun core(page: Page) {
        page.group(null)
        Pages.link(page, Pages.FRAMEWORK_GENERAL)

        page.group(R.string.hc_n_title)
            .option(Keys.key(0), R.string.hc_cp0, R.string.hc_cpd0)
            .option(Keys.key(1), R.string.hc_cp1, R.string.hc_cpd1)
            .option(Keys.key(2), R.string.hc_cp2, R.string.hc_cpd2)
            .option(Keys.key(3), R.string.hc_cp3, R.string.hc_cpd3)
            .option(Keys.key(4), R.string.hc_cp4, R.string.hc_cpd4)
            .option(Keys.key(5), R.string.hc_cp5, R.string.hc_cpd5)
            .option(Keys.key(6), R.string.hc_cp6, R.string.hc_cpd6)
            .option(Keys.key(7), R.string.hc_cp7, R.string.hc_cpd7)
            .option(Keys.key(8), R.string.hc_cp8, R.string.hc_cpd8)
            .option(Keys.key(9), R.string.hc_cp9, R.string.hc_cpd9)
    }

    @JvmStatic
    fun settings(page: Page) {
        page.group(null)
            .feature(25, R.string.hc_settings_simplified_color, R.string.hc_settings_simplified_color_desc)
    }

    @JvmStatic
    fun statusBar(page: Page) {
        page.group(null)
            .feature(7, R.string.hc_ui7, R.string.hc_ui18)
            .feature(8, R.string.hc_ui8, R.string.hc_ui19)
            .feature(9, R.string.hc_ui9, R.string.hc_ui20)
            .feature(10, R.string.hc_ui10, R.string.hc_ui21)
            .feature(12, R.string.hc_ui11, R.string.hc_ui22)
            .feature(35, R.string.hc_ui35, R.string.hc_ui35_desc)
            .feature(36, R.string.hc_ui36, R.string.hc_ui36_desc)
            .feature(37, R.string.hc_ui37, R.string.hc_empty_summary)
            .add(MobileTextPreference(page))
    }

    @JvmStatic
    fun controlCenter(page: Page) {
        page.group(null)
            .feature(42, R.string.hc_shade_icons, R.string.hc_shade_icons_desc)
            .feature(43, R.string.hc_shade_tail, R.string.hc_shade_tail_desc)
            .feature(44, R.string.hc_control_center_shade_motion, R.string.hc_control_center_shade_motion_desc)
            .add(BlurSliderPreference(page))
            .feature(28, R.string.hc_control_center_shape, R.string.hc_control_center_shape_desc)
            .feature(38, R.string.hc_ui38, R.string.hc_ui38_desc)
            .feature(39, R.string.hc_ui39, R.string.hc_ui39_desc)
            .add(MobileTextPreference(page, State.SIM1_TXT, R.string.hc_sim1_text))
            .add(MobileTextPreference(page, State.SIM2_TXT, R.string.hc_sim2_text))
    }

    @JvmStatic
    fun systemUi(page: Page) {
        page.group(null)
        Pages.link(page, Pages.SYSTEM_UI_STATUS)
        Pages.link(page, Pages.SYSTEM_UI_CONTROL_CENTER)

        page.group(R.string.hc_super_island)
            .feature(0, R.string.hc_ui6, R.string.hc_ui17)
            .feature(31, R.string.hc_island_pull_down_stretch, R.string.hc_island_pull_down_stretch_desc)
            .feature(32, R.string.hc_media_island_unlock_whitelist, R.string.hc_media_island_unlock_whitelist_desc)
        page.group(R.string.hc_lockscreen)
            .feature(33, R.string.hc_persistent_lockscreen_notifications, R.string.hc_persistent_lockscreen_notifications_desc)
        page.group(R.string.hc_windowing)
            .feature(State.FREEFORM_DOTS, R.string.hc_freeform_dots, R.string.hc_freeform_dots_desc)
            .feature(State.FREEFORM_LINE, R.string.hc_freeform_line, R.string.hc_freeform_line_desc)
            .feature(24, R.string.hc_ui28, R.string.hc_ui29)
    }

    @JvmStatic
    fun sound(page: Page) {
        page.group(null)
            .feature(State.HEADSET_AUTO, R.string.hc_headset_auto, R.string.hc_headset_auto_desc)
            .feature(State.DEVICE_EFFECT, R.string.hc_device_effect, R.string.hc_device_effect_desc)
    }

    @JvmStatic
    fun power(page: Page) {
        page.group(null)
            .feature(3, R.string.hc_ui13, R.string.hc_ui24)
            .feature(4, R.string.hc_ui14, R.string.hc_ui25)
            .feature(State.POWER_WHITELIST, R.string.hc_power_keep_whitelist, R.string.hc_power_keep_whitelist_desc)
    }

    @JvmStatic
    fun html(page: Page) {
        page.group(null).feature(5, R.string.hc_ui15, R.string.hc_ui26)
    }

    @JvmStatic
    fun downloads(page: Page) {
        page.group(null).feature(6, R.string.hc_ui16, R.string.hc_ui27)
    }

    @JvmStatic
    fun security(page: Page) {
        page.group(null)
            .feature(23, R.string.hc_sidebar_no_recommend, R.string.hc_sidebar_no_recommend_desc)
            .feature(26, R.string.hc_sc_clipboard, R.string.hc_sc_clipboard_desc)
    }

    @JvmStatic
    fun xms(page: Page) {
        page.group(null)
            .feature(13, R.string.hc_xms_auth, R.string.hc_xms_auth_desc)
    }

    @JvmStatic
    fun wechat(page: Page) {
        page.group(null)
            .feature(18, R.string.hc_wechat_select_original, R.string.hc_wechat_select_original_desc)
            .feature(20, R.string.hc_wechat_no_typing, R.string.hc_wechat_no_typing_desc)
            .feature(21, R.string.hc_wechat_hide_sns_ads, R.string.hc_wechat_hide_sns_ads_desc)
    }

    @JvmStatic
    fun miShare(page: Page) {
        page.group(null)
            .feature(29, R.string.hc_mishare_keep_visible, R.string.hc_mishare_keep_visible_desc)
            .feature(41, R.string.hc_mishare_unlock_turbo, R.string.hc_mishare_unlock_turbo_desc)
            .feature(30, R.string.hc_mishare_open_mt, R.string.hc_mishare_open_mt_desc)
            .choice(40, R.string.hc_mishare_apk_open,
                R.string.hc_mishare_installer, R.string.hc_mishare_mt)
            .feature(34, R.string.hc_mishare_auto_accept, R.string.hc_mishare_auto_accept_desc)
    }

    @JvmStatic
    fun other(page: Page) {
        page.group(null)
        Pages.link(page, Pages.EXTENDED)
        Pages.link(page, Pages.ADS)
        Pages.link(page, Pages.DEBUG)
        Pages.link(page, Pages.BATTERY)

        val googleServices = "com.google.android.gms"
        page.add(Preference(page.context).apply {
            title = ModuleStrings.appLabel(page.context, googleServices)
            setIconSpaceReserved(false)
            intent = Intent(Intent.ACTION_VIEW).setClassName(googleServices, "$googleServices.app.settings.GoogleSettingsLink")
        })
    }
}
