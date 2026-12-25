import UIKit
import MapKit

@MainActor
final class MapTileProvider: ObservableObject {
    @Published private(set) var thumbnailImage: UIImage?

    private let cache = NSCache<NSString, UIImage>()
    private var lastFetchKey: String?
    private var currentTask: Task<Void, Never>?

    init() {
        cache.countLimit = 40
    }

    func updateThumbnail(
        latitude: Double?,
        longitude: Double?,
        mapType: MapTypeOption,
        apiKey: String
    ) {
        guard let lat = latitude, let lon = longitude else {
            thumbnailImage = Self.drawOfflineRadarThumbnail(sizePx: 256, hasLock: false)
            return
        }

        let bucketLat = (lat * 2000.0).rounded() / 2000.0
        let bucketLon = (lon * 2000.0).rounded() / 2000.0
        let key = "\(bucketLat)_\(bucketLon)_\(mapType.rawValue)_\(apiKey.isEmpty ? "tiles" : "g")" as NSString

        if lastFetchKey == key as String, thumbnailImage != nil {
            return
        }
        lastFetchKey = key as String

        if let cached = cache.object(forKey: key) {
            thumbnailImage = cached
            return
        }

        currentTask?.cancel()
        currentTask = Task {
            if let img = await Self.fetchMapImage(lat: lat, lon: lon, mapType: mapType, apiKey: apiKey) {
                guard !Task.isCancelled else { return }
                self.cache.setObject(img, forKey: key)
                self.thumbnailImage = img
            } else if !Task.isCancelled {
                self.thumbnailImage = Self.drawOfflineRadarThumbnail(sizePx: 256, hasLock: true)
            }
        }
    }

    private static func fetchMapImage(
        lat: Double,
        lon: Double,
        mapType: MapTypeOption,
        apiKey: String
    ) async -> UIImage? {
        if !apiKey.isEmpty,
           let url = MapUrlAndTileMath.buildGoogleStaticMapUrl(
               latitude: lat,
               longitude: lon,
               zoom: 16,
               widthPx: 260,
               heightPx: 260,
               mapType: mapType,
               apiKey: apiKey
           ),
           let data = try? await URLSession.shared.data(from: url).0,
           let img = UIImage(data: data) {
            return img
        }

        if let stitched = await fetchStitchedTiles(lat: lat, lon: lon, mapType: mapType) {
            return stitched
        }

        return await fetchAppleMapSnapshot(lat: lat, lon: lon, mapType: mapType)
    }

    private static func fetchStitchedTiles(lat: Double, lon: Double, mapType: MapTypeOption) async -> UIImage? {
        let zoom = 16
        let coord = MapUrlAndTileMath.latLonToTileFraction(latitude: lat, longitude: lon, zoom: zoom)
        let tilePx = CGFloat(MapUrlAndTileMath.tileSizePx)
        let gridSize = tilePx * 3.0

        var baseTiles: [(dx: Int, dy: Int, image: UIImage)] = []
        var labelTiles: [(dx: Int, dy: Int, image: UIImage)] = []

        await withTaskGroup(of: (Int, Int, UIImage?, UIImage?).self) { group in
            for dy in -1...1 {
                for dx in -1...1 {
                    group.addTask {
                        let tx = coord.tileX + dx
                        let ty = coord.tileY + dy
                        var baseImg: UIImage?
                        if let url = MapUrlAndTileMath.buildTileUrl(mapType: mapType, zoom: zoom, tileX: tx, tileY: ty),
                           let (data, resp) = try? await URLSession.shared.data(from: url),
                           (resp as? HTTPURLResponse)?.statusCode == 200 {
                            baseImg = UIImage(data: data)
                        }
                        var labelImg: UIImage?
                        if mapType == .hybrid,
                           let lUrl = MapUrlAndTileMath.buildHybridLabelOverlayUrl(zoom: zoom, tileX: tx, tileY: ty),
                           let (data, resp) = try? await URLSession.shared.data(from: lUrl),
                           (resp as? HTTPURLResponse)?.statusCode == 200 {
                            labelImg = UIImage(data: data)
                        }
                        return (dx, dy, baseImg, labelImg)
                    }
                }
            }
            for await (dx, dy, baseImg, labelImg) in group {
                if let baseImg { baseTiles.append((dx, dy, baseImg)) }
                if let labelImg { labelTiles.append((dx, dy, labelImg)) }
            }
        }

        guard baseTiles.count >= 4 else { return nil }

        let canvasImg = UIGraphicsImageRenderer(size: CGSize(width: gridSize, height: gridSize)).image { _ in
            for item in baseTiles {
                let rx = CGFloat(item.dx + 1) * tilePx
                let ry = CGFloat(item.dy + 1) * tilePx
                item.image.draw(in: CGRect(x: rx, y: ry, width: tilePx, height: tilePx))
            }
            for item in labelTiles {
                let rx = CGFloat(item.dx + 1) * tilePx
                let ry = CGFloat(item.dy + 1) * tilePx
                item.image.draw(in: CGRect(x: rx, y: ry, width: tilePx, height: tilePx))
            }
        }

        let centerX = tilePx + coord.pixelInTileX
        let centerY = tilePx + coord.pixelInTileY
        let outSize: CGFloat = 256.0

        return UIGraphicsImageRenderer(size: CGSize(width: outSize, height: outSize)).image { ctx in
            let cg = ctx.cgContext
            let cropRect = CGRect(
                x: centerX - outSize / 2.0,
                y: centerY - outSize / 2.0,
                width: outSize,
                height: outSize
            )
            if let cropped = canvasImg.cgImage?.cropping(to: cropRect) {
                UIImage(cgImage: cropped).draw(in: CGRect(x: 0, y: 0, width: outSize, height: outSize))
            }
            drawTeardropPin(in: cg, center: CGPoint(x: outSize / 2.0, y: outSize / 2.0))
        }
    }

