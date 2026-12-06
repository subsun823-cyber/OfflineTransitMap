package com.example.offlinetransitmap

import org.json.JSONObject
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory

// 経路や駅の色は識別に使うため、背景地図の配色だけを変える。
internal fun mapPaintColor(dark: Boolean, id: String, property: String, light: String): String {
    if (!dark || id.startsWith("route-") || id == "nav-line" || id == "stations" || id == "stations-rail") return light
    val suffix = id.substringAfterLast("-", "")
    val baseId = if (KantoPrefectures.nationalList.any { it.id == suffix }) id.removeSuffix("-$suffix") else id
    return when (property) {
        "background-color" -> "#1d222a"
        "text-halo-color" -> "#1d222a"
        "text-color" -> when {
            baseId == "pois-infra-symbols" -> "#bdc1c6"
            baseId.startsWith("pois") || baseId.startsWith("key-pois") -> "#90caf9"
            baseId == "water-name" -> "#82b8de"
            baseId == "roads-name" -> "#aeb9c7"
            baseId == "rail-name" || baseId == "transit-rail-name" -> "#c4d3e3"
            baseId == "station-name" -> "#ff9c97"
            baseId == "station-name-rail" -> "#80cbc4"
            else -> "#e8eaed"
        }
        "fill-color" -> when (baseId) {
            "water" -> "#183e57"
            "landuse-green", "natural-green" -> "#263c30"
            "landuse-urban" -> "#232933"
            "landuse-hospital" -> "#3d2b35"
            "landuse-school" -> "#32353d"
            "buildings" -> "#272e38"
            else -> "#252c35"
        }
        "fill-outline-color" -> when (baseId) {
            "water" -> "#245373"
            else -> "#333c48"
        }
        "line-color" -> when {
            baseId == "water-line" -> "#285974"
            baseId == "boundaries" -> "#5f6c7d"
            baseId == "rail-yard" || baseId == "transit-rail-yard" -> "#485566"
            baseId == "rail-subway" || baseId == "transit-rail-subway" -> "#5e7b9c"
            baseId == "rail-private" || baseId == "transit-rail-private" -> "#6e7b8b"
            baseId == "rail-jr-casing" || baseId == "transit-rail-jr-casing" -> "#8d98a8"
            baseId == "rail-jr-dash" || baseId == "transit-rail-jr-dash" -> "#242b35"
            baseId == "rail-shinkansen-casing" || baseId == "transit-rail-shinkansen-casing" -> "#689fd8"
            baseId == "rail-shinkansen-dash" || baseId == "transit-rail-shinkansen-dash" -> "#242b35"
            baseId.endsWith("casing") -> "#151a22"
            baseId == "roads-highway" -> "#b9914e"
            baseId == "roads-major" -> "#6b7c93"
            baseId == "roads-medium" -> "#4b586b"
            baseId == "roads-minor" -> "#3a4554"
            baseId == "roads-base" -> "#2e3744"
            baseId == "roads-path" -> "#7e8b9c"
            else -> "#4b586b"
        }
        else -> light
    }
}

internal data class PoiPresentation(val names: Boolean, val icons: Boolean) {
    val symbolsVisible: Boolean get() = names || icons
    val textSize: Float get() = if (names) 11f else 0f
    val iconSize: Float get() = if (icons) 1f else 0f
}

// スタイル読込時のライト色を保持し、切替時に正確に戻す。地図・カメラを再生成しない。
internal class MapAppearance(private val style: Style) {
    private data class PaintColor(val layer: String, val property: String, val light: String)

    private val colors: List<PaintColor> = buildList {
        if (style.getSource("stations") != null) {
            val layers = JSONObject(style.json).getJSONArray("layers")
            for (i in 0 until layers.length()) {
                val layer = layers.getJSONObject(i)
                val id = layer.getString("id")
                val source = layer.optString("source")
                if (!source.startsWith("protomaps") && id != "background" && !id.startsWith("station-name") && id != "key-pois-symbols") continue
                val paint = layer.optJSONObject("paint") ?: continue
                for (property in listOf("background-color", "fill-color", "fill-outline-color", "line-color", "text-color", "text-halo-color")) {
                    val value = paint.opt(property)
                    if (value is String) add(PaintColor(id, property, value))
                }
            }
        }
    }

    fun apply(dark: Boolean, preferences: AppPreferences) {
        for ((id, property, light) in colors) {
            val color = mapPaintColor(dark, id, property, light)
            val value = when (property) {
                "background-color" -> PropertyFactory.backgroundColor(color)
                "fill-color" -> PropertyFactory.fillColor(color)
                "fill-outline-color" -> PropertyFactory.fillOutlineColor(color)
                "line-color" -> PropertyFactory.lineColor(color)
                "text-color" -> PropertyFactory.textColor(color)
                else -> PropertyFactory.textHaloColor(color)
            }
            style.getLayer(id)?.setProperties(value)
        }
        val poi = PoiPresentation(preferences.showPoiNames, preferences.showPoiIcons)
        val poiLabelColorExpr = Expression.raw(
            if (dark) POI_LABEL_COLOR_EXPRESSION_DARK else POI_LABEL_COLOR_EXPRESSION_LIGHT
        )
        fun visibility(visible: Boolean) = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
        for (layer in style.layers) {
            val layerId = layer.id
            if (layerId == "pois-dot" || layerId.startsWith("pois-dot-")) layer.setProperties(visibility(poi.icons))
            if (layerId == "pois-name" || layerId.startsWith("pois-name-")) layer.setProperties(visibility(poi.names))
            if (layerId == "pois-symbols" || layerId.startsWith("pois-symbols-") || layerId == "key-pois-symbols") {
                layer.setProperties(
                    visibility(poi.symbolsVisible),
                    PropertyFactory.iconSize(poi.iconSize),
                    PropertyFactory.iconOpacity(if (poi.icons) 1f else 0f),
                    PropertyFactory.iconOptional(!poi.icons),
                    PropertyFactory.textSize(poi.textSize),
                    PropertyFactory.textOpacity(if (poi.names) 1f else 0f),
                    PropertyFactory.textColor(poiLabelColorExpr)
                )
            }
            if (layerId == "pois-infra-symbols" || layerId.startsWith("pois-infra-symbols-")) {
                layer.setProperties(
                    visibility(poi.symbolsVisible),
                    PropertyFactory.iconSize(poi.iconSize),
                    PropertyFactory.iconOpacity(if (poi.icons) 1f else 0f),
                    PropertyFactory.iconOptional(!poi.icons),
                    PropertyFactory.textSize(if (poi.names) 10.5f else 0f),
                    PropertyFactory.textOpacity(if (poi.names) 1f else 0f)
                )
            }
        }
    }
}
