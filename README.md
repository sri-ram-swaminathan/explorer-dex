# Explorer-Dex

An offline field companion for Android, dressed as a retro handheld. Point it at a bird and ask what it is, hold a button while someone speaks a language you don't know, answer them in theirs, and walk to the nearest pharmacy with spoken turn-by-turn directions, with no signal at all.

Everything runs on the phone: **Gemma 4 E2B** through Google's **LiteRT-LM** runtime (GPU when available, CPU otherwise) hears, sees, translates and calls the map tools. Speech output uses Android's built-in offline voices. Maps are **OpenStreetMap** packs built by a GitHub Action.

## Controls

| Button | Does |
|---|---|
| **A** (hold) | Ask anything: "Where am I?", "Take me to the nearest hospital", "What's a polite greeting here?" |
| **B** (hold) | Camera viewfinder; speak while holding to ask about it ("what bird is this?"), or just tap to identify what's in view |
| **X** (hold) | They speak → shows what they said (in their script) and the translation, and reads it aloud. Remembers their language |
| **Y** (hold) | You speak → shows what it heard, then says it in their language (or shows it big to hand over if no voice is installed) |
| **START** | Offline map: you, the route, found places. D-pad ▲▼ zoom, ◀▶ cycle places |
| **SELECT** | Menu: maps on/off, languages, voices, download/import/remove maps, stop navigation |

## Install

1. Download `ExplorerDex.apk` from the **Releases** page (release "Explorer-Dex app") and open it on the phone, allowing installs from that source.
2. First launch: pick a brain with the D-pad and press **A** to download it (once, on Wi-Fi). All four can see, hear and translate:

   | Brain | Model file | Size | Best for |
   |---|---|---|---|
   | LITE | Gemma 4 E2B, GPU build | 2.34 GB | Phones with a supported GPU (Pixel 7+, recent Samsung) |
   | STANDARD | Gemma 4 E2B | 2.59 GB | Any 8 GB phone; runs on GPU or CPU (default) |
   | SMART | Gemma 4 E4B, GPU build | 3.31 GB | 12 GB phones; better answers and identification, ~half the speed |
   | SMART+ | Gemma 4 E4B | 3.66 GB | Same, also runs without a GPU; slowest |

   Switch later in SELECT → BRAIN. Only the brain in use is kept on the phone. If Hugging Face refuses (licence gate), accept the Gemma licence on huggingface.co, create a read token, press **X** to enter it, then **A** again. Or download the file on a computer and press **B** to import it, or `adb push gemma-4-E2B-it.litertlm /sdcard/Android/data/com.sri.explorerdex/files/`.
3. **Voices:** SELECT → VOICES → install the offline voice data for every language he'll need (needs internet once). Gemma *understands* 140+ languages without anything installed; voices are only for *speaking* them.
4. **Maps:** run the **Build map pack** action (Actions tab → Build map pack → Run workflow) with the region's path as Geofabrik names it, e.g. `asia/nepal`, `south-america/peru`, `asia/india/karnataka`. It publishes `nepal.zip` to the `maps` release (a country takes minutes to an hour). Then in the app: SELECT → DOWNLOAD A MAP → `nepal`. Or download the zip yourself and use SELECT → IMPORT A MAP FILE.

Phone requirements: Android 12+, 64-bit, **8 GB RAM recommended** (the model uses ~2 GB while running). Pixel 7/8 and recent Samsungs run it on the GPU.

## Build

Pushing to `main` builds a signed APK in GitHub Actions and attaches it to the `app` release. Signing uses the `KEYSTORE_B64` / `KEYSTORE_PASSWORD` repository secrets; keep a copy of the keystore, or future builds won't install over the current one.

Locally: Android Studio (Ladybug or newer) → open the folder → Run. Or `gradle :app:assembleRelease` with JDK 17.

## Layout

```
app/src/main/java/com/sri/explorerdex/
  DexViewModel.kt       buttons, modes, Gemma jobs, walking guidance, menu
  ai/                   Gemma (LiteRT-LM, GPU→CPU→text fallback), prompts, tools Gemma can call
  io/                   push-to-talk recorder (16 kHz WAV), offline TTS, GPS, photo normalising
  maps/                 map packs: FTS search, memory-mapped walking graph, Dijkstra, spoken steps
  ui/                   the handheld: lid + LCD screens, D-pad, ABXY, START/SELECT, map renderer
tools/mapbuild/         OSM → map pack builder (+ test), used by the "Build map pack" action
```

Fonts: Press Start 2P and VT323 (SIL Open Font License, see `tools/OFL-*.txt`).
Bird/plant identification is a general model's opinion; never eat or touch anything on its word.
