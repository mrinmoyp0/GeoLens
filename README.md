# GeoLens

A native GPS Map Camera app (`com.geolens.camera`) available for both **Android** and **iOS**:

| Platform | Folder / Docs | Direct Download |
|---|---|---|
| **Android** (Kotlin / CameraX / Jetpack Compose) | [`app/`](./app) (This README) | **[Download GeoLens.apk (v1.7.1)](https://github.com/mrinmoyp0/GeoLens/releases/latest/download/GeoLens.apk)** |
| **iOS** (Swift / SwiftUI / AVFoundation) | **[`ios/`](./ios/README.md)** (Separate iOS Page) | **[Download GeoLens-iOS.ipa (ios-v1.0.0)](https://github.com/mrinmoyp0/GeoLens/releases/tag/ios-v1.0.0)** |

**GeoLens Android** is built with Kotlin, Jetpack Compose, CameraX, Camera2, Google Fused Location Services, and OpenGL ES. Photos and videos are stamped with live GPS coordinates, a mini-map thumbnail, street address, Plus Code, compass bearing, altitude, accuracy, and timestamp, alongside embedded EXIF and ISO-6709 GPS metadata.

---

## Download APK

> **Latest Release (`v1.7.1`)** — Android 8.0+ (API 26+)
>
> **[Download GeoLens.apk](https://github.com/mrinmoyp0/GeoLens/releases/latest/download/GeoLens.apk)**  
> Browse all versions on the [Releases page](https://github.com/mrinmoyp0/GeoLens/releases).

### Install on Android
1. Download `GeoLens.apk` from the link above.
2. Open the APK file from your Downloads folder or file manager.
3. Enable **Install unknown apps** if prompted, then tap **Install**.
4. Grant **Camera**, **Location (Precise)**, and **Microphone** permissions on first launch.

---

## Features

- **Multi-Lens Optical Switching**: Automatically discovers Ultra-Wide, Primary, Telephoto, and Front cameras via Camera2/CameraX (`CameraLensCatalog`) and switches lenses smoothly across pinch gestures or the logarithmic zoom slider.
- **Aspect Ratio, EV & Video Controls**: Supports `3:4` (default), `9:16`, `1:1`, and `Full` framing with tap-to-focus, integrated vertical exposure (`EV`) slider, Smart HDR photo/10-bit HLG video toggle, photo resolution (`Max`, `12 MP`, `8 MP`, `4 MP`), video resolution (`4K`, `1080p`, `720p`, `480p`), and video frame rates (`Auto`, `24`, `30`, `60 fps`).
- **Multi-Frame Burst & Tone Processing**: Captures aligned burst frames (`MultiFrameFusionEngine`), merges stationary textures while rejecting motion blur/ghosts, and applies highlight-safe Retinex tone mapping and edge-clamped sharpening (`HdrFusionProcessor`) at JPEG quality `98`.
- **Translucent Glass Camera UI**: Orientation-aware Portrait and Landscape HUD (`fullSensor`) with spring-animated transitions and an unobtrusive live GPS card.
- **Live Map & Telemetry Card**:
  - **Map Layers**: Satellite (default), Hybrid, Street, and Terrain.
  - **Coordinate Formats**: `DMS` (default) and Decimal Degrees.
  - **Fields**: Place title, street address, coordinates, Plus Code, timestamp with timezone, altitude, accuracy, compass bearing, speed, and custom caption.
- **Photo & Video Output**:
  - **Photos**: Stamped via `PhotoStampProcessor` with full EXIF GPS tags saved to `Pictures/GeoLens`.
  - **Videos**: Stamped in real time using CameraX OpenGL `OverlayEffect` (`VideoOverlayEffectManager`) with ISO-6709 location metadata saved to `Movies/GeoLens`.
- **Built-In Gallery & Location Inspector**: Tap the stamp card for satellite lock details (`GnssStatus`), Decimal/DMS copy, or Google Maps handoff; tap the gallery thumbnail to inspect EXIF metadata, share, or delete media.

---

## Recent Changes

- **v1.7.1**: Fixed repeating `Camera2Interop` capture-intent overrides causing overexposed previews on MediaTek HALs, tuned portrait highlight headroom, and improved dark glass card contrast over bright scenes.
- **v1.7.0**: Added multi-frame sub-pixel burst alignment (`MultiFrameFusionEngine`), full native `4:3` sensor capture before crop, selectable photo quality modes (Multi-Frame Burst, OEM Extensions, Fast HQ), and multi-scale clarity tuning.
- **v1.6.0**: Enabled R8 code shrinking (`~3.9 MB` release APK), isolated high-frequency GPS/compass updates from the viewfinder tree, added `DevicePerformanceTier` adaptive preview sizing, and moved photo post-processing to a background serial worker.
- **v1.5.1**: Tightened highlight roll-off, calibrated warm white balance, deep black anchoring, and shadow-aware denoising.
- **v1.5.0**: Added decoupled background photo processing and spring-animated UI transitions.

---

## Online vs. Offline Behavior

- **Offline (GPS Satellites)**: Coordinates (`DMS` and Decimal), altitude, accuracy, satellite lock counts, compass bearing, timestamp, and Plus Code computation work without internet access. When offline, the map slot renders an offline radar grid tile.
- **Online (Network Required)**: Reverse-geocoded street addresses and fresh satellite/street map tiles require network connectivity.

---

## Project Structure (`app/src/main/java/com/gpsmapcamera/app/`)

| File | Responsibility |
|---|---|
| `camera/CameraLensCatalog.kt` | Camera2/CameraX multi-lens probing, 35mm focal math, zoom ruler scaling, and lens switch planning |
| `camera/DevicePerformanceTier.kt` | Runtime hardware classification for preview sizing and burst limits |
| `camera/NativeCameraController.kt` | CameraX lifecycle binding, burst capture, FPS/HLG HDR setup, EV compensation, and rotation listeners |
| `camera/VideoOverlayEffectManager.kt` | Real-time OpenGL `OverlayEffect` video stamp rendering |
| `location/LocationEngine.kt` | Fused Location, native `GPS_PROVIDER`, `GnssStatus`, and sensor compass updates |
| `maps/ReverseGeocoder.kt` | Google Geocoding API, Android GMS `Geocoder`, and Nominatim fallback |
| `maps/MapTileProvider.kt` | Google Static Maps, 3x3 Web Mercator tile stitching, offline grid fallback, and memory LRU cache |
| `stamp/MultiFrameFusionEngine.kt` | Lucky-frame selection, sub-pixel 2D alignment, and ghost-rejected burst merging |
| `stamp/HdrFusionProcessor.kt` | Highlight-safe tone mapping, Retinex shadow recovery, and edge sharpening |
| `stamp/PhotoStampProcessor.kt` | EXIF upright orientation, aspect crop, tone pass, stamp rendering, and `MediaStore` write |
| `stamp/StampCardRenderer.kt` | Shared Canvas stamp card renderer for Settings preview, photos, and videos |
| `ui/components/LiquidGlass.kt` | Cached glass surface modifiers and spring animation tokens |
| `ui/screens/` | Viewfinder HUD, zoom controls, Settings, Location Inspector, and Gallery screens |

---

## Building from Source

1. **Prerequisites**: Android Studio or JDK 17–21 with Android SDK Platform 36.
2. **Configure `local.properties`** in the project root:
   ```properties
   sdk.dir=YOUR_ANDROID_SDK_PATH
   # Optional: Google Static Maps & Geocoding API key
   # MAPS_API_KEY=YOUR_GOOGLE_MAPS_API_KEY
   ```
   If `MAPS_API_KEY` is omitted, GeoLens falls back to Android's platform geocoder and public tile providers.
3. **Run tests and build Debug APK**:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
4. **Release signing (optional)**: Provide `GEOLENS_STORE_FILE`, `GEOLENS_STORE_PASSWORD`, `GEOLENS_KEY_ALIAS`, and `GEOLENS_KEY_PASSWORD` in `local.properties` or environment variables, then run:
   ```bash
   ./gradlew :app:assembleRelease
   ```
