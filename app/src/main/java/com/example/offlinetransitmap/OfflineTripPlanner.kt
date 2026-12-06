package com.example.offlinetransitmap

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

// ============================================================================
// 1. データモデル（オフライン行程表 & AI対話状態）
// ============================================================================

enum class TripPace(val label: String, val stayMultiplier: Double, val defaultStopCount: Int, val emoji: String) {
    RELAXED("ゆったり", 1.35, 3, "🐢"),
    BALANCED("標準", 1.0, 4, "🚶"),
    PACKED("充実", 0.78, 5, "⚡")
}

enum class TripTheme(val label: String, val emoji: String) {
    SIGHTSEEING("観光・名所", "🗼"),
    GOURMET("グルメ・食べ歩き", "🍜"),
    CAFE_WALK("カフェ＆散歩", "☕"),
    SHRINE_HISTORY("寺社・歴史", "⛩️"),
    NATURE_PARK("公園・自然", "🌳"),
    SHOPPING("ショッピング", "🛍️"),
    ONSEN("温泉・銭湯", "♨️"),
    RAILFAN("乗り鉄・踏切・撮影", "🚃")
}

data class TripPlanPreferences(
    val originName: String = "現在地",
    val originLat: Double? = null,
    val originLon: Double? = null,
    val originSpecified: Boolean = false,
    val areaQuery: String = "",
    val startHour: Int = 10,
    val startMinute: Int = 0,
    val startTimeSpecified: Boolean = false,
    val endDeadlineHour: Int? = null,
    val endDeadlineMinute: Int = 0,
    val targetDurationHours: Double = 5.0,
    val pace: TripPace = TripPace.BALANCED,
    val themes: List<TripTheme> = emptyList(),
    val foodHint: String? = null,
    val avoidPaidTrains: Boolean = false,
    val travelMode: TravelMode = TravelMode.TRANSIT,
    val includeReturn: Boolean = true,
    val desiredStopCount: Int? = null,
    val excludedSpotKeywords: List<String> = emptyList(),
    val extraRequestedKeywords: List<String> = emptyList()
)

data class TripLegPlan(
    val fromName: String,
    val fromLat: Double,
    val fromLon: Double,
    val toName: String,
    val toLat: Double,
    val toLon: Double,
    val travelMode: TravelMode,
    val departureTime: String,
    val arrivalTime: String,
    val durationMinutes: Int,
    val fareYen: Int,
    val transfers: Int,
    val summaryLine: String,
    val avoidPaidTrains: Boolean = false
)

data class TripPlanStop(
    val order: Int,
    val name: String,
    val categoryLabel: String,
    val emoji: String,
    val lat: Double,
    val lon: Double,
    val detail: String,
    val arrivalTime: String,
    val departureTime: String,
    val stayMinutes: Int,
    val tip: String = "",
    val legFromPrevious: TripLegPlan? = null
)

data class OfflineTripPlan(
    val id: String,
    val title: String,
    val subtitle: String,
    val createdAtMillis: Long,
    val dateLabel: String,
    val originName: String,
    val originLat: Double,
    val originLon: Double,
    val areaName: String,
    val startTime: String,
    val endTime: String,
    val totalFareYen: Int,
    val totalWalkMinutes: Int,
    val totalTransitMinutes: Int,
    val usedCloudGemini: Boolean,
    val aiSummary: String,
    val stops: List<TripPlanStop>,
    val returnLeg: TripLegPlan? = null,
    val preferences: TripPlanPreferences = TripPlanPreferences()
)

data class TripThinkingStep(
    val title: String,
    val detail: String = "",
    val isDone: Boolean = true,
    val isError: Boolean = false
)

data class TripChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val plan: OfflineTripPlan? = null,
    val isCloudGemini: Boolean = false,
    val timestampLabel: String = "",
    val thinkingSteps: List<TripThinkingStep> = emptyList(),
    val thoughtSummary: String? = null,
    val modelLabel: String? = null
)

data class TripGenerationResult(
    val plan: OfflineTripPlan,
    val aiReply: String,
    val usedCloudGemini: Boolean,
    val thinkingSteps: List<TripThinkingStep> = emptyList(),
    val thoughtSummary: String? = null,
    val modelLabel: String? = null
)

data class TripProposalHistoryEntry(
    val id: String,
    val prompt: String,
    val aiReply: String,
    val createdAtMillis: Long,
    val modelLabel: String? = null,
    val thoughtSummary: String? = null,
    val plan: OfflineTripPlan
)

/**
 * 分数を自然な日本語の「〇時間〇分」表記へ整形する（60分未満は「〇〇分」、端数0分は「〇時間」）。
 */
internal fun formatTripDurationJp(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h <= 0 -> "${m}分"
        m == 0 -> "${h}時間"
        else -> "${h}時間${m}分"
    }
}

// ============================================================================
// 2. Pure-Kotlin JSON シリアライザ（JVM単体テスト対応 & オフライン永続化）
// ============================================================================

internal object TripPlanSerializer {

    fun encodeList(plans: List<OfflineTripPlan>): String {
        val sb = StringBuilder()
        sb.append('[')
        plans.forEachIndexed { idx, plan ->
            if (idx > 0) sb.append(',')
            appendPlan(sb, plan)
        }
        sb.append(']')
        return sb.toString()
    }

    fun parseRaw(raw: String): Any? = MiniJsonParser(raw).parseValue()

    fun decodeList(raw: String): List<OfflineTripPlan> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val parsed = MiniJsonParser(raw).parseValue() as? List<*> ?: return emptyList()
            parsed.mapNotNull { (it as? Map<*, *>)?.let(::mapToPlan) }
        }.getOrDefault(emptyList())
    }

    fun encodeHistoryList(entries: List<TripProposalHistoryEntry>): String {
        val sb = StringBuilder()
        sb.append('[')
        entries.forEachIndexed { idx, entry ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            appendField(sb, "id", first = true) { appendStr(sb, entry.id) }
            appendField(sb, "prompt") { appendStr(sb, entry.prompt) }
            appendField(sb, "aiReply") { appendStr(sb, entry.aiReply) }
            appendField(sb, "createdAtMillis") { sb.append(entry.createdAtMillis) }
            appendField(sb, "modelLabel") {
                val ml = entry.modelLabel
                if (ml == null) sb.append("null") else appendStr(sb, ml)
            }
            appendField(sb, "thoughtSummary") {
                val ts = entry.thoughtSummary
                if (ts == null) sb.append("null") else appendStr(sb, ts)
            }
            appendField(sb, "plan") { appendPlan(sb, entry.plan) }
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeHistoryList(raw: String): List<TripProposalHistoryEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val parsed = MiniJsonParser(raw).parseValue() as? List<*> ?: return emptyList()
            parsed.mapNotNull { rawItem ->
                val m = rawItem as? Map<*, *> ?: return@mapNotNull null
                val id = m.str("id")
                val plan = (m["plan"] as? Map<*, *>)?.let(::mapToPlan) ?: return@mapNotNull null
                if (id.isBlank()) return@mapNotNull null
                TripProposalHistoryEntry(
                    id = id,
                    prompt = m.str("prompt"),
                    aiReply = m.str("aiReply"),
                    createdAtMillis = m.longVal("createdAtMillis", plan.createdAtMillis),
                    modelLabel = m.strOrNull("modelLabel"),
                    thoughtSummary = m.strOrNull("thoughtSummary"),
                    plan = plan
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun appendStr(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private fun appendField(sb: StringBuilder, key: String, first: Boolean = false, valueWriter: () -> Unit) {
        if (!first) sb.append(',')
        appendStr(sb, key)
        sb.append(':')
        valueWriter()
    }

    private fun appendLeg(sb: StringBuilder, leg: TripLegPlan?) {
        if (leg == null) {
            sb.append("null")
            return
        }
        sb.append('{')
        appendField(sb, "fromName", first = true) { appendStr(sb, leg.fromName) }
        appendField(sb, "fromLat") { sb.append(leg.fromLat) }
        appendField(sb, "fromLon") { sb.append(leg.fromLon) }
        appendField(sb, "toName") { appendStr(sb, leg.toName) }
        appendField(sb, "toLat") { sb.append(leg.toLat) }
        appendField(sb, "toLon") { sb.append(leg.toLon) }
        appendField(sb, "travelMode") { appendStr(sb, leg.travelMode.name) }
        appendField(sb, "departureTime") { appendStr(sb, leg.departureTime) }
        appendField(sb, "arrivalTime") { appendStr(sb, leg.arrivalTime) }
        appendField(sb, "durationMinutes") { sb.append(leg.durationMinutes) }
        appendField(sb, "fareYen") { sb.append(leg.fareYen) }
        appendField(sb, "transfers") { sb.append(leg.transfers) }
        appendField(sb, "summaryLine") { appendStr(sb, leg.summaryLine) }
        appendField(sb, "avoidPaidTrains") { sb.append(leg.avoidPaidTrains) }
        sb.append('}')
    }

    private fun appendPrefs(sb: StringBuilder, p: TripPlanPreferences) {
        sb.append('{')
        appendField(sb, "originName", first = true) { appendStr(sb, p.originName) }
        appendField(sb, "originLat") { sb.append(p.originLat?.toString() ?: "null") }
        appendField(sb, "originLon") { sb.append(p.originLon?.toString() ?: "null") }
        appendField(sb, "originSpecified") { sb.append(p.originSpecified) }
        appendField(sb, "areaQuery") { appendStr(sb, p.areaQuery) }
        appendField(sb, "startHour") { sb.append(p.startHour) }
        appendField(sb, "startMinute") { sb.append(p.startMinute) }
        appendField(sb, "endDeadlineHour") { sb.append(p.endDeadlineHour?.toString() ?: "null") }
        appendField(sb, "endDeadlineMinute") { sb.append(p.endDeadlineMinute) }
        appendField(sb, "startTimeSpecified") { sb.append(p.startTimeSpecified) }
        appendField(sb, "targetDurationHours") { sb.append(p.targetDurationHours) }
        appendField(sb, "pace") { appendStr(sb, p.pace.name) }
        appendField(sb, "themes") {
            sb.append('[')
            p.themes.forEachIndexed { i, t ->
                if (i > 0) sb.append(',')
                appendStr(sb, t.name)
            }
            sb.append(']')
        }
        appendField(sb, "foodHint") { if (p.foodHint == null) sb.append("null") else appendStr(sb, p.foodHint) }
        appendField(sb, "avoidPaidTrains") { sb.append(p.avoidPaidTrains) }
        appendField(sb, "travelMode") { appendStr(sb, p.travelMode.name) }
        appendField(sb, "includeReturn") { sb.append(p.includeReturn) }
        appendField(sb, "desiredStopCount") { sb.append(p.desiredStopCount?.toString() ?: "null") }
        appendField(sb, "excludedSpotKeywords") {
            sb.append('[')
            p.excludedSpotKeywords.forEachIndexed { i, k ->
                if (i > 0) sb.append(',')
                appendStr(sb, k)
            }
            sb.append(']')
        }
        appendField(sb, "extraRequestedKeywords") {
            sb.append('[')
            p.extraRequestedKeywords.forEachIndexed { i, k ->
                if (i > 0) sb.append(',')
                appendStr(sb, k)
            }
            sb.append(']')
        }
        sb.append('}')
    }

    private fun appendPlan(sb: StringBuilder, plan: OfflineTripPlan) {
        sb.append('{')
        appendField(sb, "id", first = true) { appendStr(sb, plan.id) }
        appendField(sb, "title") { appendStr(sb, plan.title) }
        appendField(sb, "subtitle") { appendStr(sb, plan.subtitle) }
        appendField(sb, "createdAtMillis") { sb.append(plan.createdAtMillis) }
        appendField(sb, "dateLabel") { appendStr(sb, plan.dateLabel) }
        appendField(sb, "originName") { appendStr(sb, plan.originName) }
        appendField(sb, "originLat") { sb.append(plan.originLat) }
        appendField(sb, "originLon") { sb.append(plan.originLon) }
        appendField(sb, "areaName") { appendStr(sb, plan.areaName) }
        appendField(sb, "startTime") { appendStr(sb, plan.startTime) }
        appendField(sb, "endTime") { appendStr(sb, plan.endTime) }
        appendField(sb, "totalFareYen") { sb.append(plan.totalFareYen) }
        appendField(sb, "totalWalkMinutes") { sb.append(plan.totalWalkMinutes) }
        appendField(sb, "totalTransitMinutes") { sb.append(plan.totalTransitMinutes) }
        appendField(sb, "usedCloudGemini") { sb.append(plan.usedCloudGemini) }
        appendField(sb, "aiSummary") { appendStr(sb, plan.aiSummary) }
        appendField(sb, "stops") {
            sb.append('[')
            plan.stops.forEachIndexed { idx, s ->
                if (idx > 0) sb.append(',')
                sb.append('{')
                appendField(sb, "order", first = true) { sb.append(s.order) }
                appendField(sb, "name") { appendStr(sb, s.name) }
                appendField(sb, "categoryLabel") { appendStr(sb, s.categoryLabel) }
                appendField(sb, "emoji") { appendStr(sb, s.emoji) }
                appendField(sb, "lat") { sb.append(s.lat) }
                appendField(sb, "lon") { sb.append(s.lon) }
                appendField(sb, "detail") { appendStr(sb, s.detail) }
                appendField(sb, "arrivalTime") { appendStr(sb, s.arrivalTime) }
                appendField(sb, "departureTime") { appendStr(sb, s.departureTime) }
                appendField(sb, "stayMinutes") { sb.append(s.stayMinutes) }
                appendField(sb, "tip") { appendStr(sb, s.tip) }
                appendField(sb, "legFromPrevious") { appendLeg(sb, s.legFromPrevious) }
                sb.append('}')
            }
            sb.append(']')
        }
        appendField(sb, "returnLeg") { appendLeg(sb, plan.returnLeg) }
        appendField(sb, "preferences") { appendPrefs(sb, plan.preferences) }
        sb.append('}')
    }

    private fun Map<*, *>.str(k: String, def: String = ""): String = this[k] as? String ?: def
    private fun Map<*, *>.strOrNull(k: String): String? = this[k] as? String
    private fun Map<*, *>.dbl(k: String, def: Double = 0.0): Double = (this[k] as? Number)?.toDouble() ?: def
    private fun Map<*, *>.dblOrNull(k: String): Double? = (this[k] as? Number)?.toDouble()
    private fun Map<*, *>.intVal(k: String, def: Int = 0): Int = (this[k] as? Number)?.toInt() ?: def
    private fun Map<*, *>.intOrNull(k: String): Int? = (this[k] as? Number)?.toInt()
    private fun Map<*, *>.longVal(k: String, def: Long = 0L): Long = (this[k] as? Number)?.toLong() ?: def
    private fun Map<*, *>.boolVal(k: String, def: Boolean = false): Boolean = this[k] as? Boolean ?: def
    private fun Map<*, *>.strList(k: String): List<String> =
        (this[k] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    private fun mapToLeg(m: Map<*, *>?): TripLegPlan? {
        if (m == null) return null
        return TripLegPlan(
            fromName = m.str("fromName"),
            fromLat = m.dbl("fromLat"),
            fromLon = m.dbl("fromLon"),
            toName = m.str("toName"),
            toLat = m.dbl("toLat"),
            toLon = m.dbl("toLon"),
            travelMode = runCatching { TravelMode.valueOf(m.str("travelMode", "WALK")) }.getOrDefault(TravelMode.WALK),
            departureTime = m.str("departureTime"),
            arrivalTime = m.str("arrivalTime"),
            durationMinutes = m.intVal("durationMinutes"),
            fareYen = m.intVal("fareYen"),
            transfers = m.intVal("transfers"),
            summaryLine = m.str("summaryLine"),
            avoidPaidTrains = m.boolVal("avoidPaidTrains")
        )
    }

    private fun mapToPrefs(m: Map<*, *>?): TripPlanPreferences {
        if (m == null) return TripPlanPreferences()
        val themes = m.strList("themes").mapNotNull { runCatching { TripTheme.valueOf(it) }.getOrNull() }
        return TripPlanPreferences(
            originName = m.str("originName", "現在地"),
            originLat = m.dblOrNull("originLat"),
            originLon = m.dblOrNull("originLon"),
            originSpecified = m.boolVal("originSpecified", false),
            areaQuery = m.str("areaQuery"),
            startHour = m.intVal("startHour", 10),
            startMinute = m.intVal("startMinute", 0),
            startTimeSpecified = m.boolVal("startTimeSpecified", false),
            endDeadlineHour = m.intOrNull("endDeadlineHour"),
            endDeadlineMinute = m.intVal("endDeadlineMinute", 0),
            targetDurationHours = m.dbl("targetDurationHours", 5.0),
            pace = runCatching { TripPace.valueOf(m.str("pace", "BALANCED")) }.getOrDefault(TripPace.BALANCED),
            themes = themes,
            foodHint = m.strOrNull("foodHint"),
            avoidPaidTrains = m.boolVal("avoidPaidTrains"),
            travelMode = runCatching { TravelMode.valueOf(m.str("travelMode", "TRANSIT")) }.getOrDefault(TravelMode.TRANSIT),
            includeReturn = m.boolVal("includeReturn", true),
            desiredStopCount = m.intOrNull("desiredStopCount"),
            excludedSpotKeywords = m.strList("excludedSpotKeywords"),
            extraRequestedKeywords = m.strList("extraRequestedKeywords")
        )
    }

    private fun mapToPlan(m: Map<*, *>): OfflineTripPlan? {
        val id = m.str("id")
        val title = m.str("title")
        if (id.isBlank() || title.isBlank()) return null
        val stopsRaw = m["stops"] as? List<*> ?: emptyList<Any>()
        val stops = stopsRaw.mapNotNull { sAny ->
            val sm = sAny as? Map<*, *> ?: return@mapNotNull null
            TripPlanStop(
                order = sm.intVal("order"),
                name = sm.str("name"),
                categoryLabel = sm.str("categoryLabel"),
                emoji = sm.str("emoji", "📍"),
                lat = sm.dbl("lat"),
                lon = sm.dbl("lon"),
                detail = sm.str("detail"),
                arrivalTime = sm.str("arrivalTime"),
                departureTime = sm.str("departureTime"),
                stayMinutes = sm.intVal("stayMinutes", 45),
                tip = sm.str("tip"),
                legFromPrevious = mapToLeg(sm["legFromPrevious"] as? Map<*, *>)
            )
        }
        return OfflineTripPlan(
            id = id,
            title = title,
            subtitle = m.str("subtitle"),
            createdAtMillis = m.longVal("createdAtMillis"),
            dateLabel = m.str("dateLabel"),
            originName = m.str("originName"),
            originLat = m.dbl("originLat"),
            originLon = m.dbl("originLon"),
            areaName = m.str("areaName"),
            startTime = m.str("startTime"),
            endTime = m.str("endTime"),
            totalFareYen = m.intVal("totalFareYen"),
            totalWalkMinutes = m.intVal("totalWalkMinutes"),
            totalTransitMinutes = m.intVal("totalTransitMinutes"),
            usedCloudGemini = m.boolVal("usedCloudGemini"),
            aiSummary = m.str("aiSummary"),
            stops = stops,
            returnLeg = mapToLeg(m["returnLeg"] as? Map<*, *>),
            preferences = mapToPrefs(m["preferences"] as? Map<*, *>)
        )
    }

    private class MiniJsonParser(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> parseNumber()
            }
        }

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                val key = parseString()
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else if (pos < s.length && s[pos] == '}') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else if (pos < s.length && s[pos] == ']') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            val sb = StringBuilder()
            if (pos < s.length && s[pos] == '"') pos++
            while (pos < s.length) {
                val ch = s[pos++]
                if (ch == '"') break
                if (ch == '\\' && pos < s.length) {
                    when (val esc = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= s.length) {
                                val code = s.substring(pos, pos + 4).toIntOrNull(16)
                                if (code != null) sb.append(code.toChar())
                                pos += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] in "-+.eE")) pos++
            val token = s.substring(start, pos)
            return if (token.contains('.') || token.contains('e', ignoreCase = true)) {
                token.toDoubleOrNull() ?: 0.0
            } else {
                token.toLongOrNull() ?: 0L
            }
        }
    }
}

// ============================================================================
// 3. オフライン行程表リポジトリ（SharedPreferences 永続化）
// ============================================================================

object TripPlanRepository {
    private const val PREF_NAME = "offline_trip_plans_v1"
    private const val KEY_PLANS_JSON = "saved_plans_json"
    private const val KEY_HISTORY_JSON = "proposal_history_json"
    private const val MAX_SAVED_PLANS = 20
    const val MAX_HISTORY_ENTRIES = 30

    fun getSavedPlans(context: Context): List<OfflineTripPlan> {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PLANS_JSON, "")
            .orEmpty()
        return TripPlanSerializer.decodeList(raw)
    }

    fun savePlan(context: Context, plan: OfflineTripPlan): List<OfflineTripPlan> {
        val current = getSavedPlans(context).filterNot { it.id == plan.id }
        val updated = (listOf(plan) + current).take(MAX_SAVED_PLANS)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLANS_JSON, TripPlanSerializer.encodeList(updated))
            .apply()
        return updated
    }

    fun deletePlan(context: Context, planId: String): List<OfflineTripPlan> {
        val updated = getSavedPlans(context).filterNot { it.id == planId }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLANS_JSON, TripPlanSerializer.encodeList(updated))
            .apply()
        return updated
    }

    internal fun appendHistoryEntry(
        current: List<TripProposalHistoryEntry>,
        entry: TripProposalHistoryEntry,
        maxSize: Int = MAX_HISTORY_ENTRIES
    ): List<TripProposalHistoryEntry> {
        val deduped = current.filterNot { it.id == entry.id }
        return (listOf(entry) + deduped).take(maxSize.coerceAtLeast(1))
    }

    fun getProposalHistory(context: Context): List<TripProposalHistoryEntry> {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY_JSON, "")
            .orEmpty()
        return TripPlanSerializer.decodeHistoryList(raw).take(MAX_HISTORY_ENTRIES)
    }

    fun addProposalHistory(context: Context, entry: TripProposalHistoryEntry): List<TripProposalHistoryEntry> {
        val updated = appendHistoryEntry(getProposalHistory(context), entry, MAX_HISTORY_ENTRIES)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY_JSON, TripPlanSerializer.encodeHistoryList(updated))
            .apply()
        return updated
    }

    fun deleteProposalHistory(context: Context, entryId: String): List<TripProposalHistoryEntry> {
        val updated = getProposalHistory(context).filterNot { it.id == entryId }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY_JSON, TripPlanSerializer.encodeHistoryList(updated))
            .apply()
        return updated
    }

    fun clearProposalHistory(context: Context): List<TripProposalHistoryEntry> {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_HISTORY_JSON)
            .apply()
        return emptyList()
    }
}

