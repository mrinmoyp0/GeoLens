import SwiftUI
import AVFoundation

struct CameraScreen: View {
    @ObservedObject var cameraController: NativeCameraController
    @ObservedObject var locationEngine: LocationEngine
    @ObservedObject var mapProvider: MapTileProvider
    @ObservedObject var configStore: StampConfigStore
    @ObservedObject var mediaStore: GeoLensMediaStore

    @State private var showSettings = false
    @State private var showGallery = false
    @State private var showLocationSheet = false
    @State private var zoomRulerExpanded = false
    @State private var focusPoint: CGPoint? = nil
    @State private var shutterPulseOpacity: Double = 0.0
    @State private var lastGalleryThumb: UIImage? = nil
    @State private var initialGalleryUrl: URL? = nil
    @State private var basePinchZoom: CGFloat = 1.0
    @State private var isPinching = false
    @Namespace private var modeAnimNamespace

    var body: some View {
        let cfg = configStore.config
        GeometryReader { geo in
            let isLandscape = geo.size.width > geo.size.height
            ZStack {
                Color.black.ignoresSafeArea()

                if isLandscape {
                    landscapeBody(geo: geo, config: cfg)
                } else {
                    portraitBody(geo: geo, config: cfg)
                }
            }
            .onChange(of: locationEngine.deviceOrientationDegrees) { deg in
                cameraController.updatePhysicalOrientation(degrees: deg)
            }
            .onChange(of: locationEngine.snapshot) { snap in
                locationEngine.setGoogleApiKey(cfg.runtimeGoogleApiKey)
                mapProvider.updateThumbnail(
                    latitude: snap.latitude,
                    longitude: snap.longitude,
                    mapType: cfg.mapType,
                    apiKey: cfg.runtimeGoogleApiKey
                )
                cameraController.updateStampState(snapshot: snap, mapImage: mapProvider.thumbnailImage, config: cfg)
            }
            .onChange(of: mapProvider.thumbnailImage) { img in
                cameraController.updateStampState(snapshot: locationEngine.snapshot, mapImage: img, config: cfg)
            }
            .onChange(of: cfg) { updated in
                cameraController.applyUpdatedConfig(updated)
                locationEngine.setGoogleApiKey(updated.runtimeGoogleApiKey)
                mapProvider.updateThumbnail(
                    latitude: locationEngine.snapshot.latitude,
                    longitude: locationEngine.snapshot.longitude,
                    mapType: updated.mapType,
                    apiKey: updated.runtimeGoogleApiKey
                )
                cameraController.updateStampState(snapshot: locationEngine.snapshot, mapImage: mapProvider.thumbnailImage, config: updated)
            }
            .onChange(of: mediaStore.items.first?.id) { _ in
                refreshGalleryThumbnail()
            }
            .onAppear {
                cameraController.updateStampState(snapshot: locationEngine.snapshot, mapImage: mapProvider.thumbnailImage, config: cfg)
                cameraController.requestPermissionsAndStart()
                locationEngine.start()
                refreshGalleryThumbnail()
            }
            .sheet(isPresented: $showLocationSheet) {
                LocationDetailsSheet(
                    snapshot: locationEngine.snapshot,
                    mapImage: mapProvider.thumbnailImage,
                    config: cfg,
                    onRefresh: { locationEngine.forceRefresh() }
                )
            }
            .fullScreenCover(isPresented: $showSettings) {
                SettingsScreen(
                    configStore: configStore,
                    previewSnapshot: locationEngine.snapshot,
                    previewMapImage: mapProvider.thumbnailImage
                )
            }
            .fullScreenCover(isPresented: $showGallery) {
                GalleryScreen(mediaStore: mediaStore, initialSelectedUrl: initialGalleryUrl)
            }
        }
    }

    // MARK: - Portrait Layout

