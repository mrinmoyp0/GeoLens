import SwiftUI

@main
struct GeoLensApp: App {
    @StateObject private var cameraController = NativeCameraController()
    @StateObject private var locationEngine = LocationEngine()
    @StateObject private var mapProvider = MapTileProvider()
    @StateObject private var configStore = StampConfigStore()
    @StateObject private var mediaStore = GeoLensMediaStore()

    var body: some Scene {
        WindowGroup {
            CameraScreen(
                cameraController: cameraController,
                locationEngine: locationEngine,
                mapProvider: mapProvider,
                configStore: configStore,
                mediaStore: mediaStore
            )
            .preferredColorScheme(.dark)
        }
    }
}
