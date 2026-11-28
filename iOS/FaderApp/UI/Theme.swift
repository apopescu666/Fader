import SwiftUI
import UIKit

enum FaderTheme {
    static let accent = Color(red: 0.294, green: 0.553, blue: 0.973)
    static let accentDeep = Color(red: 0.176, green: 0.396, blue: 0.851)
    static let danger = Color(red: 0.91, green: 0.26, blue: 0.28)
    static let live = Color(red: 0.97, green: 0.33, blue: 0.30)
    static let gold = Color(red: 0.95, green: 0.66, blue: 0.23)

    static let background = dynamic(light: 0xECECEE, dark: 0x151517)
    static let card = dynamic(light: 0xFFFFFF, dark: 0x232326)
    static let sidebar = dynamic(light: 0xF5F5F7, dark: 0x1C1C1F)
    static let elevated = dynamic(light: 0xFFFFFF, dark: 0x2C2C30)
    static let separator = dynamic(light: 0xE3E3E6, dark: 0x37373C)
    static let textPrimary = dynamic(light: 0x1C1C1E, dark: 0xF4F4F6)
    static let textSecondary = dynamic(light: 0x6B6B70, dark: 0xA3A3AA)
    static let textTertiary = dynamic(light: 0x96969C, dark: 0x77777F)
    static let selected = accent.opacity(0.14)
    static let controlFill = dynamic(light: 0xF0F0F3, dark: 0x2F2F34)
    static let field = dynamic(light: 0xF1F1F4, dark: 0x2A2A2E)

    static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            UIColor(hex: traits.userInterfaceStyle == .dark ? dark : light)
        })
    }

    static let corner: CGFloat = 14
    static let cardShadow = Color.black.opacity(0.055)

    static var accentGradient: LinearGradient {
        LinearGradient(colors: [accent, accentDeep], startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    static var nowPlayingGradient: LinearGradient {
        LinearGradient(
            colors: [Color(red: 0.12, green: 0.13, blue: 0.17),
                     Color(red: 0.05, green: 0.06, blue: 0.09)],
            startPoint: .top, endPoint: .bottom
        )
    }
}

extension UIColor {
    convenience init(hex: UInt32) {
        self.init(
            red: CGFloat((hex >> 16) & 0xff) / 255,
            green: CGFloat((hex >> 8) & 0xff) / 255,
            blue: CGFloat(hex & 0xff) / 255,
            alpha: 1
        )
    }
}

extension Color {
    init(hex: UInt32) { self.init(uiColor: UIColor(hex: hex)) }
}

struct FaderSectionHeader: View {
    let title: String
    var actionTitle: String?
    var action: (() -> Void)?

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title.uppercased())
                .font(.system(size: 11, weight: .semibold))
                .tracking(0.8)
                .foregroundStyle(FaderTheme.textTertiary)
            Spacer()
            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(FaderTheme.accent)
            }
        }
        .padding(.horizontal, 4)
    }
}

struct FaderCard<Content: View>: View {
    var padding: CGFloat = 0
    @ViewBuilder var content: Content

    var body: some View {
        VStack(spacing: 0) { content }
            .padding(padding)
            .background(FaderTheme.card)
            .clipShape(RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous)
                    .strokeBorder(FaderTheme.separator.opacity(0.55), lineWidth: 0.5)
            )
            .shadow(color: FaderTheme.cardShadow, radius: 9, x: 0, y: 3)
    }
}

struct FaderDivider: View {
    var body: some View {
        Rectangle()
            .fill(FaderTheme.separator.opacity(0.55))
            .frame(height: 0.5)
            .padding(.leading, 58)
    }
}

struct FaderIconButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.94 : 1)
            .opacity(configuration.isPressed ? 0.7 : 1)
            .animation(.easeOut(duration: 0.14), value: configuration.isPressed)
    }
}

struct FaderPrimaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(.white)
            .padding(.horizontal, 18)
            .padding(.vertical, 11)
            .background(FaderTheme.accentGradient)
            .clipShape(Capsule())
            .scaleEffect(configuration.isPressed ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.85 : 1)
    }
}

struct FaderToastView: View {
    let toast: ToastMessage
    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: toast.symbol)
                .font(.system(size: 14, weight: .semibold))
            Text(toast.text)
                .font(.system(size: 13, weight: .medium))
                .lineLimit(2)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 15)
        .padding(.vertical, 11)
        .background(.ultraThinMaterial, in: Capsule())
        .background(FaderTheme.textPrimary.opacity(0.82), in: Capsule())
        .shadow(color: .black.opacity(0.2), radius: 12, y: 5)
        .transition(.move(edge: .top).combined(with: .opacity))
    }
}

struct EmptyStateView: View {
    let symbol: String
    let title: String
    let message: String
    var actionTitle: String?
    var action: (() -> Void)?

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: symbol)
                .font(.system(size: 30, weight: .light))
                .foregroundStyle(FaderTheme.accent)
                .frame(width: 64, height: 64)
                .background(FaderTheme.accent.opacity(0.11), in: Circle())
            Text(title)
                .font(.system(size: 17, weight: .semibold, design: .rounded))
                .foregroundStyle(FaderTheme.textPrimary)
            Text(message)
                .font(.system(size: 13))
                .foregroundStyle(FaderTheme.textSecondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .buttonStyle(FaderPrimaryButtonStyle())
                    .padding(.top, 2)
            }
        }
        .padding(28)
        .frame(maxWidth: .infinity)
    }
}

struct LiveBadge: View {
    var playing = true
    var body: some View {
        HStack(spacing: 5) {
            Circle()
                .fill(playing ? FaderTheme.live : FaderTheme.textTertiary)
                .frame(width: 6, height: 6)
            Text(playing ? "LIVE" : "PAUSED")
                .font(.system(size: 9, weight: .bold))
                .tracking(0.7)
                .foregroundStyle(playing ? FaderTheme.live : FaderTheme.textSecondary)
        }
        .padding(.horizontal, 7)
        .padding(.vertical, 4)
        .background((playing ? FaderTheme.live : FaderTheme.textTertiary).opacity(0.12), in: Capsule())
    }
}

struct Haptic {
    static func tap() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }
    static func select() {
        UISelectionFeedbackGenerator().selectionChanged()
    }
    static func success() {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }
}
