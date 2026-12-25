import Foundation
import AVFoundation
import UIKit

@MainActor
final class NativeCameraController: NSObject, ObservableObject {
    @Published private(set) var lensFacing: AVCaptureDevice.Position = .back
    @Published private(set) var captureMode: CaptureMode = .photo
    @Published private(set) var flashSetting: FlashSetting = .off
    @Published private(set) var effectiveZoom: CGFloat = 1.0
    @Published private(set) var minUserZoom: CGFloat = 0.5
    @Published private(set) var maxUserZoom: CGFloat = 10.0
    @Published private(set) var lensStops: [CameraLensStop] = []
    @Published private(set) var activeLensLabel: String = "Wide"
    @Published private(set) var hasFlash: Bool = false
    @Published private(set) var isRecording: Bool = false
    @Published private(set) var recordingDurationSec: Int = 0
    @Published private(set) var processingPhotoCount: Int = 0
    @Published private(set) var exposureBias: Float = 0.0
    @Published private(set) var minExposureBias: Float = -2.0
    @Published private(set) var maxExposureBias: Float = 2.0
    @Published private(set) var isAuthorized: Bool = false
    @Published var errorMessage: String? = nil

    let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "com.geolens.cameraSession", qos: .userInitiated)

    private var videoInput: AVCaptureDeviceInput?
    private var audioInput: AVCaptureDeviceInput?
    private var photoOutput = AVCapturePhotoOutput()
    private var videoDataOutput = AVCaptureVideoDataOutput()
    private var audioDataOutput = AVCaptureAudioDataOutput()
    private var activeDevice: AVCaptureDevice?

    private var backConfig = BackCameraConfiguration(
        captureDevice: nil,
        primaryHardwareFactor: 1.0,
        minUserZoom: 1.0,
        maxUserZoom: 5.0,
        lensStops: []
    )
    private var frontDevice: AVCaptureDevice?
    private var currentConfig = StampConfig()
    private var currentOrientationDeg: Int = 0
    private var recordingTimer: Timer?
    private let videoPipeline = VideoRecorderPipeline()
    private var photoCaptureDelegate: PhotoCaptureContinuationHolder?

    private var latestSnapshot = LocationSnapshot()
    private var latestMapImage: UIImage?

    override init() {
        super.init()
        backConfig = CameraLensCatalog.discoverBackConfiguration()
        frontDevice = CameraLensCatalog.discoverFrontDevice()
        applyDeviceMetrics(for: .back)
    }

    func updateStampState(snapshot: LocationSnapshot, mapImage: UIImage?, config: StampConfig) {
        latestSnapshot = snapshot
        latestMapImage = mapImage
        currentConfig = config
        videoPipeline.updateStampState(snapshot: snapshot, mapImage: mapImage, config: config)
    }

    func updatePhysicalOrientation(degrees: Int) {
        currentOrientationDeg = degrees
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if let conn = self.videoDataOutput.connection(with: .video), conn.isVideoOrientationSupported {
                conn.videoOrientation = self.avOrientation(for: degrees)
            }
        }
    }

    func requestPermissionsAndStart() {
        let camStatus = AVCaptureDevice.authorizationStatus(for: .video)
        if camStatus == .authorized {
            isAuthorized = true
            AVCaptureDevice.requestAccess(for: .audio) { _ in }
            configureSession(config: currentConfig)
        } else if camStatus == .notDetermined {
            AVCaptureDevice.requestAccess(for: .video) { granted in
                AVCaptureDevice.requestAccess(for: .audio) { _ in }
                Task { @MainActor [weak self] in
                    self?.isAuthorized = granted
                    if granted {
                        self?.configureSession(config: self?.currentConfig ?? StampConfig())
                    } else {
                        self?.errorMessage = "Camera permission is required in iPhone Settings."
                    }
                }
            }
        } else {
            isAuthorized = false
            errorMessage = "Camera access denied. Enable it in iPhone Settings -> GeoLens."
        }
    }

    func stopSession() {
        sessionQueue.async { [weak self] in
            guard let self, self.session.isRunning else { return }
            self.session.stopRunning()
        }
    }

    func setCaptureMode(_ mode: CaptureMode) {
        guard !isRecording, mode != captureMode else { return }
        captureMode = mode
        if mode == .video && flashSetting == .auto {
            flashSetting = .off
        }
        configureSession(config: currentConfig)
    }

    func toggleFacing() {
        guard !isRecording else { return }
        lensFacing = lensFacing == .back ? .front : .back
        configureSession(config: currentConfig)
    }

    func cycleFlash() {
        switch flashSetting {
        case .off: flashSetting = .on
        case .on: flashSetting = captureMode == .photo ? .auto : .off
        case .auto: flashSetting = .off
        }
        applyTorchIfVideo()
    }

    func applyUpdatedConfig(_ config: StampConfig) {
        let needsRebind = config.videoResolution != currentConfig.videoResolution ||
            config.videoFps != currentConfig.videoFps ||
            config.hdrEnabled != currentConfig.hdrEnabled
        currentConfig = config
        if needsRebind && !isRecording && isAuthorized {
            configureSession(config: config)
        }
    }

    func setZoom(userZoom: CGFloat) {
        let clamped = min(max(userZoom, minUserZoom), maxUserZoom)
        effectiveZoom = clamped
        let primaryHw = lensFacing == .back ? backConfig.primaryHardwareFactor : 1.0
        let targetHw = clamped * primaryHw

        sessionQueue.async { [weak self] in
            guard let device = self?.activeDevice else { return }
            let safeHw = min(max(targetHw, CGFloat(device.minAvailableVideoZoomFactor)), CGFloat(device.activeFormat.videoMaxZoomFactor))
            do {
                try device.lockForConfiguration()
                device.videoZoomFactor = safeHw
                device.unlockForConfiguration()
            } catch {}
        }
    }

    func focusAndExpose(atNormalizedPoint pt: CGPoint) {
        sessionQueue.async { [weak self] in
            guard let device = self?.activeDevice else { return }
            do {
                try device.lockForConfiguration()
                if device.isFocusPointOfInterestSupported {
                    device.focusPointOfInterest = pt
                    device.focusMode = .continuousAutoFocus
                }
                if device.isExposurePointOfInterestSupported {
                    device.exposurePointOfInterest = pt
                    device.exposureMode = .continuousAutoExposure
                }
                device.setExposureTargetBias(0.0, completionHandler: nil)
                device.unlockForConfiguration()
                Task { @MainActor [weak self] in
                    self?.exposureBias = 0.0
                }
            } catch {}
        }
    }

    func adjustExposureBias(byNormalizedDelta delta: Float) {
        let span = max(0.5, maxExposureBias - minExposureBias)
        let target = min(max(exposureBias + delta * span, minExposureBias), maxExposureBias)
        exposureBias = target
        sessionQueue.async { [weak self] in
            guard let device = self?.activeDevice else { return }
            do {
                try device.lockForConfiguration()
                device.setExposureTargetBias(target, completionHandler: nil)
                device.unlockForConfiguration()
            } catch {}
        }
    }

    func resetExposureBias() {
        exposureBias = 0.0
        sessionQueue.async { [weak self] in
            guard let device = self?.activeDevice else { return }
            do {
                try device.lockForConfiguration()
                device.setExposureTargetBias(0.0, completionHandler: nil)
                device.unlockForConfiguration()
            } catch {}
        }
    }

    func capturePhoto(
        snapshot: LocationSnapshot,
        mapImage: UIImage?,
        config: StampConfig,
        mediaStore: GeoLensMediaStore,
        onComplete: @escaping (Result<URL, Error>) -> Void
    ) {
        guard isAuthorized else { return }
        let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
        if photoOutput.supportedFlashModes.contains(avFlashMode) {
            settings.flashMode = avFlashMode
        }
        switch config.captureQualityMode {
        case .fastHq:
            settings.photoQualityPrioritization = .speed
        case .proMultiFrame, .smartHdr:
            let maxRaw = photoOutput.maxPhotoQualityPrioritization.rawValue
            let desiredRaw = AVCapturePhotoOutput.QualityPrioritization.quality.rawValue
            settings.photoQualityPrioritization = AVCapturePhotoOutput.QualityPrioritization(rawValue: min(maxRaw, desiredRaw)) ?? .balanced
        }

        let snapCopy = snapshot
        let mapCopy = mapImage
        let cfgCopy = config

        let holder = PhotoCaptureContinuationHolder { [weak self] result in
            switch result {
            case .failure(let err):
                Task { @MainActor [weak self] in
                    self?.errorMessage = err.localizedDescription
                    onComplete(.failure(err))
                }
            case .success(let jpegData):
                Task { @MainActor [weak self] in
                    self?.processingPhotoCount += 1
                }
                DispatchQueue.global(qos: .userInitiated).async {
                    defer {
                        Task { @MainActor [weak self] in
                            self?.processingPhotoCount = max(0, (self?.processingPhotoCount ?? 1) - 1)
                        }
                    }
                    guard let rawImg = UIImage(data: jpegData) else {
                        Task { @MainActor in
                            onComplete(.failure(NSError(domain: "GeoLens", code: -10, userInfo: [NSLocalizedDescriptionKey: "Failed to decode photo"])))
                        }
                        return
                    }
                    let enhanced = HdrFusionProcessor.processImage(
                        rawImg,
                        aspectRatio: cfgCopy.aspectRatio,
                        photoResolution: cfgCopy.photoResolution,
                        hdrEnabled: cfgCopy.hdrEnabled
                    )
                    let stamped = StampCardRenderer.compositeBottomStamp(
                        onto: enhanced,
                        snapshot: snapCopy,
                        mapImage: mapCopy,
                        config: cfgCopy
                    )
                    guard let finalJpeg = ExifMetadataWriter.jpegData(for: stamped, snapshot: snapCopy) else {
                        Task { @MainActor in
                            onComplete(.failure(NSError(domain: "GeoLens", code: -11, userInfo: [NSLocalizedDescriptionKey: "JPEG encode failed"])))
                        }
                        return
                    }
                    Task { @MainActor in
                        if let savedUrl = mediaStore.saveJpegData(finalJpeg) {
                            onComplete(.success(savedUrl))
                        } else {
                            onComplete(.failure(NSError(domain: "GeoLens", code: -12, userInfo: [NSLocalizedDescriptionKey: "File save failed"])))
                        }
                    }
                }
            }
        }
        photoCaptureDelegate = holder

        sessionQueue.async { [weak self] in
            guard let self else { return }
            if let conn = self.photoOutput.connection(with: .video), conn.isVideoOrientationSupported {
                conn.videoOrientation = self.avOrientation(for: self.currentOrientationDeg)
            }
            self.photoOutput.capturePhoto(with: settings, delegate: holder)
        }
    }

    func toggleVideoRecording(
        snapshot: LocationSnapshot,
        mapImage: UIImage?,
        config: StampConfig,
        mediaStore: GeoLensMediaStore,
        onFinished: @escaping (Result<URL, Error>) -> Void
    ) {
        if isRecording {
            recordingTimer?.invalidate()
            recordingTimer = nil
            isRecording = false
            applyTorchIfVideo(forceOff: true)
            videoPipeline.stopRecording { result in
                Task { @MainActor in
                    switch result {
                    case .success(let tempUrl):
                        if let savedUrl = mediaStore.registerSavedVideo(at: tempUrl) {
                            onFinished(.success(savedUrl))
                        } else {
                            onFinished(.failure(NSError(domain: "GeoLens", code: -20, userInfo: [NSLocalizedDescriptionKey: "Could not save recorded video"])))
                        }
                    case .failure(let err):
                        self.errorMessage = err.localizedDescription
                        onFinished(.failure(err))
                    }
                }
            }
            return
        }

        videoPipeline.updateStampState(snapshot: snapshot, mapImage: mapImage, config: config)

        sessionQueue.async { [weak self] in
            guard let self, let device = self.activeDevice else { return }
            let rawDims = CMVideoFormatDescriptionGetDimensions(device.activeFormat.formatDescription)
            let isPortrait = self.currentOrientationDeg == 0 || self.currentOrientationDeg == 180
            let w = isPortrait ? min(rawDims.width, rawDims.height) : max(rawDims.width, rawDims.height)
            let h = isPortrait ? max(rawDims.width, rawDims.height) : min(rawDims.width, rawDims.height)
            let hasAudio = self.audioInput != nil

            self.videoPipeline.startRecording(
                videoDimensions: CMVideoDimensions(width: w, height: h),
                includeAudio: hasAudio,
                location: snapshot
            ) { result in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    switch result {
                    case .success:
                        self.isRecording = true
                        self.recordingDurationSec = 0
                        self.applyTorchIfVideo()
                        self.recordingTimer?.invalidate()
                        self.recordingTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { _ in
                            Task { @MainActor [weak self] in
                                self?.recordingDurationSec += 1
                            }
                        }
                    case .failure(let err):
                        self.errorMessage = err.localizedDescription
                        onFinished(.failure(err))
                    }
                }
            }
        }
    }

    private func applyDeviceMetrics(for facing: AVCaptureDevice.Position) {
        if facing == .back {
            minUserZoom = backConfig.minUserZoom
            maxUserZoom = backConfig.maxUserZoom
            lensStops = backConfig.lensStops
            effectiveZoom = 1.0
            activeLensLabel = backConfig.lensStops.first(where: { $0.role == .primary })?.detailLabel ?? "Primary"
            hasFlash = backConfig.captureDevice?.hasFlash ?? false
        } else {
            minUserZoom = 1.0
            maxUserZoom = 3.0
            lensStops = [CameraLensStop(id: "front", role: .front, nominalUserZoom: 1.0, hardwareZoomFactor: 1.0, displayLabel: "1x")]
            effectiveZoom = 1.0
            activeLensLabel = "Front"
            hasFlash = frontDevice?.hasFlash ?? false
        }
    }

    private func configureSession(config: StampConfig) {
        currentConfig = config
        let facing = lensFacing
        let mode = captureMode
        let targetDevice = facing == .back ? backConfig.captureDevice : frontDevice
        applyDeviceMetrics(for: facing)

        sessionQueue.async { [weak self] in
            guard let self, let device = targetDevice else { return }
            self.session.beginConfiguration()
            defer {
                self.session.commitConfiguration()
                if !self.session.isRunning {
                    self.session.startRunning()
                }
            }

            if let curVideo = self.videoInput {
                self.session.removeInput(curVideo)
                self.videoInput = nil
            }
            if let curAudio = self.audioInput {
                self.session.removeInput(curAudio)
                self.audioInput = nil
            }

            if mode == .photo {
                self.session.sessionPreset = .photo
            } else {
                switch config.videoResolution {
                case .uhd4K where self.session.canSetSessionPreset(.hd4K3840x2160):
                    self.session.sessionPreset = .hd4K3840x2160
                case .fhd1080p where self.session.canSetSessionPreset(.hd1920x1080):
                    self.session.sessionPreset = .hd1920x1080
                case .hd720p where self.session.canSetSessionPreset(.hd1280x720):
                    self.session.sessionPreset = .hd1280x720
                case .sd480p where self.session.canSetSessionPreset(.vga640x480):
                    self.session.sessionPreset = .vga640x480
                default:
                    self.session.sessionPreset = .hd1920x1080
                }
            }

            if let input = try? AVCaptureDeviceInput(device: device), self.session.canAddInput(input) {
                self.session.addInput(input)
                self.videoInput = input
                self.activeDevice = device
            }

            if mode == .video,
               let mic = AVCaptureDevice.default(for: .audio),
               let aInput = try? AVCaptureDeviceInput(device: mic),
               self.session.canAddInput(aInput) {
                self.session.addInput(aInput)
                self.audioInput = aInput
            }

            if !self.session.outputs.contains(self.photoOutput) && self.session.canAddOutput(self.photoOutput) {
                self.session.addOutput(self.photoOutput)
                self.photoOutput.isHighResolutionCaptureEnabled = true
            }

            self.videoDataOutput.videoSettings = [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
            ]
            self.videoDataOutput.alwaysDiscardsLateVideoFrames = true
            let sampleQueue = DispatchQueue(label: "com.geolens.sampleFrames", qos: .userInitiated)
            self.videoDataOutput.setSampleBufferDelegate(self, queue: sampleQueue)
            if !self.session.outputs.contains(self.videoDataOutput) && self.session.canAddOutput(self.videoDataOutput) {
                self.session.addOutput(self.videoDataOutput)
            }

            self.audioDataOutput.setSampleBufferDelegate(self, queue: sampleQueue)
            if mode == .video && !self.session.outputs.contains(self.audioDataOutput) && self.session.canAddOutput(self.audioDataOutput) {
                self.session.addOutput(self.audioDataOutput)
            }

            if let conn = self.videoDataOutput.connection(with: .video) {
                if conn.isVideoOrientationSupported {
                    conn.videoOrientation = self.avOrientation(for: self.currentOrientationDeg)
                }
                if conn.isVideoMirroringSupported {
                    conn.automaticallyAdjustsVideoMirroring = false
                    conn.isVideoMirrored = (facing == .front)
                }
            }

            do {
                try device.lockForConfiguration()
                let initialHw = facing == .back ? self.backConfig.primaryHardwareFactor : 1.0
                device.videoZoomFactor = min(max(initialHw, device.minAvailableVideoZoomFactor), device.activeFormat.videoMaxZoomFactor)
                if mode == .video && config.videoFps.targetFps > 0 {
                    let target = Double(config.videoFps.targetFps)
                    let matchingRange = device.activeFormat.videoSupportedFrameRateRanges.first {
                        $0.minFrameRate <= target && $0.maxFrameRate >= target
                    }
                    if matchingRange != nil {
                        device.activeVideoMinFrameDuration = CMTime(value: 1, timescale: CMTimeScale(config.videoFps.targetFps))
                        device.activeVideoMaxFrameDuration = CMTime(value: 1, timescale: CMTimeScale(config.videoFps.targetFps))
                    }
                }
                device.unlockForConfiguration()
            } catch {}

            let minEv = device.minExposureTargetBias
            let maxEv = device.maxExposureTargetBias
            Task { @MainActor [weak self] in
                self?.minExposureBias = minEv
                self?.maxExposureBias = maxEv
                self?.exposureBias = 0.0
            }
        }
    }

    private var avFlashMode: AVCaptureDevice.FlashMode {
        switch flashSetting {
        case .off: return .off
        case .on: return .on
        case .auto: return .auto
        }
    }

    private func applyTorchIfVideo(forceOff: Bool = false) {
        let shouldEnable = !forceOff && captureMode == .video && isRecording && flashSetting == .on
        sessionQueue.async { [weak self] in
            guard let device = self?.activeDevice, device.hasTorch else { return }
            do {
                try device.lockForConfiguration()
                device.torchMode = shouldEnable ? .on : .off
                device.unlockForConfiguration()
            } catch {}
        }
    }

    private func avOrientation(for degrees: Int) -> AVCaptureVideoOrientation {
        switch degrees {
        case 90: return .landscapeRight
        case 180: return .portraitUpsideDown
        case 270: return .landscapeLeft
        default: return .portrait
        }
    }
}

extension NativeCameraController: AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate {
    nonisolated func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        if output === videoDataOutput {
            videoPipeline.appendVideoSampleBuffer(sampleBuffer)
        } else if output === audioDataOutput {
            videoPipeline.appendAudioSampleBuffer(sampleBuffer)
        }
    }
}

private final class PhotoCaptureContinuationHolder: NSObject, AVCapturePhotoCaptureDelegate {
    private let completion: (Result<Data, Error>) -> Void

    init(completion: @escaping (Result<Data, Error>) -> Void) {
        self.completion = completion
    }

    func photoOutput(
        _ output: AVCapturePhotoOutput,
        didFinishProcessingPhoto photo: AVCapturePhoto,
        error: Error?
    ) {
        if let error {
            completion(.failure(error))
        } else if let data = photo.fileDataRepresentation() {
            completion(.success(data))
        } else {
            completion(.failure(NSError(domain: "GeoLens", code: -9, userInfo: [NSLocalizedDescriptionKey: "Empty JPEG buffer"])))
        }
    }
}
