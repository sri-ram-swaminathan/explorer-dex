package com.sri.explorerdex

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.BatteryManager
import android.provider.OpenableColumns
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.LifecycleCameraController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.litertlm.tool
import com.sri.explorerdex.ai.DexActions
import com.sri.explorerdex.ai.DexTools
import com.sri.explorerdex.ai.Gemma
import com.sri.explorerdex.ai.Langs
import com.sri.explorerdex.ai.Prompts
import com.sri.explorerdex.io.Locator
import com.sri.explorerdex.io.Photos
import com.sri.explorerdex.io.Recorder
import com.sri.explorerdex.io.Speaker
import com.sri.explorerdex.maps.Geo
import com.sri.explorerdex.maps.MapBuilder
import com.sri.explorerdex.maps.MapStore
import com.sri.explorerdex.maps.Place
import com.sri.explorerdex.maps.Route
import com.sri.explorerdex.setup.ModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.cos

enum class Screen { SETUP, HOME, VIEWFINDER, ANSWER, TRANSLATE, MAP, MENU }
enum class Phase { IDLE, LISTENING, THINKING, ERROR }
enum class Btn { A, B, X, Y, UP, DOWN, LEFT, RIGHT, START, SELECT }
enum class UiEvent { PICK_MODEL }
data class DexDialog(val title: String, val hint: String, val initial: String = "", val onOk: (String) -> Unit)
data class MenuItem(val label: String, val act: (Btn) -> Unit)