// ============================================================================
// 4. ハイブリッドAI 行程生成エンジン（100%端末AI + オンライン時Gemini連携 + 実時刻表計算）
// ============================================================================

object OfflineTripPlannerEngine {

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    // 関東の代表的なエリア・沿線アンカー座標（駅や施設DB検索のフォールバック＋沿線キーワード解決）
    private val AREA_ANCHORS: List<Triple<String, Pair<Double, Double>, String>> = listOf(
        Triple("高尾山", Pair(35.6328, 139.2699), "高尾・高尾山"),
        Triple("高尾", Pair(35.6421, 139.2819), "高尾"),
        Triple("鎌倉", Pair(35.3190, 139.5504), "鎌倉"),
        Triple("江ノ電", Pair(35.3190, 139.5504), "鎌倉・江ノ電沿線"),
        Triple("江の島", Pair(35.3006, 139.4807), "江の島"),
        Triple("江ノ島", Pair(35.3006, 139.4807), "江の島"),
        Triple("浅草", Pair(35.7119, 139.7983), "浅草"),
        Triple("上野", Pair(35.7141, 139.7774), "上野"),
        Triple("吉祥寺", Pair(35.7031, 139.5798), "吉祥寺"),
        Triple("三鷹", Pair(35.7027, 139.5608), "三鷹"),
        Triple("みなとみらい", Pair(35.4579, 139.6324), "みなとみらい"),
        Triple("中華街", Pair(35.4431, 139.6457), "横浜中華街"),
        Triple("横浜", Pair(35.4658, 139.6223), "横浜"),
        Triple("川越", Pair(35.9235, 139.4832), "川越"),
        Triple("小江戸", Pair(35.9235, 139.4832), "川越"),
        Triple("渋谷", Pair(35.6580, 139.7016), "渋谷"),
        Triple("新宿", Pair(35.6896, 139.7006), "新宿"),
        Triple("池袋", Pair(35.7295, 139.7109), "池袋"),
        Triple("秋葉原", Pair(35.6984, 139.7731), "秋葉原"),
        Triple("お台場", Pair(35.6298, 139.7753), "お台場"),
        Triple("豊洲", Pair(35.6550, 139.7961), "豊洲"),
        Triple("東京", Pair(35.6812, 139.7671), "東京駅周辺"),
        Triple("銀座", Pair(35.6712, 139.7650), "銀座"),
        Triple("六本木", Pair(35.6628, 139.7314), "六本木"),
        Triple("原宿", Pair(35.6702, 139.7027), "原宿・表参道"),
        Triple("表参道", Pair(35.6652, 139.7123), "表参道"),
        Triple("下北沢", Pair(35.6616, 139.6682), "下北沢"),
        Triple("自由が丘", Pair(35.6074, 139.6686), "自由が丘"),
        Triple("二子玉川", Pair(35.6115, 139.6267), "二子玉川"),
        Triple("中野", Pair(35.7058, 139.6658), "中野"),
        Triple("荻窪", Pair(35.7045, 139.6201), "荻窪"),
        Triple("立川", Pair(35.6980, 139.4138), "立川"),
        Triple("八王子", Pair(35.6555, 139.3389), "八王子"),
        Triple("町田", Pair(35.5423, 139.4460), "町田"),
        Triple("大宮", Pair(35.9062, 139.6240), "大宮"),
        Triple("川崎", Pair(35.5314, 139.6969), "川崎"),
        Triple("幕張", Pair(35.6484, 140.0419), "幕張"),
        Triple("舞浜", Pair(35.6361, 139.8837), "舞浜"),
        Triple("押上", Pair(35.7101, 139.8107), "押上・スカイツリー"),
        Triple("スカイツリー", Pair(35.7101, 139.8107), "押上・スカイツリー"),
        Triple("柴又", Pair(35.7566, 139.8755), "柴又"),
        Triple("奥多摩", Pair(35.8093, 139.0970), "奥多摩"),
        Triple("青梅", Pair(35.7905, 139.2584), "青梅"),
        Triple("秩父", Pair(35.9917, 139.0856), "秩父"),
        Triple("所沢", Pair(35.7866, 139.4733), "所沢"),
        Triple("調布", Pair(35.6518, 139.5441), "調布"),
        Triple("府中", Pair(35.6722, 139.4803), "府中"),
        Triple("国分寺", Pair(35.7002, 139.4803), "国分寺"),
        Triple("藤沢", Pair(35.3388, 139.4874), "藤沢"),
        Triple("逗子", Pair(35.2974, 139.5795), "逗子"),
        Triple("横須賀", Pair(35.2797, 139.6702), "横須賀"),
        Triple("小田原", Pair(35.2562, 139.1558), "小田原"),
        Triple("箱根", Pair(35.2334, 139.1040), "箱根湯本"),
        Triple("品川", Pair(35.6284, 139.7387), "品川"),
        Triple("新橋", Pair(35.6664, 139.7583), "新橋"),
        Triple("浜松町", Pair(35.6556, 139.7567), "浜松町"),
        Triple("日暮里", Pair(35.7278, 139.7710), "日暮里"),
        Triple("北千住", Pair(35.7497, 139.8049), "北千住"),
        Triple("赤羽", Pair(35.7777, 139.7210), "赤羽"),
        Triple("蒲田", Pair(35.5625, 139.7160), "蒲田"),
        Triple("大井町", Pair(35.6064, 139.7348), "大井町"),
        Triple("千葉", Pair(35.6131, 140.1135), "千葉"),
        Triple("船橋", Pair(35.7016, 139.9853), "船橋"),
        Triple("柏", Pair(35.8622, 139.9708), "柏"),
        Triple("松戸", Pair(35.7844, 139.9008), "松戸"),
        Triple("浦和", Pair(35.8588, 139.6572), "浦和"),
        Triple("武蔵小杉", Pair(35.5765, 139.6596), "武蔵小杉"),
        Triple("新横浜", Pair(35.5068, 139.6176), "新横浜"),
        Triple("戸塚", Pair(35.4009, 139.5343), "戸塚"),
        Triple("大船", Pair(35.3541, 139.5313), "大船"),
        Triple("橋本", Pair(35.5947, 139.3450), "橋本"),
        Triple("拝島", Pair(35.7210, 139.3437), "拝島"),
        Triple("本厚木", Pair(35.4394, 139.3642), "本厚木"),
        Triple("海老名", Pair(35.4525, 139.3908), "海老名"),
        Triple("平塚", Pair(35.3277, 139.3489), "平塚"),
        Triple("茅ヶ崎", Pair(35.3303, 139.4067), "茅ヶ崎"),
        Triple("熱海", Pair(35.1032, 139.0777), "熱海"),
        Triple("羽田空港", Pair(35.5494, 139.7798), "羽田空港"),
        Triple("成田空港", Pair(35.7720, 140.3929), "成田空港"),
        Triple("中央線", Pair(35.6980, 139.4138), "中央線沿線（立川・高尾方面）"),
        Triple("京王線", Pair(35.6518, 139.5441), "京王線沿線（調布・高尾方面）"),
        Triple("小田急", Pair(35.5423, 139.4460), "小田急沿線"),
        Triple("西武線", Pair(35.7866, 139.4733), "西武線沿線"),
        Triple("東急", Pair(35.6074, 139.6686), "東急沿線"),
        Triple("山手線", Pair(35.7141, 139.7774), "山手線沿線")
    )

    private val FOOD_HINTS: List<Pair<String, String>> = listOf(
        "ラーメン" to "ラーメン",
        "らーめん" to "ラーメン",
        "つけ麺" to "ラーメン",
        "そば" to "そば",
        "蕎麦" to "そば",
        "うどん" to "うどん",
        "寿司" to "寿司",
        "すし" to "寿司",
        "回転寿司" to "寿司",
        "カレー" to "カレー",
        "イタリアン" to "イタリアン",
        "パスタ" to "イタリアン",
        "ピザ" to "イタリアン",
        "中華" to "中華",
        "焼肉" to "焼肉",
        "定食" to "定食",
        "和食" to "和食",
        "パン" to "パン屋",
        "ベーカリー" to "パン屋",
        "スイーツ" to "スイーツ",
        "ケーキ" to "スイーツ",
        "カフェ" to "カフェ",
        "喫茶" to "カフェ",
        "ファミレス" to "ファミレス"
    )

    private val EXCLUDED_STOPWORDS = setOf(
        "特急", "有料", "有料特急", "新幹線", "帰り", "帰宅", "往復", "電車", "バス", "歩き", "徒歩"
    )

    private val NON_ORIGIN_WORDS = setOf(
        "今", "すぐ", "朝", "昼", "お昼", "夜", "夕方", "午前", "午後",
        "今日", "明日", "週末", "半日", "一日", "丸一日", "終日",
        "電車", "バス", "特急", "普通", "快速", "新幹線", "徒歩", "歩き", "自転車",
        "始", "先", "出", "単", "再", "開", "一", "直", "早", "遅", "急", "何時",
        "そこ", "あれ", "これ", "どこ", "ゆっくり", "のんびり", "充実",
        "片道", "往復", "リセット", "最初", "やり直し",
        "乗り鉄", "撮り鉄", "踏切", "撮影", "観光", "散歩", "巡り",
        "ランチ", "グルメ", "カフェ", "ラーメン", "そば", "寿司", "カレー",
        "買い物", "ショッピング", "温泉", "銭湯", "神社", "お寺", "公園", "出発", "スタート"
    )

