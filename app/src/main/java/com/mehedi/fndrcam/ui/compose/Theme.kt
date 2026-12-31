package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.mehedi.fndrcam.R
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Central matte monochromatic camera-hardware tokens.
 * Deep black deck, solid charcoal controls (#141414-#1E1E1E), thin subtle
 * borders, tonal graphite for selected states (white is reserved for the
 * shutter, primary CTAs and small status dots), muted grey for inactive.
 * Colour is restrained to reference accents (orange/red/blue, bronze plate).
 */
object CamTokens {
    val Bg = Color(0xFF060606)              // deep black
    val BgTop = Color(0xFF0C0C0C)           // ground tonal falloff (with grain, never flat)
    val BgBottom = Color(0xFF040404)
    val Deck = Color(0xFF141414)            // solid lower deck
    val DeckTop = Color(0xFF1B1B1B)         // reference phone-body charcoal
    val DeckBottom = Color(0xFF101010)
    val Surface = Color(0xFF1D1D1D)         // charcoal control face
    val SurfaceTop = Color(0xFF1F1F1F)      // raised matte face, lit from above
    val SurfaceBottom = Color(0xFF111111)
    val SurfaceAlt = Color(0xFF222222)      // slightly raised charcoal
    val SurfacePressed = Color(0xFF121212)  // pressed / recessed charcoal
    val PressedTop = Color(0xFF101010)
    val PressedBottom = Color(0xFF181818)
    val Track = Color(0xFF111111)           // recessed slider / switch track
    val TrackTop = Color(0xFF0D0D0D)        // recessed well: dark at top
    val TrackBottom = Color(0xFF191919)     // catches light at the bottom lip
    val Selected = Color(0xFF303030)        // tonal selected: lighter graphite, never a white block
    val SelectedTop = Color(0xFF333333)     // raised graphite face, lit from above
    val SelectedBottom = Color(0xFF232323)
    val SelectedBorder = Color(0xFF4A4A4A)  // selected hairline, one step lighter
    val TagTop = Color(0xFF2A2A2A)          // recessed AUTO tag face
    val TagBottom = Color(0xFF202020)
    val TagBorder = Color(0xFF3A3A3A)
    val PrimaryTop = Color(0xFFF7F7F7)      // refined off-white: main CTA only (Save/Done)
    val PrimaryBottom = Color(0xFFE2E2E2)
    val PrimaryBorder = Color(0xFFCFCFCF)
    val Border = Color(0xFF272727)          // thin subtle border
    val BorderSubtle = Color(0xFF232323)    // hairline divider
    val Ink = Color(0xFFF5F5F5)             // primary text / active
    val Icon = Color(0xFFE8E8E8)            // thin line icons
    val Muted = Color(0xFF9A9A9A)           // secondary text / inactive
    val Faint = Color(0xFF6E6E6E)           // tertiary labels, inactive ticks
    val Accent = Color(0xFFFFFFFF)          // active accent is white
    val Orange = Color(0xFFF06428)          // restrained reference accent: mode/profile/record
    val Red = Color(0xFFE5482E)
    val Blue = Color(0xFF4A7DFF)
    val Bronze = Color(0xFFB98A56)          // Minimal plate central area
    val AccentInk = Color(0xFF111111)       // text on a light selected face
    val Shutter = Color(0xFFF2F2F2)         // matte off-white shutter disc
    val ShutterHi = Color(0xFFFFFFFF)       // shutter radial highlight (upper left)
    val ShutterLo = Color(0xFFD6D6D6)       // shutter radial falloff (lower right)
    val ShutterRing = Color(0xFF0A0A0A)     // dark ring around the shutter
    val Corner = 14.dp
    val PanelCorner = 20.dp
    val PillCorner = 999.dp
    val MinTouch = 48.dp
}

/**
 * Inter (OFL) — closest freely bundleable SF Pro-like family; SF Pro itself
 * cannot be redistributed in an Android app. Same family as XML/View UI.
 */
val CamFontFamily = FontFamily(
    Font(R.font.inter_light, FontWeight.Light),
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold)
)

/** Tabular figures for camera readouts so values never jitter or collide. */
const val TABULAR = "tnum"

private fun interTypography(): Typography {
    val base = Typography()
    fun TextStyle.inter() = copy(fontFamily = CamFontFamily)
    return Typography(
        displayLarge = base.displayLarge.inter(), displayMedium = base.displayMedium.inter(),
        displaySmall = base.displaySmall.inter(), headlineLarge = base.headlineLarge.inter(),
        headlineMedium = base.headlineMedium.inter(), headlineSmall = base.headlineSmall.inter(),
        titleLarge = base.titleLarge.inter(), titleMedium = base.titleMedium.inter(),
        titleSmall = base.titleSmall.inter(), bodyLarge = base.bodyLarge.inter(),
        bodyMedium = base.bodyMedium.inter(), bodySmall = base.bodySmall.inter(),
        labelLarge = base.labelLarge.inter(), labelMedium = base.labelMedium.inter(),
        labelSmall = base.labelSmall.inter()
    )
}

@Composable
fun CkmraComposeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        typography = interTypography(),
        colorScheme = darkColorScheme(
            background = CamTokens.Bg,
            surface = CamTokens.Surface,
            surfaceVariant = CamTokens.SurfaceAlt,
            primary = CamTokens.Accent,
            onPrimary = CamTokens.AccentInk,
            onBackground = CamTokens.Ink,
            onSurface = CamTokens.Ink,
            onSurfaceVariant = CamTokens.Muted,
            outline = CamTokens.Border
        )
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides TextStyle(fontFamily = CamFontFamily),
            content = content
        )
    }
}

@Preview(name = "MatteTokens", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun ThemePreview() = CkmraComposeTheme {
    Column(Modifier.matteGround().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("CKMRA · MATTE", color = CamTokens.Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.6.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(CamTokens.SurfacePressed, CamTokens.Surface, CamTokens.SurfaceAlt, CamTokens.Border, CamTokens.Muted, CamTokens.Selected)
                .forEach { Box(Modifier.size(40.dp).clip(RoundedCornerShape(CamTokens.Corner)).background(it)) }
            Box(Modifier.size(40.dp).clip(CircleShape).background(CamTokens.Shutter))
        }
        Text("Selected is tonal graphite. Inactive is muted grey.", color = CamTokens.Muted, fontSize = 11.sp)
    }
}
