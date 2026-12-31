package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Gallery thumbnail, large matte shutter, amber LUT button with current name. */
@Composable
fun BottomRow(
    galleryBitmap: Bitmap?, shotCount: Int, lookName: String, capturing: Boolean,
    onGallery: () -> Unit, onShutter: () -> Unit, onLook: () -> Unit, onLookLong: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier.fillMaxWidth().height(92.dp), verticalAlignment = Alignment.CenterVertically) {
        TactileSurface(Modifier.size(width = 52.dp, height = 64.dp), RoundedCornerShape(CamTokens.Corner),
            onClick = onGallery, contentDescription = "Gallery") {
            if (galleryBitmap != null) {
                Image(galleryBitmap.asImageBitmap(), null, Modifier.fillMaxSize().clip(RoundedCornerShape(CamTokens.Corner)),
                    contentScale = ContentScale.Crop)
            }
            Text(shotCount.toString(), Modifier.align(Alignment.BottomEnd).padding(5.dp),
                color = Color.White, fontSize = 9.sp)
        }
        Spacer(Modifier.weight(1f))
        // matte shutter in a recessed ring
        TactileSurface(Modifier.size(84.dp), CircleShape, enabled = !capturing,
            onClick = onShutter, contentDescription = "Shutter") {
            Box(Modifier.size(72.dp).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0x26FFFFFF), Color(0x0DFFFFFF), Color(0x33000000))))
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape))
        }
        Spacer(Modifier.weight(1f))
        TactileSurface(Modifier.size(width = 96.dp, height = 66.dp), RoundedCornerShape(16.dp),
            amber = true,
            onClick = onLook, onLongClick = onLookLong, contentDescription = "Film recipe") {
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0x66F6E3AC), Color(0x59F0D79A), Color(0x4DE7CD8F))),
                RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
                    Icon(CamIcons.Film, null, Modifier.size(18.dp), tint = CamTokens.AccentInk)
                    Text(lookName, color = CamTokens.AccentInk, fontSize = 11.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Preview(name = "BottomRow", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393)
@Composable
private fun BottomPreview() = CkmraComposeTheme {
    Box(Modifier.background(CamTokens.Bg).padding(14.dp)) {
        BottomRow(null, 0, "Portra 400", false, {}, {}, {}, {})
    }
}
