MchaEditor
DAW and editing video combined in one app.



MchaEditor (`com.dylnezx.matcha.animator`) is an Android app that unifies a digital audio workstation (DAW) with a multi-layer video editor & animator on a single timeline. Built with Kotlin, Jetpack Compose, OpenCV, and an optional Rust JNI core (`libmatcha_core.so`), it lets you produce beats, record and pitch-correct vocals, animate keyframes, composite visual effects, and export finished videos without switching apps.
---
Why MchaEditor?
Most mobile creators bounce between separate apps to make music, edit vocals, and cut video. MchaEditor brings both worlds onto one shared timeline—syncing audio BPM, MIDI instruments, drum pads, and real-time DSP directly alongside video layers, easing curves, and optical flow.
---
Features
Digital Audio Workstation (DAW)
MIDI & synthesis: MIDI file parser, event scheduler, piano roll editor, built-in SoundFont (SF2) player (`matcha_builtin.sf2`), and polyphonic synthesizer.
MchaSDraw synthesizer: Built-in draw synth with bundled `.fxp` presets (`Accordion`, `Brass`, `Default`, `Guitar`, `Piano`, `Stringpad`).
Drum Pad engine: Ready-to-play sample kits bundled in the app:
`01-hard-trap` (808s, kicks, snares, claps, hi-hats, open hats, percs, FX)
`02-bounce`
`03-soulful-vintage`
Voice recording & pitch correction: In-timeline voice recorder, Auto-Tune, manual pitch correction piano roll, PSOLA and Phase Vocoder pitch shifters, formant shifting, StammerEngine, and a multi-band Vocoder.
Real-time audio effects chain:
EQ & Filters: Graphic EQ, Parametric EQ, Low-Pass, High-Pass, Band-Pass
Echo & Reverb: Echo, Stereo Delay, Room Reverb, Hall Reverb, Plate Reverb
Dynamics & Distortion: Gain, Compressor, Limiter, Noise Gate, Bitcrush, Overdrive, Ring Modulator, Waveshaper
Modulation: Chorus/Flanger, Flanger, Phaser, Tremolo, Vibrato, Trance Gate
Creative / Voice: Chipmunk, Deep Voice, Robot Voice, Telephone, Underwater
Loop & tempo tools: ACID WAV loop parser, BPM detection, time-stretching, audio mixing, and waveform generation.
Video Editing & Animation
Multi-layer timeline & compositing: Keyframe animation, easing/speed curve editors (`SpeedCurveGraphEditor`, `TimelineCurveEditor`), group layers, and media relinking.
Vector, shape & text tools: Bézier path editor, shape picker modal, and text layers with custom font management.
Visual effects pipeline:
Blur & Sharp: Gaussian Blur, Zoom Blur
Color: Brightness/Contrast, Color Balance, Duotone, Gradient Map, Invert, Spectral Map
Distort & Wave: Stretch Axis, Pinch/Bulge, Ripple, Swirl, Turbulent Displace, Warp, Wavy
Glitch / Retro / VHS: Chromatic Aberration, RGB Split, Scanlines, VHS Tracking
Glow & Shadow: Bloom, Drop Shadow, Inner Glow, Outer Glow
Keying: Chroma Key, Luma Key, Matte Choker
Masks, Edges & Transitions: Edge Detect, Iris Transition, Wipe Transition
Motion & Shake: Bounce, Camera Shake, Oscillate, Pulse Opacity, Swing
Atmosphere & Grain: Film Grain, Static Noise, Vignette
Optical flow & motion tools: Frame interpolation, motion tracking, and video stabilization (`FlowEngine`, `FlowVideoEditor`) powered by OpenCV and the optional Rust block-matching core.
Export & Project Management
Multi-format export: MP4 video (configurable resolution & optical flow interpolation), GIF, PNG sequence, Motion Photo, mixed audio (including MP3 via `jump3r`), and portable `.mcha` project archives.
Local persistence: Room database for projects, JSON serializer/importer, curve preset manager, and thumbnail caching.
---
Tech Stack
Layer	Technologies
UI & App Architecture	Kotlin `2.2.10`, Jetpack Compose (BOM `2024.09.00`), Material 3, Navigation Compose, Lifecycle/ViewModel, Coroutines
Data & Networking	Room `2.7.0`, Moshi `1.15.2` (with KSP), Retrofit `2.12.0`, OkHttp `4.10.0`
Media & Vision	OpenCV `4.13.0`, `de.sciss:jump3r` `1.0.5`, Android Media APIs
Native Core (Optional)	Rust (`edition = 2021`), `jni`, `rayon`, `rustfft`, `android_logger` — 16 KB page-aligned `.so` output
AI & Platform	Firebase BOM `34.15.0` (`firebase-ai`, `firebase-appcheck-recaptcha`), Secrets Gradle Plugin
Testing	JUnit 4, Robolectric `4.16.1`, Roborazzi `1.59.0`, Compose UI Test, Espresso
---
Project Structure
```text
MchaEditor/
├── app/
│   ├── build.gradle.kts                 # Android & optional cargo-ndk Rust build tasks
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/
│       │   │   ├── drumpad_samples/     # Built-in drum kits (hard-trap, bounce, vintage)
│       │   │   ├── mchasdraw_presets/   # Bundled .fxp synth presets
│       │   │   └── soundfonts/          # matcha_builtin.sf2
│       │   ├── java/com/dylnezx/matcha/animator/
│       │   │   ├── data/                # Room DB, models, fonts, archive/import/export
│       │   │   ├── engine/              # Audio DSP, MIDI, effects, vector, flow, render, export, JNI
│       │   │   ├── navigation/          # Compose navigation graph
│       │   │   ├── permissions/         # Media & audio runtime permissions
│       │   │   ├── ui/                  # Home, New Project, Editor (audio, timeline, transform, export)
│       │   │   └── util/                # Dispatchers & extensions
│       │   └── res/                     # Fonts, icons, themes, strings
│       ├── test/                        # Unit, Robolectric & Roborazzi screenshot tests
│       └── androidTest/                 # Instrumented tests
├── rust/
│   └── matcha_core/                     # Optional native library (libmatcha_core.so)
│       ├── .cargo/config.toml           # 16 KB max-page-size linker flags for Android 15/16+
│       ├── Cargo.toml
│       └── src/
│           ├── lib.rs                   # JNI entry points
│           ├── analysis.rs              # FFT magnitudes & BPM detection
│           ├── audio_dsp.rs             # Native DspChain
│           └── optical_flow.rs          # Block-matching motion field estimation
├── gradle/
│   └── libs.versions.toml               # Dependency version catalog
├── MatchaSynthDraw_FXP_presets.zip      # Standalone archive of FXP presets
├── .env.example                         # Environment variable template (GEMINI_API_KEY)
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```
---
Native Rust Core (`matcha_core`)
The app builds and runs with or without Rust installed:
If `cargo`, `cargo-ndk`, and an Android NDK (`ANDROID_NDK_HOME` / `ANDROID_NDK_ROOT` or `$ANDROID_HOME/ndk`) are available, Gradle automatically runs `buildRustDebug` / `buildRustRelease` and bundles `libmatcha_core.so` for `arm64-v8a`, `armeabi-v7a`, and `x86_64`.
All native binaries are linked with `-Wl,-z,max-page-size=16384` and packaged with `useLegacyPackaging = false` for 16 KB page-size compatibility on Android 15/16+.
If Rust tools are absent (or `-PskipRust=true` is passed), Gradle skips the Rust build task and `MatchaNative.isAvailable` gracefully falls back to pure-Kotlin implementations.
Exported JNI functions:
`estimateMotionField(prev, next, width, height, blockSize, searchRadius)` — block-matching motion estimation over `ARGB_8888` frames.
`dspCreate`, `dspProcessInPlace`, `dspSetGain`, `dspReset`, `dspDestroy` — lifecycle-managed `DspChain` audio processing.
`computeFftMagnitudes(samples)` — Hann-windowed single-sided FFT magnitudes.
`detectBpm(pcm, sampleRate, channels)` — tempo detection from 16-bit PCM audio.
---
Getting Started
Prerequisites
Android Studio (compatible with AGP `9.1.1` / Android SDK API 36)
JDK 11+
(Optional) Rust toolchain + `cargo-ndk` + Android NDK for building `libmatcha_core.so`
1. Clone the repository
```bash
git clone https://github.com/dyl4nezx/MchaEditor.git
cd MchaEditor
```
2. Configure environment variables
Copy `.env.example` to `.env` and uncomment `GEMINI_API_KEY` if you are enabling Gemini AI features:
```bash
cp .env.example .env
```
```properties
GEMINI_API_KEY=your_api_key_here
```
(Note: `googleServices.missing.passthrough=true` is set in `gradle.properties`, so the project builds even without `google-services.json`.)
3. Build & run
Open the project folder in Android Studio and let Gradle sync.
Select a device or emulator running Android 10 (API 29) or higher.
Run the `app` configuration, or build via command line:
```bash
# Debug build (includes Rust core if toolchain is installed)
./gradlew :app:assembleDebug

# Debug build skipping Rust native compilation
./gradlew :app:assembleDebug -PskipRust=true

# Run unit & Robolectric tests
./gradlew :app:testDebugUnitTest
```
Signing Configuration
`debug` builds reference `${rootDir}/debug.keystore` (password `android`, alias `androiddebugkey`). If you don't have one locally, either generate it or remove/update `signingConfig = signingConfigs.getByName("debugConfig")` in `app/build.gradle.kts`.
`release` builds read `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` from environment variables (defaulting to `${rootDir}/my-upload-key.jks`, alias `upload`).
---
Permissions
Declared in `app/src/main/AndroidManifest.xml`:
`RECORD_AUDIO` — timeline and studio voice recording
`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO` — importing media on Android 13+
`READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`) — legacy media import on Android 10–12
---
Author
DylanEZX — @dyl4nezx
