package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// ============================================================================
// 1. 通信状態（完全オフライン / 低速・従量制通信 / 高速通信）のリアルタイム検知
// ============================================================================

enum class NetworkConnectionState(val label: String, val badgeEmoji: String) {
    OFFLINE("オフライン", ""),
    SLOW_OR_METERED("低速通信", ""),
    ONLINE_FAST("オンライン", "")
}

object NetworkStatusHelper {

    fun detectConnectionState(context: Context): NetworkConnectionState {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkConnectionState.OFFLINE
            val activeNet = cm.activeNetwork ?: return NetworkConnectionState.OFFLINE
            val caps = cm.getNetworkCapabilities(activeNet) ?: return NetworkConnectionState.OFFLINE

            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (!hasInternet) return NetworkConnectionState.OFFLINE

            // 帯域幅推定 (kbps) または 従量制・データセーバー状態を確認
            val downKbps = caps.linkDownstreamBandwidthKbps
            val isNotMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isRestrictedBg = cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED

            when {
                downKbps in 1..1500 || isRestrictedBg -> NetworkConnectionState.SLOW_OR_METERED
                !isNotMetered && downKbps in 1..4000 -> NetworkConnectionState.SLOW_OR_METERED
                else -> NetworkConnectionState.ONLINE_FAST
            }
        } catch (_: Exception) {
            NetworkConnectionState.OFFLINE
        }
    }

    fun isOffline(context: Context): Boolean =
        detectConnectionState(context) == NetworkConnectionState.OFFLINE

    fun isOfflineOrSlow(context: Context): Boolean {
        val state = detectConnectionState(context)
        return state == NetworkConnectionState.OFFLINE || state == NetworkConnectionState.SLOW_OR_METERED
    }
}

// ============================================================================
// 2. オフライン逆ジオコーディング & 周辺施設・最寄り駅探索 (What's Here / Around Me)
// ============================================================================

data class OfflineReverseGeocodeInfo(
    val primaryTitle: String,
    val areaSubtitle: String,
    val compassSummary: String,
    val nearbyPlaces: List<PlaceSearchResult>,
    val nearestStation: StationEntry?,
    val nearestStationDistanceMeters: Int?
)

object OfflineReverseGeocoder {