class DexViewModel(app: Application) : AndroidViewModel(app), DexActions {
    private val ctx: Context = app
    private val prefs = app.getSharedPreferences("dex", Context.MODE_PRIVATE)
    val models = ModelStore(app)
    private val gemma = Gemma(app.cacheDir.path)
    val maps = MapStore(File(app.filesDir, "maps"))
    val speaker = Speaker(app)
    val recorder = Recorder()
    val locator = Locator(app)
    var camera: LifecycleCameraController? = null
    val events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 35) }.getOrNull()

    // ------------------------------------------------------------ UI state
    var screen by mutableStateOf(Screen.SETUP)
    var phase by mutableStateOf(Phase.IDLE)
    var title by mutableStateOf("")
    var text by mutableStateOf("")
    var thumb by mutableStateOf<Bitmap?>(null)
    var srcLabel by mutableStateOf("")
    var srcText by mutableStateOf("")
    var dstLabel by mutableStateOf("")
    var scroll by mutableIntStateOf(0)
    var home by mutableStateOf(prefs.getString("home", "en")!!)
    var target by mutableStateOf(prefs.getString("target", "")!!)
    var mapsOn by mutableStateOf(prefs.getBoolean("maps", true))
    var mpp by mutableStateOf(3.0)
    var places by mutableStateOf(listOf<Place>())
    var placeIdx by mutableIntStateOf(0)
    var nav by mutableStateOf<Route?>(null)
    var navLine by mutableStateOf("")
    var menuIdx by mutableIntStateOf(0)
    var setupMsg by mutableStateOf("")
    var setupProgress by mutableFloatStateOf(-1f)
    var modelReady by mutableStateOf(false)
    var mapsVersion by mutableIntStateOf(0)
    var dialog by mutableStateOf<DexDialog?>(null)
    var tick by mutableLongStateOf(0L)
    val engineMode get() = gemma.mode

    private var hfToken = prefs.getString("hf", "")!!
        private set
    private var prevAnswer = ""
    private var backScreen = Screen.HOME
    private var job: Job? = null
    private var downloading = false
    var pick by mutableIntStateOf(ModelStore.OPTIONS.indexOf(models.selected))
    val brainLabel get() = models.selected.label
    private val held = mutableMapOf<Btn, Long>()
    private var lastReroute = 0L

    companion object {
        const val SETUP_TEXT = "Pick a brain with the D-pad, then A to download it (one time, on Wi-Fi). " +
            "Every option can see, hear and translate; bigger ones answer better but slower."
    }

    init {
        viewModelScope.launch { if (models.ready) loadModel() else setupMsg = SETUP_TEXT }
        viewModelScope.launch { while (true) { delay(1000); tick++; guide() } }
    }

    fun onPermissionsGranted() = locator.start()

    private fun save() = prefs.edit().putString("home", home).putString("target", target)
        .putBoolean("maps", mapsOn).putString("hf", hfToken).apply()

    fun beep(freq: Int = ToneGenerator.TONE_PROP_BEEP) { tone?.startTone(freq, 60) }

    fun battery(): Int = (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    // ============================================================ model setup
    /** Download (or just switch to, if already on the phone) the brain at [pick]. */
    fun startDownload() {
        if (downloading) return
        val o = ModelStore.OPTIONS[pick]
        if (models.has(o)) { models.selected = o; viewModelScope.launch { loadModel() }; return }
        downloading = true
        models.startDownload(o, hfToken)
        viewModelScope.launch {
            while (true) {
                delay(1000)
                val (frac, failed, done) = models.progress()
                setupProgress = frac
                setupMsg = "Downloading ${o.label} (${o.gb} GB)… ${(frac * 100).toInt()}%\nKeep the app open and stay on Wi-Fi."
                if (failed) {
                    setupMsg = "Download failed. If Hugging Face asks for a licence, accept it on huggingface.co, " +
                        "press X to enter your token, then A again. Or press B to import the file."
                    setupProgress = -1f; downloading = false; return@launch
                }
                if (done) { downloading = false; models.selected = o; loadModel(); return@launch }
            }
        }
    }

    fun importModel(uri: Uri) = viewModelScope.launch {
        try {
            setupMsg = "Copying the brain into the app…"
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            val o = withContext(Dispatchers.IO) {
                models.importFrom(uri, name) { setupMsg = "Copying the brain… ${it / 1_000_000} MB" }
            }
            models.selected = o
            pick = ModelStore.OPTIONS.indexOf(o)
            loadModel()
        } catch (t: Throwable) { setupMsg = "Import failed: ${t.message}" }
    }

    private suspend fun loadModel() {
        screen = Screen.SETUP
        setupProgress = -1f
        setupMsg = "Waking up Gemma… (10-30 s the first time)"
        try {
            gemma.load(models.file)
            modelReady = true
            withContext(Dispatchers.IO) { models.deleteOthers() } // keep only the brain in use
            screen = Screen.HOME
            beep(ToneGenerator.TONE_PROP_ACK)
        } catch (t: Throwable) {
            setupMsg = "Could not start ${models.selected.label}: ${t.message}\n\n" +
                "Try STANDARD (it also runs without a GPU), or B to import the file again."
        }
    }

    // ============================================================ buttons
    fun press(b: Btn) {
        held[b] = System.currentTimeMillis()
        if (screen == Screen.SETUP) {
            when (b) {
                Btn.A -> startDownload()
                Btn.B -> events.tryEmit(UiEvent.PICK_MODEL)
                Btn.X -> dialog = DexDialog("Hugging Face token", "hf_…", hfToken) { hfToken = it.trim(); save() }
                Btn.UP -> if (!downloading) pick = (pick - 1 + ModelStore.OPTIONS.size) % ModelStore.OPTIONS.size
                Btn.DOWN -> if (!downloading) pick = (pick + 1) % ModelStore.OPTIONS.size
                Btn.SELECT -> if (modelReady && !downloading) { pick = ModelStore.OPTIONS.indexOf(models.selected); screen = Screen.HOME }
                else -> {}
            }
            return
        }
        if (b !in listOf(Btn.A, Btn.B, Btn.X, Btn.Y) || screen == Screen.MENU) return
        if (phase == Phase.THINKING) return
        speaker.stop()
        if (screen == Screen.VIEWFINDER) { // live view is open: A = shutter, B = close
            when (b) {
                Btn.A -> { phase = Phase.LISTENING; recorder.start(); beep() } // talk while holding to ask about it
                Btn.B -> { phase = Phase.IDLE; screen = if (backScreen == Screen.VIEWFINDER) Screen.HOME else backScreen }
                else -> {}
            }
            return
        }
        if (b == Btn.B) { backScreen = screen; phase = Phase.IDLE; text = ""; screen = Screen.VIEWFINDER; return }
        if (b == Btn.Y && target.isEmpty()) {
            showError("NO TARGET LANGUAGE", "Hold X while they speak first, or pick their language in the menu (SELECT).")
            return
        }
        if (b != Btn.X && b != Btn.B && !gemma.multimodal) {
            showError("NO EARS ON THIS PHONE", "This phone could only start Gemma in text mode, so voice and camera input are unavailable.")
            return
        }
        when (b) {
            Btn.A -> { screen = Screen.ANSWER; title = "LISTENING"; text = ""; thumb = null }
            Btn.X -> { screen = Screen.TRANSLATE; srcLabel = "LISTENING TO THEM…"; srcText = ""; dstLabel = ""; text = "" }
            Btn.Y -> { screen = Screen.ANSWER; thumb = null; text = ""
                title = "SPEAK - I'LL SAY IT IN ${Langs.name(target).uppercase()}" }
            else -> {}
        }
        phase = Phase.LISTENING
        recorder.start()
        beep()
    }

    fun release(b: Btn) {
        val heldMs = System.currentTimeMillis() - (held.remove(b) ?: System.currentTimeMillis())
        if (screen == Screen.SETUP) return
        if (screen == Screen.MENU) { menuKey(b); return }
        if (screen == Screen.VIEWFINDER) {
            if (b != Btn.A || phase != Phase.LISTENING) return
            val wav = recorder.stop(tmp("look.wav"))
            phase = Phase.THINKING
            beep(ToneGenerator.TONE_PROP_ACK)
            snap { jpg ->
                if (jpg == null) { showError("CAMERA", "Could not take a photo. Press B to try again."); return@snap }
                launchJob { look(jpg, if (heldMs > 700) wav else null) }
            }
            return
        }
        when (b) {
            Btn.A, Btn.X, Btn.Y -> {
                if (phase != Phase.LISTENING) return
                val wav = recorder.stop(tmp("${b.name}.wav"))
                if (wav == null) { phase = Phase.IDLE; text = "(too short - hold the button while speaking)"; return }
                when (b) { Btn.A -> launchJob { talk(wav) }; Btn.X -> launchJob { listen(wav) }; else -> launchJob { reply(wav) } }
            }
            Btn.B -> {}
            Btn.START -> when {
                screen == Screen.MAP -> screen = Screen.HOME
                mapsOn -> screen = Screen.MAP
                else -> showError("MAPS OFF", "Maps are switched off. Turn them on in the menu (SELECT).", Phase.IDLE)
            }
            Btn.SELECT -> { backScreen = screen; screen = Screen.MENU }
            Btn.UP, Btn.DOWN -> if (screen == Screen.MAP) {
                mpp = (mpp * if (b == Btn.UP) 0.5 else 2.0).coerceIn(0.5, 300.0)
            } else scroll = maxOf(0, scroll + if (b == Btn.DOWN) 3 else -3)
            Btn.LEFT, Btn.RIGHT -> if (screen == Screen.MAP && places.isNotEmpty())
                placeIdx = (placeIdx + (if (b == Btn.RIGHT) 1 else -1) + places.size) % places.size
        }
    }

    private fun tmp(name: String) = File(ctx.cacheDir, name)

    private fun snap(done: (File?) -> Unit) {
        val cam = camera ?: return done(null)
        val raw = tmp("look_raw.jpg")
        cam.takePicture(ImageCapture.OutputFileOptions.Builder(raw).build(), ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    viewModelScope.launch {
                        val jpg = tmp("look.jpg")
                        thumb = withContext(Dispatchers.IO) { Photos.normalize(raw, jpg) }
                        done(jpg)
                    }
                }
                override fun onError(e: ImageCaptureException) = done(null)
            })
    }

    private fun showError(t: String, msg: String, ph: Phase = Phase.ERROR) {
        screen = Screen.ANSWER; phase = ph; title = t; text = msg; thumb = null
    }

    private fun launchJob(block: suspend () -> Unit) {
        job = viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (t: Throwable) {
                showError("ERROR", t.message ?: t.toString())
            }
        }
    }

    // ============================================================ jobs
    private fun begin(t: String, s: Screen = Screen.ANSWER) {
        screen = s; phase = Phase.THINKING; title = t; text = ""; scroll = 0
    }

    private suspend fun answer(prompt: String, image: File? = null, audio: File? = null) {
        val voice = speaker.stream(home)
        gemma.ask(prompt, Prompts.assistant(home, where(), prevAnswer, mapsOn), image, audio,
            tools = listOf(tool(DexTools(this)))).collect { text += it; voice.feed(it) }
        voice.flush()
        phase = Phase.IDLE
        prevAnswer = text
        if (nav != null && screen == Screen.ANSWER) screen = Screen.MAP
    }

    private suspend fun talk(wav: File) { begin("YOU ASKED"); thumb = null; answer(Prompts.TALK, audio = wav) }

    private suspend fun look(jpg: File, wav: File?) {
        begin("LOOKING")
        answer(if (wav != null) Prompts.LOOK else Prompts.LOOK_DEFAULT, image = jpg, audio = wav)
    }

    private suspend fun listen(wav: File) {
        begin("TRANSLATING", Screen.TRANSLATE)
        srcLabel = "THEY SAID"; srcText = "…"; dstLabel = Langs.name(home).uppercase()
        val raw = StringBuilder()
        gemma.ask(Prompts.LISTEN, Prompts.listen(home), audio = wav).collect { raw.append(it) }
        val data = json(raw.toString())
        val tr = data?.optString("translation").orEmpty()
        if (tr.isBlank()) { srcText = "(no clear speech heard)"; text = "Try again closer to the speaker."; phase = Phase.IDLE; return }
        val lang = data!!.optString("lang").lowercase().take(2)
        if (lang in Langs.ALL && lang != home) { target = lang; save() }
        srcLabel = if (lang.isNotEmpty()) "THEY SAID (${Langs.name(lang).uppercase()})" else "THEY SAID"
        srcText = data.optString("original"); text = tr; phase = Phase.IDLE
        speaker.say(tr, home)
    }

    private suspend fun reply(wav: File) {
        begin("REPLY", Screen.TRANSLATE)
        srcLabel = "YOU SAID"; srcText = "…"; dstLabel = "SHOW / PLAY TO THEM (${Langs.name(target).uppercase()})"
        val raw = StringBuilder()
        gemma.ask(Prompts.REPLY, Prompts.reply(target), audio = wav).collect { raw.append(it) }
        val data = json(raw.toString())
        srcText = data?.optString("heard")?.ifBlank { null } ?: "(not clear - check the translation)"
        text = data?.optString("translation")?.ifBlank { null } ?: raw.toString()
        phase = Phase.IDLE
        if (speaker.canSpeak(target)) speaker.say(text, target) else dstLabel += " - NO VOICE, SHOW THE SCREEN"
    }

    private fun json(raw: String): JSONObject? =
        Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(raw)?.value?.let { runCatching { JSONObject(it) }.getOrNull() }

    // ============================================================ tools for Gemma (run on its thread)
    private fun where(): String {
        val f = locator.fresh() ?: return "unknown (no GPS fix yet)"
        val alt = if (f.hasAltitude()) ", altitude ${f.altitude.toInt()} m" else ""
        val pack = maps.packAt(f.latitude, f.longitude)
        val coords = "%.5f, %.5f".format(f.latitude, f.longitude)
        return (pack?.let { "${it.where(f.latitude, f.longitude)} ($coords)" } ?: "$coords (no map installed for this area)") + alt
    }

    override fun whereAmI() = where()

    override fun findPlaces(query: String): String {
        if (!mapsOn) return "Maps are switched off."
        val f = locator.fresh() ?: return "No GPS fix yet; ask the user to step outside with a view of the sky."
        val pack = maps.packAt(f.latitude, f.longitude) ?: return "No offline map is installed for this area. On Wi-Fi, add one with SELECT, then ADD A MAP."
        val hits = pack.search(query, f.latitude, f.longitude)
        if (hits.isEmpty()) return "Nothing matching '$query' on the map near here."
        places = hits; placeIdx = 0
        return "Nearest matches: " + hits.take(3).joinToString("; ") { it.spoken() }
    }

    override fun navigateTo(query: String): String {
        if (!mapsOn) return "Maps are switched off."
        val f = locator.fresh() ?: return "No GPS fix yet; ask the user to step outside with a view of the sky."
        val pack = maps.packAt(f.latitude, f.longitude) ?: return "No offline map is installed for this area. On Wi-Fi, add one with SELECT, then ADD A MAP."
        val dest = pack.search(query, f.latitude, f.longitude, 1).firstOrNull()
            ?: return "Nothing matching '$query' on the map near here."
        val r = pack.route(f.latitude, f.longitude, dest)
        nav = r; places = listOf(dest); placeIdx = 0
        navLine = r.steps.firstOrNull()?.text ?: "${dest.name}: ${Geo.compass(dest.bearing)}"
        // zoom so the destination fits with the user at the centre
        val dy = abs(dest.lat - f.latitude) * 110540 / 300
        val dx = abs(dest.lon - f.longitude) * 111320 * cos(Math.toRadians(f.latitude)) / 220
        mpp = (maxOf(dx, dy) * 1.15).coerceIn(1.0, 300.0)
        screen = Screen.MAP
        return r.summary()
    }

    override fun stopNavigation(): String { nav = null; navLine = ""; return "Navigation stopped." }

    override fun setMaps(on: Boolean): String {
        mapsOn = on; save()
        if (!on) { nav = null; places = emptyList(); navLine = ""; if (screen == Screen.MAP) screen = Screen.HOME }
        return "Maps ${if (on) "on" else "off"}."
    }

    // ============================================================ walking guidance (1 Hz)
    private fun guide() {
        val r = nav ?: return
        val f = locator.fresh() ?: return
        val toDest = Geo.dist(f.latitude, f.longitude, r.dest.lat, r.dest.lon)
        if (toDest < 20) {
            speaker.say("You have arrived at ${r.dest.name}.", home)
            nav = null; navLine = "Arrived: ${r.dest.name}"; return
        }
        if (r.straightLine) {
            navLine = "${r.dest.name}: ${Geo.fmt(toDest)} ${Geo.compass(Geo.bearing(f.latitude, f.longitude, r.dest.lat, r.dest.lon))}"
            return
        }
        val off = r.pts.minOf { Geo.dist(f.latitude, f.longitude, it.first, it.second) }
        if (off > 60 && System.currentTimeMillis() - lastReroute > 30_000) {
            lastReroute = System.currentTimeMillis()
            viewModelScope.launch(Dispatchers.Default) {
                val pack = maps.packAt(f.latitude, f.longitude) ?: return@launch
                val nr = pack.route(f.latitude, f.longitude, r.dest)
                nav = nr
                speaker.say("Re-routing. " + (nr.steps.firstOrNull()?.text ?: ""), home)
            }
            return
        }
        val nxt = r.stepIdx + 1
        if (nxt < r.steps.size) {
            val s = r.steps[nxt]
            val d = Geo.dist(f.latitude, f.longitude, s.lat, s.lon)
            if (d < 40 && r.announced.add(nxt)) speaker.say(s.text, home)
            if (d < 12) r.stepIdx = nxt
            navLine = "In ${Geo.fmt(d)}: ${s.text}"
        }
    }

    // ============================================================ menu
    fun menu(): List<MenuItem> {
        val codes = Langs.ALL.keys.toList()
        fun cycle(cur: String, b: Btn): String {
            val i = codes.indexOf(cur.ifEmpty { home })
            return codes[(i + (if (b == Btn.LEFT) -1 else 1) + codes.size) % codes.size]
        }
        val voices = speaker.installedLanguages()
        return listOf(
            MenuItem("MAPS: ${if (mapsOn) "ON" else "OFF"}") { if (it in listOf(Btn.A, Btn.LEFT, Btn.RIGHT)) setMaps(!mapsOn) },
            MenuItem("THEIR LANGUAGE: ${if (target.isEmpty()) "AUTO (HOLD X)" else Langs.name(target).uppercase()}" +
                if (target.isNotEmpty() && !speaker.canSpeak(target)) " [NO VOICE]" else "") {
                if (it == Btn.LEFT || it == Btn.RIGHT) { target = cycle(target, it); save() }
            },
            MenuItem("MY LANGUAGE: ${Langs.name(home).uppercase()}") {
                if (it == Btn.LEFT || it == Btn.RIGHT) { home = cycle(home, it); save() }
            },
            MenuItem("VOICES: ${voices.take(8).joinToString(" ").ifEmpty { "NONE" }}  (A: ADD/REMOVE)") {
                if (it == Btn.A) speaker.openVoiceSettings()
            },
            MenuItem("MAPS INSTALLED: ${maps.packs.joinToString(" ") { p -> p.name }.ifEmpty { "NONE" }}") {},
            MenuItem("ADD A MAP (ON WI-FI)") {
                if (it == Btn.A) dialog = DexDialog("Add a map", "town or area - empty = where I am") { q -> addMap(q) }
            },
            MenuItem("REMOVE A MAP") {
                if (it == Btn.A) dialog = DexDialog("Remove map", "map name") { n -> text = maps.remove(n); mapsVersion++ }
            },
            MenuItem(if (nav != null) "STOP NAVIGATION" else "NO ACTIVE ROUTE") { if (it == Btn.A) stopNavigation() },
            MenuItem("BRAIN: GEMMA 4 ${models.selected.label} ($engineMode)  A: CHANGE") {
                if (it == Btn.A) { pick = ModelStore.OPTIONS.indexOf(models.selected); setupMsg = SETUP_TEXT; setupProgress = -1f; screen = Screen.SETUP }
            },
            MenuItem("CLOSE MENU") { if (it == Btn.A) screen = backScreen },
        )
    }

    fun menuKey(b: Btn) {
        val items = menu()
        when (b) {
            Btn.UP -> menuIdx = (menuIdx - 1 + items.size) % items.size
            Btn.DOWN -> menuIdx = (menuIdx + 1) % items.size
            Btn.SELECT, Btn.B -> screen = if (backScreen == Screen.MENU || (backScreen == Screen.MAP && !mapsOn)) Screen.HOME else backScreen
            else -> items[menuIdx].act(b)
        }
        mapsVersion++
    }

    private var buildingMap = false

    /** The one way to add a map: look the place up and build its map from OpenStreetMap, on this phone. */
    fun addMap(query: String) {
        if (buildingMap) return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            showError("NO INTERNET", "Connect to Wi-Fi, then add the map again. After that it works offline.", Phase.IDLE)
            return
        }
        buildingMap = true
        showError("ADDING MAP", "Finding ${query.trim().ifEmpty { "where you are" }}…", Phase.THINKING)
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    val here = locator.fix.value?.let { it.latitude to it.longitude }
                    val b = MapBuilder(maps.root)
                    val area = b.locate(query, here)
                    text = "Map of ${area.name}\n(about ${(2 * MapBuilder.MAX_HALF_KM).toInt()} km across at most)\n\nStarting…"
                    val dir = b.build(area) { st -> text = "Map of ${area.name}\n\n$st\n\nStay on Wi-Fi and keep the app open." }
                    maps.install(dir, area.name)
                }.getOrElse { "Couldn't add the map: ${it.message}" }
            }
            buildingMap = false
            phase = Phase.IDLE; title = "MAPS"; text = msg; mapsVersion++
            beep(ToneGenerator.TONE_PROP_ACK)
        }
    }

    override fun onCleared() {
        locator.stop(); speaker.shutdown(); gemma.close(); tone?.release()
    }
}
