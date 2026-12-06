package com.example.offlinetransitmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import org.maplibre.android.maps.Style
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val POI_KIND_EXPR = """["coalesce", ["get", "kind"], ["get", "pmap:kind"], ""]"""
private const val POI_KIND_DETAIL_EXPR = """["coalesce", ["get", "kind_detail"], ""]"""

// 施設の種類ごとにベクターピクトグラムバッジを割り当てる。
// バス停・駅は専用レイヤで描画し、木・街灯・自販機等のノイズは除外する。
internal const val POI_ICON_EXPRESSION = """["case",
    ["match", $POI_KIND_EXPR,
        ["bus_stop", "bus_station", "station", "stop", "platform", "tree", "street_lamp", "crossing", "switch", "buffer_stop", "vending_machine", "post_box", "smoking_area", "telephone", "parking_space", "construction", "yes", "brothel", "administrative", "industrial", "residential", "water", "postal_code", "quarry", "locality"],
        true, false], "",
    ["all", ["==", $POI_KIND_EXPR, "place_of_worship"], ["==", $POI_KIND_DETAIL_EXPR, "shinto"]], "poi-shrine",
    ["all", ["==", $POI_KIND_EXPR, "restaurant"], ["==", $POI_KIND_DETAIL_EXPR, "ramen"]], "poi-ramen",
    ["all", ["==", $POI_KIND_EXPR, "restaurant"], ["==", $POI_KIND_DETAIL_EXPR, "sushi"]], "poi-sushi",
    ["match", $POI_KIND_EXPR,
        ["restaurant", "food_court"], "poi-restaurant",
        ["cafe", "coffee_shop", "tea"], "poi-cafe",
        "fast_food", "poi-fastfood",
        ["bar", "pub", "nightclub", "biergarten", "alcohol"], "poi-bar",
        ["bakery", "confectionery", "pastry", "ice_cream", "chocolate"], "poi-bakery",
        "convenience", "poi-convenience",
        ["supermarket", "grocery", "greengrocer", "butcher", "seafood", "wholesale"], "poi-supermarket",
        ["department_store", "mall", "retail", "shopping_centre"], "poi-mall",
        ["clothes", "shoes", "jewelry", "cosmetics", "optician", "bag", "watches", "fashion"], "poi-fashion",
        ["electronics", "mobile_phone", "computer", "camera"], "poi-electronics",
        ["books", "stationery", "newsagent"], "poi-books",
        ["florist", "gift", "variety_store", "hobby", "toys", "music", "hardware", "furniture", "doityourself", "outdoor", "bicycle", "pet", "second_hand", "ticket"], "poi-shop",
        ["hospital", "clinic", "doctors"], "poi-hospital",
        "dentist", "poi-dentist",
        ["pharmacy", "chemist"], "poi-pharmacy",
        ["bank", "atm", "bureau_de_change"], "poi-bank",
        "post_office", "poi-post",
        "police", "poi-police",
        "fire_station", "poi-fire",
        ["townhall", "courthouse", "embassy", "government", "community_centre", "social_facility", "public_building"], "poi-government",
        ["school", "college", "university", "kindergarten", "childcare", "language_school", "driving_school"], "poi-school",
        "library", "poi-library",
        "shrine", "poi-shrine",
        ["place_of_worship", "temple", "church", "mosque"], "poi-worship",
        ["park", "garden", "playground", "dog_park", "national_park", "nature_reserve", "forest", "picnic_site", "zoo", "botanical_garden", "viewpoint", "camp_site"], "poi-park",
        ["museum", "gallery", "artwork", "attraction", "memorial", "monument", "castle", "ruins", "archaeological_site", "theme_park", "aquarium"], "poi-museum",
        ["theatre", "cinema", "karaoke_box", "amusement_arcade", "bowling_alley", "concert_hall", "arts_centre"], "poi-entertainment",
        ["sports", "stadium", "sports_centre", "fitness_centre", "swimming_pool", "golf_course", "pitch", "track", "gym", "sauna", "public_bath"], "poi-sports",
        ["hotel", "motel", "hostel", "guest_house", "bed_and_breakfast", "resort", "love_hotel"], "poi-hotel",
        ["hairdresser", "beauty", "massage", "spa", "dry_cleaning", "laundry"], "poi-salon",
        ["parking", "parking_entrance", "motorcycle_parking"], "poi-parking",
        ["bicycle_parking", "bicycle_rental"], "poi-bicycle",
        ["fuel", "charging_station", "car_wash", "car_repair", "car_rental"], "poi-fuel",
        "toilets", "poi-toilets",
        ["subway_entrance", "train_station_entrance", "luggage_locker", "information"], "poi-transit-exit",
        ["junction", "intersection", "traffic_signals"], "poi-junction",
        "level_crossing", "poi-level-crossing",
        ["animal", "veterinary"], "poi-pet",
        ["case", ["has", "name"], "poi-default", ""]]]"""

// 信号交差点・踏切は道路/線路の中央にフラット配置するため、水滴ピン対象の施設POIと分離する
internal const val POI_INFRA_KINDS_FILTER = """["match", $POI_KIND_EXPR, ["junction", "intersection", "traffic_signals", "level_crossing"], true, false]"""

// Google Maps 準拠のカテゴリ別施設ラベル色（ライトモード用：ピンの色味と調和させた高コントラスト配色）
internal const val POI_LABEL_COLOR_EXPRESSION_LIGHT = """["match", $POI_KIND_EXPR,
    ["restaurant", "food_court", "cafe", "coffee_shop", "tea", "fast_food", "bar", "pub", "nightclub", "biergarten", "alcohol", "bakery", "confectionery", "pastry", "ice_cream", "chocolate"], "#B06000",
    ["convenience", "supermarket", "grocery", "greengrocer", "butcher", "seafood", "wholesale", "department_store", "mall", "retail", "shopping_centre", "clothes", "shoes", "jewelry", "cosmetics", "optician", "bag", "watches", "fashion", "electronics", "mobile_phone", "computer", "camera", "books", "stationery", "newsagent", "florist", "gift", "variety_store", "hobby", "toys", "music", "hardware", "furniture", "doityourself", "outdoor", "bicycle", "pet", "second_hand", "ticket", "parking", "parking_entrance", "motorcycle_parking", "subway_entrance", "train_station_entrance", "luggage_locker", "information"], "#1967D2",
    ["hospital", "clinic", "doctors", "dentist", "pharmacy", "chemist", "post_office", "fire_station"], "#C5221F",
    ["park", "garden", "playground", "dog_park", "national_park", "nature_reserve", "forest", "picnic_site", "zoo", "botanical_garden", "viewpoint", "camp_site", "sports", "stadium", "sports_centre", "fitness_centre", "swimming_pool", "golf_course", "pitch", "track", "gym", "sauna", "public_bath", "bicycle_parking", "bicycle_rental"], "#188038",
    ["museum", "gallery", "artwork", "attraction", "memorial", "monument", "castle", "ruins", "archaeological_site", "theme_park", "aquarium", "theatre", "cinema", "karaoke_box", "amusement_arcade", "bowling_alley", "concert_hall", "arts_centre", "shrine", "place_of_worship", "temple", "church", "mosque", "toilets"], "#007B83",
    ["hotel", "motel", "hostel", "guest_house", "bed_and_breakfast", "resort", "love_hotel"], "#B80672",
    "#5F6368"]"""

