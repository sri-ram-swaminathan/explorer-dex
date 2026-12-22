package com.sri.explorerdex.ui

import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sri.explorerdex.Btn
import com.sri.explorerdex.DexViewModel
import com.sri.explorerdex.Phase
import com.sri.explorerdex.Screen
import com.sri.explorerdex.ai.Langs
import com.sri.explorerdex.setup.ModelStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DexApp(vm: DexViewModel) {
    val ctx = LocalContext.current
    val camera = remember { LifecycleCameraController(ctx).also { vm.camera = it } }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Dex.ShellLight, Dex.Shell, Dex.ShellDark)))) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 30.dp)) {
            TopLid(vm, camera, Modifier.weight(0.58f))
            Hinge()
            BottomDeck(vm, Modifier.weight(0.42f))
        }
        vm.dialog?.let { d ->
            var value by remember(d) { mutableStateOf(d.initial) }
            AlertDialog(
                onDismissRequest = { vm.dialog = null },
                title = { Text(d.title, style = Dex.pixel(11, Color.Black)) },
                text = { OutlinedTextField(value, { value = it }, placeholder = { Text(d.hint) }, singleLine = true) },
                confirmButton = { TextButton({ vm.dialog = null; d.onOk(value) }) { Text("OK") } },
                dismissButton = { TextButton({ vm.dialog = null }) { Text("CANCEL") } },
            )
        }
    }
}

@Composable
private fun Hinge() {
    Row(Modifier.fillMaxWidth().height(14.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        repeat(2) {
            Box(Modifier.width(70.dp).height(12.dp).background(
                Brush.verticalGradient(listOf(Dex.ShellLight, Dex.ShellDark)), RoundedCornerShape(6.dp)))
        }
    }
}

@Composable
private fun TopLid(vm: DexViewModel, camera: LifecycleCameraController, modifier: Modifier) {
    val blink = rememberInfiniteTransition(label = "led").animateFloat(0.35f, 1f,
        infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "led")
    Column(modifier.fillMaxWidth().background(Dex.Bezel, RoundedCornerShape(20.dp))
        .border(3.dp, Dex.BezelEdge, RoundedCornerShape(20.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).alpha(if (vm.phase == Phase.THINKING) blink.value else 1f)
                .background(if (vm.phase == Phase.LISTENING) Dex.A else Dex.Led, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text("EXPLORER-DEX", style = Dex.pixel(9, Color(0xFFB9B9C6)))
            Spacer(Modifier.weight(1f))
            Text("${vm.brainLabel} ${vm.engineMode}", style = Dex.pixel(7, Color(0xFF7D7D8C)))
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Dex.Lcd)
            .border(2.dp, Dex.LcdDark, RoundedCornerShape(6.dp)).padding(8.dp)) {
            StatusBar(vm)
            Box(Modifier.fillMaxSize().padding(top = 6.dp)) {
                when (vm.screen) {
                    Screen.SETUP -> SetupView(vm)
                    Screen.HOME -> HomeView(vm)
                    Screen.VIEWFINDER -> Viewfinder(vm, camera)
                    Screen.ANSWER -> AnswerView(vm)
                    Screen.TRANSLATE -> TranslateView(vm)
                    Screen.MAP -> MapView(vm)
                    Screen.MENU -> MenuView(vm)
                }
            }
        }
    }
}

@Composable
private fun StatusBar(vm: DexViewModel) {
    @Suppress("UNUSED_EXPRESSION") vm.tick // refresh once a second
    val fix = vm.locator.fresh()
    Row(Modifier.fillMaxWidth().background(Dex.LcdMid).padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween) {
        val s = Dex.pixel(7)
        Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()), style = s)
        Text(if (fix != null) "GPS ${"%.0f".format(fix.accuracy)}M" else "GPS --", style = s)
        Text(if (vm.mapsOn) "MAP" else "MAP OFF", style = s)
        Text(vm.home.uppercase() + if (vm.target.isNotEmpty()) ">${vm.target.uppercase()}" else "", style = s)
        Text("BAT ${vm.battery()}%", style = s)
    }
}

@Composable
private fun LcdButton(label: String, onClick: () -> Unit) {
    Box(Modifier.padding(vertical = 3.dp).border(2.dp, Dex.Ink).clickable(onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 6.dp)) { Text(label, style = Dex.pixel(8)) }
}

