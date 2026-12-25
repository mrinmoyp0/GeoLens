import Foundation
import MapKit

struct TileCoordinate {
    let zoom: Int
    let tileX: Int
    let tileY: Int
    let pixelInTileX: CGFloat
    let pixelInTileY: CGFloat
}

enum MapUrlAndTileMath {
    static let tileSizePx = 256

    static func buildGoogleStaticMapUrl(
        latitude: Double,
        longitude: Double,
        zoom: Int,
        widthPx: Int,
        heightPx: Int,
        mapType: MapTypeOption,
        apiKey: String
    ) -> URL? {
        let clampedZoom = min(max(zoom, 1), 21)
        let w = min(max(widthPx, 64), 640)
        let h = min(max(heightPx, 64), 640)
        let markerRaw = String(format: "color:red|%.6f,%.6f", locale: Locale(identifier: "en_US_POSIX"), latitude, longitude)
        var components = URLComponents(string: "https://maps.googleapis.com/maps/api/staticmap")
        components?.queryItems = [
            URLQueryItem(name: "center", value: String(format: "%.6f,%.6f", locale: Locale(identifier: "en_US_POSIX"), latitude, longitude)),
            URLQueryItem(name: "zoom", value: "\(clampedZoom)"),
            URLQueryItem(name: "size", value: "\(w)x\(h)"),
            URLQueryItem(name: "scale", value: "2"),
            URLQueryItem(name: "maptype", value: mapType.googleStaticParam),
            URLQueryItem(name: "markers", value: markerRaw),
            URLQueryItem(name: "key", value: apiKey.trimmingCharacters(in: .whitespacesAndNewlines))
        ]
        return components?.url
    }

    static func buildGoogleGeocodingUrl(latitude: Double, longitude: Double, apiKey: String) -> URL? {
        var components = URLComponents(string: "https://maps.googleapis.com/maps/api/geocode/json")
        components?.queryItems = [
            URLQueryItem(name: "latlng", value: String(format: "%.6f,%.6f", locale: Locale(identifier: "en_US_POSIX"), latitude, longitude)),
            URLQueryItem(name: "key", value: apiKey.trimmingCharacters(in: .whitespacesAndNewlines))
        ]
        return components?.url
    }

    static func buildNominatimUrl(latitude: Double, longitude: Double) -> URL? {
        var components = URLComponents(string: "https://nominatim.openstreetmap.org/reverse")
        components?.queryItems = [
            URLQueryItem(name: "format", value: "jsonv2"),
            URLQueryItem(name: "lat", value: String(format: "%.6f", locale: Locale(identifier: "en_US_POSIX"), latitude)),
            URLQueryItem(name: "lon", value: String(format: "%.6f", locale: Locale(identifier: "en_US_POSIX"), longitude)),
            URLQueryItem(name: "zoom", value: "18"),
            URLQueryItem(name: "addressdetails", value: "1")
        ]
        return components?.url
    }

    static func latLonToTileFraction(latitude: Double, longitude: Double, zoom: Int) -> TileCoordinate {
        let clampedLat = min(max(latitude, -85.05112878), 85.05112878)
        let n = pow(2.0, Double(zoom))
        let xFloat = ((longitude + 180.0) / 360.0) * n
        let latRad = clampedLat * .pi / 180.0
        let yFloat = (1.0 - log(tan(latRad) + 1.0 / cos(latRad)) / .pi) / 2.0 * n

        let maxIndex = Int(n) - 1
        let tileX = min(max(Int(floor(xFloat)), 0), maxIndex)
        let tileY = min(max(Int(floor(yFloat)), 0), maxIndex)

        let pxX = CGFloat((xFloat - Double(tileX)) * Double(tileSizePx))
        let pxY = CGFloat((yFloat - Double(tileY)) * Double(tileSizePx))
        return TileCoordinate(zoom: zoom, tileX: tileX, tileY: tileY, pixelInTileX: pxX, pixelInTileY: pxY)
    }

    static func wrapTileX(_ tileX: Int, zoom: Int) -> Int {
        let count = 1 << zoom
        return ((tileX % count) + count) % count
    }

    static func buildTileUrl(mapType: MapTypeOption, zoom: Int, tileX: Int, tileY: Int) -> URL? {
        let wrappedX = wrapTileX(tileX, zoom: zoom)
        switch mapType {
        case .satellite, .hybrid:
            return URL(string: "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/\(zoom)/\(tileY)/\(wrappedX)")
        case .terrain:
            return URL(string: "https://tile.opentopomap.org/\(zoom)/\(wrappedX)/\(tileY).png")
        case .normal:
            return URL(string: "https://basemaps.cartocdn.com/rastertiles/voyager/\(zoom)/\(wrappedX)/\(tileY).png")
        }
    }

    static func buildHybridLabelOverlayUrl(zoom: Int, tileX: Int, tileY: Int) -> URL? {
        let wrappedX = wrapTileX(tileX, zoom: zoom)
        return URL(string: "https://basemaps.cartocdn.com/light_only_labels/\(zoom)/\(wrappedX)/\(tileY).png")
    }
}
