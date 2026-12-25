# GeoLens for iOS

Native SwiftUI / AVFoundation implementation of **GeoLens** (`com.geolens.camera`) for iPhone and iPad (iOS 16.0+), built automatically via GitHub Actions alongside Android in the [`GeoLens`](https://github.com/mrinmoyp0/GeoLens) repository.

> Looking for Android? Go back to the main [GeoLens Android README](../README.md) or [Android Releases](https://github.com/mrinmoyp0/GeoLens/releases/latest).

---

## Download iOS App (`.ipa`)

> **Latest iOS Release (`ios-v1.0.0`)** — iOS 16.0+ (iPhone & iPad):
>
> **[Download GeoLens-iOS.ipa](https://github.com/mrinmoyp0/GeoLens/releases/download/ios-v1.0.0/GeoLens-iOS.ipa)**  
> View iOS release notes & checksums on the [iOS Release Page](https://github.com/mrinmoyp0/GeoLens/releases/tag/ios-v1.0.0).

---

## How to Install on Your iPhone (Without a Paid Apple Developer Account)

Unlike Android `.apk` files, iOS does not allow installing unsigned `.ipa` binaries directly from Safari. Choose any option below to sign and install `GeoLens-iOS.ipa` using a **free Apple ID**:

### Option A: Sideloadly (Windows or macOS)
1. Download **[GeoLens-iOS.ipa](https://github.com/mrinmoyp0/GeoLens/releases/download/ios-v1.0.0/GeoLens-iOS.ipa)** and install [Sideloadly](https://sideloadly.io/) on your PC or Mac.
2. Connect your iPhone via USB, drag `GeoLens-iOS.ipa` into Sideloadly, enter your Apple ID, and click **Start**.
3. On your iPhone, go to **Settings -> General -> VPN & Device Management -> Apple Development**, and tap **Trust**.

### Option B: AltStore / SideStore (iPhone + Auto-Refresh)
1. Set up [AltStore](https://altstore.io/) or [SideStore](https://sidestore.io/) on your iPhone.
2. Download `GeoLens-iOS.ipa` in Safari and open it inside AltStore / SideStore to sign and install.

> **Note on Free Apple IDs:** Apple limits free personal signing certificates to **7 days** (re-sign / refresh takes one tap in AltStore/SideStore/Sideloadly and keeps all photos and settings intact). With a paid Apple Developer membership (\$99/year), you can install via TestFlight or permanent Ad-Hoc signing with no 7-day expiry.

### Option C: Build & Run Directly in Xcode (macOS)
1. Clone this repository on a Mac with Xcode installed and [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`):
   ```bash
   git clone https://github.com/mrinmoyp0/GeoLens.git
   cd GeoLens/ios
   xcodegen generate
   open GeoLens.xcodeproj
   ```
2. Select the **GeoLens** target -> **Signing & Capabilities** -> pick your Apple ID **Team** -> choose your connected iPhone -> press **Run (`Cmd+R`)**.

---

## Features Matching GeoLens Android

- **Multi-Lens Camera Engine (`CameraLensCatalog.swift`)**: Auto-detects Ultra-Wide, Wide (`1x`), Telephoto (`2x`/`3x`/`5x`), and Front TrueDepth lenses with logarithmic pinch/slider zoom switching.
- **Framing, EV & HDR Controls (`CameraScreen.swift`)**: Aspect ratios (`3:4` default, `9:16`, `1:1`, `Full`), tap-to-focus with vertical Exposure (`EV`) sun slider, Flash (`Off`/`On`/`Auto`), Photo/Video resolutions (`Max`/`12 MP`/`8 MP`/`4 MP`, `4K`/`1080p`/`720p`/`480p`), and Video FPS (`Auto`/`24p`/`30p`/`60p`).
- **Live GPS & Satellite Stamp Cards (`StampCardRenderer.swift`, `BottomGpsStampCard.swift`)**: `Dark Glass`, `Light Card`, and `Compact Bar` styles supporting `DMS` (default) & Decimal coordinates, Apple `CLGeocoder` + Google Maps API + Nominatim street address resolution, Plus Codes, compass heading, altitude, speed, timestamp, and custom notes.
- **Embedded EXIF & Video Metadata (`ExifMetadataWriter.swift`, `VideoRecorderPipeline.swift`)**: Photos stamp the location card onto high-quality JPEGs with full EXIF GPS dictionaries; videos composite the live GPS card onto every frame via CoreImage/`AVAssetWriter` with ISO-6709 GPS metadata and save directly to iOS **Photos** plus the in-app Gallery.

---

## Project Layout (`ios/`)

| Path | Responsibility |
|---|---|
| `project.yml` | XcodeGen target, Info.plist permissions, and deployment configuration (iOS 16.0+) |
| `GeoLens/App/GeoLensApp.swift` | SwiftUI app entry point and shared state containers |
| `GeoLens/Camera/` | Multi-lens catalog, `AVCaptureSession` controller, and `AVAssetWriter` video stamp pipeline |
| `GeoLens/Location/` | `CLLocationManager` GPS/compass engine, DMS/Decimal formatter, and Plus Code encoder |
| `GeoLens/Maps/` | Web Mercator 3x3 tile stitcher, Google Static Maps, Apple `MKMapSnapshotter`, and offline radar tile |
| `GeoLens/Stamp/` | CoreImage tone/aspect processor, `StampCardRenderer`, and ImageIO EXIF GPS writer |
| `GeoLens/Media/` | Photo Library (`PHPhotoLibrary`) & local capture gallery storage |
| `GeoLens/UI/` | Portrait/Landscape camera HUD, zoom ruler, translucent glass controls, Gallery, Location Inspector, and Settings |
| `GeoLensTests/` | XCTest suite covering coordinate math, Plus Codes, Web Mercator tiles, zoom curves, and stamp rendering |
