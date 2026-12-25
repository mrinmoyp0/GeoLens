import Foundation

enum CoordinateFormatter {
    static func formatDecimalPair(latitude: Double, longitude: Double) -> String {
        let latDir = latitude >= 0 ? "N" : "S"
        let lonDir = longitude >= 0 ? "E" : "W"
        return String(
            format: "Lat %.6f° %@  •  Long %.6f° %@",
            locale: Locale(identifier: "en_US_POSIX"),
            abs(latitude),
            latDir,
            abs(longitude),
            lonDir
        )
    }

    static func formatDecimalCompact(latitude: Double, longitude: Double) -> String {
        String(
            format: "%.6f, %.6f",
            locale: Locale(identifier: "en_US_POSIX"),
            latitude,
            longitude
        )
    }

    static func formatDmsPair(latitude: Double, longitude: Double) -> String {
        "\(toDms(latitude, isLatitude: true))  •  \(toDms(longitude, isLatitude: false))"
    }

    static func toDms(_ decimal: Double, isLatitude: BooleanCompat) -> String {
        let hemi: String
        if isLatitude {
            hemi = decimal >= 0 ? "N" : "S"
        } else {
            hemi = decimal >= 0 ? "E" : "W"
        }
        let absVal = abs(decimal)
        let degrees = Int(floor(absVal))
        let minutesFull = (absVal - Double(degrees)) * 60.0
        let minutes = Int(floor(minutesFull))
        let seconds = (minutesFull - Double(minutes)) * 60.0
        return String(
            format: "%d°%02d'%05.2f\"%@",
            locale: Locale(identifier: "en_US_POSIX"),
            degrees,
            minutes,
            seconds,
            hemi
        )
    }

    typealias BooleanCompat = Bool

    static func formatBearing(_ degrees: Float?) -> String {
        guard let degrees, !degrees.isNaN else { return "--" }
        let normalized = ((degrees.truncatingRemainder(dividingBy: 360)) + 360)
            .truncatingRemainder(dividingBy: 360)
        let directions = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"]
        let idx = Int((normalized + 22.5) / 45.0) % 8
        return "\(directions[idx]) \(Int(normalized.rounded()))°"
    }

    private static let dateFormatter: DateFormatter = {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "dd MMM yyyy, hh:mm:ss a"
        return df
    }()

    static func formatTimestamp(_ date: Date, timeZone: TimeZone = .current) -> String {
        dateFormatter.timeZone = timeZone
        let offsetSec = timeZone.secondsFromGMT(for: date)
        let offsetMin = offsetSec / 60
        let sign = offsetMin >= 0 ? "+" : "-"
        let absMin = abs(offsetMin)
        let tzText = String(
            format: "GMT%@%02d:%02d",
            locale: Locale(identifier: "en_US_POSIX"),
            sign,
            absMin / 60,
            absMin % 60
        )
        return "\(dateFormatter.string(from: date)) \(tzText)"
    }

    static func googleMapsWebUrl(latitude: Double, longitude: Double) -> URL? {
        URL(string: String(
            format: "https://maps.google.com/?q=%.6f,%.6f",
            locale: Locale(identifier: "en_US_POSIX"),
            latitude,
            longitude
        ))
    }

    static func appleMapsUrl(latitude: Double, longitude: Double) -> URL? {
        URL(string: String(
            format: "https://maps.apple.com/?ll=%.6f,%.6f&q=GeoLens%%20Pin",
            locale: Locale(identifier: "en_US_POSIX"),
            latitude,
            longitude
        ))
    }
}