    /**
     * ユーザーの1発話（初回相談・追加修正どちらでも対応）を解析し、
     * 現在の条件(TripPlanPreferences)を差分更新する（Pure Kotlin・単体テスト可能）。
     */
    fun parseUserTurn(
        input: String,
        current: TripPlanPreferences,
        defaultOriginName: String = "現在地",
        defaultOriginLoc: Pair<Double, Double>? = null,
        now: LocalDateTime = LocalDateTime.now()
    ): Pair<TripPlanPreferences, String> {
        val text = Normalizer.normalize(input, Normalizer.Form.NFKC).trim()
        val isReset = text.contains("リセット") || text.contains("最初から") || text.contains("やり直し")
        var prefs = if (isReset) {
            TripPlanPreferences(
                originName = defaultOriginName,
                originLat = defaultOriginLoc?.first,
                originLon = defaultOriginLoc?.second,
                originSpecified = false,
                startTimeSpecified = false,
                themes = emptyList()
            )
        } else if (current.originSpecified) {
            current.copy(
                originName = current.originName.ifBlank { defaultOriginName }
            )
        } else {
            current.copy(
                originName = current.originName.ifBlank { defaultOriginName },
                originLat = current.originLat ?: defaultOriginLoc?.first,
                originLon = current.originLon ?: defaultOriginLoc?.second
            )
        }

        val changes = ArrayList<String>()
        var areaChanged = false

        // 0. 出発地の明示抽出（「新宿を9時に出発」「東京駅から出発」「八王子発で鎌倉へ」「自宅を8時に出発」「現在地から出発」等）
        val originMatch = extractOriginClause(text)
        val areaText = originMatch?.second ?: text
        if (originMatch != null) {
            val extractedOrigin = originMatch.first
            if (extractedOrigin == "現在地") {
                prefs = prefs.copy(
                    originName = defaultOriginName,
                    originLat = defaultOriginLoc?.first,
                    originLon = defaultOriginLoc?.second,
                    originSpecified = false
                )
                changes.add("出発地: $defaultOriginName")
            } else {
                prefs = prefs.copy(
                    originName = extractedOrigin,
                    originLat = null,
                    originLon = null,
                    originSpecified = true
                )
                changes.add("出発地: $extractedOrigin")
            }
        }

        // 1. エリア・行き先キーワード抽出（出発地句を除いたテキストから抽出し、出発地を行き先と誤認しない）
        if (areaText.contains("現在地") || areaText.contains("このへん") || areaText.contains("この辺") || areaText.contains("近くで") || areaText.contains("近所で")) {
            if (prefs.areaQuery.isNotBlank()) areaChanged = true
            prefs = prefs.copy(areaQuery = "")
            changes.add("エリア: 現在地周辺")
        } else {
            val detectedArea = extractAreaQuery(areaText)
            if (detectedArea != null && detectedArea != prefs.areaQuery) {
                areaChanged = true
                // エリアが変わったら前エリアの除外・追加リクエスト・旧テーマは引きずらない
                prefs = prefs.copy(
                    areaQuery = detectedArea,
                    excludedSpotKeywords = emptyList(),
                    extraRequestedKeywords = emptyList(),
                    themes = emptyList()
                )
                changes.add("エリア: $detectedArea")
            }
        }

        // 2. 出発時刻・帰宅期限・所要時間（ユーザーが明示した時のみ startTimeSpecified = true にする）
        if (text.contains("今から") || text.contains("すぐ出発")) {
            val roundedMin = ((now.minute + 9) / 10) * 10
            val startT = if (roundedMin >= 60) now.plusHours(1).withMinute(0) else now.withMinute(roundedMin)
            prefs = prefs.copy(startHour = startT.hour, startMinute = startT.minute, startTimeSpecified = true)
            changes.add("出発: ${String.format(Locale.US, "%02d:%02d", startT.hour, startT.minute)}")
        } else {
            val startRegex = Regex("""(午前|午後)?\s*(\d{1,2})\s*(?:時|:)\s*(半|(\d{1,2})\s*分?)?\s*(?:ごろ|頃)?\s*(?:に)?\s*(?:から|発|スタート|出発)""")
            val startBeforeOriginRegex = Regex("""(午前|午後)?\s*(\d{1,2})\s*(?:時|:)\s*(半|(\d{1,2})\s*分?)?\s*(?:ごろ|頃)?\s*(?:に|から)?\s*[^\s、。,]{1,14}(?:を|から)?\s*(?:出発|スタート|発)""")
            val startAfterDepRegex = Regex("""(?:出発|スタート|発)\s*(午前|午後)?\s*(\d{1,2})\s*(?:時|:)\s*(半|(\d{1,2})\s*分?)?""")
            val startMatch = startRegex.find(text)
                ?: startBeforeOriginRegex.find(text)
                ?: startAfterDepRegex.find(text)
            if (startMatch != null) {
                val parsedHm = parseHourMinuteMatch(
                    amPm = startMatch.groupValues[1],
                    hourStr = startMatch.groupValues[2],
                    minToken = startMatch.groupValues[3],
                    minDigits = startMatch.groupValues[4],
                    minH = 5,
                    maxH = 22
                )
                if (parsedHm != null) {
                    val (h, m) = parsedHm
                    prefs = prefs.copy(startHour = h, startMinute = m, startTimeSpecified = true)
                    changes.add("出発: ${String.format(Locale.US, "%02d:%02d", h, m)}")
                }
            } else {
                when {
                    text.contains("朝から") || text.contains("午前から") -> {
                        prefs = prefs.copy(startHour = 9, startMinute = 0, startTimeSpecified = true)
                        changes.add("出発: 09:00")
                    }
                    text.contains("昼から") || text.contains("お昼から") -> {
                        prefs = prefs.copy(startHour = 12, startMinute = 0, startTimeSpecified = true)
                        changes.add("出発: 12:00")
                    }
                    text.contains("午後から") -> {
                        prefs = prefs.copy(startHour = 13, startMinute = 30, startTimeSpecified = true)
                        changes.add("出発: 13:30")
                    }
                    text.contains("夕方から") -> {
                        prefs = prefs.copy(startHour = 16, startMinute = 0, startTimeSpecified = true)
                        changes.add("出発: 16:00")
                    }
                    text.contains("夜から") -> {
                        prefs = prefs.copy(startHour = 18, startMinute = 30, startTimeSpecified = true)
                        changes.add("出発: 18:30")
                    }
                }
            }
        }

        val endRegex = Regex("""(午前|午後)?\s*(\d{1,2})\s*(?:時|:)\s*(半|(\d{1,2})\s*分?)?\s*(?:ごろ|頃)?\s*(?:までに|まで|に帰|終了|解散)""")
        val endMatch = endRegex.find(text)
        if (endMatch != null) {
            val parsedEnd = parseHourMinuteMatch(
                amPm = endMatch.groupValues[1],
                hourStr = endMatch.groupValues[2],
                minToken = endMatch.groupValues[3],
                minDigits = endMatch.groupValues[4],
                minH = 9,
                maxH = 23
            )
            if (parsedEnd != null) {
                val (h, m) = parsedEnd
                prefs = prefs.copy(endDeadlineHour = h, endDeadlineMinute = m)
                changes.add("終了目安: ${String.format(Locale.US, "%02d:%02d", h, m)}まで")
            }
        }

        val durRegex = Regex("""(\d{1,2})\s*時間""")
        val durMatch = durRegex.find(text)
        when {
            durMatch != null -> {
                val hrs = durMatch.groupValues[1].toDoubleOrNull()?.coerceIn(1.5, 12.0)
                if (hrs != null) {
                    prefs = prefs.copy(targetDurationHours = hrs)
                    changes.add("所要時間: 約${hrs.roundToInt()}時間")
                }
            }
            text.contains("半日") -> {
                prefs = prefs.copy(targetDurationHours = 4.5)
                changes.add("所要時間: 半日(約4.5時間)")
            }
            text.contains("丸一日") || text.contains("1日") || text.contains("一日") || text.contains("終日") -> {
                prefs = prefs.copy(targetDurationHours = 7.5)
                changes.add("所要時間: 1日(約7.5時間)")
            }
        }

        // 3. ペース・スポット数
        when {
            text.contains("ゆっくり") || text.contains("のんびり") || text.contains("余裕") || text.contains("少なめ") -> {
                prefs = prefs.copy(pace = TripPace.RELAXED)
                changes.add("ペース: ゆったり")
            }
            text.contains("充実") || text.contains("たくさん") || text.contains("詰め込") || text.contains("多め") || text.contains("しっかり") -> {
                prefs = prefs.copy(pace = TripPace.PACKED)
                changes.add("ペース: 充実")
            }
        }

        if (text.contains("もう1箇所") || text.contains("1箇所追加") || text.contains("もう一箇所") || text.contains("スポットを増") || text.contains("1つ増")) {
            val baseCount = prefs.desiredStopCount ?: prefs.pace.defaultStopCount
            val nextCount = (baseCount + 1).coerceAtMost(6)
            prefs = prefs.copy(desiredStopCount = nextCount)
            changes.add("立寄数: ${nextCount}箇所")
        } else if (text.contains("1箇所減") || text.contains("1つ減") || text.contains("減らして")) {
            val baseCount = prefs.desiredStopCount ?: prefs.pace.defaultStopCount
            val nextCount = (baseCount - 1).coerceAtLeast(2)
            prefs = prefs.copy(desiredStopCount = nextCount)
            changes.add("立寄数: ${nextCount}箇所")
        }

        // 4. テーマ抽出
        val detectedThemes = LinkedHashSet<TripTheme>()
        if (text.contains("乗り鉄") || text.contains("撮り鉄") || text.contains("踏切") || text.contains("鉄道") || text.contains("撮影") || text.contains("沿線")) {
            detectedThemes.add(TripTheme.RAILFAN)
        }
        if (text.contains("グルメ") || text.contains("ランチ") || text.contains("食べ歩き") || text.contains("ご飯") || text.contains("ごはん") || text.contains("食事") || text.contains("ディナー")) {
            detectedThemes.add(TripTheme.GOURMET)
        }
        if (text.contains("カフェ") || text.contains("コーヒー") || text.contains("喫茶") || text.contains("スイーツ") || text.contains("散歩") || text.contains("街歩き")) {
            detectedThemes.add(TripTheme.CAFE_WALK)
        }
        if (text.contains("神社") || text.contains("寺") || text.contains("寺社") || text.contains("歴史") || text.contains("御朱印") || text.contains("城") || text.contains("蔵造り")) {
            detectedThemes.add(TripTheme.SHRINE_HISTORY)
        }
        if (text.contains("公園") || text.contains("自然") || text.contains("ハイキング") || text.contains("山") || text.contains("ピクニック") || text.contains("緑")) {
            detectedThemes.add(TripTheme.NATURE_PARK)
        }
        if (text.contains("ショッピング") || text.contains("買い物") || text.contains("モール") || text.contains("アウトレット") || text.contains("雑貨")) {
            detectedThemes.add(TripTheme.SHOPPING)
        }
        if (text.contains("温泉") || text.contains("銭湯") || text.contains("風呂") || text.contains("サウナ")) {
            detectedThemes.add(TripTheme.ONSEN)
        }
        if (text.contains("観光") || text.contains("名所") || text.contains("美術館") || text.contains("博物館") || text.contains("動物園") || text.contains("水族館")) {
            detectedThemes.add(TripTheme.SIGHTSEEING)
        }

        // 食事ジャンル指定
        for ((kw, canonical) in FOOD_HINTS) {
            if (text.contains(kw)) {
                prefs = prefs.copy(foodHint = canonical)
                if (canonical == "カフェ") {
                    detectedThemes.add(TripTheme.CAFE_WALK)
                } else {
                    detectedThemes.add(TripTheme.GOURMET)
                }
                changes.add("食事指定: $canonical")
                break
            }
        }

        if (detectedThemes.isNotEmpty()) {
            val isRefinementAdd = text.contains("も追加") || text.contains("を追加") || text.contains("も入れ") || text.contains("にして")
            val merged = if (isRefinementAdd && !isReset) {
                (prefs.themes + detectedThemes).distinct().take(4)
            } else {
                detectedThemes.toList()
            }
            prefs = prefs.copy(themes = merged)
            changes.add("テーマ: ${merged.joinToString("・") { it.label }}")
        }

        // 5. 交通手段・特急回避・往復
        when {
            text.contains("特急なし") || text.contains("特急を使わない") || text.contains("普通列車") || text.contains("在来線のみ") || text.contains("安く") || text.contains("節約") || text.contains("有料なし") -> {
                prefs = prefs.copy(avoidPaidTrains = true)
                changes.add("特急回避(運賃重視)")
            }
            text.contains("特急あり") || text.contains("特急OK") || text.contains("特急ok") || text.contains("特急使") -> {
                prefs = prefs.copy(avoidPaidTrains = false)
                changes.add("特急利用OK")
            }
        }

        when {
            text.contains("自転車") || text.contains("サイクリング") || text.contains("チャリ") -> {
                prefs = prefs.copy(travelMode = TravelMode.BICYCLE)
                changes.add("移動: 自転車")
            }
            text.contains("徒歩のみ") || text.contains("全部歩") || text.contains("ウォーキング") -> {
                prefs = prefs.copy(travelMode = TravelMode.WALK)
                changes.add("移動: 徒歩")
            }
            text.contains("電車") || text.contains("公共交通") -> {
                prefs = prefs.copy(travelMode = TravelMode.TRANSIT)
            }
        }

        when {
            text.contains("片道") || text.contains("帰りなし") || text.contains("現地解散") -> {
                prefs = prefs.copy(includeReturn = false)
                changes.add("片道プラン")
            }
            text.contains("往復") || text.contains("帰りたい") || text.contains("帰宅") -> {
                prefs = prefs.copy(includeReturn = true)
            }
        }

        // 6. スポット除外（「〇〇を外して」「〇〇はなし」）
        val excludeRegex = Regex("""([^\s、。,「」『』]{2,14}?)(?:は|を)?(?:外して|外す|除外|なし|抜き|以外)""")
        for (m in excludeRegex.findAll(text)) {
            val rawKw = m.groupValues[1].trim()
                .removePrefix("や").removePrefix("と").removePrefix("、")
                .removeSuffix("を").removeSuffix("は")
            if (rawKw.length >= 2 && EXCLUDED_STOPWORDS.none { rawKw.endsWith(it) || rawKw == it }) {
                if (rawKw !in prefs.excludedSpotKeywords) {
                    prefs = prefs.copy(excludedSpotKeywords = prefs.excludedSpotKeywords + rawKw)
                    changes.add("除外: $rawKw")
                }
            }
        }

        // 7. スポット追加リクエスト（「〇〇も寄りたい」「〇〇を追加」）
        val addRegex = Regex("""([^\s、。,「」『』]{2,14}?)(?:も|を|に)?(?:寄りたい|追加|入れて|行きたい|組み込)""")
        for (m in addRegex.findAll(areaText)) {
            val rawKw = m.groupValues[1].trim()
                .removePrefix("してから").removePrefix("して")
                .removeSuffix("も").removeSuffix("を").removeSuffix("に")
            val skipTokens = setOf("1箇所", "もう1箇所", "一箇所", "スポット", "カフェ", "ラーメン", "ランチ")
            if (rawKw.length >= 2 && rawKw !in skipTokens && !rawKw.endsWith("箇所")) {
                if (rawKw !in prefs.extraRequestedKeywords) {
                    prefs = prefs.copy(extraRequestedKeywords = prefs.extraRequestedKeywords + rawKw)
                    changes.add("追加希望: $rawKw")
                }
            }
        }

        val summary = if (changes.isEmpty()) {
            "条件を引き継いで行程を再提案しました"
        } else {
            changes.distinct().joinToString(" / ")
        }
        return Pair(prefs, summary)
    }

    private fun parseHourMinuteMatch(
        amPm: String,
        hourStr: String,
        minToken: String,
        minDigits: String,
        minH: Int,
        maxH: Int
    ): Pair<Int, Int>? {
        var h = hourStr.toIntOrNull() ?: return null
        if (amPm == "午後" && h in 1..11) {
            h += 12
        }
        val m = if (minToken == "半") {
            30
        } else {
            minDigits.toIntOrNull()?.coerceIn(0, 59) ?: 0
        }
        return h.coerceIn(minH, maxH) to m
    }

    /**
     * ユーザー発話から明示的な出発地（「新宿を9時に出発」「東京駅から出発」「八王子発で鎌倉へ」「自宅から出発」「現在地から出発」等）を抽出し、
     * (出発地名, 出発地句を除いた残りテキスト) を返す。
     */
    internal fun extractOriginClause(text: String): Pair<String, String>? {
        val timeMod = """(?:(?:今日|明日|週末|朝|午前|午後|昼|夕方|夜|今|すぐ|だいたい|約)?\s*(?:\d{1,2}\s*(?:時|:)\s*(?:半|\d{1,2}\s*分?)?)?\s*(?:ごろ|頃)?\s*(?:に|から)?\s*)"""
        val requiredTimeMod = """(?:(?:朝|午前|午後|昼|夕方|夜)?\s*\d{1,2}\s*(?:時|:)\s*(?:半|\d{1,2}\s*分?)?\s*(?:ごろ|頃)?\s*(?:に|から)?\s*)"""

        // 0. 1文字「家」の明示出発（「家を9時に出発」「家から出発」）
        val homeCharRegex = Regex("""(?:^|[\s、。,])(家)(?:を|から)\s*$timeMod(?:出発|スタート)""")
        homeCharRegex.find(text)?.let { m ->
            return "自宅" to text.removeRange(m.range).trim()
        }

        // 1. 既知の主要エリア・駅・特殊語（ひらがな混じり地名「みなとみらい」「自由が丘」「江の島」等も確実に検出）
        val knownOriginKeys = (listOf("現在地", "自宅", "ここ", "今いる場所", "いまいる場所") +
            AREA_ANCHORS.map { it.first }.filterNot { it.endsWith("線") || it.endsWith("沿線") })
            .distinct()
            .sortedByDescending { it.length }

        val knownAlternation = knownOriginKeys.joinToString("|") { Regex.escape(it) }
        val knownPatterns = listOf(
            Regex("""(?:出発(?:地|駅|場所)?|スタート(?:地点|駅)?)\s*(?:は|を|:)\s*($knownAlternation(?:駅)?)"""),
            Regex("""($knownAlternation(?:駅)?)\s*(?:を|から)\s*$timeMod(?:出発|スタート|発(?![見電表売]))"""),
            Regex("""($knownAlternation(?:駅)?)\s*$requiredTimeMod(?:出発|スタート|発(?![見電表売]))"""),
            Regex("""($knownAlternation(?:駅)?)(?:出発|スタート)(?:で|の|に|し|、|。|,|\s|$)"""),
            Regex("""($knownAlternation(?:駅)?)発(?:で|の|に|から|\s|、|。|,|$|(?=\d))"""),
            Regex("""($knownAlternation(?:駅)?)から(?=[^、。,\n]{1,22}(?:へ|まで|方面|に行|を行|に向かって|を目指))""")
        )
        for (re in knownPatterns) {
            val match = re.find(text) ?: continue
            val cleaned = cleanOriginCandidate(match.groupValues[1]) ?: continue
            return cleaned to text.removeRange(match.range).trim()
        }

        // 2. 汎用パターン（AREA_ANCHORS外の任意の駅名・地名: 例「拝島駅」「あざみ野駅」「多摩センター」「国立」）
        val generalTokens = listOf(
            """([一-龥ァ-ヶーぁ-んa-zA-Z々]{2,12}駅)""",
            """([一-龥ァ-ヶーa-zA-Z々]{2,14}駅?)"""
        )
        for (token in generalTokens) {
            val patterns = listOf(
                Regex("""(?:出発(?:地|駅|場所)?|スタート(?:地点|駅)?)\s*(?:は|を|:)\s*$token"""),
                Regex("""$token\s*(?:を|から)\s*$timeMod(?:出発|スタート|発(?![見電表売]))"""),
                Regex("""$token\s*$requiredTimeMod(?:出発|スタート|発(?![見電表売]))"""),
                Regex("""${token}(?:出発|スタート)(?:で|の|に|し|、|。|,|\s|$)"""),
                Regex("""${token}発(?:で|の|に|から|\s|、|。|,|$|(?=\d))"""),
                Regex("""${token}から(?=[^、。,\n]{1,22}(?:へ|まで|方面|に行|を行|に向かって|を目指))""")
            )
            for (re in patterns) {
                val match = re.find(text) ?: continue
                val cleaned = cleanOriginCandidate(match.groupValues[1]) ?: continue
                return cleaned to text.removeRange(match.range).trim()
            }
        }

        return null
    }

    private fun cleanOriginCandidate(raw: String): String? {
        var c = raw.trim().trim('、', '。', ',', '「', '」', '『', '』', ' ', '　')
        // 先頭に時刻や接続詞が巻き込まれた場合を除去
        c = c.replace(
            Regex("""^(?:(?:今日|明日|週末|朝|午前|午後|昼|夕方|夜|まず|最初|やっぱり|それなら|では|じゃあ)\s*)+"""),
            ""
        )
        c = c.replace(
            Regex("""^\d{1,2}\s*(?:時|:)\s*(?:半|\d{1,2}\s*分?)?\s*(?:ごろ|頃)?\s*(?:に|から)?\s*"""),
            ""
        )
        if (c.endsWith("駅")) {
            // 「9時にあざみ野駅」等の先頭助詞を除去
            val idx = c.lastIndexOfAny(charArrayOf('に', 'で', 'を', 'は', 'へ', '、', '。', ' '))
            if (idx in 0 until c.length - 2) {
                c = c.substring(idx + 1)
            }
        }
        c = c.trim()
        if (c.isBlank()) return null
        if (c == "家" || c == "うち" || c == "おうち" || c == "マイホーム") return "自宅"
        if (c == "ここ" || c == "いまいる場所" || c == "今いる場所" || c == "現在位置" || c == "今の場所") return "現在地"
        if (c.length < 2 || c.length > 16) return null
        if (c.all { it.isDigit() }) return null
        if (Regex("""\d+\s*(?:時|分)""").containsMatchIn(c) || c.endsWith("時") || c.endsWith("分")) return null
        if (c in NON_ORIGIN_WORDS) return null
        val badSuffixes = listOf("線", "沿線", "ライン", "方面", "周辺", "エリア", "巡り", "散歩", "観光", "撮影", "ランチ", "グルメ", "カフェ", "旅行", "プラン", "行程", "ルート", "経路")
        if (badSuffixes.any { c.endsWith(it) }) return null
        return c
    }

    /**
     * 出発地名・座標を解決する。ユーザーが明示的に出発地を指定している場合は、現在地(GPS)へ勝手にフォールバックせず
     * 収録駅データ(PlaceSearcher) → 主要エリア辞書(AREA_ANCHORS) → POI DB の順で実座標を特定する。
     */
    internal fun resolveOriginLocation(
        prefs: TripPlanPreferences,
        homePin: SavedSpotPin?,
        currentLocation: Pair<Double, Double>?,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?
    ): Triple<String, Double, Double> {
        val rawOrigin = prefs.originName.trim()
        val isExplicitNonCurrent = prefs.originSpecified || (rawOrigin.isNotBlank() && rawOrigin != "現在地")

        if (isExplicitNonCurrent && rawOrigin.isNotBlank() && rawOrigin != "現在地") {
            // 1. 「自宅」指定
            if (rawOrigin == "自宅" || rawOrigin == "家") {
                if (homePin != null) {
                    return Triple(homePin.name.ifBlank { "自宅" }, homePin.lat, homePin.lon)
                }
                if (prefs.originLat != null && prefs.originLon != null) {
                    return Triple("自宅", prefs.originLat, prefs.originLon)
                }
            }

            // 2. 既に解決済みの明示座標がある場合
            if (prefs.originLat != null && prefs.originLon != null) {
                return Triple(rawOrigin, prefs.originLat, prefs.originLon)
            }

            val baseName = rawOrigin.removeSuffix("駅")
            val refLat = currentLocation?.first ?: 35.681236
            val refLon = currentLocation?.second ?: 139.767125

            // 3. PlaceSearcher で駅を優先検索（完全一致「新宿」→「新宿駅」を最優先）
            val searchHits = placeSearcher?.search(
                query = rawOrigin,
                currentLat = refLat,
                currentLon = refLon,
                limit = 12,
                aiFuzzyEnabled = false
            ).orEmpty()

            val exactStation = searchHits.firstOrNull { hit ->
                hit.place.category == PlaceCategory.STATION && (
                    hit.place.name == rawOrigin ||
                        hit.place.name == "${baseName}駅" ||
                        hit.place.name.removeSuffix("駅") == baseName
                    )
            }
            if (exactStation != null) {
                return Triple(exactStation.place.name, exactStation.place.lat, exactStation.place.lon)
            }

            // 4. AREA_ANCHORS の完全一致（「新宿」「新宿駅」「東京」「東京駅」等）
            val exactAnchor = AREA_ANCHORS.firstOrNull { (key, _, _) ->
                !key.endsWith("線") && (key == rawOrigin || key == baseName)
            }
            if (exactAnchor != null) {
                return Triple(rawOrigin, exactAnchor.second.first, exactAnchor.second.second)
            }

            // 5. PlaceSearcher の駅・主要スポット一致
            val bestHit = searchHits.firstOrNull { it.place.category == PlaceCategory.STATION }
                ?: searchHits.firstOrNull()
            if (bestHit != null) {
                return Triple(bestHit.place.name, bestHit.place.lat, bestHit.place.lon)
            }

            // 6. PoiDatabase 検索
            val poiHit = poiDb?.searchPois(rawOrigin, limit = 5, currentLat = refLat, currentLon = refLon)?.firstOrNull()
            if (poiHit != null) {
                return Triple(poiHit.name, poiHit.lat, poiHit.lon)
            }

            // 7. AREA_ANCHORS の部分一致フォールバック
            val partialAnchor = AREA_ANCHORS.sortedByDescending { it.first.length }.firstOrNull { (key, _, _) ->
                !key.endsWith("線") && rawOrigin.contains(key)
            }
            if (partialAnchor != null) {
                return Triple(rawOrigin, partialAnchor.second.first, partialAnchor.second.second)
            }
        }

        // 出発地未指定（「現在地」）またはフォールバック
        return when {
            currentLocation != null -> Triple("現在地", currentLocation.first, currentLocation.second)
            prefs.originLat != null && prefs.originLon != null -> Triple(rawOrigin.ifBlank { "現在地" }, prefs.originLat, prefs.originLon)
            homePin != null -> Triple(homePin.name.ifBlank { "自宅" }, homePin.lat, homePin.lon)
            else -> Triple("東京駅", 35.681236, 139.767125)
        }
    }

