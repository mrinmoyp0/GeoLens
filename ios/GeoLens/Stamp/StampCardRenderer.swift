import UIKit
import CoreGraphics

enum StampCardRenderer {
    static func renderOverlayCard(
        frameSize: CGSize,
        snapshot: LocationSnapshot,
        mapImage: UIImage?,
        config: StampConfig
    ) -> (image: UIImage, cardFrame: CGRect)? {
        let shortEdge = max(320.0, min(frameSize.width, frameSize.height))
        let scale = min(max(shortEdge / 1080.0, 0.45), 4.5)

        let outerMargin = max(12.0, shortEdge * 0.024)
        let innerPad = 20.0 * scale
        let cornerRadius = 24.0 * scale
        let cardWidth = max(220.0, frameSize.width - outerMargin * 2.0)

        let showMap = config.showMapThumbnail && config.template != .minimalBar
        let mapSize = showMap ? min(176.0 * scale, cardWidth * 0.28) : 0.0
        let mapGap = showMap ? 18.0 * scale : 0.0
        let textWidth = max(100.0, cardWidth - innerPad * 2.0 - mapSize - mapGap)

        let isLight = config.template == .lightCard
        let primaryColor = isLight ? UIColor(red: 15/255, green: 23/255, blue: 42/255, alpha: 1) : .white
        let secondaryColor = isLight ? UIColor(red: 51/255, green: 65/255, blue: 85/255, alpha: 1) : UIColor(red: 218/255, green: 228/255, blue: 242/255, alpha: 1)
        let mutedColor = isLight ? UIColor(red: 71/255, green: 85/255, blue: 105/255, alpha: 1) : UIColor(red: 156/255, green: 176/255, blue: 204/255, alpha: 1)
        let accentColor = isLight ? UIColor(red: 2/255, green: 132/255, blue: 199/255, alpha: 1) : UIColor(red: 56/255, green: 189/255, blue: 248/255, alpha: 1)

        let titleFont = UIFont.systemFont(ofSize: 31.0 * scale, weight: .bold)
        let bodyFont = UIFont.systemFont(ofSize: 23.5 * scale, weight: .regular)
        let coordFont = UIFont.monospacedSystemFont(ofSize: 23.0 * scale, weight: .bold)
        let metaFont = UIFont.systemFont(ofSize: 20.5 * scale, weight: .regular)
        let badgeFont = UIFont.systemFont(ofSize: 19.0 * scale, weight: .bold)

        let titleText = snapshot.hasCoordinates
            ? (snapshot.address.title.isEmpty ? "GPS Location Locked" : snapshot.address.title)
            : "Acquiring GPS Signal..."

        let badgeText: String
        if snapshot.hasCoordinates, let acc = snapshot.accuracyMeters {
            badgeText = String(format: "GPS ±%.0fm", locale: Locale(identifier: "en_US_POSIX"), acc)
        } else if snapshot.hasCoordinates {
            badgeText = "GPS FIX"
        } else {
            badgeText = "WAIT"
        }

        let badgeTextSize = (badgeText as NSString).size(withAttributes: [.font: badgeFont])
        let badgePadH = 12.0 * scale
        let badgeW = badgeTextSize.width + badgePadH * 2.0 + 16.0 * scale
        let titleMaxWidth = max(60.0, textWidth - badgeW - 10.0 * scale)

        let titleAttr = NSAttributedString(string: titleText, attributes: [.font: titleFont, .foregroundColor: primaryColor])
        let titleRect = titleAttr.boundingRect(with: CGSize(width: titleMaxWidth, height: titleFont.lineHeight * 1.25), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)

        var lines: [(NSAttributedString, CGSize, CGFloat)] = []

        if config.showAddress {
            let addrText = snapshot.hasCoordinates
                ? snapshot.address.fullAddress
                : "Enable Precise Location for street address lookup"
            let attr = NSAttributedString(string: addrText, attributes: [.font: bodyFont, .foregroundColor: secondaryColor])
            let rect = attr.boundingRect(with: CGSize(width: textWidth, height: bodyFont.lineHeight * 2.15), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            lines.append((attr, rect.size, 6.0 * scale))
        }

        if config.showCoordinates {
            let coordStr: String
            if let lat = snapshot.latitude, let lon = snapshot.longitude {
                coordStr = config.coordFormat == .decimal
                    ? CoordinateFormatter.formatDecimalPair(latitude: lat, longitude: lon)
                    : CoordinateFormatter.formatDmsPair(latitude: lat, longitude: lon)
            } else {
                coordStr = "Lat --.------°  •  Long --.------°"
            }
            let attr = NSAttributedString(string: coordStr, attributes: [.font: coordFont, .foregroundColor: accentColor])
            let rect = attr.boundingRect(with: CGSize(width: textWidth, height: coordFont.lineHeight * 2.15), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            lines.append((attr, rect.size, 6.0 * scale))
        }

        var metaParts: [String] = []
        if config.showPlusCode, !snapshot.address.plusCode.isEmpty {
            metaParts.append("Plus Code: \(snapshot.address.plusCode)")
        }
        if config.showAltitudeAndAccuracy, let alt = snapshot.altitudeMeters {
            metaParts.append(String(format: "Alt: %.1fm", locale: Locale(identifier: "en_US_POSIX"), alt))
        }
        if config.showCompassAndSpeed {
            if let bearing = snapshot.effectiveBearing {
                metaParts.append("Dir: \(CoordinateFormatter.formatBearing(bearing))")
            }
            if let speed = snapshot.speedMps, speed >= 0.4 {
                metaParts.append(String(format: "%.1f km/h", locale: Locale(identifier: "en_US_POSIX"), speed * 3.6))
            }
        }
        if !metaParts.isEmpty {
            let attr = NSAttributedString(string: metaParts.joined(separator: "  •  "), attributes: [.font: metaFont, .foregroundColor: mutedColor])
            let rect = attr.boundingRect(with: CGSize(width: textWidth, height: metaFont.lineHeight * 2.1), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            lines.append((attr, rect.size, 5.0 * scale))
        }

        if config.showTimestamp {
            let ts = CoordinateFormatter.formatTimestamp(snapshot.timestamp)
            let attr = NSAttributedString(string: ts, attributes: [.font: metaFont, .foregroundColor: mutedColor])
            let rect = attr.boundingRect(with: CGSize(width: textWidth, height: metaFont.lineHeight * 1.25), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            lines.append((attr, rect.size, 5.0 * scale))
        }

        let trimmedNote = config.customNote.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedNote.isEmpty {
            let attr = NSAttributedString(string: "Note: \(trimmedNote)", attributes: [.font: bodyFont, .foregroundColor: secondaryColor])
            let rect = attr.boundingRect(with: CGSize(width: textWidth, height: bodyFont.lineHeight * 1.25), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            lines.append((attr, rect.size, 5.0 * scale))
        }

        let textBlockHeight = titleRect.height + lines.reduce(0.0) { $0 + $1.1.height + $1.2 }
        let contentHeight = max(mapSize, textBlockHeight)
        let cardHeight = contentHeight + innerPad * 2.0

        let cardBottom = frameSize.height - outerMargin
        let cardTop = max(outerMargin, cardBottom - cardHeight)
        let cardRect = CGRect(x: outerMargin, y: cardTop, width: cardWidth, height: cardHeight)

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = false

        let cardImage = UIGraphicsImageRenderer(size: cardRect.size, format: format).image { ctx in
            let cg = ctx.cgContext
            let localCardRect = CGRect(origin: .zero, size: cardRect.size)
            let path = UIBezierPath(roundedRect: localCardRect, cornerRadius: cornerRadius)

            let bgColor: UIColor
            let borderColor: UIColor
            switch config.template {
            case .darkGlass:
                bgColor = UIColor(red: 9/255, green: 14/255, blue: 24/255, alpha: 198/255)
                borderColor = UIColor(red: 56/255, green: 189/255, blue: 248/255, alpha: 110/255)
            case .lightCard:
                bgColor = UIColor(red: 248/255, green: 250/255, blue: 252/255, alpha: 226/255)
                borderColor = UIColor(red: 148/255, green: 163/255, blue: 184/255, alpha: 140/255)
            case .minimalBar:
                bgColor = UIColor(red: 6/255, green: 10/255, blue: 18/255, alpha: 170/255)
                borderColor = UIColor(white: 1.0, alpha: 70/255)
            }

            cg.setFillColor(bgColor.cgColor)
            cg.addPath(path.cgPath)
            cg.fillPath()

            cg.setStrokeColor(borderColor.cgColor)
            cg.setLineWidth(max(1.5, 2.0 * scale))
            cg.addPath(path.cgPath)
            cg.strokePath()

            // Left accent bar
            let barRect = CGRect(x: 4.0 * scale, y: 14.0 * scale, width: 5.0 * scale, height: max(12.0, cardRect.height - 28.0 * scale))
            let barPath = UIBezierPath(roundedRect: barRect, cornerRadius: 3.0 * scale)
            cg.setFillColor(accentColor.cgColor)
            cg.addPath(barPath.cgPath)
            cg.fillPath()

            // Map thumbnail
            if showMap {
                let mapRect = CGRect(
                    x: innerPad,
                    y: (cardRect.height - mapSize) / 2.0,
                    width: mapSize,
                    height: mapSize
                )
                let mapPath = UIBezierPath(roundedRect: mapRect, cornerRadius: cornerRadius * 0.65)
                cg.saveGState()
                cg.addPath(mapPath.cgPath)
                cg.clip()
                if let mapImage {
                    mapImage.draw(in: mapRect)
                } else {
                    MapTileProvider.drawOfflineRadarThumbnail(sizePx: 160, hasLock: snapshot.hasCoordinates).draw(in: mapRect)
                }
                cg.restoreGState()

                cg.setStrokeColor((isLight ? UIColor(red: 100/255, green: 116/255, blue: 139/255, alpha: 0.5) : UIColor(white: 1, alpha: 0.55)).cgColor)
                cg.setLineWidth(max(1.2, 1.5 * scale))
                cg.addPath(mapPath.cgPath)
                cg.strokePath()
            }

            // Right text column
            let textX = innerPad + mapSize + mapGap
            var curY = (cardRect.height - textBlockHeight) / 2.0

            titleAttr.draw(in: CGRect(x: textX, y: curY, width: titleMaxWidth, height: titleRect.height + 2))

            // GPS badge
            let badgeH = 30.0 * scale
            let badgeRect = CGRect(
                x: cardRect.width - innerPad - badgeW,
                y: curY + 2.0 * scale,
                width: badgeW,
                height: badgeH
            )
            let badgePath = UIBezierPath(roundedRect: badgeRect, cornerRadius: badgeH / 2.0)
            cg.setFillColor(UIColor(red: 16/255, green: 185/255, blue: 129/255, alpha: 0.16).cgColor)
            cg.addPath(badgePath.cgPath)
            cg.fillPath()

            let dotColor = snapshot.hasCoordinates
                ? UIColor(red: 16/255, green: 185/255, blue: 129/255, alpha: 1)
                : UIColor(red: 245/255, green: 158/255, blue: 11/255, alpha: 1)
            cg.setFillColor(dotColor.cgColor)
            let dotR = 4.5 * scale
            cg.fillEllipse(in: CGRect(x: badgeRect.minX + badgePadH - dotR, y: badgeRect.midY - dotR, width: dotR * 2, height: dotR * 2))

            let badgeAttr = NSAttributedString(string: badgeText, attributes: [.font: badgeFont, .foregroundColor: dotColor])
            badgeAttr.draw(at: CGPoint(x: badgeRect.minX + badgePadH + 10.0 * scale, y: badgeRect.midY - badgeTextSize.height / 2.0))

            curY += titleRect.height
            for (attr, size, gap) in lines {
                curY += gap
                attr.draw(in: CGRect(x: textX, y: curY, width: textWidth, height: size.height + 2))
                curY += size.height
            }
        }

        return (cardImage, cardRect)
    }

    static func compositeBottomStamp(
        onto baseImage: UIImage,
        snapshot: LocationSnapshot,
        mapImage: UIImage?,
        config: StampConfig
    ) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        return UIGraphicsImageRenderer(size: baseImage.size, format: format).image { _ in
            baseImage.draw(in: CGRect(origin: .zero, size: baseImage.size))
            if let overlay = renderOverlayCard(
                frameSize: baseImage.size,
                snapshot: snapshot,
                mapImage: mapImage,
                config: config
            ) {
                overlay.image.draw(in: overlay.cardFrame)
            }
        }
    }
}