    @ViewBuilder
    private func portraitBody(geo: GeometryProxy, config: StampConfig) -> some View {
        let frame = computePortraitFrame(size: geo.size, config: config)
        let iconRot = Angle.degrees(-Double(locationEngine.deviceOrientationDegrees))

        ZStack(alignment: .top) {
            interactivePreviewBox(size: CGSize(width: frame.width, height: frame.height), config: config, fullScreen: config.aspectRatio == .full && cameraController.captureMode == .photo) {
                if cameraController.isRecording {
                    recordingBadge
                        .padding(.top, frame.isFullWidthOverlay ? 64 : 12)
                } else if cameraController.processingPhotoCount > 0 {
                    refiningBadge
                        .padding(.top, frame.isFullWidthOverlay ? 64 : 12)
                }
                if !frame.isFullWidthOverlay {
                    VStack {
                        Spacer()
                        BottomGpsStampCard(
                            snapshot: locationEngine.snapshot,
                            mapImage: mapProvider.thumbnailImage,
                            config: config,
                            onCardTap: { showLocationSheet = true },
                            onRefreshTap: { locationEngine.forceRefresh() }
                        )
                        .padding(8)
                    }
                }
            }
            .offset(y: frame.topOffset)
            .animation(.spring(response: 0.34, dampingFraction: 0.84), value: frame.height)

            VStack(spacing: 0) {
                // Top Glass Control Bar
                HStack {
                    HStack(spacing: 6) {
                        Button(action: { cameraController.cycleFlash() }) {
                            Image(systemName: flashIconName)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(cameraController.flashSetting == .off ? Color.white.opacity(0.85) : LiquidGlassTokens.accentGold)
                                .frame(width: 28, height: 28)
                                .rotationEffect(iconRot)
                        }
                        .disabled(!cameraController.hasFlash && cameraController.lensFacing == .back)

                        Rectangle().fill(Color.white.opacity(0.2)).frame(width: 1, height: 14)

                        HudControlPill(
                            label: "HDR",
                            highlighted: config.hdrEnabled
                        ) {
                            configStore.update { $0.hdrEnabled.toggle() }
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .liquidGlassCapsule()

                    Spacer()

                    HStack(spacing: 6) {
                        if cameraController.captureMode == .photo {
                            HudControlPill(label: config.aspectRatio.shortLabel, highlighted: false) {
                                configStore.update { $0.aspectRatio = nextAspect($0.aspectRatio) }
                            }
                        } else {
                            HudControlPill(label: config.videoFps.shortLabel, highlighted: config.videoFps != .auto) {
                                configStore.update { $0.videoFps = nextFps($0.videoFps) }
                            }
                        }

                        Rectangle().fill(Color.white.opacity(0.2)).frame(width: 1, height: 14)

                        HudControlPill(label: config.mapType.shortCode, highlighted: false) {
                            configStore.update { $0.mapType = nextMapType($0.mapType) }
                        }

                        Rectangle().fill(Color.white.opacity(0.2)).frame(width: 1, height: 14)

                        Button { showSettings = true } label: {
                            Image(systemName: "gearshape.fill")
                                .font(.system(size: 14))
                                .foregroundColor(.white)
                                .frame(width: 28, height: 28)
                                .rotationEffect(iconRot)
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .liquidGlassCapsule()
                }
                .padding(.horizontal, 12)
                .padding(.top, 8)

                Spacer()

                // Floating Card above dock in 9:16 / Full / Video
                if frame.isFullWidthOverlay {
                    BottomGpsStampCard(
                        snapshot: locationEngine.snapshot,
                        mapImage: mapProvider.thumbnailImage,
                        config: config,
                        onCardTap: { showLocationSheet = true },
                        onRefreshTap: { locationEngine.forceRefresh() }
                    )
                    .padding(.horizontal, 10)
                    .padding(.bottom, 8)
                }

                // Bottom Control Dock
                VStack(spacing: 10) {
                    if cameraController.lensFacing == .back {
                        zoomControlStrip
                    }

                    modeSwitcher(vertical: false)

                    HStack {
                        galleryThumbButton(rotation: iconRot)
                        Spacer()
                        shutterButton
                        Spacer()
                        flipCameraButton(rotation: iconRot)
                    }
                    .padding(.horizontal, 26)
                }
                .padding(.bottom, 16)
            }
        }
    }

    // MARK: - Landscape Layout

    @ViewBuilder
    private func landscapeBody(geo: GeometryProxy, config: StampConfig) -> some View {
        let iconRot = Angle.degrees(-Double(locationEngine.deviceOrientationDegrees))
        HStack(spacing: 0) {
            VStack(spacing: 14) {
                Button(action: { cameraController.cycleFlash() }) {
                    Image(systemName: flashIconName)
                        .foregroundColor(cameraController.flashSetting == .off ? .white : LiquidGlassTokens.accentGold)
                        .frame(width: 34, height: 34)
                        .liquidGlassCapsule()
                        .rotationEffect(iconRot)
                }
                HudControlPill(label: "HDR", highlighted: config.hdrEnabled) {
                    configStore.update { $0.hdrEnabled.toggle() }
                }
                if cameraController.captureMode == .photo {
                    HudControlPill(label: config.aspectRatio.shortLabel, highlighted: false) {
                        configStore.update { $0.aspectRatio = nextAspect($0.aspectRatio) }
                    }
                } else {
                    HudControlPill(label: config.videoFps.shortLabel, highlighted: config.videoFps != .auto) {
                        configStore.update { $0.videoFps = nextFps($0.videoFps) }
                    }
                }
                HudControlPill(label: config.mapType.shortCode, highlighted: false) {
                    configStore.update { $0.mapType = nextMapType($0.mapType) }
                }
                Spacer()
                Button { showSettings = true } label: {
                    Image(systemName: "gearshape.fill")
                        .foregroundColor(.white)
                        .frame(width: 34, height: 34)
                        .liquidGlassCapsule()
                        .rotationEffect(iconRot)
                }
            }
            .frame(width: 66)
            .padding(.vertical, 12)

            ZStack {
                interactivePreviewBox(size: CGSize(width: max(220, geo.size.width - 164), height: max(180, geo.size.height - 16)), config: config, fullScreen: false) {
                    VStack {
                        if cameraController.isRecording {
                            recordingBadge.padding(.top, 10)
                        }
                        Spacer()
                        HStack {
                            BottomGpsStampCard(
                                snapshot: locationEngine.snapshot,
                                mapImage: mapProvider.thumbnailImage,
                                config: config,
                                compact: true,
                                onCardTap: { showLocationSheet = true },
                                onRefreshTap: { locationEngine.forceRefresh() }
                            )
                            .frame(maxWidth: 420)
                            Spacer()
                        }
                        .padding(10)
                    }
                }
            }

            VStack(spacing: 16) {
                modeSwitcher(vertical: true)
                Spacer()
                shutterButton
                Spacer()
                HStack(spacing: 10) {
                    galleryThumbButton(rotation: iconRot)
                    flipCameraButton(rotation: iconRot)
                }
            }
            .frame(width: 98)
            .padding(.vertical, 14)
        }
    }

    // MARK: - Viewfinder Preview + Gestures + Focus/EV

    @ViewBuilder
    private func interactivePreviewBox<Overlay: View>(
        size: CGSize,
        config: StampConfig,
        fullScreen: Bool,
        @ViewBuilder overlay: () -> Overlay
    ) -> some View {
        ZStack {
            CameraPreviewRepresentable(session: cameraController.session)
                .frame(width: size.width, height: size.height)
                .clipped()

            Color.white
                .opacity(shutterPulseOpacity)
                .allowsHitTesting(false)

            if let pt = focusPoint {
                focusReticleView(point: pt)
            }

            overlay()

            if let err = cameraController.errorMessage {
                VStack {
                    Text(err)
                        .font(.caption2)
                        .foregroundColor(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .liquidGlassCapsule(tintColor: Color.red.opacity(0.75))
                        .onTapGesture { cameraController.errorMessage = nil }
                    Spacer()
                }
                .padding(.top, 16)
            }
        }
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: fullScreen ? 0 : 20, style: .continuous))
        .contentShape(Rectangle())
        .gesture(
            MagnificationGesture()
                .onChanged { scale in
                    if !isPinching {
                        isPinching = true
                        basePinchZoom = cameraController.effectiveZoom
                        zoomRulerExpanded = true
                    }
                    cameraController.setZoom(userZoom: basePinchZoom * scale)
                }
                .onEnded { _ in
                    isPinching = false
                    scheduleCollapseZoomRuler()
                }
        )
        .simultaneousGesture(
            DragGesture(minimumDistance: 0)
                .onEnded { value in
                    let dx = value.translation.width
                    let dy = value.translation.height
                    if abs(dx) < 8 && abs(dy) < 8 && size.width > 1 && size.height > 1 {
                        let norm = CGPoint(
                            x: min(max(value.location.x / size.width, 0), 1),
                            y: min(max(value.location.y / size.height, 0), 1)
                        )
                        focusPoint = value.location
                        cameraController.focusAndExpose(atNormalizedPoint: norm)
                    }
                }
        )
    }

    private func focusReticleView(point: CGPoint) -> some View {
        HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 4)
                .stroke(LiquidGlassTokens.accentGold, lineWidth: 1.6)
                .frame(width: 58, height: 58)
                .overlay(
                    Image(systemName: "plus")
                        .font(.system(size: 12))
                        .foregroundColor(LiquidGlassTokens.accentGold.opacity(0.75))
                )
                .gesture(
                    DragGesture(minimumDistance: 2)
                        .onChanged { value in
                            let deltaEv = Float(-value.translation.height / 180.0)
                            cameraController.adjustExposureBias(byNormalizedDelta: deltaEv * 0.12)
                        }
                )

            VStack(spacing: 4) {
                Image(systemName: "sun.max.fill")
                    .font(.system(size: 13))
                    .foregroundColor(LiquidGlassTokens.accentGold)
                ZStack(alignment: .bottom) {
                    Capsule()
                        .fill(Color.white.opacity(0.28))
                        .frame(width: 4, height: 74)
                    Capsule()
                        .fill(LiquidGlassTokens.accentGold)
                        .frame(width: 4, height: 74 * CGFloat(exposureFrac))
                }
                Text(String(format: "%+.1f", cameraController.exposureBias))
                    .font(.system(size: 9, weight: .bold, design: .monospaced))
                    .foregroundColor(LiquidGlassTokens.accentGold)
            }
            .padding(.horizontal, 6)
            .padding(.vertical, 6)
            .liquidGlassCapsule()
        }
        .position(x: min(max(point.x, 48), 320), y: max(48, point.y))
    }

    // MARK: - Controls

    private var zoomControlStrip: some View {
        VStack(spacing: 6) {
            if zoomRulerExpanded {
                HStack(spacing: 10) {
                    Text(ZoomScaleMath.formatZoomLabel(cameraController.effectiveZoom))
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundColor(LiquidGlassTokens.accentGold)
                    Slider(
                        value: Binding(
                            get: {
                                Double(ZoomScaleMath.zoomToFraction(
                                    zoom: cameraController.effectiveZoom,
                                    minZoom: cameraController.minUserZoom,
                                    maxZoom: cameraController.maxUserZoom
                                ))
                            },
                            set: { frac in
                                let target = ZoomScaleMath.fractionToZoom(
                                    fraction: CGFloat(frac),
                                    minZoom: cameraController.minUserZoom,
                                    maxZoom: cameraController.maxUserZoom
                                )
                                cameraController.setZoom(userZoom: target)
                            }
                        ),
                        in: 0...1
                    )
                    .tint(LiquidGlassTokens.accentGold)
                    .frame(width: 170)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 4)
                .liquidGlassCapsule()
            }

            HStack(spacing: 4) {
                ForEach(cameraController.lensStops) { stop in
                    let isSelected = abs(cameraController.effectiveZoom - stop.nominalUserZoom) < 0.25
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.78)) {
                            cameraController.setZoom(userZoom: stop.nominalUserZoom)
                            zoomRulerExpanded.toggle()
                        }
                        if zoomRulerExpanded { scheduleCollapseZoomRuler() }
                    } label: {
                        Text(isSelected ? ZoomScaleMath.formatZoomLabel(cameraController.effectiveZoom) : stop.displayLabel)
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(isSelected ? LiquidGlassTokens.accentGold : .white.opacity(0.9))
                            .frame(minWidth: 34, minHeight: 28)
                            .background {
                                if isSelected {
                                    Circle().fill(LiquidGlassTokens.accentGold.opacity(0.24))
                                }
                            }
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 6)
            .padding(.vertical, 3)
            .liquidGlassCapsule()
        }
    }