    internal fun computeDefaultStartHour(now: LocalDateTime): Int {
        return when {
            now.hour < 9 -> 9
            now.hour in 9..15 -> (now.hour + 1).coerceAtMost(16)
            else -> 10 // 夕方以降は翌日朝想定の10:00
        }
    }

    private fun extractAreaQuery(text: String): String? {
        // 既知の関東主要エリア・沿線を優先検出（最長一致）
        for ((key, _, _) in AREA_ANCHORS.sortedByDescending { it.first.length }) {
            if (text.contains(key)) return key
        }
        // 「〇〇で」「〇〇周辺」「〇〇方面」「〇〇沿線」「〇〇に行って」「〇〇観光」「〇〇散歩」
        val patterns = listOf(
            Regex("""([一-龥ァ-ヶーa-zA-Z0-9]{2,10})(?:駅)?(?:周辺|方面|エリア|沿線)"""),
            Regex("""([一-龥ァ-ヶー]{2,8})(?:に行って|へ行って|に行く|へ行く|観光|散歩|巡り)"""),
            Regex("""^([一-龥ァ-ヶー]{2,8})駅?(?:で|へ)""")
        )
        val nonAreaWords = setOf(
            "半日", "一日", "丸一日", "今日", "明日", "週末", "ランチ", "グルメ", "カフェ",
            "電車", "徒歩", "自転車", "特急", "普通", "ゆっくり", "のんびり", "乗り鉄",
            "撮り鉄", "踏切", "公園", "神社", "お寺", "温泉", "銭湯", "現在地", "自宅",
            "ラーメン", "そば", "寿司", "カレー", "ショッピング", "買い物", "もう"
        )
        for (re in patterns) {
            val match = re.find(text) ?: continue
            val candidate = match.groupValues[1].trim()
            if (candidate.length in 2..10 && candidate !in nonAreaWords && !candidate.all { it.isDigit() }) {
                return candidate
            }
        }
        return null
    }

    /**
     * アンカー（到着拠点）からの近傍順で無理のない巡回順序に並べる（Pure Kotlin・単体テスト可能）。
     * 食事系スポットが含まれる場合は行程の中盤（ランチ帯）に寄せやすい重み付けを行う。
     */
    fun orderStopsSpatially(
        anchorLat: Double,
        anchorLon: Double,
        spots: List<PlaceItem>
    ): List<PlaceItem> {
        if (spots.size <= 1) return spots
        val remaining = spots.toMutableList()
        val ordered = ArrayList<PlaceItem>(spots.size)
        var curLat = anchorLat
        var curLon = anchorLon
        val total = spots.size

        while (remaining.isNotEmpty()) {
            val stepIdx = ordered.size
            val isLunchSlot = total >= 3 && stepIdx == (total / 2)
            val best = remaining.minByOrNull { spot ->
                val distM = calcDistanceMeters(curLat, curLon, spot.lat, spot.lon).toDouble()
                val isFoodSpot = isFoodPlace(spot)
                // 昼枠には食事スポットを優先、逆に最初がいきなりランチになりすぎないよう微調整
                val slotPenalty = when {
                    isLunchSlot && isFoodSpot -> -600.0
                    stepIdx == 0 && isFoodSpot && remaining.any { !isFoodPlace(it) } -> 500.0
                    else -> 0.0
                }
                distM + slotPenalty
            } ?: remaining.first()
            ordered.add(best)
            remaining.remove(best)
            curLat = best.lat
            curLon = best.lon
        }
        return ordered
    }

    private fun isFoodPlace(p: PlaceItem): Boolean {
        val text = "${p.name} ${p.detail}"
        return text.contains("ラーメン") || text.contains("そば") || text.contains("蕎麦") ||
            text.contains("うどん") || text.contains("寿司") || text.contains("カフェ") ||
            text.contains("喫茶") || text.contains("レストラン") || text.contains("食堂") ||
            text.contains("飲食") || text.contains("パン") || text.contains("中華") ||
            text.contains("イタリアン") || text.contains("カレー") || text.contains("ファミレス") ||
            text.contains("珈琲") || text.contains("コーヒー")
    }

    /**
     * 実際のオフラインDB（PlaceSearcher / PoiDatabase / RouteSearcher / RoadRouter）と
     * オンライン時オプションの Gemini Flash を使って行程表を生成する。
     */
    suspend fun generatePlan(
        context: Context,
        userMessage: String,
        prefs: TripPlanPreferences,
        changeSummary: String,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?,
        routeSearcher: RouteSearcher?,
        roadRouter: RoadRouter?,
        railRouter: RailRouter?,
        currentLocation: Pair<Double, Double>?,
        geminiApiKey: String,
        conversationHistory: List<Pair<Boolean, String>> = emptyList(),
        onProgress: ((List<TripThinkingStep>, String?) -> Unit)? = null
    ): TripGenerationResult = withContext(Dispatchers.Default) {
        val now = LocalDateTime.now()
        val steps = ArrayList<TripThinkingStep>()
        var currentThoughtPreview: String? = null

        fun emitProgress() {
            onProgress?.invoke(steps.toList(), currentThoughtPreview)
        }

        // 1. 出発地座標と条件解析
        steps.add(TripThinkingStep("リクエスト条件を解析中…", changeSummary, isDone = false))
        emitProgress()

        val homePin = runCatching { DailyOfflineRepository.getHome(context) }.getOrNull()
        val (originName, originLat, originLon) = resolveOriginLocation(
            prefs = prefs,
            homePin = homePin,
            currentLocation = currentLocation,
            placeSearcher = placeSearcher,
            poiDb = poiDb
        )

        val (anchorLat, anchorLon, resolvedAreaDisplayName) = resolveAreaAnchor(
            areaQuery = prefs.areaQuery,
            originName = originName,
            originLat = originLat,
            originLon = originLon,
            placeSearcher = placeSearcher,
            poiDb = poiDb
        )

        val desiredCount = (prefs.desiredStopCount ?: when {
            prefs.targetDurationHours <= 2.5 -> 2
            prefs.targetDurationHours <= 4.0 -> 3
            prefs.targetDurationHours >= 7.0 -> (prefs.pace.defaultStopCount + 1).coerceAtMost(6)
            else -> prefs.pace.defaultStopCount
        }).coerceIn(2, 6)

        val condDetail = buildString {
            append("出発地: $originName")
            if (prefs.areaQuery.isNotBlank()) {
                append(" · エリア: $resolvedAreaDisplayName")
            }
            if (prefs.startTimeSpecified) {
                append(" · ${String.format(Locale.US, "%02d:%02d", prefs.startHour, prefs.startMinute)}発")
            }
            if (prefs.endDeadlineHour != null) {
                append(" · ${String.format(Locale.US, "%02d:%02d", prefs.endDeadlineHour, prefs.endDeadlineMinute)}まで")
            }
            if (prefs.avoidPaidTrains) append(" · 特急回避")
            if (prefs.themes.isNotEmpty()) append(" · ${prefs.themes.joinToString("/") { it.label }}")
        }
        steps[0] = TripThinkingStep("条件を解析しました", condDetail, isDone = true)

        // 2. ローカル収録データ（駅・踏切・名所・施設）を収集
        steps.add(TripThinkingStep("収録データから周辺候補を収集中…", "$resolvedAreaDisplayName 周辺の駅・踏切・スポットを参照", isDone = false))
        emitProgress()

        val candidates = discoverCandidateSpots(
            anchorLat = anchorLat,
            anchorLon = anchorLon,
            prefs = prefs,
            placeSearcher = placeSearcher,
            poiDb = poiDb
        )
        steps[steps.lastIndex] = TripThinkingStep(
            title = "収録データから候補を収集しました",
            detail = "周辺の実在スポット・踏切・駅 ${candidates.size}件を抽出",
            isDone = true
        )

        // 3. オンライン＆APIキーありなら Gemini で本格推論・スポット企画・思考プロセス取得
        val cleanApiKey = geminiApiKey.trim()
        val isOffline = NetworkStatusHelper.isOffline(context)
        val canUseGemini = cleanApiKey.isNotBlank() && !isOffline

        var geminiPick: GeminiCuration? = null
        var geminiFailureReason: String? = null
        var usedModelLabel: String? = null

        if (canUseGemini) {
            steps.add(
                TripThinkingStep(
                    title = "Gemini で行程構成とスポットを推論中…",
                    detail = "要望・沿線・時間帯・踏切/観光スポットを総合検討しています",
                    isDone = false
                )
            )
            emitProgress()

            val geminiOutcome = tryGeminiPlan(
                apiKey = cleanApiKey,
                userMessage = userMessage,
                conversationHistory = conversationHistory,
                prefs = prefs,
                originName = originName,
                originLat = originLat,
                originLon = originLon,
                areaDisplayName = resolvedAreaDisplayName,
                desiredCount = desiredCount,
                candidates = candidates.take(24),
                anchorLat = anchorLat,
                anchorLon = anchorLon,
                placeSearcher = placeSearcher,
                poiDb = poiDb
            )
            geminiPick = geminiOutcome.curation
            geminiFailureReason = geminiOutcome.errorReason
            usedModelLabel = geminiOutcome.modelName

            if (geminiPick != null && geminiPick.selectedSpots.isNotEmpty()) {
                currentThoughtPreview = geminiPick.thoughtSummary
                steps[steps.lastIndex] = TripThinkingStep(
                    title = "${usedModelLabel ?: "Gemini"} で行程案を作成しました",
                    detail = "候補${geminiPick.selectedSpots.size}箇所を選定・実座標と照合完了",
                    isDone = true
                )
            } else {
                steps[steps.lastIndex] = TripThinkingStep(
                    title = "Gemini 応答を取得できず端末エンジンへ切替",
                    detail = geminiFailureReason ?: "応答形式の解析に失敗しました",
                    isDone = true,
                    isError = true
                )
            }
            emitProgress()
        } else {
            val skipReason = if (cleanApiKey.isBlank()) {
                "Gemini APIキー未設定のため端末エンジンで作成"
            } else {
                "オフライン環境のため端末エンジンで作成"
            }
            steps.add(TripThinkingStep("端末オフラインエンジンでスポット選定", skipReason, isDone = true))
            emitProgress()
        }

        val areaDisplayName = geminiPick?.areaName?.takeIf { it.isNotBlank() } ?: resolvedAreaDisplayName

        // ローカル正規表現で出発地未検出だった場合のみ、Geminiが抽出した出発地を安全に反映する
        val geminiOriginName = geminiPick?.suggestedOriginName?.trim()?.takeIf {
            it.isNotBlank() && it != "現在地" && !prefs.originSpecified
        }
        val (finalOriginName, finalOriginLat, finalOriginLon) = if (geminiOriginName != null) {
            val gLat = geminiPick?.suggestedOriginLat?.takeIf { it in 24.0..46.0 }
            val gLon = geminiPick?.suggestedOriginLon?.takeIf { it in 122.0..154.0 }
            resolveOriginLocation(
                prefs = prefs.copy(
                    originName = geminiOriginName,
                    originLat = null,
                    originLon = null,
                    originSpecified = true
                ),
                homePin = homePin,
                currentLocation = if (gLat != null && gLon != null) (gLat to gLon) else currentLocation,
                placeSearcher = placeSearcher,
                poiDb = poiDb
            ).let { resolved ->
                if (resolved.first == "現在地" && gLat != null && gLon != null) {
                    Triple(geminiOriginName, gLat, gLon)
                } else {
                    resolved
                }
            }
        } else {
            Triple(originName, originLat, originLon)
        }
        val finalOriginSpecified = prefs.originSpecified || geminiOriginName != null

        val selectedSpotsRaw: List<PlaceItem>
        val customStayBySpotId = HashMap<String, Int>()
        val customTipBySpotId = HashMap<String, String>()

        if (geminiPick != null && geminiPick.selectedSpots.isNotEmpty()) {
            selectedSpotsRaw = geminiPick.selectedSpots
            geminiPick.stayMinutesById.forEach { (k, v) -> customStayBySpotId[k] = v }
            geminiPick.tipsById.forEach { (k, v) -> customTipBySpotId[k] = v }
        } else {
            selectedSpotsRaw = selectSpotsOnDevice(
                candidates = candidates,
                prefs = prefs,
                desiredCount = desiredCount
            )
        }

        val orderedSpots = if (geminiPick != null && geminiPick.preserveOrder) {
            selectedSpotsRaw
        } else {
            orderStopsSpatially(anchorLat, anchorLon, selectedSpotsRaw)
        }

        // 4. 実時刻表（timetable.db）＆道路グラフ（roads.db）で全区間の時刻・乗換・運賃を計算
        steps.add(
            TripThinkingStep(
                title = "収録時刻表と道路データで各区間を計算中…",
                detail = orderedSpots.joinToString(" → ") { it.name },
                isDone = false
            )
        )
        emitProgress()

        val (resolvedStartHour, resolvedStartMinute) = when {
            prefs.startTimeSpecified -> prefs.startHour.coerceIn(5, 22) to prefs.startMinute.coerceIn(0, 59)
            geminiPick?.suggestedStartTime != null -> geminiPick.suggestedStartTime.first.coerceIn(5, 22) to geminiPick.suggestedStartTime.second.coerceIn(0, 59)
            now.hour in 5..20 -> {
                val roundedMin = ((now.minute + 9) / 10) * 10
                val t = if (roundedMin >= 60) now.plusHours(1).withMinute(0) else now.withMinute(roundedMin)
                t.hour.coerceIn(5, 22) to t.minute.coerceIn(0, 59)
            }
            else -> 9 to 0
        }
        val planDate = if (now.hour >= 21 && resolvedStartHour <= 14) LocalDate.now().plusDays(1) else LocalDate.now()
        val startDateTime = LocalDateTime.of(planDate, LocalTime.of(resolvedStartHour, resolvedStartMinute))

        val built = buildScheduledItinerary(
            orderedSpots = orderedSpots,
            prefs = prefs,
            originName = finalOriginName,
            originLat = finalOriginLat,
            originLon = finalOriginLon,
            startDateTime = startDateTime,
            customStayBySpotId = customStayBySpotId,
            customTipBySpotId = customTipBySpotId,
            routeSearcher = routeSearcher,
            roadRouter = roadRouter,
            railRouter = railRouter
        )

        val dateLabel = run {
            val dow = listOf("月", "火", "水", "木", "金", "土", "日")[planDate.dayOfWeek.value - 1]
            val prefix = if (planDate == LocalDate.now()) "本日" else "明日"
            "$prefix ${planDate.monthValue}/${planDate.dayOfMonth}($dow)"
        }

        val defaultTitle = buildString {
            append(areaDisplayName)
            append(" ")
            append(prefs.themes.firstOrNull()?.label ?: "おでかけ")
            append("プラン")
        }
        val title = geminiPick?.title?.takeIf { it.isNotBlank() } ?: defaultTitle

        val totalFare = built.stops.sumOf { it.legFromPrevious?.fareYen ?: 0 } + (built.returnLeg?.fareYen ?: 0)
        val totalWalkMin = (built.stops.mapNotNull { it.legFromPrevious } + listOfNotNull(built.returnLeg))
            .filter { it.travelMode != TravelMode.TRANSIT }
            .sumOf { it.durationMinutes }
        val totalTransitMin = (built.stops.mapNotNull { it.legFromPrevious } + listOfNotNull(built.returnLeg))
            .filter { it.travelMode == TravelMode.TRANSIT }
            .sumOf { it.durationMinutes }

        val endTimeText = built.returnLeg?.arrivalTime
            ?: built.stops.lastOrNull()?.departureTime
            ?: startDateTime.format(TIME_FMT)

        steps[steps.lastIndex] = TripThinkingStep(
            title = "全区間の時刻表と運賃を算出しました",
            detail = "${startDateTime.format(TIME_FMT)}発 → ${endTimeText}着 · 運賃目安 ${totalFare}円 · ${built.stops.size}箇所",
            isDone = true
        )
        emitProgress()

        val deadlineWarning = if (prefs.endDeadlineHour != null) {
            val deadlineDt = LocalDateTime.of(planDate, LocalTime.of(prefs.endDeadlineHour, prefs.endDeadlineMinute))
            if (built.finalDateTime.isAfter(deadlineDt)) {
                "帰着予定（${endTimeText}）が希望時刻（${String.format(Locale.US, "%02d:%02d", prefs.endDeadlineHour, prefs.endDeadlineMinute)}）を超えています。「1箇所減らす」などで調整できます。"
            } else {
                "希望時刻（${String.format(Locale.US, "%02d:%02d", prefs.endDeadlineHour, prefs.endDeadlineMinute)}）までに収まる行程です。"
            }
        } else null

        val aiSummary = buildString {
            if (deadlineWarning != null) {
                append(deadlineWarning)
                append("\n")
            }
            append("運賃目安: ")
            append(if (totalFare > 0) "${totalFare}円" else "0円（徒歩・自転車）")
            if (prefs.avoidPaidTrains) append("（特急なし）")
            append(" · 立ち寄り ${built.stops.size}箇所")
            if (TripTheme.RAILFAN in prefs.themes) {
                append("\n踏切・撮影スポットに到着時刻の太陽方位を併記しています。")
            }
        }

        val subtitle = buildString {
            append("${startDateTime.format(TIME_FMT)}〜$endTimeText")
            append(" · ${prefs.pace.label}")
            if (prefs.avoidPaidTrains) append(" · 特急なし")
        }

        val plan = OfflineTripPlan(
            id = "trip_${System.currentTimeMillis()}_${(100..999).random()}",
            title = title,
            subtitle = subtitle,
            createdAtMillis = System.currentTimeMillis(),
            dateLabel = dateLabel,
            originName = finalOriginName,
            originLat = finalOriginLat,
            originLon = finalOriginLon,
            areaName = areaDisplayName,
            startTime = startDateTime.format(TIME_FMT),
            endTime = endTimeText,
            totalFareYen = totalFare,
            totalWalkMinutes = totalWalkMin,
            totalTransitMinutes = totalTransitMin,
            usedCloudGemini = geminiPick != null,
            aiSummary = aiSummary,
            stops = built.stops,
            returnLeg = built.returnLeg,
            preferences = prefs.copy(
                originName = finalOriginName,
                originLat = finalOriginLat,
                originLon = finalOriginLon,
                originSpecified = finalOriginSpecified
            )
        )

        val aiReply = geminiPick?.reply?.takeIf { it.isNotBlank() } ?: buildString {
            append("「$areaDisplayName」の行程を作成しました（$changeSummary）。\n")
            append("収録時刻表をもとに${built.stops.size}箇所の立ち寄りと移動時間を組み立てています。各区間の「案内」から経路を確認できます。")
            if (prefs.endDeadlineHour == null) {
                append("\n「もっとゆっくり」「ランチはラーメンに」「17時までに帰りたい」などで調整できます。")
            }
        }

        val finalThoughtSummary = geminiPick?.thoughtSummary
            ?: if (geminiFailureReason != null) "Gemini 接続エラーのため端末エンジンで代替作成しました（理由: $geminiFailureReason）" else null

        TripGenerationResult(
            plan = plan,
            aiReply = aiReply,
            usedCloudGemini = geminiPick != null,
            thinkingSteps = steps.toList(),
            thoughtSummary = finalThoughtSummary,
            modelLabel = if (geminiPick != null) (usedModelLabel ?: "Gemini") else "端末エンジン"
        )
    }

