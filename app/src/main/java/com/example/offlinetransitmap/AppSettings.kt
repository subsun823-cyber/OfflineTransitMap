package com.example.offlinetransitmap

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) {
    SYSTEM("端末に合わせる"), LIGHT("ライト"), DARK("ダーク");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromStored(value: String?): ThemeMode = entries.firstOrNull { it.name == value } ?: LIGHT
    }
}

data class AppPreferences(
    val theme: ThemeMode = ThemeMode.LIGHT,
    val showPoiNames: Boolean = true,
    val showPoiIcons: Boolean = true,
    val keepScreenOnDuringNavigation: Boolean = false,
    // 省電力モード（外出時のバッテリー節約：ナビ描画FPS・GPS頻度・リアルタイム通信間隔をさらに抑える）
    val batterySaverMode: Boolean = false,
    val autoCheckTransitUpdates: Boolean = true,
    val customManifestUrl: String = "",
    val customMapBaseUrl: String = "",
    // 公共交通オープンデータセンター (ODPT) 標準APIキー (西東京バス GTFS-RT・通常API api.odpt.org 用)
    val odptApiKey: String = "",
    // 公共交通オープンデータセンター (ODPT) チャレンジAPIキー (JR東日本 リアルタイム GTFS-RT / odpt:Train api-challenge.odpt.org 用)
    val odptChallengeApiKey: String = "",
    // 趣味モード（鉄道ライブ＆撮影）
    val hobbyCrossingMode: Boolean = false,
    val hobbyLiveTrains: Boolean = true,
    val hobbyTrainLineFilter: String = "",
    val hobbyHighlightCrossings: Boolean = true,
    val hobbySunGuide: Boolean = true,
    val hobbyCrossingAlert: Boolean = true,
    val hobbyCompositionGrid: Boolean = false,
    // 車内LCDモニター テスト用モード（現地に行かずに確認可能）
    val lcdTestMode: Boolean = false,
    // ナビ開始時の車両斜め側面図→車内LCDモニター導入アニメーション（テスト機能・切替可）
    val lcdIntroAnimationEnabled: Boolean = true,
    // AIあいまい検索（端末処理型簡易AI + Gemini API連携）
    val aiFuzzySearchEnabled: Boolean = true,
    val geminiApiKey: String = "",
    // 地図上に表示・受信するリアルタイムバス事業者の選択（OFFの会社は通信もスキップ）
    val showRealtimeNishiTokyoBus: Boolean = true,
    val showRealtimeKeioBus: Boolean = true,
    val showRealtimeKanachuBus: Boolean = true,
    // 初回起動時の機能紹介（オンボーディング）を表示済みかどうか
    val hasCompletedOnboarding: Boolean = false,
    // 通知バーにマイ駅次発・運行情報を常駐表示するか（ユーザー任意ON/OFF）
    val quickStatusNotificationEnabled: Boolean = false,
    // 運行情報の遅延・運転見合わせを検知した際に通知するか
    val delayAlertNotificationEnabled: Boolean = true
) {
    fun enabledRealtimeBusOperators(): Set<String> = buildSet {
        if (showRealtimeNishiTokyoBus) add(MultiBusRealtimeManager.OP_NISHITOKYO)
        if (showRealtimeKeioBus) add(MultiBusRealtimeManager.OP_KEIO)
        if (showRealtimeKanachuBus) add(MultiBusRealtimeManager.OP_KANACHU)
    }
}

