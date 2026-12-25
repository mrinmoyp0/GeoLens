import Foundation
import AVFoundation
import CoreImage
import CoreMedia
import UIKit

final class VideoRecorderPipeline: @unchecked Sendable {
    private let ciContext = CIContext(options: [
        .workingColorSpace: CGColorSpaceCreateDeviceRGB(),
        .outputColorSpace: CGColorSpaceCreateDeviceRGB()
    ])
    private let rgbColorSpace = CGColorSpaceCreateDeviceRGB()
    private let writerQueue = DispatchQueue(label: "com.geolens.videoWriter", qos: .userInitiated)

    private var assetWriter: AVAssetWriter?
    private var videoInput: AVAssetWriterInput?
    private var audioInput: AVAssetWriterInput?
    private var pixelBufferAdaptor: AVAssetWriterInputPixelBufferAdaptor?
    private var hasStartedSession = false
    private var isStopping = false
    private var outputUrl: URL?
    private var videoSize: CGSize = .zero

    // Stamp provider read safely on writerQueue
    private let stateLock = NSLock()
    private var currentSnapshot = LocationSnapshot()
    private var currentMapImage: UIImage?
    private var currentConfig = StampConfig()

    // Cached rendered overlay for 1 Hz / state updates
    private var cachedSecondKey: Int = -1
    private var cachedCardCI: CIImage?

    func updateStampState(snapshot: LocationSnapshot, mapImage: UIImage?, config: StampConfig) {
        stateLock.lock()
        currentSnapshot = snapshot
        currentMapImage = mapImage
        currentConfig = config
        stateLock.unlock()
    }

    func startRecording(
        videoDimensions: CMVideoDimensions,
        includeAudio: Bool,
        location: LocationSnapshot,
        completion: @escaping @Sendable (Result<Void, Error>) -> Void
    ) {
        writerQueue.async {
            do {
                let tempUrl = FileManager.default.temporaryDirectory
                    .appendingPathComponent("geolens_rec_\(Int(Date().timeIntervalSince1970 * 1000)).mp4")
                if FileManager.default.fileExists(atPath: tempUrl.path) {
                    try FileManager.default.removeItem(at: tempUrl)
                }

                let writer = try AVAssetWriter(outputURL: tempUrl, fileType: .mp4)
                writer.shouldOptimizeForNetworkUse = true

                // Embed ISO-6709 GPS metadata directly inside MP4 container
                if let lat = location.latitude, let lon = location.longitude {
                    let item = AVMutableMetadataItem()
                    item.keySpace = .common
                    item.key = AVMetadataKey.commonKeyLocation as NSString
                    let altText = location.altitudeMeters.map {
                        String(format: "%+.2f", locale: Locale(identifier: "en_US_POSIX"), $0)
                    } ?? ""
                    item.value = String(
                        format: "%+09.5f%+010.5f%@/",
                        locale: Locale(identifier: "en_US_POSIX"),
                        lat,
                        lon,
                        altText
                    ) as NSString
                    item.dataType = kCMMetadataBaseDataType_UTF8 as String
                    writer.metadata = [item]
                }

                let width = max(2, Int(videoDimensions.width) & ~1)
                let height = max(2, Int(videoDimensions.height) & ~1)
                let bitRate = max(3_500_000, width * height * 5)

                let videoSettings: [String: Any] = [
                    AVVideoCodecKey: AVVideoCodecType.h264,
                    AVVideoWidthKey: width,
                    AVVideoHeightKey: height,
                    AVVideoCompressionPropertiesKey: [
                        AVVideoAverageBitRateKey: bitRate,
                        AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel
                    ]
                ]
                let vInput = AVAssetWriterInput(mediaType: .video, outputSettings: videoSettings)
                vInput.expectsMediaDataInRealTime = true

                let adaptor = AVAssetWriterInputPixelBufferAdaptor(
                    assetWriterInput: vInput,
                    sourcePixelBufferAttributes: [
                        kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
                        kCVPixelBufferWidthKey as String: width,
                        kCVPixelBufferHeightKey as String: height
                    ]
                )
                guard writer.canAdd(vInput) else {
                    throw NSError(domain: "GeoLens", code: -1, userInfo: [NSLocalizedDescriptionKey: "Cannot attach video input"])
                }
                writer.add(vInput)

                var aInput: AVAssetWriterInput?
                if includeAudio {
                    let audioSettings: [String: Any] = [
                        AVFormatIDKey: kAudioFormatMPEG4AAC,
                        AVSampleRateKey: 44100,
                        AVNumberOfChannelsKey: 1,
                        AVEncoderBitRateKey: 96000
                    ]
                    let input = AVAssetWriterInput(mediaType: .audio, outputSettings: audioSettings)
                    input.expectsMediaDataInRealTime = true
                    if writer.canAdd(input) {
                        writer.add(input)
                        aInput = input
                    }
                }

                guard writer.startWriting() else {
                    throw writer.error ?? NSError(domain: "GeoLens", code: -2, userInfo: [NSLocalizedDescriptionKey: "Writer start failed"])
                }

                self.assetWriter = writer
                self.videoInput = vInput
                self.audioInput = aInput
                self.pixelBufferAdaptor = adaptor
                self.outputUrl = tempUrl
                self.videoSize = CGSize(width: width, height: height)
                self.hasStartedSession = false
                self.isStopping = false
                self.cachedSecondKey = -1
                self.cachedCardCI = nil
                completion(.success(()))
            } catch {
                completion(.failure(error))
            }
        }
    }

