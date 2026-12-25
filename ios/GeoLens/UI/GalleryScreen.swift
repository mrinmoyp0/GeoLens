import SwiftUI
import AVKit

struct GalleryScreen: View {
    @ObservedObject var mediaStore: GeoLensMediaStore
    var initialSelectedUrl: URL? = nil
    @Environment(\.dismiss) private var dismiss
    @State private var selectedItem: CapturedMediaItem? = nil

    private let columns = [
        GridItem(.flexible(), spacing: 4),
        GridItem(.flexible(), spacing: 4),
        GridItem(.flexible(), spacing: 4)
    ]

    var body: some View {
        NavigationStack {
            Group {
                if mediaStore.items.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "photo.on.rectangle.angled")
                            .font(.system(size: 40))
                            .foregroundColor(.gray)
                        Text("No GeoLens captures yet")
                            .font(.headline)
                            .foregroundColor(.white)
                        Text("Captured photos and videos with GPS stamps appear here.")
                            .font(.caption)
                            .foregroundColor(.gray)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        LazyVGrid(columns: columns, spacing: 4) {
                            ForEach(mediaStore.items) { item in
                                GalleryGridCell(item: item)
                                    .onTapGesture {
                                        selectedItem = item
                                    }
                            }
                        }
                        .padding(4)
                    }
                }
            }
            .background(Color(red: 9/255, green: 12/255, blue: 16/255).ignoresSafeArea())
            .navigationTitle("GeoLens Media")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("Back") { dismiss() }
                }
            }
            .fullScreenCover(item: $selectedItem) { current in
                MediaViewerModal(
                    item: current,
                    onDelete: {
                        mediaStore.deleteItem(current)
                        selectedItem = nil
                    }
                )
            }
            .onAppear {
                mediaStore.reload()
                if selectedItem == nil, let initialSelectedUrl {
                    selectedItem = mediaStore.items.first { $0.url == initialSelectedUrl }
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}

private struct GalleryGridCell: View {
    let item: CapturedMediaItem
    @State private var thumb: UIImage? = nil

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .bottomTrailing) {
                if let thumb {
                    Image(uiImage: thumb)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.width)
                        .clipped()
                } else {
                    Color(red: 22/255, green: 27/255, blue: 34/255)
                }

                if item.isVideo {
                    Image(systemName: "video.fill")
                        .font(.system(size: 11))
                        .foregroundColor(.white)
                        .padding(5)
                        .background(Circle().fill(Color.black.opacity(0.6)))
                        .padding(6)
                }
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
        .task(id: item.id) {
            thumb = await loadThumbnail(for: item)
        }
    }

    private func loadThumbnail(for item: CapturedMediaItem) async -> UIImage? {
        await Task.detached(priority: .utility) {
            if item.isVideo {
                let asset = AVAsset(url: item.url)
                let gen = AVAssetImageGenerator(asset: asset)
                gen.appliesPreferredTrackTransform = true
                gen.maximumSize = CGSize(width: 360, height: 360)
                if let cg = try? gen.copyCGImage(at: .zero, actualTime: nil) {
                    return UIImage(cgImage: cg)
                }
                return nil
            } else if let data = try? Data(contentsOf: item.url),
                      let full = UIImage(data: data) {
                let size = CGSize(width: 300, height: 300)
                return UIGraphicsImageRenderer(size: size).image { _ in
                    full.draw(in: CGRect(origin: .zero, size: size))
                }
            }
            return nil
        }.value
    }
}

private struct MediaViewerModal: View {
    let item: CapturedMediaItem
    var onDelete: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var fullImage: UIImage? = nil
    @State private var exifCoords: (Double, Double)? = nil

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            if item.isVideo {
                VideoPlayer(player: AVPlayer(url: item.url))
                    .padding(.vertical, 64)
            } else if let fullImage {
                Image(uiImage: fullImage)
                    .resizable()
                    .scaledToFit()
                    .padding(.vertical, 64)
            } else {
                ProgressView()
            }

            VStack {
                HStack(spacing: 12) {
                    Button { dismiss() } label: {
                        Image(systemName: "chevron.left")
                            .font(.headline)
                            .foregroundColor(.white)
                            .padding(8)
                    }
                    Text(item.displayName)
                        .font(.caption.weight(.medium))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Spacer()
                    ShareLink(item: item.url) {
                        Image(systemName: "square.and.arrow.up")
                            .font(.headline)
                            .foregroundColor(.white)
                            .padding(8)
                    }
                    Button(role: .destructive, action: onDelete) {
                        Image(systemName: "trash")
                            .font(.headline)
                            .foregroundColor(.red)
                            .padding(8)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Color.black.opacity(0.65))

                Spacer()

                if let (lat, lon) = exifCoords {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Embedded EXIF GPS")
                                .font(.caption2)
                                .foregroundColor(.gray)
                            Text(CoordinateFormatter.formatDecimalCompact(latitude: lat, longitude: lon))
                                .font(.system(size: 13, weight: .bold, design: .monospaced))
                                .foregroundColor(LiquidGlassTokens.accentSky)
                        }
                        Spacer()
                        Button {
                            if let url = CoordinateFormatter.googleMapsWebUrl(latitude: lat, longitude: lon) {
                                UIApplication.shared.open(url)
                            }
                        } label: {
                            Label("Maps", systemImage: "map")
                                .font(.caption.bold())
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color(red: 9/255, green: 14/255, blue: 24/255).opacity(0.86))
                }
            }
        }
        .task(id: item.id) {
            if !item.isVideo {
                fullImage = UIImage(contentsOfFile: item.url.path)
                exifCoords = ExifMetadataWriter.readExifCoordinates(from: item.url)
            }
        }
    }
}
