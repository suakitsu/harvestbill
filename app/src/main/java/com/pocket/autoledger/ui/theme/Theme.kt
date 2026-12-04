package com.pocket.autoledger.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

// Clean Frosted Liquid-Glass Minimalist Palette (清爽简约毛玻璃)
val GlassPrimary = Color(0xFF2563EB)
val GlassAccent = Color(0xFF38BDF8)
val GlassPrimarySoft = Color(0xFFE5F0FF)
val GlassCanvasBg = Color(0xFFEEF4FB)
val GlassCardBg = Color(0xDEFFFFFF)
val GlassCardSolid = Color(0xFFFFFFFF)
val GlassCardBorder = Color(0xEBFFFFFF)
val GlassStrokeSoft = Color(0xFFDCE7F5)
val GlassSkyTop = Color(0xFFDBEAFE)
val GlassSkyBottom = Color(0xFFE0F2FE)

val InkPrimary = Color(0xFF0F172A)
val InkSecondary = Color(0xFF64748B)
val ExpenseRed = Color(0xFFEF4444)
val IncomeGreen = Color(0xFF10B981)
val TransferSlate = Color(0xFF64748B)

private val LightColorScheme = lightColorScheme(
    primary = GlassPrimary,
    onPrimary = Color.White,
    primaryContainer = GlassPrimarySoft,
    onPrimaryContainer = Color(0xFF1D4ED8),
    secondary = GlassAccent,
    onSecondary = Color.White,
    secondaryContainer = GlassPrimarySoft,
    onSecondaryContainer = Color(0xFF1D4ED8),
    tertiary = IncomeGreen,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFECFDF5),
    onTertiaryContainer = Color(0xFF047857),
    background = GlassCanvasBg,
    onBackground = InkPrimary,
    surface = GlassCardSolid,
    onSurface = InkPrimary,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFEAF1FA),
    surfaceContainerHighest = Color(0xFFE2ECF8),
    outline = Color(0xFFCBD5E1),
    outlineVariant = GlassStrokeSoft,
    error = ExpenseRed,
    onError = Color.White
)

@Composable
fun AutoLedgerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        content = content
    )
}

fun categoryIconForKey(key: String): ImageVector = when (key) {
    "restaurant" -> Icons.Rounded.Restaurant
    "coffee" -> Icons.Rounded.LocalCafe
    "directions_car" -> Icons.Rounded.DirectionsCar
    "shopping_bag" -> Icons.Rounded.ShoppingBag
    "checkroom" -> Icons.Rounded.Checkroom
    "home" -> Icons.Rounded.Home
    "wifi" -> Icons.Rounded.Wifi
    "sports_esports" -> Icons.Rounded.SportsEsports
    "local_hospital" -> Icons.Rounded.LocalHospital
    "school" -> Icons.Rounded.School
    "card_giftcard" -> Icons.Rounded.CardGiftcard
    "payments" -> Icons.Rounded.Payments
    "redeem" -> Icons.Rounded.Redeem
    "replay" -> Icons.Rounded.Replay
    "trending_up" -> Icons.AutoMirrored.Rounded.TrendingUp
    "work" -> Icons.Rounded.Work
    "swap_horiz" -> Icons.Rounded.SwapHoriz
    "more_horiz" -> Icons.Rounded.MoreHoriz
    else -> Icons.Rounded.Category
}