    func appendVideoSampleBuffer(_ sampleBuffer: CMSampleBuffer) {
        writerQueue.async {
            guard !self.isStopping,
                  let writer = self.assetWriter,
                  let vInput = self.videoInput,
                  let adaptor = self.pixelBufferAdaptor,
                  writer.status == .writing,
                  let srcBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
                return
            }

            let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
            if !self.hasStartedSession {
                writer.startSession(atSourceTime: pts)
                self.hasStartedSession = true
            }
            guard vInput.isReadyForMoreMediaData else { return }

            let baseCI = CIImage(cvPixelBuffer: srcBuffer)
            let frameExtent = CGRect(origin: .zero, size: self.videoSize)

            guard let pool = adaptor.pixelBufferPool else { return }
            var outBuffer: CVPixelBuffer?
            CVPixelBufferPoolCreatePixelBuffer(nil, pool, &outBuffer)
            guard let targetBuffer = outBuffer else { return }

            let outputCI: CIImage
            if let overlay = self.resolveOverlayCI(forSize: self.videoSize) {
                outputCI = overlay.composited(over: baseCI)
            } else {
                outputCI = baseCI
            }

            self.ciContext.render(outputCI, to: targetBuffer, bounds: frameExtent, colorSpace: self.rgbColorSpace)
            adaptor.append(targetBuffer, withPresentationTime: pts)
        }
    }

    func appendAudioSampleBuffer(_ sampleBuffer: CMSampleBuffer) {
        writerQueue.async {
            guard !self.isStopping,
                  self.hasStartedSession,
                  let writer = self.assetWriter,
                  let aInput = self.audioInput,
                  writer.status == .writing,
                  aInput.isReadyForMoreMediaData else {
                return
            }
            aInput.append(sampleBuffer)
        }
    }

    func stopRecording(completion: @escaping @Sendable (Result<URL, Error>) -> Void) {
        writerQueue.async {
            self.isStopping = true
            guard let writer = self.assetWriter, let tempUrl = self.outputUrl else {
                completion(.failure(NSError(domain: "GeoLens", code: -3, userInfo: [NSLocalizedDescriptionKey: "No active recording"])))
                return
            }

            self.videoInput?.markAsFinished()
            self.audioInput?.markAsFinished()

            if !self.hasStartedSession {
                writer.cancelWriting()
                self.cleanupWriter()
                completion(.failure(NSError(domain: "GeoLens", code: -4, userInfo: [NSLocalizedDescriptionKey: "Recording stopped before first frame"])))
                return
            }

            writer.finishWriting { [weak self] in
                let err = writer.error
                self?.cleanupWriter()
                if let err {
                    completion(.failure(err))
                } else {
                    completion(.success(tempUrl))
                }
            }
        }
    }

    private func cleanupWriter() {
        assetWriter = nil
        videoInput = nil
        audioInput = nil
        pixelBufferAdaptor = nil
        outputUrl = nil
        hasStartedSession = false
        cachedCardCI = nil
        cachedSecondKey = -1
    }

    private func resolveOverlayCI(forSize size: CGSize) -> CIImage? {
        stateLock.lock()
        var snap = currentSnapshot
        let mapImg = currentMapImage
        let cfg = currentConfig
        stateLock.unlock()

        let nowSec = Int(Date().timeIntervalSince1970)
        if nowSec == cachedSecondKey, let cachedCardCI {
            return cachedCardCI
        }

        snap.timestamp = Date()
        guard let rendered = StampCardRenderer.renderOverlayCard(
            frameSize: size,
            snapshot: snap,
            mapImage: mapImg,
            config: cfg
        ),
        let cgCard = rendered.image.cgImage else {
            return cachedCardCI
        }

        // Convert UIKit top-left coordinates to CoreImage bottom-left coordinates
        let ciY = size.height - rendered.cardFrame.maxY
        let rawCI = CIImage(cgImage: cgCard)
        let positioned = rawCI.transformed(by: CGAffineTransform(translationX: rendered.cardFrame.origin.x, y: ciY))
        cachedSecondKey = nowSec
        cachedCardCI = positioned
        return positioned
    }
}
