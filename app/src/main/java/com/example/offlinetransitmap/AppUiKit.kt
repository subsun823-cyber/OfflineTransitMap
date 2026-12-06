package com.example.offlinetransitmap

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** カテゴリ毎のアクセントカラー（アイコンタイル・ピル等で共通利用） */
fun placeCategoryAccent(category: PlaceCategory?): Color = when (category) {
    PlaceCategory.STATION -> Color(0xFF1B4F9C)
    PlaceCategory.BUS_STOP -> Color(0xFF0F766E)
    PlaceCategory.LANDMARK -> Color(0xFFBE185D)
    PlaceCategory.COMMERCIAL -> Color(0xFFD97706)
    PlaceCategory.LEISURE -> Color(0xFF7E22CE)
    PlaceCategory.PARK -> Color(0xFF15803D)
    PlaceCategory.FACILITY -> Color(0xFF0369A1)
    PlaceCategory.TRANSPORT -> Color(0xFF4338CA)
    PlaceCategory.CROSSING -> Color(0xFFB91C1C)
    null -> Color(0xFF1B4F9C)
}

/** ブランドグラデーション（コバルトインディゴ → エメラルドティール） */
@Composable
fun brandGradient(): Brush {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f
    return if (isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF1A3A6E),
                Color(0xFF124E5B)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                cs.primary,
                Color(0xFF14637A),
                cs.tertiary
            )
        )
    }
}

/** 淡いトーナル背景グラデーション（カードやセクションの奥行き表現） */
@Composable
fun subtleTonalBrush(): Brush {
    val cs = MaterialTheme.colorScheme
    return Brush.linearGradient(
        colors = listOf(
            cs.primaryContainer.copy(alpha = 0.52f),
            cs.tertiaryContainer.copy(alpha = 0.34f)
        )
    )
}

/** 色付きの角丸ベクターアイコンタイル */
@Composable
fun VectorIconTile(
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    filled: Boolean = false
) {
    val bgColor = if (filled) accent else accent.copy(alpha = 0.13f)
    val fgColor = if (filled) Color.White else accent
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fgColor,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** 互換ヘルパー：文字／記号タイル */
@Composable
fun EmojiTile(
    emoji: String,
    accent: Color,
    size: Int = 44,
    filled: Boolean = false
) {
    val bgColor = remember(accent, filled) {
        if (filled) accent else accent.copy(alpha = 0.12f)
    }
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = emoji,
            fontSize = (size * 0.42f).sp,
            fontWeight = FontWeight.Bold,
            color = if (filled) Color.White else accent
        )
    }
}

/** 画面上部のリッチなブランドグラデーションヘッダー（コバルト→ティール系） */
@Composable
fun BrandHeaderBanner(
    title: String,
    subtitle: String? = null,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    brush: Brush? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val headerBrush = brush ?: brandGradient()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(headerBrush)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.86f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            trailing?.invoke()
        }
    }
}

