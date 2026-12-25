import SwiftUI
import MapKit

struct LocationDetailsSheet: View {
    let snapshot: LocationSnapshot
    let mapImage: UIImage?
    let config: StampConfig
    var onRefresh: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var copiedFeedback = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    HStack(alignment: .center) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(snapshot.address.title)
                                .font(.headline)
                                .foregroundColor(.white)
                            Text("Provider: \(snapshot.provider) • Lookup: \(snapshot.address.source)")
                                .font(.caption)
                                .foregroundColor(Color(red: 148/255, green: 163/255, blue: 184/255))
                        }
                        Spacer()
                        Button(action: onRefresh) {
                            Label("Refresh", systemImage: "arrow.clockwise")
                                .font(.caption.bold())
                        }
                        .buttonStyle(.bordered)
                    }

                    Group {
                        if let lat = snapshot.latitude, let lon = snapshot.longitude {
                            MKMapPreviewView(latitude: lat, longitude: lon, mapType: config.mapType)
                        } else if let mapImage {
                            Image(uiImage: mapImage)
                                .resizable()
                                .scaledToFill()
                        } else {
                            ZStack {
                                Color(red: 30/255, green: 41/255, blue: 59/255)
                                Text("Waiting for GPS lock to render map...")
                                    .font(.footnote)
                                    .foregroundColor(Color(red: 148/255, green: 163/255, blue: 184/255))
                            }
                        }
                    }
                    .frame(height: 210)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .stroke(Color(red: 51/255, green: 65/255, blue: 85/255), lineWidth: 1)
                    )

                    VStack(alignment: .leading, spacing: 9) {
                        detailRow("Address", snapshot.address.fullAddress)
                        if let lat = snapshot.latitude, let lon = snapshot.longitude {
                            detailRow("Decimal", CoordinateFormatter.formatDecimalCompact(latitude: lat, longitude: lon), mono: true)
                            detailRow("DMS", CoordinateFormatter.formatDmsPair(latitude: lat, longitude: lon), mono: true)
                            detailRow("Plus Code", snapshot.address.plusCode, mono: true)
                            detailRow("Accuracy", snapshot.accuracyMeters.map { String(format: "±%.2f m", $0) } ?? "--")
                            detailRow("Altitude", snapshot.altitudeMeters.map { String(format: "%.1f m", $0) } ?? "--")
                            detailRow("Bearing", CoordinateFormatter.formatBearing(snapshot.effectiveBearing))
                        }
                        detailRow("Timestamp", CoordinateFormatter.formatTimestamp(snapshot.timestamp))
                    }
                    .padding(14)
                    .background(Color(red: 30/255, green: 41/255, blue: 59/255))
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                    if let lat = snapshot.latitude, let lon = snapshot.longitude {
                        HStack(spacing: 10) {
                            Button {
                                UIPasteboard.general.string = "\(CoordinateFormatter.formatDecimalCompact(latitude: lat, longitude: lon))\n\(snapshot.address.fullAddress)"
                                copiedFeedback = true
                            } label: {
                                Label(copiedFeedback ? "Copied" : "Copy", systemImage: "doc.on.doc")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)

                            Button {
                                if let gUrl = CoordinateFormatter.googleMapsWebUrl(latitude: lat, longitude: lon) {
                                    UIApplication.shared.open(gUrl)
                                } else if let aUrl = CoordinateFormatter.appleMapsUrl(latitude: lat, longitude: lon) {
                                    UIApplication.shared.open(aUrl)
                                }
                            } label: {
                                Label("Open Maps", systemImage: "map")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.borderedProminent)
                        }
                    }
                }
                .padding(16)
            }
            .background(Color(red: 15/255, green: 23/255, blue: 42/255).ignoresSafeArea())
            .navigationTitle("Location Telemetry")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private func detailRow(_ label: String, _ value: String, mono: Bool = false) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text(label)
                .font(.caption)
                .foregroundColor(Color(red: 148/255, green: 163/255, blue: 184/255))
                .frame(width: 78, alignment: .leading)
            Text(value)
                .font(.system(size: 12.5, design: mono ? .monospaced : .default))
                .foregroundColor(.white)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

private struct MKMapPreviewView: UIViewRepresentable {
    let latitude: Double
    let longitude: Double
    let mapType: MapTypeOption

    func makeUIView(context: Context) -> MKMapView {
        let map = MKMapView()
        map.isScrollEnabled = true
        map.isZoomEnabled = true
        return map
    }

    func updateUIView(_ uiView: MKMapView, context: Context) {
        let coord = CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
        let region = MKCoordinateRegion(center: coord, latitudinalMeters: 420, longitudinalMeters: 420)
        uiView.setRegion(region, animated: false)
        switch mapType {
        case .satellite: uiView.mapType = .satellite
        case .hybrid: uiView.mapType = .hybrid
        case .terrain: uiView.mapType = .mutedStandard
        case .normal: uiView.mapType = .standard
        }
        uiView.removeAnnotations(uiView.annotations)
        let pin = MKPointAnnotation()
        pin.coordinate = coord
        pin.title = "GeoLens Pin"
        uiView.addAnnotation(pin)
    }
}
