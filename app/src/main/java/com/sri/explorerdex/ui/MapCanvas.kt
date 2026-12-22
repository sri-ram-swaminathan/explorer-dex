package com.sri.explorerdex.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.sri.explorerdex.DexViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.round

private val SCALES = listOf(10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000, 50000)

@Composable
fun MapView(vm: DexViewModel) {
    @Suppress("UNUSED_EXPRESSION") vm.tick
    val fix = vm.locator.fresh()
    if (fix == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("WAITING FOR GPS…\nGo outside, sky view.", style = Dex.pixel(9))
        }
        return
    }
    val clat = fix.latitude
    val clon = fix.longitude
    val mpp = vm.mpp
    val measurer = rememberTextMeasurer()
    // query roads off the UI thread; re-query when the view moves ~20 m or zoom changes
    val key = Triple(round(clat * 5000) / 5000, round(clon * 5000) / 5000, mpp)
    val roads by produceState(emptyList<Pair<Int, FloatArray>>(), key, vm.mapsVersion) {
        value = withContext(Dispatchers.IO) {
            val pack = vm.maps.packAt(clat, clon) ?: return@withContext emptyList()
            val h = 600 * mpp / 110540.0
            val w = 600 * mpp / (111320.0 * cos(Math.toRadians(clat)))
            pack.roads(clat - h, clat + h, clon - w, clon + w, if (mpp < 8) 5 else if (mpp < 25) 3 else 1)
        }
    }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val kx = (111320.0 * cos(Math.toRadians(clat)) / mpp).toFloat() / 1f
            val ky = (110540.0 / mpp).toFloat()
            val pxPerM = density // draw in px; 1 dp ≈ mpp metres
            fun px(la: Double, lo: Double) = Offset(
                (size.width / 2 + (lo - clon) * kx * pxPerM).toFloat(),
                (size.height / 2 - (la - clat) * ky * pxPerM).toFloat())

            for ((cls, pts) in roads) {
                val path = Path()
                var i = 0
                while (i + 1 < pts.size) {
                    val o = px(pts[i].toDouble(), pts[i + 1].toDouble())
                    if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                    i += 2
                }
                val (color, wdp) = when (cls) {
                    0 -> Dex.Ink to 4f; 1 -> Dex.Ink to 3f; 2 -> Dex.LcdDark to 2.2f
                    3 -> Dex.LcdDark to 1.4f; 4 -> Dex.LcdDark to 1f; else -> Dex.LcdMid to 2f
                }
                drawPath(path, color, style = Stroke(width = wdp * density))
            }
            vm.nav?.let { r ->
                val p = Path()
                r.pts.forEachIndexed { i, (la, lo) -> val o = px(la, lo); if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                drawPath(p, Dex.Ink, style = Stroke(width = 5 * density))
                drawPath(p, Dex.Lcd, style = Stroke(width = 2 * density))
            }
            vm.places.forEachIndexed { i, pl ->
                val o = px(pl.lat, pl.lon)
                val sel = i == vm.placeIdx
                drawRect(Dex.Ink, Offset(o.x - 6 * density, o.y - 6 * density),
                    androidx.compose.ui.geometry.Size(12 * density, 12 * density))
                if (sel) drawText(measurer, pl.name, Offset(o.x + 9 * density, o.y - 8 * density), Dex.pixel(8))
            }
            val me = px(clat, clon)
            drawCircle(Dex.Ink, 9 * density, me)
            drawCircle(Dex.Lcd, 5 * density, me)
            // scale bar
            val bar = SCALES.first { it / mpp >= 60 }
            val x0 = 10 * density
            val y0 = size.height - 14 * density
            drawLine(Dex.Ink, Offset(x0, y0), Offset(x0 + (bar / mpp).toFloat() * density, y0), 3 * density)
            drawText(measurer, if (bar < 1000) "$bar M" else "${bar / 1000} KM", Offset(x0, y0 - 16 * density), Dex.pixel(7))
        }
        val caption = vm.navLine.ifEmpty { vm.places.getOrNull(vm.placeIdx)?.spoken() ?: "" }
        if (caption.isNotEmpty()) {
            Text(caption, style = Dex.term(20), maxLines = 2,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Dex.Lcd)
                    .border(2.dp, Dex.Ink).padding(5.dp))
        }
        if (vm.maps.packs.isEmpty()) {
            Text("NO MAP FOR THIS AREA.\nSELECT > ADD A MAP (ON WI-FI)", style = Dex.pixel(8),
                modifier = Modifier.align(Alignment.Center).background(Dex.Lcd).border(2.dp, Dex.Ink).padding(8.dp))
        }
    }
}
