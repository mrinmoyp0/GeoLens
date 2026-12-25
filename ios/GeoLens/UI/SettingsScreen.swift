import SwiftUI

struct SettingsScreen: View {
    @ObservedObject var configStore: StampConfigStore
    let previewSnapshot: LocationSnapshot
    let previewMapImage: UIImage?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let cfg = configStore.config
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Live Stamp Preview")
                            .font(.caption.bold())
                            .foregroundColor(.gray)
                        BottomGpsStampCard(
                            snapshot: previewSnapshot,
                            mapImage: previewMapImage,
                            config: cfg,
                            onCardTap: {},
                            onRefreshTap: {}
                        )
                    }

                    sectionCard("Stamp Template") {
                        Picker("Template", selection: Binding(
                            get: { configStore.config.template },
                            set: { val in configStore.update { $0.template = val } }
                        )) {
                            ForEach(StampTemplate.allCases) { item in
                                Text(item.label).tag(item)
                            }
                        }
                        .pickerStyle(.segmented)
                    }

                    sectionCard("Map Thumbnail Layer") {
                        Picker("Map Layer", selection: Binding(
                            get: { configStore.config.mapType },
                            set: { val in configStore.update { $0.mapType = val } }
                        )) {
                            ForEach(MapTypeOption.allCases) { item in
                                Text(item.label).tag(item)
                            }
                        }
                        .pickerStyle(.segmented)
                    }

                    sectionCard("Camera Framing & Resolution") {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("Aspect Ratio")
                                .font(.caption)
                                .foregroundColor(.gray)
                            Picker("Aspect Ratio", selection: Binding(
                                get: { configStore.config.aspectRatio },
                                set: { val in configStore.update { $0.aspectRatio = val } }
                            )) {
                                ForEach(AspectRatioOption.allCases) { item in
                                    Text(item.shortLabel).tag(item)
                                }
                            }
                            .pickerStyle(.segmented)

                            Text("Photo Resolution")
                                .font(.caption)
                                .foregroundColor(.gray)
                            Picker("Photo Resolution", selection: Binding(
                                get: { configStore.config.photoResolution },
                                set: { val in configStore.update { $0.photoResolution = val } }
                            )) {
                                ForEach(PhotoResolutionOption.allCases) { item in
                                    Text(item.shortLabel).tag(item)
                                }
                            }
                            .pickerStyle(.segmented)

                            Text("Video Resolution")
                                .font(.caption)
                                .foregroundColor(.gray)
                            Picker("Video Resolution", selection: Binding(
                                get: { configStore.config.videoResolution },
                                set: { val in configStore.update { $0.videoResolution = val } }
                            )) {
                                ForEach(VideoResolutionOption.allCases) { item in
                                    Text(item.shortLabel).tag(item)
                                }
                            }
                            .pickerStyle(.segmented)

                            Text("Video Frame Rate")
                                .font(.caption)
                                .foregroundColor(.gray)
                            Picker("Video FPS", selection: Binding(
                                get: { configStore.config.videoFps },
                                set: { val in configStore.update { $0.videoFps = val } }
                            )) {
                                ForEach(VideoFpsOption.allCases) { item in
                                    Text(item.shortLabel).tag(item)
                                }
                            }
                            .pickerStyle(.segmented)
                        }
                    }

                    sectionCard("Photo Processing & HDR") {
                        VStack(alignment: .leading, spacing: 8) {
                            Picker("Quality Mode", selection: Binding(
                                get: { configStore.config.captureQualityMode },
                                set: { val in configStore.update { $0.captureQualityMode = val } }
                            )) {
                                ForEach(CaptureQualityMode.allCases) { item in
                                    Text(item.label).tag(item)
                                }
                            }
                            .pickerStyle(.menu)

                            Toggle("Smart HDR Tone & Highlight Protection", isOn: Binding(
                                get: { configStore.config.hdrEnabled },
                                set: { val in configStore.update { $0.hdrEnabled = val } }
                            ))
                            .font(.subheadline)
                        }
                    }

                    sectionCard("Coordinate Format") {
                        Picker("Coordinates", selection: Binding(
                            get: { configStore.config.coordFormat },
                            set: { val in configStore.update { $0.coordFormat = val } }
                        )) {
                            ForEach(CoordFormatOption.allCases) { item in
                                Text(item.label).tag(item)
                            }
                        }
                        .pickerStyle(.segmented)
                    }

                    sectionCard("Visible Location Details") {
                        VStack(spacing: 6) {
                            Toggle("Mini-Map Thumbnail", isOn: binding(\.showMapThumbnail))
                            Toggle("Full Street Address", isOn: binding(\.showAddress))
                            Toggle("Latitude & Longitude", isOn: binding(\.showCoordinates))
                            Toggle("Google Plus Code", isOn: binding(\.showPlusCode))
                            Toggle("Date, Time & Timezone", isOn: binding(\.showTimestamp))
                            Toggle("Altitude & GPS Accuracy", isOn: binding(\.showAltitudeAndAccuracy))
                            Toggle("Compass Bearing & Speed", isOn: binding(\.showCompassAndSpeed))
                        }
                        .font(.subheadline)
                    }

                    sectionCard("Custom Note & Google Maps API Key") {
                        VStack(alignment: .leading, spacing: 10) {
                            TextField("Custom Stamp Note (Optional)", text: Binding(
                                get: { configStore.config.customNote },
                                set: { val in configStore.update { $0.customNote = String(val.prefix(80)) } }
                            ))
                            .textFieldStyle(.roundedBorder)

                            TextField("Google Maps API Key (Optional)", text: Binding(
                                get: { configStore.config.runtimeGoogleApiKey },
                                set: { val in configStore.update { $0.runtimeGoogleApiKey = val.trimmingCharacters(in: .whitespacesAndNewlines) } }
                            ))
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        }
                    }
                }
                .padding(16)
            }
            .background(Color(red: 9/255, green: 13/255, blue: 22/255).ignoresSafeArea())
            .navigationTitle("Camera & Stamp Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private func binding(_ keyPath: WritableKeyPath<StampConfig, Bool>) -> Binding<Bool> {
        Binding(
            get: { configStore.config[keyPath: keyPath] },
            set: { val in configStore.update { $0[keyPath: keyPath] = val } }
        )
    }

    private func sectionCard<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.caption.bold())
                .foregroundColor(LiquidGlassTokens.accentSky)
            content()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(red: 19/255, green: 27/255, blue: 43/255))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}