@Composable
private fun SetupView(vm: DexViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("CHOOSE A BRAIN", style = Dex.pixel(12))
        Spacer(Modifier.height(6.dp))
        ModelStore.OPTIONS.forEachIndexed { i, o ->
            val sel = i == vm.pick
            val have = vm.models.has(o)
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)
                .background(if (sel) Dex.LcdDark else Color.Transparent)
                .clickable { vm.pick = i }
                .padding(horizontal = 6.dp, vertical = 5.dp)) {
                val ink = if (sel) Dex.Lcd else Dex.Ink
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (sel) "▶ " else "  ", style = Dex.pixel(8, ink))
                    Text(o.label, style = Dex.pixel(9, ink), modifier = Modifier.width(78.dp))
                    Text("${o.gb} GB" + if (have) "  ✓ ON PHONE" else "", style = Dex.pixel(7, ink))
                }
                if (sel) Text(o.note, style = Dex.term(19, ink))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(vm.setupMsg, style = Dex.term(20))
        if (vm.setupProgress >= 0f) {
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(14.dp).border(2.dp, Dex.Ink)) {
                Box(Modifier.fillMaxWidth(vm.setupProgress.coerceIn(0f, 1f)).fillMaxSize().background(Dex.LcdDark))
            }
        }
        Spacer(Modifier.height(8.dp))
        val chosen = ModelStore.OPTIONS[vm.pick]
        LcdButton(if (vm.models.has(chosen)) "A  USE ${chosen.label}" else "A  DOWNLOAD ${chosen.label} (${chosen.gb} GB)") { vm.press(Btn.A) }
        LcdButton("B  IMPORT A .LITERTLM FILE") { vm.press(Btn.B) }
        LcdButton("X  HUGGING FACE TOKEN (IF REFUSED)") { vm.press(Btn.X) }
        if (vm.modelReady) LcdButton("SELECT  BACK") { vm.press(Btn.SELECT) }
    }
}

@Composable
private fun HomeView(vm: DexViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("DEX READY", style = Dex.pixel(16))
        Spacer(Modifier.height(10.dp))
        val rows = listOf(
            "HOLD A" to "ask me anything",
            "B" to "open the camera, A to snap",
            "HOLD X" to "they speak - I translate",
            "HOLD Y" to "you speak - I say it in theirs",
            "START" to "offline map",
            "SELECT" to "menu: languages, maps",
        )
        rows.forEach { (k, v) ->
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = Dex.pixel(9), modifier = Modifier.width(78.dp))
                Text(v, style = Dex.term(22))
            }
        }
        if (vm.text.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(vm.text, style = Dex.term(20, Dex.LcdDark)) }
    }
}

@Composable
private fun Viewfinder(vm: DexViewModel, camera: LifecycleCameraController) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        camera.bindToLifecycle(owner)
        onDispose { camera.unbind() }
    }
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp))) {
        AndroidView(factory = { c -> PreviewView(c).apply { controller = camera; scaleType = PreviewView.ScaleType.FILL_CENTER } },
            modifier = Modifier.fillMaxSize())
        val rec = vm.phase == Phase.LISTENING
        Text(if (rec) "● REC  ASK, THEN LET GO" else "LIVE VIEW", style = Dex.pixel(8, Color.White),
            modifier = Modifier.align(Alignment.TopStart).background(Color.Black.copy(alpha = 0.5f)).padding(5.dp))
        if (rec) MicMeter(vm, Modifier.align(Alignment.TopCenter).padding(top = 30.dp))
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f))
            .padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Text("✕ CLOSE", style = Dex.pixel(8, Color.White),
                modifier = Modifier.border(2.dp, Color.White, RoundedCornerShape(4.dp)).dexButton(vm, Btn.B) {}.padding(8.dp))
            Box(Modifier.size(58.dp).border(4.dp, Color.White, CircleShape).padding(5.dp)
                .background(if (rec) Dex.A else Color.White, CircleShape).dexButton(vm, Btn.A) {})
            Text("TAP: WHAT IS IT?\nHOLD: ASK ABOUT IT", style = Dex.pixel(6, Color.White))
        }
    }
}