    private static func fetchAppleMapSnapshot(lat: Double, lon: Double, mapType: MapTypeOption) async -> UIImage? {
        let options = MKMapSnapshotter.Options()
        options.region = MKCoordinateRegion(
            center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
            latitudinalMeters: 420,
            longitudinalMeters: 420
        )
        options.size = CGSize(width: 256, height: 256)
        switch mapType {
        case .satellite: options.mapType = .satellite
        case .hybrid: options.mapType = .hybrid
        case .terrain: options.mapType = .mutedStandard
        case .normal: options.mapType = .standard
        }
        return await withCheckedContinuation { cont in
            MKMapSnapshotter(options: options).start { snap, _ in
                guard let snap else {
                    cont.resume(returning: nil)
                    return
                }
                let annotated = UIGraphicsImageRenderer(size: options.size).image { ctx in
                    snap.image.draw(at: .zero)
                    drawTeardropPin(
                        in: ctx.cgContext,
                        center: snap.point(for: CLLocationCoordinate2D(latitude: lat, longitude: lon))
                    )
                }
                cont.resume(returning: annotated)
            }
        }
    }

    nonisolated static func drawTeardropPin(in ctx: CGContext, center: CGPoint) {
        ctx.saveGState()
        // Drop shadow
        ctx.setFillColor(UIColor(white: 0, alpha: 0.35).cgColor)
        ctx.fillEllipse(in: CGRect(x: center.x - 9, y: center.y + 4, width: 18, height: 6))

        let headCenter = CGPoint(x: center.x, y: center.y - 11)
        let r: CGFloat = 11
        let path = UIBezierPath()
        path.addArc(withCenter: headCenter, radius: r, startAngle: .pi * 0.15, endAngle: .pi * 0.85, clockwise: false)
        path.addLine(to: center)
        path.close()

        ctx.setFillColor(UIColor(red: 234/255, green: 67/255, blue: 53/255, alpha: 1).cgColor)
        ctx.addPath(path.cgPath)
        ctx.fillPath()

        ctx.setStrokeColor(UIColor.white.cgColor)
        ctx.setLineWidth(2.0)
        ctx.addPath(path.cgPath)
        ctx.strokePath()

        ctx.setFillColor(UIColor.white.cgColor)
        ctx.fillEllipse(in: CGRect(x: headCenter.x - 4, y: headCenter.y - 4, width: 8, height: 8))
        ctx.restoreGState()
    }

    nonisolated static func drawOfflineRadarThumbnail(sizePx: CGFloat, hasLock: Bool) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: sizePx, height: sizePx)).image { ctx in
            let cg = ctx.cgContext
            let rect = CGRect(x: 0, y: 0, width: sizePx, height: sizePx)
            cg.setFillColor(UIColor(red: 13/255, green: 21/255, blue: 38/255, alpha: 1).cgColor)
            cg.fill(rect)

            cg.setStrokeColor(UIColor(red: 30/255, green: 48/255, blue: 82/255, alpha: 1).cgColor)
            cg.setLineWidth(1.0)
            let step = sizePx / 6.0
            for i in 1..<6 {
                let p = CGFloat(i) * step
                cg.move(to: CGPoint(x: p, y: 0))
                cg.addLine(to: CGPoint(x: p, y: sizePx))
                cg.move(to: CGPoint(x: 0, y: p))
                cg.addLine(to: CGPoint(x: sizePx, y: p))
            }
            cg.strokePath()

            let center = CGPoint(x: sizePx / 2.0, y: sizePx / 2.0)
            cg.setStrokeColor(UIColor(red: 56/255, green: 189/255, blue: 248/255, alpha: 0.45).cgColor)
            for radius in [sizePx * 0.18, sizePx * 0.34] {
                cg.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
            }
            if hasLock {
                drawTeardropPin(in: cg, center: center)
            } else {
                cg.setFillColor(UIColor(red: 245/255, green: 158/255, blue: 11/255, alpha: 1).cgColor)
                cg.fillEllipse(in: CGRect(x: center.x - 8, y: center.y - 8, width: 16, height: 16))
            }
        }
    }
}