    private func modeSwitcher(vertical: Bool) -> some View {
        let items: [CaptureMode] = [.photo, .video]
        return Group {
            if vertical {
                VStack(spacing: 2) {
                    modeItems(items)
                }
            } else {
                HStack(spacing: 4) {
                    modeItems(items)
                }
            }
        }
        .padding(3)
        .liquidGlassCapsule()
    }

    @ViewBuilder
    private func modeItems(_ items: [CaptureMode]) -> some View {
        ForEach(items, id: \.self) { mode in
            let selected = cameraController.captureMode == mode
            Button {
                withAnimation(.spring(response: 0.3, dampingFraction: 0.74)) {
                    cameraController.setCaptureMode(mode)
                }
            } label: {
                Text(mode.rawValue)
                    .font(.system(size: 10.5, weight: .bold))
                    .foregroundColor(selected ? (mode == .video ? Color(red: 1, green: 138/255, blue: 128/255) : LiquidGlassTokens.accentGold) : .white.opacity(0.85))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background {
                        if selected {
                            Capsule()
                                .fill((mode == .video ? Color.red : LiquidGlassTokens.accentGold).opacity(0.25))
                                .matchedGeometryEffect(id: "modeCapsule", in: modeAnimNamespace)
                        }
                    }
            }
            .buttonStyle(.plain)
            .disabled(cameraController.isRecording)
        }
    }

