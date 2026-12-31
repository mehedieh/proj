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
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.mehedi.fndrcam.R
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Central matte monochromatic camera-hardware tokens.
 * Deep charcoal-black matte controls with fine micro-grain (Mehedi v24 reference), thin dark-grey
 * borders, tonal graphite for selected states (white is reserved for the
 * shutter, primary CTAs and small status dots), muted grey for inactive.
 * Colour is restrained to reference accents (orange/red/blue, bronze plate).
 */
object CamTokens {
    val Bg = Color(0xFF171717)              // deep black
    val BgTop = Color(0xFF161616)           // ground tonal falloff (with grain, never flat)
    val BgBottom = Color(0xFF101010)
    val Deck = Color(0xFF171717)            // solid lower deck
    val DeckTop = Color(0xFF181818)         // reference phone-body charcoal
    val DeckBottom = Color(0xFF111111)
    val Surface = Color(0xFF1A1A1A)         // charcoal control face
    val SurfaceTop = Color(0xFF1E1E1E)      // raised matte face, lit from above
    val SurfaceBottom = Color(0xFF121212)
    val SurfaceAlt = Color(0xFF202020)      // slightly raised charcoal
    val SurfacePressed = Color(0xFF121212)  // pressed / recessed charcoal
    val PressedTop = Color(0xFF101010)
    val PressedBottom = Color(0xFF181818)
    val Track = Color(0xFF111111)           // recessed slider / switch track
    val TrackTop = Color(0xFF0D0D0D)        // recessed well: dark at top
    val TrackBottom = Color(0xFF191919)     // catches light at the bottom lip
    val Selected = Color(0xFF363636)        // tonal selected: lighter graphite, never a white block
    val SelectedTop = Color(0xFF363636)     // raised graphite face, lit from above
    val SelectedBottom = Color(0xFF282828)
    val SelectedBorder = Color(0xFF4A4A4A)  // selected hairline, one step lighter
    val TagTop = Color(0xFF2A2A2A)          // recessed AUTO tag face
    val TagBottom = Color(0xFF202020)
    val TagBorder = Color(0xFF3A3A3A)
    val PrimaryTop = Color(0xFFF7F7F7)      // refined off-white: main CTA only (Save/Done)
    val PrimaryBottom = Color(0xFFE2E2E2)
    val PrimaryBorder = Color(0xFFCFCFCF)
    val Border = Color(0xFF2C2C2C)          // hairline border, one tonal step up
    val BorderSubtle = Color(0xFF232323)    // hairline divider
    val Ink = Color(0xFFF5F5F5)             // primary text / active
    val Icon = Color(0xFFE8E8E8)            // thin line icons
    val Muted = Color(0xFFA6A6A6)           // secondary text / inactive
    val Faint = Color(0xFF737373)           // tertiary labels, inactive ticks
    val Accent = Color(0xFFFFFFFF)          // active accent is white
    val Orange = Color(0xFFF2622E)          // restrained reference accent: mode/profile/record
    val Red = Color(0xFFE5482E)
    val Blue = Color(0xFF4A7DFF)
    val Bronze = Color(0xFFAE804E)          // Minimal plate central area
    val AccentInk = Color(0xFF111111)       // text on a light selected face
    val Shutter = Color(0xFFEAEAEA)         // matte off-white shutter disc
    val ShutterHi = Color(0xFFFFFFFF)       // shutter radial highlight (upper left)
    val ShutterLo = Color(0xFFC9C9C9)       // shutter radial falloff (lower right)
    val ShutterRing = Color(0xFF0A0A0A)     // dark ring around the shutter
    val Corner = 14.dp
    val PanelCorner = 20.dp
    val PillCorner = 999.dp
    val MinTouch = 48.dp
    // 4dp placement scale: every pad/gap in chrome is one of these.
    val Space1 = 4.dp; val Space2 = 8.dp; val Space3 = 12.dp
    val Space4 = 16.dp; val Space5 = 20.dp; val Space6 = 24.dp

