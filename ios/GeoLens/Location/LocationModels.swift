import Foundation

enum MapTypeOption: String, CaseIterable, Codable, Identifiable {
    case normal = "NORMAL"
    case satellite = "SATELLITE"
    case hybrid = "HYBRID"
    case terrain = "TERRAIN"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .normal: return "Street"
        case .satellite: return "Satellite"
        case .hybrid: return "Hybrid"
        case .terrain: return "Terrain"
        }
    }

    var shortCode: String {
        switch self {
        case .normal: return "STR"
        case .satellite: return "SAT"
        case .hybrid: return "HYB"
        case .terrain: return "TER"
        }
    }

    var googleStaticParam: String {
        switch self {
        case .normal: return "roadmap"
        case .satellite: return "satellite"
        case .hybrid: return "hybrid"
        case .terrain: return "terrain"
        }
    }
}

enum CoordFormatOption: String, CaseIterable, Codable, Identifiable {
    case decimal = "DECIMAL"
    case dms = "DMS"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .decimal: return "Decimal (DD)"
        case .dms: return "Deg Min Sec (DMS)"
        }
    }
}

enum StampTemplate: String, CaseIterable, Codable, Identifiable {
    case darkGlass = "DARK_GLASS"
    case lightCard = "LIGHT_CARD"
    case minimalBar = "MINIMAL_BAR"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .darkGlass: return "Dark Glass"
        case .lightCard: return "Light Card"
        case .minimalBar: return "Compact Bar"
        }
    }
}

enum PhotoResolutionOption: String, CaseIterable, Codable, Identifiable {
    case max = "MAX"
    case mp12 = "MP_12"
    case mp8 = "MP_8"
    case mp4 = "MP_4"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .max: return "Maximum (Full Sensor)"
        case .mp12: return "High (12 MP • 4000×3000)"
        case .mp8: return "Standard (8 MP • 3264×2448)"
        case .mp4: return "Compact (4 MP • 2304×1728)"
        }
    }

    var shortLabel: String {
        switch self {
        case .max: return "Max"
        case .mp12: return "12 MP"
        case .mp8: return "8 MP"
        case .mp4: return "4 MP"
        }
    }

    var maxLongEdge: CGFloat? {
        switch self {
        case .max: return nil
        case .mp12: return 4000
        case .mp8: return 3264
        case .mp4: return 2304
        }
    }
}

enum VideoResolutionOption: String, CaseIterable, Codable, Identifiable {
    case uhd4K = "UHD_4K"
    case fhd1080p = "FHD_1080P"
    case hd720p = "HD_720P"
    case sd480p = "SD_480P"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .uhd4K: return "4K UHD (2160p)"
        case .fhd1080p: return "Full HD (1080p)"
        case .hd720p: return "HD (720p)"
        case .sd480p: return "SD (480p)"
        }
    }

    var shortLabel: String {
        switch self {
        case .uhd4K: return "4K"
        case .fhd1080p: return "1080p"
        case .hd720p: return "720p"
        case .sd480p: return "480p"
        }
    }

    var longEdgePixels: Int {
        switch self {
        case .uhd4K: return 3840
        case .fhd1080p: return 1920
        case .hd720p: return 1280
        case .sd480p: return 854
        }
    }

    var shortEdgePixels: Int {
        switch self {
        case .uhd4K: return 2160
        case .fhd1080p: return 1080
        case .hd720p: return 720
        case .sd480p: return 480
        }
    }
}

enum AspectRatioOption: String, CaseIterable, Codable, Identifiable {
    case ratio3x4 = "RATIO_3_4"
    case ratio9x16 = "RATIO_9_16"
    case ratio1x1 = "RATIO_1_1"
    case full = "FULL"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ratio3x4: return "3:4 Standard"
        case .ratio9x16: return "9:16 Wide"
        case .ratio1x1: return "1:1 Square"
        case .full: return "Full Screen"
        }
    }

    var shortLabel: String {
        switch self {
        case .ratio3x4: return "3:4"
        case .ratio9x16: return "9:16"
        case .ratio1x1: return "1:1"
        case .full: return "Full"
        }
    }

    var targetPortraitAspect: CGFloat? {
        switch self {
        case .ratio3x4: return 3.0 / 4.0
        case .ratio9x16: return 9.0 / 16.0
        case .ratio1x1: return 1.0
        case .full: return nil
        }
    }
}

