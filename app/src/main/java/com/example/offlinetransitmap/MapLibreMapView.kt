package com.example.offlinetransitmap

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.PointF
import android.graphics.RectF
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import java.time.LocalDateTime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import org.json.JSONObject

// 起動時に現在地へ寄る倍率(大きいほど拡大)
private const val START_ZOOM = 13.0
private const val BUS_MIN_ZOOM = 13.0
private const val RAIL_MIN_ZOOM = 11.0

private val RAIL_NAME_EXPR = """["coalesce", ["get", "name"], ""]"""
private val RAIL_FULL_NAME_EXPR = """["concat", ["coalesce", ["get", "name"], ""], " ", ["coalesce", ["get", "name:ja"], ""], " ", ["coalesce", ["get", "name2"], ""]]"""
private val RAIL_REF_EXPR = """["coalesce", ["get", "ref"], ""]"""
private val RAIL_KIND_EXPR = """["coalesce", ["get", "kind"], ["get", "pmap:kind"], ""]"""
private val RAIL_KIND_DETAIL_EXPR = """["coalesce", ["get", "kind_detail"], ["get", "pmap:kind_detail"], ""]"""
private val RAIL_SERVICE_EXPR = """["coalesce", ["get", "service"], ""]"""
private val RAIL_TUNNEL_OPACITY_EXPR = """["case", ["any", ["==", ["get", "is_tunnel"], true], ["<", ["coalesce", ["get", "layer"], 0], 0]], 0.65, 1.0]"""

private val IS_RAIL_EXPR = """["all", ["==", ["geometry-type"], "LineString"], ["==", $RAIL_KIND_EXPR, "rail"], ["!", ["match", $RAIL_KIND_DETAIL_EXPR, ["subway_entrance", "halt", "platform", "station"], true, false]]]"""
private val IS_RAIL_YARD_EXPR = """["any", ["match", $RAIL_SERVICE_EXPR, ["siding", "sidingc", "yard", "crossover", "spur"], true, false], ["match", $RAIL_KIND_DETAIL_EXPR, ["yard", "traverser", "turntable", "disused", "abandoned", "construction", "miniature", "preserved"], true, false]]"""
private val IS_SUBWAY_EXPR = """["==", $RAIL_KIND_DETAIL_EXPR, "subway"]"""
private val IS_SHINKANSEN_EXPR = """["any", ["in", "新幹線", $RAIL_FULL_NAME_EXPR], ["in", "Shinkansen", $RAIL_FULL_NAME_EXPR]]"""

private val PRIVATE_RAIL_KEYWORDS = listOf(
    "東武", "西武", "京王", "小田急", "東急", "京急", "京浜急行", "京成", "相鉄", "相模鉄道",
    "東京メトロ", "都営", "地下鉄", "モノレール", "ゆりかもめ", "りんかい", "つくば", "北総",
    "新京成", "東葉", "埼玉高速", "埼玉新都市", "ニューシャトル", "江ノ電", "箱根登山", "富士急",
    "秩父", "関東鉄道", "鹿島臨海", "神奈川臨海", "真岡", "ひたちなか", "流鉄", "小湊", "いすみ",
    "銚子", "芝山", "山万", "ユーカリが丘", "みなとみらい", "横浜高速", "伊豆", "岳南", "大井川",
    "天竜", "遠州", "名鉄", "近鉄", "南海", "阪急", "阪神", "京阪", "西鉄", "アルピコ", "長野電鉄",
    "しなの鉄道", "えちごトキめき", "あいの風", "IRいしかわ", "リニア",
    "市営", "電鉄", "軌道", "ライトレール", "ライナー", "都電", "野岩", "わたらせ", "上信",
    "上毛", "シーサイド", "ディズニー", "多摩都市", "千葉都市", "舞浜",
    "Keio", "Odakyu", "Tokyu", "Seibu", "Tobu", "Keikyu", "Keihin Kyuuko", "Keisei", "Sotetsu", "Metro", "Subway", "Toei"
)

private val JR_RAIL_KEYWORDS = listOf(
    "JR", "ＪＲ", "山手線", "山手貨物", "中央本線", "中央線", "中央緩行", "中央・総武",
    "京浜東北", "東海道本線", "東海道線", "東海道貨物", "横須賀線", "総武本線", "総武線",
    "総武緩行", "総武快速", "東北本線", "東北線", "宇都宮線", "高崎線", "常磐線",
    "常磐快速", "常磐緩行", "埼京線", "赤羽線", "川越線", "湘南新宿", "上野東京",
    "南武線", "横浜線", "青梅線", "青梅短絡線", "五日市線", "八高線", "武蔵野線", "京葉線", "相模線",
    "鶴見線", "根岸線", "伊東線", "成田線", "成田エクスプレス", "内房線", "外房線",
    "東金線", "久留里線", "鹿島線", "水戸線", "水郡線", "両毛線", "日光線", "烏山線",
    "吾妻線", "上越線", "信越本線", "篠ノ井線", "大糸線", "飯田線", "身延線", "御殿場線",
    "小海線", "関西本線", "大阪環状線", "阪和線", "山陽本線", "山陰本線", "北陸本線",
    "函館本線", "千歳線", "鹿児島本線", "日豊本線", "長崎本線", "予讃線", "土讃線",
    "奥羽本線", "羽越本線", "仙山線", "仙石線", "磐越", "越中島支線", "新金貨物", "品鶴線",
    "高島線", "大崎支線", "北小金支線", "尻手短絡線", "馬橋支線",
    "Yamanote", "Chuo", "Sobu", "Keihin-Tohoku", "Tokaido", "Yokosuka", "Joban", "Saikyo", "Nambu", "Yokohama Line", "Musashino", "Keiyo"
)

private val IS_PRIVATE_RAIL_GUARD_EXPR = buildString {
    append("""["any", ["match", $RAIL_KIND_DETAIL_EXPR, ["subway", "monorail", "tram", "light_rail", "funicular"], true, false]""")
    for (kw in PRIVATE_RAIL_KEYWORDS) {
        append(""", ["in", "$kw", $RAIL_FULL_NAME_EXPR]""")
    }
    append("]")
}

private val IS_JR_RAIL_EXPR = buildString {
    append("""["all", ["!", $IS_SHINKANSEN_EXPR], ["!", $IS_PRIVATE_RAIL_GUARD_EXPR], ["any", """)
    append("""["match", $RAIL_REF_EXPR, ["JY", "JC", "JB", "JK", "JA", "JE", "JJ", "JL", "JM", "JN", "JH", "JT", "JU", "JO", "JS", "JI", "CA", "CB", "CC", "CD", "CE", "CF", "CG", "CI", "CJ", "9", "10", "11", "17"], true, false]""")
    for (kw in JR_RAIL_KEYWORDS) {
        append(""", ["in", "$kw", $RAIL_FULL_NAME_EXPR]""")
    }
    append("]]")
}

private val PROTOMAPS_BACKGROUND_LAYERS = listOf(
    // Google Maps 準拠のクリーンな土地利用レイヤー（商業・工業・空港・公園・森林・病院・学校）
    """{"id": "landuse-urban", "type": "fill", "source": "protomaps", "source-layer": "landuse", "filter": ["all", ["==", "${'$'}type", "Polygon"], ["any", ["in", "kind", "commercial", "retail", "industrial", "aerodrome"], ["in", "pmap:kind", "commercial", "retail", "industrial", "aerodrome"]]], "paint": {"fill-color": "#eef0f2"}}""",
    """{"id": "landuse-green", "type": "fill", "source": "protomaps", "source-layer": "landuse", "filter": ["all", ["==", "${'$'}type", "Polygon"], ["any", ["in", "kind", "park", "garden", "nature_reserve", "forest", "golf_course", "recreation_ground", "cemetery", "grass", "wood", "playground", "pitch", "village_green", "meadow"], ["in", "pmap:kind", "park", "garden", "nature_reserve", "forest", "golf_course", "recreation_ground", "cemetery", "grass", "wood", "playground", "pitch", "village_green", "meadow"]]], "paint": {"fill-color": "#c3ecc0"}}""",
    """{"id": "landuse-hospital", "type": "fill", "source": "protomaps", "source-layer": "landuse", "filter": ["all", ["==", "${'$'}type", "Polygon"], ["any", ["in", "kind", "hospital"], ["in", "pmap:kind", "hospital"]]], "paint": {"fill-color": "#fce8e6"}}""",
    """{"id": "landuse-school", "type": "fill", "source": "protomaps", "source-layer": "landuse", "filter": ["all", ["==", "${'$'}type", "Polygon"], ["any", ["in", "kind", "school", "university", "college"], ["in", "pmap:kind", "school", "university", "college"]]], "paint": {"fill-color": "#f1ede2"}}""",
    """{"id": "natural-green", "type": "fill", "source": "protomaps", "source-layer": "natural", "filter": ["all", ["==", "${'$'}type", "Polygon"], ["any", ["in", "kind", "wood", "forest", "grassland", "scrub", "heath", "wetland", "park"], ["in", "pmap:kind", "wood", "forest", "grassland", "scrub", "heath", "wetland", "park"]]], "paint": {"fill-color": "#bce6ba"}}""",
    // 爽やかで視認性の高い Google Maps 水域ブルー（河川・海・湖沼）
    """{"id": "water", "type": "fill", "source": "protomaps", "source-layer": "water", "filter": ["==", "${'$'}type", "Polygon"], "paint": {"fill-color": "#9fd3f6", "fill-outline-color": "#84c3ee"}}""",
    """{"id": "water-line", "type": "line", "source": "protomaps", "source-layer": "water", "filter": ["==", "${'$'}type", "LineString"], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#9fd3f6", "line-width": ["interpolate", ["exponential", 1.4], ["zoom"], 9, 0.7, 13, 2.0, 16, 4.5, 18, 7.5]}}""",
    // 建物は z14 から控えめな淡グレーで表示し、中域ズームの視認性を大幅に向上
    """{"id": "buildings", "type": "fill", "source": "protomaps", "source-layer": "buildings", "minzoom": 14, "paint": {"fill-color": "#e8eaed", "fill-outline-color": "#dadce0"}}""",
    // 道路階層（鉄道・歩道を除外し、指数補間による自然な太さ変化＋Google Maps 準拠の明確なコントラスト）
    """{"id": "roads-base", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 10, "filter": ["all", ["==", ["geometry-type"], "LineString"], ["!=", $RAIL_KIND_EXPR, "rail"], ["!=", $RAIL_KIND_EXPR, "path"]], "paint": {"line-color": "#dadce0", "line-width": ["interpolate", ["exponential", 1.4], ["zoom"], 10, 0.35, 14, 1.0, 18, 2.5]}}""",
    """{"id": "roads-minor-casing", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 13.5, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "minor_road", "other"], ["in", "pmap:kind", "minor_road", "other"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#dadce0", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 13.5, 1.4, 16, 5.2, 19, 15.0]}}""",
    """{"id": "roads-medium-casing", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 11, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "medium_road"], ["in", "pmap:kind", "medium_road"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#cfd5dc", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 11, 1.2, 14, 4.2, 17, 10.0, 19, 19.0]}}""",
    """{"id": "roads-major-casing", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 9, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "major_road"], ["in", "pmap:kind", "major_road"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#e0c46c", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 9, 1.2, 12, 3.6, 15, 8.8, 19, 21.0]}}""",
    """{"id": "roads-highway-casing", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 7, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "highway"], ["in", "pmap:kind", "highway"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#3d87c4", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 7, 1.2, 11, 4.0, 15, 10.2, 19, 23.5]}}""",
    """{"id": "roads-minor", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 13.5, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "minor_road", "other"], ["in", "pmap:kind", "minor_road", "other"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 13.5, 0.7, 16, 3.6, 19, 12.2]}}""",
    """{"id": "roads-path", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 15, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "path"], ["in", "pmap:kind", "path"]]], "layout": {"line-cap": "round"}, "paint": {"line-color": "#9aa0a6", "line-width": ["interpolate", ["linear"], ["zoom"], 15, 0.8, 19, 2.4], "line-dasharray": [2.0, 2.0]}}""",
    """{"id": "roads-medium", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 11, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "medium_road"], ["in", "pmap:kind", "medium_road"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 11, 0.6, 14, 2.9, 17, 7.8, 19, 16.0]}}""",
    """{"id": "roads-major", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 9, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "major_road"], ["in", "pmap:kind", "major_road"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#fef4c5", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 9, 0.6, 12, 2.4, 15, 6.8, 19, 18.0]}}""",
    """{"id": "roads-highway", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 7, "filter": ["all", ["==", "${'$'}type", "LineString"], ["any", ["in", "kind", "highway"], ["in", "pmap:kind", "highway"]]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#6cb8ea", "line-width": ["interpolate", ["exponential", 1.5], ["zoom"], 7, 0.6, 11, 2.8, 15, 8.0, 19, 20.5]}}""",
    // 鉄道路線（すっきり自然な日本地図スタイル: 私鉄=黒の単線1本 / JR=落ち着いたチャコールグレーの白黒交互破線 / 新幹線=青白交互破線 / 地下鉄=控えめな半透明点線）
    // Protomaps v4 (source-layer: roads) と Protomaps v3 (source-layer: transit) の両スキーマで同一の私鉄・JR・新幹線・地下鉄・側線判定を適用する
    """{"id": "rail-yard", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 14.5, "filter": ["all", $IS_RAIL_EXPR, $IS_RAIL_YARD_EXPR], "paint": {"line-color": "#9aa0a6", "line-width": ["interpolate", ["linear"], ["zoom"], 14.5, 0.7, 18, 1.3], "line-opacity": 0.55}}""",
    """{"id": "transit-rail-yard", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 14.5, "filter": ["all", $IS_RAIL_EXPR, $IS_RAIL_YARD_EXPR], "paint": {"line-color": "#9aa0a6", "line-width": ["interpolate", ["linear"], ["zoom"], 14.5, 0.7, 18, 1.3], "line-opacity": 0.55}}""",
    """{"id": "rail-subway", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 11.5, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_SUBWAY_EXPR], "paint": {"line-color": "#7c8b99", "line-width": ["interpolate", ["linear"], ["zoom"], 11.5, 1.0, 14, 1.6, 17, 2.2], "line-dasharray": [2.5, 2.5], "line-opacity": 0.4}}""",
    """{"id": "transit-rail-subway", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 11.5, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_SUBWAY_EXPR], "paint": {"line-color": "#7c8b99", "line-width": ["interpolate", ["linear"], ["zoom"], 11.5, 1.0, 14, 1.6, 17, 2.2], "line-dasharray": [2.5, 2.5], "line-opacity": 0.4}}""",
    """{"id": "rail-private", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 9, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], ["!", $IS_SUBWAY_EXPR], ["!", $IS_SHINKANSEN_EXPR], ["!", $IS_JR_RAIL_EXPR]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#5c6470", "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.9, 12, 1.3, 14, 1.75, 17, 2.2, 19, 2.6], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "transit-rail-private", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 9, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], ["!", $IS_SUBWAY_EXPR], ["!", $IS_SHINKANSEN_EXPR], ["!", $IS_JR_RAIL_EXPR]], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#5c6470", "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.9, 12, 1.3, 14, 1.75, 17, 2.2, 19, 2.6], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "rail-jr-casing", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 9, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_JR_RAIL_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#6b737e", "line-width": ["interpolate", ["linear"], ["zoom"], 9, 1.7, 11, 2.1, 13, 2.5, 16, 3.2, 18, 3.8], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "rail-jr-dash", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 9, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_JR_RAIL_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.95, 11, 1.25, 13, 1.55, 16, 2.05, 18, 2.45], "line-dasharray": [5.5, 5.5], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "transit-rail-jr-casing", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 9, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_JR_RAIL_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#6b737e", "line-width": ["interpolate", ["linear"], ["zoom"], 9, 1.7, 11, 2.1, 13, 2.5, 16, 3.2, 18, 3.8], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "transit-rail-jr-dash", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 9, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_JR_RAIL_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.95, 11, 1.25, 13, 1.55, 16, 2.05, 18, 2.45], "line-dasharray": [5.5, 5.5], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "rail-shinkansen-casing", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 8, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_SHINKANSEN_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#4a86c8", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 2.0, 11, 2.5, 13, 3.0, 16, 3.8, 18, 4.4], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "rail-shinkansen-dash", "type": "line", "source": "protomaps", "source-layer": "roads", "minzoom": 8, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_SHINKANSEN_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.1, 11, 1.5, 13, 1.9, 16, 2.5, 18, 2.9], "line-dasharray": [6.0, 5.5], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "transit-rail-shinkansen-casing", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 8, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_SHINKANSEN_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#4a86c8", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 2.0, 11, 2.5, 13, 3.0, 16, 3.8, 18, 4.4], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    """{"id": "transit-rail-shinkansen-dash", "type": "line", "source": "protomaps", "source-layer": "transit", "minzoom": 8, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], $IS_SHINKANSEN_EXPR], "layout": {"line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.1, 11, 1.5, 13, 1.9, 16, 2.5, 18, 2.9], "line-dasharray": [6.0, 5.5], "line-opacity": $RAIL_TUNNEL_OPACITY_EXPR}}""",
    // 行政境界（控えめなクールグレー破線）
    """{"id": "boundaries", "type": "line", "source": "protomaps", "source-layer": "boundaries", "minzoom": 8, "paint": {"line-color": "#bdc1c6", "line-width": 1.0, "line-dasharray": [4, 2], "line-opacity": 0.8}}"""
)

private val COMMON_ROUTE_LAYERS = listOf(
    """{"id": "route-casing", "type": "line", "source": "route", "filter": ["==", ["get", "walk"], false], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": 10}}""",
    """{"id": "route-bus", "type": "line", "source": "route", "filter": ["==", ["get", "walk"], false], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": ["get", "color"], "line-width": 6.0}}""",
    """{"id": "route-walk-casing", "type": "line", "source": "route", "filter": ["==", ["get", "walk"], true], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#ffffff", "line-width": 9.0}}""",
    """{"id": "route-walk", "type": "line", "source": "route", "filter": ["==", ["get", "walk"], true], "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#1a73e8", "line-width": 5.8}}""",
    """{"id": "nav-line", "type": "line", "source": "nav-line", "layout": {"line-cap": "round", "line-join": "round"}, "paint": {"line-color": "#1a73e8", "line-width": 5.5, "line-dasharray": [0.01, 2]}}""",
    """{"id": "destination-circle-pulse", "type": "circle", "source": "destination", "paint": {"circle-radius": 12, "circle-color": "#ea4335", "circle-opacity": 0.22}}""",
    """{"id": "destination-pin", "type": "symbol", "source": "destination", "layout": {"icon-image": "poi-destination", "icon-size": 1, "icon-anchor": "bottom", "icon-allow-overlap": true, "icon-ignore-placement": true}}""",
    """{"id": "destination-name", "type": "symbol", "source": "destination", "layout": {"text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": 12.5, "text-max-width": 8, "text-anchor": "top", "text-offset": [0, 0.35]}, "paint": {"text-color": "#c5221f", "text-halo-color": "#ffffff", "text-halo-width": 2.2}}"""
)

