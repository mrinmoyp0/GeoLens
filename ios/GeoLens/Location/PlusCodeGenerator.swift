import Foundation

enum PlusCodeGenerator {
    private static let codeAlphabet = Array("23456789CFGHJMPQRVWX")
    private static let encodingBase: Double = 20.0
    private static let pairCodeLength = 10
    private static let separatorPosition = 8
    private static let separator: Character = "+"
    private static let latitudeMax: Double = 90.0
    private static let longitudeMax: Double = 180.0

    static func encode(latitude: Double, longitude: Double, codeLength: Int = pairCodeLength) -> String {
        let clampedLength = min(max(codeLength, 2), pairCodeLength)
        var lat = min(max(latitude, -latitudeMax), latitudeMax)
        if lat == latitudeMax {
            lat -= 1e-12
        }
        var lng = normalizeLongitude(longitude)

        lat += latitudeMax
        lng += longitudeMax

        var code = ""
        var digitCount = 0
        var latPlaceValue = 400.0
        var lngPlaceValue = 400.0

        while digitCount < clampedLength {
            latPlaceValue /= encodingBase
            lngPlaceValue /= encodingBase

            let latDigit = min(max(Int(floor(lat / latPlaceValue)), 0), 19)
            let lngDigit = min(max(Int(floor(lng / lngPlaceValue)), 0), 19)

            lat -= Double(latDigit) * latPlaceValue
            lng -= Double(lngDigit) * lngPlaceValue

            code.append(codeAlphabet[latDigit])
            code.append(codeAlphabet[lngDigit])
            digitCount += 2

            if digitCount == separatorPosition {
                code.append(separator)
            }
        }

        while code.count < separatorPosition {
            code.append("0")
        }
        if code.count == separatorPosition {
            code.append(separator)
        }
        return code
    }

    private static func normalizeLongitude(_ longitude: Double) -> Double {
        var lng = longitude
        while lng < -longitudeMax { lng += 360.0 }
        while lng >= longitudeMax { lng -= 360.0 }
        return lng
    }
}