// Google Maps 準拠のカテゴリ別施設ラベル色（ダークモード用）
internal const val POI_LABEL_COLOR_EXPRESSION_DARK = """["match", $POI_KIND_EXPR,
    ["restaurant", "food_court", "cafe", "coffee_shop", "tea", "fast_food", "bar", "pub", "nightclub", "biergarten", "alcohol", "bakery", "confectionery", "pastry", "ice_cream", "chocolate"], "#FDBA74",
    ["convenience", "supermarket", "grocery", "greengrocer", "butcher", "seafood", "wholesale", "department_store", "mall", "retail", "shopping_centre", "clothes", "shoes", "jewelry", "cosmetics", "optician", "bag", "watches", "fashion", "electronics", "mobile_phone", "computer", "camera", "books", "stationery", "newsagent", "florist", "gift", "variety_store", "hobby", "toys", "music", "hardware", "furniture", "doityourself", "outdoor", "bicycle", "pet", "second_hand", "ticket", "parking", "parking_entrance", "motorcycle_parking", "subway_entrance", "train_station_entrance", "luggage_locker", "information"], "#8AB4F8",
    ["hospital", "clinic", "doctors", "dentist", "pharmacy", "chemist", "post_office", "fire_station"], "#F28B82",
    ["park", "garden", "playground", "dog_park", "national_park", "nature_reserve", "forest", "picnic_site", "zoo", "botanical_garden", "viewpoint", "camp_site", "sports", "stadium", "sports_centre", "fitness_centre", "swimming_pool", "golf_course", "pitch", "track", "gym", "sauna", "public_bath", "bicycle_parking", "bicycle_rental"], "#81C995",
    ["museum", "gallery", "artwork", "attraction", "memorial", "monument", "castle", "ruins", "archaeological_site", "theme_park", "aquarium", "theatre", "cinema", "karaoke_box", "amusement_arcade", "bowling_alley", "concert_hall", "arts_centre", "shrine", "place_of_worship", "temple", "church", "mosque", "toilets"], "#78D9EC",
    ["hotel", "motel", "hostel", "guest_house", "bed_and_breakfast", "resort", "love_hotel"], "#FF8BCB",
    "#BDC1C6"]"""

// 商業施設・コンビニ・病院・公園を優先して表示するためのソートキー（小さい値ほど衝突時に優先表示）
internal const val POI_SORT_KEY_EXPRESSION = """["match", $POI_KIND_EXPR,
    ["department_store", "mall", "shopping_centre", "supermarket", "electronics", "hospital", "university", "park", "national_park", "museum", "castle", "theme_park", "zoo", "aquarium", "stadium", "townhall", "shrine", "temple"], 1,
    ["convenience", "doityourself", "post_office", "police", "fire_station", "bank", "pharmacy", "clinic", "school", "college", "library", "hotel", "fuel", "parking", "toilets", "level_crossing"], 2,
    ["restaurant", "cafe", "fast_food", "bakery", "confectionery", "bar", "pub", "clothes", "books", "cinema", "theatre", "karaoke_box", "hairdresser", "dentist", "doctors", "subway_entrance", "train_station_entrance"], 3,
    4]"""

private enum class PoiGlyph {
    FORK_KNIFE, BOWL, SUSHI, COFFEE, BURGER, GLASS, BREAD,
    CONVENIENCE, CART, BAG, SHIRT, ELECTRONICS, BOOK,
    MEDICAL_CROSS, DENTIST, PHARMACY,
    BANK, POST_MARK, POLICE, FIRE, GOVERNMENT, SCHOOL,
    TORII, TEMPLE, TREE, MUSEUM, TICKET, SPORTS, BED, SCISSORS,
    PARKING, BICYCLE, FUEL, TOILETS, TRANSIT_EXIT, TRAFFIC_LIGHT, PAW, PIN_DOT
}

private data class PoiVectorSpec(
    val id: String,
    val glyph: PoiGlyph,
    val bgHex: String,
    val isCompact: Boolean = false
)

