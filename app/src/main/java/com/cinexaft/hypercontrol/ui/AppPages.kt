package com.cinexaft.hypercontrol.ui

import android.content.Intent
import com.android.settingslib.miuisettings.preference.Preference
import com.cinexaft.hypercontrol.R
import com.cinexaft.hypercontrol.base.Entry.Keys
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets.WECHAT
import com.cinexaft.hypercontrol.base.Entry.Targets.XMS
import com.cinexaft.hypercontrol.base.NativeScreen.Page
import com.cinexaft.hypercontrol.base.NativeScreen.Pages
import com.cinexaft.hypercontrol.base.PageBridge.Strings
import com.cinexaft.hypercontrol.hook.mishare.MiShareHooks

object AppPages {
    @JvmStatic
    fun core(page: Page) {
        page.group(R.string.hc_framework)
            .option("system_framework_flag_secure", R.string.hc_secure, R.string.hc_secure_desc)
            .option("system_framework_passkey", R.string.hc_passkey, R.string.hc_passkey_desc)
            .option("system_framework_safe_volume", R.string.hc_safe_volume, R.string.hc_safe_volume_desc)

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
            .feature(25, R.string.hc_settings_simplified_color, R.string.hc_empty_summary)
    }

    @JvmStatic
    fun systemUi(page: Page) {
        page.group(R.string.hc_ui1)
            .feature(7, R.string.hc_ui7, R.string.hc_ui18)
            .feature(8, R.string.hc_ui8, R.string.hc_ui19)
            .feature(9, R.string.hc_ui9, R.string.hc_ui20)
            .feature(10, R.string.hc_ui10, R.string.hc_ui21)
            .feature(12, R.string.hc_ui11, R.string.hc_ui22)
            .feature(35, R.string.hc_ui35, R.string.hc_empty_summary)
            .feature(36, R.string.hc_ui36, R.string.hc_empty_summary)
            .feature(37, R.string.hc_ui37, R.string.hc_empty_summary)
            .add(MobileTextPreference(page))

        page.group(R.string.hc_control_center)
            .feature(42, R.string.hc_shade_icons, R.string.hc_shade_icons_desc)
            .feature(43, R.string.hc_shade_tail, R.string.hc_empty_summary)
            .feature(44, R.string.hc_control_center_shade_motion, R.string.hc_empty_summary)
            .add(MobileTextPreference(page, State.CC_BLUR, R.string.hc_control_center_blur))
            .feature(28, R.string.hc_control_center_shape, R.string.hc_control_center_shape_desc)
            .feature(38, R.string.hc_ui38, R.string.hc_empty_summary)
            .feature(39, R.string.hc_ui39, R.string.hc_empty_summary)
            .add(MobileTextPreference(page, State.SIM1_TXT, R.string.hc_sim1_text))
            .add(MobileTextPreference(page, State.SIM2_TXT, R.string.hc_sim2_text))
        page.group(R.string.hc_super_island)
            .feature(0, R.string.hc_ui6, R.string.hc_ui17)
            .feature(31, R.string.hc_island_pull_down_stretch, R.string.hc_empty_summary)
            .feature(32, R.string.hc_media_island_unlock_whitelist, R.string.hc_empty_summary)
        page.group(R.string.hc_lockscreen)
            .feature(33, R.string.hc_persistent_lockscreen_notifications, R.string.hc_empty_summary)
        page.group(R.string.hc_windowing)
            .feature(24, R.string.hc_ui28, R.string.hc_ui29)
    }

    @JvmStatic
    fun power(page: Page) {
        page.group(R.string.hc_ui3)
            .feature(3, R.string.hc_ui13, R.string.hc_ui24)
            .feature(4, R.string.hc_ui14, R.string.hc_ui25)
    }

    @JvmStatic
    fun html(page: Page) {
        page.group(R.string.hc_ui4).feature(5, R.string.hc_ui15, R.string.hc_ui26)
    }

    @JvmStatic
    fun downloads(page: Page) {
        page.group(R.string.hc_ui5).feature(6, R.string.hc_ui16, R.string.hc_ui27)
    }

    @JvmStatic
    fun security(page: Page) {
        page.group(R.string.hc_sidebar)
            .feature(23, R.string.hc_sidebar_no_recommend, R.string.hc_sidebar_no_recommend_desc)
        page.group(R.string.hc_purify)
            .feature(26, R.string.hc_sc_clipboard, R.string.hc_empty_summary)
            .feature(27, R.string.hc_sc_battery, R.string.hc_empty_summary)
    }

    @JvmStatic
    fun xms(page: Page) {
        page.group(page.screen.title ?: Strings.appLabel(page.context, XMS))
            .feature(13, R.string.hc_xms_auth, R.string.hc_xms_auth_desc)
    }

    @JvmStatic
    fun wechat(page: Page) {
        page.group(page.screen.title ?: Strings.appLabel(page.context, WECHAT))
            .feature(18, R.string.hc_wechat_select_original, R.string.hc_wechat_select_original_desc)
            .feature(20, R.string.hc_wechat_no_typing, R.string.hc_wechat_no_typing_desc)
            .feature(21, R.string.hc_wechat_hide_sns_ads, R.string.hc_wechat_hide_sns_ads_desc)
    }

    @JvmStatic
    fun miShare(page: Page) {
        page.group(null)
            .feature(MiShareHooks.KEEP_VISIBLE, R.string.hc_mishare_keep_visible, R.string.hc_mishare_keep_visible_desc)
            .feature(MiShareHooks.UNLOCK_TURBO, R.string.hc_mishare_unlock_turbo, R.string.hc_mishare_unlock_turbo_desc)
            .feature(MiShareHooks.OPEN_WITH_MT, R.string.hc_mishare_open_mt, R.string.hc_mishare_open_mt_desc)
            .choice(MiShareHooks.APK_WITH_MT, R.string.hc_mishare_apk_open,
                R.string.hc_mishare_installer, R.string.hc_mishare_mt)
            .feature(MiShareHooks.AUTO_ACCEPT, R.string.hc_mishare_auto_accept, R.string.hc_mishare_auto_accept_desc)
    }

    @JvmStatic
    fun other(page: Page) {
        page.group(null)
        Pages.link(page, Pages.EXTENDED)
        Pages.link(page, Pages.ADS)
        Pages.link(page, Pages.DEBUG)

        val googleServices = "com.google.android.gms"
        page.add(Preference(page.context).apply {
            title = Strings.appLabel(page.context, googleServices)
            setIconSpaceReserved(false)
            intent = Intent(Intent.ACTION_VIEW).setClassName(googleServices, "$googleServices.app.settings.GoogleSettingsLink")
        })
    }
}