    // ---- v18 spec palette (flat discipline: solid fills, hairline dividers,
    // no gradients/shadows in spec components). Plate tokens above still win
    // on the action plates (orange/bronze references); spec surfaces use these.
    val BgSpec = Color(0xFF171717)          // spec ground
    val SurfaceSpec = Color(0xFF1A1A1A)     // spec card / rail / strip surface
    val Divider = Color(0xFF262626)         // spec hairline divider / border
    val InkSpec = Color(0xFFF2F4F3)         // spec primary text
    val Secondary = Color(0xFF8D979B)       // spec secondary / inactive text
    val AccentTeal = Color(0xFF3FC8B0)      // spec active accent (tabs, rail, sliders)

    // ---- v19 premium plate tokens (reference hardware fidelity) ----
    val PlateBlack = Color(0xFF0B0B0B)      // Professional plate field: deep black
    val PlateTop = Color(0xFF101010)        // plate field lit from above
    val PlateBottom = Color(0xFF070707)
    val BandTop = Color(0xFF202020)         // Professional lower inset band: lighter than field
    val BandBottom = Color(0xFF171717)
    val KeyBlack = Color(0xFF111111)        // ring / corner-circle centre
    val KeyBlackTop = Color(0xFF151515)
    val KeyBlackBottom = Color(0xFF111111)
    val Hairline = Color(0xFF333333)        // readout underlines, plate edge
    val HairlineSoft = Color(0xFF222222)    // divider between ring keys
    val SelectedPill = Color(0xFF3D3D3D)    // M/S/I selected light-grey circle
    val SelectedPillTop = Color(0xFF474747)
    val OrangeKey = Color(0xFFF2622E)       // SK / NT orange key ink
    val OrangeKeyDeep = Color(0xFFD94F1E)
    val RedKey = Color(0xFFE8482B)          // NT record-red key
    val ChipDark = Color(0xFF2A140E)        // camera-glyph chip inside SK key
    val BronzeHi = Color(0xFFB98A56)        // bronze field, lit edge
    val BronzeMid = Color(0xFFAE804E)
    val BronzeLo = Color(0xFF9C7143)        // bronze field falloff
    val BronzeEdge = Color(0xFF6E4E2B)      // bronze panel hairline
    val SilverHi = Color(0xFFFFFFFF)        // shutter radial highlight
    val SilverMid = Color(0xFFE7E7E7)       // shutter silver body
    val SilverLo = Color(0xFFC9C9C9)        // shutter radial falloff
    val SilverEdge = Color(0xFF9A9A9A)      // shutter inner hairline ring
    val ReadoutInk = Color(0xFFF4F4F4)      // plain readout values
    val ReadoutMuted = Color(0xFF8E8E8E)    // plain readout labels

    // ---- v23 light Profiles sheet (reference: black header, off-white body) ----
    val SheetLight = Color(0xFFF2F0EB)      // warm off-white sheet ground
    val CardWhite = Color(0xFFFFFFFF)       // profile card face
    val CardBorderLight = Color(0xFFE7E3DA) // card hairline on light ground
    val InkDark = Color(0xFF171717)         // primary text on light
    val MutedDark = Color(0xFF7A766E)       // secondary text on light (warm grey)
    val FaintDark = Color(0xFFA39E93)       // tertiary / slot label on light
    val PillGreyLight = Color(0xFFE9E6DF)   // ACTIVATE pill face
    val HairlineLight = Color(0xFFDDD8CD)   // dividers on light ground
    val SlotDark = Color(0xFF222222)        // unselected slot key face
    val SlotOrange = Color(0xFFF04E23)      // NT slot key
    val SlotBronze = Color(0xFFA9713F)      // NO slot key
}

/**
 * Inter (OFL) with an SF Pro treatment. SF Pro itself cannot legally be
 * bundled/redistributed in an Android APK, so it is NOT downloaded or
 * shipped; Inter is the closest freely bundleable SF-like family and gets
 * the SF optical rules instead: tight tracking (-0.02em) on headlines,
 * labels and values, wide tracking ONLY on small-caps section labels,
 * Semibold labels / Medium values / Regular secondary, tabular figures
 * for every numeric readout, and trimmed line boxes (no font padding) so
 * text centres optically inside pills and keys instead of sitting low.
 * Same family as the XML/View UI (res/font/inter.xml).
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

/**
 * Numeric/readout face. This used to be the platform monospace, which read
 * cheap next to Inter; tabular Inter keeps fixed-width digits in the same
 * family. Name kept for existing callers.
 */