    private var shutterButton: some View {
        let isVideo = cameraController.captureMode == .video
        let isRec = cameraController.isRecording
        return Button {
            if isVideo {
                cameraController.toggleVideoRecording(
                    snapshot: locationEngine.snapshot,
                    mapImage: mapProvider.thumbnailImage,
                    config: configStore.config,
                    mediaStore: mediaStore
                ) { _ in }
            } else {
                withAnimation(.easeOut(duration: 0.08)) { shutterPulseOpacity = 0.38 }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.09) {
                    withAnimation(.easeIn(duration: 0.14)) { shutterPulseOpacity = 0.0 }
                }
                cameraController.capturePhoto(
                    snapshot: locationEngine.snapshot,
                    mapImage: mapProvider.thumbnailImage,
                    config: configStore.config,
                    mediaStore: mediaStore
                ) { _ in }
            }
        } label: {
            ZStack {
                Circle()
                    .strokeBorder(Color.white.opacity(0.85), lineWidth: 3)
                    .frame(width: 72, height: 72)

                if isVideo {
                    RoundedRectangle(cornerRadius: isRec ? 6 : 28, style: .continuous)
                        .fill(Color.red)
                        .frame(width: isRec ? 26 : 56, height: isRec ? 26 : 56)
                } else {
                    Circle()
                        .fill(Color.white)
                        .frame(width: 58, height: 58)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private func galleryThumbButton(rotation: Angle) -> some View {
        Button {
            initialGalleryUrl = mediaStore.items.first?.url
            showGallery = true
        } label: {
            Group {
                if let thumb = lastGalleryThumb {
                    Image(uiImage: thumb)
                        .resizable()
                        .scaledToFill()
                } else {
                    Image(systemName: "photo.fill")
                        .foregroundColor(.white.opacity(0.8))
                }
            }
            .frame(width: 46, height: 46)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(Color.white.opacity(0.35), lineWidth: 1)
            )
            .rotationEffect(rotation)
        }
        .buttonStyle(.plain)
    }

    private func flipCameraButton(rotation: Angle) -> some View {
        Button {
            cameraController.toggleFacing()
        } label: {
            Image(systemName: "arrow.triangle.2.circlepath.camera.fill")
                .font(.system(size: 18))
                .foregroundColor(.white)
                .frame(width: 46, height: 46)
                .liquidGlassCapsule()
                .rotationEffect(rotation)
        }
        .buttonStyle(.plain)
        .disabled(cameraController.isRecording)
    }

    private var recordingBadge: some View {
        let mins = cameraController.recordingDurationSec / 60
        let secs = cameraController.recordingDurationSec % 60
        return HStack(spacing: 6) {
            Circle().fill(Color.red).frame(width: 8, height: 8)
            Text(String(format: "REC %02d:%02d", mins, secs))
                .font(.system(size: 11, weight: .bold, design: .monospaced))
                .foregroundColor(.white)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
        .liquidGlassCapsule(tintColor: Color.red.opacity(0.75))
    }

    private var refiningBadge: some View {
        HStack(spacing: 6) {
            Circle().fill(LiquidGlassTokens.accentGold).frame(width: 6, height: 6)
            Text("PROCESSING")
                .font(.system(size: 10, weight: .bold))
                .foregroundColor(.white)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .liquidGlassCapsule()
    }

    // MARK: - Helpers

    private var flashIconName: String {
        switch cameraController.flashSetting {
        case .off: return "bolt.slash.fill"
        case .on: return "bolt.fill"
        case .auto: return "bolt.badge.a.fill"
        }
    }

    private var exposureFrac: Float {
        let span = max(0.5, cameraController.maxExposureBias - cameraController.minExposureBias)
        return min(max((cameraController.exposureBias - cameraController.minExposureBias) / span, 0), 1)
    }

    private func scheduleCollapseZoomRuler() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) {
            if !isPinching {
                withAnimation(.easeOut(duration: 0.25)) {
                    zoomRulerExpanded = false
                }
            }
        }
    }

    private func refreshGalleryThumbnail() {
        guard let first = mediaStore.items.first, !first.isVideo else {
            lastGalleryThumb = nil
            return
        }
        lastGalleryThumb = UIImage(contentsOfFile: first.url.path)
    }

    private func computePortraitFrame(size: CGSize, config: StampConfig) -> (width: CGFloat, height: CGFloat, topOffset: CGFloat, isFullWidthOverlay: Bool) {
        if cameraController.captureMode == .video {
            return (size.width, size.height, 0, true)
        }
        switch config.aspectRatio {
        case .full, .ratio9x16:
            return (size.width, size.height, 0, true)
        case .ratio3x4:
            let topHud: CGFloat = 56
            let bottomDock: CGFloat = cameraController.lensFacing == .back ? 190 : 138
            let availH = max(220, size.height - topHud - bottomDock)
            let targetH = min(availH, size.width / (3.0 / 4.0))
            let top = topHud + max(0, (availH - targetH) / 2.0)
            return (size.width, targetH, top, false)
        case .ratio1x1:
            let topHud: CGFloat = 56
            let bottomDock: CGFloat = cameraController.lensFacing == .back ? 190 : 138
            let availH = max(220, size.height - topHud - bottomDock)
            let targetH = min(availH, size.width)
            let top = topHud + max(0, (availH - targetH) / 2.0)
            return (size.width, targetH, top, false)
        }
    }

    private func nextAspect(_ current: AspectRatioOption) -> AspectRatioOption {
        let all = AspectRatioOption.allCases
        let idx = all.firstIndex(of: current) ?? 0
        return all[(idx + 1) % all.count]
    }

    private func nextFps(_ current: VideoFpsOption) -> VideoFpsOption {
        let all = VideoFpsOption.allCases
        let idx = all.firstIndex(of: current) ?? 0
        return all[(idx + 1) % all.count]
    }

    private func nextMapType(_ current: MapTypeOption) -> MapTypeOption {
        let all = MapTypeOption.allCases
        let idx = all.firstIndex(of: current) ?? 0
        return all[(idx + 1) % all.count]
    }
}

private struct CameraPreviewRepresentable: UIViewRepresentable {
    let session: AVCaptureSession

    func makeUIView(context: Context) -> PreviewHostView {
        let view = PreviewHostView()
        view.previewLayer.session = session
        view.previewLayer.videoGravity = .resizeAspectFill
        return view
    }

    func updateUIView(_ uiView: PreviewHostView, context: Context) {
        if uiView.previewLayer.session !== session {
            uiView.previewLayer.session = session
        }
    }
}

private final class PreviewHostView: UIView {
    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
}
