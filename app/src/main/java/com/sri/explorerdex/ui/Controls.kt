package com.sri.explorerdex.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sri.explorerdex.Btn
import com.sri.explorerdex.DexViewModel

/** Press-and-hold input: press() on touch down, release() on lift — like a real button. */
@Composable
fun Modifier.dexButton(vm: DexViewModel, b: Btn, onPressed: (Boolean) -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    return this.pointerInput(b) {
        detectTapGestures(onPress = {
            onPressed(true)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            vm.press(b)
            tryAwaitRelease()
            onPressed(false)
            vm.release(b)
        })
    }
}

@Composable
fun FaceButton(vm: DexViewModel, b: Btn, color: Color, caption: String, size: Dp = 58.dp) {
    var down by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .offset(y = if (down) 2.dp else 0.dp)
                .size(size)
                .shadow(if (down) 1.dp else 6.dp, CircleShape)
                .background(if (down) color.copy(alpha = 0.75f) else color, CircleShape)
                .border(2.dp, Color.Black.copy(alpha = 0.35f), CircleShape)
                .dexButton(vm, b) { down = it },
            contentAlignment = Alignment.Center,
        ) { Text(b.name, style = Dex.pixel(16, Color.White.copy(alpha = 0.92f))) }
        Spacer(Modifier.height(3.dp))
        Text(caption, style = Dex.pixel(7, Color.White.copy(alpha = 0.85f)))
    }
}

@Composable
fun AbxyCluster(vm: DexViewModel) {
    val gap = 54.dp
    Box(Modifier.size(gap * 3 + 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.offset(y = -gap)) { FaceButton(vm, Btn.X, Dex.X, "HEAR") }
        Box(Modifier.offset(x = -gap)) { FaceButton(vm, Btn.Y, Dex.Y, "SPEAK") }
        Box(Modifier.offset(x = gap)) { FaceButton(vm, Btn.A, Dex.A, "TALK") }
        Box(Modifier.offset(y = gap)) { FaceButton(vm, Btn.B, Dex.B, "LOOK") }
    }
}

@Composable
fun DPad(vm: DexViewModel, size: Dp = 138.dp) {
    val arm = size / 3
    var pressed by remember { mutableStateOf<Btn?>(null) }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        // cross body
        Box(Modifier.size(size, arm).shadow(6.dp, RoundedCornerShape(8.dp)).background(Dex.Pad, RoundedCornerShape(8.dp)))
        Box(Modifier.size(arm, size).shadow(6.dp, RoundedCornerShape(8.dp)).background(Dex.Pad, RoundedCornerShape(8.dp)))
        Box(Modifier.size(arm * 0.55f).background(Color(0xFF15151A), CircleShape))
        // arrows
        Canvas(Modifier.fillMaxSize()) {
            val c = this.size.width / 2
            val a = this.size.width / 3
            fun tri(cx: Float, cy: Float, dx: Float, dy: Float, on: Boolean) {
                val s = a * 0.22f
                val p = Path().apply {
                    moveTo(cx + dx * s, cy + dy * s)
                    lineTo(cx - dx * s + dy * s, cy - dy * s + dx * s)
                    lineTo(cx - dx * s - dy * s, cy - dy * s - dx * s)
                    close()
                }
                drawPath(p, if (on) Color.White else Color(0xFF6B6B78))
            }
            tri(c, a / 2, 0f, -1f, pressed == Btn.UP)
            tri(c, size.toPx() - a / 2, 0f, 1f, pressed == Btn.DOWN)
            tri(a / 2, c, -1f, 0f, pressed == Btn.LEFT)
            tri(size.toPx() - a / 2, c, 1f, 0f, pressed == Btn.RIGHT)
        }
        // hit areas
        val zones = listOf(Btn.UP to Offset(0f, -1f), Btn.DOWN to Offset(0f, 1f), Btn.LEFT to Offset(-1f, 0f), Btn.RIGHT to Offset(1f, 0f))
        for ((b, o) in zones) {
            Box(Modifier.offset(x = arm * o.x, y = arm * o.y).size(arm).dexButton(vm, b) { pressed = if (it) b else null })
        }
    }
}

@Composable
fun Pill(vm: DexViewModel, b: Btn) {
    var down by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.width(54.dp).height(16.dp).offset(y = if (down) 1.dp else 0.dp)
                .shadow(if (down) 0.dp else 3.dp, RoundedCornerShape(8.dp))
                .background(if (down) Color(0xFF55555F) else Color(0xFF33333B), RoundedCornerShape(8.dp))
                .dexButton(vm, b) { down = it },
        )
        Spacer(Modifier.height(4.dp))
        Text(b.name, style = Dex.pixel(7, Color.White.copy(alpha = 0.85f)))
    }
}

@Composable
fun SpeakerGrille(modifier: Modifier = Modifier) {
    Canvas(modifier.size(64.dp, 40.dp)) {
        val r = 2.6.dp.toPx()
        for (row in 0 until 4) for (col in 0 until 7) {
            val x = col * size.width / 6.5f + (if (row % 2 == 1) size.width / 13 else 0f) + r
            if (x < size.width - r) drawCircle(Color.Black.copy(alpha = 0.45f), r, Offset(x, row * size.height / 3.4f + r))
        }
    }
}

@Composable
fun BottomDeck(vm: DexViewModel, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            DPad(vm)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SpeakerGrille()
                Spacer(Modifier.height(6.dp))
                Box(Modifier.size(5.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape)) // mic hole
            }
            AbxyCluster(vm)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Pill(vm, Btn.SELECT)
            Pill(vm, Btn.START)
        }
    }
}