val MonoFontFamily: FontFamily = CamFontFamily

/** Trimmed line box: glyphs centre on the optical centre of their key. */
@OptIn(ExperimentalTextApi::class)
private val TrimmedLine = TextStyle(
    fontFamily = CamFontFamily,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both
    )
)

/**
 * The one type scale for all camera chrome. Pick a token; do not invent
 * sp values at call sites. Sizes step 8/10/11/12/13/15/17/20/23/27.
 */
object CamType {
    val Display = TrimmedLine.copy(fontSize = 27.sp, lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp)
    val Title = TrimmedLine.copy(fontSize = 20.sp, lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp)
    val Headline = TrimmedLine.copy(fontSize = 17.sp, lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.35).sp)
    /** Large SS/EV value inside a pill. */
    val ValueLarge = TrimmedLine.copy(fontSize = 23.sp, lineHeight = 26.sp,
        fontWeight = FontWeight.Medium, letterSpacing = (-0.45).sp,
        fontFeatureSettings = TABULAR)
    /** Plate readout value (SS / EV / ISO). */
    val Value = TrimmedLine.copy(fontSize = 15.sp, lineHeight = 18.sp,
        fontWeight = FontWeight.Medium, letterSpacing = (-0.3).sp,
        fontFeatureSettings = TABULAR)
    val ValueSmall = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.Medium, letterSpacing = (-0.25).sp,
        fontFeatureSettings = TABULAR)
    /** Key / chip label. */
    val Label = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp)
    val LabelSmall = TrimmedLine.copy(fontSize = 12.sp, lineHeight = 15.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    /** Short codes on keys: FVL, SK, NT, AF, M/S/I. Tight, never tracked out. */
    val Code = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val Body = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 18.sp,
        fontWeight = FontWeight.Normal, letterSpacing = (-0.2).sp)
    val Secondary = TrimmedLine.copy(fontSize = 12.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.Normal, letterSpacing = (-0.15).sp)
    /** Small-caps section label: the ONLY wide-tracked style. */
    val Caption = TrimmedLine.copy(fontSize = 10.sp, lineHeight = 13.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
    /** Micro label under a value / inside a key (MM, GAL, ISO). */
    val Micro = TrimmedLine.copy(fontSize = 8.sp, lineHeight = 10.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)

    // ---- v23 per-element scale: every option type has ONE deliberate
    // size/weight/tracking. Reference (element -> size/weight/tracking):
    //   ScreenTitle 15 SemiBold +2.2 | SectionLabel 12 SemiBold +1.4
    //   SlotCode 21 Bold -0.4       | SlotLabel 10 SemiBold +1.0
    //   CardName 30 Bold -0.8       | SpecLine 13 Medium -0.2
    //   SpecValue 12.5 SemiBold     | PillLabel 11 Bold +0.8
    //   Tab 13 Semi/Medium +0.4     | LookCode 17 SemiBold -0.3
    //   DeckValue 15 Medium tnum    | DeckLabel 10 SemiBold +0.9
    //   Focal 13 SemiBold tnum      | TopBar 12 Medium tnum
    //   UtilityTile 15 SemiBold     | Button 13 SemiBold +1.2 (caps)
    val ScreenTitle = TrimmedLine.copy(fontSize = 15.sp, lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 2.2.sp)
    val SectionLabel = TrimmedLine.copy(fontSize = 12.sp, lineHeight = 15.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
    val SlotCode = TrimmedLine.copy(fontSize = 21.sp, lineHeight = 24.sp,
        fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    val SlotLabel = TrimmedLine.copy(fontSize = 10.sp, lineHeight = 13.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.0.sp)
    val CardName = TrimmedLine.copy(fontSize = 30.sp, lineHeight = 34.sp,
        fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp)
    val SpecLine = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 17.sp,
        fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp,
        fontFeatureSettings = TABULAR)
    val SpecValue = TrimmedLine.copy(fontSize = 12.5.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp,
        fontFeatureSettings = TABULAR)
    val PillLabel = TrimmedLine.copy(fontSize = 11.sp, lineHeight = 14.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
    val Tab = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp)
    val TabInactive = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp)
    val LookCode = TrimmedLine.copy(fontSize = 17.sp, lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val DeckLabel = TrimmedLine.copy(fontSize = 10.sp, lineHeight = 13.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.9.sp)
    val Focal = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp,
        fontFeatureSettings = TABULAR)
    val TopBar = TrimmedLine.copy(fontSize = 12.sp, lineHeight = 15.sp,
        fontWeight = FontWeight.Medium, letterSpacing = (-0.15).sp,
        fontFeatureSettings = TABULAR)
    val UtilityTile = TrimmedLine.copy(fontSize = 15.sp, lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp,
        fontFeatureSettings = TABULAR)
    val Button = TrimmedLine.copy(fontSize = 13.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
}

private fun interTypography(): Typography {
    val base = Typography()
    fun TextStyle.sf(size: Int, weight: FontWeight, tracking: Double) = copy(
        fontFamily = CamFontFamily, fontSize = size.sp,
        lineHeight = (size * 1.22f).sp, fontWeight = weight,
        letterSpacing = tracking.sp
    )
    return Typography(
        displayLarge = base.displayLarge.sf(32, FontWeight.SemiBold, -0.7),
        displayMedium = base.displayMedium.sf(28, FontWeight.SemiBold, -0.6),
        displaySmall = base.displaySmall.sf(24, FontWeight.SemiBold, -0.5),
        headlineLarge = base.headlineLarge.sf(22, FontWeight.SemiBold, -0.45),
        headlineMedium = base.headlineMedium.sf(20, FontWeight.SemiBold, -0.4),
        headlineSmall = base.headlineSmall.sf(17, FontWeight.SemiBold, -0.35),
        titleLarge = base.titleLarge.sf(17, FontWeight.SemiBold, -0.35),
        titleMedium = base.titleMedium.sf(15, FontWeight.SemiBold, -0.3),
        titleSmall = base.titleSmall.sf(13, FontWeight.SemiBold, -0.25),
        bodyLarge = base.bodyLarge.sf(15, FontWeight.Normal, -0.25),
        bodyMedium = base.bodyMedium.sf(13, FontWeight.Normal, -0.2),
        bodySmall = base.bodySmall.sf(12, FontWeight.Normal, -0.15),
        labelLarge = base.labelLarge.sf(13, FontWeight.SemiBold, -0.2),
        labelMedium = base.labelMedium.sf(12, FontWeight.SemiBold, -0.15),
        labelSmall = base.labelSmall.sf(10, FontWeight.SemiBold, 0.9)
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
        // Default for every Text that does not pin its own style: Inter,
        // tight SF tracking, trimmed line box. Explicit styles merge over it.
        CompositionLocalProvider(
            LocalTextStyle provides TrimmedLine.copy(
                fontSize = 13.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Normal, letterSpacing = (-0.2).sp
            ),
            content = content
        )
    }
}

@Preview(name = "MatteTokens", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun ThemePreview() = CkmraComposeTheme {
    Column(Modifier.matteGround().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("CKMRA", color = CamTokens.Ink, style = CamType.Caption)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(CamTokens.SurfacePressed, CamTokens.Surface, CamTokens.SurfaceAlt, CamTokens.Border, CamTokens.Muted, CamTokens.Selected)
                .forEach { Box(Modifier.size(40.dp).clip(RoundedCornerShape(CamTokens.Corner)).background(it)) }
            Box(Modifier.size(40.dp).clip(CircleShape).background(CamTokens.Shutter))
        }
        Text("Selected is tonal graphite. Inactive is muted grey.", color = CamTokens.Muted, style = CamType.Secondary)
    }
}