private val PROTOMAPS_LABEL_LAYERS = listOf(
    """{"id": "water-name", "type": "symbol", "source": "protomaps", "source-layer": "water", "minzoom": 10, "filter": ["all", ["==", "${'$'}type", "Point"], ["has", "name"]], "layout": {"text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": 12, "text-max-width": 8}, "paint": {"text-color": "#3874ad", "text-halo-color": "#ffffff", "text-halo-width": 1.8, "text-halo-blur": 0.4}}""",
    """{"id": "roads-name", "type": "symbol", "source": "protomaps", "source-layer": "roads", "minzoom": 13.5, "filter": ["all", ["==", ["geometry-type"], "LineString"], ["!=", $RAIL_KIND_EXPR, "rail"], ["has", "name"]], "layout": {"symbol-placement": "line", "text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": ["interpolate", ["linear"], ["zoom"], 13.5, 10, 18, 13], "text-letter-spacing": 0.04, "symbol-spacing": 340}, "paint": {"text-color": "#5f6368", "text-halo-color": "#ffffff", "text-halo-width": 2.0, "text-halo-blur": 0.3}}""",
    """{"id": "rail-name", "type": "symbol", "source": "protomaps", "source-layer": "roads", "minzoom": 12.5, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], ["any", ["has", "name:ja"], ["has", "name"]]], "layout": {"symbol-placement": "line", "text-field": ["coalesce", ["get", "name:ja"], ["get", "name"]], "text-font": ["NotoSansRegular"], "text-size": ["interpolate", ["linear"], ["zoom"], 12.5, 10, 16, 12], "text-letter-spacing": 0.05, "symbol-spacing": 320}, "paint": {"text-color": "#3f4d5e", "text-halo-color": "#ffffff", "text-halo-width": 2.0, "text-halo-blur": 0.3}}""",
    """{"id": "transit-rail-name", "type": "symbol", "source": "protomaps", "source-layer": "transit", "minzoom": 12.5, "filter": ["all", $IS_RAIL_EXPR, ["!", $IS_RAIL_YARD_EXPR], ["any", ["has", "name:ja"], ["has", "name"]]], "layout": {"symbol-placement": "line", "text-field": ["coalesce", ["get", "name:ja"], ["get", "name"]], "text-font": ["NotoSansRegular"], "text-size": ["interpolate", ["linear"], ["zoom"], 12.5, 10, 16, 12], "text-letter-spacing": 0.05, "symbol-spacing": 320}, "paint": {"text-color": "#3f4d5e", "text-halo-color": "#ffffff", "text-halo-width": 2.0, "text-halo-blur": 0.3}}""",
    """{"id": "places", "type": "symbol", "source": "protomaps", "source-layer": "places", "minzoom": 8, "filter": ["all", ["==", "${'$'}type", "Point"], ["has", "name"]], "layout": {"text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": ["interpolate", ["linear"], ["zoom"], 8, 11.5, 12, 13.5, 16, 15.5], "text-max-width": 8, "text-padding": 6}, "paint": {"text-color": "#3c4043", "text-halo-color": "#ffffff", "text-halo-width": 2.0, "text-halo-blur": 0.4}}""",
    // 道路・鉄道インフラ（信号交差点 🚥・踏切）：交差点/線路の中央にフラット配置
    """{"id": "pois-infra-symbols", "type": "symbol", "source": "protomaps", "source-layer": "pois", "minzoom": 13.8, "filter": ["all", ["==", ["geometry-type"], "Point"], $POI_INFRA_KINDS_FILTER, ["any", ["has", "name"], ["==", $POI_KIND_EXPR, "level_crossing"]]], "layout": {"symbol-sort-key": $POI_SORT_KEY_EXPRESSION, "icon-image": $POI_ICON_EXPRESSION, "icon-size": 1, "icon-anchor": "center", "icon-padding": 5, "text-field": ["coalesce", ["get", "name"], ""], "text-font": ["NotoSansRegular"], "text-size": 10.5, "text-max-width": 7, "text-anchor": "top", "text-offset": [0, 0.95], "text-padding": 4, "text-optional": true}, "paint": {"text-color": "#5f6368", "text-halo-color": "#ffffff", "text-halo-width": 1.8, "text-halo-blur": 0.3}}""",
    // 施設表示：Google Maps 風の水滴ピン（下端接地）＋カテゴリ調和ラベル色
    """{"id": "pois-symbols", "type": "symbol", "source": "protomaps", "source-layer": "pois", "minzoom": 13.8, "filter": ["all", ["==", ["geometry-type"], "Point"], ["!", $POI_INFRA_KINDS_FILTER], ["!=", $POI_ICON_EXPRESSION, ""], ["any", ["has", "name"], ["match", $POI_KIND_EXPR, ["toilets", "parking", "convenience", "hospital", "pharmacy", "post_office", "police"], true, false]]], "layout": {"symbol-sort-key": $POI_SORT_KEY_EXPRESSION, "icon-image": $POI_ICON_EXPRESSION, "icon-size": 1, "icon-anchor": "bottom", "icon-padding": 4, "text-field": ["coalesce", ["get", "name"], ""], "text-font": ["NotoSansRegular"], "text-size": 11, "text-max-width": 7.5, "text-anchor": "top", "text-offset": [0, 0.24], "text-padding": 4, "text-optional": true}, "paint": {"text-color": $POI_LABEL_COLOR_EXPRESSION_LIGHT, "text-halo-color": "#ffffff", "text-halo-width": 2.0, "text-halo-blur": 0.3}}"""
)

private fun commonStationLayers(stationMinZoom: Double): List<String> = listOf(
    """{"id": "stations", "type": "symbol", "source": "stations", "minzoom": ${maxOf(stationMinZoom, BUS_MIN_ZOOM)}, "filter": ["!=", "kind", "rail"], "layout": {"icon-image": "bus-stop", "icon-size": 1, "icon-allow-overlap": true, "icon-ignore-placement": true}}""",
    """{"id": "stations-rail", "type": "symbol", "source": "stations", "minzoom": ${maxOf(stationMinZoom - 2.0, RAIL_MIN_ZOOM)}, "filter": ["==", "kind", "rail"], "layout": {"icon-image": ["match", ["get", "rail_icon"], "station-jr-east", "station-jr-east", "station-jr-central", "station-jr-central", "station-jr-east-central", "station-jr-east-central", "station-tokyo-metro", "station-tokyo-metro", "station-toei", "station-toei", "station-seibu", "station-seibu", "station-tobu", "station-tobu", "station-tokyu", "station-tokyu", "station-rail-both", "station-rail-both", "station-rail-jr-metro", "station-rail-jr-metro", "station-rail-jr-toei", "station-rail-jr-toei", "station-rail-private-metro", "station-rail-private-metro", "station-rail-private-toei", "station-rail-private-toei", "station-rail-metro-toei", "station-rail-metro-toei", "station-rail-jr-private-metro", "station-rail-jr-private-metro", "station-rail-jr-private-toei", "station-rail-jr-private-toei", "station-rail-jr-metro-toei", "station-rail-jr-metro-toei", "station-rail-private-metro-toei", "station-rail-private-metro-toei", "station-rail-jr-private-metro-toei", "station-rail-jr-private-metro-toei", "station-rail-jr-seibu", "station-rail-jr-seibu", "station-rail-seibu-metro", "station-rail-seibu-metro", "station-rail-seibu-toei", "station-rail-seibu-toei", "station-rail-seibu-private", "station-rail-seibu-private", "station-rail-jr-seibu-metro", "station-rail-jr-seibu-metro", "station-rail-jr-seibu-toei", "station-rail-jr-seibu-toei", "station-rail-seibu-metro-toei", "station-rail-seibu-metro-toei", "station-rail-jr-seibu-metro-toei", "station-rail-jr-seibu-metro-toei", "station-rail-jr-tobu", "station-rail-jr-tobu", "station-rail-tobu-metro", "station-rail-tobu-metro", "station-rail-tobu-toei", "station-rail-tobu-toei", "station-rail-tobu-private", "station-rail-tobu-private", "station-rail-tobu-seibu", "station-rail-tobu-seibu", "station-rail-jr-tobu-metro", "station-rail-jr-tobu-metro", "station-rail-jr-tobu-toei", "station-rail-jr-tobu-toei", "station-rail-tobu-metro-toei", "station-rail-tobu-metro-toei", "station-rail-jr-tobu-seibu", "station-rail-jr-tobu-seibu", "station-rail-jr-tobu-metro-toei", "station-rail-jr-tobu-metro-toei", "station-rail-jr-seibu-tobu-metro", "station-rail-jr-seibu-tobu-metro", "station-rail-jr-tokyu", "station-rail-jr-tokyu", "station-rail-tokyu-metro", "station-rail-tokyu-metro", "station-rail-tokyu-toei", "station-rail-tokyu-toei", "station-rail-tokyu-private", "station-rail-tokyu-private", "station-rail-tokyu-seibu", "station-rail-tokyu-seibu", "station-rail-tokyu-tobu", "station-rail-tokyu-tobu", "station-rail-jr-tokyu-metro", "station-rail-jr-tokyu-metro", "station-rail-jr-tokyu-toei", "station-rail-jr-tokyu-toei", "station-rail-jr-tokyu-private", "station-rail-jr-tokyu-private", "station-rail-tokyu-metro-toei", "station-rail-tokyu-metro-toei", "station-rail-tokyu-private-metro", "station-rail-tokyu-private-metro", "station-rail-jr-tokyu-metro-toei", "station-rail-jr-tokyu-metro-toei", "station-rail-jr-tobu-tokyu-metro", "station-rail-jr-tobu-tokyu-metro", "station-rail-jr-seibu-tokyu-metro", "station-rail-jr-seibu-tokyu-metro", "station-rail"], "icon-size": 1, "icon-allow-overlap": true, "icon-ignore-placement": true}}""",

    """{"id": "station-name", "type": "symbol", "source": "stations", "minzoom": 14.5, "filter": ["!=", "kind", "rail"], "layout": {"text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": 11.5, "text-max-width": 7, "text-anchor": "top", "text-offset": [0, 0.9], "text-padding": 3, "text-optional": true}, "paint": {"text-color": "#c5221f", "text-halo-color": "#ffffff", "text-halo-width": 1.8, "text-halo-blur": 0.3}}""",
    """{"id": "station-name-rail", "type": "symbol", "source": "stations", "minzoom": 11.5, "filter": ["==", "kind", "rail"], "layout": {"text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": ["interpolate", ["linear"], ["zoom"], 11.5, 12, 15, 14], "text-max-width": 8, "text-anchor": "top", "text-offset": [0, 1.15], "text-padding": 4, "text-optional": true}, "paint": {"text-color": "#1a5276", "text-halo-color": "#ffffff", "text-halo-width": 2.2, "text-halo-blur": 0.3}}"""
)

private fun expandLayerForPrefecture(templateJson: String, prefId: String): String {
    val prefix = "{\"id\": \""
    val expanded = if (templateJson.startsWith(prefix)) {
        val idEnd = templateJson.indexOf('"', prefix.length)
        if (idEnd > 0) {
            val originalId = templateJson.substring(prefix.length, idEnd)
            "{\"id\": \"$originalId-$prefId" + templateJson.substring(idEnd)
        } else templateJson
    } else templateJson
    return expanded.replace("\"source\": \"protomaps\"", "\"source\": \"protomaps-$prefId\"")
}