// Google Maps 準拠のカテゴリ別ピン配色（飲食=オレンジ / 買物=ブルー / 医療=レッド / 公園=グリーン / 観光・文化=ティール / 宿泊=ローズ / 公共・学校=スレート）
private val POI_VECTOR_SPECS = listOf(
    // 飲食（Google Maps オレンジ）
    PoiVectorSpec("poi-restaurant", PoiGlyph.FORK_KNIFE, "#F08C21"),
    PoiVectorSpec("poi-ramen", PoiGlyph.BOWL, "#F08C21"),
    PoiVectorSpec("poi-sushi", PoiGlyph.SUSHI, "#F08C21"),
    PoiVectorSpec("poi-cafe", PoiGlyph.COFFEE, "#EA8600"),
    PoiVectorSpec("poi-fastfood", PoiGlyph.BURGER, "#F08C21"),
    PoiVectorSpec("poi-bar", PoiGlyph.GLASS, "#EA8600"),
    PoiVectorSpec("poi-bakery", PoiGlyph.BREAD, "#EA8600"),
    // 買い物（Google Maps ショッピングブルー）
    PoiVectorSpec("poi-convenience", PoiGlyph.CONVENIENCE, "#4285F4"),
    PoiVectorSpec("poi-supermarket", PoiGlyph.CART, "#4285F4"),
    PoiVectorSpec("poi-mall", PoiGlyph.BAG, "#3B78E7"),
    PoiVectorSpec("poi-fashion", PoiGlyph.SHIRT, "#4285F4"),
    PoiVectorSpec("poi-electronics", PoiGlyph.ELECTRONICS, "#3B78E7"),
    PoiVectorSpec("poi-books", PoiGlyph.BOOK, "#4285F4"),
    PoiVectorSpec("poi-shop", PoiGlyph.BAG, "#4285F4"),
    // 医療（Google Maps レッド）
    PoiVectorSpec("poi-hospital", PoiGlyph.MEDICAL_CROSS, "#EA4335"),
    PoiVectorSpec("poi-dentist", PoiGlyph.DENTIST, "#EA4335"),
    PoiVectorSpec("poi-pharmacy", PoiGlyph.PHARMACY, "#EA4335"),
    // 公共・金融・教育（Google Maps クールスレート＆公式アクセント）
    PoiVectorSpec("poi-bank", PoiGlyph.BANK, "#70757A"),
    PoiVectorSpec("poi-post", PoiGlyph.POST_MARK, "#EA4335"),
    PoiVectorSpec("poi-police", PoiGlyph.POLICE, "#5F6368"),
    PoiVectorSpec("poi-fire", PoiGlyph.FIRE, "#EA4335"),
    PoiVectorSpec("poi-government", PoiGlyph.GOVERNMENT, "#70757A"),
    PoiVectorSpec("poi-school", PoiGlyph.SCHOOL, "#70757A"),
    PoiVectorSpec("poi-library", PoiGlyph.BOOK, "#70757A"),
    // 神社仏閣・公園・観光・文化・宿泊
    PoiVectorSpec("poi-shrine", PoiGlyph.TORII, "#129EAF"),
    PoiVectorSpec("poi-worship", PoiGlyph.TEMPLE, "#129EAF"),
    PoiVectorSpec("poi-park", PoiGlyph.TREE, "#34A853"),
    PoiVectorSpec("poi-museum", PoiGlyph.MUSEUM, "#129EAF"),
    PoiVectorSpec("poi-entertainment", PoiGlyph.TICKET, "#129EAF"),
    PoiVectorSpec("poi-sports", PoiGlyph.SPORTS, "#34A853"),
    PoiVectorSpec("poi-hotel", PoiGlyph.BED, "#EB5E8C"),
    PoiVectorSpec("poi-salon", PoiGlyph.SCISSORS, "#70757A"),
    // 交通・生活インフラ・その他
    PoiVectorSpec("poi-parking", PoiGlyph.PARKING, "#4285F4"),
    PoiVectorSpec("poi-bicycle", PoiGlyph.BICYCLE, "#34A853"),
    PoiVectorSpec("poi-fuel", PoiGlyph.FUEL, "#70757A"),
    PoiVectorSpec("poi-toilets", PoiGlyph.TOILETS, "#129EAF"),
    PoiVectorSpec("poi-transit-exit", PoiGlyph.TRANSIT_EXIT, "#1A73E8"),
    PoiVectorSpec("poi-junction", PoiGlyph.TRAFFIC_LIGHT, "#5F6368"),
    PoiVectorSpec("poi-pet", PoiGlyph.PAW, "#70757A"),
    PoiVectorSpec("poi-default", PoiGlyph.PIN_DOT, "#70757A", isCompact = true)
)

/**
 * Google Maps 準拠の水滴型（ティアドロップ）ピン輪郭パスを構築する。
 * 上部円弧（150°→30°）と下部先端への C1 連続ベジェ曲線で構成する。
 */
private fun buildTeardropPinPath(cx: Float, headCy: Float, r: Float, tipY: Float): Path {
    val angleRad = Math.toRadians(30.0)
    val dx = (r * cos(angleRad)).toFloat()
    val dy = (r * sin(angleRad)).toFloat()
    val tipSpan = (tipY - headCy).coerceAtLeast(r * 1.25f)
    return Path().apply {
        arcTo(RectF(cx - r, headCy - r, cx + r, headCy + r), 150f, 240f, true)
        cubicTo(
            cx + dx - 0.5f * 0.42f * r, headCy + dy + 0.866f * 0.42f * r,
            cx + 0.19f * r, headCy + tipSpan * 0.82f,
            cx, tipY
        )
        cubicTo(
            cx - 0.19f * r, headCy + tipSpan * 0.82f,
            cx - dx + 0.5f * 0.42f * r, headCy + dy + 0.866f * 0.42f * r,
            cx - dx, headCy + dy
        )
        close()
    }
}

/**
 * Google Maps 風の水滴型（ティアドロップ）施設ピンビットマップを生成する。
 * icon-anchor: "bottom" でピン先端が施設座標に正確に接地するように描画する。
 */
private fun createPoiVectorBadgeBitmap(
    context: Context,
    spec: PoiVectorSpec
): Bitmap {
    val density = context.resources.displayMetrics.density
    val headRadius = (if (spec.isCompact) 7.0f else 8.8f) * density
    val borderWidth = (if (spec.isCompact) 1.25f else 1.4f) * density
    val tipSpan = headRadius * (if (spec.isCompact) 1.54f else 1.58f)

    val padX = 1.1f * density
    val padTop = 0.8f * density
    val shadowRy = headRadius * 0.17f
    val shadowOffsetY = 0.25f * density
    val padBottom = maxOf(0.85f * density, shadowOffsetY + shadowRy) + 0.7f * density

    val widthPx = ((headRadius + borderWidth) * 2f + padX * 2f).roundToInt().coerceAtLeast(28)
    val headCy = padTop + borderWidth + headRadius
    val tipY = headCy + tipSpan
    val heightPx = (tipY + borderWidth + padBottom).roundToInt().coerceAtLeast(36)

    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = widthPx / 2f

    val pinPath = buildTeardropPinPath(cx, headCy, headRadius, tipY)

    // 1. ピン先端の接地シャドウ（地図面にピンが立っている奥行き表現）
    val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 15, 23, 42)
        style = Paint.Style.FILL
    }
    val shadowCenterY = tipY + borderWidth + shadowOffsetY
    canvas.drawOval(
        RectF(
            cx - headRadius * 0.44f,
            shadowCenterY - shadowRy,
            cx + headRadius * 0.44f,
            shadowCenterY + shadowRy
        ),
        contactShadowPaint
    )

    // 2. ピン本体の微細なドロップシャドウ
    val dropShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(30, 15, 23, 42)
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = borderWidth * 2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    canvas.save()
    canvas.translate(0f, 0.75f * density)
    canvas.drawPath(pinPath, dropShadowPaint)
    canvas.restore()

    // 3. 純白の外周枠（Google Maps 風のくっきりした白縁取り）
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = borderWidth * 2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawPath(pinPath, haloPaint)

    // 4. カテゴリカラーのピン本体＋微細な輪郭引き締め
    val bgColor = Color.parseColor(spec.bgHex)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor
        style = Paint.Style.FILL
    }
    canvas.drawPath(pinPath, bgPaint)

    val innerEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 0.55f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(pinPath, innerEdgePaint)

    // 5. ピン頭部の中央に 24×24 正規化空間で純白ピクトグラムを描画
    val glyphArea = headRadius * (if (spec.isCompact) 1.15f else 1.28f)
    val scale = glyphArea / 24f
    val left = cx - glyphArea / 2f
    val top = headCy - glyphArea / 2f

    canvas.save()
    canvas.translate(left, top)
    canvas.scale(scale, scale)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor
        style = Paint.Style.FILL
    }

    drawPoiGlyph(canvas, spec.glyph, fillPaint, strokePaint, cutPaint)
    canvas.restore()

    return bitmap
}

