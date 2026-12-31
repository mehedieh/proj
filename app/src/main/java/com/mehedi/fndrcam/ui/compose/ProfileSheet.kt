package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Floating lens/mode key over the preview: charcoal hardware key, hairline
 * edge, mono code. (Signature unchanged; CameraControls places three.)
 */
@Composable
fun LensKey(text: String, description: String, textColor: Color = CamTokens.Ink,
            onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.size(52.dp).clip(shape)
        .background(Brush.verticalGradient(listOf(CamTokens.SurfaceTop, CamTokens.SurfaceBottom)))
        .matteGrain(0.03f, 0.04f)
        .matteInnerEdge(shape)
        .border(1.dp, CamTokens.Border, shape)
        .semantics { contentDescription = description }
        .clickable(interactionSource = remember { MutableInteractionSource() },
            indication = null) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
        },
        contentAlignment = Alignment.Center) {
        Text(text, color = textColor, style = CamType.Code, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** One stored profile as shown on a light card. Built in MainActivity from
 *  ProfileStore; [slot] is 1..4 (mode ordinal + 1). */
data class ProfileCard(
    val id: String,
    val name: String,
    val modeCode: String,
    val slot: Int,
    val active: Boolean,
    val specLine: String,
    val lookLabel: String,
    val wbLabel: String,
    val evLabel: String,
    val lensLabel: String,
    val fileLabel: String
)

/** Slot identity colours from the reference: NT orange, NO bronze, FM amber, MO blue. */
private fun slotColor(code: String): Color = when (code) {
    "NT" -> CamTokens.SlotOrange
    "NO" -> CamTokens.SlotBronze
    "FM" -> Color(0xFFD9A62E)
    else -> RefBlue
}

/**
 * Profiles sheet, screenshot fidelity (v23): black header — PROFILES caps,
 * NT/NO/FM/HE-style slot keys (selected takes its colour, rest charcoal,
 * camera-outline glyph under the code, SLOT label beneath) — over a LIGHT
 * off-white sheet: ALL PROFILES, white profile cards (code pill, SLOT,
 * ACTIVATE grey pill / IN USE slot-colour pill, large name, spec line,
 * divided premium-icon spec row), NEW PROFILE outline card, black
 * EDIT PROFILE pill. Every control is wired: slot keys switch mode,
 * ACTIVATE applies that profile (unsupported items reported by the
 * existing apply path), NEW PROFILE saves the current setup, EDIT PROFILE
 * opens the existing profile manager.
 */
@Composable
fun ProfileSheet(state: CameraUiState, actions: CameraActions, onClose: () -> Unit,
                 modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    fun tap(block: () -> Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); block()
    }
    val shape = RoundedCornerShape(28.dp)
    val slots = listOf("NT", "NO", "FM", "MO")
    // Fallback card from live state if the store list has not synced yet.
    val cards = state.profileCards.ifEmpty {
        listOf(ProfileCard(
            id = "", name = state.profileName.ifEmpty { "No profile selected" },
            modeCode = state.modeCode,
            slot = slots.indexOf(state.modeCode).coerceAtLeast(0) + 1, active = true,
            specLine = listOf(state.lookCode, state.photoFormat,
                state.formatLabel, state.aspectLabel)
                .filter { it.isNotBlank() }.joinToString("  ·  "),
            lookLabel = state.lookCode, wbLabel = state.kelvin,
            evLabel = state.ev, lensLabel = state.aspectLabel,
            fileLabel = state.photoFormat))
    }
    Column(
        modifier.fillMaxWidth().heightIn(max = 620.dp)
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, CamTokens.Border, shape)
            .verticalScroll(rememberScrollState())
    ) {
        // ---- black header ----
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.fillMaxWidth()) {
                Text("PROFILES", color = CamTokens.Ink, style = CamType.ScreenTitle,
                    maxLines = 1, modifier = Modifier.align(Alignment.Center))
                Box(
                    Modifier.align(Alignment.CenterEnd).size(40.dp)
                        .semantics { contentDescription = "Close profiles" }
                        .clickable(interactionSource = remember { MutableInteractionSource() },
                            indication = null) { tap(onClose) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(CamIcons.Close, null, Modifier.size(19.dp), tint = CamTokens.Muted)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                slots.forEachIndexed { index, code ->
                    val selected = state.modeCode == code
                    val colour = slotColor(code)
                    Column(Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val keyShape = RoundedCornerShape(22.dp)
                        Column(
                            Modifier.fillMaxWidth().height(88.dp)
                                .clip(keyShape)
                                .background(if (selected || code == "NT" || code == "NO") colour else CamTokens.SlotDark)
                                .matteGrain(lightAlpha = 0.045f, darkAlpha = 0.065f)
                                .semantics {
                                    contentDescription =
                                        "Profile slot ${index + 1}, $code" +
                                            if (selected) ", in use" else ""
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { tap { actions.onModeCode(code) } },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(code, color = Color.White, style = CamType.SlotCode,
                                maxLines = 1)
                            Spacer(Modifier.height(7.dp))
                            Icon(
                                if (code == "MO") CamIcons.Video else CamIcons.CameraOutline,
                                null, Modifier.size(25.dp),
                                tint = if (selected || code == "NT" || code == "NO") Color.White else CamTokens.Muted)
                        }
                        Spacer(Modifier.height(9.dp))
                        Text("SLOT ${index + 1}",
                            color = if (selected) CamTokens.Ink else CamTokens.Faint,
                            style = CamType.SlotLabel, maxLines = 1)
                    }
                }
            }
        }

        // ---- light sheet ----
        val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(
            Modifier.fillMaxWidth().clip(sheetShape)
                .background(CamTokens.SheetLight)
                .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ALL PROFILES", color = CamTokens.InkDark,
                    style = CamType.SectionLabel, maxLines = 1)
                Spacer(Modifier.width(14.dp))
                Box(Modifier.weight(1f).height(1.dp).background(CamTokens.HairlineLight))
            }

            cards.forEach { card -> ProfileCardView(card, actions, ::tap) }

            // NEW PROFILE outline card.
            val newShape = RoundedCornerShape(20.dp)
            Column(
                Modifier.fillMaxWidth().height(68.dp)
                    .clip(newShape)
                    .border(1.dp, CamTokens.HairlineLight, newShape)
                    .semantics { contentDescription = "New profile from current setup" }
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { tap { onClose(); actions.onNewProfile() } },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(CamIcons.Plus, null, Modifier.size(17.dp), tint = CamTokens.FaintDark)
                Spacer(Modifier.height(5.dp))
                Text("NEW PROFILE", color = CamTokens.MutedDark,
                    style = CamType.SectionLabel, maxLines = 1)
            }

            // EDIT PROFILE black pill.
            val barShape = RoundedCornerShape(999.dp)
            Box(
                Modifier.fillMaxWidth().height(56.dp)
                    .clip(barShape).background(Color(0xFF111111)).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                    .semantics { contentDescription = "Edit profile" }
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { tap { onClose(); actions.onProfile() } },
                contentAlignment = Alignment.Center
            ) {
                Text("EDIT PROFILE", color = Color.White, style = CamType.Button,
                    maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProfileCardView(card: ProfileCard, actions: CameraActions,
                            tap: (() -> Unit) -> Unit) {
    val cardShape = RoundedCornerShape(24.dp)
    val colour = slotColor(card.modeCode)
    Column(
        Modifier.fillMaxWidth()
            .shadow(3.dp, cardShape, clip = false)
            .clip(cardShape).background(CamTokens.CardWhite)
            .border(1.dp, CamTokens.CardBorderLight, cardShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(999.dp)).background(colour).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(CamIcons.CameraOutline, null, Modifier.size(16.dp), tint = Color.White)
                Text(card.modeCode, color = Color.White, style = CamType.PillLabel,
                    maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            Text("SLOT ${card.slot}", color = CamTokens.FaintDark,
                style = CamType.SlotLabel, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (card.active) {
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(colour).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                        .padding(horizontal = 18.dp, vertical = 9.dp)
                ) {
                    Text("IN USE", color = Color.White, style = CamType.PillLabel,
                        maxLines = 1)
                }
            } else {
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(CamTokens.PillGreyLight).matteGrain(lightAlpha = 0.012f, darkAlpha = 0.03f)
                        .semantics { contentDescription = "Activate profile ${card.name}" }
                        .clickable(interactionSource = remember { MutableInteractionSource() },
                            indication = null) { tap { actions.onActivateProfile(card.id) } }
                        .padding(horizontal = 18.dp, vertical = 9.dp)
                ) {
                    Text("ACTIVATE", color = CamTokens.InkDark, style = CamType.PillLabel,
                        maxLines = 1)
                }
            }
        }

        Column {
            Text(card.name, color = CamTokens.InkDark, style = CamType.CardName,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            Text(card.specLine, color = CamTokens.MutedDark, style = CamType.SpecLine,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        // Divided premium-icon spec row (screenshot: film / cloud / sun / lens / library).
        val specs = listOf(
            CamIcons.FilmReel to card.lookLabel,
            CamIcons.Cloud to card.wbLabel,
            CamIcons.Sun to card.evLabel,
            CamIcons.Lens to card.lensLabel,
            CamIcons.Library to card.fileLabel
        )
        Row(Modifier.fillMaxWidth()) {
            specs.forEachIndexed { index, (icon, value) ->
                if (index > 0) {
                    Box(Modifier.width(1.dp).height(48.dp)
                        .align(Alignment.CenterVertically)
                        .background(CamTokens.HairlineLight))
                }
                Column(
                    Modifier.weight(1f).height(52.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(icon, null, Modifier.size(23.dp), tint = Color(0xFF3A3833))
                    Spacer(Modifier.height(6.dp))
                    Text(value, color = CamTokens.InkDark, style = CamType.SpecValue,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 3.dp))
                }
            }
        }
    }
}

@Preview(name = "ProfileSheet", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun ProfileSheetPreview() = CkmraComposeTheme {
    Box(Modifier.matteGround().padding(14.dp)) {
        ProfileSheet(
            state = CameraUiState(
                profileName = "Noir", modeCode = "NO",
                profileCards = listOf(
                    ProfileCard("1", "NTRL", "NT", 1, false,
                        "NTRL  ·  HEIF  ·  12 MP  ·  4:3",
                        "KDK2", "AWB", "A -0.3 EV", "24mm", "Library"),
                    ProfileCard("2", "Noir", "NO", 2, true,
                        "HDR  ·  HEIF  ·  12 MP  ·  4:3",
                        "KDK2", "AWB", "A -0.3 EV", "24mm", "Library")
                )
            ),
            actions = CameraActions(
                onFlash = {}, onFlip = {}, onFormat = {}, onRaw = {}, onAspect = {},
                onGrid = {}, onFilterLibrary = {}, onZoomStop = {}, onZoomSwipe = {},
                onParam = {}, onModeChip = {}, onSliderFraction = {}, onSliderReset = {},
                onSliderDone = {}, onTimer = {}, onDial = {}, onWheelStep = {},
                onGallery = {}, onShutter = {}, onLook = {}, onLookLong = {},
                onPickLook = {}, onEditLook = {}, onSettings = {}, onCentre = {},
                onCustom = {}, onCustomLong = {}, onClean = {}
            ),
            onClose = {}
        )
    }
}
