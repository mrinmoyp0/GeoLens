import SwiftUI

enum LiquidGlassTokens {
    static let accentGold = Color(red: 1.0, green: 214/255, blue: 10/255)
    static let accentSky = Color(red: 56/255, green: 189/255, blue: 248/255)
    static let surfaceDark = Color(red: 10/255, green: 16/255, blue: 27/255)
}

struct LiquidGlassCapsuleModifier: ViewModifier {
    var highlighted: Bool = false
    var tintColor: Color? = nil
    var cornerRadius: CGFloat = 999

    func body(content: Content) -> some View {
        let baseTint: Color = tintColor ?? (highlighted
            ? LiquidGlassTokens.accentGold.opacity(0.26)
            : LiquidGlassTokens.surfaceDark.opacity(0.62))

        let strokeColors: [Color] = highlighted
            ? [Color(red: 1.0, green: 238/255, blue: 138/255).opacity(0.75), LiquidGlassTokens.accentGold.opacity(0.28)]
            : [Color.white.opacity(0.32), Color.white.opacity(0.08)]

        return content
            .background {
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(.ultraThinMaterial)
                    .overlay(
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .fill(baseTint)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .strokeBorder(
                                LinearGradient(
                                    colors: strokeColors,
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                ),
                                lineWidth: highlighted ? 1.15 : 0.85
                            )
                    )
            }
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }
}

extension View {
    func liquidGlassCapsule(
        highlighted: Bool = false,
        tintColor: Color? = nil,
        cornerRadius: CGFloat = 999
    ) -> some View {
        modifier(LiquidGlassCapsuleModifier(highlighted: highlighted, tintColor: tintColor, cornerRadius: cornerRadius))
    }
}

struct HudControlPill: View {
    let label: String
    let highlighted: Bool
    var enabled: Bool = true
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 11, weight: .bold))
                .foregroundColor(highlighted ? LiquidGlassTokens.accentGold : Color(white: 0.95))
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .liquidGlassCapsule(highlighted: highlighted)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}
