# GeoLens — GPS Map Camera for Android

**GeoLens** is a native Android camera app (`com.geolens.camera`) powered by CameraX / Camera2, Google Fused Location Services, device GNSS satellites, and real-time OpenGL video compositing. Every photo and video you capture permanently embeds your exact GPS coordinates, live map thumbnail, street address, Plus Code, compass bearing, altitude, accuracy, and timestamp onto the bottom of the media—plus writes full EXIF/ISO-6709 GPS metadata directly into the saved file.

---

## Download APK

> **Latest Release (`v1.7.1`)** — Ready to install directly on Android 8.0+ (API 26+):
>
> **[Download GeoLens.apk (Latest Release)](https://github.com/mrinmoyp0/GeoLens/releases/latest/download/GeoLens.apk)**
> *(Or browse all releases on the [Releases page](https://github.com/mrinmoyp0/GeoLens/releases).)*

### What's New in `v1.7.1`
- **Fix Rear-Camera Overexposure on MediaTek / Tablet HALs (`NativeCameraController`):** Removed repeating `Camera2Interop` `ALWAYS_OVERRIDE` still-intent / NR / Edge hints from `ImageCapture.Builder`, which CameraX merged into the live 30fps `Preview` session and caused continuous AE stalls / blown-out white rear viewfinders and captures on devices like the Moto Pad 70 Pro (MediaTek Dimensity).
- **Natural Portrait Skin & Highlight Roll-Off (`HdrFusionProcessor`):** Added high-key bright portrait headroom (`p75` + `p92` guard), zeroed upward local-clarity halo lift above medium-bright highlights (`> 0.54`–`0.68`), and started channel peak headroom protection earlier so bright faces and white fabrics keep natural warmth and texture without bleaching pale.
- **Readable Live GPS Viewfinder Card (`BottomGpsStampCard`):** Strengthened the frosted obsidian backdrop behind live `DARK_GLASS` and `MINIMAL_BAR` GPS cards so text and coordinates remain razor sharp even over bright white skies or walls.

### Previously in `v1.7.0`
- **Multi-Frame Sub-Pixel Burst Engine (`MultiFrameFusionEngine`):** Captures a rapid still-capture burst (`3x` on flagship, `2x` on mid-range, `1x` on low-RAM/flash), picks the sharpest lucky frame, aligns hand tremor via coarse-to-fine 5-patch parabolic sub-pixel estimation (`step=3` Bayer-safe SAD), merges matching stationary textures with motion-ghost rejection to suppress shot noise cleanly without blurring edges, and processes everything in the background worker at JPEG `98`.
- **Full-Sensor `4:3` Capture & Camera2 HQ Still ISP (`NativeCameraController`):** Locks `ImageCapture` to native `4:3` maximum sensor streams before cropping to `9:16` / `1:1` / `Full` (preventing low-res 16:9 pre-binning), replaces soft preview-ring `ZSL` with real `STILL_CAPTURE` + `Camera2Interop` HQ ISP controls (`EDGE_MODE_HIGH_QUALITY`, `NOISE_REDUCTION_MODE_HIGH_QUALITY`, aberration correction, `OIS`), and adds optional **Stock ISP (OEM Vendor Extensions `AUTO`/`HDR`)** and **Fast HQ** modes in Settings.
- **Upgraded Multi-Scale Clarity & Anti-Halo Sharpness (`HdrFusionProcessor`):** Restores midtone local clarity across light walls, tiles, fabrics, and doors (`0.12`–`0.78` luminance instead of zeroing above 58%), restricts flat smoothing strictly to deep dark shadow grain, and clamps fine sharpening within local neighbor bounds to eliminate edge halos while keeping `v1.5.1` highlight & warm color balance intact.

### Previously in `v1.6.0`
- **All-Device Performance Optimization & R8 Shrunk APK (~3.94 MB):** Enabled release R8 minification and resource shrinking (shrinking APK size from ~17.3 MB to ~3.94 MB for faster cold starts, smaller RAM footprint, and optimized Compose/Kotlin execution on both flagships like Galaxy S23 and budget phones).
- **Zero-Recomposition Camera Viewfinder Architecture:** Isolated `snapshotFlow` & `mapBitmapFlow` updates solely to `LiveBottomGpsStampCard` and `LocationDetailsSheet`, throttled compass sensor math (`~150ms` / `>= 3.0°` circular delta), pooled `SimpleDateFormat` + `StampCardRenderer` paints, eliminated per-frame `LiquidGlass` gradient allocations via `drawWithCache`, and deferred UI animations (`rotationZ`, shutter curtain flash, `LiquidModeSwitcher`, `LensStopDots`) to Layout/Layer phases.
- **Adaptive Hardware Preview & Camera Pipeline Efficiency (`DevicePerformanceTier`):** Caps `Preview` stream resolution cleanly per device tier (`720p` on low-RAM/4-core devices up to `1080p` on flagships — leaving Photo/Video capture at full selected resolution!), caches Camera2 lens probing off the Main Thread, unbinds hidden preview when inside Settings/Gallery, and eliminates redundant per-second video overlay bitmap copies.
- **Faster Background Photo Processing & Low-RAM Safeguards:** Hoisted `HdrFusionProcessor` grid lookups outside per-pixel loops and batched 256-row `setPixels` JNI calls, eliminated duplicate full-res immutable bitmap copies when EXIF orientation is normal, capped ultra-high megapixel `MAX` decodes safely at `4096px` on low-RAM devices, and ran post-processing on a dedicated background-priority serial worker (`GeoLensPhotoWorker`) so UI and viewfinder stay responsive.

### Previously in `v1.5.1`
- **Highlight-Safe Mixed-Lighting Tone Mapping (`HdrFusionProcessor`):** Prevents blown-out screens, lamps, and bright backdrops by capping global exposure gain in bright mixed scenes, tapering highlight lift smoothly, protecting local bright regions, and guarding peak RGB channel headroom.
- **Warm True-to-Scene Color Balance:** Preserves the camera's calibrated white balance instead of applying gray-world blue shifts over warm indoor lighting.
- **Anchored Deep Blacks & Cleaner Dim Shadows:** Keeps black hardware and deep shadows rich instead of lifted grey, applies gentle edge-preserving 4-neighbor smoothing on flat dim shadow walls to reduce grain amplification, and gates 8-neighbor sharpening to midtones.
- **Unchanged Fast Capture & UI:** Retains `v1.5.0` Zero-Shutter-Lag shutter speed, background JPEG `97` post-processing, flowing Liquid Glass animations, viewfinder aspect ratios (`3:4`, `9:16`, `1:1`, `Full`), and camera controls.

### Previously in `v1.5.0`
- **Instant Zero-Lag Shutter + Background Post-Processing & Clarity:** Enabled hardware CameraX Zero-Shutter-Lag (`CAPTURE_MODE_ZERO_SHUTTER_LAG` with `setJpegQuality(97)`) and decoupled shutter snap from image processing (`PhotoStampProcessor.processAndSaveBytes`), freeing the camera immediately with an instant shutter blink while queued background optimization runs 8-neighbor isotropic sharpening, mid-band clarity lift, and iPhone-style light correction (`HdrFusionProcessor`) at JPEG quality `97`.
- **Flowing "Like Water" Liquid Glass Animations Across the Entire UI:** Added continuous specular Liquid Glass color/rim morphing (`highlightAmount` interpolation), press droplet compression (`liquidPressClickable`), mercury-like sliding & stretching capsules in `LiquidModeSwitcher` (`PHOTO` ↔ `VIDEO`) and `LensStopDots` (`0.7x` ↔ `1x` ↔ `3x`), spring-gliding viewfinder aspect resizing, bouncy zoom ruler expansion, animated top HUD pills (`AnimatedContent`), fluid focus/EV sun springs, and smooth screen route transitions.
- **Preserves all `v1.4.2` framing & clean HUD layout:** Full-width `9:16` / `Full` / `Video`, clipped `TextureView` switching across `3:4`, `9:16`, `1:1`, `Full`, and clean top bar with no `±` accuracy pill.

### How to Install the APK on Android
1. On your Android phone, tap **[Download GeoLens.apk](https://github.com/mrinmoyp0/GeoLens/releases/latest/download/GeoLens.apk)**.
2. Open the downloaded `GeoLens.apk` file from your browser downloads or Files app.
3. If Android asks for permission, tap **Settings -> Allow from this source** (for your browser/file manager), then tap **Install**.
4. Open **GeoLens** and grant **Camera**, **Location (Precise)**, and **Microphone** permissions when prompted.

---

## Key Features

- **Apple iOS 26 Liquid Glass Camera UI**: Translucent specular glass capsules for Flash, HDR, Aspect Ratio, Video FPS, Map Layer, Settings, sliding `PHOTO | VIDEO` switcher, and halo shutter. Viewfinder stays clean without top-bar GPS/accuracy pill clutter, and icons rotate automatically (`fullSensor`) as you turn your phone.
- **Multi-Lens Detection & Automatic Optical Zoom Switching**: Probes the device's Ultra-Wide, Primary, Telephoto (e.g., 3x/5x), and Front cameras via Camera2/CameraX (`CameraLensClassifier`). Smooth pinch gestures or dragging the logarithmic tick zoom ruler automatically switches optical lenses when crossing zoom boundaries (with standalone sensor priority and logical fallback).
- **Viewfinder Aspect Ratio & Exposure Control**: Cycle photo framing (`3:4` default, `9:16`, `1:1`, `Full`) and tap anywhere on the preview to focus while sliding the integrated Liquid Glass vertical Exposure (`EV`) sun control up or down.
- **Instant iPhone-Style Light Enhancement, Smart HDR & Selectable FPS**: Single-frame computational light correction, multi-scale shadow/highlight recovery, noise-gated sharpening, and perceptual vibrance eliminate dark photos and slow-shutter blur; Video mode also supports 10-bit HLG HDR and selectable FPS (`Auto`, `24`, `30`, `60 fps`).
- **Live Map Thumbnail & Address Overlay**:
  - **Map Layers:** Satellite *(default)*, Hybrid, Google Street, and Terrain.
  - **Coordinate Formats:** Degrees Minutes Seconds `DMS` *(default)* and Decimal Degrees `DD`.
  - **Telemetry Shown:** Title/locality, full street address, lat/lon coordinates, Google Plus Code, timestamp + timezone, altitude, GPS accuracy (`±m`), compass bearing (`N 18°`) + speed, and custom caption note.
- **Photos (`JPEG`) & Live Videos (`MP4`)**:
  - **Photo Mode:** Full-resolution capture (configurable: `Max`, `12 MP`, `8 MP`, `4 MP`) stamped via `PhotoStampProcessor` + full GPS EXIF written via `ExifMetadataWriter`, saved to `Pictures/GeoLens`.
  - **Video Mode:** Real-time OpenGL `OverlayEffect` (`VideoOverlayEffectManager`) burns the live GPS Map card directly onto video frames while recording (configurable: `4K`, `1080p`, `720p`, `480p`), saved with ISO-6709 GPS metadata to `Movies/GeoLens`.
- **In-App Stamped Gallery & Location Inspector**:
  - Tap the live bottom Liquid Glass stamp card anytime to view coordinates in both Decimal & DMS, satellite lock counts (`GnssStatus`), accuracy, copy coordinates, or open the spot directly in Google Maps (`LocationDetailsSheet`).
  - Tap the bottom-left gallery thumbnail to browse captured photos/videos, inspect embedded EXIF GPS metadata, jump to Google Maps, share, or delete (`GalleryScreen`).
- **3 Card Templates**: `Dark Glass`, `Light Card`, and `Compact Bar` with individual field toggles and live preview in Settings.

---

## How to Use GeoLens

1. **Grant Permissions:** Allow **Camera**, **Precise Location**, and **Audio Recording** (needed for video sound).
2. **Wait for GPS Lock:** The bottom stamp card's location indicator turns **green** once coordinates lock. Tap the bottom card anytime to open full telemetry or tap its GPS button to force a refresh.
3. **Zoom & Switch Lenses:**
   - Tap any lens dot (`0.7x`, `1x`, `3x`, etc.), pinch directly on the viewfinder, or drag sideways (Portrait) / vertically (Landscape) along the zoom dial to expand the logarithmic zoom ruler.
   - Zooming out `< 1x` switches to your Ultra-Wide lens; zooming past your telephoto stop (e.g., `3x`) switches to your dedicated Telephoto lens.
4. **Focus, Exposure, Framing & HDR:**
   - **Tap-to-Focus & Exposure (`EV`):** Tap on your subject to lock focus and show the vertical sun **EV slider**; drag it up or down to brighten or darken the shot.
   - **Quick Camera Pills:** Tap **HDR** to toggle HDR on/off, tap **Aspect Ratio** (`3:4` / `9:16` / `1:1` / `Full`) in Photo mode, or tap **FPS** (`Auto` / `24` / `30` / `60`) in Video mode.
   - **Switch Map Style Quickly:** Tap the top/side **Map Layer** button (`SAT` / `HYB` / `STR` / `TER`) directly from the camera screen without opening Settings.
5. **Switch Photo / Video & Capture:** Tap **PHOTO** or **VIDEO**, then press the shutter button.
   - Stamped photos save to **`Pictures/GeoLens/GEOLENS_IMG_*.jpg`**.
   - Stamped videos save to **`Movies/GeoLens/GEOLENS_VID_*.mp4`**.
6. **Customize Stamps & Camera Settings:** Tap the **Gear (Settings)** icon to choose:
   - **Stamp Template** (`Dark Glass`, `Light Card`, `Compact Bar`)
   - **Map Thumbnail Layer** (`Satellite` default, `Google Street`, `Hybrid`, `Terrain`)
   - **Camera Aspect Ratio** (`3:4` default, `9:16`, `1:1`, `Full`), **HDR Mode** (`ON` / `OFF`), **Photo Resolution** (`Max`, `12 MP`, `8 MP`, `4 MP`), **Video Resolution** (`4K`, `1080p`, `720p`, `480p`), & **Video Frame Rate** (`Auto`, `24`, `30`, `60 fps`)
   - **Coordinate Format** (`DMS` default or `Decimal`) & visible stamp fields
   - **Custom Note** & optional **Google Maps API Key**

---

## How It Works Under the Hood

```text
  GPS Satellites + Fused Location + Compass Sensors (LocationEngine)
                        │
          ┌─────────────┴─────────────┐
          ▼                           ▼
   ReverseGeocoder             MapTileProvider
   1. Google Geocoding API     1. Google Static Maps API (if key set)
      (if API key configured)  2. Stitched Web Mercator tiles (Esri/Carto/Topo)
   2. Android Geocoder (GMS)   3. Offline radar-grid fallback tile (no internet)
   3. OpenStreetMap Nominatim
          │                           │
          └─────────────┬─────────────┘
                        ▼
               LocationSnapshot + Bitmap
                        │
        ┌───────────────┴───────────────┐
        ▼                               ▼
  Photo Mode (ImageCapture)     Video Mode (VideoCapture)
  PhotoStampProcessor renders   VideoOverlayEffectManager draws
  bottom card + ExifMetadata-   live OverlayEffect via OpenGL
  Writer saves GPS EXIF JPEG    onto every frame + ISO-6709 MP4
```

### Online vs. Offline Behavior
- **Works Completely Offline (Satellite GPS):** Raw latitude/longitude (`DMS` & Decimal), altitude, accuracy (`±m`), satellite counts, compass heading, timestamp, and Plus Code (`PlusCodeGenerator`) work outdoors with **no internet**. Offline captures gracefully render a radar-grid map card with coordinates (`GPS Fix Acquired`).
- **Needs Internet:** Resolving human-readable **street addresses/city names** and downloading **new satellite/street map tiles** for a location requires an active network connection.

### Key Source Modules (`app/src/main/java/com/gpsmapcamera/app/`)
| Module | Purpose |
|---|---|
| `camera/CameraLensCatalog.kt` | Discovers Ultra-Wide / Primary / Telephoto / Front cameras, cropped FOV math, zoom ruler math, and switch plans |
| `camera/NativeCameraController.kt` | CameraX lifecycle binding, fast low-latency shutter capture, FPS/10-bit HLG HDR configuration, exposure compensation, synchronous zoom gestures, and orientation sync |
| `camera/VideoOverlayEffectManager.kt` | OpenGL `OverlayEffect` pipeline drawing live GPS map stamps onto video streams |
| `location/LocationEngine.kt` | Combines Google Play Services `FusedLocationProviderClient`, native `GPS_PROVIDER`, `GnssStatus`, and compass sensors |
| `maps/ReverseGeocoder.kt` | Multi-tier reverse geocoding (Google API -> Android GMS Geocoder -> Nominatim) |
| `maps/MapTileProvider.kt` | Google Static Maps / Web Mercator 3x3 tile stitching / offline radar card + memory LRU cache |
| `stamp/HdrFusionProcessor.kt` | Single-shot iPhone-style light correction, multi-scale Retinex shadow/highlight recovery, noise-gated sharpening, and perceptual vibrance |
| `stamp/PhotoStampProcessor.kt` | EXIF upright orientation transform, WYSIWYG aspect-ratio center crop, computational light/HDR pass, stamp burning, EXIF GPS writing, and `MediaStore` insert |
| `stamp/StampCardRenderer.kt` | Shared Canvas renderer used identically in Settings preview, Photos, and Video OpenGL overlay |
| `ui/components/LiquidGlass.kt` | Shared iOS 26 Liquid Glass modifiers, specular gradient rims, pill capsules, and circle buttons |
| `ui/screens/` & `ui/components/` | Liquid Glass camera HUD, zoom ruler, Settings, Location Inspector sheet, and Gallery |

---

## Permissions Explained
- **Camera (`CAMERA`)**: Required for preview, photo capture, and video capture via native Camera2/CameraX.
- **Precise & Coarse Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`)**: Required to lock GPS coordinates, altitude, accuracy, and fetch local address/map imagery.
- **Microphone (`RECORD_AUDIO`)**: Required only for audio track recording when capturing videos.
- **Storage / Media Read**: Used to display your previously captured GeoLens photos and videos in the in-app gallery.
- **Internet (`INTERNET`, `ACCESS_NETWORK_STATE`)**: Used to download map thumbnail tiles and resolve street addresses.

---

## Building from Source

1. **Requirements:** Android Studio (or JDK 17–21 + Android SDK with platform 36 / build-tools).
2. **Clone & configure SDK path:**
   ```bash
   git clone https://github.com/mrinmoyp0/GeoLens.git
   cd GeoLens
   ```
   Create `local.properties` in the repo root:
   ```properties
   sdk.dir=YOUR_ANDROID_SDK_PATH
   # Optional: Google Maps Static & Geocoding API key
   # MAPS_API_KEY=YOUR_GOOGLE_MAPS_API_KEY
   ```
   *(Optional: If you leave `MAPS_API_KEY` unset, GeoLens automatically uses Android's built-in Google Geocoder + satellite/street tile fallback.)*
3. **Run unit tests & build Debug APK:**
   ```bash
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
4. **Release signing (optional):** Set `GEOLENS_STORE_FILE`, `GEOLENS_STORE_PASSWORD`, `GEOLENS_KEY_ALIAS`, and `GEOLENS_KEY_PASSWORD` in `local.properties` or environment variables, then run `./gradlew :app:assembleRelease`.
