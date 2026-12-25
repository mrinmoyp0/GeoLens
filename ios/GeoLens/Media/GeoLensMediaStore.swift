import Foundation
import UIKit
import Photos
import AVFoundation

struct CapturedMediaItem: Identifiable, Equatable {
    let url: URL
    let displayName: String
    let isVideo: Bool
    let createdAt: Date
    let fileSizeBytes: Int64
    let durationSeconds: Double

    var id: String { url.path }
}

@MainActor
final class GeoLensMediaStore: ObservableObject {
    @Published private(set) var items: [CapturedMediaItem] = []

    static var mediaDirectory: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let dir = docs.appendingPathComponent("GeoLensMedia", isDirectory: true)
        if !FileManager.default.fileExists(atPath: dir.path) {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        return dir
    }

    init() {
        reload()
    }

    func reload() {
        let dir = Self.mediaDirectory
        let keys: [URLResourceKey] = [.creationDateKey, .fileSizeKey]
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: dir,
            includingPropertiesForKeys: keys,
            options: [.skipsHiddenFiles]
        ) else {
            items = []
            return
        }

        let loaded: [CapturedMediaItem] = urls.compactMap { url in
            let ext = url.pathExtension.lowercased()
            guard ext == "jpg" || ext == "jpeg" || ext == "mp4" || ext == "mov" else { return nil }
            let vals = try? url.resourceValues(forKeys: Set(keys))
            let isVid = ext == "mp4" || ext == "mov"
            return CapturedMediaItem(
                url: url,
                displayName: url.lastPathComponent,
                isVideo: isVid,
                createdAt: vals?.creationDate ?? Date.distantPast,
                fileSizeBytes: Int64(vals?.fileSize ?? 0),
                durationSeconds: 0
            )
        }.sorted { $0.createdAt > $1.createdAt }

        items = loaded
    }

    func saveJpegData(_ data: Data) -> URL? {
        let stamp = Self.filenameTimestamp()
        let url = Self.mediaDirectory.appendingPathComponent("GEOLENS_IMG_\(stamp).jpg")
        do {
            try data.write(to: url, options: .atomic)
            saveToPhotoLibrary(imageData: data)
            reload()
            return url
        } catch {
            return nil
        }
    }

    func registerSavedVideo(at tempUrl: URL) -> URL? {
        let stamp = Self.filenameTimestamp()
        let destUrl = Self.mediaDirectory.appendingPathComponent("GEOLENS_VID_\(stamp).mp4")
        do {
            if FileManager.default.fileExists(atPath: destUrl.path) {
                try FileManager.default.removeItem(at: destUrl)
            }
            try FileManager.default.moveItem(at: tempUrl, to: destUrl)
            saveVideoToPhotoLibrary(url: destUrl)
            reload()
            return destUrl
        } catch {
            return nil
        }
    }

    func deleteItem(_ item: CapturedMediaItem) {
        try? FileManager.default.removeItem(at: item.url)
        reload()
    }

    private func saveToPhotoLibrary(imageData: Data) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else { return }
            PHPhotoLibrary.shared().performChanges {
                let req = PHAssetCreationRequest.forAsset()
                req.addResource(with: .photo, data: imageData, options: nil)
            }
        }
    }

    private func saveVideoToPhotoLibrary(url: URL) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else { return }
            PHPhotoLibrary.shared().performChanges {
                let req = PHAssetCreationRequest.forAsset()
                req.addResource(with: .video, fileURL: url, options: nil)
            }
        }
    }

    private static func filenameTimestamp() -> String {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyyMMdd_HHmmss_SSS"
        return df.string(from: Date())
    }
}