    private fun resolveAreaAnchor(
        areaQuery: String,
        originName: String,
        originLat: Double,
        originLon: Double,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?
    ): Triple<Double, Double, String> {
        val q = areaQuery.trim()
        if (q.isEmpty()) {
            val fallbackLabel = if (originName.isBlank() || originName == "現在地") {
                "現在地周辺"
            } else {
                "${originName}周辺"
            }
            return Triple(originLat, originLon, fallbackLabel)
        }
        // 1. 既知のアンカー辞書に一致
        for ((key, coord, label) in AREA_ANCHORS) {
            if (q == key || q.contains(key)) {
                return Triple(coord.first, coord.second, label)
            }
        }
        // 2. PlaceSearcher（駅・主要スポット・エリア）で探索
        val stationOrSpot = placeSearcher?.search(
            query = q,
            currentLat = originLat,
            currentLon = originLon,
            limit = 8,
            aiFuzzyEnabled = false
        )?.firstOrNull { it.place.category == PlaceCategory.STATION || it.place.id.startsWith("spot_") }
            ?: placeSearcher?.search(q, originLat, originLon, limit = 5, aiFuzzyEnabled = false)?.firstOrNull()
        if (stationOrSpot != null) {
            return Triple(stationOrSpot.place.lat, stationOrSpot.place.lon, stationOrSpot.place.name)
        }
        // 3. PoiDatabase 直接検索
        val poiMatch = poiDb?.searchPois(q, limit = 5, currentLat = originLat, currentLon = originLon)?.firstOrNull()
        if (poiMatch != null) {
            return Triple(poiMatch.lat, poiMatch.lon, poiMatch.name)
        }
        return Triple(originLat, originLon, q)
    }

    private fun discoverCandidateSpots(
        anchorLat: Double,
        anchorLon: Double,
        prefs: TripPlanPreferences,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?
    ): List<PlaceItem> {
        val pool = ArrayList<PlaceItem>()
        val seenKeys = HashSet<String>()

        fun addIfValid(item: PlaceItem, maxDistM: Int) {
            if (item.name.isBlank() || item.name.length < 2) return
            if (item.category == PlaceCategory.BUS_STOP) return
            if (prefs.excludedSpotKeywords.any { kw -> item.name.contains(kw, ignoreCase = true) || item.detail.contains(kw, ignoreCase = true) }) {
                return
            }
            val dist = calcDistanceMeters(anchorLat, anchorLon, item.lat, item.lon)
            if (dist > maxDistM) return
            val normName = item.name.replace(" ", "").replace("　", "").lowercase()
            if (seenKeys.add(normName)) {
                // 既存の近い同名・ほぼ同座標(45m以内)を避ける
                val tooClose = pool.any { calcDistanceMeters(it.lat, it.lon, item.lat, item.lon) < 45 }
                if (!tooClose) {
                    pool.add(item)
                }
            }
        }

        // 1. ユーザーが明示的に追加希望したキーワードを最優先検索
        for (kw in prefs.extraRequestedKeywords) {
            placeSearcher?.search(kw, anchorLat, anchorLon, limit = 5, aiFuzzyEnabled = false)
                ?.forEach { addIfValid(it.place, 12000) }
            poiDb?.searchPois(kw, limit = 5, currentLat = anchorLat, currentLon = anchorLon)
                ?.forEach { addIfValid(it, 12000) }
        }

        // 2. PRESET_PLACES（関東の主要名所・公園・商業・レジャー）からアンカー周辺を収集
        PRESET_PLACES
            .sortedBy { calcDistanceMeters(anchorLat, anchorLon, it.lat, it.lon) }
            .take(12)
            .forEach { addIfValid(it, 6500) }

        // 3. テーマに応じた実在POIを pois.db から収集
        val queryKeywords = LinkedHashSet<String>()
        if (!prefs.foodHint.isNullOrBlank()) {
            queryKeywords.add(prefs.foodHint)
        }
        for (theme in prefs.themes) {
            when (theme) {
                TripTheme.SIGHTSEEING -> {
                    queryKeywords.addAll(listOf("美術館", "公園", "神社", "カフェ"))
                }
                TripTheme.GOURMET -> {
                    queryKeywords.addAll(listOf(prefs.foodHint ?: "レストラン", "カフェ", "パン屋", "スイーツ"))
                }
                TripTheme.CAFE_WALK -> {
                    queryKeywords.addAll(listOf("カフェ", "公園", "パン屋", "本屋", "スイーツ"))
                }
                TripTheme.SHRINE_HISTORY -> {
                    queryKeywords.addAll(listOf("神社", "公園", "カフェ", "美術館"))
                }
                TripTheme.NATURE_PARK -> {
                    queryKeywords.addAll(listOf("公園", "神社", "カフェ"))
                }
                TripTheme.SHOPPING -> {
                    queryKeywords.addAll(listOf("スーパー", "本屋", "カフェ", "雑貨"))
                }
                TripTheme.ONSEN -> {
                    queryKeywords.addAll(listOf("温泉", "レストラン", "公園", "カフェ"))
                }
                TripTheme.RAILFAN -> {
                    queryKeywords.addAll(listOf("踏切", "公園", "カフェ", "レストラン"))
                }
            }
        }
        if (queryKeywords.isEmpty()) {
            queryKeywords.addAll(listOf("公園", "神社", "カフェ", "レストラン"))
        }

        val searchRadius = if (prefs.travelMode == TravelMode.WALK) 2800 else 6500
        if (TripTheme.RAILFAN in prefs.themes) {
            // 乗り鉄・踏切撮影時は踏切と駅を優先収集
            poiDb?.searchPois("", categoryFilter = PlaceCategory.CROSSING, limit = 12, currentLat = anchorLat, currentLon = anchorLon)
                ?.forEach { addIfValid(it, 12000) }
            placeSearcher?.search("", currentLat = anchorLat, currentLon = anchorLon, categoryFilter = PlaceCategory.STATION, limit = 8, aiFuzzyEnabled = false)
                ?.forEach { addIfValid(it.place, 12000) }
        }
        for (kw in queryKeywords) {
            poiDb?.searchPois(kw, limit = 10, currentLat = anchorLat, currentLon = anchorLon)
                ?.forEach { addIfValid(it, searchRadius) }
        }

        // 4. 候補が少ない場合はカテゴリ横断でアンカー周辺の施設を補充
        if (pool.size < 4) {
            listOf(PlaceCategory.LANDMARK, PlaceCategory.PARK, PlaceCategory.LEISURE, PlaceCategory.COMMERCIAL, PlaceCategory.FACILITY)
                .forEach { cat ->
                    poiDb?.searchPois("", categoryFilter = cat, limit = 8, currentLat = anchorLat, currentLon = anchorLon)
                        ?.forEach { addIfValid(it, 8000) }
                }
        }

        // 5. それでも空（テストDB未配置等）ならアンカー自体を1スポットとして返す
        if (pool.isEmpty()) {
            pool.add(
                PlaceItem(
                    id = "anchor_fallback",
                    name = prefs.areaQuery.ifBlank { "周辺散策スポット" },
                    kana = "",
                    lat = anchorLat,
                    lon = anchorLon,
                    category = PlaceCategory.LANDMARK,
                    detail = "エリア中心"
                )
            )
        }

        return pool
    }

    private fun selectSpotsOnDevice(
        candidates: List<PlaceItem>,
        prefs: TripPlanPreferences,
        desiredCount: Int
    ): List<PlaceItem> {
        val picked = ArrayList<PlaceItem>(desiredCount)
        val usedIds = HashSet<String>()

        fun pickFirstMatching(predicate: (PlaceItem) -> Boolean) {
            if (picked.size >= desiredCount) return
            val found = candidates.firstOrNull { it.id !in usedIds && predicate(it) }
            if (found != null) {
                picked.add(found)
                usedIds.add(found.id)
            }
        }

        // 1. 追加希望キーワードに一致するスポットを最優先
        for (kw in prefs.extraRequestedKeywords) {
            pickFirstMatching { it.name.contains(kw, ignoreCase = true) || it.detail.contains(kw, ignoreCase = true) }
        }

        // 2. 乗り鉄・撮影テーマなら踏切を1〜2箇所確保
        if (TripTheme.RAILFAN in prefs.themes) {
            pickFirstMatching { it.category == PlaceCategory.CROSSING }
            if (desiredCount >= 4) {
                pickFirstMatching { it.category == PlaceCategory.CROSSING }
            }
        }

        // 3. 温泉テーマなら銭湯・温泉を確保
        if (TripTheme.ONSEN in prefs.themes) {
            pickFirstMatching { it.name.contains("湯") || it.name.contains("温泉") || it.detail.contains("銭湯") || it.detail.contains("温泉") }
        }

        // 4. 寺社テーマなら神社・お寺を確保
        if (TripTheme.SHRINE_HISTORY in prefs.themes) {
            pickFirstMatching { it.name.contains("神社") || it.name.contains("寺") || it.name.contains("宮") || it.name.contains("八幡") || it.detail.contains("神社") }
        }

        // 5. 食事ジャンル指定またはグルメテーマなら飲食スポットを確保
        if (!prefs.foodHint.isNullOrBlank()) {
            pickFirstMatching { it.name.contains(prefs.foodHint, ignoreCase = true) || it.detail.contains(prefs.foodHint, ignoreCase = true) }
            pickFirstMatching { isFoodPlace(it) }
        } else if (TripTheme.GOURMET in prefs.themes || TripTheme.CAFE_WALK in prefs.themes) {
            pickFirstMatching { isFoodPlace(it) }
        }

        // 6. ランドマーク・公園・カフェをバランスよく追加
        pickFirstMatching { it.id.startsWith("spot_") }
        pickFirstMatching { it.category == PlaceCategory.PARK || it.category == PlaceCategory.LANDMARK }
        pickFirstMatching { it.name.contains("カフェ") || it.name.contains("珈琲") || it.name.contains("コーヒー") || it.detail.contains("カフェ") }

        // 7. 残りを候補リスト上位から補充
        for (c in candidates) {
            if (picked.size >= desiredCount) break
            if (usedIds.add(c.id)) {
                picked.add(c)
            }
        }

        return picked
    }

    private data class ScheduledBuild(
        val stops: List<TripPlanStop>,
        val returnLeg: TripLegPlan?,
        val finalDateTime: LocalDateTime
    )

    private fun buildScheduledItinerary(
        orderedSpots: List<PlaceItem>,
        prefs: TripPlanPreferences,
        originName: String,
        originLat: Double,
        originLon: Double,
        startDateTime: LocalDateTime,
        customStayBySpotId: Map<String, Int>,
        customTipBySpotId: Map<String, String>,
        routeSearcher: RouteSearcher?,
        roadRouter: RoadRouter?,
        railRouter: RailRouter?,
        stayScaleOverride: Double = 1.0
    ): ScheduledBuild {
        val stops = ArrayList<TripPlanStop>(orderedSpots.size)
        var cursorTime = startDateTime
        var prevName = originName
        var prevLat = originLat
        var prevLon = originLon

        orderedSpots.forEachIndexed { idx, spot ->
            val leg = computeRealLeg(
                fromName = prevName,
                fromLat = prevLat,
                fromLon = prevLon,
                toName = spot.name,
                toLat = spot.lat,
                toLon = spot.lon,
                departTime = cursorTime,
                preferredMode = prefs.travelMode,
                avoidPaidTrains = prefs.avoidPaidTrains,
                routeSearcher = routeSearcher,
                roadRouter = roadRouter,
                railRouter = railRouter
            )
            val arrivalDt = parseTimeNear(cursorTime, leg.arrivalTime) ?: cursorTime.plusMinutes(leg.durationMinutes.toLong())
            val baseStay = customStayBySpotId[spot.id] ?: defaultStayMinutes(spot)
            val stayMin = (baseStay * prefs.pace.stayMultiplier * stayScaleOverride).roundToInt().coerceIn(20, 120)
            val departDt = arrivalDt.plusMinutes(stayMin.toLong())

            val tip = buildStopTip(
                spot = spot,
                arrivalDt = arrivalDt,
                isRailfan = TripTheme.RAILFAN in prefs.themes,
                geminiTip = customTipBySpotId[spot.id]
            )

            stops.add(
                TripPlanStop(
                    order = idx + 1,
                    name = spot.name,
                    categoryLabel = spot.category.label,
                    emoji = resolveSpotEmoji(spot),
                    lat = spot.lat,
                    lon = spot.lon,
                    detail = spot.detail,
                    arrivalTime = arrivalDt.format(TIME_FMT),
                    departureTime = departDt.format(TIME_FMT),
                    stayMinutes = stayMin,
                    tip = tip,
                    legFromPrevious = leg
                )
            )
            cursorTime = departDt
            prevName = spot.name
            prevLat = spot.lat
            prevLon = spot.lon
        }

        val returnLeg = if (prefs.includeReturn && orderedSpots.isNotEmpty()) {
            computeRealLeg(
                fromName = prevName,
                fromLat = prevLat,
                fromLon = prevLon,
                toName = originName,
                toLat = originLat,
                toLon = originLon,
                departTime = cursorTime,
                preferredMode = prefs.travelMode,
                avoidPaidTrains = prefs.avoidPaidTrains,
                routeSearcher = routeSearcher,
                roadRouter = roadRouter,
                railRouter = railRouter
            )
        } else null

        val finalDt = if (returnLeg != null) {
            parseTimeNear(cursorTime, returnLeg.arrivalTime) ?: cursorTime.plusMinutes(returnLeg.durationMinutes.toLong())
        } else {
            cursorTime
        }

        // 帰宅期限を超えており、まだ滞在時間を短縮できる場合は1回だけ自動リバランス
        if (prefs.endDeadlineHour != null && stayScaleOverride > 0.99 && orderedSpots.isNotEmpty()) {
            val deadlineDt = LocalDateTime.of(
                startDateTime.toLocalDate(),
                LocalTime.of(prefs.endDeadlineHour.coerceIn(9, 23), prefs.endDeadlineMinute.coerceIn(0, 59))
            )
            val overflowMin = java.time.Duration.between(deadlineDt, finalDt).toMinutes()
            val totalStayMin = stops.sumOf { it.stayMinutes }
            if (overflowMin > 5 && totalStayMin > orderedSpots.size * 25) {
                val targetStayRatio = ((totalStayMin - overflowMin - 5).toDouble() / totalStayMin.toDouble()).coerceIn(0.55, 0.92)
                return buildScheduledItinerary(
                    orderedSpots = orderedSpots,
                    prefs = prefs,
                    originName = originName,
                    originLat = originLat,
                    originLon = originLon,
                    startDateTime = startDateTime,
                    customStayBySpotId = customStayBySpotId,
                    customTipBySpotId = customTipBySpotId,
                    routeSearcher = routeSearcher,
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    stayScaleOverride = targetStayRatio
                )
            }
        }

        return ScheduledBuild(stops, returnLeg, finalDt)
    }

    private fun computeRealLeg(
        fromName: String,
        fromLat: Double,
        fromLon: Double,
        toName: String,
        toLat: Double,
        toLon: Double,
        departTime: LocalDateTime,
        preferredMode: TravelMode,
        avoidPaidTrains: Boolean,
        routeSearcher: RouteSearcher?,
        roadRouter: RoadRouter?,
        railRouter: RailRouter?
    ): TripLegPlan {
        val crowMeters = calcDistanceMeters(fromLat, fromLon, toLat, toLon)
        val shouldTryTransit = preferredMode == TravelMode.TRANSIT && crowMeters > 1350 && routeSearcher != null

        if (shouldTryTransit) {
            val candidates = runCatching {
                routeSearcher!!.findRoutesBetweenCoordinates(
                    originLat = fromLat,
                    originLon = fromLon,
                    destLat = toLat,
                    destLon = toLon,
                    now = departTime,
                    destName = toName,
                    originName = fromName,
                    travelMode = TravelMode.TRANSIT,
                    timeType = TimeTargetType.DEPART,
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    avoidPaidTrains = avoidPaidTrains
                )
            }.getOrDefault(emptyList())

            val best = routeSearcher?.rank(candidates, SortMode.FASTEST)?.firstOrNull() ?: candidates.firstOrNull()
            if (best != null && best.legs.any { !it.isWalk }) {
                val transitLines = best.legs
                    .filter { !it.isWalk }
                    .mapNotNull { it.lineName?.takeIf(String::isNotBlank) }
                    .distinct()
                val summary = buildString {
                    append(if (transitLines.isNotEmpty()) transitLines.take(2).joinToString("→") else "電車・バス")
                    if (best.transfers > 0) append(" (乗換${best.transfers}回)") else append(" (直通)")
                }
                val durMin = java.time.Duration.between(best.departure, best.arrival).toMinutes().toInt().coerceAtLeast(1)
                val fare = (if (best.knownFare > 0) best.knownFare else (best.fare ?: 0)).coerceAtLeast(0)
                return TripLegPlan(
                    fromName = fromName,
                    fromLat = fromLat,
                    fromLon = fromLon,
                    toName = toName,
                    toLat = toLat,
                    toLon = toLon,
                    travelMode = TravelMode.TRANSIT,
                    departureTime = best.departure.format(TIME_FMT),
                    arrivalTime = best.arrival.format(TIME_FMT),
                    durationMinutes = durMin,
                    fareYen = fare,
                    transfers = best.transfers,
                    summaryLine = summary,
                    avoidPaidTrains = avoidPaidTrains
                )
            }
        }

        // 徒歩 or 自転車（RoadRouter優先、未構築時は距離から安全推定）
        val directMode = if (preferredMode == TravelMode.BICYCLE) TravelMode.BICYCLE else TravelMode.WALK
        val roadRes = if (crowMeters <= 6000) {
            runCatching { roadRouter?.route(fromLat, fromLon, toLat, toLon, directMode) }.getOrNull()
        } else null
        val distM = roadRes?.distanceMeters ?: (crowMeters * 1.22).roundToInt().coerceAtLeast(crowMeters)
        val durM = (roadRes?.durationMinutes ?: travelDurationMinutes(distM, directMode)).coerceAtLeast(2)
        val arrival = departTime.plusMinutes(durM.toLong())
        val modeLabel = if (directMode == TravelMode.BICYCLE) "自転車" else "徒歩"
        return TripLegPlan(
            fromName = fromName,
            fromLat = fromLat,
            fromLon = fromLon,
            toName = toName,
            toLat = toLat,
            toLon = toLon,
            travelMode = directMode,
            departureTime = departTime.format(TIME_FMT),
            arrivalTime = arrival.format(TIME_FMT),
            durationMinutes = durM,
            fareYen = 0,
            transfers = 0,
            summaryLine = "$modeLabel 約${formatTripDurationJp(durM)} (${formatDistance(distM)})",
            avoidPaidTrains = avoidPaidTrains
        )
    }

