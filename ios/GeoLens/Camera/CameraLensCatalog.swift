import Foundation
@preconcurrency import AVFoundation

enum LensRole: String, Equatable {
    case ultraWide = "ULTRA_WIDE"
    case primary = "PRIMARY"
    case telephoto = "TELEPHOTO"
    case front = "FRONT"
}

struct CameraLensStop: Identifiable, Equatable {
    let id: String
    let role: LensRole
    let nominalUserZoom: CGFloat
    let hardwareZoomFactor: CGFloat
    let displayLabel: String

    var detailLabel: String {
        switch role {
        case .ultraWide: return "Ultra-Wide 13mm"
        case .primary: return "Primary Wide 24mm"
        case .telephoto: return "Telephoto \(displayLabel)"
        case .front: return "Front TrueDepth"
        }
    }
}

enum ZoomScaleMath {
    static func zoomToFraction(zoom: CGFloat, minZoom: CGFloat, maxZoom: CGFloat) -> CGFloat {
        let lo = max(0.2, minZoom)
        let hi = max(lo + 0.05, maxZoom)
        let clamped = min(max(zoom, lo), hi)
        return min(max(log(clamped / lo) / log(hi / lo), 0), 1)
    }

    static func fractionToZoom(fraction: CGFloat, minZoom: CGFloat, maxZoom: CGFloat) -> CGFloat {
        let lo = max(0.2, minZoom)
        let hi = max(lo + 0.05, maxZoom)
        let t = min(max(fraction, 0), 1)
        return min(max(lo * pow(hi / lo, t), lo), hi)
    }

    static func formatZoomLabel(_ userZoom: CGFloat) -> String {
        if abs(userZoom - userZoom.rounded()) < 0.06 {
            return "\(Int(userZoom.rounded()))x"
        }
        return String(format: "%.1fx", locale: Locale(identifier: "en_US_POSIX"), userZoom)
    }
}

struct BackCameraConfiguration {
    let captureDevice: AVCaptureDevice?
    let primaryHardwareFactor: CGFloat
    let minUserZoom: CGFloat
    let maxUserZoom: CGFloat
    let lensStops: [CameraLensStop]
}

enum CameraLensCatalog {
    static func discoverBackConfiguration() -> BackCameraConfiguration {
        let virtualTypes: [AVCaptureDevice.DeviceType] = [
            .builtInTripleCamera,
            .builtInDualWideCamera,
            .builtInDualCamera,
            .builtInWideAngleCamera,
            .builtInUltraWideCamera,
            .builtInTelephotoCamera
        ]
        let session = AVCaptureDevice.DiscoverySession(
            deviceTypes: virtualTypes,
            mediaType: .video,
            position: .back
        )

        guard let device = session.devices.first else {
            return BackCameraConfiguration(
                captureDevice: nil,
                primaryHardwareFactor: 1.0,
                minUserZoom: 1.0,
                maxUserZoom: 5.0,
                lensStops: [
                    CameraLensStop(id: "primary", role: .primary, nominalUserZoom: 1.0, hardwareZoomFactor: 1.0, displayLabel: "1x")
                ]
            )
        }

        let constituents = device.constituentDevices
        let switchFactors = device.virtualDeviceSwitchOverVideoZoomFactors.map { CGFloat(truncating: $0) }

        var primaryHw: CGFloat = 1.0
        var stops: [CameraLensStop] = []

        if constituents.count > 1 && switchFactors.count >= constituents.count - 1 {
            // Find which index corresponds to the wide-angle (1x) camera
            let wideIdx = constituents.firstIndex(where: { $0.deviceType == .builtInWideAngleCamera }) ?? 0
            primaryHw = wideIdx == 0 ? 1.0 : switchFactors[wideIdx - 1]

            for (idx, sub) in constituents.enumerated() {
                let hwFactor: CGFloat = idx == 0 ? 1.0 : switchFactors[idx - 1]
                let userZoom = hwFactor / primaryHw
                let role: LensRole
                switch sub.deviceType {
                case .builtInUltraWideCamera: role = .ultraWide
                case .builtInTelephotoCamera: role = .telephoto
                default: role = .primary
                }
                let roundedLabel = role == .primary ? "1x" : ZoomScaleMath.formatZoomLabel(userZoom)
                stops.append(CameraLensStop(
                    id: "\(role.rawValue)_\(idx)",
                    role: role,
                    nominalUserZoom: userZoom,
                    hardwareZoomFactor: hwFactor,
                    displayLabel: roundedLabel
                ))
            }

            // Include a 2x sensor-crop stop on devices with 1x and >=3x optical tele (matching iPhone/Android UI)
            if !stops.contains(where: { abs($0.nominalUserZoom - 2.0) < 0.25 }) {
                let twoXHw = primaryHw * 2.0
                if twoXHw <= device.activeFormat.videoMaxZoomFactor {
                    stops.append(CameraLensStop(
                        id: "digital_2x",
                        role: .primary,
                        nominalUserZoom: 2.0,
                        hardwareZoomFactor: twoXHw,
                        displayLabel: "2x"
                    ))
                }
            }
        } else {
            stops = [
                CameraLensStop(id: "primary", role: .primary, nominalUserZoom: 1.0, hardwareZoomFactor: 1.0, displayLabel: "1x"),
                CameraLensStop(id: "digital_2x", role: .primary, nominalUserZoom: 2.0, hardwareZoomFactor: 2.0, displayLabel: "2x")
            ]
        }

        let sortedStops = stops.sorted { $0.nominalUserZoom < $1.nominalUserZoom }
        let minUser = max(0.5, CGFloat(device.minAvailableVideoZoomFactor) / primaryHw)
        let capMax = min(15.0, CGFloat(device.activeFormat.videoMaxZoomFactor) / primaryHw)
        return BackCameraConfiguration(
            captureDevice: device,
            primaryHardwareFactor: primaryHw,
            minUserZoom: minUser,
            maxUserZoom: max(2.0, capMax),
            lensStops: sortedStops
        )
    }

    static func discoverFrontDevice() -> AVCaptureDevice? {
        AVCaptureDevice.DiscoverySession(
            deviceTypes: [.builtInWideAngleCamera],
            mediaType: .video,
            position: .front
        ).devices.first
    }
}
