package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Bottom row: gallery pill (thumbnail + shot count) on the left, white
 * shutter with a dark ring centred, flip circle and mode pill on the right.
 * Mode pill is tonal graphite when a manual/locked mode is active.
 */
@Composable
fun BottomRow(
    galleryBitmap: Bitmap?, shotCount: Int, capturing: Boolean,
    mode: String, flipEnabled: Boolean,
    onGallery: () -> Unit, onShutter: () -> Unit, onFlip: () -> Unit, onMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxWidth().height(92.dp)) {
        // Gallery pill
        MatteSurface(
            Modifier.align(Alignment.CenterStart).size(width = 78.dp, height = 56.dp),
            RoundedCornerShape(CamTokens.PillCorner),
            onClick = onGallery, contentDescription = "Gallery, $shotCount shots"
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(CamTokens.SurfacePressed).matteGrain()
                        .border(1.dp, CamTokens.SelectedBorder, RoundedCornerShape(12.dp))
                        .matteInnerEdge(RoundedCornerShape(12.dp), recessed = true),
                    contentAlignment = Alignment.Center
                ) {
                    if (galleryBitmap != null) {
                        Image(
                            galleryBitmap.asImageBitmap(), null,
                            Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Text("—", color = CamTokens.Faint, style = CamType.LabelSmall)
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(shotCount.toString(), color = CamTokens.Ink,
                        style = CamType.ValueSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1)
                    Text("GAL", color = CamTokens.Muted, style = CamType.Micro,
                        maxLines = 1)
                }
            }
        }
        // White shutter, dark ring, charcoal outer ring
        MatteSurface(
            Modifier.align(Alignment.Center).size(80.dp), CircleShape,
            enabled = !capturing, onClick = onShutter, contentDescription = "Shutter"
        ) {
            // Matte off-white shutter: subtle radial shading, fine grain,
            // dark ring; pressed/capturing drops one tonal step.
            Box(
                Modifier.size(64.dp).clip(CircleShape)
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = if (capturing)
                                    listOf(Color(0xFFBDBDBD), Color(0xFF9A9A9A), Color(0xFF828282))
                                else
                                    listOf(CamTokens.ShutterHi, CamTokens.Shutter, CamTokens.ShutterLo),
                                center = Offset(size.width * 0.40f, size.height * 0.36f),
                                radius = size.width * 0.95f
                            )
                        )
                    }
                    .matteGrain(lightAlpha = 0.010f, darkAlpha = 0.022f)
                    .matteInnerEdge(CircleShape, lightFace = true)
                    .border(1.dp, CamTokens.ShutterRing, CircleShape)
            )
        }
        // Flip circle + mode pill
        Row(
            Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MatteIconButton(
                CamIcons.Flip, "Switch camera", onFlip,
                width = 52.dp, height = 52.dp, enabled = flipEnabled, label = "FLIP"
            )
            MatteChip(mode, onMode, active = !mode.equals("AUTO", ignoreCase = true), icon = CamIcons.Aperture)
        }
    }
}

@Preview(name = "MatteBottomRow", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun BottomPreview() = CkmraComposeTheme {
    Box(Modifier.matteDeck().padding(horizontal = 14.dp)) {
        BottomRow(null, 12, false, "AUTO", true, {}, {}, {}, {})
    }
}

@Preview(name = "MatteBottomRowManual", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun BottomManualPreview() = CkmraComposeTheme {
    Box(Modifier.matteDeck().padding(horizontal = 14.dp)) {
        BottomRow(null, 0, false, "M", true, {}, {}, {}, {})
    }
}