    private fun parseTimeNear(base: LocalDateTime, hhmm: String): LocalDateTime? {
        val parts = hhmm.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        var candidate = base.withHour(h.coerceIn(0, 23)).withMinute(m.coerceIn(0, 59)).withSecond(0)
        if (candidate.isBefore(base.minusMinutes(5))) {
            candidate = candidate.plusDays(1)
        }
        return candidate
    }

    private fun defaultStayMinutes(spot: PlaceItem): Int = when {
        spot.category == PlaceCategory.CROSSING -> 25
        spot.category == PlaceCategory.LEISURE -> 75
        spot.category == PlaceCategory.LANDMARK -> 55
        spot.category == PlaceCategory.PARK -> 50
        spot.category == PlaceCategory.COMMERCIAL -> 55
        isFoodPlace(spot) -> 50
        else -> 40
    }

    private fun resolveSpotEmoji(spot: PlaceItem): String {
        val text = "${spot.name} ${spot.detail}"
        return when {
            spot.category == PlaceCategory.CROSSING -> "🚧"
            text.contains("ラーメン") -> "🍜"
            text.contains("そば") || text.contains("蕎麦") || text.contains("うどん") -> "🥢"
            text.contains("寿司") -> "🍣"
            text.contains("カフェ") || text.contains("珈琲") || text.contains("コーヒー") -> "☕"
            text.contains("パン") -> "🥐"
            text.contains("温泉") || text.contains("銭湯") || text.contains("湯") -> "♨️"
            text.contains("神社") || text.contains("寺") || text.contains("八幡") -> "⛩️"
            isFoodPlace(spot) -> "🍽️"
            else -> spot.category.iconEmoji
        }
    }

    private fun buildStopTip(
        spot: PlaceItem,
        arrivalDt: LocalDateTime,
        isRailfan: Boolean,
        geminiTip: String?
    ): String {
        val parts = ArrayList<String>()
        if (!geminiTip.isNullOrBlank()) {
            parts.add(geminiTip.trim())
        }
        if (isRailfan && (spot.category == PlaceCategory.CROSSING || spot.category == PlaceCategory.PARK || spot.category == PlaceCategory.STATION)) {
            val sun = SunPositionCalculator.calculate(spot.lat, spot.lon, arrivalDt)
            parts.add("☀️ 光線(${arrivalDt.format(TIME_FMT)}): ${sun.azimuthDirectionName} · ${sun.lightCondition}")
        }
        if (parts.isEmpty()) {
            when {
                spot.category == PlaceCategory.CROSSING -> parts.add("安全に配慮して列車通過・踏切風景を楽しめます")
                isFoodPlace(spot) -> parts.add("混雑しやすい時間帯は少し前倒し訪問もおすすめ")
                spot.category == PlaceCategory.PARK -> parts.add("ベンチや散策路でひと休みできます")
            }
        }
        return parts.joinToString(" / ")
    }

    // ------------------------------------------------------------------------
    // Gemini 2.5 Flash ハイブリッド連携（思考プロセス抽出＋自由提案＆ローカルDBグラウンディング）
    // ------------------------------------------------------------------------

    internal data class GeminiApiRawResponse(
        val answerText: String,
        val thoughtText: String?,
        val modelName: String
    )

    internal data class GeminiCuration(
        val title: String,
        val areaName: String,
        val reply: String,
        val thoughtSummary: String?,
        val preserveOrder: Boolean,
        val suggestedStartTime: Pair<Int, Int>? = null,
        val suggestedOriginName: String? = null,
        val suggestedOriginLat: Double? = null,
        val suggestedOriginLon: Double? = null,
        val selectedSpots: List<PlaceItem>,
        val stayMinutesById: Map<String, Int>,
        val tipsById: Map<String, String>
    )

    private data class GeminiPlanOutcome(
        val curation: GeminiCuration?,
        val modelName: String?,
        val errorReason: String?
    )

    /**
     * Gemini API レスポンス JSON から、思考パート (thought=true) と本文回答パート (thought!=true) を分離抽出する。
     * Gemini 2.5 Flash の思考モデルで parts[0] が思考テキストになる問題を完全に防ぐ（単体テスト可能）。
     */
    internal fun parseGeminiApiResponse(body: String, modelName: String): GeminiApiRawResponse? {
        return runCatching {
            val root = TripPlanSerializer.parseRaw(body) as? Map<*, *> ?: return null
            val candidatesList = root["candidates"] as? List<*> ?: return null
            val firstCand = candidatesList.firstOrNull() as? Map<*, *> ?: return null
            val content = firstCand["content"] as? Map<*, *> ?: return null
            val parts = content["parts"] as? List<*> ?: return null

            val thoughtSb = StringBuilder()
            val answerSb = StringBuilder()
            for (partAny in parts) {
                val p = partAny as? Map<*, *> ?: continue
                val text = p["text"] as? String ?: ""
                if (text.isBlank()) continue
                val isThought = (p["thought"] as? Boolean) == true
                if (isThought) {
                    if (thoughtSb.isNotEmpty()) thoughtSb.append("\n")
                    thoughtSb.append(text.trim())
                } else {
                    answerSb.append(text)
                }
            }
            val answer = answerSb.toString().trim()
            if (answer.isBlank()) return null
            GeminiApiRawResponse(
                answerText = answer,
                thoughtText = thoughtSb.toString().trim().takeIf { it.isNotBlank() },
                modelName = modelName
            )
        }.getOrNull()
    }