enum VideoFpsOption: String, CaseIterable, Codable, Identifiable {
    case auto = "AUTO"
    case fps24 = "FPS_24"
    case fps30 = "FPS_30"
    case fps60 = "FPS_60"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .auto: return "Auto"
        case .fps24: return "24 fps (Cinema)"
        case .fps30: return "30 fps (Standard)"
        case .fps60: return "60 fps (Smooth)"
        }
    }

    var shortLabel: String {
        switch self {
        case .auto: return "Auto"
        case .fps24: return "24p"
        case .fps30: return "30p"
        case .fps60: return "60p"
        }
    }

    var targetFps: Int {
        switch self {
        case .auto: return 0
        case .fps24: return 24
        case .fps30: return 30
        case .fps60: return 60
        }
    }
}

enum CaptureQualityMode: String, CaseIterable, Codable, Identifiable {
    case proMultiFrame = "PRO_MULTI_FRAME"
    case smartHdr = "OEM_EXTENSIONS"
    case fastHq = "FAST_HQ_STILL"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .proMultiFrame: return "Deep Quality ISP (Default)"
        case .smartHdr: return "Apple Smart HDR & Tone"
        case .fastHq: return "Fast Instant Shutter"
        }
    }
}

enum CaptureMode: String, CaseIterable {
    case photo = "PHOTO"
    case video = "VIDEO"
}

enum FlashSetting: String {
    case off = "OFF"
    case on = "ON"
    case auto = "AUTO"
}

struct AddressDetails: Equatable {
    var title: String = "Locating..."
    var fullAddress: String = "Waiting for GPS & map lookup..."
    var city: String = ""
    var state: String = ""
    var country: String = ""
    var postalCode: String = ""
    var plusCode: String = ""
    var source: String = "Pending"
}

struct LocationSnapshot: Equatable {
    var latitude: Double? = nil
    var longitude: Double? = nil
    var altitudeMeters: Double? = nil
    var accuracyMeters: Float? = nil
    var speedMps: Float? = nil
    var bearingDegrees: Float? = nil
    var compassDegrees: Float? = nil
    var provider: String = "Acquiring GPS..."
    var address: AddressDetails = AddressDetails()
    var timestamp: Date = Date()
    var isLiveFix: Bool = false

    var hasCoordinates: Bool {
        latitude != nil && longitude != nil
    }

    var effectiveBearing: Float? {
        compassDegrees ?? bearingDegrees
    }
}

struct StampConfig: Codable, Equatable {
    var template: StampTemplate = .darkGlass
    var mapType: MapTypeOption = .satellite
    var coordFormat: CoordFormatOption = .dms
    var photoResolution: PhotoResolutionOption = .max
    var videoResolution: VideoResolutionOption = .fhd1080p
    var aspectRatio: AspectRatioOption = .ratio3x4
    var videoFps: VideoFpsOption = .auto
    var captureQualityMode: CaptureQualityMode = .proMultiFrame
    var hdrEnabled: Bool = false
    var showMapThumbnail: Bool = true
    var showAddress: Bool = true
    var showCoordinates: Bool = true
    var showPlusCode: Bool = true
    var showTimestamp: Bool = true
    var showAltitudeAndAccuracy: Bool = true
    var showCompassAndSpeed: Bool = true
    var customNote: String = ""
    var runtimeGoogleApiKey: String = ""
}

@MainActor
final class StampConfigStore: ObservableObject {
    @Published var config: StampConfig {
        didSet {
            save(config)
        }
    }

    private let defaultsKey = "geolens_ios_stamp_config_v1"

    init() {
        if let data = UserDefaults.standard.data(forKey: defaultsKey),
           let decoded = try? JSONDecoder().decode(StampConfig.self, from: data) {
            self.config = decoded
        } else {
            self.config = StampConfig()
        }
    }

    func update(_ transform: (inout StampConfig) -> Void) {
        var copy = config
        transform(&copy)
        config = copy
    }

    private func save(_ value: StampConfig) {
        if let encoded = try? JSONEncoder().encode(value) {
            UserDefaults.standard.set(encoded, forKey: defaultsKey)
        }
    }
}
