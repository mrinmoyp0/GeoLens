import SwiftUI

struct BottomGpsStampCard: View {
    let snapshot: LocationSnapshot
    let mapImage: UIImage?
    let config: StampConfig
    var compact: Bool = false
    var onCardTap: () -> Void
    var onRefreshTap: () -> Void

    var body: some View {
        let isLight = config.template == .lightCard
        let primaryColor = isLight ? Color(red: 15/255, green: 23/255, blue: 42/255) : Color.white
        let secondaryColor = isLight ? Color(red: 51/255, green: 65/255, blue: 85/255) : Color(red: 220/255, green: 228/255, blue: 240/255)
        let mutedColor = isLight ? Color(red: 71/255, green: 85/255, blue: 105/255) : Color(red: 156/255, green: 176/255, blue: 204/255)
        let accentColor = isLight ? Color(red: 2/255, green: 132/255, blue: 199/255) : LiquidGlassTokens.accentSky

        let mapBoxSize: CGFloat = compact ? 52 : 74
        let pad: CGFloat = compact ? 7 : 9
        let radius: CGFloat = compact ? 14 : 18
        let showMap = config.showMapThumbnail && config.template != .minimalBar

        let cardTint: Color = switch config.template {
        case .darkGlass: Color(red: 9/255, green: 14/255, blue: 24/255).opacity(0.76)
        case .lightCard: Color(red: 248/255, green: 250/255, blue: 252/255).opacity(0.90)
        case .minimalBar: Color(red: 8/255, green: 13/255, blue: 22/255).opacity(0.70)
        }

        HStack(spacing: compact ? 8 : 10) {
            RoundedRectangle(cornerRadius: 2)
                .fill(accentColor)
                .frame(width: 2.5, height: compact ? 42 : 66)

            if showMap {
                ZStack {
                    if let mapImage {
                        Image(uiImage: mapImage)
                            .resizable()
                            .scaledToFill()
                    } else {
                        Color(red: 15/255, green: 23/255, blue: 42/255)
                        Image(systemName: "mappin.circle.fill")
                            .foregroundColor(.red)
                            .font(.system(size: compact ? 18 : 24))
                    }
                }
                .frame(width: mapBoxSize, height: mapBoxSize)
                .clipShape(RoundedRectangle(cornerRadius: compact ? 8 : 11, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: compact ? 8 : 11, style: .continuous)
                        .stroke(Color.white.opacity(0.45), lineWidth: 0.9)
                )
            }

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(snapshot.hasCoordinates ? snapshot.address.title : "Acquiring GPS...")
                        .font(.system(size: compact ? 12 : 13.5, weight: .bold))
                        .foregroundColor(primaryColor)
                        .lineLimit(1)

                    Spacer(minLength: 4)

                    HStack(spacing: 3) {
                        Circle()
                            .fill(snapshot.hasCoordinates ? Color(red: 16/255, green: 185/255, blue: 129/255) : Color(red: 245/255, green: 158/255, blue: 11/255))
                            .frame(width: 5, height: 5)
                        Text(accuracyBadgeText)
                            .font(.system(size: 9, weight: .bold))
                            .foregroundColor(snapshot.hasCoordinates ? Color(red: 16/255, green: 185/255, blue: 129/255) : Color(red: 245/255, green: 158/255, blue: 11/255))
                    }
                    .padding(.horizontal, 5)
                    .padding(.vertical, 2)
                    .background(
                        Capsule()
                            .fill((snapshot.hasCoordinates ? Color.green : Color.orange).opacity(0.18))
                    )
                }

                if config.showAddress {
                    Text(snapshot.hasCoordinates ? snapshot.address.fullAddress : "Waiting for GPS & address lookup...")
                        .font(.system(size: compact ? 10 : 10.8))
                        .foregroundColor(secondaryColor)
                        .lineLimit(compact ? 1 : 2)
                }

                if config.showCoordinates {
                    Text(coordinateText)
                        .font(.system(size: compact ? 9.8 : 10.5, weight: .semibold, design: .monospaced))
                        .foregroundColor(accentColor)
                        .lineLimit(1)
                }

                if !compact, let meta = metadataLine {
                    Text(meta)
                        .font(.system(size: 9.8))
                        .foregroundColor(mutedColor)
                        .lineLimit(1)
                }

                if config.showTimestamp {
                    Text(CoordinateFormatter.formatTimestamp(snapshot.timestamp))
                        .font(.system(size: compact ? 9 : 9.6))
                        .foregroundColor(mutedColor)
                        .lineLimit(1)
                }

                let note = config.customNote.trimmingCharacters(in: .whitespacesAndNewlines)
                if !compact && !note.isEmpty {
                    Text("Note: \(note)")
                        .font(.system(size: 9.8, weight: .medium))
                        .foregroundColor(secondaryColor)
                        .lineLimit(1)
                }
            }

            Button(action: onRefreshTap) {
                Image(systemName: "location.viewfinder")
                    .font(.system(size: compact ? 15 : 17))
                    .foregroundColor(accentColor)
                    .frame(width: compact ? 28 : 34, height: compact ? 28 : 34)
            }
            .buttonStyle(.plain)
        }
        .padding(pad)
        .liquidGlassCapsule(tintColor: cardTint, cornerRadius: radius)
        .contentShape(Rectangle())
        .onTapGesture(perform: onCardTap)
    }

    private var accuracyBadgeText: String {
        if snapshot.hasCoordinates, let acc = snapshot.accuracyMeters {
            return String(format: "±%.0fm", locale: Locale(identifier: "en_US_POSIX"), acc)
        }
        return snapshot.hasCoordinates ? "GPS" : "WAIT"
    }

    private var coordinateText: String {
        guard let lat = snapshot.latitude, let lon = snapshot.longitude else {
            return "Lat --°--'--\"  •  Long --°--'--\""
        }
        return config.coordFormat == .decimal
            ? CoordinateFormatter.formatDecimalPair(latitude: lat, longitude: lon)
            : CoordinateFormatter.formatDmsPair(latitude: lat, longitude: lon)
    }

    private var metadataLine: String? {
        var parts: [String] = []
        if config.showPlusCode && !snapshot.address.plusCode.isEmpty {
            parts.append(snapshot.address.plusCode)
        }
        if config.showAltitudeAndAccuracy, let alt = snapshot.altitudeMeters {
            parts.append(String(format: "Alt %.0fm", locale: Locale(identifier: "en_US_POSIX"), alt))
        }
        if config.showCompassAndSpeed {
            if let bearing = snapshot.effectiveBearing {
                parts.append(CoordinateFormatter.formatBearing(bearing))
            }
            if let spd = snapshot.speedMps, spd >= 0.4 {
                parts.append(String(format: "%.1f km/h", locale: Locale(identifier: "en_US_POSIX"), spd * 3.6))
            }
        }
        return parts.isEmpty ? nil : parts.joined(separator: "  •  ")
    }
}