// 小さな設定だけを保存する。地図・時刻表データには触れない。
class AppSettings(private val storage: SharedPreferences) {
    var value by mutableStateOf(
        AppPreferences(
            theme = ThemeMode.fromStored(storage.getString("theme", null)),
            showPoiNames = storage.getBoolean("poi_names", true),
            showPoiIcons = storage.getBoolean("poi_icons", true),
            keepScreenOnDuringNavigation = storage.getBoolean("navigation_screen_on", false),
            batterySaverMode = storage.getBoolean("battery_saver_mode", false),
            autoCheckTransitUpdates = storage.getBoolean("auto_check_transit_updates", true),
            customManifestUrl = storage.getString("transit_manifest_url", "") ?: "",
            customMapBaseUrl = storage.getString("map_base_url", "") ?: "",
            odptApiKey = storage.getString("odpt_api_key", "") ?: "",
            odptChallengeApiKey = storage.getString("odpt_challenge_api_key", "") ?: "",
            hobbyCrossingMode = storage.getBoolean("hobby_crossing_mode", false),
            hobbyLiveTrains = storage.getBoolean("hobby_live_trains", true),
            hobbyTrainLineFilter = storage.getString("hobby_train_line_filter", "") ?: "",
            hobbyHighlightCrossings = storage.getBoolean("hobby_highlight_crossings", true),
            hobbySunGuide = storage.getBoolean("hobby_sun_guide", true),
            hobbyCrossingAlert = storage.getBoolean("hobby_crossing_alert", true),
            hobbyCompositionGrid = storage.getBoolean("hobby_composition_grid", false),
            lcdTestMode = storage.getBoolean("lcd_test_mode", false),
            lcdIntroAnimationEnabled = storage.getBoolean("lcd_intro_animation", true),
            aiFuzzySearchEnabled = storage.getBoolean("ai_fuzzy_search_enabled", true),
            geminiApiKey = storage.getString("gemini_api_key", "") ?: "",
            showRealtimeNishiTokyoBus = storage.getBoolean("show_rt_bus_nishitokyo", true),
            showRealtimeKeioBus = storage.getBoolean("show_rt_bus_keio", true),
            showRealtimeKanachuBus = storage.getBoolean("show_rt_bus_kanachu", true),
            hasCompletedOnboarding = storage.getBoolean("has_completed_onboarding", false),
            quickStatusNotificationEnabled = storage.getBoolean("quick_status_notif_enabled", false),
            delayAlertNotificationEnabled = storage.getBoolean("delay_alert_notif_enabled", true)
        )
    )
        private set

    fun update(preferences: AppPreferences) {
        storage.edit()
            .putString("theme", preferences.theme.name)
            .putBoolean("poi_names", preferences.showPoiNames)
            .putBoolean("poi_icons", preferences.showPoiIcons)
            .putBoolean("navigation_screen_on", preferences.keepScreenOnDuringNavigation)
            .putBoolean("battery_saver_mode", preferences.batterySaverMode)
            .putBoolean("auto_check_transit_updates", preferences.autoCheckTransitUpdates)
            .putString("transit_manifest_url", preferences.customManifestUrl)
            .putString("map_base_url", preferences.customMapBaseUrl)
            .putString("odpt_api_key", preferences.odptApiKey)
            .putString("odpt_challenge_api_key", preferences.odptChallengeApiKey)
            .putBoolean("hobby_crossing_mode", preferences.hobbyCrossingMode)
            .putBoolean("hobby_live_trains", preferences.hobbyLiveTrains)
            .putString("hobby_train_line_filter", preferences.hobbyTrainLineFilter)
            .putBoolean("hobby_highlight_crossings", preferences.hobbyHighlightCrossings)
            .putBoolean("hobby_sun_guide", preferences.hobbySunGuide)
            .putBoolean("hobby_crossing_alert", preferences.hobbyCrossingAlert)
            .putBoolean("hobby_composition_grid", preferences.hobbyCompositionGrid)
            .putBoolean("lcd_test_mode", preferences.lcdTestMode)
            .putBoolean("lcd_intro_animation", preferences.lcdIntroAnimationEnabled)
            .putBoolean("ai_fuzzy_search_enabled", preferences.aiFuzzySearchEnabled)
            .putString("gemini_api_key", preferences.geminiApiKey)
            .putBoolean("show_rt_bus_nishitokyo", preferences.showRealtimeNishiTokyoBus)
            .putBoolean("show_rt_bus_keio", preferences.showRealtimeKeioBus)
            .putBoolean("show_rt_bus_kanachu", preferences.showRealtimeKanachuBus)
            .putBoolean("has_completed_onboarding", preferences.hasCompletedOnboarding)
            .putBoolean("quick_status_notif_enabled", preferences.quickStatusNotificationEnabled)
            .putBoolean("delay_alert_notif_enabled", preferences.delayAlertNotificationEnabled)
            .apply()
        value = preferences
    }

    companion object {
        fun readStoredOdptApiKey(context: Context): String? {
            return runCatching {
                context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                    .getString("odpt_api_key", "")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        fun readStoredOdptChallengeApiKey(context: Context): String? {
            return runCatching {
                context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                    .getString("odpt_challenge_api_key", "")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }
    }
}