    /**
     * 2点間の方位角から8方位（「北東」「南西」など）の日本語表記を返す
     */
    fun compassDirection8(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): String {
        val dLon = Math.toRadians(toLon - fromLon)
        val lat1 = Math.toRadians(fromLat)
        val lat2 = Math.toRadians(toLat)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        val dirs = arrayOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
        val idx = (((deg + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)
        return dirs[idx]
    }

    /**
     * 任意の座標 (lat, lon) から、オフラインの `pois.db` と `timetable.db` のみを使って
     * 「その場所の地名・最寄りランドマーク」「最寄り駅からの距離と方角」「周辺スポット一覧」を即座に特定する。
     */
    fun describeLocationOffline(
        lat: Double,
        lon: Double,
        poiDb: PoiDatabase?,
        searcher: RouteSearcher?,
        radiusMeters: Double = 900.0,
        maxNearbyCount: Int = 12
    ): OfflineReverseGeocodeInfo {
        val nearestSt = searcher?.nearestStation(lat, lon)
        val stDist = nearestSt?.let { calcDistanceMeters(lat, lon, it.lat, it.lon) }

        val rawLandmarks = poiDb?.findNearestLandmarksForBranchName(lat, lon, radiusMeters) ?: emptyList()

        // 地名ノード (area_place_*) と 一般施設・店舗に分離
        val areaNode = rawLandmarks.firstOrNull { it.id.startsWith("area_place_") }
        val nonAreaPois = rawLandmarks.filter { !it.id.startsWith("area_place_") }
        val closestPoi = nonAreaPois.firstOrNull()
        val closestPoiDist = closestPoi?.let { calcDistanceMeters(lat, lon, it.lat, it.lon) }

        // 地域・自治体名 (detail 列や areaNode から抽出)
        val inferredAreaName = areaNode?.let {
            if (it.detail.isNotBlank()) "${it.detail} ${it.name}" else it.name
        } ?: closestPoi?.detail?.takeIf { it.isNotBlank() }
            ?: nearestSt?.let { "${it.name}駅周辺" }
            ?: "指定地点"

        // タイトル生成: 35m以内に具体的な施設があれば「〇〇 付近」、そうでなければ地名や最寄り駅からの相対位置
        val primaryTitle = when {
            closestPoi != null && closestPoiDist != null && closestPoiDist <= 40 -> {
                "${closestPoi.name} 付近"
            }
            areaNode != null -> {
                "${areaNode.name} 付近"
            }
            nearestSt != null && stDist != null && stDist <= 1200 -> {
                val dir = compassDirection8(nearestSt.lat, nearestSt.lon, lat, lon)
                "${nearestSt.name}駅の${dir} 約${stDist}m"
            }
            closestPoi != null && closestPoiDist != null && closestPoiDist <= 300 -> {
                "${closestPoi.name} 周辺 (${inferredAreaName})"
            }
            else -> inferredAreaName
        }

        val compassSummary = if (nearestSt != null && stDist != null) {
            val dirFromStation = compassDirection8(nearestSt.lat, nearestSt.lon, lat, lon)
            val walkMin = walkDurationMinutes(stDist)
            "最寄り駅: ${nearestSt.name}駅（${dirFromStation} 約${stDist}m・徒歩${walkMin}分）"
        } else {
            String.format("%.5f, %.5f", lat, lon)
        }

        val nearbyResults = nonAreaPois.take(maxNearbyCount).map { item ->
            val d = calcDistanceMeters(lat, lon, item.lat, item.lon)
            val wMin = walkDurationMinutes(d)
            PlaceSearchResult(
                place = item,
                distanceMeters = d,
                durationMinutes = wMin,
                distanceText = formatDistance(d),
                durationText = formatDuration(wMin)
            )
        }

        return OfflineReverseGeocodeInfo(
            primaryTitle = primaryTitle,
            areaSubtitle = inferredAreaName,
            compassSummary = compassSummary,
            nearbyPlaces = nearbyResults,
            nearestStation = nearestSt,
            nearestStationDistanceMeters = stDist
        )
    }

    /**
     * 現在地または指定地点の周辺にある特定業種（コンビニ・病院・薬局・スーパー・カフェ・公園・駅など）をオフラインで一括検索
     */
    fun searchAroundPoint(
        lat: Double,
        lon: Double,
        kindKeyword: String,
        poiDb: PoiDatabase?,
        timetableDb: SQLiteDatabase?,
        radiusMeters: Double = 2500.0,
        limit: Int = 30
    ): List<PlaceSearchResult> {
        val results = ArrayList<PlaceSearchResult>()

        if (kindKeyword == "station" || kindKeyword == "駅" || kindKeyword == "バス停") {
            if (timetableDb != null) {
                val targetKind = if (kindKeyword == "バス停") "bus" else "rail"
                val dLat = radiusMeters / 111320.0
                val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.2)
                val dLon = radiusMeters / (111320.0 * cosLat)
                runCatching {
                    timetableDb.rawQuery(
                        """
                        SELECT MIN(station_id), MIN(name), MIN(COALESCE(kana, '')), AVG(lat), AVG(lon)
                        FROM stations
                        WHERE lat BETWEEN ? AND ?
                          AND lon BETWEEN ? AND ?
                          AND kind = ?
                        GROUP BY COALESCE(grp, station_id)
                        """.trimIndent(),
                        arrayOf(
                            (lat - dLat).toString(),
                            (lat + dLat).toString(),
                            (lon - dLon).toString(),
                            (lon + dLon).toString(),
                            targetKind
                        )
                    ).use { c ->
                        while (c.moveToNext()) {
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: continue
                            val kana = c.getString(2) ?: ""
                            val sLat = c.getDouble(3)
                            val sLon = c.getDouble(4)
                            val dist = calcDistanceMeters(lat, lon, sLat, sLon)
                            if (dist <= radiusMeters) {
                                val cat = if (targetKind == "bus") PlaceCategory.BUS_STOP else PlaceCategory.STATION
                                val wMin = walkDurationMinutes(dist)
                                val dir = compassDirection8(lat, lon, sLat, sLon)
                                val detail = if (targetKind == "bus") "バス停留所 ($dir)" else "鉄道駅 ($dir)"
                                results.add(
                                    PlaceSearchResult(
                                        place = PlaceItem(id, name, kana, sLat, sLon, cat, detail),
                                        distanceMeters = dist,
                                        durationMinutes = wMin,
                                        distanceText = formatDistance(dist),
                                        durationText = formatDuration(wMin)
                                    )
                                )
                            }
                        }
                    }
                }
            }
            return results.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }.take(limit)
        }

        val kindFilter = PoiDatabase.resolveKindFilter(kindKeyword)
        val rawItems = if (kindFilter != null) {
            poiDb?.searchPoisNearWithTarget(
                centerLat = lat,
                centerLon = lon,
                radiusMeters = radiusMeters,
                targetPatterns = emptyList(),
                kindFilter = kindFilter,
                categoryFilter = null,
                limit = limit
            ) ?: emptyList()
        } else {
            poiDb?.searchPois(
                query = kindKeyword,
                categoryFilter = null,
                limit = limit,
                currentLat = lat,
                currentLon = lon
            ) ?: emptyList()
        }

        for (raw in rawItems) {
            val enriched = SmartAiPlaceSearchEngine.ensureSpecificBranchName(raw, null, poiDb, PRESET_PLACES)
            val dist = calcDistanceMeters(lat, lon, enriched.lat, enriched.lon)
            val wMin = walkDurationMinutes(dist)
            val dir = compassDirection8(lat, lon, enriched.lat, enriched.lon)
            val detailWithDir = if (enriched.detail.isNotBlank()) "${enriched.detail} ($dir)" else "${enriched.category.label} ($dir)"
            results.add(
                PlaceSearchResult(
                    place = enriched.copy(detail = detailWithDir),
                    distanceMeters = dist,
                    durationMinutes = wMin,
                    distanceText = formatDistance(dist),
                    durationText = formatDuration(wMin)
                )
            )
        }
        return results.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }.take(limit)
    }
}