/** セクション見出し（アイコン付きまたはアクセントバー付き） */
@Composable
fun BoldSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(Modifier.width(9.dp))
        } else {
            Box(
                modifier = Modifier
                    .size(width = 3.5.dp, height = 16.dp)
                    .background(accent, RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}



/** マップアプリで馴染みのある配色（Google Maps 系のブルー・レッド・グリーン等） */
object MapsPalette {
    val Blue = Color(0xFF1A73E8)
    val BlueDark = Color(0xFF8AB4F8)
    val BlueTint = Color(0xFFE8F0FE)
    val Red = Color(0xFFD93025)
    val Green = Color(0xFF188038)
    val Amber = Color(0xFFE37400)
    val Orange = Color(0xFFE8710A)
    val Brown = Color(0xFFA56500)
    val Grey = Color(0xFF5F6368)
}

/** クイックチップのアクションに応じたアイコンと色を解決（Google Maps のカテゴリチップ風） */
private fun resolveQuickChipStyle(label: String, query: String): Pair<ImageVector, Color> = when {
    query == "__GO_HOME__" || query == "__HOME_ROUTE__" || query == "__SET_HOME__" -> AppIcons.Home to MapsPalette.Blue
    query == "__COMMUTE_HUB__" || query == "__MY_STATIONS__" -> AppIcons.Train to MapsPalette.Blue
    query.startsWith("__MY_STATION__:") || query.startsWith("__FAV_STATION__:") -> AppIcons.Train to MapsPalette.Blue
    query == "__OFFLINE_TOOLKIT__" -> AppIcons.Compass to MapsPalette.Green
    query == "__CONQUEST__" -> AppIcons.Trophy to MapsPalette.Amber
    query == "__EMERGENCY__" -> AppIcons.Shield to MapsPalette.Red
    query == "__BOOKMARKS__" || label.contains("保存") -> AppIcons.Bookmark to MapsPalette.Blue
    query.contains("コンビニ") || query.contains("スーパー") -> AppIcons.Store to MapsPalette.Blue
    query.contains("病院") -> AppIcons.Hospital to MapsPalette.Red
    query.contains("薬局") || query.contains("ドラッグ") -> AppIcons.Pharmacy to MapsPalette.Red
    query.contains("カフェ") -> AppIcons.Cafe to MapsPalette.Brown
    query.contains("公園") -> AppIcons.Park to MapsPalette.Green
    else -> AppIcons.Pin to MapsPalette.Grey
}

/**
 * ホーム画面の地図上に浮かぶ検索バーとクイックアクセスチップ（Google Maps 風）。
 * - 大きな角丸ピルの検索バー＋しっかりした影、右端に丸いアカウント風の設定ボタン
 * - 白いピル型チップ＋カテゴリ色のアイコン
 */
@Composable
fun HomeFloatingHeader(
    networkState: NetworkConnectionState,
    showCrossingButton: Boolean,
    quickChips: List<Pair<String, String>>,
    onSearchClick: () -> Unit,
    onQuickChipClick: (String) -> Unit,
    onSettingsClick: () -> Unit,
    onCrossingListClick: () -> Unit,
    modifier: Modifier = Modifier,
    bottomSlot: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f
    val panelColor = if (isDark) Color(0xFF2D2F33) else Color.White
    val blue = if (isDark) MapsPalette.BlueDark else MapsPalette.Blue
    val textMuted = if (isDark) Color(0xFFBDC1C6) else MapsPalette.Grey

    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 検索バー（ピル型・影のみで浮かせる）
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = panelColor,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Button, onClick = onSearchClick)
                        .padding(start = 18.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "検索",
                        tint = textMuted,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = "駅・施設・住所を検索",
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                        color = textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (networkState != NetworkConnectionState.ONLINE_FAST) {
                        val (statusText, dotColor) = when (networkState) {
                            NetworkConnectionState.OFFLINE -> "オフライン" to MapsPalette.Grey
                            NetworkConnectionState.SLOW_OR_METERED -> "低速" to MapsPalette.Orange
                            NetworkConnectionState.ONLINE_FAST -> "" to Color.Transparent
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(dotColor, CircleShape)
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = textMuted,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (showCrossingButton) {
                    Row(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clickable(role = Role.Button, onClick = onCrossingListClick)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Crossing,
                            contentDescription = null,
                            tint = MapsPalette.Red,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "踏切",
                            style = MaterialTheme.typography.labelLarge,
                            color = blue
                        )
                    }
                }

                // 右端の丸い設定ボタン（Google Maps のアカウントアイコン位置）
                Box(
                    modifier = Modifier
                        .padding(end = 9.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (isDark) Color(0xFF3C4043) else MapsPalette.BlueTint)
                        .clickable(role = Role.Button, onClick = onSettingsClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "設定",
                        tint = blue,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // カテゴリチップ（白いピル＋色付きアイコン）
        if (quickChips.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickChips.forEach { (label, query) ->
                    val (chipIcon, chipTint) = resolveQuickChipStyle(label, query)
                    Surface(
                        onClick = { onQuickChipClick(query) },
                        shape = RoundedCornerShape(50),
                        color = panelColor,
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .height(36.dp)
                                .padding(start = 12.dp, end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Icon(
                                imageVector = chipIcon,
                                contentDescription = null,
                                tint = if (isDark && chipTint == MapsPalette.Grey) MapsPalette.BlueDark else chipTint,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        bottomSlot?.invoke()
    }
}
