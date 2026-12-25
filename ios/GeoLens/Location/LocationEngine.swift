import Foundation
import CoreLocation
import CoreMotion
import Combine

@MainActor
final class LocationEngine: NSObject, ObservableObject {
    @Published private(set) var snapshot = LocationSnapshot()
    @Published private(set) var deviceOrientationDegrees: Int = 0

    private let locationManager = CLLocationManager()
    private let geocoder = CLGeocoder()
    private let motionManager = CMMotionManager()
    private var clockTimer: Timer?
    private var lastGeocodedCoordinate: CLLocationCoordinate2D?
    private var lastGeocodeTime: Date = .distantPast
    private var isGeocodingInFlight = false
    private var googleApiKey: String = ""

    override init() {
        super.init()
        locationManager.delegate = self
        locationManager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        locationManager.distanceFilter = 2.0
        locationManager.headingFilter = 3.0
    }

    func setGoogleApiKey(_ key: String) {
        googleApiKey = key.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    func start() {
        let status = locationManager.authorizationStatus
        if status == .notDetermined {
            locationManager.requestWhenInUseAuthorization()
        } else if status == .authorizedWhenInUse || status == .authorizedAlways {
            locationManager.startUpdatingLocation()
            if CLLocationManager.headingAvailable() {
                locationManager.startUpdatingHeading()
            }
        }

        startClock()
        startAccelerometerOrientation()
    }

    func stop() {
        locationManager.stopUpdatingLocation()
        locationManager.stopUpdatingHeading()
        clockTimer?.invalidate()
        clockTimer = nil
        motionManager.stopAccelerometerUpdates()
    }

    func forceRefresh() {
        lastGeocodedCoordinate = nil
        lastGeocodeTime = .distantPast
        if locationManager.authorizationStatus == .authorizedWhenInUse || locationManager.authorizationStatus == .authorizedAlways {
            locationManager.requestLocation()
        } else {
            locationManager.requestWhenInUseAuthorization()
        }
    }

    private func startClock() {
        clockTimer?.invalidate()
        clockTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                var next = self.snapshot
                next.timestamp = Date()
                self.snapshot = next
            }
        }
    }

    private func startAccelerometerOrientation() {
        guard motionManager.isAccelerometerAvailable else { return }
        motionManager.accelerometerUpdateInterval = 0.2
        motionManager.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
            guard let self, let acc = data?.acceleration else { return }
            let absX = abs(acc.x)
            let absY = abs(acc.y)
            // Hysteresis prevents rapid toggling when tilting forward/backward
            let current = self.deviceOrientationDegrees
            let newDeg: Int
            if absX > absY * 1.25 {
                newDeg = acc.x < 0 ? 90 : 270
            } else if absY > absX * 1.25 {
                newDeg = acc.y > 0 ? 180 : 0
            } else {
                newDeg = current
            }
            if newDeg != self.deviceOrientationDegrees {
                self.deviceOrientationDegrees = newDeg
            }
        }
    }

    private func handleLocationUpdate(_ location: CLLocation) {
        let lat = location.coordinate.latitude
        let lon = location.coordinate.longitude
        let plusCode = PlusCodeGenerator.encode(latitude: lat, longitude: lon)

        var next = snapshot
        next.latitude = lat
        next.longitude = lon
        next.altitudeMeters = location.verticalAccuracy >= 0 ? location.altitude : nil
        next.accuracyMeters = location.horizontalAccuracy >= 0 ? Float(location.horizontalAccuracy) : nil
        next.speedMps = location.speed >= 0 ? Float(location.speed) : nil
        if location.course >= 0 {
            next.bearingDegrees = Float(location.course)
        }
        next.provider = "CoreLocation GPS"
        next.timestamp = Date()
        next.isLiveFix = true
        if next.address.plusCode.isEmpty {
            next.address.plusCode = plusCode
        }
        if next.address.source == "Pending" {
            next.address.title = "GPS Fix Acquired"
            next.address.fullAddress = CoordinateFormatter.formatDmsPair(latitude: lat, longitude: lon)
        }
        snapshot = next

        maybeReverseGeocode(lat: lat, lon: lon, plusCode: plusCode)
    }

    private func maybeReverseGeocode(lat: Double, lon: Double, plusCode: String) {
        guard !isGeocodingInFlight else { return }
        let elapsed = Date().timeIntervalSince(lastGeocodeTime)
        if let prev = lastGeocodedCoordinate {
            let prevLoc = CLLocation(latitude: prev.latitude, longitude: prev.longitude)
            let curLoc = CLLocation(latitude: lat, longitude: lon)
            if prevLoc.distance(from: curLoc) < 35.0 && elapsed < 45.0 {
                return
            }
        }

        isGeocodingInFlight = true
        lastGeocodedCoordinate = CLLocationCoordinate2D(latitude: lat, longitude: lon)
        lastGeocodeTime = Date()
        let apiKey = googleApiKey

        Task {
            defer { Task { @MainActor in self.isGeocodingInFlight = false } }
            if let resolved = await resolveAddress(lat: lat, lon: lon, plusCode: plusCode, apiKey: apiKey) {
                var next = self.snapshot
                next.address = resolved
                self.snapshot = next
            }
        }
    }

    private func resolveAddress(lat: Double, lon: Double, plusCode: String, apiKey: String) async -> AddressDetails? {
        if !apiKey.isEmpty, let googleAddr = await fetchGoogleGeocode(lat: lat, lon: lon, plusCode: plusCode, key: apiKey) {
            return googleAddr
        }
        if let appleAddr = await fetchAppleGeocode(lat: lat, lon: lon, plusCode: plusCode) {
            return appleAddr
        }
        if let osmAddr = await fetchNominatimGeocode(lat: lat, lon: lon, plusCode: plusCode) {
            return osmAddr
        }
        return AddressDetails(
            title: "GPS Coordinates",
            fullAddress: "\(CoordinateFormatter.formatDecimalCompact(latitude: lat, longitude: lon)) (Offline)",
            plusCode: plusCode,
            source: "Offline GPS"
        )
    }

    private func fetchAppleGeocode(lat: Double, lon: Double, plusCode: String) async -> AddressDetails? {
        let loc = CLLocation(latitude: lat, longitude: lon)
        return await withCheckedContinuation { continuation in
            geocoder.reverseGeocodeLocation(loc) { placemarks, _ in
                guard let pm = placemarks?.first else {
                    continuation.resume(returning: nil)
                    return
                }
                let city = pm.locality ?? pm.subLocality ?? ""
                let state = pm.administrativeArea ?? ""
                let country = pm.country ?? ""
                let postal = pm.postalCode ?? ""
                let parts = [pm.name, pm.thoroughfare, pm.subLocality, city, state, postal, country]
                    .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty }
                var seen = Set<String>()
                let uniqueParts = parts.filter { seen.insert($0).inserted }
                let fullAddress = uniqueParts.joined(separator: ", ")
                let titleParts = [pm.locality ?? pm.subLocality ?? pm.name, state, country]
                    .compactMap { $0 }
                    .filter { !$0.isEmpty }
                var titleSeen = Set<String>()
                let title = titleParts.filter { titleSeen.insert($0).inserted }.joined(separator: ", ")

                continuation.resume(returning: AddressDetails(
                    title: title.isEmpty ? "Pinned Location" : title,
                    fullAddress: fullAddress.isEmpty ? CoordinateFormatter.formatDecimalCompact(latitude: lat, longitude: lon) : fullAddress,
                    city: city,
                    state: state,
                    country: country,
                    postalCode: postal,
                    plusCode: plusCode,
                    source: "Apple Geocoder"
                ))
            }
        }
    }

    private func fetchGoogleGeocode(lat: Double, lon: Double, plusCode: String, key: String) async -> AddressDetails? {
        guard let url = MapUrlAndTileMath.buildGoogleGeocodingUrl(latitude: lat, longitude: lon, apiKey: key) else { return nil }
        do {
            let (data, response) = try await URLSession.shared.data(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200,
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let results = json["results"] as? [[String: Any]],
                  let first = results.first,
                  let formatted = first["formatted_address"] as? String else { return nil }

            let components = first["address_components"] as? [[String: Any]] ?? []
            var city = ""
            var state = ""
            var country = ""
            var postal = ""
            for comp in components {
                let types = comp["types"] as? [String] ?? []
                let longName = comp["long_name"] as? String ?? ""
                if types.contains("locality") { city = longName }
                if types.contains("administrative_area_level_1") { state = longName }
                if types.contains("country") { country = longName }
                if types.contains("postal_code") { postal = longName }
            }
            let title = [city, state, country].filter { !$0.isEmpty }.joined(separator: ", ")
            return AddressDetails(
                title: title.isEmpty ? formatted : title,
                fullAddress: formatted,
                city: city,
                state: state,
                country: country,
                postalCode: postal,
                plusCode: plusCode,
                source: "Google Maps API"
            )
        } catch {
            return nil
        }
    }

    private func fetchNominatimGeocode(lat: Double, lon: Double, plusCode: String) async -> AddressDetails? {
        guard let url = MapUrlAndTileMath.buildNominatimUrl(latitude: lat, longitude: lon) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 8.0)
        req.setValue("GeoLens-iOS/1.0", forHTTPHeaderField: "User-Agent")
        do {
            let (data, response) = try await URLSession.shared.data(for: req)
            guard (response as? HTTPURLResponse)?.statusCode == 200,
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let displayName = json["display_name"] as? String else { return nil }
            let addr = json["address"] as? [String: Any] ?? [:]
            let city = (addr["city"] as? String) ?? (addr["town"] as? String) ?? (addr["village"] as? String) ?? ""
            let state = addr["state"] as? String ?? ""
            let country = addr["country"] as? String ?? ""
            let postal = addr["postcode"] as? String ?? ""
            let title = [city, state, country].filter { !$0.isEmpty }.joined(separator: ", ")
            return AddressDetails(
                title: title.isEmpty ? "Resolved Location" : title,
                fullAddress: displayName,
                city: city,
                state: state,
                country: country,
                postalCode: postal,
                plusCode: plusCode,
                source: "OpenStreetMap"
            )
        } catch {
            return nil
        }
    }
}

extension LocationEngine: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor [weak self] in
            guard let self else { return }
            if status == .authorizedWhenInUse || status == .authorizedAlways {
                self.locationManager.startUpdatingLocation()
                if CLLocationManager.headingAvailable() {
                    self.locationManager.startUpdatingHeading()
                }
            }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        Task { @MainActor [weak self] in
            self?.handleLocationUpdate(loc)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateHeading newHeading: CLHeading) {
        let heading = newHeading.trueHeading >= 0 ? newHeading.trueHeading : newHeading.magneticHeading
        guard heading >= 0 else { return }
        Task { @MainActor [weak self] in
            guard let self else { return }
            var next = self.snapshot
            next.compassDegrees = Float(heading)
            self.snapshot = next
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // Keep waiting for subsequent fixes
    }
}