/**
 * 選択した目的地用の Google Maps 風レッド・ドロップピンを生成する。
 */
private fun createDestinationPinBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val headRadius = 11.2f * density
    val borderWidth = 1.7f * density
    val tipSpan = headRadius * 1.62f

    val padX = 1.4f * density
    val padTop = 1.0f * density
    val shadowRy = headRadius * 0.17f
    val shadowOffsetY = 0.3f * density
    val padBottom = maxOf(1.0f * density, shadowOffsetY + shadowRy) + 0.8f * density

    val widthPx = ((headRadius + borderWidth) * 2f + padX * 2f).roundToInt().coerceAtLeast(38)
    val headCy = padTop + borderWidth + headRadius
    val tipY = headCy + tipSpan
    val heightPx = (tipY + borderWidth + padBottom).roundToInt().coerceAtLeast(48)

    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = widthPx / 2f
    val pinPath = buildTeardropPinPath(cx, headCy, headRadius, tipY)

    // 接地シャドウ
    val contactShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(66, 15, 23, 42)
        style = Paint.Style.FILL
    }
    val shadowCy = tipY + borderWidth + shadowOffsetY
    canvas.drawOval(
        RectF(cx - headRadius * 0.48f, shadowCy - shadowRy, cx + headRadius * 0.48f, shadowCy + shadowRy),
        contactShadow
    )

    // ドロップシャドウ
    val dropShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(38, 15, 23, 42)
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = borderWidth * 2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    canvas.save()
    canvas.translate(0f, 0.9f * density)
    canvas.drawPath(pinPath, dropShadow)
    canvas.restore()

    // 純白の外周枠
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = borderWidth * 2f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawPath(pinPath, haloPaint)

    // Google Maps 定番レッド本体
    val redFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EA4335")
        style = Paint.Style.FILL
    }
    canvas.drawPath(pinPath, redFill)

    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C5221F")
        style = Paint.Style.STROKE
        strokeWidth = 0.65f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(pinPath, rimPaint)

    // 中央の濃いクリムゾン・インナードット（Google Maps ピン定番アクセント）
    val innerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B31412")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, headCy, headRadius * 0.37f, innerDot)

    return bitmap
}

/** 信号交差点アイコンは視認性の高い 🚥 絵文字バッジで描画する */
private fun createTrafficSignalEmojiBadgeBitmap(
    context: Context,
    sizeDp: Float = 17.5f
): Bitmap {
    val density = context.resources.displayMetrics.density
    val sizePx = (sizeDp * density).roundToInt().coerceAtLeast(26)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val outerRadius = (sizePx / 2f - 0.6f * density).coerceAtLeast(6f)
    val whiteRing = 1.2f * density
    val colorRing = 0.9f * density

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, outerRadius, haloPaint)

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, (outerRadius - whiteRing).coerceAtLeast(1f), ringPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F1F5F9")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, (outerRadius - whiteRing - colorRing).coerceAtLeast(1f), fillPaint)

    val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx * 0.56f
        textAlign = Paint.Align.CENTER
    }
    val fm = emojiPaint.fontMetrics
    val textY = cy - (fm.ascent + fm.descent) / 2f
    canvas.drawText("🚥", cx, textY, emojiPaint)

    return bitmap
}