// ============================================================================
// 3. オフライン経路保存・ブックマーク & 最近検索した履歴のリポジトリ
// ============================================================================

data class SavedOfflineItinerary(
    val id: String,
    val title: String,
    val originName: String,
    val destName: String,
    val savedAtText: String,
    val itinerary: Itinerary
)

object OfflineRouteBookmarkRepository {
    private const val PREF_NAME = "offline_saved_routes_v1"
    private const val KEY_SAVED_ROUTES = "saved_itineraries_json"
    private const val KEY_RECENT_PLACES = "recent_places_json"
    private const val MAX_SAVED_ROUTES = 20
    private const val MAX_RECENT_PLACES = 25

    // --- 最近の場所検索履歴 ---

    fun getRecentPlaces(context: Context): List<PlaceItem> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_RECENT_PLACES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<PlaceItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val catName = o.optString("category", PlaceCategory.FACILITY.name)
                val cat = runCatching { PlaceCategory.valueOf(catName) }.getOrDefault(PlaceCategory.FACILITY)
                list.add(
                    PlaceItem(
                        id = o.optString("id", "recent_$i"),
                        name = o.optString("name", ""),
                        kana = o.optString("kana", ""),
                        lat = o.optDouble("lat", 0.0),
                        lon = o.optDouble("lon", 0.0),
                        category = cat,
                        detail = o.optString("detail", "")
                    )
                )
            }
            list.filter { it.name.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordRecentPlace(context: Context, place: PlaceItem) {
        if (place.name.isBlank()) return
        val current = getRecentPlaces(context).toMutableList()
        current.removeAll { it.id == place.id || (it.name == place.name && calcDistanceMeters(it.lat, it.lon, place.lat, place.lon) < 50) }
        current.add(0, place)
        saveRecentPlacesList(context, current.take(MAX_RECENT_PLACES))
    }

    fun clearRecentPlaces(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_RECENT_PLACES)
            .apply()
    }

    private fun saveRecentPlacesList(context: Context, list: List<PlaceItem>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("kana", p.kana)
                    put("lat", p.lat)
                    put("lon", p.lon)
                    put("category", p.category.name)
                    put("detail", p.detail)
                }
            )
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_PLACES, arr.toString())
            .apply()
    }

    // --- オフライン経路ブックマーク ---

    fun getSavedItineraries(context: Context): List<SavedOfflineItinerary> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_SAVED_ROUTES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<SavedOfflineItinerary>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                deserializeSavedItinerary(obj)?.let { list.add(it) }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isItinerarySaved(context: Context, originName: String, destName: String, itin: Itinerary): Boolean {
        val key = buildBookmarkSignature(originName, destName, itin)
        return getSavedItineraries(context).any { it.id == key }
    }

    /**
     * 経路をオフライン保存（すでに同じ経路が保存されていれば解除）し、保存後の状態（true=保存済, false=解除）を返す
     */
    fun toggleSaveItinerary(
        context: Context,
        originName: String,
        destName: String,
        itin: Itinerary
    ): Boolean {
        val key = buildBookmarkSignature(originName, destName, itin)
        val current = getSavedItineraries(context).toMutableList()
        val existingIdx = current.indexOfFirst { it.id == key }
        return if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            persistItineraries(context, current)
            false
        } else {
            val now = LocalDateTime.now()
            val savedAt = "${now.monthValue}/${now.dayOfMonth} %02d:%02d".format(now.hour, now.minute)
            val durMin = Duration.between(itin.departure, itin.arrival).toMinutes()
            val title = "$originName ➔ $destName (${hm(itin.departure)}発・約${durMin}分)"
            val entry = SavedOfflineItinerary(
                id = key,
                title = title,
                originName = originName,
                destName = destName,
                savedAtText = savedAt,
                itinerary = itin
            )
            current.add(0, entry)
            persistItineraries(context, current.take(MAX_SAVED_ROUTES))
            true
        }
    }

    fun removeSavedItinerary(context: Context, id: String) {
        val current = getSavedItineraries(context).toMutableList()
        current.removeAll { it.id == id }
        persistItineraries(context, current)
    }

    internal fun buildBookmarkSignature(originName: String, destName: String, itin: Itinerary): String {
        return "${originName}|${destName}|${itin.departure}|${itin.arrival}|${itin.routeKey}"
    }

    private fun persistItineraries(context: Context, list: List<SavedOfflineItinerary>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(serializeSavedItinerary(item))
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SAVED_ROUTES, arr.toString())
            .apply()
    }

    internal fun serializeSavedItinerary(item: SavedOfflineItinerary): JSONObject {
        val itin = item.itinerary
        val legsArr = JSONArray()
        for (leg in itin.legs) {
            val pathArr = JSONArray()
            // 保存容量を抑えるためパス座標は最大120点に間引いて保存
            val step = (leg.path.size / 120).coerceAtLeast(1)
            for (idx in leg.path.indices step step) {
                val pt = leg.path[idx]
                pathArr.put(JSONArray().put(pt.first).put(pt.second))
            }
            if (leg.path.isNotEmpty() && (leg.path.lastIndex % step != 0)) {
                val lastPt = leg.path.last()
                pathArr.put(JSONArray().put(lastPt.first).put(lastPt.second))
            }

            val stopCoordsArr = JSONArray()
            for (sc in leg.stopCoords) {
                stopCoordsArr.put(JSONArray().put(sc.first).put(sc.second))
            }

            legsArr.put(
                JSONObject().apply {
                    put("isWalk", leg.isWalk)
                    put("fromName", leg.fromName)
                    put("toName", leg.toName)
                    put("depTime", leg.depTime?.toString() ?: "")
                    put("arrTime", leg.arrTime?.toString() ?: "")
                    put("walkMinutes", leg.walkMinutes)
                    put("walkMeters", leg.walkMeters)
                    put("operatorLabel", leg.operatorLabel)
                    put("lineName", leg.lineName)
                    put("lineColor", leg.lineColor)
                    put("headsign", leg.headsign)
                    put("platform", leg.platform)
                    put("arrivalPlatform", leg.arrivalPlatform)
                    if (leg.fare != null) put("fare", leg.fare)
                    put("trainType", leg.trainType)
                    put("fareNote", leg.fareNote ?: "")
                    put("tripNo", leg.tripNo)
                    put("intermediateStops", JSONArray(leg.intermediateStops))
                    put("stopKanas", JSONArray(leg.stopKanas))
                    put("stopArrMinutes", JSONArray(leg.stopArrMinutes))
                    put("stopCoords", stopCoordsArr)
                    put("path", pathArr)
                }
            )
        }

        return JSONObject().apply {
            put("id", item.id)
            put("title", item.title)
            put("originName", item.originName)
            put("destName", item.destName)
            put("savedAtText", item.savedAtText)
            put("departure", itin.departure.toString())
            put("arrival", itin.arrival.toString())
            put("transfers", itin.transfers)
            if (itin.fare != null) put("fare", itin.fare)
            put("knownFare", itin.knownFare)
            put("routeKey", itin.routeKey)
            put("isDestStation", itin.isDestStation)
            put("isNextDayFirstTrain", itin.isNextDayFirstTrain)
            put("legs", legsArr)
        }
    }

    internal fun deserializeSavedItinerary(obj: JSONObject): SavedOfflineItinerary? {
        return try {
            val dep = LocalDateTime.parse(obj.getString("departure"))
            val arr = LocalDateTime.parse(obj.getString("arrival"))
            val legsArr = obj.getJSONArray("legs")
            val legs = ArrayList<RouteLeg>(legsArr.length())
            for (i in 0 until legsArr.length()) {
                val lo = legsArr.getJSONObject(i)
                val pathArr = lo.optJSONArray("path")
                val path = ArrayList<Pair<Double, Double>>()
                if (pathArr != null) {
                    for (j in 0 until pathArr.length()) {
                        val pa = pathArr.getJSONArray(j)
                        path.add(Pair(pa.getDouble(0), pa.getDouble(1)))
                    }
                }
                val scArr = lo.optJSONArray("stopCoords")
                val stopCoords = ArrayList<Pair<Double, Double>>()
                if (scArr != null) {
                    for (j in 0 until scArr.length()) {
                        val sa = scArr.getJSONArray(j)
                        stopCoords.add(Pair(sa.getDouble(0), sa.getDouble(1)))
                    }
                }
                val interStops = ArrayList<String>()
                lo.optJSONArray("intermediateStops")?.let { ia ->
                    for (j in 0 until ia.length()) interStops.add(ia.getString(j))
                }
                val kanas = ArrayList<String>()
                lo.optJSONArray("stopKanas")?.let { ka ->
                    for (j in 0 until ka.length()) kanas.add(ka.getString(j))
                }
                val arrMins = ArrayList<Int>()
                lo.optJSONArray("stopArrMinutes")?.let { ma ->
                    for (j in 0 until ma.length()) arrMins.add(ma.getInt(j))
                }

                val depStr = lo.optString("depTime", "")
                val arrStr = lo.optString("arrTime", "")
                legs.add(
                    RouteLeg(
                        isWalk = lo.getBoolean("isWalk"),
                        fromName = lo.getString("fromName"),
                        toName = lo.getString("toName"),
                        depTime = depStr.takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it) },
                        arrTime = arrStr.takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it) },
                        walkMinutes = lo.optInt("walkMinutes", 0),
                        walkMeters = lo.optInt("walkMeters", 0),
                        operatorLabel = lo.optString("operatorLabel", ""),
                        lineName = lo.optString("lineName", ""),
                        lineColor = lo.optLong("lineColor", 0L),
                        headsign = lo.optString("headsign", ""),
                        platform = lo.optString("platform", ""),
                        arrivalPlatform = lo.optString("arrivalPlatform", ""),
                        fare = if (lo.has("fare")) lo.getInt("fare") else null,
                        path = path,
                        trainType = lo.optString("trainType", ""),
                        fareNote = lo.optString("fareNote", "").takeIf { it.isNotBlank() },
                        intermediateStops = interStops,
                        stopCoords = stopCoords,
                        stopKanas = kanas,
                        stopArrMinutes = arrMins,
                        tripNo = lo.optLong("tripNo", 0L)
                    )
                )
            }
            val itin = Itinerary(
                legs = legs,
                departure = dep,
                arrival = arr,
                transfers = obj.optInt("transfers", 0),
                fare = if (obj.has("fare")) obj.getInt("fare") else null,
                knownFare = obj.optInt("knownFare", 0),
                routeKey = obj.optString("routeKey", "saved_route"),
                isDestStation = obj.optBoolean("isDestStation", false),
                isNextDayFirstTrain = obj.optBoolean("isNextDayFirstTrain", false)
            )
            SavedOfflineItinerary(
                id = obj.getString("id"),
                title = obj.getString("title"),
                originName = obj.getString("originName"),
                destName = obj.getString("destName"),
                savedAtText = obj.optString("savedAtText", ""),
                itinerary = itin
            )
        } catch (_: Exception) {
            null
        }
    }
}
