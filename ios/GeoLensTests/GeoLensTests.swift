import XCTest
@testable import GeoLens

final class GeoLensTests: XCTestCase {
    func testCoordinateFormatterDmsAndDecimal() {
        let dms = CoordinateFormatter.formatDmsPair(latitude: 26.09058, longitude: 91.72372)
        XCTAssertTrue(dms.contains("26°05'"))
        XCTAssertTrue(dms.contains("91°43'"))

        let decimal = CoordinateFormatter.formatDecimalPair(latitude: -33.8688, longitude: 151.2093)
        XCTAssertTrue(decimal.contains("S"))
        XCTAssertTrue(decimal.contains("E"))
    }

    func testPlusCodeEncoding() {
        let code = PlusCodeGenerator.encode(latitude: 26.09058, longitude: 91.72372)
        XCTAssertTrue(code.contains("+"))
        XCTAssertEqual(code.count, 11)
    }

    func testWebMercatorTileWrapAndMath() {
        let tile = MapUrlAndTileMath.latLonToTileFraction(latitude: 26.09058, longitude: 91.72372, zoom: 16)
        XCTAssertTrue(tile.tileX > 0)
        XCTAssertTrue(tile.tileY > 0)
        XCTAssertEqual(MapUrlAndTileMath.wrapTileX(-1, zoom: 4), 15)
    }

    func testZoomScaleRoundTrip() {
        let f = ZoomScaleMath.zoomToFraction(zoom: 3.0, minZoom: 0.5, maxZoom: 10.0)
        let back = ZoomScaleMath.fractionToZoom(fraction: f, minZoom: 0.5, maxZoom: 10.0)
        XCTAssertEqual(back, 3.0, accuracy: 0.01)
    }

    func testStampRendererDrawsValidOverlay() {
        var snap = LocationSnapshot()
        snap.latitude = 26.09058
        snap.longitude = 91.72372
        snap.accuracyMeters = 12
        snap.address = AddressDetails(
            title: "Guwahati, Assam, India",
            fullAddress: "Guwahati, Assam 781040, India",
            plusCode: "7MRH3PRF+6G",
            source: "Apple Geocoder"
        )
        let rendered = StampCardRenderer.renderOverlayCard(
            frameSize: CGSize(width: 1080, height: 1440),
            snapshot: snap,
            mapImage: nil,
            config: StampConfig()
        )
        XCTAssertNotNil(rendered)
        XCTAssertGreaterThan(rendered!.cardFrame.height, 80)
        XCTAssertGreaterThan(rendered!.cardFrame.maxY, 1300)
    }
}