private fun drawPoiGlyph(
    c: Canvas,
    glyph: PoiGlyph,
    fill: Paint,
    stroke: Paint,
    cut: Paint
) {
    when (glyph) {
        PoiGlyph.FORK_KNIFE -> {
            // フォーク（左）
            stroke.strokeWidth = 1.75f
            c.drawLine(7.5f, 4.5f, 7.5f, 19.5f, stroke)
            c.drawLine(5.5f, 4.5f, 5.5f, 9.5f, stroke)
            c.drawLine(9.5f, 4.5f, 9.5f, 9.5f, stroke)
            c.drawLine(5.5f, 9.5f, 9.5f, 9.5f, stroke)
            // ナイフ（右）
            c.drawLine(16.0f, 4.5f, 16.0f, 19.5f, stroke)
            val blade = Path().apply {
                moveTo(16.0f, 4.5f)
                quadTo(19.5f, 6.2f, 18.8f, 12.2f)
                lineTo(16.0f, 12.2f)
                close()
            }
            c.drawPath(blade, fill)
        }
        PoiGlyph.BOWL -> {
            // 丼・ラーメン鉢＋箸
            stroke.strokeWidth = 1.6f
            c.drawLine(12.5f, 4.5f, 20.0f, 7.2f, stroke)
            c.drawLine(11.5f, 6.8f, 20.0f, 9.2f, stroke)
            val bowl = Path().apply {
                moveTo(4.0f, 11.5f)
                lineTo(20.0f, 11.5f)
                arcTo(RectF(4.0f, 4.5f, 20.0f, 18.5f), 0f, 180f, false)
                close()
            }
            c.drawPath(bowl, fill)
            c.drawRoundRect(RectF(8.5f, 18.0f, 15.5f, 19.8f), 0.9f, 0.9f, fill)
        }
        PoiGlyph.SUSHI -> {
            // 寿司（握りシルエット＋ネタ帯）
            c.drawRoundRect(RectF(4.2f, 11.0f, 19.8f, 18.2f), 3.4f, 3.4f, fill)
            val topping = Path().apply {
                moveTo(3.5f, 11.4f)
                quadTo(12.0f, 5.2f, 20.5f, 11.4f)
                lineTo(19.2f, 13.0f)
                quadTo(12.0f, 9.4f, 4.8f, 13.0f)
                close()
            }
            c.drawPath(topping, fill)
            c.drawRect(RectF(10.5f, 9.0f, 13.5f, 18.2f), cut)
        }
        PoiGlyph.COFFEE -> {
            // カフェカップ＋持ち手＋ソーサー
            c.drawRoundRect(RectF(5.0f, 6.5f, 16.0f, 16.5f), 2.6f, 2.6f, fill)
            stroke.strokeWidth = 1.9f
            c.drawArc(RectF(14.0f, 8.2f, 19.8f, 14.0f), -90f, 180f, false, stroke)
            c.drawRoundRect(RectF(4.0f, 18.0f, 18.5f, 19.8f), 0.9f, 0.9f, fill)
        }
        PoiGlyph.BURGER -> {
            // ハンバーガーシルエット
            val topBun = Path().apply {
                moveTo(4.5f, 10.5f)
                arcTo(RectF(4.5f, 4.8f, 19.5f, 15.8f), 180f, 180f, false)
                close()
            }
            c.drawPath(topBun, fill)
            c.drawRoundRect(RectF(4.0f, 12.2f, 20.0f, 14.4f), 1.1f, 1.1f, fill)
            c.drawRoundRect(RectF(5.0f, 16.0f, 19.0f, 18.8f), 1.4f, 1.4f, fill)
        }
        PoiGlyph.GLASS -> {
            // カクテルグラス
            val cup = Path().apply {
                moveTo(5.0f, 5.2f)
                lineTo(19.0f, 5.2f)
                lineTo(12.0f, 13.0f)
                close()
            }
            c.drawPath(cup, fill)
            stroke.strokeWidth = 1.9f
            c.drawLine(12.0f, 12.5f, 12.0f, 18.8f, stroke)
            c.drawLine(8.0f, 18.8f, 16.0f, 18.8f, stroke)
        }
        PoiGlyph.BREAD -> {
            // 食パン／ベーカリーシルエット
            val loaf = Path().apply {
                moveTo(6.2f, 18.5f)
                lineTo(6.2f, 11.4f)
                quadTo(3.8f, 10.0f, 5.2f, 7.2f)
                quadTo(7.2f, 4.8f, 12.0f, 4.8f)
                quadTo(16.8f, 4.8f, 18.8f, 7.2f)
                quadTo(20.2f, 10.0f, 17.8f, 11.4f)
                lineTo(17.8f, 18.5f)
                close()
            }
            c.drawPath(loaf, fill)
        }
        PoiGlyph.CONVENIENCE -> {
            // コンビニ・店舗オーニング
            val roof = Path().apply {
                moveTo(4.0f, 9.8f)
                lineTo(5.6f, 5.2f)
                lineTo(18.4f, 5.2f)
                lineTo(20.0f, 9.8f)
                close()
            }
            c.drawPath(roof, fill)
            c.drawRect(RectF(5.5f, 11.2f, 18.5f, 19.0f), fill)
            c.drawRect(RectF(7.6f, 13.2f, 12.2f, 17.0f), cut)
            c.drawRect(RectF(13.8f, 13.2f, 16.8f, 19.0f), cut)
        }
        PoiGlyph.CART -> {
            // ショッピングカート
            stroke.strokeWidth = 1.9f
            val path = Path().apply {
                moveTo(3.8f, 6.0f)
                lineTo(6.6f, 6.0f)
                lineTo(8.8f, 14.5f)
                lineTo(17.6f, 14.5f)
                lineTo(19.6f, 8.2f)
                lineTo(7.2f, 8.2f)
            }
            c.drawPath(path, stroke)
            c.drawCircle(9.6f, 18.2f, 1.6f, fill)
            c.drawCircle(16.6f, 18.2f, 1.6f, fill)
        }
        PoiGlyph.BAG -> {
            // ショッピングバッグ
            stroke.strokeWidth = 1.9f
            c.drawArc(RectF(8.6f, 4.4f, 15.4f, 11.2f), 180f, 180f, false, stroke)
            c.drawRoundRect(RectF(5.4f, 8.6f, 18.6f, 19.4f), 2.0f, 2.0f, fill)
            c.drawCircle(9.4f, 11.4f, 0.95f, cut)
            c.drawCircle(14.6f, 11.4f, 0.95f, cut)
        }
        PoiGlyph.SHIRT -> {
            // アパレル（Tシャツ）
            val shirt = Path().apply {
                moveTo(8.5f, 5.2f)
                quadTo(12.0f, 7.6f, 15.5f, 5.2f)
                lineTo(20.0f, 8.2f)
                lineTo(18.0f, 12.0f)
                lineTo(16.2f, 10.8f)
                lineTo(16.2f, 19.2f)
                lineTo(7.8f, 19.2f)
                lineTo(7.8f, 10.8f)
                lineTo(6.0f, 12.0f)
                lineTo(4.0f, 8.2f)
                close()
            }
            c.drawPath(shirt, fill)
        }
        PoiGlyph.ELECTRONICS -> {
            // 家電・モバイル（スマートフォン）
            c.drawRoundRect(RectF(7.2f, 4.2f, 16.8f, 19.8f), 2.0f, 2.0f, fill)
            c.drawRect(RectF(8.8f, 6.6f, 15.2f, 16.2f), cut)
            c.drawCircle(12.0f, 18.0f, 0.85f, cut)
        }
        PoiGlyph.BOOK -> {
            // 書店・図書館（開いた本）
            val leftPage = Path().apply {
                moveTo(11.3f, 7.0f)
                quadTo(8.0f, 5.5f, 4.2f, 6.6f)
                lineTo(4.2f, 17.6f)
                quadTo(8.0f, 16.5f, 11.3f, 18.2f)
                close()
            }
            val rightPage = Path().apply {
                moveTo(12.7f, 7.0f)
                quadTo(16.0f, 5.5f, 19.8f, 6.6f)
                lineTo(19.8f, 17.6f)
                quadTo(16.0f, 16.5f, 12.7f, 18.2f)
                close()
            }
            c.drawPath(leftPage, fill)
            c.drawPath(rightPage, fill)
        }
        PoiGlyph.MEDICAL_CROSS -> {
            // 病院（太めの十字）
            c.drawRoundRect(RectF(9.4f, 4.6f, 14.6f, 19.4f), 1.2f, 1.2f, fill)
            c.drawRoundRect(RectF(4.6f, 9.4f, 19.4f, 14.6f), 1.2f, 1.2f, fill)
        }
        PoiGlyph.DENTIST -> {
            // 歯科（歯のクリーンなシルエット）
            val tooth = Path().apply {
                moveTo(7.2f, 5.2f)
                quadTo(9.8f, 4.4f, 12.0f, 6.2f)
                quadTo(14.2f, 4.4f, 16.8f, 5.2f)
                quadTo(19.4f, 6.2f, 18.6f, 11.2f)
                lineTo(16.8f, 18.8f)
                quadTo(15.2f, 19.6f, 14.0f, 16.4f)
                lineTo(12.0f, 13.8f)
                lineTo(10.0f, 16.4f)
                quadTo(8.8f, 19.6f, 7.2f, 18.8f)
                lineTo(5.4f, 11.2f)
                quadTo(4.6f, 6.2f, 7.2f, 5.2f)
                close()
            }
            c.drawPath(tooth, fill)
        }
        PoiGlyph.PHARMACY -> {
            // 薬局（カプセル）
            c.save()
            c.rotate(-40f, 12f, 12f)
            c.drawRoundRect(RectF(5.0f, 8.6f, 19.0f, 15.4f), 3.4f, 3.4f, fill)
            c.drawRect(RectF(12.0f, 9.9f, 17.6f, 14.1f), cut)
            c.restore()
        }
        PoiGlyph.BANK -> {
            // 銀行（¥ マーク）
            stroke.strokeWidth = 2.0f
            c.drawLine(7.4f, 5.2f, 12.0f, 11.4f, stroke)
            c.drawLine(16.6f, 5.2f, 12.0f, 11.4f, stroke)
            c.drawLine(12.0f, 11.2f, 12.0f, 19.0f, stroke)
            c.drawLine(7.6f, 12.2f, 16.4f, 12.2f, stroke)
            c.drawLine(7.6f, 15.4f, 16.4f, 15.4f, stroke)
        }
        PoiGlyph.POST_MARK -> {
            // 郵便局（日本の 〒 マーク）
            stroke.strokeWidth = 2.2f
            c.drawLine(5.4f, 6.2f, 18.6f, 6.2f, stroke)
            c.drawLine(5.4f, 10.6f, 18.6f, 10.6f, stroke)
            c.drawLine(12.0f, 10.6f, 12.0f, 19.0f, stroke)
        }
        PoiGlyph.POLICE -> {
            // 警察（盾＋中央ドット）
            val shield = Path().apply {
                moveTo(12.0f, 4.2f)
                lineTo(18.6f, 6.8f)
                lineTo(18.6f, 12.0f)
                quadTo(18.6f, 16.6f, 12.0f, 19.8f)
                quadTo(5.4f, 16.6f, 5.4f, 12.0f)
                lineTo(5.4f, 6.8f)
                close()
            }
            c.drawPath(shield, fill)
            c.drawCircle(12.0f, 11.4f, 2.0f, cut)
        }
        PoiGlyph.FIRE -> {
            // 消防（炎シルエット）
            val flame = Path().apply {
                moveTo(12.4f, 4.0f)
                quadTo(17.8f, 8.8f, 17.6f, 13.6f)
                arcTo(RectF(6.4f, 8.4f, 17.6f, 19.6f), 0f, 180f, false)
                quadTo(6.4f, 10.2f, 9.8f, 7.4f)
                quadTo(9.4f, 10.0f, 11.4f, 10.6f)
                quadTo(10.8f, 7.2f, 12.4f, 4.0f)
                close()
            }
            c.drawPath(flame, fill)
        }
        PoiGlyph.GOVERNMENT, PoiGlyph.MUSEUM -> {
            // 官公庁・美術館（三角屋根＋柱）
            val roof = Path().apply {
                moveTo(12.0f, 4.5f)
                lineTo(20.0f, 9.2f)
                lineTo(4.0f, 9.2f)
                close()
            }
            c.drawPath(roof, fill)
            c.drawRect(RectF(6.2f, 10.6f, 8.2f, 17.0f), fill)
            c.drawRect(RectF(11.0f, 10.6f, 13.0f, 17.0f), fill)
            c.drawRect(RectF(15.8f, 10.6f, 17.8f, 17.0f), fill)
            c.drawRoundRect(RectF(4.4f, 17.6f, 19.6f, 19.5f), 0.9f, 0.9f, fill)
        }
        PoiGlyph.SCHOOL -> {
            // 学校（角帽）
            val cap = Path().apply {
                moveTo(12.0f, 5.2f)
                lineTo(20.4f, 9.5f)
                lineTo(12.0f, 13.8f)
                lineTo(3.6f, 9.5f)
                close()
            }
            c.drawPath(cap, fill)
            val base = Path().apply {
                moveTo(7.2f, 12.6f)
                lineTo(7.2f, 16.4f)
                quadTo(12.0f, 19.2f, 16.8f, 16.4f)
                lineTo(16.8f, 12.6f)
                lineTo(12.0f, 15.0f)
                close()
            }
            c.drawPath(base, fill)
            stroke.strokeWidth = 1.6f
            c.drawLine(19.0f, 10.2f, 19.0f, 15.6f, stroke)
        }
        PoiGlyph.TORII -> {
            // 神社（鳥居）
            stroke.strokeWidth = 2.0f
            val topBeam = Path().apply {
                moveTo(4.0f, 6.4f)
                quadTo(12.0f, 8.2f, 20.0f, 6.4f)
            }
            c.drawPath(topBeam, stroke)
            c.drawLine(5.8f, 10.6f, 18.2f, 10.6f, stroke)
            c.drawLine(8.2f, 7.6f, 7.6f, 19.2f, stroke)
            c.drawLine(15.8f, 7.6f, 16.4f, 19.2f, stroke)
            c.drawLine(12.0f, 7.6f, 12.0f, 10.6f, stroke)
        }
        PoiGlyph.TEMPLE -> {
            // 寺院（重層屋根シルエット）
            val topRoof = Path().apply {
                moveTo(12.0f, 4.4f)
                quadTo(15.2f, 7.4f, 18.2f, 8.2f)
                lineTo(5.8f, 8.2f)
                quadTo(8.8f, 7.4f, 12.0f, 4.4f)
                close()
            }
            val midRoof = Path().apply {
                moveTo(7.5f, 9.8f)
                lineTo(16.5f, 9.8f)
                lineTo(20.0f, 13.0f)
                lineTo(4.0f, 13.0f)
                close()
            }
            c.drawPath(topRoof, fill)
            c.drawPath(midRoof, fill)
            c.drawRect(RectF(7.4f, 14.0f, 16.6f, 19.2f), fill)
            c.drawRect(RectF(10.8f, 15.8f, 13.2f, 19.2f), cut)
        }
        PoiGlyph.TREE -> {
            // 公園（針葉樹＋広葉樹の中間的なクリーンな木）
            c.drawCircle(12.0f, 9.2f, 4.5f, fill)
            c.drawCircle(8.4f, 12.0f, 3.4f, fill)
            c.drawCircle(15.6f, 12.0f, 3.4f, fill)
            c.drawRoundRect(RectF(10.8f, 13.8f, 13.2f, 19.6f), 0.8f, 0.8f, fill)
        }
        PoiGlyph.TICKET -> {
            // エンタメ（星）
            val star = Path()
            val outer = 7.6f
            val inner = 3.3f
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) outer else inner
                val angle = Math.toRadians((i * 36 - 90).toDouble())
                val x = 12f + (r * cos(angle)).toFloat()
                val y = 12.2f + (r * sin(angle)).toFloat()
                if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
            }
            star.close()
            c.drawPath(star, fill)
        }
        PoiGlyph.SPORTS -> {
            // スポーツ（ボール / トラックモチーフ）
            stroke.strokeWidth = 1.85f
            c.drawCircle(12.0f, 12.0f, 6.8f, stroke)
            c.drawArc(RectF(5.5f, 7.6f, 11.4f, 16.4f), -65f, 130f, false, stroke)
            c.drawArc(RectF(12.6f, 7.6f, 18.5f, 16.4f), 115f, 130f, false, stroke)
        }
        PoiGlyph.BED -> {
            // ホテル（ベッドシルエット）
            stroke.strokeWidth = 1.9f
            c.drawLine(4.6f, 7.4f, 4.6f, 18.4f, stroke)
            c.drawLine(19.4f, 11.4f, 19.4f, 18.4f, stroke)
            c.drawLine(4.6f, 15.2f, 19.4f, 15.2f, stroke)
            c.drawCircle(8.0f, 11.4f, 1.8f, fill)
            c.drawRoundRect(RectF(10.8f, 10.2f, 19.0f, 14.4f), 1.6f, 1.6f, fill)
        }
        PoiGlyph.SCISSORS -> {
            // 美容室（ハサミ）
            stroke.strokeWidth = 1.8f
            c.drawCircle(7.4f, 16.8f, 2.2f, stroke)
            c.drawCircle(16.6f, 16.8f, 2.2f, stroke)
            c.drawLine(8.6f, 14.8f, 16.2f, 5.4f, stroke)
            c.drawLine(15.4f, 14.8f, 7.8f, 5.4f, stroke)
        }
        PoiGlyph.PARKING -> {
            // 駐車場（クリーンなジオメトリック P）
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 15.2f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = tp.fontMetrics
            c.drawText("P", 12.2f, 12.0f - (fm.ascent + fm.descent) / 2f, tp)
        }
        PoiGlyph.BICYCLE -> {
            // 駐輪場・レンタサイクル（自転車）
            stroke.strokeWidth = 1.7f
            c.drawCircle(7.0f, 15.6f, 3.1f, stroke)
            c.drawCircle(17.0f, 15.6f, 3.1f, stroke)
            c.drawLine(7.0f, 15.6f, 11.2f, 10.4f, stroke)
            c.drawLine(11.2f, 10.4f, 15.2f, 10.4f, stroke)
            c.drawLine(15.2f, 10.4f, 17.0f, 15.6f, stroke)
            c.drawLine(11.2f, 10.4f, 12.2f, 15.6f, stroke)
            c.drawLine(14.5f, 8.0f, 16.8f, 8.0f, stroke)
            c.drawLine(15.2f, 10.4f, 15.6f, 8.0f, stroke)
        }
        PoiGlyph.FUEL -> {
            // ガソリンスタンド（給油機）
            c.drawRoundRect(RectF(5.8f, 5.2f, 14.4f, 19.2f), 1.6f, 1.6f, fill)
            c.drawRect(RectF(7.6f, 7.2f, 12.6f, 11.0f), cut)
            stroke.strokeWidth = 1.75f
            val hose = Path().apply {
                moveTo(14.4f, 10.0f)
                lineTo(17.4f, 10.0f)
                lineTo(17.4f, 15.8f)
                quadTo(17.4f, 17.6f, 19.0f, 16.6f)
            }
            c.drawPath(hose, stroke)
        }
        PoiGlyph.TOILETS -> {
            // トイレ（男女ピクトグラム）
            c.drawCircle(8.4f, 7.0f, 1.7f, fill)
            c.drawRoundRect(RectF(6.8f, 9.6f, 10.0f, 15.0f), 1.0f, 1.0f, fill)
            c.drawRect(RectF(7.3f, 14.6f, 9.5f, 19.0f), fill)
            c.drawCircle(15.6f, 7.0f, 1.7f, fill)
            val dress = Path().apply {
                moveTo(14.2f, 9.6f)
                lineTo(17.0f, 9.6f)
                lineTo(18.4f, 15.4f)
                lineTo(12.8f, 15.4f)
                close()
            }
            c.drawPath(dress, fill)
            c.drawRect(RectF(14.5f, 15.2f, 16.7f, 19.0f), fill)
        }
        PoiGlyph.TRANSIT_EXIT -> {
            // 駅出入口（階段＋矢印）
            stroke.strokeWidth = 2.0f
            val stairs = Path().apply {
                moveTo(5.0f, 18.0f)
                lineTo(9.2f, 18.0f)
                lineTo(9.2f, 14.2f)
                lineTo(13.6f, 14.2f)
                lineTo(13.6f, 10.4f)
                lineTo(18.6f, 10.4f)
            }
            c.drawPath(stairs, stroke)
            c.drawLine(6.0f, 11.4f, 11.0f, 6.4f, stroke)
            c.drawLine(7.6f, 6.4f, 11.0f, 6.4f, stroke)
            c.drawLine(11.0f, 6.4f, 11.0f, 9.8f, stroke)
        }
        PoiGlyph.TRAFFIC_LIGHT -> {
            // 交差点・信号機
            c.drawRoundRect(RectF(8.6f, 4.4f, 15.4f, 19.6f), 2.8f, 2.8f, fill)
            c.drawCircle(12.0f, 8.0f, 1.35f, cut)
            c.drawCircle(12.0f, 12.0f, 1.35f, cut)
            c.drawCircle(12.0f, 16.0f, 1.35f, cut)
        }
        PoiGlyph.PAW -> {
            // 動物病院・ペット（肉球）
            c.drawCircle(7.4f, 9.6f, 1.65f, fill)
            c.drawCircle(10.4f, 7.2f, 1.65f, fill)
            c.drawCircle(13.6f, 7.2f, 1.65f, fill)
            c.drawCircle(16.6f, 9.6f, 1.65f, fill)
            c.drawOval(RectF(8.0f, 11.6f, 16.0f, 18.2f), fill)
        }
        PoiGlyph.PIN_DOT -> {
            // 一般施設（控えめな白円ドット）
            c.drawCircle(12.0f, 12.0f, 3.8f, fill)
        }
    }
}