@Composable
private fun MicMeter(vm: DexViewModel, modifier: Modifier = Modifier) {
    @Suppress("UNUSED_EXPRESSION") vm.tick
    var level by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { level = vm.recorder.level; kotlinx.coroutines.delay(60) } }
    Box(modifier.width(160.dp).height(10.dp).border(2.dp, Dex.Ink).background(Dex.LcdMid)) {
        Box(Modifier.fillMaxWidth((level * 4).coerceIn(0f, 1f)).fillMaxSize().background(Dex.LcdDark))
    }
}

@Composable
private fun PhaseTitle(vm: DexViewModel, title: String) {
    val blink = rememberInfiniteTransition(label = "c").animateFloat(0f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "c")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Dex.pixel(10, if (vm.phase == Phase.ERROR) Dex.A else Dex.Ink))
        Spacer(Modifier.width(8.dp))
        when (vm.phase) {
            Phase.LISTENING -> MicMeter(vm)
            Phase.THINKING -> Text("▮", style = Dex.pixel(10), modifier = Modifier.alpha(blink.value))
            else -> {}
        }
    }
}

@Composable
private fun AnswerView(vm: DexViewModel) {
    val scroll = rememberScrollState()
    LaunchedEffect(vm.text.length) { if (vm.phase == Phase.THINKING) scroll.animateScrollTo(scroll.maxValue) }
    LaunchedEffect(vm.scroll) { scroll.animateScrollTo(vm.scroll * 40) }
    Column(Modifier.fillMaxSize()) {
        PhaseTitle(vm, vm.title)
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            vm.thumb?.let { bmp ->
                Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop,
                    colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.35f) }),
                    modifier = Modifier.fillMaxWidth().height(120.dp).border(2.dp, Dex.Ink))
                Spacer(Modifier.height(6.dp))
            }
            Text(vm.text.ifEmpty { if (vm.phase == Phase.LISTENING) "Speak now, release when done." else "…" },
                style = Dex.term(26))
        }
    }
}

@Composable
private fun TranslateView(vm: DexViewModel) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Panel(vm.srcLabel.ifEmpty { "THEY SAID" }, vm.srcText.ifEmpty { if (vm.phase == Phase.LISTENING) "Listening…" else "" },
            Modifier.weight(1f), 24)
        Panel(vm.dstLabel.ifEmpty { Langs.name(vm.home).uppercase() }, vm.text.ifEmpty { if (vm.phase == Phase.THINKING) "Translating…" else "" },
            Modifier.weight(1.2f), 30)
    }
}

@Composable
private fun Panel(label: String, body: String, modifier: Modifier, size: Int) {
    Column(modifier.fillMaxWidth().border(2.dp, Dex.Ink).padding(6.dp).verticalScroll(rememberScrollState())) {
        Text(label, style = Dex.pixel(7, Dex.LcdDark))
        Spacer(Modifier.height(4.dp))
        Text(body, style = Dex.term(size))
    }
}

@Composable
private fun MenuView(vm: DexViewModel) {
    @Suppress("UNUSED_EXPRESSION") vm.mapsVersion
    val items = vm.menu()
    val list = rememberLazyListState()
    LaunchedEffect(vm.menuIdx) { list.animateScrollToItem(maxOf(0, vm.menuIdx - 2)) }
    Column(Modifier.fillMaxSize()) {
        Text("MENU", style = Dex.pixel(12))
        Text("D-PAD MOVE  ◀▶ CHANGE  A SELECT", style = Dex.pixel(6, Dex.LcdDark))
        Spacer(Modifier.height(6.dp))
        LazyColumn(state = list) {
            itemsIndexed(items) { i, item ->
                val sel = i == vm.menuIdx
                Row(Modifier.fillMaxWidth().background(if (sel) Dex.LcdDark else Color.Transparent)
                    .clickable { vm.menuIdx = i; item.act(Btn.A); vm.mapsVersion++ }
                    .padding(horizontal = 6.dp, vertical = 7.dp)) {
                    Text(if (sel) "▶ " else "  ", style = Dex.pixel(8, if (sel) Dex.Lcd else Dex.Ink))
                    Text(item.label, style = Dex.pixel(8, if (sel) Dex.Lcd else Dex.Ink))
                }
            }
        }
    }
}