internal fun offlineMultiStyleJson(
    downloadedPrefectures: List<Pair<PrefectureMapInfo, File>>,
    stationsGeoJson: String,
    stationMinZoom: Double,
    crossingsGeoJson: String? = null,
    highlightCrossings: Boolean = false
): String {
    val sourcesJson = buildString {
        append("{\n")
        for (pair in downloadedPrefectures) {
            val (pref, file) = pair
            val escapedPath = file.absolutePath.replace("\\", "/")
            append("""    "protomaps-${pref.id}": { "type": "vector", "url": "pmtiles://file://$escapedPath", "attribution": "© OpenStreetMap contributors" },""")
            append("\n")
        }
        append("""    "stations": { "type": "geojson", "data": $stationsGeoJson },""")
        append("\n")
        append("""    "crossings": { "type": "geojson", "data": ${crossingsGeoJson ?: """{"type":"FeatureCollection","features":[]}"""} },""")
        append("\n")
        append("""    "route": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } },""")
        append("\n")
        append("""    "nav-line": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } },""")
        append("\n")
        append("""    "destination": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } },""")
        append("\n")
        append("""    "realtime-buses": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } },""")
        append("\n")
        append("""    "key-pois": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } },""")
        append("\n")
        append("""    "realtime-jr-trains": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
        append("\n  }")
    }

    val layersJson = buildList {
        add("""    {"id": "background", "type": "background", "paint": {"background-color": "#f5f6f7"}}""")
        for (tmpl in PROTOMAPS_BACKGROUND_LAYERS) {
            for ((pref, _) in downloadedPrefectures) {
                add("    " + expandLayerForPrefecture(tmpl, pref.id))
            }
        }
        for (tmpl in COMMON_ROUTE_LAYERS) {
            add("    " + tmpl)
        }
        for (tmpl in PROTOMAPS_LABEL_LAYERS) {
            for ((pref, _) in downloadedPrefectures) {
                add("    " + expandLayerForPrefecture(tmpl, pref.id))
            }
        }
        // バス表示（z13.0）より少し拡大した z13.5〜z15.1 でコンビニ・商業施設・主要施設を表示（pois.db 連携・Google Maps 風水滴ピン）
        add("""    {"id": "key-pois-symbols", "type": "symbol", "source": "key-pois", "minzoom": 13.5, "maxzoom": 15.15, "filter": ["all", ["!=", $POI_ICON_EXPRESSION, ""], ["!", $POI_INFRA_KINDS_FILTER]], "layout": {"symbol-sort-key": $POI_SORT_KEY_EXPRESSION, "icon-image": $POI_ICON_EXPRESSION, "icon-size": 1, "icon-anchor": "bottom", "icon-padding": 4, "text-field": ["coalesce", ["get", "name"], ""], "text-font": ["NotoSansRegular"], "text-size": 11, "text-max-width": 7.5, "text-anchor": "top", "text-offset": [0, 0.24], "text-padding": 4, "text-optional": true}, "paint": {"text-color": $POI_LABEL_COLOR_EXPRESSION_LIGHT, "text-halo-color": "#ffffff", "text-halo-width": 2.0, "text-halo-blur": 0.3}}""")
        for (tmpl in commonStationLayers(stationMinZoom)) {
            add("    " + tmpl)
        }
        // 西東京バス リアルタイム走行位置レイヤ（バス絵文字 🚌 + Google Maps スタイルラベル）
        // バス停（stations レイヤ）と同等の minzoom（13.0）まで拡大した時のみ表示し、大きすぎた丸からコンパクトなバス絵文字に変更
        val busMinZoom = maxOf(stationMinZoom, BUS_MIN_ZOOM)
        add("""    {"id": "realtime-buses-symbol", "type": "symbol", "source": "realtime-buses", "minzoom": $busMinZoom, "layout": {"icon-image": ["get", "icon_image"], "icon-size": 1.0, "icon-allow-overlap": true, "icon-ignore-placement": true}}""")
        add("""    {"id": "realtime-buses-label", "type": "symbol", "source": "realtime-buses", "minzoom": $busMinZoom, "layout": {"text-field": ["get", "map_label"], "text-font": ["NotoSansRegular"], "text-size": 11.0, "text-max-width": 10, "text-anchor": "bottom", "text-offset": [0, -0.65], "text-allow-overlap": true}, "paint": {"text-color": ["get", "badge_color"], "text-halo-color": "#ffffff", "text-halo-width": 2.0}}""")
        // 趣味モード: JR東日本 リアルタイム列車レーダー（鉄道ナビと同じ実車正面アイコン＋遅延赤枠＋列車番号ラベル）
        add("""    {"id": "realtime-jr-trains-delay-ring", "type": "circle", "source": "realtime-jr-trains", "minzoom": 8.0, "filter": ["==", ["get", "isDelayed"], true], "paint": {"circle-radius": ["interpolate", ["linear"], ["zoom"], 8, 9.0, 12, 13.0, 15, 16.0], "circle-color": "rgba(239,68,68,0.22)", "circle-stroke-color": "#ef4444", "circle-stroke-width": 2.0}}""")
        add("""    {"id": "realtime-jr-trains-symbol", "type": "symbol", "source": "realtime-jr-trains", "minzoom": 8.0, "layout": {"icon-image": ["get", "iconImage"], "icon-size": ["interpolate", ["linear"], ["zoom"], 8, 0.24, 11, 0.34, 14, 0.48], "icon-allow-overlap": true, "icon-ignore-placement": true}}""")
        add("""    {"id": "realtime-jr-trains-label", "type": "symbol", "source": "realtime-jr-trains", "minzoom": 11.2, "layout": {"text-field": ["get", "label"], "text-font": ["NotoSansRegular"], "text-size": 10.5, "text-anchor": "top", "text-offset": [0, 1.35], "text-allow-overlap": false}, "paint": {"text-color": ["case", ["get", "isDelayed"], "#dc2626", "#111827"], "text-halo-color": "#ffffff", "text-halo-width": 1.8}}""")
        if (highlightCrossings) {
            // 1. 各都県のベクタータイル内に存在する名称未設定含むすべての踏切を強調
            val protoCrossingCircle = """{"id": "protomaps-crossings-circle", "type": "circle", "source": "protomaps", "source-layer": "pois", "minzoom": 11, "filter": ["any", ["==", "kind", "level_crossing"], ["==", "pmap:kind", "level_crossing"]], "paint": {"circle-radius": 6.5, "circle-color": "#ffb300", "circle-stroke-color": "#ffffff", "circle-stroke-width": 2}}"""
            val protoCrossingSymbol = """{"id": "protomaps-crossings-symbol", "type": "symbol", "source": "protomaps", "source-layer": "pois", "minzoom": 11, "filter": ["any", ["==", "kind", "level_crossing"], ["==", "pmap:kind", "level_crossing"]], "layout": {"icon-image": "poi-level-crossing", "icon-size": 0.85, "icon-allow-overlap": true}}"""
            for ((pref, _) in downloadedPrefectures) {
                add("    " + expandLayerForPrefecture(protoCrossingCircle, pref.id))
                add("    " + expandLayerForPrefecture(protoCrossingSymbol, pref.id))
            }

            // 2. 踏切データベース（訪問状態・制覇機能つき）のオーバーレイ
            add("""    {"id": "crossings-highlight-circle", "type": "circle", "source": "crossings", "minzoom": 11, "paint": {"circle-radius": 7.5, "circle-color": ["case", ["get", "visited"], "#4caf50", "#ffb300"], "circle-stroke-color": "#ffffff", "circle-stroke-width": 2}}""")
            add("""    {"id": "crossings-highlight-symbol", "type": "symbol", "source": "crossings", "minzoom": 11, "layout": {"icon-image": "poi-level-crossing", "icon-size": 0.85, "icon-allow-overlap": true}}""")
            add("""    {"id": "crossings-highlight-name", "type": "symbol", "source": "crossings", "minzoom": 13, "layout": {"text-field": ["get", "name"], "text-font": ["NotoSansRegular"], "text-size": 11, "text-max-width": 7, "text-anchor": "top", "text-offset": [0, 0.9]}, "paint": {"text-color": ["case", ["get", "visited"], "#2e7d32", "#b26a00"], "text-halo-color": "#ffffff", "text-halo-width": 1.5}}""")
        }
    }.joinToString(",\n")

    return """
{
  "version": 8,
  "glyphs": "asset://{fontstack}/{range}.pbf",
  "sources": $sourcesJson,
  "layers": [
$layersJson
  ]
}
""".trimIndent()
}

internal fun offlineStyleJson(
    pmtilesPath: String,
    stationsGeoJson: String,
    stationMinZoom: Double
): String {
    if (pmtilesPath.isBlank()) {
        return stationsOnlyStyleJson(stationsGeoJson, stationMinZoom)
    }
    val file = File(pmtilesPath)
    val info = KantoPrefectures.all.firstOrNull { it.fileName == file.name }
        ?: PrefectureMapInfo(
            id = "map",
            name = "地図",
            fileName = file.name,
            approximateSizeMb = (file.length() / (1024 * 1024)).toInt(),
            west = 138.0, south = 34.0, east = 141.0, north = 38.0,
            centerLat = 35.68, centerLon = 139.69,
            downloadUrl = ""
        )
    return offlineMultiStyleJson(listOf(info to file), stationsGeoJson, stationMinZoom)
}

// 地図ファイルが未配布でも同梱駅・経路をオフラインで表示する。
internal fun stationsOnlyStyleJson(stationsGeoJson: String, stationMinZoom: Double): String {
    return offlineMultiStyleJson(emptyList(), stationsGeoJson, stationMinZoom)
}

// ナビ描画の適応型フレーム間隔(ns)を算出する純粋関数（走行・追従中は滑らかな60fps、完全停車時は省電力スリープ）
internal fun resolveNavFrameIntervalNs(
    isTrainNav: Boolean,
    isStationary: Boolean,
    isCameraSettled: Boolean,
    batterySaverMode: Boolean
): Long {
    val ms = when {
        isStationary && isCameraSettled -> if (batterySaverMode) 500L else 200L
        batterySaverMode -> if (isTrainNav) 50L else 33L
        else -> 16L
    }
    return ms * 1_000_000L
}

// 描画フェーズ(Canvas)内だけで読み取る現在地パック状態ホルダー（MapLibreMapView本体の再コンポーズを0回に抑える）
private class NavPuckRenderState {
    var visible by mutableStateOf(false)
    var screenX by mutableFloatStateOf(-1000f)
    var screenY by mutableFloatStateOf(-1000f)
    var headingDeg by mutableFloatStateOf(0f)
    var pulsePhase by mutableFloatStateOf(0f)
}

/**
 * ナビ機能を使わずに通常地図を見ながら歩く際の追従・向きモード（Googleマップ準拠の2段階切替）
 * - FREE: 自由スクロール（現在地の青い点＋向いている方向の青い扇形ビームは常時表示）
 * - FOLLOW_NORTH: 現在地を中心追従（地図は北上＋青い扇形ビームで向きを表示）
 * - FOLLOW_HEADING: 現在地を中心追従＋ヘディングアップ（自分が向いている方向を地図の上にする）
 */
enum class MapLocationTrackingMode {
    FREE,
    FOLLOW_NORTH,
    FOLLOW_HEADING
}

internal fun nextMapLocationTrackingMode(current: MapLocationTrackingMode): MapLocationTrackingMode = when (current) {
    MapLocationTrackingMode.FREE -> MapLocationTrackingMode.FOLLOW_NORTH
    MapLocationTrackingMode.FOLLOW_NORTH -> MapLocationTrackingMode.FOLLOW_HEADING
    MapLocationTrackingMode.FOLLOW_HEADING -> MapLocationTrackingMode.FOLLOW_NORTH
}

/**
 * コンパスウィジェット（48dp）とナビ中の「3D 斜め / 2D 真上」ボタンの上マージン(px)を算出。
 * ホーム画面の検索バー・クイックチップ・バナーや、ナビ中の上部案内カード・3D切替ボタンと絶対に重ならない配置を保証する。
 */
internal fun computeCompassAnd3dTopMarginsPx(
    followMode: Boolean,
    isTrainNav: Boolean,
    navTopInsetPx: Int,
    topOverlayInsetPx: Int,
    statusBarInsetPx: Int,
    density: Float
): Pair<Int, Int> {
    val compassSizePx = (density * 48f).roundToInt()
    val gapPx = (density * 12f).roundToInt()
    return if (followMode) {
        if (isTrainNav) {
            val compassTop = (density * 12f).roundToInt()
            compassTop to (compassTop + compassSizePx + gapPx)
        } else {
            val compassTop = maxOf(navTopInsetPx + gapPx, (density * 168f).roundToInt())
            compassTop to (compassTop + compassSizePx + gapPx)
        }
    } else {
        val baseTop = if (topOverlayInsetPx > 0) {
            topOverlayInsetPx + (density * 10f).roundToInt()
        } else {
            maxOf(statusBarInsetPx + gapPx, (density * 56f).roundToInt())
        }
        baseTop to (baseTop + compassSizePx + gapPx)
    }
}

// 現在地マーク(青い点＋Googleマップ風の向きビーム)を有効にする。
// 地図表示中(フォアグラウンド＆画面可視)のみコンパスセンサーを駆動し、画面OFF・設定/検索時は自動停止して省電力と方向視認性を両立する
@SuppressLint("MissingPermission")
private fun enableLocationMarker(
    context: Context,
    map: MapLibreMap,
    style: Style,
    batterySaverMode: Boolean = false,
    trackingMode: MapLocationTrackingMode = MapLocationTrackingMode.FREE
) {
    val lc = map.locationComponent
    val options = LocationComponentOptions.builder(context)
        .bearingDrawable(R.drawable.ic_map_location_heading_beam)
        .foregroundTintColor(0xFF1A73E8.toInt())
        .accuracyColor(0xFF1A73E8.toInt())
        .accuracyAlpha(0.14f)
        .trackingAnimationDurationMultiplier(1.0f)
        .compassAnimationEnabled(true)
        .accuracyAnimationEnabled(false)
        .trackingGesturesManagement(true)
        .build()

    // 徒歩しながら地図を見る際の追従性と省電力のバランス設定（画面非表示・バックグラウンド時は即OFF）
    val intervalMs = if (batterySaverMode) 6_000L else 3_000L
    val fastestMs = if (batterySaverMode) 4_000L else 1_500L
    val displacementM = if (batterySaverMode) 8f else 3f
    val engineRequest = LocationEngineRequest.Builder(intervalMs)
        .setPriority(LocationEngineRequest.PRIORITY_BALANCED_POWER_ACCURACY)
        .setFastestInterval(fastestMs)
        .setDisplacement(displacementM)
        .build()

    if (!lc.isLocationComponentActivated) {
        lc.activateLocationComponent(
            LocationComponentActivationOptions.builder(context, style)
                .locationComponentOptions(options)
                .locationEngineRequest(engineRequest)
                .build()
        )
    } else {
        runCatching { lc.applyStyle(options) }
        runCatching { lc.locationEngineRequest = engineRequest }
    }
    lc.isLocationComponentEnabled = true
    lc.renderMode = RenderMode.COMPASS
    lc.cameraMode = when (trackingMode) {
        MapLocationTrackingMode.FREE -> CameraMode.NONE
        MapLocationTrackingMode.FOLLOW_NORTH -> CameraMode.TRACKING
        MapLocationTrackingMode.FOLLOW_HEADING -> CameraMode.TRACKING_COMPASS
    }
}

/**
 * ピン留め・POI選択時に下部カードと被らないよう、上部余白と下部カード高さから
 * MapLibre カメラの安全なパディング (topPadPx, bottomPadPx) を算出する。
 */
internal fun computePinFocusCameraInsets(
    viewHeightPx: Int,
    topInsetPx: Int,
    bottomOverlayPx: Int,
    density: Float
): Pair<Double, Double> {
    if (viewHeightPx <= 0 || bottomOverlayPx <= 0) return 0.0 to 0.0
    val safeTop = topInsetPx.coerceIn(0, (viewHeightPx * 0.25f).toInt())
    val breathingPx = (density * 14f).toInt().coerceAtLeast(0)
    val maxBottom = (viewHeightPx * 0.68f).toInt().coerceAtLeast(0)
    var safeBottom = (bottomOverlayPx + breathingPx).coerceIn(0, maxBottom)
    val maxCombined = (viewHeightPx * 0.82f).toInt().coerceAtLeast(0)
    if (safeTop + safeBottom > maxCombined) {
        safeBottom = (maxCombined - safeTop).coerceAtLeast(0)
    }
    return safeTop.toDouble() to safeBottom.toDouble()
}

@Composable
fun MapLibreMapView(
    modifier: Modifier = Modifier,
    stationsGeoJson: String,
    preferences: AppPreferences = AppPreferences(),
    darkTheme: Boolean = false,
    stationMinZoom: Double = 0.0,
    locationGranted: Boolean = false,
    recenterRequest: Int = 0,
    routeOverlay: RouteOverlay? = null,
    followMode: Boolean = false,
    navLocation: android.location.Location? = null,
    isTrainNav: Boolean = false,
    navTopInsetPx: Int = 0,
    navBottomInsetPx: Int = 0,
    navLineJson: String? = null,
    destinationPoint: Pair<Double, Double>? = null,
    destinationName: String = "目的地",
    targetCameraPoint: Pair<Double, Double>? = null,
    targetCameraRequestId: Int = 0,
    targetCameraPreserveZoom: Boolean = false,
    topOverlayInsetPx: Int = 0,
    bottomOverlayInsetPx: Int = 0,
    expectBottomOverlay: Boolean = false,
    crossingsGeoJson: String? = null,
    realtimeBusesGeoJson: String? = null,
    realtimeBusesTick: Int = 0,
    realtimeTrainsGeoJson: String? = null,
    realtimeTrainsList: List<JrEastRealtimeManager.RealtimeJrTrain> = emptyList(),
    realtimeTrainsTick: Int = 0,
    mapReloadKey: Int = 0,
    mapVisible: Boolean = true,
    pauseBackgroundAnimations: Boolean = false,
    locationTrackingMode: MapLocationTrackingMode = MapLocationTrackingMode.FREE,
    onLocationTrackingModeChange: (MapLocationTrackingMode) -> Unit = {},
    onFollowLostChange: (Boolean) -> Unit = {},
    onBearingChange: (Double) -> Unit = {},
    onStationClick: (id: String, name: String, lat: Double, lon: Double, kind: String) -> Unit = { _, _, _, _, _ -> },
    onCrossingClick: (id: String, name: String, lat: Double, lon: Double) -> Unit = { _, _, _, _ -> },
    onPoiClick: ((name: String, kind: String, lat: Double, lon: Double) -> Unit)? = null,
    onRealtimeTrainClick: (JrEastRealtimeManager.RealtimeJrTrain) -> Unit = {},
    onRealtimeBusClick: (
        vehicleId: String,
        vehicleLabel: String,
        lineName: String,
        headsign: String,
        delayMin: Int,
        statusSummary: String,
        currentStop: String,
        nextStop: String,
        expectedArr: String,
        tripNo: Long,
        lat: Double,
        lon: Double,
        operatorKey: String,
        operatorName: String
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onMapClick: (lat: Double, lon: Double) -> Unit = { _, _ -> },
    onMapLongClick: (lat: Double, lon: Double) -> Unit = { _, _ -> },
    onCameraIdle: ((lat: Double, lon: Double, zoom: Double) -> Unit)? = null
) {
    val context = LocalContext.current
    var mapState by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var userPannedAway by remember { mutableStateOf(false) }
    var userMovedMapAfterPinFocus by remember { mutableStateOf(false) }
    var lastAppliedOverlayBottomPadPx by remember { mutableIntStateOf(0) }
    var lastPinFocusKey by remember { mutableStateOf<String?>(null) }
    var keyPoiViewportKey by remember { mutableStateOf("") }

    val currentOnStationClick by rememberUpdatedState(onStationClick)
    val currentOnCrossingClick by rememberUpdatedState(onCrossingClick)
    val currentOnPoiClick by rememberUpdatedState(onPoiClick)
    val currentOnRealtimeTrainClick by rememberUpdatedState(onRealtimeTrainClick)
    val currentOnRealtimeBusClick by rememberUpdatedState(onRealtimeBusClick)
    val currentOnMapClick by rememberUpdatedState(onMapClick)
    val currentOnMapLongClick by rememberUpdatedState(onMapLongClick)
    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)
    val currentLocationTrackingMode by rememberUpdatedState(locationTrackingMode)
    val currentOnLocationTrackingModeChange by rememberUpdatedState(onLocationTrackingModeChange)
    var hasCenteredInitially by remember { mutableStateOf(false) }
    var isAppForeground by remember { mutableStateOf(true) }
    var foregroundResumeTick by remember { mutableIntStateOf(0) }
    var isLocationComponentReady by remember { mutableStateOf(false) }

    fun loadStyleForMap(map: MapLibreMap) {
        val downloaded = KantoPrefectures.getDownloadedList(context).map { it to KantoPrefectures.getFile(context, it) }
        val styleJson = offlineMultiStyleJson(
            downloadedPrefectures = downloaded,
            stationsGeoJson = stationsGeoJson,
            stationMinZoom = stationMinZoom,
            crossingsGeoJson = crossingsGeoJson,
            highlightCrossings = preferences.hobbyCrossingMode && preferences.hobbyHighlightCrossings
        )
        map.setStyle(Style.Builder().fromJson(styleJson).withPoiIcons(context)) { style ->
            loadedStyle = style
            runCatching { map.triggerRepaint() }
        }
    }

    val mapView = remember {
        MapLibre.getInstance(context)
        // TextureView モードを使用することで、Compose AndroidView 内でのバックグラウンド復帰・画面ロック解除・
        // ナビ中の動的パディング変更時に発生する SurfaceView 黒画面（EGLサーフェス消失）を根本防止する
        val mapOptions = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .localIdeographFontFamilyEnabled(false)
        MapView(context, mapOptions).also { view ->
            view.getMapAsync { map ->
                mapState = map
                loadStyleForMap(map)
                val downloaded = KantoPrefectures.getDownloadedList(context)
                val initialTarget = downloaded.find { it.id == "tokyo" }?.let { LatLng(it.centerLat, it.centerLon) }
                    ?: downloaded.firstOrNull()?.let { LatLng(it.centerLat, it.centerLon) }
                    ?: LatLng(35.67, 139.45)
                map.cameraPosition = CameraPosition.Builder()
                    .target(initialTarget)
                    .zoom(if (downloaded.isNotEmpty()) 9.5 else 11.0)
                    .build()

                // ユーザーが指で地図をドラッグ・操作した際に追従解除（現在地に戻るボタン表示）を検知
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        userPannedAway = true
                        userMovedMapAfterPinFocus = true
                    }
                }

                // コンパスウィジェットの設定（上部検索バー・クイックチップと被らない位置へ動的配置し、北上時は自動でフェードアウト）
                val density = context.resources.displayMetrics.density
                map.uiSettings.isCompassEnabled = true
                map.uiSettings.setCompassFadeFacingNorth(true)
                map.uiSettings.compassGravity = android.view.Gravity.TOP or android.view.Gravity.END
                map.uiSettings.setCompassMargins(0, (density * 168f).toInt(), (density * 14f).toInt(), 0)

                // 駅・バス停・踏切のマークまたは地図をタップしたときの処理
                map.addOnMapClickListener { latLng ->
                    val p = map.projection.toScreenLocation(latLng)
                    val area = RectF(p.x - 40f, p.y - 40f, p.x + 40f, p.y + 40f)

                    // 0a. 趣味モード: JR東日本 リアルタイム列車のタップ判定
                    val trainFeature = map.queryRenderedFeatures(
                        area,
                        "realtime-jr-trains-symbol",
                        "realtime-jr-trains-label",
                        "realtime-jr-trains-delay-ring"
                    ).firstOrNull()
                    if (trainFeature != null) {
                        val geom = trainFeature.geometry()
                        val tLat = if (geom is org.maplibre.geojson.Point) geom.latitude() else latLng.latitude
                        val tLon = if (geom is org.maplibre.geojson.Point) geom.longitude() else latLng.longitude
                        val fromSt = trainFeature.getStringProperty("fromStation") ?: ""
                        val toSt = trainFeature.getStringProperty("toStation") ?: ""
                        currentOnRealtimeTrainClick(
                            JrEastRealtimeManager.RealtimeJrTrain(
                                id = trainFeature.getStringProperty("id") ?: "",
                                trainNumber = trainFeature.getStringProperty("trainNumber") ?: "",
                                lineName = trainFeature.getStringProperty("lineName") ?: "",
                                lineColorHex = trainFeature.getStringProperty("lineColor") ?: "#10B981",
                                iconKey = trainFeature.getStringProperty("iconKey") ?: "chuo_rapid",
                                lat = tLat,
                                lon = tLon,
                                delayMinutes = runCatching { trainFeature.getNumberProperty("delayMin").toInt() }.getOrDefault(0),
                                cars = runCatching { trainFeature.getNumberProperty("cars").toInt() }.getOrDefault(0),
                                fromStationName = fromSt,
                                toStationName = toSt,
                                destinationName = trainFeature.getStringProperty("destName") ?: "",
                                sectionText = trainFeature.getStringProperty("sectionText") ?: "",
                                isRunningBetweenStations = fromSt.isNotBlank() && toSt.isNotBlank(),
                                sectionProgress = runCatching { trainFeature.getNumberProperty("sectionProgress").toFloat() }.getOrDefault(-1f),
                                nextStationName = (trainFeature.getStringProperty("nextStation") ?: "").ifBlank { toSt },
                                prevDepTimeText = trainFeature.getStringProperty("prevDepText") ?: "",
                                nextArrTimeText = trainFeature.getStringProperty("nextArrText") ?: "",
                                positionDetailText = trainFeature.getStringProperty("positionDetail") ?: ""
                            )
                        )
                        return@addOnMapClickListener true
                    }

                    // 0. 西東京バス リアルタイム走行車両のタップ判定
                    val busFeature = map.queryRenderedFeatures(
                        area,
                        "realtime-buses-symbol",
                        "realtime-buses-label"
                    ).firstOrNull()
                    if (busFeature != null) {
                        val geom = busFeature.geometry()
                        val bLat: Double
                        val bLon: Double
                        if (geom is org.maplibre.geojson.Point) {
                            bLat = geom.latitude()
                            bLon = geom.longitude()
                        } else {
                            bLat = latLng.latitude
                            bLon = latLng.longitude
                        }
                        val vId = busFeature.getStringProperty("vehicle_id") ?: ""
                        val vLabel = busFeature.getStringProperty("vehicle_label") ?: vId
                        val opKey = busFeature.getStringProperty("operator_key") ?: MultiBusRealtimeManager.OP_NISHITOKYO
                        val opName = busFeature.getStringProperty("operator_name") ?: "西東京バス"
                        val lName = busFeature.getStringProperty("line_name") ?: opName
                        val hs = busFeature.getStringProperty("headsign") ?: ""
                        val dMin = runCatching { busFeature.getNumberProperty("delay_min")?.toInt() ?: 0 }.getOrDefault(0)
                        val summary = busFeature.getStringProperty("status_summary") ?: ""
                        val curStop = busFeature.getStringProperty("current_stop") ?: ""
                        val nxtStop = busFeature.getStringProperty("next_stop") ?: ""
                        val expArr = busFeature.getStringProperty("expected_arr") ?: ""
                        val tNo = runCatching { busFeature.getNumberProperty("trip_no")?.toLong() ?: 0L }.getOrDefault(0L)
                        currentOnRealtimeBusClick(vId, vLabel, lName, hs, dMin, summary, curStop, nxtStop, expArr, tNo, bLat, bLon, opKey, opName)
                        return@addOnMapClickListener true
                    }

                    // 1. 踏切のタップ判定（趣味モード時・名称未設定踏切含む）
                    val protoLayers = KantoPrefectures.nationalList.flatMap { listOf("protomaps-crossings-symbol-${it.id}", "protomaps-crossings-circle-${it.id}") }.toTypedArray()
                    val crossingLayers = arrayOf("crossings-highlight-symbol", "crossings-highlight-circle", *protoLayers)
                    val crossingFeature = map.queryRenderedFeatures(area, *crossingLayers).firstOrNull()
                    if (crossingFeature != null) {
                        val geom = crossingFeature.geometry()
                        val pLat: Double
                        val pLon: Double
                        if (geom is org.maplibre.geojson.Point) {
                            pLat = geom.latitude()
                            pLon = geom.longitude()
                        } else {
                            pLat = latLng.latitude
                            pLon = latLng.longitude
                        }
                        val rawId = crossingFeature.getStringProperty("id")
                        val cId = if (!rawId.isNullOrBlank()) rawId else String.format(java.util.Locale.US, "crossing_%.5f_%.5f", pLat, pLon)
                        val rawName = crossingFeature.getStringProperty("name")
                        val cName = if (!rawName.isNullOrBlank()) rawName else "（名称未設定の踏切）"
                        currentOnCrossingClick(cId, cName, pLat, pLon)
                        return@addOnMapClickListener true
                    }

                    // 2. 駅・バス停のタップ判定（タップ座標に最も近いアイコンを優先判定）
                    val candidateFeatures = map.queryRenderedFeatures(area, "stations-rail", "stations")
                    val feature = candidateFeatures.minByOrNull { feat ->
                        val geom = feat.geometry()
                        if (geom is org.maplibre.geojson.Point) {
                            val sp = map.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(geom.latitude(), geom.longitude()))
                            Math.hypot((sp.x - p.x).toDouble(), (sp.y - p.y).toDouble())
                        } else {
                            Double.MAX_VALUE
                        }
                    } ?: candidateFeatures.firstOrNull()
                    val id = feature?.getStringProperty("id") ?: ""
                    val name = feature?.getStringProperty("name")
                    val kind = feature?.getStringProperty("kind") ?: ""
                    if (name != null) {
                        val geom = feature.geometry()
                        val sLat: Double
                        val sLon: Double
                        if (geom is org.maplibre.geojson.Point) {
                            sLat = geom.latitude()
                            sLon = geom.longitude()
                        } else {
                            sLat = latLng.latitude
                            sLon = latLng.longitude
                        }
                        currentOnStationClick(id, name, sLat, sLon, kind)
                        true
                    } else {
                        // 3. 地図上の施設・ランドマークピンのタップ判定（タップでスポット概要＆経路カードを表示）
                        val poiClickHandler = currentOnPoiClick
                        val poiLayers = buildList {
                            add("key-pois-symbols")
                            for (pref in KantoPrefectures.nationalList) {
                                add("pois-symbols-${pref.id}")
                            }
                        }.toTypedArray()
                        val poiFeature = if (poiClickHandler != null) {
                            map.queryRenderedFeatures(area, *poiLayers)
                                .filter { !it.getStringProperty("name").isNullOrBlank() }
                                .minByOrNull { feat ->
                                    val geom = feat.geometry()
                                    if (geom is org.maplibre.geojson.Point) {
                                        val sp = map.projection.toScreenLocation(
                                            org.maplibre.android.geometry.LatLng(geom.latitude(), geom.longitude())
                                        )
                                        Math.hypot((sp.x - p.x).toDouble(), (sp.y - p.y).toDouble())
                                    } else {
                                        Double.MAX_VALUE
                                    }
                                }
                        } else null

                        val poiName = poiFeature?.getStringProperty("name")?.trim()
                        if (poiClickHandler != null && !poiName.isNullOrBlank()) {
                            val geom = poiFeature.geometry()
                            val pLat = if (geom is org.maplibre.geojson.Point) geom.latitude() else latLng.latitude
                            val pLon = if (geom is org.maplibre.geojson.Point) geom.longitude() else latLng.longitude
                            val poiKind = poiFeature.getStringProperty("kind")
                                ?: poiFeature.getStringProperty("pmap:kind")
                                ?: ""
                            poiClickHandler(poiName, poiKind, pLat, pLon)
                            true
                        } else {
                            currentOnMapClick(latLng.latitude, latLng.longitude)
                            false
                        }
                    }
                }

                // 地図を長押ししたときの処理(目的地設定など)
                map.addOnMapLongClickListener { latLng ->
                    currentOnMapLongClick(latLng.latitude, latLng.longitude)
                    true
                }

                // カメラ停止時の通知（未ダウンロード地域の検知＋中低ズーム用コンビニ・商業施設POI更新）
                map.addOnCameraIdleListener {
                    val target = map.cameraPosition.target
                    val zoom = map.cameraPosition.zoom
                    if (target != null) {
                        currentOnCameraIdle?.invoke(target.latitude, target.longitude, zoom)
                    }
                    runCatching {
                        val b = map.projection.visibleRegion.latLngBounds
                        val qz = (zoom * 4.0).roundToInt()
                        val qs = (b.latitudeSouth * 200.0).roundToInt()
                        val qw = (b.longitudeWest * 200.0).roundToInt()
                        val qn = (b.latitudeNorth * 200.0).roundToInt()
                        val qe = (b.longitudeEast * 200.0).roundToInt()
                        keyPoiViewportKey = "$qz:$qs:$qw:$qn:$qe"
                    }
                }
            }
        }
    }

    val appearance = remember(loadedStyle) { loadedStyle?.let { MapAppearance(it) } }
    LaunchedEffect(loadedStyle, keyPoiViewportKey) {
        val style = loadedStyle ?: return@LaunchedEffect
        val map = mapState ?: return@LaunchedEffect
        val source = style.getSourceAs<GeoJsonSource>("key-pois") ?: return@LaunchedEffect
        val zoom = map.cameraPosition.zoom
        val bounds = runCatching { map.projection.visibleRegion.latLngBounds }.getOrNull() ?: return@LaunchedEffect
        val geoJson = withContext(Dispatchers.IO) {
            PoiDatabase.open(context)?.queryViewportKeyPoisGeoJson(
                southLat = bounds.latitudeSouth,
                westLon = bounds.longitudeWest,
                northLat = bounds.latitudeNorth,
                eastLon = bounds.longitudeEast,
                zoom = zoom
            ) ?: """{"type":"FeatureCollection","features":[]}"""
        }
        runCatching { source.setGeoJson(geoJson) }
    }
    LaunchedEffect(loadedStyle, stationsGeoJson) {
        loadedStyle?.getSourceAs<GeoJsonSource>("stations")?.setGeoJson(stationsGeoJson)
    }
    LaunchedEffect(loadedStyle, crossingsGeoJson) {
        if (crossingsGeoJson != null) {
            loadedStyle?.getSourceAs<GeoJsonSource>("crossings")?.setGeoJson(crossingsGeoJson)
        }
    }
    LaunchedEffect(loadedStyle, realtimeBusesGeoJson, realtimeBusesTick) {
        val style = loadedStyle
        if (style != null && realtimeBusesGeoJson != null) {
            runCatching {
                // 各事業者アイコンが未登録なら個別に登録（PoiMapIcons側で一部のみ登録済みでも確実に補完）
                if (style.getImage("bus-emoji-ontime") == null) {
                    style.addImage("bus-emoji-ontime", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = false, accentColorHex = "#C0262D"))
                }
                if (style.getImage("bus-emoji-delayed") == null) {
                    style.addImage("bus-emoji-delayed", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = true, accentColorHex = "#C0262D"))
                }
                if (style.getImage("bus-emoji-keio-ontime") == null) {
                    style.addImage("bus-emoji-keio-ontime", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = false, accentColorHex = "#0052A5"))
                }
                if (style.getImage("bus-emoji-keio-delayed") == null) {
                    style.addImage("bus-emoji-keio-delayed", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = true, accentColorHex = "#0052A5"))
                }
                if (style.getImage("bus-emoji-kanachu-ontime") == null) {
                    style.addImage("bus-emoji-kanachu-ontime", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = false, accentColorHex = "#EA580C"))
                }
                if (style.getImage("bus-emoji-kanachu-delayed") == null) {
                    style.addImage("bus-emoji-kanachu-delayed", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = true, accentColorHex = "#EA580C"))
                }
                if (style.getImage("bus-emoji") == null) {
                    style.addImage("bus-emoji", RealtimeBusMarkerHelper.createPlainBusEmojiBitmap(context))
                }
            }
            style.getSourceAs<GeoJsonSource>("realtime-buses")?.setGeoJson(realtimeBusesGeoJson)
        }
    }
    val prevTrainCoords = remember { HashMap<String, Pair<Double, Double>>() }
    LaunchedEffect(loadedStyle, realtimeTrainsList, realtimeTrainsTick, isAppForeground, mapVisible, pauseBackgroundAnimations, preferences.batterySaverMode) {
        val style = loadedStyle ?: return@LaunchedEffect
        val source = style.getSourceAs<GeoJsonSource>("realtime-jr-trains") ?: return@LaunchedEffect
        if (!isAppForeground || !mapVisible || pauseBackgroundAnimations) return@LaunchedEffect

        if (realtimeTrainsList.isEmpty()) {
            prevTrainCoords.clear()
            runCatching { source.setGeoJson("""{"type":"FeatureCollection","features":[]}""") }
            return@LaunchedEffect
        }

        // 鉄道ナビと同じ実車正面アイコン（TrainFrontIconResolver）をスタイルへ登録（初回のみ）
        if (style.getImage("train-front-chuo_rapid") == null) {
            val jrKeys = listOf(
                "yamanote", "chuo_rapid", "chuo_main_211", "chuo_e353", "chuo_sobu_local",
                "sobu_yokosuka_rapid", "keihin_tohoku", "shonan_tokaido", "saikyo_kawagoe",
                "yokohama", "nambu", "musashino", "keiyo", "hachiko_south", "hachiko_north",
                "sagami", "tsurumi", "boso_209", "boso_e131", "joban_e531",
                "joban_rapid_e231", "joban_local_e233", "joban_e657", "suigun_e130",
                "nikko_e131", "ryomo_211", "sotetsu_12000", "sotetsu_20000", "rinkai_70000"
            )
            for (k in jrKeys) {
                val imgName = "train-front-$k"
                if (style.getImage(imgName) == null) {
                    val bmp = TrainFrontIconResolver.loadBitmap(context, k)
                    if (bmp != null) {
                        runCatching { style.addImage(imgName, bmp) }
                    }
                }
            }
        }

        // 各列車の不変プロパティ(JsonObject)を1回だけ構築
        val trainMetaList = withContext(Dispatchers.Default) {
            realtimeTrainsList.map { t ->
                val props = com.google.gson.JsonObject().apply {
                    addProperty("id", t.id)
                    addProperty("trainNumber", t.trainNumber)
                    addProperty("lineName", t.lineName)
                    addProperty("lineColor", t.lineColorHex)
                    addProperty("iconKey", t.iconKey)
                    addProperty("iconImage", "train-front-${t.iconKey}")
                    addProperty("delayMin", t.delayMinutes)
                    addProperty("isDelayed", t.delayMinutes >= 1)
                    addProperty("cars", t.cars)
                    addProperty("fromStation", t.fromStationName)
                    addProperty("toStation", t.toStationName)
                    addProperty("nextStation", t.nextStationName)
                    addProperty("destName", t.destinationName)
                    addProperty("sectionText", t.sectionText)
                    addProperty("positionDetail", t.positionDetailText)
                    addProperty("prevDepText", t.prevDepTimeText)
                    addProperty("nextArrText", t.nextArrTimeText)
                    addProperty("sectionProgress", t.sectionProgress)
                    addProperty("label", if (t.delayMinutes >= 1) "${t.trainNumber} +${t.delayMinutes}m" else t.trainNumber)
                }
                Pair(t, props)
            }
        }

        // 初回フレームは即座に表示して開始座標を記録
        if (prevTrainCoords.isEmpty()) {
            val features = ArrayList<org.maplibre.geojson.Feature>(trainMetaList.size)
            for ((t, props) in trainMetaList) {
                features.add(
                    org.maplibre.geojson.Feature.fromGeometry(
                        org.maplibre.geojson.Point.fromLngLat(t.lon, t.lat),
                        props
                    )
                )
                prevTrainCoords[t.id] = Pair(t.lat, t.lon)
            }
            runCatching { source.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(features)) }
            return@LaunchedEffect
        }

        // 画面表示領域内の列車を優先描画してMapLibreのGeoJSONワーカースレッド負荷を極小化し、
        // 5秒周期を約15fps（65ms間隔）でカクつきなく滑らかに連続移動させる
        val startMap = HashMap<String, Pair<Double, Double>>(prevTrainCoords)
        val durationMs = 4_900.0
        val startMs = android.os.SystemClock.uptimeMillis()

        while (true) {
            val elapsedMs = (android.os.SystemClock.uptimeMillis() - startMs).toDouble()
            val frac = (elapsedMs / durationMs).coerceIn(0.0, 1.0)

            // 現在の地図表示範囲を取得（少し広めのマージン付き）。全関東広域時は全列車を描画。
            val visibleBounds = runCatching { mapState?.projection?.visibleRegion?.latLngBounds }.getOrNull()
            val latMargin = if (visibleBounds != null) (visibleBounds.latitudeSpan * 0.35).coerceAtLeast(0.02) else 0.0
            val lonMargin = if (visibleBounds != null) (visibleBounds.longitudeSpan * 0.35).coerceAtLeast(0.02) else 0.0
            val minLat = (visibleBounds?.latitudeSouth ?: -90.0) - latMargin
            val maxLat = (visibleBounds?.latitudeNorth ?: 90.0) + latMargin
            val minLon = (visibleBounds?.longitudeWest ?: -180.0) - lonMargin
            val maxLon = (visibleBounds?.longitudeEast ?: 180.0) + lonMargin

            val features = ArrayList<org.maplibre.geojson.Feature>(64)
            for ((t, props) in trainMetaList) {
                val prev = startMap[t.id]
                val curLat: Double
                val curLon: Double
                if (prev != null &&
                    kotlin.math.abs(t.lat - prev.first) < 0.025 &&
                    kotlin.math.abs(t.lon - prev.second) < 0.025
                ) {
                    curLat = prev.first + (t.lat - prev.first) * frac
                    curLon = prev.second + (t.lon - prev.second) * frac
                } else {
                    curLat = t.lat
                    curLon = t.lon
                }
                prevTrainCoords[t.id] = Pair(curLat, curLon)

                if (visibleBounds == null || (curLat in minLat..maxLat && curLon in minLon..maxLon)) {
                    features.add(
                        org.maplibre.geojson.Feature.fromGeometry(
                            org.maplibre.geojson.Point.fromLngLat(curLon, curLat),
                            props
                        )
                    )
                }
            }
            runCatching { source.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(features)) }

            if (frac >= 1.0) break
            // 画面内列車数・省電力設定に応じて更新間隔を自動調整（CPU/GPU負荷を抑制）
            val frameDelayMs = if (preferences.batterySaverMode) {
                when {
                    features.size <= 60 -> 250L
                    features.size <= 160 -> 350L
                    else -> 500L
                }
            } else {
                when {
                    features.size <= 60 -> 120L  // 約8fps（滑らかかつ省電力）
                    features.size <= 160 -> 180L // 約5.5fps
                    else -> 250L                 // 関東全域表示時でも低負荷
                }
            }
            kotlinx.coroutines.delay(frameDelayMs)
        }
    }
    LaunchedEffect(loadedStyle, destinationPoint, destinationName) {
        loadedStyle?.getSourceAs<GeoJsonSource>("destination")?.setGeoJson(destinationGeoJson(destinationPoint, destinationName))
    }
    LaunchedEffect(preferences.hobbyCrossingMode, preferences.hobbyHighlightCrossings) {
        val map = mapState ?: return@LaunchedEffect
        loadStyleForMap(map)
    }
    // ピン留め・POI/踏切タップ・検索結果選択時: 下部カードと被らないよう、カードより上の可視エリア中央へ滑らかに移動
    LaunchedEffect(
        targetCameraPoint,
        targetCameraRequestId,
        bottomOverlayInsetPx,
        expectBottomOverlay,
        followMode,
        routeOverlay,
        mapState
    ) {
        val map = mapState ?: return@LaunchedEffect
        if (followMode || routeOverlay != null) {
            lastAppliedOverlayBottomPadPx = 0
            lastPinFocusKey = null
            return@LaunchedEffect
        }

        val target = targetCameraPoint
        // 下部カードが閉じた時は、画面上の見た目位置を維持したままカメラ余白を(0,0,0,0)へ戻す（ガクつき防止）
        if (target == null && bottomOverlayInsetPx <= 0 && !expectBottomOverlay) {
            lastPinFocusKey = null
            if (lastAppliedOverlayBottomPadPx > 0) {
                lastAppliedOverlayBottomPadPx = 0
                runCatching {
                    val vw = mapView.width
                    val vh = mapView.height
                    if (vw > 0 && vh > 0) {
                        val visualCenter = map.projection.fromScreenLocation(PointF(vw / 2f, vh / 2f))
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder(map.cameraPosition)
                                    .target(visualCenter)
                                    .padding(0.0, 0.0, 0.0, 0.0)
                                    .build()
                            )
                        )
                    } else {
                        map.setPadding(0, 0, 0, 0)
                    }
                }
            }
            return@LaunchedEffect
        }

        if (target == null) return@LaunchedEffect

        val focusKey = "${target.first}:${target.second}:$targetCameraRequestId"
        val isNewFocus = (focusKey != lastPinFocusKey)
        if (isNewFocus) {
            userMovedMapAfterPinFocus = false
        } else if (userMovedMapAfterPinFocus) {
            // ユーザーが自分で地図をドラッグした後は、カード高さ変化だけでカメラを奪わない
            return@LaunchedEffect
        }

        val screenDensity = context.resources.displayMetrics.density
        val vh = mapView.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        // 初回カード表示直後（レイアウト計測前の1フレーム）だけ短く待って実測高さを優先利用
        if (expectBottomOverlay && bottomOverlayInsetPx <= 0) {
            delay(60)
        }
        val effectiveOverlayPx = when {
            bottomOverlayInsetPx > 0 -> bottomOverlayInsetPx
            expectBottomOverlay -> (vh * 0.44f).toInt()
            else -> 0
        }
        val topInsetPx = if (effectiveOverlayPx > 0) (screenDensity * 48f).toInt() else 0
        val (topPad, bottomPad) = computePinFocusCameraInsets(
            viewHeightPx = vh,
            topInsetPx = topInsetPx,
            bottomOverlayPx = effectiveOverlayPx,
            density = screenDensity
        )

        // 同一ターゲットで余白差分が微小(< 24px)なら再アニメーションしない
        if (!isNewFocus && abs(bottomPad.toInt() - lastAppliedOverlayBottomPadPx) < 24) {
            return@LaunchedEffect
        }

        lastPinFocusKey = focusKey
        lastAppliedOverlayBottomPadPx = bottomPad.toInt()

        val curCam = map.cameraPosition
        val targetZoom = if (targetCameraPreserveZoom) {
            curCam.zoom
        } else {
            maxOf(curCam.zoom, 15.5)
        }
        val durationMs = if (isNewFocus) 450 else 280
        runCatching {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder(curCam)
                        .target(LatLng(target.first, target.second))
                        .zoom(targetZoom)
                        .padding(0.0, topPad, 0.0, bottomPad)
                        .build()
                ),
                durationMs
            )
        }
    }
    LaunchedEffect(appearance, darkTheme, preferences.showPoiNames, preferences.showPoiIcons) {
        appearance?.apply(darkTheme, preferences)
    }

    LaunchedEffect(mapReloadKey) {
        val map = mapState ?: return@LaunchedEffect
        if (mapReloadKey > 0) {
            loadStyleForMap(map)
        }
    }

    // 位置情報が許可され、地図のスタイルも読み込まれたら、現在地マークを出して初回のみ現在地へ寄る
    LaunchedEffect(mapState, loadedStyle, locationGranted, isAppForeground, mapVisible, followMode, preferences.batterySaverMode) {
        val map = mapState
        val style = loadedStyle
        if (map == null || style == null) return@LaunchedEffect
        val lc = map.locationComponent
        val shouldShowPassiveDot = locationGranted && isAppForeground && mapVisible && !followMode
        if (!shouldShowPassiveDot) {
            if (!followMode && lc.isLocationComponentActivated) {
                runCatching { lc.isLocationComponentEnabled = false }
            }
            return@LaunchedEffect
        }

        enableLocationMarker(
            context = context,
            map = map,
            style = style,
            batterySaverMode = preferences.batterySaverMode,
            trackingMode = currentLocationTrackingMode
        )
        isLocationComponentReady = lc.isLocationComponentActivated
        if (hasCenteredInitially) return@LaunchedEffect

        // 最初の位置が取れるまで待つ(0.5秒 × 60回 = 最大約30秒)
        repeat(60) {
            if (hasCenteredInitially || followMode) return@LaunchedEffect
            val loc = map.locationComponent.lastKnownLocation
            if (loc != null) {
                hasCenteredInitially = true
                val inMapArea = KantoPrefectures.isInAnyDownloadedArea(context, loc.latitude, loc.longitude)
                if (inMapArea) {
                    map.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            LatLng(loc.latitude, loc.longitude),
                            START_ZOOM
                        ),
                        1000
                    )
                }
                return@LaunchedEffect
            }
            delay(500)
        }
    }

    // 時刻表シート等の前面シート表示中は、背面地図の60Hzコンパスアニメーションを一時停止して120HzスクロールにGPU/UIスレッドを専念させる
    LaunchedEffect(mapState, isLocationComponentReady, followMode, pauseBackgroundAnimations) {
        val map = mapState ?: return@LaunchedEffect
        val lc = map.locationComponent
        if (!followMode && lc.isLocationComponentActivated) {
            runCatching {
                lc.renderMode = if (pauseBackgroundAnimations) RenderMode.NORMAL else RenderMode.COMPASS
            }
        }
    }

    // ナビ中のビューポート余白設定（電車・バスLCD表示時はMapView自体がLCDの下に配置されるため上部余白は0、徒歩・自転車時は上部カード分を確保）
    val density = context.resources.displayMetrics.density
    val localDensity = LocalDensity.current
    val effectiveTopPadPx = if (followMode && !isTrainNav) navTopInsetPx else 0
    val effectiveBottomPadPx = if (followMode) {
        if (isTrainNav) (density * 28f).toInt() else navBottomInsetPx
    } else 0

    // ナビ中の3D傾け（45度・進行方向上）⇄ 従来の2D真上（0度・上から見た地図）切り替え状態（SharedPreferencesに保存）
    val navPrefs = remember {
        context.getSharedPreferences("map_nav_camera_prefs", Context.MODE_PRIVATE)
    }
    var is3DTiltWalkBike by remember {
        mutableStateOf(navPrefs.getBoolean("tilt_3d_walk_bike", true))
    }
    var is3DTiltTrain by remember {
        mutableStateOf(navPrefs.getBoolean("tilt_3d_train", false))
    }
    val is3DTiltEnabled = if (isTrainNav) is3DTiltTrain else is3DTiltWalkBike

    // 最新のパラメータをナビ描画ループ内からコルーチン再起動なしで直接参照するためのStateホルダー
    val currentFollowMode by rememberUpdatedState(followMode)
    val currentIsTrainNav by rememberUpdatedState(isTrainNav)
    val currentIs3DTiltEnabled by rememberUpdatedState(is3DTiltEnabled)
    val currentNavLocation by rememberUpdatedState(navLocation)
    val currentRouteOverlay by rememberUpdatedState(routeOverlay)
    val currentTopPadPx by rememberUpdatedState(effectiveTopPadPx)
    val currentBottomPadPx by rememberUpdatedState(effectiveBottomPadPx)
    val currentOnFollowLostChange by rememberUpdatedState(onFollowLostChange)
    val currentOnBearingChange by rememberUpdatedState(onBearingChange)
    val currentBatterySaverMode by rememberUpdatedState(preferences.batterySaverMode)
    val currentIsAppForeground by rememberUpdatedState(isAppForeground)
    val currentForegroundResumeTick by rememberUpdatedState(foregroundResumeTick)
    val currentMapVisible by rememberUpdatedState(mapVisible)

    val statusBarHeightPx = remember(context) {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) context.resources.getDimensionPixelSize(resId) else (density * 36f).roundToInt()
    }
    val (compassTopMarginPx, nav3dTopMarginPx) = computeCompassAnd3dTopMarginsPx(
        followMode = followMode,
        isTrainNav = isTrainNav,
        navTopInsetPx = navTopInsetPx,
        topOverlayInsetPx = topOverlayInsetPx,
        statusBarInsetPx = statusBarHeightPx,
        density = density
    )

    LaunchedEffect(mapState, loadedStyle, followMode, isTrainNav, navTopInsetPx, navBottomInsetPx, compassTopMarginPx) {
        val map = mapState ?: return@LaunchedEffect
        runCatching {
            map.setPadding(0, effectiveTopPadPx, 0, effectiveBottomPadPx)
            val rightMarginPx = (density * 14f).roundToInt()
            map.uiSettings.setCompassFadeFacingNorth(true)
            map.uiSettings.setCompassMargins(0, compassTopMarginPx, rightMarginPx, 0)
        }
    }

    // 通常地図での現在地追従（北上 / ヘディングアップ）が指ドラッグ等で解除されたら親UIのボタン状態へ即時同期
    DisposableEffect(mapState, loadedStyle, followMode, isLocationComponentReady) {
        val map = mapState
        val style = loadedStyle
        if (map == null || style == null || followMode || !isLocationComponentReady) {
            onDispose { }
        } else {
            val lc = map.locationComponent
            val trackingListener = object : OnCameraTrackingChangedListener {
                override fun onCameraTrackingDismissed() {
                    if (!currentFollowMode && currentLocationTrackingMode != MapLocationTrackingMode.FREE) {
                        currentOnLocationTrackingModeChange(MapLocationTrackingMode.FREE)
                    }
                }
                override fun onCameraTrackingChanged(currentMode: Int) {
                    if (!currentFollowMode && currentMode == CameraMode.NONE &&
                        currentLocationTrackingMode != MapLocationTrackingMode.FREE
                    ) {
                        currentOnLocationTrackingModeChange(MapLocationTrackingMode.FREE)
                    }
                }
            }
            runCatching {
                if (lc.isLocationComponentActivated) {
                    lc.addOnCameraTrackingChangedListener(trackingListener)
                }
            }
            onDispose {
                runCatching {
                    if (lc.isLocationComponentActivated) {
                        lc.removeOnCameraTrackingChangedListener(trackingListener)
                    }
                }
            }
        }
    }

    // =========================================================================
    // 省電力・適応型VSYNC同期ナビゲーションエンジン＆カスタム青丸パック
    // - 走行中は30fps（電車ナビは20fps / 省電力モード時は12〜15fps）、停車時は0fpsスリープ
    // - puckStateをCanvas描画フェーズのみ参照し、MapLibreMapView本体の再コンポーズを0回に抑制
    // =========================================================================
    val navTracker = remember { SmoothMapNavTracker() }
    val puckState = remember { NavPuckRenderState() }

    // ユーザーが指で地図をドラッグ・ズームしている最中も青丸が道路上の正確な位置に張り付くようOnCameraMoveで同期
    DisposableEffect(mapState, followMode) {
        val map = mapState
        val moveListener = MapLibreMap.OnCameraMoveListener {
            if (followMode && navTracker.isInitialized && map != null) {
                runCatching {
                    val pt = map.projection.toScreenLocation(LatLng(navTracker.displayLat, navTracker.displayLon))
                    puckState.screenX = pt.x
                    puckState.screenY = pt.y
                    val camBrg = map.cameraPosition.bearing
                    puckState.headingDeg = ((navTracker.displayBearing - camBrg + 360.0) % 360.0).toFloat()
                }
            }
        }
        map?.addOnCameraMoveListener(moveListener)
        onDispose {
            map?.removeOnCameraMoveListener(moveListener)
        }
    }

    // 「現在地に戻る / 向き追従切替」ボタンが押されたとき
    LaunchedEffect(recenterRequest) {
        if (recenterRequest == 0) return@LaunchedEffect
        val map = mapState ?: return@LaunchedEffect
        val style = loadedStyle
        val requestedMode = currentLocationTrackingMode
        if (style != null && locationGranted && !followMode) {
            runCatching {
                enableLocationMarker(
                    context = context,
                    map = map,
                    style = style,
                    batterySaverMode = preferences.batterySaverMode,
                    trackingMode = requestedMode
                )
            }
        }
        val lc = map.locationComponent
        val targetLoc = navLocation
            ?: runCatching { if (lc.isLocationComponentActivated) lc.lastKnownLocation else null }.getOrNull()
        val fallbackLatLon = if (targetLoc == null) lastKnownLatLon(context) else null
        val lat = if (navTracker.isInitialized) navTracker.displayLat else (targetLoc?.latitude ?: fallbackLatLon?.first)
        val lon = if (navTracker.isInitialized) navTracker.displayLon else (targetLoc?.longitude ?: fallbackLatLon?.second)

        userPannedAway = false
        onFollowLostChange(false)

        if (followMode && lat != null && lon != null) {
            val use3D = currentIs3DTiltEnabled
            val targetZoom = if (isTrainNav) 15.0 else 17.2
            val targetTilt = if (use3D) 45.0 else 0.0
            val targetBrg = if (use3D) navTracker.displayBearing else 0.0
            val (camLat, camLon) = if (use3D && !isTrainNav) {
                offsetLatLonMeters(lat, lon, targetBrg, 18.0)
            } else {
                Pair(lat, lon)
            }
            runCatching {
                map.setPadding(0, effectiveTopPadPx, 0, effectiveBottomPadPx)
                map.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(LatLng(camLat, camLon))
                            .zoom(targetZoom)
                            .tilt(targetTilt)
                            .bearing(targetBrg)
                            .padding(0.0, effectiveTopPadPx.toDouble(), 0.0, effectiveBottomPadPx.toDouble())
                            .build()
                    ),
                    400
                )
            }
            return@LaunchedEffect
        }

        // 通常地図（ナビなし徒歩移動対応）:
        // - FOLLOW_HEADING: 自分が向いている方向を地図の上にして追従（CameraMode.TRACKING_COMPASS）
        // - FOLLOW_NORTH / FREE: 現在地中心・北上へ戻して追従（CameraMode.TRACKING）
        if (lc.isLocationComponentActivated) {
            runCatching {
                lc.renderMode = RenderMode.COMPASS
                when (requestedMode) {
                    MapLocationTrackingMode.FOLLOW_HEADING -> {
                        val walkZoom = maxOf(map.cameraPosition.zoom, 16.4)
                        if (lat != null && lon != null && map.cameraPosition.zoom < 15.5) {
                            map.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), walkZoom),
                                450
                            )
                        }
                        lc.cameraMode = CameraMode.TRACKING_COMPASS
                    }
                    MapLocationTrackingMode.FOLLOW_NORTH -> {
                        lc.cameraMode = CameraMode.TRACKING
                        if (lat != null && lon != null) {
                            map.animateCamera(
                                CameraUpdateFactory.newCameraPosition(
                                    CameraPosition.Builder()
                                        .target(LatLng(lat, lon))
                                        .zoom(maxOf(map.cameraPosition.zoom, 15.8))
                                        .bearing(0.0)
                                        .tilt(0.0)
                                        .build()
                                ),
                                550
                            )
                        }
                    }
                    MapLocationTrackingMode.FREE -> {
                        lc.cameraMode = CameraMode.NONE
                        if (lat != null && lon != null) {
                            map.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(
                                    LatLng(lat, lon),
                                    maxOf(map.cameraPosition.zoom, START_ZOOM)
                                ),
                                700
                            )
                        }
                    }
                }
            }
        } else if (lat != null && lon != null) {
            runCatching {
                map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(
                        LatLng(lat, lon),
                        maxOf(map.cameraPosition.zoom, START_ZOOM)
                    ),
                    800
                )
            }
        }
    }

    // ナビ中: 単一の60fps(withFrameNanos)ループでカメラ・VSYNC同期カスタムパック・残りルート線を滑らかに駆動
    // ※ isTrainNav は内部で currentIsTrainNav を毎フレーム参照するためキーに含めない（徒歩⇄電車切替時のループ再起動・アイコン消失を防止）
    var wasFollowing by remember { mutableStateOf(false) }
    LaunchedEffect(followMode, mapState, loadedStyle, locationGranted) {
        val map = mapState ?: return@LaunchedEffect
        val style = loadedStyle ?: return@LaunchedEffect
        val lc = map.locationComponent

        if (followMode) {
            wasFollowing = true
            userPannedAway = false
            currentOnFollowLostChange(false)

            // ナビ中はMapLibre内部のLocationComponentの描画をOFFにし、1Hz GPS割り込みやGeoJSON非同期ズレによるピンのカクつきを完全遮断
            runCatching {
                if (lc.isLocationComponentActivated) {
                    lc.cameraMode = CameraMode.NONE
                    lc.isLocationComponentEnabled = false
                }
            }

            // マスターポリラインを登録
            val itinPts = NavigationState.itinerary?.legs?.flatMap { it.path }?.takeIf { it.size >= 2 }
            val overlayPts = currentRouteOverlay?.points?.takeIf { it.size >= 2 }
            val initPath = when {
                itinPts != null && overlayPts != null -> if (itinPts.size >= overlayPts.size) itinPts else overlayPts
                itinPts != null -> itinPts
                overlayPts != null -> overlayPts
                else -> emptyList()
            }
            if (initPath.size >= 2) {
                navTracker.setMasterPolyline(initPath)
            }

            // 初期位置シード
            val seedLoc = currentNavLocation
                ?: runCatching { if (lc.isLocationComponentActivated) lc.lastKnownLocation else null }.getOrNull()
                ?: lastKnownLatLon(context)?.let { (lat, lon) ->
                    android.location.Location("fallback").apply {
                        latitude = lat
                        longitude = lon
                    }
                }

            if (seedLoc != null && !navTracker.isInitialized) {
                navTracker.onLocationFix(
                    lat = seedLoc.latitude,
                    lon = seedLoc.longitude,
                    hasSpeed = seedLoc.hasSpeed(),
                    speedMps = if (seedLoc.hasSpeed()) seedLoc.speed.toDouble() else 0.0,
                    hasBearing = seedLoc.hasBearing(),
                    bearingDeg = if (seedLoc.hasBearing()) seedLoc.bearing.toDouble() else 0.0,
                    maxSnapMeters = if (isTrainNav) 800.0 else 95.0
                )
            }

            // カメラのチルト角・方位角・先読みオフセットの60fps補間状態（3D⇄2D切替時に60fpsで滑らかに遷移させる）
            val initUse3D = currentIs3DTiltEnabled
            var smoothCamTilt = if (initUse3D) 45.0 else 0.0
            var smoothCamBearing = if (initUse3D) navTracker.displayBearing else 0.0
            var smoothForwardOffsetM = if (initUse3D && !isTrainNav) 18.0 else 0.0

            val initialZoom = if (isTrainNav) 15.0 else 17.2
            if (navTracker.isInitialized) {
                val (initCamLat, initCamLon) = if (smoothForwardOffsetM > 0.1) {
                    offsetLatLonMeters(navTracker.displayLat, navTracker.displayLon, smoothCamBearing, smoothForwardOffsetM)
                } else {
                    Pair(navTracker.displayLat, navTracker.displayLon)
                }
                runCatching {
                    map.setPadding(0, currentTopPadPx, 0, currentBottomPadPx)
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder()
                                .target(LatLng(initCamLat, initCamLon))
                                .zoom(initialZoom)
                                .tilt(smoothCamTilt)
                                .bearing(smoothCamBearing)
                                .padding(0.0, currentTopPadPx.toDouble(), 0.0, currentBottomPadPx.toDouble())
                                .build()
                        )
                    )
                    val pt = map.projection.toScreenLocation(LatLng(navTracker.displayLat, navTracker.displayLon))
                    puckState.screenX = pt.x
                    puckState.screenY = pt.y
                    puckState.headingDeg = ((navTracker.displayBearing - map.cameraPosition.bearing + 360.0) % 360.0).toFloat()
                    puckState.visible = true
                }
            }

            var lastFrameNs = 0L
            var lastStatusReportMs = 0L
            var lastReportedBearing = Double.NaN
            var lastReportedFollowLost = false
            var lastRouteTrimMs = 0L
            var lastTrimmedS = -999.0
            var lastAppliedTop = -1
            var lastAppliedBottom = -1
            var lastSyncedItin: Itinerary? = NavigationState.itinerary
            var lastSyncedOverlayPts: List<Pair<Double, Double>>? = currentRouteOverlay?.points
            var lastCamLat = Double.NaN
            var lastCamLon = Double.NaN
            var lastCamZoom = Double.NaN
            var lastCamTilt = Double.NaN
            var lastCamBearing = Double.NaN
            var lastCamTopP = -1
            var lastCamBotP = -1
            var nextSleepMs = 33L
            var wasSuspendedInBg = false
            var lastSeenResumeTick = currentForegroundResumeTick
            val routeSource = runCatching { style.getSourceAs<GeoJsonSource>("route") }.getOrNull()

            while (currentFollowMode) {
                // バックグラウンド・画面OFF・他画面表示時はナビ描画ループを完全停止してCPU/GPU消費をゼロ化
                if (!currentIsAppForeground || !currentMapVisible) {
                    wasSuspendedInBg = true
                    lastFrameNs = 0L
                    delay(250L)
                    continue
                }
                // バックグラウンドや他画面から復帰した直後はカメラ・パディング・描画キャッシュを即座に無効化して強制再描画
                if (wasSuspendedInBg || currentForegroundResumeTick != lastSeenResumeTick) {
                    wasSuspendedInBg = false
                    lastSeenResumeTick = currentForegroundResumeTick
                    lastFrameNs = 0L
                    lastCamLat = Double.NaN
                    lastCamLon = Double.NaN
                    lastCamZoom = Double.NaN
                    lastCamTilt = Double.NaN
                    lastCamBearing = Double.NaN
                    lastAppliedTop = -1
                    lastAppliedBottom = -1
                    lastTrimmedS = -999.0
                    nextSleepMs = 0L
                    runCatching {
                        map.triggerRepaint()
                        mapView.invalidate()
                    }
                }
                if (nextSleepMs > 20L) {
                    delay(nextSleepMs - 8L)
                }
                withFrameNanos { frameNs ->
                    val dtSec = if (lastFrameNs == 0L) {
                        0.0167
                    } else {
                        ((frameNs - lastFrameNs) / 1_000_000_000.0).coerceIn(0.004, 0.08)
                    }
                    lastFrameNs = frameNs

                    val saverMode = currentBatterySaverMode

                    // パルスアニメーション位相を更新（省電力モード時は静的固定してCanvas再描画も抑制）
                    puckState.pulsePhase = if (saverMode) {
                        0.35f
                    } else {
                        ((frameNs / 1_000_000L) % 2200L).toFloat() / 2200f
                    }

                    // ルート再検索などで経路参照が変わった時だけマスターポリラインを再構築（毎フレーム・毎GPSのflatMap再確保を撤廃）
                    val curItin = NavigationState.itinerary
                    val curOverlayPts = currentRouteOverlay?.points
                    val itinChanged = curItin !== lastSyncedItin
                    val overlayOnlyChanged = curItin == null && curOverlayPts !== lastSyncedOverlayPts
                    if (itinChanged || overlayOnlyChanged) {
                        lastSyncedItin = curItin
                        lastSyncedOverlayPts = curOverlayPts
                        val latestItinPts = curItin?.legs?.flatMap { it.path }?.takeIf { it.size >= 2 }
                        val latestOverlayPts = curOverlayPts?.takeIf { it.size >= 2 }
                        val bestPts = latestItinPts ?: latestOverlayPts
                        if (bestPts != null && bestPts.size >= 2) {
                            navTracker.setMasterPolyline(bestPts)
                            lastTrimmedS = -999.0
                        }
                    }

                    // 最新のGPS位置を取り込み（同一座標なら内部で自動スキップされる）
                    val frameMs = frameNs / 1_000_000L
                    val rawFix = currentNavLocation
                    if (rawFix != null) {
                        navTracker.onLocationFix(
                            lat = rawFix.latitude,
                            lon = rawFix.longitude,
                            hasSpeed = rawFix.hasSpeed(),
                            speedMps = if (rawFix.hasSpeed()) rawFix.speed.toDouble() else 0.0,
                            hasBearing = rawFix.hasBearing(),
                            bearingDeg = if (rawFix.hasBearing()) rawFix.bearing.toDouble() else 0.0,
                            maxSnapMeters = if (currentIsTrainNav) 800.0 else 95.0,
                            nowMs = frameMs
                        )
                    }

                    if (navTracker.isInitialized) {
                        val lookAheadM = if (currentIsTrainNav) 70.0 else 22.0
                        navTracker.stepFrame(dtSec, lookAheadMeters = lookAheadM, nowMs = frameMs)

                        val dLat = navTracker.displayLat
                        val dLon = navTracker.displayLon

                        // 3D斜めモード ⇄ 従来の2D真上モードの目標値を決定しフレームレート非依存の指数平滑で滑らかに補間
                        val use3D = currentIs3DTiltEnabled
                        val desiredTilt = if (use3D) 45.0 else 0.0
                        val desiredBearing = if (use3D) navTracker.displayBearing else 0.0
                        val desiredForwardOffset = if (use3D && !currentIsTrainNav) 18.0 else 0.0

                        val camAlpha = (1.0 - exp(-dtSec * 8.5)).coerceIn(0.0, 1.0)
                        smoothCamTilt += (desiredTilt - smoothCamTilt) * camAlpha
                        smoothForwardOffsetM += (desiredForwardOffset - smoothForwardOffsetM) * camAlpha
                        val brgDelta = ((desiredBearing - smoothCamBearing + 540.0) % 360.0) - 180.0
                        smoothCamBearing = (smoothCamBearing + brgDelta * camAlpha + 360.0) % 360.0

                        val isCameraSettled = abs(desiredTilt - smoothCamTilt) < 0.12 &&
                            abs(brgDelta) < 0.18 &&
                            abs(desiredForwardOffset - smoothForwardOffsetM) < 0.15

                        // 1. カメラに実質的な変化がある時だけ moveCamera を呼ぶ（サブピクセル精度でカクつきを抑止しつつ、停車時は0fpsスリープ）
                        var cameraMovedThisFrame = false
                        if (!userPannedAway) {
                            val topP = currentTopPadPx
                            val botP = currentBottomPadPx
                            if (lastAppliedTop != topP || lastAppliedBottom != botP) {
                                runCatching { map.setPadding(0, topP, 0, botP) }
                                lastAppliedTop = topP
                                lastAppliedBottom = botP
                            }

                            val curCam = map.cameraPosition
                            val targetZoom = if (curCam.zoom < 13.0) {
                                if (currentIsTrainNav) 15.0 else 17.2
                            } else {
                                curCam.zoom
                            }

                            val (camLat, camLon) = if (smoothForwardOffsetM > 0.2) {
                                offsetLatLonMeters(dLat, dLon, smoothCamBearing, smoothForwardOffsetM)
                            } else {
                                Pair(dLat, dLon)
                            }

                            val brgChangeFromLast = if (lastCamBearing.isNaN()) 999.0 else {
                                abs(((smoothCamBearing - lastCamBearing + 540.0) % 360.0) - 180.0)
                            }
                            val needsCamUpdate = lastCamLat.isNaN() ||
                                abs(camLat - lastCamLat) > 1.0e-8 ||
                                abs(camLon - lastCamLon) > 1.0e-8 ||
                                abs(smoothCamTilt - lastCamTilt) > 0.05 ||
                                brgChangeFromLast > 0.05 ||
                                abs(targetZoom - lastCamZoom) > 0.005 ||
                                topP != lastCamTopP ||
                                botP != lastCamBotP

                            if (needsCamUpdate) {
                                val camPos = CameraPosition.Builder()
                                    .target(LatLng(camLat, camLon))
                                    .zoom(targetZoom)
                                    .tilt(smoothCamTilt)
                                    .bearing(smoothCamBearing)
                                    .padding(0.0, topP.toDouble(), 0.0, botP.toDouble())
                                    .build()
                                runCatching {
                                    map.moveCamera(CameraUpdateFactory.newCameraPosition(camPos))
                                }
                                lastCamLat = camLat
                                lastCamLon = camLon
                                lastCamZoom = targetZoom
                                lastCamTilt = smoothCamTilt
                                lastCamBearing = smoothCamBearing
                                lastCamTopP = topP
                                lastCamBotP = botP
                                cameraMovedThisFrame = true
                            }
                        } else {
                            // ユーザーが手動パン中: 復帰時に必ず再同期できるようカメラ記録をリセット
                            lastCamLat = Double.NaN
                        }

                        // 2. パック画面座標を同期（移動・収束中は毎フレーム正確に投影）
                        if (cameraMovedThisFrame || !puckState.visible || userPannedAway || navTracker.isMovingOrEasing) {
                            runCatching {
                                val screenPt = map.projection.toScreenLocation(LatLng(dLat, dLon))
                                puckState.screenX = screenPt.x
                                puckState.screenY = screenPt.y
                                val camBrg = map.cameraPosition.bearing
                                puckState.headingDeg = ((navTracker.displayBearing - camBrg + 360.0) % 360.0).toFloat()
                                puckState.visible = true
                            }
                        }

                        // 3. 電車・バス・徒歩・自転車すべてで、青いルート線の先端を現在地アイコンの正確な補間座標へ同期トリミング
                        //    （現在地が青線を通り越したり、1Hzの古いremainingPathでガクッと跳ねる現象を根本解消）
                        val nowMs = System.currentTimeMillis()
                        val trimIntervalMs = when {
                            saverMode -> 450L
                            currentIsTrainNav -> 180L
                            else -> 80L
                        }
                        val trimMinMeters = when {
                            saverMode -> 4.0
                            currentIsTrainNav -> 4.0
                            else -> 0.8
                        }
                        if (navTracker.isLockedOnPath && routeSource != null &&
                            (lastTrimmedS < 0.0 || (nowMs - lastRouteTrimMs >= trimIntervalMs && abs(navTracker.currentAlongMeters - lastTrimmedS) >= trimMinMeters))
                        ) {
                            lastRouteTrimMs = nowMs
                            lastTrimmedS = navTracker.currentAlongMeters
                            val trimmedJson = navTracker.buildTrimmedWalkRouteGeoJson()
                            if (trimmedJson != null) {
                                runCatching { routeSource.setGeoJson(trimmedJson) }
                            }
                        }

                        // 4. 親画面への方位/追従状態通知は変化時のみ（MapScreen全体の不要な再コンポーズを抑止）
                        if (nowMs - lastStatusReportMs >= 500L) {
                            lastStatusReportMs = nowMs
                            if (userPannedAway != lastReportedFollowLost) {
                                lastReportedFollowLost = userPannedAway
                                currentOnFollowLostChange(userPannedAway)
                            }
                            val curBrg = map.cameraPosition.bearing
                            val reportedDelta = if (lastReportedBearing.isNaN()) 999.0 else {
                                abs(((curBrg - lastReportedBearing + 540.0) % 360.0) - 180.0)
                            }
                            if (reportedDelta >= 1.5) {
                                lastReportedBearing = curBrg
                                currentOnBearingChange(curBrg)
                            }
                        }

                        val isStationary = !navTracker.isMovingOrEasing && !cameraMovedThisFrame
                        nextSleepMs = resolveNavFrameIntervalNs(
                            isTrainNav = currentIsTrainNav,
                            isStationary = isStationary,
                            isCameraSettled = isCameraSettled,
                            batterySaverMode = saverMode
                        ) / 1_000_000L
                    } else {
                        nextSleepMs = 150L
                    }
                }
            }
        } else {
            puckState.visible = false
            userPannedAway = false
            navTracker.reset()
            runCatching {
                map.setPadding(0, 0, 0, 0)
                val shouldEnableDot = locationGranted && isAppForeground && mapVisible
                if (shouldEnableDot) {
                    enableLocationMarker(
            context = context,
            map = map,
            style = style,
            batterySaverMode = preferences.batterySaverMode,
            trackingMode = currentLocationTrackingMode
        )
        isLocationComponentReady = lc.isLocationComponentActivated
                }
                if (lc.isLocationComponentActivated) {
                    lc.isLocationComponentEnabled = shouldEnableDot
                    lc.renderMode = RenderMode.COMPASS
                    lc.cameraMode = when (currentLocationTrackingMode) {
                        MapLocationTrackingMode.FREE -> CameraMode.NONE
                        MapLocationTrackingMode.FOLLOW_NORTH -> CameraMode.TRACKING
                        MapLocationTrackingMode.FOLLOW_HEADING -> CameraMode.TRACKING_COMPASS
                    }
                }
            }
            currentOnFollowLostChange(false)
            if (wasFollowing) {
                wasFollowing = false
                runCatching {
                    map.animateCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder(map.cameraPosition)
                                .bearing(0.0)
                                .tilt(0.0)
                                .build()
                        ),
                        500
                    )
                }
            }
        }
    }

    // ナビ中の「現在地 → 目標の停留所」の点線
    LaunchedEffect(loadedStyle, navLineJson) {
        val style = loadedStyle ?: return@LaunchedEffect
        val source = style.getSourceAs<GeoJsonSource>("nav-line") ?: return@LaunchedEffect
        source.setGeoJson(navLineJson ?: EMPTY_ROUTE_JSON)
    }

    // 経路が選ばれたとき: 線を描き、経路全体が(下のパネルに隠れずに)見えるように地図を動かす
    LaunchedEffect(loadedStyle, routeOverlay, followMode, isTrainNav) {
        val style = loadedStyle ?: return@LaunchedEffect
        val source = style.getSourceAs<GeoJsonSource>("route") ?: return@LaunchedEffect
        // ナビ追従中かつポリラインロック中は、60fpsトラッカー側で現在地アイコンと完全同期した先端トリミング青線を描画するため
        // 1Hzの古いremainingPathで青線を上書きしない（非追従時・未ロック時のみ全体GeoJSONをセット）
        if (!followMode || !navTracker.isLockedOnPath) {
            source.setGeoJson(routeOverlay?.geoJson ?: EMPTY_ROUTE_JSON)
        }
        val map = mapState
        if (!followMode && routeOverlay != null && map != null && routeOverlay.points.size >= 2) {
            try {
                map.setPadding(0, 0, 0, 0)
                val builder = LatLngBounds.Builder()
                for ((lat, lon) in routeOverlay.points) builder.include(LatLng(lat, lon))
                val metrics = context.resources.displayMetrics
                val pad = (32 * metrics.density).toInt()
                val bottom = (metrics.heightPixels * 0.5).toInt()
                map.animateCamera(
                    CameraUpdateFactory.newLatLngBounds(builder.build(), pad, pad, pad, bottom),
                    900
                )
            } catch (e: Exception) {
                // 範囲を作れなかったときは、地図を動かさない
            }
        }
    }

    // バックグラウンド・画面ロック解除からの復帰時に、GLサーフェス再生成＆スタイル喪失を自動検知して強制再描画
    LaunchedEffect(foregroundResumeTick, mapState) {
        if (foregroundResumeTick <= 0) return@LaunchedEffect
        val map = mapState ?: return@LaunchedEffect
        delay(120L)
        if (!currentIsAppForeground) return@LaunchedEffect
        val activeStyle = runCatching { map.style }.getOrNull()
        if (activeStyle == null || !activeStyle.isFullyLoaded || loadedStyle == null) {
            runCatching { loadStyleForMap(map) }
        }
        runCatching {
            map.triggerRepaint()
            mapView.requestLayout()
            mapView.invalidate()
        }
        delay(380L)
        if (!currentIsAppForeground) return@LaunchedEffect
        runCatching {
            map.triggerRepaint()
            mapView.invalidate()
        }
    }

    val lifecycle = remember(context) {
        var ctx: Context? = context
        var act: ComponentActivity? = null
        while (ctx != null) {
            if (ctx is ComponentActivity) {
                act = ctx
                break
            }
            ctx = (ctx as? android.content.ContextWrapper)?.baseContext
        }
        act?.lifecycle
    }
    DisposableEffect(lifecycle, mapView) {
        val lcState = MapViewLifecycleState()
        val appContext = context.applicationContext
        val memCallbacks = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) {}
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() {
                runCatching { mapView.onLowMemory() }
            }
            override fun onTrimMemory(level: Int) {
                @Suppress("DEPRECATION")
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                    level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
                ) {
                    runCatching { mapView.onLowMemory() }
                }
            }
        }
        runCatching { appContext.registerComponentCallbacks(memCallbacks) }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> {
                    lcState.handleCreate { runCatching { mapView.onCreate(null) } }
                }
                Lifecycle.Event.ON_START -> {
                    isAppForeground = true
                    lcState.handleStart(
                        onCreate = { runCatching { mapView.onCreate(null) } },
                        onStart = { runCatching { mapView.onStart() } }
                    )
                }
                Lifecycle.Event.ON_RESUME -> {
                    isAppForeground = true
                    val returningFromBg = lcState.handleResume(
                        onCreate = { runCatching { mapView.onCreate(null) } },
                        onStart = { runCatching { mapView.onStart() } },
                        onResume = { runCatching { mapView.onResume() } }
                    )
                    if (returningFromBg) {
                        foregroundResumeTick++
                        mapView.post {
                            runCatching {
                                mapState?.triggerRepaint()
                                mapView.invalidate()
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    lcState.handlePause { runCatching { mapView.onPause() } }
                }
                Lifecycle.Event.ON_STOP -> {
                    isAppForeground = false
                    lcState.handleStop(
                        onPause = { runCatching { mapView.onPause() } },
                        onStop = { runCatching { mapView.onStop() } }
                    )
                }
                Lifecycle.Event.ON_DESTROY -> {
                    lcState.handleDestroy(
                        onPause = { runCatching { mapView.onPause() } },
                        onStop = { runCatching { mapView.onStop() } },
                        onDestroy = { runCatching { mapView.onDestroy() } }
                    )
                }
                else -> {}
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            runCatching { appContext.unregisterComponentCallbacks(memCallbacks) }
            lcState.handleDestroy(
                onPause = { runCatching { mapView.onPause() } },
                onStop = { runCatching { mapView.onStop() } },
                onDestroy = { runCatching { mapView.onDestroy() } }
            )
        }
    }

    Box(modifier = modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // ナビ中にCanvas描画フェーズのみで現在地パックを描画（MapLibreMapView本体の再コンポーズをゼロ化）
        if (followMode) {
            SmoothNavPuckOverlay(
                puckState = puckState,
                isTrainNav = isTrainNav,
                modifier = Modifier.fillMaxSize()
            )
        }

        // ナビ中の「3D 斜め（現在の角度）」⇄「2D 真上（従来の上から見た地図）」ワンタップ切り替えボタン
        // コンパス（48dp）の真下に12dpの余白を空けて配置し、重なりを完全に防止
        if (followMode) {
            val topBtnOffsetDp = with(localDensity) { nav3dTopMarginPx.toDp() }
            Surface(
                onClick = {
                    val next3D = !is3DTiltEnabled
                    if (isTrainNav) {
                        is3DTiltTrain = next3D
                        navPrefs.edit().putBoolean("tilt_3d_train", next3D).apply()
                    } else {
                        is3DTiltWalkBike = next3D
                        navPrefs.edit().putBoolean("tilt_3d_walk_bike", next3D).apply()
                    }
                    // 手動スクロール中だった場合も即座に現在地追従へ復帰して新しい角度を適用
                    userPannedAway = false
                    currentOnFollowLostChange(false)
                },
                shape = RoundedCornerShape(14.dp),
                color = Color(0xF218202E),
                border = BorderStroke(
                    0.8.dp,
                    if (is3DTiltEnabled) Color(0xFF38BDF8) else Color(0xFF475569)
                ),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = topBtnOffsetDp, end = 14.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (is3DTiltEnabled) "📐" else "🗺️",
                            fontSize = 12.sp
                        )
                        Text(
                            text = if (is3DTiltEnabled) "3D 斜め" else "2D 真上",
                            color = if (is3DTiltEnabled) Color(0xFF38BDF8) else Color(0xFFF1F5F9),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (is3DTiltEnabled) "タップで真上へ" else "タップで斜めへ",
                        color = Color(0xFF94A3B8),
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
            }
        }
    }
}

/**
 * 60fpsでmoveCameraと同一フレーム内に直接Canvas描画される現在地パック
 * - 電車ナビ時: 乗車中の路線カラー帯・前面ガラス・ヘッドライト・パンタグラフを備えた立体ミニ電車アイコン
 * - 徒歩・自転車ナビ時: Googleマップ風・現在地ブルーパック
 */
@Composable
private fun SmoothNavPuckOverlay(
    puckState: NavPuckRenderState,
    isTrainNav: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val itin = NavigationState.itinerary
    val guidance = NavigationState.guidance
    val activeTransitLeg = remember(itin, guidance?.title, guidance?.subtitle, guidance?.kind) {
        val legs = itin?.legs ?: emptyList()
        val transitLegs = legs.filter { !it.isWalk && it.lineName != "自転車" }
        val gTitle = guidance?.title.orEmpty()
        val gSub = guidance?.subtitle.orEmpty()
        val gCombined = "$gTitle $gSub"
        val matchedByGuidance = if (gCombined.isNotBlank()) {
            transitLegs.firstOrNull { leg ->
                leg.lineName.isNotBlank() && gCombined.contains(leg.lineName)
            } ?: transitLegs.firstOrNull { leg ->
                (leg.fromName.isNotBlank() && gCombined.contains(leg.fromName)) ||
                    (leg.toName.isNotBlank() && gCombined.contains(leg.toName))
            }
        } else null
        val now = LocalDateTime.now()
        matchedByGuidance
            ?: transitLegs.firstOrNull { leg ->
                leg.arrTime == null || now.isBefore(leg.arrTime.plusMinutes(2))
            }
            ?: transitLegs.firstOrNull()
    }
    // 電車・バス乗車中または駅待機中（初回フレームの isTrainNav 未反映時でも NavigationState.guidance から即時判定）
    val showTrainPuck = isTrainNav ||
        guidance?.kind == GuidanceKind.RIDE ||
        (guidance?.kind == GuidanceKind.WAIT && activeTransitLeg != null)
    val trainFrontIconKey = remember(
        showTrainPuck,
        activeTransitLeg?.lineName,
        activeTransitLeg?.operatorLabel,
        activeTransitLeg?.trainType,
        activeTransitLeg?.headsign,
        activeTransitLeg?.fromName,
        activeTransitLeg?.toName,
        activeTransitLeg?.intermediateStops
    ) {
        if (!showTrainPuck || activeTransitLeg == null) {
            null
        } else if (isBusTransitLeg(activeTransitLeg)) {
            TrainFrontIconResolver.resolveBusIconKey("", "${activeTransitLeg.operatorLabel} ${activeTransitLeg.lineName}")
        } else {
            TrainFrontIconResolver.resolveIconKey(activeTransitLeg)
        }
    }
    val trainFrontImage = remember(trainFrontIconKey) {
        trainFrontIconKey?.let { key ->
            TrainFrontIconResolver.loadBitmap(context, key)?.asImageBitmap()
        }
    }
    val trainAccentColor = remember(activeTransitLeg?.lineColor, activeTransitLeg?.lineName) {
        val rawColor = activeTransitLeg?.lineColor ?: 0L
        if (rawColor != 0L) {
            Color(rawColor.toInt() or -0x1000000)
        } else {
            val ln = activeTransitLeg?.lineName.orEmpty()
            when {
                ln.contains("中央") || ln.contains("青梅") || ln.contains("五日市") -> Color(0xFFEA580C)
                ln.contains("京王") -> Color(0xFFC6007A)
                ln.contains("常磐") || ln.contains("横須賀") || ln.contains("総武快速") -> Color(0xFF007AC0)
                ln.contains("山手") || ln.contains("横浜") || ln.contains("埼京") || ln.contains("八高") -> Color(0xFF16A34A)
                ln.contains("水郡") -> Color(0xFF15803D)
                ln.contains("総武") || ln.contains("南武") -> Color(0xFFEAB308)
                ln.contains("京浜東北") -> Color(0xFF0284C7)
                ln.contains("つくばエクスプレス") || ln.contains("鹿島臨海") -> Color(0xFFDC2626)
                else -> Color(0xFF1A73E8)
            }
        }
    }

    Canvas(modifier = modifier) {
        if (!puckState.visible) return@Canvas
        val screenX = puckState.screenX
        val screenY = puckState.screenY
        val headingDeg = puckState.headingDeg
        val pulsePhase = puckState.pulsePhase
        val center = Offset(screenX, screenY)
        if (screenX < -60f || screenY < -60f || screenX > size.width + 60f || screenY > size.height + 60f) {
            return@Canvas
        }

        val pulseScale = 0.85f + 0.35f * sin(pulsePhase * Math.PI.toFloat())

        if (showTrainPuck) {
            // 1. 外側の路線カラーパルスリング（呼吸するような滑らかな波紋）
            val baseHaloRadius = 24.dp.toPx()
            drawCircle(
                color = trainAccentColor.copy(alpha = 0.22f),
                radius = baseHaloRadius * pulseScale,
                center = center
            )

            // 2. 進行方向を示す前照灯（ヘッドライト）ビーム＆進行方向ポインタ（△）
            val beamRadius = 34.dp.toPx()
            rotate(degrees = headingDeg, pivot = center) {
                drawArc(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            trainAccentColor.copy(alpha = 0.50f),
                            Color(0x44FFF59D),
                            Color.Transparent
                        ),
                        center = center,
                        radius = beamRadius
                    ),
                    startAngle = -90f - 28f,
                    sweepAngle = 56f,
                    useCenter = true,
                    topLeft = Offset(center.x - beamRadius, center.y - beamRadius),
                    size = Size(beamRadius * 2f, beamRadius * 2f)
                )

                // 外周上で進行方向を指し示す路線カラーシェブロン（白い縁取り付き）
                val pointerBaseR = if (trainFrontImage != null) 20.5.dp.toPx() else 16.5.dp.toPx()
                val pointerTipR = if (trainFrontImage != null) 26.8.dp.toPx() else 22.5.dp.toPx()
                val pointerHalfW = 5.4.dp.toPx()
                val pointerPath = Path().apply {
                    moveTo(center.x, center.y - pointerTipR)
                    lineTo(center.x + pointerHalfW, center.y - pointerBaseR)
                    lineTo(center.x - pointerHalfW, center.y - pointerBaseR)
                    close()
                }
                drawPath(
                    path = pointerPath,
                    color = Color.White,
                    style = Stroke(width = 2.4.dp.toPx(), join = StrokeJoin.Round)
                )
                drawPath(
                    path = pointerPath,
                    color = trainAccentColor
                )
            }

            // 3. 車両アイコンの丸型台座（ドロップシャドウ＋白枠＋路線カラーリング）
            val hasRealTrainIcon = trainFrontImage != null
            val badgeRadius = if (hasRealTrainIcon) 19.dp.toPx() else 15.dp.toPx()
            drawCircle(
                color = Color(0x48000000),
                radius = badgeRadius + 2.dp.toPx(),
                center = Offset(center.x, center.y + 1.5.dp.toPx())
            )
            drawCircle(
                color = Color.White,
                radius = badgeRadius,
                center = center
            )
            drawCircle(
                color = trainAccentColor.copy(alpha = if (hasRealTrainIcon) 0.10f else 0.14f),
                radius = badgeRadius - 1.8.dp.toPx(),
                center = center
            )
            drawCircle(
                color = trainAccentColor,
                radius = badgeRadius - 1.5.dp.toPx(),
                center = center,
                style = Stroke(width = if (hasRealTrainIcon) 2.0.dp.toPx() else 1.6.dp.toPx())
            )

            if (trainFrontImage != null) {
                // 4A. Train Front View から取得した路線別・実車正面PNGアイコンをアスペクト比維持で鮮明描画
                val aspect = trainFrontImage.width.toFloat() / trainFrontImage.height.toFloat().coerceAtLeast(1f)
                val targetH = 29.dp.toPx()
                val targetW = targetH * aspect
                val dstW = targetW.roundToInt().coerceAtLeast(1)
                val dstH = targetH.roundToInt().coerceAtLeast(1)
                val dstX = (center.x - dstW / 2f).roundToInt()
                val dstY = (center.y - dstH / 2f).roundToInt()
                drawImage(
                    image = trainFrontImage,
                    dstOffset = IntOffset(dstX, dstY),
                    dstSize = IntSize(dstW, dstH),
                    filterQuality = FilterQuality.High
                )
            } else {
                // 4B. フォールバック用ベクターミニ電車車両（バスや未収録路線など）
                val carW = 16.4.dp.toPx()
                val carH = 15.6.dp.toPx()
                val carLeft = center.x - carW / 2f
                val carTop = center.y - carH / 2f + 0.8.dp.toPx()
                val carBottom = carTop + carH

                // 屋根上の菱形パンタグラフ
                val pantoTopY = carTop - 3.0.dp.toPx()
                val pantoMidY = carTop - 1.4.dp.toPx()
                val pantoHalfW = 3.2.dp.toPx()
                val pantoPath = Path().apply {
                    moveTo(center.x, pantoTopY)
                    lineTo(center.x + pantoHalfW, pantoMidY)
                    lineTo(center.x, carTop)
                    lineTo(center.x - pantoHalfW, pantoMidY)
                    close()
                }
                drawPath(
                    path = pantoPath,
                    color = Color(0xFF475569),
                    style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
                )
                drawLine(
                    color = Color(0xFF334155),
                    start = Offset(center.x - 4.2.dp.toPx(), pantoTopY),
                    end = Offset(center.x + 4.2.dp.toPx(), pantoTopY),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // 下部の台車・レール
                val railY = carBottom + 1.8.dp.toPx()
                drawLine(
                    color = Color(0xFF475569),
                    start = Offset(center.x - carW * 0.42f, railY),
                    end = Offset(center.x - carW * 0.16f, carBottom - 0.5.dp.toPx()),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color(0xFF475569),
                    start = Offset(center.x + carW * 0.42f, railY),
                    end = Offset(center.x + carW * 0.16f, carBottom - 0.5.dp.toPx()),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // ステンレス車体ベース
                val bodyCorner = CornerRadius(3.8.dp.toPx(), 3.8.dp.toPx())
                drawRoundRect(
                    color = Color(0xFFF8FAFC),
                    topLeft = Offset(carLeft, carTop),
                    size = Size(carW, carH),
                    cornerRadius = bodyCorner
                )

                // 車体上部の路線カラーアクセント＆屋根丸み
                drawRoundRect(
                    color = trainAccentColor,
                    topLeft = Offset(carLeft + 0.8.dp.toPx(), carTop + 0.6.dp.toPx()),
                    size = Size(carW - 1.6.dp.toPx(), 2.8.dp.toPx()),
                    cornerRadius = CornerRadius(2.4.dp.toPx(), 2.4.dp.toPx())
                )

                // 前面ブラックフェイス＆フロントガラス
                val glassLeft = carLeft + 1.6.dp.toPx()
                val glassTop = carTop + 2.4.dp.toPx()
                val glassW = carW - 3.2.dp.toPx()
                val glassH = carH * 0.46f
                drawRoundRect(
                    color = Color(0xFF0F172A),
                    topLeft = Offset(glassLeft, glassTop),
                    size = Size(glassW, glassH),
                    cornerRadius = CornerRadius(2.0.dp.toPx(), 2.0.dp.toPx())
                )

                // 行先表示LED風の光る細バー（ガラス最上部）
                drawRoundRect(
                    color = Color(0xFF38BDF8),
                    topLeft = Offset(center.x - glassW * 0.28f, glassTop + 0.8.dp.toPx()),
                    size = Size(glassW * 0.56f, 1.1.dp.toPx()),
                    cornerRadius = CornerRadius(0.6.dp.toPx(), 0.6.dp.toPx())
                )

                // 左右の前面窓ガラス（明るいシアンブルー反射）
                val winY = glassTop + 2.4.dp.toPx()
                val winH = glassH - 3.3.dp.toPx()
                val winW = (glassW - 3.0.dp.toPx()) / 2f
                drawRoundRect(
                    color = Color(0xFFBAE6FD),
                    topLeft = Offset(glassLeft + 1.0.dp.toPx(), winY),
                    size = Size(winW, winH),
                    cornerRadius = CornerRadius(1.0.dp.toPx(), 1.0.dp.toPx())
                )
                drawRoundRect(
                    color = Color(0xFFBAE6FD),
                    topLeft = Offset(glassLeft + 2.0.dp.toPx() + winW, winY),
                    size = Size(winW, winH),
                    cornerRadius = CornerRadius(1.0.dp.toPx(), 1.0.dp.toPx())
                )

                // 窓下の鮮やかな路線カラー帯（JR・私鉄風の前面ラインカラー帯）
                val stripeTop = glassTop + glassH + 0.9.dp.toPx()
                val stripeH = 3.0.dp.toPx()
                drawRect(
                    color = trainAccentColor,
                    topLeft = Offset(carLeft + 0.8.dp.toPx(), stripeTop),
                    size = Size(carW - 1.6.dp.toPx(), stripeH)
                )

                // 左右のヘッドライト（温かみのあるLED前照灯＋尾灯アクセント）
                val lightY = stripeTop + stripeH + 1.5.dp.toPx()
                val lightOffsetX = carW * 0.27f
                val lightRadius = 1.45.dp.toPx()
                drawCircle(
                    color = Color(0xFFFEF08A),
                    radius = lightRadius + 0.6.dp.toPx(),
                    center = Offset(center.x - lightOffsetX, lightY)
                )
                drawCircle(
                    color = Color(0xFFFACC15),
                    radius = lightRadius,
                    center = Offset(center.x - lightOffsetX, lightY)
                )
                drawCircle(
                    color = Color(0xFFFEF08A),
                    radius = lightRadius + 0.6.dp.toPx(),
                    center = Offset(center.x + lightOffsetX, lightY)
                )
                drawCircle(
                    color = Color(0xFFFACC15),
                    radius = lightRadius,
                    center = Offset(center.x + lightOffsetX, lightY)
                )

                // 車体全体のシャープな外枠線
                drawRoundRect(
                    color = Color(0xFF1E293B),
                    topLeft = Offset(carLeft, carTop),
                    size = Size(carW, carH),
                    cornerRadius = bodyCorner,
                    style = Stroke(width = 1.25.dp.toPx())
                )
            }
        } else {
            // ── 徒歩・自転車ナビ時: Googleマップ風・現在地ブルーパック ──
            val baseHaloRadius = 24.dp.toPx()
            drawCircle(
                color = Color(0x281A73E8),
                radius = baseHaloRadius * pulseScale,
                center = center
            )

            val beamRadius = 34.dp.toPx()
            rotate(degrees = headingDeg, pivot = center) {
                drawArc(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x661A73E8),
                            Color(0x221A73E8),
                            Color.Transparent
                        ),
                        center = center,
                        radius = beamRadius
                    ),
                    startAngle = -90f - 32f,
                    sweepAngle = 64f,
                    useCenter = true,
                    topLeft = Offset(center.x - beamRadius, center.y - beamRadius),
                    size = Size(beamRadius * 2f, beamRadius * 2f)
                )
            }

            val outerRadius = 11.5.dp.toPx()
            val innerRadius = 8.4.dp.toPx()

            drawCircle(
                color = Color(0x38000000),
                radius = outerRadius + 1.8.dp.toPx(),
                center = Offset(center.x, center.y + 1.2.dp.toPx())
            )
            drawCircle(
                color = Color.White,
                radius = outerRadius,
                center = center
            )
            drawCircle(
                color = Color(0xFF1A73E8),
                radius = innerRadius,
                center = center
            )

            rotate(degrees = headingDeg, pivot = center) {
                val arrowH = innerRadius * 0.65f
                val arrowW = innerRadius * 0.52f
                val arrowPath = Path().apply {
                    moveTo(center.x, center.y - arrowH)
                    lineTo(center.x + arrowW, center.y + arrowH * 0.65f)
                    lineTo(center.x, center.y + arrowH * 0.22f)
                    lineTo(center.x - arrowW, center.y + arrowH * 0.65f)
                    close()
                }
                drawPath(path = arrowPath, color = Color.White)
            }
        }
    }
}

/**
 * 指定座標 (lat, lon) から方位角 bearingDeg 方向に distMeters メートル進んだ座標を返す
 */
private fun offsetLatLonMeters(
    lat: Double,
    lon: Double,
    bearingDeg: Double,
    distMeters: Double
): Pair<Double, Double> {
    val rad = Math.toRadians(bearingDeg)
    val dNorth = cos(rad) * distMeters
    val dEast = sin(rad) * distMeters
    val dLat = dNorth / 110540.0
    val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.1)
    val dLon = dEast / (111320.0 * cosLat)
    return Pair(lat + dLat, lon + dLon)
}

/**
 * Googleマップ同等の60fps連続速度補間（C1連続指数フィルタ）・ポリラインロック・先読みヘッドアップ回転を担うトラッカー
 * - 進行方向の連続性ウィンドウ射影により、折返しや交差ルートでの飛び跳ねを防止
 * - 過剰外挿と「目標超過時に減速できない」バグを排除し、ルートの青線を通り越して現在地が飛び出さないよう厳密制御
 */
internal class SmoothMapNavTracker {
    var isInitialized: Boolean = false
        private set

    var isLockedOnPath: Boolean = false
        private set

    var displayLat: Double = 35.68
        private set
    var displayLon: Double = 139.76
        private set
    var displayBearing: Double = 0.0
        private set
    var currentSpeedMps: Double = 0.0
        private set

    val currentAlongMeters: Double
        get() = displayS

    val totalLengthMeters: Double
        get() = cumDist.lastOrNull() ?: 0.0

    /** 移動中または目標座標へ滑らかに収束中のとき true（停車判定・60fps継続判定に使用） */
    val isMovingOrEasing: Boolean
        get() {
            if (!isInitialized) return false
            if (currentSpeedMps >= 0.25 || abs(smoothVelMps) >= 0.15) return true
            return if (isLockedOnPath) {
                abs(targetS - displayS) > 0.25
            } else {
                abs(targetLat - displayLat) > 1.5e-6 || abs(targetLon - displayLon) > 1.5e-6
            }
        }

    private var masterPath: List<Pair<Double, Double>> = emptyList()
    private var cumDist: DoubleArray = DoubleArray(0)

    private var displayS: Double = 0.0
    private var targetS: Double = 0.0
    private var smoothVelMps: Double = 0.0
    private var currentSegIdx: Int = 0

    private var targetLat: Double = 35.68
    private var targetLon: Double = 139.76
    private var targetBearing: Double = 0.0
    private var velLatPerSec: Double = 0.0
    private var velLonPerSec: Double = 0.0
    private var smoothFreeVelLat: Double = 0.0
    private var smoothFreeVelLon: Double = 0.0

    private var lastFixTimeMs: Long = 0L
    private var lastFixLat: Double = 0.0
    private var lastFixLon: Double = 0.0
    private var estimatedFixIntervalSec: Double = 1.0

    fun reset() {
        isInitialized = false
        isLockedOnPath = false
        masterPath = emptyList()
        cumDist = DoubleArray(0)
        currentSpeedMps = 0.0
        smoothVelMps = 0.0
        velLatPerSec = 0.0
        velLonPerSec = 0.0
        smoothFreeVelLat = 0.0
        smoothFreeVelLon = 0.0
        lastFixTimeMs = 0L
        estimatedFixIntervalSec = 1.0
    }

    fun setMasterPolyline(points: List<Pair<Double, Double>>) {
        if (points.size < 2) return
        // 終点が同じかつ新パスの先頭・中間点が既存フルパス上にある場合のみ（単なる先頭カット）元のフルパスを維持。
        // オートリルート等で経路自体が変わった場合は確実に新ポリラインへ切り替える。
        if (masterPath.size >= points.size &&
            masterPath.isNotEmpty() &&
            calcDistanceMeters(masterPath.last().first, masterPath.last().second, points.last().first, points.last().second) <= 15
        ) {
            val firstProj = projectOntoMaster(points.first().first, points.first().second)
            val midPt = points[points.size / 2]
            val midProj = projectOntoMaster(midPt.first, midPt.second)
            if (firstProj != null && firstProj.second <= 25.0 && midProj != null && midProj.second <= 25.0) {
                return
            }
        }
        masterPath = points
        val arr = DoubleArray(points.size)
        for (i in 1 until points.size) {
            arr[i] = arr[i - 1] + calcDistanceMeters(
                points[i - 1].first, points[i - 1].second,
                points[i].first, points[i].second
            ).toDouble()
        }
        cumDist = arr
        if (isInitialized) {
            val proj = projectOntoMaster(displayLat, displayLon)
            if (proj != null && proj.second <= 120.0) {
                displayS = proj.first
                targetS = proj.first
                isLockedOnPath = true
            }
        }
    }

    fun onLocationFix(
        lat: Double,
        lon: Double,
        hasSpeed: Boolean,
        speedMps: Double,
        hasBearing: Boolean,
        bearingDeg: Double,
        maxSnapMeters: Double,
        nowMs: Long = System.currentTimeMillis()
    ) {
        // 座標が全く変化していない重複フレームはスキップ（1Hzの真のGPS更新だけを検出）
        if (isInitialized && abs(lat - lastFixLat) < 1e-7 && abs(lon - lastFixLon) < 1e-7) {
            return
        }

        val dtFixSec = if (lastFixTimeMs > 0L) {
            ((nowMs - lastFixTimeMs) / 1000.0).coerceIn(0.08, 5.0)
        } else {
            1.0
        }
        if (lastFixTimeMs > 0L && dtFixSec in 0.45..3.2) {
            estimatedFixIntervalSec = (estimatedFixIntervalSec * 0.70 + dtFixSec * 0.30).coerceIn(0.85, 2.4)
        }

        val movedMeters = if (isInitialized) {
            calcDistanceMeters(lastFixLat, lastFixLon, lat, lon).toDouble()
        } else {
            0.0
        }

        val measuredSpeed = if (isInitialized && dtFixSec >= 0.12) {
            (movedMeters / dtFixSec).coerceIn(0.0, 55.0)
        } else {
            0.0
        }

        // 静止中の屋内GPSジッター（2〜10mの揺らぎ）で勝手に前進・速度推定されないよう厳密に静止判定
        val isStationaryJitter = isInitialized && (
            (hasSpeed && speedMps < 0.45 && movedMeters < 12.0) ||
                (!hasSpeed && movedMeters < 6.0)
            )
        if (isStationaryJitter) {
            currentSpeedMps = 0.0
            smoothVelMps = 0.0
            velLatPerSec = 0.0
            velLonPerSec = 0.0
            smoothFreeVelLat = 0.0
            smoothFreeVelLon = 0.0
            lastFixLat = lat
            lastFixLon = lon
            lastFixTimeMs = nowMs
            return
        }

        // 電車・バス等の走行時はGPSドップラー速度（speedMps）の方が座標差分より圧倒的に安定しているため優先加重する
        val effectiveFixSpeed = when {
            hasSpeed && speedMps < 0.45 -> 0.0
            hasSpeed && speedMps >= 1.5 && measuredSpeed >= 0.4 ->
                (speedMps * 0.78 + measuredSpeed * 0.22)
            hasSpeed && speedMps >= 0.45 && measuredSpeed >= 0.4 ->
                (speedMps * 0.60 + measuredSpeed * 0.40)
            hasSpeed && speedMps >= 0.45 -> speedMps
            measuredSpeed >= 0.5 -> measuredSpeed
            else -> 0.0
        }

        val proj = projectOntoMasterContinuous(lat, lon, maxSnapMeters)
        if (proj != null && proj.second <= maxSnapMeters) {
            val newS = proj.first
            if (!isInitialized) {
                isInitialized = true
                isLockedOnPath = true
                displayS = newS
                targetS = newS
                currentSpeedMps = effectiveFixSpeed
                smoothVelMps = effectiveFixSpeed
                val sample = sampleMasterAt(newS, 22.0)
                displayLat = sample.first
                displayLon = sample.second
                displayBearing = sample.third
                targetBearing = sample.third
            } else {
                isLockedOnPath = true
                val deltaS = newS - targetS
                if (deltaS >= -5.0 || abs(deltaS) > 120.0) {
                    if (newS > targetS && effectiveFixSpeed >= 0.35) {
                        val pathSpeed = (deltaS / dtFixSec).coerceIn(0.0, 55.0)
                        val blendedInput = if (hasSpeed && speedMps >= 1.5) {
                            effectiveFixSpeed * 0.75 + pathSpeed * 0.25
                        } else {
                            effectiveFixSpeed * 0.50 + pathSpeed * 0.50
                        }
                        currentSpeedMps = if (currentSpeedMps < 0.5) {
                            blendedInput
                        } else {
                            currentSpeedMps * 0.55 + blendedInput * 0.45
                        }
                    } else if (effectiveFixSpeed < 0.35) {
                        currentSpeedMps = 0.0
                    }
                    targetS = newS
                }
            }
        } else {
            // ルート外またはフリー走行時（過度な外挿を行わず目標点へ滑らかに収束させる）
            isLockedOnPath = false
            if (!isInitialized) {
                isInitialized = true
                displayLat = lat
                displayLon = lon
                targetLat = lat
                targetLon = lon
                displayBearing = if (hasBearing) bearingDeg else 0.0
                targetBearing = displayBearing
                currentSpeedMps = effectiveFixSpeed
            } else {
                velLatPerSec = 0.0
                velLonPerSec = 0.0
                if (movedMeters >= 1.2) {
                    targetBearing = calcBearing(targetLat, targetLon, lat, lon)
                } else if (hasBearing) {
                    targetBearing = bearingDeg
                }
                targetLat = lat
                targetLon = lon
                currentSpeedMps = if (effectiveFixSpeed < 0.35) 0.0 else (currentSpeedMps * 0.40 + effectiveFixSpeed * 0.60)
            }
        }

        lastFixLat = lat
        lastFixLon = lon
        lastFixTimeMs = nowMs
    }

    /**
     * 毎フレーム (60fps) 呼ばれ、C1連続の巡航予測＋位相同期速度制御により displayLat / displayLon / displayBearing を
     * 1Hz GPS更新の合間も途切れず等速・滑らかに前進させる。
     * - 1Hz測位間隔（および遅延時）を100%巡航速度で連続補間するため、0.5秒ごとの急停止・急発進（カクつき）が発生しない
     * - GPS途絶時は cruiseHoldSec 超過後に滑らかに減速し、停車時・ルート終端では確実に停止して青線通り越しを防止する
     */
    fun stepFrame(
        dtSec: Double,
        lookAheadMeters: Double,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (!isInitialized) return
        val safeDt = dtSec.coerceIn(0.002, 0.10)
        val elapsedSinceFixSec = if (lastFixTimeMs > 0L) {
            ((nowMs - lastFixTimeMs).coerceAtLeast(0L)) / 1000.0
        } else {
            0.0
        }

        // 通常のGPS測位間隔（例: 1.0秒〜1.5秒）の間は100%巡航速度で滑らかに連続進行し、
        // 測位間隔の1.45倍を超えてGPSが途絶えた場合のみ1.4秒かけてC1連続に減速する
        val cruiseHoldSec = (estimatedFixIntervalSec * 1.45).coerceIn(1.35, 2.8)
        val decelRampSec = 1.4
        val decayFactor = when {
            elapsedSinceFixSec <= cruiseHoldSec -> 1.0
            elapsedSinceFixSec >= cruiseHoldSec + decelRampSec -> 0.0
            else -> 1.0 - (elapsedSinceFixSec - cruiseHoldSec) / decelRampSec
        }
        val baseCruiseSpeed = if (currentSpeedMps < 0.35) 0.0 else currentSpeedMps
        val activeCruiseSpeed = baseCruiseSpeed * decayFactor

        if (isLockedOnPath && masterPath.size >= 2 && cumDist.isNotEmpty()) {
            val totalLen = cumDist.last()
            // 速度関数の厳密な時間積分により、位置も速度も折れ目ゼロ（C1連続）で予測目標距離を算出
            val predictedAdvance = if (baseCruiseSpeed < 0.35) {
                0.0
            } else if (elapsedSinceFixSec <= cruiseHoldSec) {
                baseCruiseSpeed * elapsedSinceFixSec
            } else {
                val over = (elapsedSinceFixSec - cruiseHoldSec).coerceIn(0.0, decelRampSec)
                baseCruiseSpeed * (cruiseHoldSec + over - (over * over) / (2.0 * decelRampSec))
            }
            val predictedTargetS = (targetS + predictedAdvance).coerceIn(0.0, totalLen)
            val diffS = predictedTargetS - displayS

            if (activeCruiseSpeed < 0.2 && abs(diffS) < 0.35) {
                displayS = predictedTargetS
                smoothVelMps = 0.0
            } else if (abs(diffS) > 350.0) {
                displayS = predictedTargetS
                smoothVelMps = activeCruiseSpeed
            } else if (activeCruiseSpeed >= 0.45) {
                // 走行中: 穏やかな位相同期（PLL）制御で±数mのGPS揺らぎを1秒かけて無感吸収し、等速の滑らかさを最優先
                val desiredVel = when {
                    diffS >= 0.0 -> {
                        val maxCatchUp = maxOf(activeCruiseSpeed * 1.32 + 3.0, 8.0)
                        (activeCruiseSpeed + diffS * 0.90).coerceIn(0.0, minOf(maxCatchUp, 55.0))
                    }
                    diffS > -25.0 -> {
                        // GPS揺らぎで僅かに先行した場合は急ブレーキせず最低30%速度まで緩やかに調整して合流
                        (activeCruiseSpeed + diffS * 0.85).coerceIn(activeCruiseSpeed * 0.30, activeCruiseSpeed)
                    }
                    else -> {
                        // 大幅超過時のみ滑らかに正しい位置へ引き戻す
                        (diffS * 1.8).coerceIn(-25.0, 0.0)
                    }
                }
                val velAlpha = (1.0 - exp(-safeDt * 5.5)).coerceIn(0.0, 1.0)
                smoothVelMps += (desiredVel - smoothVelMps) * velAlpha
                displayS = (displayS + smoothVelMps * safeDt).coerceIn(0.0, totalLen)
            } else {
                // 停車・極低速時: 目標地点を超えて飛び出さないよう素早く減衰停止
                val desiredVel = when {
                    diffS > 0.0 -> (diffS * 2.0).coerceIn(0.0, 10.0)
                    diffS > -18.0 -> 0.0
                    else -> (diffS * 2.0).coerceIn(-20.0, 0.0)
                }
                val brakeAlpha = (1.0 - exp(-safeDt * 12.0)).coerceIn(0.0, 1.0)
                smoothVelMps += (desiredVel - smoothVelMps) * brakeAlpha
                val nextS = (displayS + smoothVelMps * safeDt).coerceIn(0.0, totalLen)
                displayS = if (diffS >= 0.0 && nextS > predictedTargetS) {
                    predictedTargetS
                } else {
                    nextS
                }
            }

            val sample = sampleMasterAt(displayS, lookAheadMeters)
            displayLat = sample.first
            displayLon = sample.second
            targetBearing = sample.third
        } else {
            // フリー走行時は外挿オーバーシュートを行わず、指数平滑で目標GPS点へ滑らかに収束
            val posAlpha = (1.0 - exp(-safeDt * 7.5)).coerceIn(0.0, 1.0)
            displayLat += (targetLat - displayLat) * posAlpha
            displayLon += (targetLon - displayLon) * posAlpha
            smoothFreeVelLat = 0.0
            smoothFreeVelLon = 0.0
        }

        // 方位角（Bearing）のフレームレート非依存・滑らかな最短回転補間（最大角速度 110度/秒）
        val rawDiff = ((targetBearing - displayBearing + 540.0) % 360.0) - 180.0
        val maxStepDeg = 110.0 * safeDt
        val brgAlpha = (1.0 - exp(-safeDt * 7.0)).coerceIn(0.0, 1.0)
        val dampedDiff = (rawDiff * brgAlpha).coerceIn(-maxStepDeg, maxStepDeg)
        displayBearing = (displayBearing + dampedDiff + 360.0) % 360.0
    }

    /**
     * 現在補間中のアイコン座標 (displayLat, displayLon) から終点までの残りルートGeoJSONを生成。
     * - 900頂点超の鉄道・長距離バス路線でも確実に動作（近傍140頂点は100%無間引きで高精度、遠方のみ適度なストライドで軽量化）
     * - 常に (displayLat, displayLon) を先頭頂点とするため、アイコンが青線を通り越したりズレることが構造上発生しない
     */
    fun buildTrimmedWalkRouteGeoJson(): String? {
        if (!isLockedOnPath || masterPath.size < 2 || cumDist.isEmpty()) return null
        val totalLen = cumDist.last()
        if (displayS >= totalLen - 1.5) {
            return EMPTY_ROUTE_JSON
        }
        val startIdx = (currentSegIdx + 1).coerceIn(1, masterPath.lastIndex)
        val remainingCount = masterPath.lastIndex - startIdx + 1
        val nearExactCount = 140
        val tailCount = (remainingCount - nearExactCount).coerceAtLeast(0)
        val tailStride = if (tailCount > 800) ((tailCount + 799) / 800).coerceAtLeast(2) else 1

        val estVertices = minOf(remainingCount, nearExactCount + 805) + 2
        val sb = StringBuilder(estVertices * 28 + 160)
        sb.append("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{\"walk\":true,\"color\":\"#1a73e8\"},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[")
        sb.append('[').append(displayLon).append(',').append(displayLat).append(']')

        val nearEnd = minOf(masterPath.lastIndex, startIdx + nearExactCount - 1)
        for (k in startIdx..nearEnd) {
            val pt = masterPath[k]
            sb.append(",[").append(pt.second).append(',').append(pt.first).append(']')
        }
        if (nearEnd < masterPath.lastIndex) {
            var k = nearEnd + tailStride
            while (k < masterPath.lastIndex) {
                val pt = masterPath[k]
                sb.append(",[").append(pt.second).append(',').append(pt.first).append(']')
                k += tailStride
            }
            val lastPt = masterPath.last()
            sb.append(",[").append(lastPt.second).append(',').append(lastPt.first).append(']')
        }
        sb.append("]}}]}")
        return sb.toString()
    }

    /**
     * 走行中の連続性を保つ局所ウィンドウ射影（ループ・折返し・交差ルートでの誤ジャンプを防止）。
     * 現在位置の前後ウィンドウ内に十分な一致がなければ全体探索へフォールバックする。
     */
    private fun projectOntoMasterContinuous(
        lat: Double,
        lon: Double,
        maxSnapMeters: Double
    ): Pair<Double, Double>? {
        if (masterPath.size < 2 || cumDist.isEmpty()) return null
        if (isInitialized && isLockedOnPath) {
            val backWindow = 80.0
            val forwardWindow = maxOf(240.0, currentSpeedMps * 8.5)
            val minS = (displayS - backWindow).coerceAtLeast(0.0)
            val maxS = displayS + forwardWindow
            val local = projectOntoMasterRange(lat, lon, minS, maxS)
            if (local != null && local.second <= minOf(maxSnapMeters * 0.75, maxOf(45.0, maxSnapMeters * 0.5))) {
                return local
            }
            val global = projectOntoMaster(lat, lon) ?: return local
            if (local != null && local.second <= maxSnapMeters && local.second <= global.second + 18.0) {
                return local
            }
            return global
        }
        return projectOntoMaster(lat, lon)
    }

    private fun projectOntoMasterRange(
        lat: Double,
        lon: Double,
        minS: Double,
        maxS: Double
    ): Pair<Double, Double>? {
        if (masterPath.size < 2 || cumDist.isEmpty()) return null
        val cosLat = cos(Math.toRadians(lat))
        var bestPerp = Double.MAX_VALUE
        var bestAlong = 0.0
        var found = false

        for (i in 0 until masterPath.size - 1) {
            if (cumDist[i + 1] < minS) continue
            if (cumDist[i] > maxS) break
            val (lat1, lon1) = masterPath[i]
            val (lat2, lon2) = masterPath[i + 1]
            val bx = (lon2 - lon1) * cosLat * 111320.0
            val by = (lat2 - lat1) * 110540.0
            val px = (lon - lon1) * cosLat * 111320.0
            val py = (lat - lat1) * 110540.0
            val lenSq = bx * bx + by * by
            val t = if (lenSq > 1e-4) ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val perp = hypot(px - t * bx, py - t * by)
            if (perp < bestPerp) {
                bestPerp = perp
                bestAlong = cumDist[i] + t * (cumDist[i + 1] - cumDist[i])
                found = true
            }
        }
        return if (found) Pair(bestAlong, bestPerp) else null
    }

    private fun projectOntoMaster(lat: Double, lon: Double): Pair<Double, Double>? {
        if (masterPath.size < 2 || cumDist.isEmpty()) return null
        val cosLat = cos(Math.toRadians(lat))
        var bestPerp = Double.MAX_VALUE
        var bestAlong = 0.0

        for (i in 0 until masterPath.size - 1) {
            val (lat1, lon1) = masterPath[i]
            val (lat2, lon2) = masterPath[i + 1]
            val bx = (lon2 - lon1) * cosLat * 111320.0
            val by = (lat2 - lat1) * 110540.0
            val px = (lon - lon1) * cosLat * 111320.0
            val py = (lat - lat1) * 110540.0
            val lenSq = bx * bx + by * by
            val t = if (lenSq > 1e-4) ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val perp = hypot(px - t * bx, py - t * by)
            if (perp < bestPerp) {
                bestPerp = perp
                bestAlong = cumDist[i] + t * (cumDist[i + 1] - cumDist[i])
            }
        }
        return Pair(bestAlong, bestPerp)
    }

    private fun sampleMasterAt(sMeters: Double, lookAheadMeters: Double): Triple<Double, Double, Double> {
        val total = cumDist.lastOrNull() ?: 0.0
        val clamped = sMeters.coerceIn(0.0, total)
        val (lat, lon, segBearing) = pointAtDistance(clamped, updateCurrentSeg = true)

        // 現在地から lookAheadMeters 先のルート上の点を見通すことで、交差点手前から滑らかにカメラを旋回させる
        val aheadS = (clamped + lookAheadMeters).coerceAtMost(total)
        val brg = if (aheadS - clamped >= 3.0) {
            val (aLat, aLon, _) = pointAtDistance(aheadS, updateCurrentSeg = false)
            if (calcDistanceMeters(lat, lon, aLat, aLon) >= 2) {
                calcBearing(lat, lon, aLat, aLon)
            } else {
                segBearing
            }
        } else {
            segBearing
        }
        return Triple(lat, lon, brg)
    }

    private fun pointAtDistance(s: Double, updateCurrentSeg: Boolean): Triple<Double, Double, Double> {
        var lo = 0
        var hi = (cumDist.size - 2).coerceAtLeast(0)
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cumDist[mid] <= s) lo = mid else hi = mid - 1
        }
        val i = lo.coerceIn(0, (masterPath.size - 2).coerceAtLeast(0))
        if (updateCurrentSeg) {
            currentSegIdx = i
        }
        val segStart = cumDist[i]
        val segLen = (cumDist[i + 1] - segStart).coerceAtLeast(1e-4)
        val t = ((s - segStart) / segLen).coerceIn(0.0, 1.0)
        val p0 = masterPath[i]
        val p1 = masterPath[i + 1]
        val lat = p0.first + (p1.first - p0.first) * t
        val lon = p0.second + (p1.second - p0.second) * t
        val brg = calcBearing(p0.first, p0.second, p1.first, p1.second)
        return Triple(lat, lon, brg)
    }
}