    /**
     * Gemini が出力した行程 JSON をパースし、候補インデックス参照・自由提案スポットの両方を
     * PlaceItem として解決する（Pure-Kotlin・JVM単体テスト対応）。
     */
    internal fun parseGeminiPlanJson(
        rawAnswer: String,
        candidates: List<PlaceItem>,
        nativeThought: String?,
        groundSpot: (name: String, searchQuery: String, lat: Double?, lon: Double?, category: PlaceCategory) -> PlaceItem? = { name, _, lat, lon, cat ->
            if (lat != null && lon != null && lat in 24.0..46.0 && lon in 122.0..154.0) {
                PlaceItem(
                    id = "gemini_${name.hashCode()}",
                    name = name,
                    kana = "",
                    lat = lat,
                    lon = lon,
                    category = cat,
                    detail = "Gemini提案スポット"
                )
            } else null
        }
    ): GeminiCuration? {
        return runCatching {
            val cleaned = extractJsonObjectText(rawAnswer) ?: return null
            val obj = TripPlanSerializer.parseRaw(cleaned) as? Map<*, *> ?: return null
            val title = (obj["title"] as? String).orEmpty().trim()
            val areaName = (obj["areaName"] as? String).orEmpty().trim()
            val reply = (obj["reply"] as? String).orEmpty().trim()
            val jsonThinking = (obj["thinking"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            val preserveOrder = (obj["preserveOrder"] as? Boolean) ?: true
            val suggestedStartTime = (obj["startTime"] as? String)?.trim()?.let { raw ->
                val parts = raw.split(":")
                if (parts.size == 2) {
                    val h = parts[0].toIntOrNull()
                    val m = parts[1].toIntOrNull()
                    if (h != null && m != null && h in 5..22 && m in 0..59) h to m else null
                } else null
            }
            val suggestedOriginName = (obj["originName"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            val suggestedOriginLat = (obj["originLat"] as? Number)?.toDouble()?.takeIf { !it.isNaN() }
            val suggestedOriginLon = (obj["originLon"] as? Number)?.toDouble()?.takeIf { !it.isNaN() }

            val thoughtSummary = when {
                !nativeThought.isNullOrBlank() && !jsonThinking.isNullOrBlank() -> "$jsonThinking\n\n$nativeThought"
                !nativeThought.isNullOrBlank() -> nativeThought
                !jsonThinking.isNullOrBlank() -> jsonThinking
                else -> null
            }

            val picked = ArrayList<PlaceItem>()
            val usedNames = HashSet<String>()
            val stayMap = HashMap<String, Int>()
            val tipMap = HashMap<String, String>()

            // 1. 新スキーマ: "spots" 配列（candidateIndex 参照 or 実在スポット自由提案）
            val spotsList = obj["spots"] as? List<*>
            if (!spotsList.isNullOrEmpty()) {
                for (spotAny in spotsList) {
                    val sObj = spotAny as? Map<*, *> ?: continue
                    val candIdx = (sObj["candidateIndex"] as? Number)?.toInt() ?: -1
                    val spotName = (sObj["name"] as? String).orEmpty().trim()
                    val searchQuery = (sObj["searchQuery"] as? String).orEmpty().trim().ifBlank { spotName }
                    val lat = (sObj["lat"] as? Number)?.toDouble()?.takeIf { !it.isNaN() }
                    val lon = (sObj["lon"] as? Number)?.toDouble()?.takeIf { !it.isNaN() }
                    val catStr = (sObj["category"] as? String).orEmpty().trim().uppercase(Locale.US)
                    val category = when (catStr) {
                        "STATION" -> PlaceCategory.STATION
                        "CROSSING" -> PlaceCategory.CROSSING
                        "PARK" -> PlaceCategory.PARK
                        "COMMERCIAL" -> PlaceCategory.COMMERCIAL
                        "LEISURE" -> PlaceCategory.LEISURE
                        "FACILITY" -> PlaceCategory.FACILITY
                        else -> PlaceCategory.LANDMARK
                    }

                    val resolved: PlaceItem? = when {
                        candIdx in candidates.indices -> candidates[candIdx]
                        spotName.isNotBlank() -> groundSpot(spotName, searchQuery, lat, lon, category)
                        else -> null
                    }
                    if (resolved != null) {
                        val normKey = resolved.name.replace(" ", "").replace("　", "").lowercase(Locale.ROOT)
                        if (usedNames.add(normKey)) {
                            picked.add(resolved)
                            val stay = (sObj["stayMinutes"] as? Number)?.toInt() ?: -1
                            if (stay in 15..150) stayMap[resolved.id] = stay
                            val tip = (sObj["tip"] as? String).orEmpty().trim()
                            if (tip.isNotBlank()) tipMap[resolved.id] = tip
                        }
                    }
                }
            }

            // 2. 後方互換スキーマ: "selectedIndices"
            if (picked.isEmpty()) {
                val idxList = obj["selectedIndices"] as? List<*>
                val stayList = obj["stayMinutes"] as? List<*>
                val tipList = obj["tips"] as? List<*>
                if (idxList != null) {
                    val usedIdx = HashSet<Int>()
                    for (i in idxList.indices) {
                        val idx = (idxList[i] as? Number)?.toInt() ?: -1
                        if (idx in candidates.indices && usedIdx.add(idx)) {
                            val item = candidates[idx]
                            picked.add(item)
                            val stay = (stayList?.getOrNull(i) as? Number)?.toInt() ?: -1
                            if (stay in 15..150) stayMap[item.id] = stay
                            val tip = (tipList?.getOrNull(i) as? String).orEmpty().trim()
                            if (tip.isNotBlank()) tipMap[item.id] = tip
                        }
                    }
                }
            }

            if (picked.isEmpty()) return null
            GeminiCuration(
                title = title,
                areaName = areaName,
                reply = reply,
                thoughtSummary = thoughtSummary,
                preserveOrder = preserveOrder,
                suggestedStartTime = suggestedStartTime,
                suggestedOriginName = suggestedOriginName,
                suggestedOriginLat = suggestedOriginLat,
                suggestedOriginLon = suggestedOriginLon,
                selectedSpots = picked,
                stayMinutesById = stayMap,
                tipsById = tipMap
            )
        }.getOrNull()
    }

    private fun extractJsonObjectText(raw: String): String? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (cleaned.startsWith("{") && cleaned.endsWith("}")) return cleaned
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) return cleaned.substring(start, end + 1)
        return null
    }

    private fun tryGeminiPlan(
        apiKey: String,
        userMessage: String,
        conversationHistory: List<Pair<Boolean, String>>,
        prefs: TripPlanPreferences,
        originName: String,
        originLat: Double,
        originLon: Double,
        areaDisplayName: String,
        desiredCount: Int,
        candidates: List<PlaceItem>,
        anchorLat: Double,
        anchorLon: Double,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?
    ): GeminiPlanOutcome {
        val candidateLines = if (candidates.isNotEmpty()) {
            candidates.mapIndexed { idx, p ->
                val dist = calcDistanceMeters(anchorLat, anchorLon, p.lat, p.lon)
                "[$idx] ${p.name} (${p.category.label}, ${p.detail.ifBlank { "詳細なし" }}, lat=${"%.5f".format(Locale.US, p.lat)}, lon=${"%.5f".format(Locale.US, p.lon)}, 中心から約${dist}m)"
            }.joinToString("\n")
        } else {
            "(周辺ローカル候補なし)"
        }

        val historyBlock = if (conversationHistory.isNotEmpty()) {
            conversationHistory.takeLast(6).joinToString("\n") { (isUser, txt) ->
                val role = if (isUser) "ユーザー" else "プランナー"
                "$role: ${txt.replace("\n", " ").take(140)}"
            }
        } else {
            "(初回相談)"
        }

        val nowStr = LocalDateTime.now().format(TIME_FMT)
        val startTimePromptLine = if (prefs.startTimeSpecified) {
            "${String.format(Locale.US, "%02d:%02d", prefs.startHour, prefs.startMinute)}（ユーザー指定）"
        } else {
            "指定なし（現在時刻: $nowStr。ユーザーから指定がないため、要望に合う自然な出発時刻があれば startTime に HH:MM で出力し、不要なら null にしてください）"
        }
        val themePromptLine = if (prefs.themes.isNotEmpty()) {
            prefs.themes.joinToString("・") { it.label }
        } else {
            "指定なし（ユーザー発話の内容のみを尊重し、観光やグルメ等を勝手に決めつけないこと）"
        }

        val prompt = """
あなたは日本の鉄道・乗り鉄・踏切撮影・街歩き・グルメに非常に詳しいプロのおでかけ行程プランナーです。
ユーザーの要望を正確に理解し、関東圏の地理・鉄道路線・実在する駅・踏切・名所・飲食店を踏まえて、最適な${desiredCount}箇所（2〜5箇所）の行程を企画してください。
必ず有効な JSON オブジェクトのみを出力してください。

# 重要ルール
1. ユーザーの要望（例: 「中央線沿線で乗り鉄と踏切撮影、特急なしで」「鎌倉で寺社とカフェ」）に100%合致する**実在する具体的なスポット**を提案してください。
2. ユーザーが指定していないカテゴリー（グルメ・観光など）や出発時刻を勝手に決めつけないでください。発話に書かれた希望だけを最優先に反映してください。
3. 以下の「アプリ収録データ候補」に合う場所があれば `candidateIndex` を指定して優先活用してください。
4. 収録候補だけではユーザーの要望（例: 特定路線の乗り鉄駅、有名な踏切・撮影地、名物店）に合わない場合は、**実在する日本の駅・踏切・名所**を `candidateIndex: null` で自由に提案し、正確な名称・検索用駅名や施設名 (`searchQuery`)・実座標 (`lat`, `lon`) を出力してください。
5. 鉄道沿線めぐり・乗り鉄プランでは、路線順に無理なく回れる順番で並べ `preserveOrder: true` にしてください。
6. `thinking` には、なぜこの沿線・スポット・順番を選んだか、時間帯や制約（特急回避・帰着時刻など）をどう考慮したかを日本語の箇条書き（3〜5行）で簡潔に記してください。

# 直近の会話履歴
$historyBlock

# 今回のユーザー発話
$userMessage

# 解析済み条件（ユーザー発話から抽出されたもののみ）
- 出発地: $originName (lat=${"%.4f".format(Locale.US, originLat)}, lon=${"%.4f".format(Locale.US, originLon)})${if (prefs.originSpecified) "（ユーザー指定・厳守。現在地ではなく必ずこの出発地を起点に行程を組むこと）" else "（未指定のため現在地。もしユーザー発話に出発駅・出発地の指定があれば originName/originLat/originLon に出力すること）"}
- 推定エリア: ${if (prefs.areaQuery.isNotBlank()) areaDisplayName else "指定なし（発話内容または出発地周辺から判断）"}
- 出発時刻: $startTimePromptLine
- 終了目安: ${prefs.endDeadlineHour?.let { "${it}時${prefs.endDeadlineMinute}分まで" } ?: "指定なし"}
- ペース: ${prefs.pace.label}
- カテゴリー・テーマ: $themePromptLine
- 食事希望: ${prefs.foodHint ?: "指定なし"}
- 特急回避: ${if (prefs.avoidPaidTrains) "はい（普通・快速のみ）" else "指定なし"}
- 除外希望: ${prefs.excludedSpotKeywords.joinToString("・").ifBlank { "なし" }}

# アプリ収録データ候補（参考・一致すれば candidateIndex を指定）
$candidateLines

# 出力JSONスキーマ
{
  "thinking": "・選定理由や沿線構成の要点1\n・選定理由の要点2\n・時間帯や特急回避の考慮点3",
  "originName": null,
  "originLat": null,
  "originLon": null,
  "areaName": "具体的なエリア・沿線名(例: JR中央線沿線 立川〜高尾)",
  "startTime": null,
  "title": "行程タイトル(24文字以内)",
  "reply": "ユーザー要望に直接寄り添った自然で具体的な日本語返答(2〜3文)",
  "preserveOrder": true,
  "spots": [
    {
      "candidateIndex": null,
      "name": "実在スポット名または駅名・踏切名",
      "searchQuery": "ローカル検索用の短い正式名称",
      "lat": 35.6980,
      "lon": 139.4138,
      "category": "STATION | CROSSING | LANDMARK | PARK | COMMERCIAL | FACILITY",
      "stayMinutes": 45,
      "tip": "この場所での具体的な楽しみ方・見どころ(32文字以内)"
    }
  ]
}
""".trimIndent()

        val (rawResp, errReason) = callGeminiWithThinking(apiKey, prompt)
        if (rawResp == null) {
            return GeminiPlanOutcome(null, null, errReason ?: "Gemini API への接続に失敗しました")
        }

        val curation = parseGeminiPlanJson(
            rawAnswer = rawResp.answerText,
            candidates = candidates,
            nativeThought = rawResp.thoughtText,
            groundSpot = { name, searchQuery, lat, lon, category ->
                groundGeminiSpot(
                    name = name,
                    searchQuery = searchQuery,
                    proposedLat = lat,
                    proposedLon = lon,
                    category = category,
                    anchorLat = anchorLat,
                    anchorLon = anchorLon,
                    placeSearcher = placeSearcher,
                    poiDb = poiDb
                )
            }
        )

        val friendlyModel = formatFriendlyGeminiModelName(rawResp.modelName)

        return if (curation != null) {
            GeminiPlanOutcome(curation, friendlyModel, null)
        } else {
            GeminiPlanOutcome(null, friendlyModel, "Gemini の応答JSONから有効なスポットを抽出できませんでした")
        }
    }

    internal fun formatFriendlyGeminiModelName(modelId: String): String {
        val m = modelId.removePrefix("models/").trim().lowercase(Locale.US)
        return when {
            m.contains("4-hydrogen") || m.contains("hydrogen") -> "Gemini 4 Hydrogen"
            m.contains("4-carbon") -> "Gemini 4 Carbon"
            m.contains("4-neon") -> "Gemini 4 Neon"
            m.contains("4-argon") -> "Gemini 4 Argon"
            m.contains("3.8-flash") -> "Gemini 3.8 Flash"
            m.contains("3.6-flash") -> "Gemini 3.6 Flash"
            m.contains("3.5-flash-lite") -> "Gemini 3.5 Flash-Lite"
            m.contains("3.5-flash") -> "Gemini 3.5 Flash"
            m.contains("2.5-flash-lite") -> "Gemini 2.5 Flash Lite"
            m.contains("2.5-flash") -> "Gemini 2.5 Flash"
            m.contains("2.0-flash") -> "Gemini 2.0 Flash"
            else -> modelId.removePrefix("models/")
        }
    }

    /**
     * `/v1beta/models` の一覧JSONから、`generateContent` 対応の最適なモデルID（Hydrogen 優先）を自動選択する。
     */
    internal fun pickBestModelFromListJson(listJson: String, alreadyTried: Set<String>): String? {
        return runCatching {
            val root = TripPlanSerializer.parseRaw(listJson) as? Map<*, *> ?: return null
            val models = root["models"] as? List<*> ?: return null
            val available = models.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                val rawName = (map["name"] as? String).orEmpty().removePrefix("models/").trim()
                if (rawName.isBlank() || rawName in alreadyTried) return@mapNotNull null
                val methods = (map["supportedGenerationMethods"] as? List<*>)
                    ?.mapNotNull { it as? String }
                    .orEmpty()
                if ("generateContent" !in methods) return@mapNotNull null
                if (!rawName.startsWith("gemini-")) return@mapNotNull null
                rawName
            }
            if (available.isEmpty()) return null
            available.minByOrNull { name ->
                val lower = name.lowercase(Locale.US)
                when {
                    lower == "gemini-4-hydrogen" -> 0
                    lower.contains("hydrogen") -> 1
                    lower.contains("gemini-4") && !lower.contains("exp") -> 2
                    lower.contains("3.8-flash") -> 3
                    lower.contains("3.6-flash") -> 4
                    lower.contains("3.5-flash") && !lower.contains("lite") -> 5
                    lower.contains("flash") && !lower.contains("lite") -> 6
                    lower.contains("flash") -> 7
                    else -> 20
                }
            }
        }.getOrNull()
    }

    /**
     * Gemini が提案したスポットをローカルDB（駅・踏切・POI）と照合し、
     * 該当する実データがあれば精密座標へスナップ、未収録の名所・撮影地なら提案座標を検証して採用する。
     */
    private fun groundGeminiSpot(
        name: String,
        searchQuery: String,
        proposedLat: Double?,
        proposedLon: Double?,
        category: PlaceCategory,
        anchorLat: Double,
        anchorLon: Double,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?
    ): PlaceItem? {
        val refLat = proposedLat?.takeIf { it in 24.0..46.0 } ?: anchorLat
        val refLon = proposedLon?.takeIf { it in 122.0..154.0 } ?: anchorLon
        val hasValidProposedCoord = proposedLat != null && proposedLon != null &&
            proposedLat in 24.0..46.0 && proposedLon in 122.0..154.0

        val queries = linkedSetOf(searchQuery.trim(), name.trim()).filter { it.length >= 2 }
        for (q in queries) {
            val psMatch = placeSearcher?.search(
                query = q,
                currentLat = refLat,
                currentLon = refLon,
                limit = 5,
                aiFuzzyEnabled = false
            )?.firstOrNull { cand ->
                val dist = calcDistanceMeters(refLat, refLon, cand.place.lat, cand.place.lon)
                (!hasValidProposedCoord || dist <= 3500) &&
                    (cand.place.name.contains(q, ignoreCase = true) || q.contains(cand.place.name, ignoreCase = true))
            }
            if (psMatch != null) {
                return psMatch.place.copy(
                    name = if (name.length > psMatch.place.name.length && category == PlaceCategory.CROSSING) name else psMatch.place.name
                )
            }

            val poiMatch = poiDb?.searchPois(q, limit = 5, currentLat = refLat, currentLon = refLon)
                ?.firstOrNull { cand ->
                    val dist = calcDistanceMeters(refLat, refLon, cand.lat, cand.lon)
                    !hasValidProposedCoord || dist <= 3500
                }
            if (poiMatch != null) return poiMatch
        }

        // ローカル未収録の有名スポット・撮影ポイントでも、提案座標が日本国内ならそのまま実時刻表・徒歩ナビに載せる
        if (hasValidProposedCoord) {
            return PlaceItem(
                id = "gemini_${name.hashCode()}_${(proposedLat!! * 1000).toInt()}",
                name = name,
                kana = "",
                lat = proposedLat,
                lon = proposedLon!!,
                category = category,
                detail = if (category == PlaceCategory.CROSSING) "踏切・撮影スポット" else "提案スポット"
            )
        }
        return null
    }

    private fun callGeminiWithThinking(apiKey: String, prompt: String): Pair<GeminiApiRawResponse?, String?> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return null to "Gemini APIキーが未設定です"

        // Gemini 4 Hydrogen を最優先で使用し、失敗時は現行 Flash 系へ自動フォールバック
        val attempts = ArrayList<Pair<String, Boolean>>().apply {
            add("gemini-4-hydrogen" to true)
            add("gemini-4-hydrogen" to false)
            add("gemini-3.8-flash" to true)
            add("gemini-3.8-flash" to false)
            add("gemini-3.5-flash" to false)
            add("gemini-3.5-flash-lite" to false)
        }
        val triedModels = HashSet<String>()
        var lastError: String? = null
        var saw404 = false

        fun executeAttempt(model: String, enableThinking: Boolean): Pair<GeminiApiRawResponse?, String?> {
            var lastAttemptErr: String? = null
            // バックグラウンド移行・電波切替時の一時ソケット切断に備え、同一モデルで1回自動再試行
            for (retryIdx in 0..1) {
                var conn: HttpURLConnection? = null
                try {
                    val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 15_000
                        readTimeout = 75_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("Connection", "keep-alive")
                        setRequestProperty("x-goog-api-key", cleanKey)
                    }

                    val genConfig = JSONObject().apply {
                        put("temperature", 0.35)
                        put("responseMimeType", "application/json")
                        if (enableThinking) {
                            // Gemini 4 Hydrogen / Gemini 3.x 系は thinkingLevel + includeThoughts を使用
                            // （旧 thinkingBudget は Gemini 4 Hydrogen では HTTP 400 になるため使用しない）
                            put(
                                "thinkingConfig",
                                JSONObject().apply {
                                    put("thinkingLevel", "MEDIUM")
                                    put("includeThoughts", true)
                                }
                            )
                        }
                    }

                    val payload = JSONObject().apply {
                        put(
                            "contents",
                            JSONArray().put(
                                JSONObject().put(
                                    "parts",
                                    JSONArray().put(JSONObject().put("text", prompt))
                                )
                            )
                        )
                        put("generationConfig", genConfig)
                    }

                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(payload.toString())
                        writer.flush()
                    }

                    val code = conn.responseCode
                    if (code in 200..299) {
                        val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                        val parsed = parseGeminiApiResponse(body, model)
                        if (parsed != null) {
                            return parsed to null
                        }
                        return null to "$model の応答本文が空でした"
                    } else {
                        if (code == 404) saw404 = true
                        val errBody = runCatching {
                            conn.errorStream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }
                        }.getOrNull().orEmpty()
                        val apiMsg = runCatching {
                            (TripPlanSerializer.parseRaw(errBody) as? Map<*, *>)
                                ?.let { it["error"] as? Map<*, *> }
                                ?.let { it["message"] as? String }
                        }.getOrNull().orEmpty().take(120)
                        val err = "HTTP $code ($model)${if (apiMsg.isNotBlank()) ": $apiMsg" else ""}"
                        android.util.Log.w("OfflineTripPlanner", "Gemini API error: $err")
                        // 一時的な 502/503/504 のみ再試行
                        if (code in listOf(502, 503, 504) && retryIdx == 0) {
                            lastAttemptErr = err
                            runCatching { Thread.sleep(computeGeminiRetryDelayMs(retryIdx)) }
                            continue
                        }
                        return null to err
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val err = "${e.javaClass.simpleName} ($model): ${e.message.orEmpty().take(80)}"
                    android.util.Log.w("OfflineTripPlanner", "Gemini API exception (retry=$retryIdx): $err")
                    lastAttemptErr = err
                    if (retryIdx == 0 && isRetryableGeminiException(e) && !Thread.currentThread().isInterrupted) {
                        runCatching { Thread.sleep(computeGeminiRetryDelayMs(retryIdx)) }
                        continue
                    }
                    return null to err
                } finally {
                    conn?.disconnect()
                }
            }
            return null to lastAttemptErr
        }

        val failed404Models = HashSet<String>()
        for ((model, enableThinking) in attempts) {
            if (model in failed404Models) continue
            triedModels.add(model)
            val (resp, err) = executeAttempt(model, enableThinking)
            if (resp != null) return resp to null
            lastError = err
            if (err != null && (err.startsWith("HTTP 401") || err.startsWith("HTTP 403"))) {
                return null to "APIキー認証エラー ($err): 設定画面で Gemini APIキーをご確認ください"
            }
            if (err != null && err.startsWith("HTTP 404")) {
                failed404Models.add(model)
            }
        }

        // 既定モデルがすべて 404 になった場合のみ、APIキーで利用可能なモデル一覧を自動取得して再試行
        if (saw404) {
            val discovered = discoverAvailableGeminiModel(cleanKey, triedModels)
            if (discovered != null) {
                val (resp, err) = executeAttempt(discovered, false)
                if (resp != null) return resp to null
                lastError = err
            }
        }

        return null to (lastError ?: "Gemini API への接続に失敗しました")
    }

    private fun discoverAvailableGeminiModel(cleanKey: String, alreadyTried: Set<String>): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7_000
                readTimeout = 10_000
                setRequestProperty("x-goog-api-key", cleanKey)
            }
            if (conn.responseCode in 200..299) {
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                pickBestModelFromListJson(body, alreadyTried)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

// ============================================================================
// 5. AI対話型 オフライン行程表 画面（Compose UI）
// ============================================================================

@Composable
fun OfflineTripPlannerScreen(
    placeSearcher: PlaceSearcher?,
    poiDb: PoiDatabase?,
    ensureRouteSearcher: () -> RouteSearcher?,
    roadRouter: RoadRouter?,
    railRouter: RailRouter?,
    currentLocation: Pair<Double, Double>?,
    geminiApiKey: String,
    onNavigateLeg: (TripLegPlan) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    val networkState = remember { NetworkStatusHelper.detectConnectionState(context) }
    val isGeminiReady = geminiApiKey.trim().isNotBlank() && networkState != NetworkConnectionState.OFFLINE

    LaunchedEffect(currentLocation, isGeminiReady) {
        TripPlannerSessionManager.ensureInitialized(currentLocation, isGeminiReady)
    }
    DisposableEffect(Unit) {
        TripPlannerSessionManager.onScreenVisibleChanged(context, true)
        onDispose {
            TripPlannerSessionManager.onScreenVisibleChanged(context, false)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) } // 0: AI対話, 1: 履歴, 2: 保存済み
    var savedPlans by remember { mutableStateOf(TripPlanRepository.getSavedPlans(context)) }
    val historyVersion = TripPlannerSessionManager.proposalHistoryVersion
    var proposalHistory by remember(historyVersion) {
        mutableStateOf(TripPlanRepository.getProposalHistory(context))
    }
    var inputText by remember { mutableStateOf("") }

    // 対話履歴・生成状態はプロセス共有マネージャーから購読（画面を閉じても・アプリをバックグラウンドにしても継続）
    val isGenerating = TripPlannerSessionManager.isGenerating
    val liveThinkingSteps = TripPlannerSessionManager.liveThinkingSteps
    val liveThoughtPreview = TripPlannerSessionManager.liveThoughtPreview
    val messages = TripPlannerSessionManager.messages

    val cs = MaterialTheme.colorScheme
    val isDark = (0.299f * cs.background.red + 0.587f * cs.background.green + 0.114f * cs.background.blue) < 0.5f
    val canvasBg = cs.background
    val cardBg = cs.surface
    val borderCol = cs.outlineVariant.copy(alpha = 0.65f)
    val accentPrimary = cs.primary
    val accentText = cs.primary

    fun sendPrompt(rawPrompt: String) {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank() || isGenerating) return
        focusManager.clearFocus()
        inputText = ""
        TripPlannerSessionManager.submitPrompt(
            context = context,
            rawPrompt = trimmed,
            placeSearcher = placeSearcher,
            poiDb = poiDb,
            ensureRouteSearcher = ensureRouteSearcher,
            roadRouter = roadRouter,
            railRouter = railRouter,
            currentLocation = currentLocation,
            geminiApiKey = geminiApiKey
        )
    }

    LaunchedEffect(messages.size, isGenerating, liveThinkingSteps.size) {
        if (selectedTab == 0 && (messages.isNotEmpty() || isGenerating)) {
            val targetIdx = if (isGenerating) messages.size else (messages.lastIndex).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(targetIdx) }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        color = canvasBg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. ヘッダー（コバルト→ティールのブランドグラデーション）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(brandGradient())
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "戻る",
                                tint = Color.White
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Itinerary,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = "おでかけ行程表",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = if (isGeminiReady) "Gemini 連携" else "オフライン",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                        if (selectedTab == 0 && messages.size > 1) {
                            IconButton(
                                onClick = {
                                    TripPlannerSessionManager.resetConversation(
                                        context = context,
                                        currentLocation = currentLocation,
                                        isGeminiReady = isGeminiReady
                                    )
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "会話をリセット",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }

                // タブ切替（ピル型グラスデザイン）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val tabs = listOf(
                        "相談して作成",
                        "履歴 (${proposalHistory.size})",
                        "保存済み (${savedPlans.size})"
                    )
                    tabs.forEachIndexed { idx, label ->
                        val active = selectedTab == idx
                        val pillBg by androidx.compose.animation.animateColorAsState(
                            targetValue = if (active) Color.White else Color.Transparent,
                            animationSpec = androidx.compose.animation.core.tween(160),
                            label = "planner_tab_bg"
                        )
                        val pillFg by androidx.compose.animation.animateColorAsState(
                            targetValue = if (active) Color(0xFF1B4F9C) else Color.White.copy(alpha = 0.9f),
                            animationSpec = androidx.compose.animation.core.tween(160),
                            label = "planner_tab_fg"
                        )
                        Surface(
                            onClick = { selectedTab = idx },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(9.dp),
                            color = pillBg
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = pillFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (selectedTab == 0) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (messages.size <= 1) {
                        item(key = "quick_starters") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = cardBg,
                                border = BorderStroke(0.8.dp, borderCol)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "入力の例",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurfaceVariant
                                    )
                                    val starters = listOf(
                                        "高尾で半日ゆっくり" to "高尾で半日ゆっくり観光とグルメ",
                                        "鎌倉で寺社と食事（17時まで）" to "鎌倉で寺社巡りとグルメ、17時までに帰りたい",
                                        "中央線沿線の鉄道・踏切巡り" to "中央線沿線で乗り鉄と踏切撮影、特急なしで",
                                        "吉祥寺でカフェと公園散歩" to "吉祥寺でカフェと公園をのんびり散歩",
                                        "現在地周辺で3時間散歩" to "現在地周辺で3時間グルメとカフェ散歩"
                                    )
                                    starters.forEach { (label, prompt) ->
                                        Surface(
                                            onClick = { sendPrompt(prompt) },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(10.dp),
                                            color = cs.surfaceVariant.copy(alpha = 0.45f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = cs.onSurface
                                                )
                                                Text(
                                                    text = "›",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = cs.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(messages, key = { it.id }) { msg ->
                        if (msg.isUser) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp),
                                    color = cs.primary,
                                    modifier = Modifier.widthIn(max = 290.dp)
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onPrimary
                                        )
                                        if (msg.timestampLabel.isNotBlank()) {
                                            Text(
                                                text = msg.timestampLabel,
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                                color = cs.onPrimary.copy(alpha = 0.72f),
                                                modifier = Modifier.align(Alignment.End)
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
                                    color = cardBg,
                                    border = BorderStroke(0.8.dp, borderCol)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "行程プランナー",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = accentText
                                                )
                                                val badgeLabel = msg.modelLabel
                                                if (!badgeLabel.isNullOrBlank()) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = if (msg.isCloudGemini) cs.primaryContainer else cs.surfaceVariant
                                                    ) {
                                                        Text(
                                                            text = badgeLabel,
                                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = if (msg.isCloudGemini) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            if (msg.timestampLabel.isNotBlank()) {
                                                Text(
                                                    text = msg.timestampLabel,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                                    color = cs.onSurfaceVariant
                                                )
                                            }
                                        }

                                        if (msg.thinkingSteps.isNotEmpty() || !msg.thoughtSummary.isNullOrBlank()) {
                                            TripThinkingProcessCard(
                                                steps = msg.thinkingSteps,
                                                thoughtSummary = msg.thoughtSummary,
                                                modelLabel = msg.modelLabel,
                                                isLive = false,
                                                defaultExpanded = (msg.id == messages.lastOrNull()?.id)
                                            )
                                        }

                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurface,
                                            lineHeight = 19.sp
                                        )
                                    }
                                }

                                val plan = msg.plan
                                if (plan != null) {
                                    val isAlreadySaved = savedPlans.any { it.id == plan.id }
                                    TripPlanCard(
                                        plan = plan,
                                        isDark = isDark,
                                        cardBg = cardBg,
                                        borderCol = borderCol,
                                        goldAccent = accentPrimary,
                                        goldText = accentText,
                                        isSaved = isAlreadySaved,
                                        onSave = {
                                            savedPlans = TripPlanRepository.savePlan(context, plan)
                                            Toast.makeText(context, "行程表を保存しました", Toast.LENGTH_SHORT).show()
                                        },
                                        onNavigateLeg = onNavigateLeg
                                    )

                                    if (msg.id == messages.lastOrNull()?.id) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            val tweaks = listOf(
                                                "もっとゆっくり" to "もっとゆっくり回りたい",
                                                "ランチをラーメンに" to "ランチはラーメンにして",
                                                "特急なし" to "特急なしで安く行きたい",
                                                "17時までに戻る" to "17時までに帰りたい",
                                                "1箇所追加" to "もう1箇所追加して",
                                                "カフェを追加" to "カフェも追加して"
                                            )
                                            tweaks.forEach { (chipLabel, prompt) ->
                                                Surface(
                                                    onClick = { sendPrompt(prompt) },
                                                    shape = RoundedCornerShape(16.dp),
                                                    color = cardBg,
                                                    border = BorderStroke(0.8.dp, borderCol)
                                                ) {
                                                    Text(
                                                        text = chipLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Medium,
                                                        color = cs.onSurface,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isGenerating) {
                        item(key = "loading_indicator") {
                            Surface(
                                shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
                                color = cardBg,
                                border = BorderStroke(0.8.dp, borderCol)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    TripThinkingProcessCard(
                                        steps = liveThinkingSteps.ifEmpty {
                                            listOf(TripThinkingStep("行程を組み立てています…", "", isDone = false))
                                        },
                                        thoughtSummary = liveThoughtPreview,
                                        modelLabel = if (isGeminiReady) "Gemini 推論中" else "端末エンジン",
                                        isLive = true,
                                        defaultExpanded = true
                                    )
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(2.dp),
                                        color = accentPrimary,
                                        trackColor = cs.surfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "アプリを閉じてもバックグラウンドで継続します",
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = { TripPlannerSessionManager.cancelGeneration(context) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp)
                                        ) {
                                            Text(
                                                text = "中止",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.error,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 下部入力バー
                Surface(
                    color = cs.surface,
                    border = BorderStroke(0.7.dp, borderCol),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            modifier = Modifier.weight(1f),
                            placeholder = {
                                Text(
                                    text = "例: 鎌倉で寺社とカフェ、17時までに戻る",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(22.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { sendPrompt(inputText) }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = accentPrimary,
                                unfocusedBorderColor = borderCol,
                                focusedTextColor = cs.onSurface,
                                unfocusedTextColor = cs.onSurface
                            )
                        )
                        Surface(
                            onClick = { sendPrompt(inputText) },
                            enabled = inputText.isNotBlank() && !isGenerating,
                            shape = CircleShape,
                            color = if (inputText.isNotBlank() && !isGenerating) accentPrimary else cs.surfaceVariant,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "送信",
                                    tint = if (inputText.isNotBlank() && !isGenerating) cs.onPrimary else cs.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            } else if (selectedTab == 1) {
                if (proposalHistory.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "提案履歴はまだありません",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface
                            )
                            Text(
                                text = "相談して作成した行程表は最大${TripPlanRepository.MAX_HISTORY_ENTRIES}件まで自動で履歴に残ります。",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                            Button(onClick = { selectedTab = 0 }) {
                                Text("行程表を作成")
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "history_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "直近の提案履歴（最大${TripPlanRepository.MAX_HISTORY_ENTRIES}件）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant
                                )
                                TextButton(
                                    onClick = {
                                        proposalHistory = TripPlanRepository.clearProposalHistory(context)
                                        Toast.makeText(context, "履歴をすべて削除しました", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("すべて削除", color = Color(0xFFEF4444), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        items(proposalHistory, key = { "hist_${it.id}_${it.createdAtMillis}" }) { entry ->
                            val isAlreadySaved = savedPlans.any { it.id == entry.plan.id }
                            ProposalHistoryItemCard(
                                entry = entry,
                                isDark = isDark,
                                cardBg = cardBg,
                                borderCol = borderCol,
                                goldAccent = accentPrimary,
                                goldText = accentText,
                                isSaved = isAlreadySaved,
                                onNavigateLeg = onNavigateLeg,
                                onSave = {
                                    savedPlans = TripPlanRepository.savePlan(context, entry.plan)
                                    Toast.makeText(context, "行程表を保存しました", Toast.LENGTH_SHORT).show()
                                },
                                onRestoreToChat = {
                                    val timeStr = runCatching {
                                        java.time.Instant.ofEpochMilli(entry.createdAtMillis)
                                            .atZone(java.time.ZoneId.systemDefault())
                                            .format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
                                    }.getOrDefault("")
                                    val restored = buildList {
                                        if (entry.prompt.isNotBlank()) {
                                            add(
                                                TripChatMessage(
                                                    isUser = true,
                                                    text = entry.prompt,
                                                    timestampLabel = timeStr
                                                )
                                            )
                                        }
                                        add(
                                            TripChatMessage(
                                                isUser = false,
                                                text = entry.aiReply.ifBlank { "履歴から「${entry.plan.title}」を復元しました。続けて調整もできます。" },
                                                plan = entry.plan,
                                                isCloudGemini = entry.plan.usedCloudGemini,
                                                timestampLabel = timeStr,
                                                thoughtSummary = entry.thoughtSummary,
                                                modelLabel = entry.modelLabel
                                            )
                                        )
                                    }
                                    TripPlannerSessionManager.restoreMessages(entry.plan.preferences, restored)
                                    selectedTab = 0
                                },
                                onDelete = {
                                    proposalHistory = TripPlanRepository.deleteProposalHistory(context, entry.id)
                                }
                            )
                        }
                    }
                }
            } else {
                if (savedPlans.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "保存された行程表はありません",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface
                            )
                            Text(
                                text = "作成した行程表を保存すると、オフライン時でも見返して各区間を案内できます。",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                            Button(onClick = { selectedTab = 0 }) {
                                Text("行程表を作成")
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(savedPlans, key = { it.id }) { plan ->
                            SavedTripPlanItemCard(
                                plan = plan,
                                isDark = isDark,
                                cardBg = cardBg,
                                borderCol = borderCol,
                                goldAccent = accentPrimary,
                                goldText = accentText,
                                onNavigateLeg = onNavigateLeg,
                                onEditWithAi = {
                                    TripPlannerSessionManager.restoreMessages(
                                        prefs = plan.preferences,
                                        restoredMessages = listOf(
                                            TripChatMessage(
                                                isUser = false,
                                                text = "保存済みの「${plan.title}」を読み込みました。変更したい条件を入力してください。",
                                                plan = plan,
                                                isCloudGemini = plan.usedCloudGemini,
                                                timestampLabel = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                                            )
                                        )
                                    )
                                    selectedTab = 0
                                },
                                onDelete = {
                                    savedPlans = TripPlanRepository.deletePlan(context, plan.id)
                                    Toast.makeText(context, "行程表を削除しました", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TripPlanCard(
    plan: OfflineTripPlan,
    isDark: Boolean,
    cardBg: Color,
    borderCol: Color,
    goldAccent: Color,
    goldText: Color,
    isSaved: Boolean,
    onSave: () -> Unit,
    onNavigateLeg: (TripLegPlan) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.85.dp, borderCol),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${plan.dateLabel} · ${plan.subtitle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = plan.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                }
                Surface(
                    onClick = onSave,
                    enabled = !isSaved,
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSaved) cs.primaryContainer else cs.primary
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isSaved) AppIcons.Bookmark else AppIcons.BookmarkOutline,
                            contentDescription = null,
                            tint = if (isSaved) cs.onPrimaryContainer else cs.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isSaved) "保存済み" else "保存",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSaved) cs.onPrimaryContainer else cs.onPrimary
                        )
                    }
                }
            }

            // メトリクス行
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TripMetricPill(
                    label = "運賃目安",
                    value = if (plan.totalFareYen > 0) "¥${plan.totalFareYen}" else "¥0",
                    isDark = isDark,
                    borderCol = borderCol,
                    modifier = Modifier.weight(1f)
                )
                TripMetricPill(
                    label = "立寄り",
                    value = "${plan.stops.size}箇所",
                    isDark = isDark,
                    borderCol = borderCol,
                    modifier = Modifier.weight(1f)
                )
                TripMetricPill(
                    label = "移動計",
                    value = formatTripDurationJp(plan.totalTransitMinutes + plan.totalWalkMinutes),
                    isDark = isDark,
                    borderCol = borderCol,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = borderCol)

            // 出発地行
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(Color(0xFF38BDF8), CircleShape)
                )
                Text(
                    text = "${plan.startTime} 発",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = plan.originName,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // 各区間＋各スポットのタイムライン
            plan.stops.forEach { stop ->
                stop.legFromPrevious?.let { leg ->
                    TripLegRow(
                        leg = leg,
                        isDark = isDark,
                        borderCol = borderCol,
                        goldText = goldText,
                        onNavigate = { onNavigateLeg(leg) }
                    )
                }
                TripStopRow(
                    stop = stop,
                    isDark = isDark,
                    goldAccent = goldAccent,
                    goldText = goldText
                )
            }

            // 復路（帰宅区間）
            plan.returnLeg?.let { ret ->
                TripLegRow(
                    leg = ret,
                    isDark = isDark,
                    borderCol = borderCol,
                    goldText = goldText,
                    onNavigate = { onNavigateLeg(ret) }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(Color(0xFF22C55E), CircleShape)
                    )
                    Text(
                        text = "${ret.arrivalTime} 着",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${ret.toName}（帰着）",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (plan.aiSummary.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isDark) Color(0xFF1A202D) else Color(0xFFF7F5F0),
                    border = BorderStroke(0.6.dp, borderCol)
                ) {
                    Text(
                        text = plan.aiSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TripMetricPill(
    label: String,
    value: String,
    isDark: Boolean,
    borderCol: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(0.6.dp, borderCol)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TripLegRow(
    leg: TripLegPlan,
    isDark: Boolean,
    borderCol: Color,
    goldText: Color,
    onNavigate: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(34.dp)
                .background(if (leg.travelMode == TravelMode.TRANSIT) cs.primary else borderCol)
        )
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp),
            color = cs.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(0.6.dp, borderCol)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = leg.summaryLine,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append("${leg.departureTime}→${leg.arrivalTime} (${formatTripDurationJp(leg.durationMinutes)})")
                            if (leg.fareYen > 0) append(" · ${leg.fareYen}円")
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = cs.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    onClick = onNavigate,
                    shape = RoundedCornerShape(8.dp),
                    color = cs.primaryContainer
                ) {
                    Text(
                        text = "案内",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TripStopRow(
    stop: TripPlanStop,
    isDark: Boolean,
    goldAccent: Color,
    goldText: Color
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = cs.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(22.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "${stop.order}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimary
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${stop.arrivalTime}〜${stop.departureTime}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary
                )
                Text(
                    text = "滞在${formatTripDurationJp(stop.stayMinutes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant
                )
            }
            Text(
                text = stop.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface
            )
            if (stop.detail.isNotBlank()) {
                Text(
                    text = "${stop.categoryLabel} · ${stop.detail}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (stop.tip.isNotBlank()) {
                Text(
                    text = stop.tip,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = cs.onSurfaceVariant,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun ProposalHistoryItemCard(
    entry: TripProposalHistoryEntry,
    isDark: Boolean,
    cardBg: Color,
    borderCol: Color,
    goldAccent: Color,
    goldText: Color,
    isSaved: Boolean,
    onNavigateLeg: (TripLegPlan) -> Unit,
    onSave: () -> Unit,
    onRestoreToChat: () -> Unit,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember(entry.id) { mutableStateOf(false) }
    val plan = entry.plan
    val askedAtLabel = remember(entry.createdAtMillis) {
        runCatching {
            java.time.Instant.ofEpochMilli(entry.createdAtMillis)
                .atZone(java.time.ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M/d HH:mm"))
        }.getOrDefault("")
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.85.dp, borderCol),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (askedAtLabel.isNotBlank()) {
                            Text(
                                text = askedAtLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = cs.onSurfaceVariant
                            )
                        }
                        if (!entry.modelLabel.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (plan.usedCloudGemini) cs.primaryContainer else cs.surfaceVariant
                            ) {
                                Text(
                                    text = entry.modelLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (plan.usedCloudGemini) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                )
                            }
                        }
                    }
                    if (entry.prompt.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = cs.surfaceVariant.copy(alpha = 0.50f)
                        ) {
                            Text(
                                text = "「${entry.prompt}」",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurface,
                                maxLines = if (expanded) 4 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Text(
                        text = plan.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                    Text(
                        text = "${plan.dateLabel} · ${plan.stops.size}箇所 · 移動計 ${formatTripDurationJp(plan.totalTransitMinutes + plan.totalWalkMinutes)} · 運賃目安 ${if (plan.totalFareYen > 0) "¥${plan.totalFareYen}" else "¥0"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "閉じる" else "展開",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            if (expanded) {
                HorizontalDivider(color = borderCol)
                plan.stops.forEach { stop ->
                    stop.legFromPrevious?.let { leg ->
                        TripLegRow(
                            leg = leg,
                            isDark = isDark,
                            borderCol = borderCol,
                            goldText = goldText,
                            onNavigate = { onNavigateLeg(leg) }
                        )
                    }
                    TripStopRow(
                        stop = stop,
                        isDark = isDark,
                        goldAccent = goldAccent,
                        goldText = goldText
                    )
                }
                plan.returnLeg?.let { ret ->
                    TripLegRow(
                        leg = ret,
                        isDark = isDark,
                        borderCol = borderCol,
                        goldText = goldText,
                        onNavigate = { onNavigateLeg(ret) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRestoreToChat) {
                            Text("会話で開く", fontWeight = FontWeight.SemiBold)
                        }
                        Surface(
                            onClick = onSave,
                            enabled = !isSaved,
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSaved) cs.primaryContainer else cs.primary
                        ) {
                            Text(
                                text = if (isSaved) "保存済み" else "保存",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSaved) cs.onPrimaryContainer else cs.onPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }
                    }
                    TextButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "削除",
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("削除", color = Color(0xFFEF4444))
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedTripPlanItemCard(
    plan: OfflineTripPlan,
    isDark: Boolean,
    cardBg: Color,
    borderCol: Color,
    goldAccent: Color,
    goldText: Color,
    onNavigateLeg: (TripLegPlan) -> Unit,
    onEditWithAi: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.9.dp, borderCol),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${plan.dateLabel} · ${plan.subtitle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = goldText,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = plan.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${plan.stops.size}箇所 · 移動計 ${formatTripDurationJp(plan.totalTransitMinutes + plan.totalWalkMinutes)} · 運賃目安 ${if (plan.totalFareYen > 0) "¥${plan.totalFareYen}" else "¥0"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "閉じる" else "展開",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (expanded) {
                HorizontalDivider(color = borderCol)
                plan.stops.forEach { stop ->
                    stop.legFromPrevious?.let { leg ->
                        TripLegRow(
                            leg = leg,
                            isDark = isDark,
                            borderCol = borderCol,
                            goldText = goldText,
                            onNavigate = { onNavigateLeg(leg) }
                        )
                    }
                    TripStopRow(
                        stop = stop,
                        isDark = isDark,
                        goldAccent = goldAccent,
                        goldText = goldText
                    )
                }
                plan.returnLeg?.let { ret ->
                    TripLegRow(
                        leg = ret,
                        isDark = isDark,
                        borderCol = borderCol,
                        goldText = goldText,
                        onNavigate = { onNavigateLeg(ret) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onEditWithAi) {
                        Text("再調整", fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "削除",
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("削除", color = Color(0xFFEF4444))
                    }
                }
            }
        }
    }
}

/**
 * 行程生成時の思考プロセス（ステップ進捗＋Gemini推論内容）をライブ／折りたたみ表示するカード。
 */
@Composable
private fun TripThinkingProcessCard(
    steps: List<TripThinkingStep>,
    thoughtSummary: String?,
    modelLabel: String?,
    isLive: Boolean,
    defaultExpanded: Boolean
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember(isLive, defaultExpanded) { mutableStateOf(isLive || defaultExpanded) }
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "thinking_chevron"
    )
    val hasError = steps.any { it.isError }
    val headerBg = if (hasError) {
        Color(0xFFDC2626).copy(alpha = 0.08f)
    } else {
        cs.surfaceVariant.copy(alpha = 0.55f)
    }
    val headerBorder = if (hasError) {
        Color(0xFFDC2626).copy(alpha = 0.28f)
    } else {
        cs.outlineVariant.copy(alpha = 0.6f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = headerBg,
        border = BorderStroke(0.75.dp, headerBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isLive) { expanded = !expanded }
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isLive) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = cs.primary
                    )
                } else {
                    Icon(
                        imageVector = AppIcons.Compass,
                        contentDescription = null,
                        tint = if (hasError) Color(0xFFDC2626) else cs.primary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = if (isLive) "思考プロセス（推論中…）" else "思考プロセス",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hasError) Color(0xFFDC2626) else cs.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (!modelLabel.isNullOrBlank()) {
                    Text(
                        text = modelLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = cs.onSurfaceVariant
                    )
                }
                if (!isLive) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (expanded) "閉じる" else "開く",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(chevronRot)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(180, easing = FastOutSlowInEasing)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(150, easing = FastOutSlowInEasing)) + fadeOut(tween(120))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 11.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f), thickness = 0.6.dp)
                    steps.forEach { step ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 3.dp)
                                    .size(14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!step.isDone) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.6.dp,
                                        color = cs.primary
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .background(
                                                color = if (step.isError) Color(0xFFDC2626) else cs.primary,
                                                shape = CircleShape
                                            )
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = step.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (step.isError) Color(0xFFDC2626) else cs.onSurface
                                )
                                if (step.detail.isNotBlank()) {
                                    Text(
                                        text = step.detail,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                        color = cs.onSurfaceVariant,
                                        lineHeight = 15.sp
                                    )
                                }
                            }
                        }
                    }

                    if (!thoughtSummary.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(cs.surface.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .height(32.dp)
                                    .background(cs.primary.copy(alpha = 0.7f), RoundedCornerShape(2.dp))
                            )
                            Text(
                                text = thoughtSummary.trim(),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                color = cs.onSurfaceVariant,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
