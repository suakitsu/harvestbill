import SwiftUI

enum GlassTheme {
    static let canvasBg = Color(hex: 0xF2F6FC)
    static let cardBg = Color.white.opacity(0.86)
    static let cardSolid = Color.white
    static let cardBorder = Color(hex: 0xDCE7F5)
    static let primary = Color(hex: 0x2563EB)
    static let primarySoft = Color(hex: 0xE8F0FE)
    static let accent = Color(hex: 0x3B82F6)
    static let incomeGreen = Color(hex: 0x16A34A)
    static let expenseRed = Color(hex: 0xDC2626)
    static let transferSlate = Color(hex: 0x64748B)
    static let inkPrimary = Color(hex: 0x0F172A)
    static let inkSecondary = Color(hex: 0x64748B)
    static let strokeSoft = Color(hex: 0xE2E8F0)
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}

struct GlassCardModifier: ViewModifier {
    var cornerRadius: CGFloat = 22
    func body(content: Content) -> some View {
        content
            .background(GlassTheme.cardBg)
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(GlassTheme.cardBorder, lineWidth: 0.9)
            )
    }
}

extension View {
    func glassCard(cornerRadius: CGFloat = 22) -> some View {
        modifier(GlassCardModifier(cornerRadius: cornerRadius))
    }
}