// 同梱の駅・バス停・踏切画像および施設種別ベクターバッジを登録する（通信不要）。
internal fun Style.Builder.withPoiIcons(context: Context): Style.Builder = apply {
    for ((id, drawable) in listOf(
        "bus-stop" to R.drawable.map_bus_stop,
        "station-jr-east" to R.drawable.map_station_jr_east,
        "station-jr-central" to R.drawable.map_station_jr_central,
        "station-jr-east-central" to R.drawable.map_station_jr_east_central,
        "station-tokyo-metro" to R.drawable.map_station_tokyo_metro,
        "station-toei" to R.drawable.map_station_toei,
        "station-seibu" to R.drawable.map_station_seibu,
        "station-tobu" to R.drawable.map_station_tobu,
        "station-tokyu" to R.drawable.map_station_tokyu,
        "station-rail" to R.drawable.map_station_rail,
        "station-rail-both" to R.drawable.map_station_rail_both,
        "station-rail-jr-metro" to R.drawable.map_station_rail_jr_metro,
        "station-rail-jr-toei" to R.drawable.map_station_rail_jr_toei,
        "station-rail-private-metro" to R.drawable.map_station_rail_private_metro,
        "station-rail-private-toei" to R.drawable.map_station_rail_private_toei,
        "station-rail-metro-toei" to R.drawable.map_station_rail_metro_toei,
        "station-rail-jr-private-metro" to R.drawable.map_station_rail_jr_private_metro,
        "station-rail-jr-private-toei" to R.drawable.map_station_rail_jr_private_toei,
        "station-rail-jr-metro-toei" to R.drawable.map_station_rail_jr_metro_toei,
        "station-rail-private-metro-toei" to R.drawable.map_station_rail_private_metro_toei,
        "station-rail-jr-private-metro-toei" to R.drawable.map_station_rail_jr_private_metro_toei,
        "station-rail-jr-seibu" to R.drawable.map_station_rail_jr_seibu,
        "station-rail-seibu-metro" to R.drawable.map_station_rail_seibu_metro,
        "station-rail-seibu-toei" to R.drawable.map_station_rail_seibu_toei,
        "station-rail-seibu-private" to R.drawable.map_station_rail_seibu_private,
        "station-rail-jr-seibu-metro" to R.drawable.map_station_rail_jr_seibu_metro,
        "station-rail-jr-seibu-toei" to R.drawable.map_station_rail_jr_seibu_toei,
        "station-rail-seibu-metro-toei" to R.drawable.map_station_rail_seibu_metro_toei,
        "station-rail-jr-seibu-metro-toei" to R.drawable.map_station_rail_jr_seibu_metro_toei,
        "station-rail-jr-tobu" to R.drawable.map_station_rail_jr_tobu,
        "station-rail-tobu-metro" to R.drawable.map_station_rail_tobu_metro,
        "station-rail-tobu-toei" to R.drawable.map_station_rail_tobu_toei,
        "station-rail-tobu-private" to R.drawable.map_station_rail_tobu_private,
        "station-rail-tobu-seibu" to R.drawable.map_station_rail_tobu_seibu,
        "station-rail-jr-tobu-metro" to R.drawable.map_station_rail_jr_tobu_metro,
        "station-rail-jr-tobu-toei" to R.drawable.map_station_rail_jr_tobu_toei,
        "station-rail-tobu-metro-toei" to R.drawable.map_station_rail_tobu_metro_toei,
        "station-rail-jr-tobu-seibu" to R.drawable.map_station_rail_jr_tobu_seibu,
        "station-rail-jr-tobu-metro-toei" to R.drawable.map_station_rail_jr_tobu_metro_toei,
        "station-rail-jr-seibu-tobu-metro" to R.drawable.map_station_rail_jr_seibu_tobu_metro,
        "station-rail-jr-tokyu" to R.drawable.map_station_rail_jr_tokyu,
        "station-rail-tokyu-metro" to R.drawable.map_station_rail_tokyu_metro,
        "station-rail-tokyu-toei" to R.drawable.map_station_rail_tokyu_toei,
        "station-rail-tokyu-private" to R.drawable.map_station_rail_tokyu_private,
        "station-rail-tokyu-seibu" to R.drawable.map_station_rail_tokyu_seibu,
        "station-rail-tokyu-tobu" to R.drawable.map_station_rail_tokyu_tobu,
        "station-rail-jr-tokyu-metro" to R.drawable.map_station_rail_jr_tokyu_metro,
        "station-rail-jr-tokyu-toei" to R.drawable.map_station_rail_jr_tokyu_toei,
        "station-rail-jr-tokyu-private" to R.drawable.map_station_rail_jr_tokyu_private,
        "station-rail-tokyu-metro-toei" to R.drawable.map_station_rail_tokyu_metro_toei,
        "station-rail-tokyu-private-metro" to R.drawable.map_station_rail_tokyu_private_metro,
        "station-rail-jr-tokyu-metro-toei" to R.drawable.map_station_rail_jr_tokyu_metro_toei,
        "station-rail-jr-tobu-tokyu-metro" to R.drawable.map_station_rail_jr_tobu_tokyu_metro,
        "station-rail-jr-seibu-tokyu-metro" to R.drawable.map_station_rail_jr_seibu_tokyu_metro,
        "poi-level-crossing" to R.drawable.map_poi_level_crossing
    )) {
        withImage(id, requireNotNull(ContextCompat.getDrawable(context, drawable)))
    }

    // 施設種別ごとの Google Maps 風水滴ピンアイコンを登録（信号交差点は 🚥 絵文字バッジを維持）
    for (spec in POI_VECTOR_SPECS) {
        runCatching {
            val bmp = if (spec.id == "poi-junction") {
                createTrafficSignalEmojiBadgeBitmap(context)
            } else {
                createPoiVectorBadgeBitmap(context, spec)
            }
            withImage(spec.id, bmp)
        }
    }

    // 目的地選択用の Google Maps 風レッド・ドロップピンを登録
    runCatching {
        withImage("poi-destination", createDestinationPinBitmap(context))
    }

    // 路線バス リアルタイム走行車両アイコン（事業者カラー別ベクターバス＋ステータス表示）
    runCatching {
        // 西東京バス（赤）
        withImage("bus-emoji-ontime", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = false, accentColorHex = "#C0262D"))
        withImage("bus-emoji-delayed", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = true, accentColorHex = "#C0262D"))
        // 京王バス（青）
        withImage("bus-emoji-keio-ontime", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = false, accentColorHex = "#0052A5"))
        withImage("bus-emoji-keio-delayed", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = true, accentColorHex = "#0052A5"))
        // 神奈中バス（オレンジ）
        withImage("bus-emoji-kanachu-ontime", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = false, accentColorHex = "#EA580C"))
        withImage("bus-emoji-kanachu-delayed", RealtimeBusMarkerHelper.createBusEmojiBitmap(context, isDelayed = true, accentColorHex = "#EA580C"))
        withImage("bus-emoji", RealtimeBusMarkerHelper.createPlainBusEmojiBitmap(context))
    }
}
