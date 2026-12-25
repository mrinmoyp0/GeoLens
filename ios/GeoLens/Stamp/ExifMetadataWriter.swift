import Foundation
import UIKit
import ImageIO
import UniformTypeIdentifiers

enum ExifMetadataWriter {
    static func jpegData(for image: UIImage, snapshot: LocationSnapshot, compressionQuality: CGFloat = 0.98) -> Data? {
        guard let cgImage = image.cgImage else {
            return image.jpegData(compressionQuality: compressionQuality)
        }
        let mutableData = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(
            mutableData,
            UTType.jpeg.identifier as CFString,
            1,
            nil
        ) else {
            return image.jpegData(compressionQuality: compressionQuality)
        }

        var metadata: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: compressionQuality
        ]

        let exifDateFormatter = DateFormatter()
        exifDateFormatter.locale = Locale(identifier: "en_US_POSIX")
        exifDateFormatter.dateFormat = "yyyy:MM:dd HH:mm:ss"
        let dateStr = exifDateFormatter.string(from: snapshot.timestamp)

        var tiffDict: [CFString: Any] = [
            kCGImagePropertyTIFFSoftware: "GeoLens GPS Map Camera",
            kCGImagePropertyTIFFDateTime: dateStr,
            kCGImagePropertyTIFFOrientation: 1
        ]
        if !snapshot.address.fullAddress.isEmpty {
            tiffDict[kCGImagePropertyTIFFImageDescription] = "\(snapshot.address.fullAddress) (\(snapshot.address.plusCode))"
        }
        metadata[kCGImagePropertyTIFFDictionary] = tiffDict

        metadata[kCGImagePropertyExifDictionary] = [
            kCGImagePropertyExifDateTimeOriginal: dateStr,
            kCGImagePropertyExifDateTimeDigitized: dateStr
        ]

        if let lat = snapshot.latitude, let lon = snapshot.longitude {
            let utcDateFmt = DateFormatter()
            utcDateFmt.locale = Locale(identifier: "en_US_POSIX")
            utcDateFmt.timeZone = TimeZone(identifier: "UTC")
            utcDateFmt.dateFormat = "yyyy:MM:dd"

            let utcTimeFmt = DateFormatter()
            utcTimeFmt.locale = Locale(identifier: "en_US_POSIX")
            utcTimeFmt.timeZone = TimeZone(identifier: "UTC")
            utcTimeFmt.dateFormat = "HH:mm:ss"

            var gpsDict: [CFString: Any] = [
                kCGImagePropertyGPSLatitude: abs(lat),
                kCGImagePropertyGPSLatitudeRef: lat >= 0 ? "N" : "S",
                kCGImagePropertyGPSLongitude: abs(lon),
                kCGImagePropertyGPSLongitudeRef: lon >= 0 ? "E" : "W",
                kCGImagePropertyGPSDateStamp: utcDateFmt.string(from: snapshot.timestamp),
                kCGImagePropertyGPSTimeStamp: utcTimeFmt.string(from: snapshot.timestamp)
            ]
            if let alt = snapshot.altitudeMeters {
                gpsDict[kCGImagePropertyGPSAltitude] = abs(alt)
                gpsDict[kCGImagePropertyGPSAltitudeRef] = alt >= 0 ? 0 : 1
            }
            if let bearing = snapshot.effectiveBearing {
                let norm = ((Double(bearing).truncatingRemainder(dividingBy: 360.0)) + 360.0).truncatingRemainder(dividingBy: 360.0)
                gpsDict[kCGImagePropertyGPSImgDirection] = norm
                gpsDict[kCGImagePropertyGPSImgDirectionRef] = "T"
            }
            metadata[kCGImagePropertyGPSDictionary] = gpsDict
        }

        CGImageDestinationAddImage(destination, cgImage, metadata as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            return image.jpegData(compressionQuality: compressionQuality)
        }
        return mutableData as Data
    }

    static func readExifCoordinates(from url: URL) -> (Double, Double)? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let gps = props[kCGImagePropertyGPSDictionary] as? [CFString: Any],
              let latVal = gps[kCGImagePropertyGPSLatitude] as? Double,
              let lonVal = gps[kCGImagePropertyGPSLongitude] as? Double else {
            return nil
        }
        let latRef = (gps[kCGImagePropertyGPSLatitudeRef] as? String) ?? "N"
        let lonRef = (gps[kCGImagePropertyGPSLongitudeRef] as? String) ?? "E"
        let lat = latRef == "S" ? -abs(latVal) : abs(latVal)
        let lon = lonRef == "W" ? -abs(lonVal) : abs(lonVal)
        return (lat, lon)
    }
}
