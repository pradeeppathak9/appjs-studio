import SwiftUI
import RangpixCore

/// Exact Rangpix dark-luxury palette matching Android `Theme.kt`.
enum RColors {
    static let brand = Color(hex: 0xFFD02E)
    static let onBrand = Color(hex: 0x10131F)
    static let brandTint = Color(hex: 0x2A271A)
    static let red = Color(hex: 0xF0401F)
    static let blue = Color(hex: 0x1F3BFF)

    static let background = Color(hex: 0x111114)
    static let surface = Color(hex: 0x1D1D22)
    static let raised = Color(hex: 0x2A2A31)
    static let selected = Color(hex: 0x3A3A43)

    static let ink = Color(hex: 0xF5F4F1)
    static let ink2 = Color(hex: 0xDAD9DF)
    static let muted = Color(hex: 0xA9A8B1)
    static let border = Color(hex: 0x34343C)
    static let borderStrong = Color(hex: 0x6B6A75)
    static let error = Color(hex: 0xFF8A7A)
    static let scrim = Color(hex: 0x111114).opacity(0.72)
}

enum RFont {
    static func display(_ size: CGFloat) -> Font {
        .custom("BricolageGrotesque-Bold", size: size)
    }

    static func body(_ size: CGFloat, weight: Font.Weight = .regular) -> Font {
        let name: String
        switch weight {
        case .bold: name = "Inter-Bold"
        case .semibold: name = "Inter-SemiBold"
        case .medium: name = "Inter-Medium"
        default: name = "Inter-Regular"
        }
        return .custom(name, size: size)
    }
}

extension Color {
    init(hex: UInt32) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: 1.0)
    }
}

struct PrimaryButton: View {
    let title: String
    var loading: Bool = false
    var disabled: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if loading {
                    ProgressView()
                        .tint(RColors.onBrand)
                }
                Text(title)
                    .font(RFont.body(16, weight: .semibold))
                    .foregroundStyle(RColors.onBrand)
            }
            .frame(maxWidth: .infinity)
            .frame(height: 54)
            .background(disabled ? RColors.raised : RColors.brand)
            .clipShape(RoundedRectangle(cornerRadius: 27, style: .continuous))
        }
        .disabled(disabled || loading)
    }
}

struct CoinPill: View {
    let count: Int
    var compact: Bool = false

    var body: some View {
        HStack(spacing: 5) {
            Image(systemName: "circle.circle.fill")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(RColors.brand)
            Text(compact ? "\(count)" : creditsLabel(count))
                .font(RFont.body(13, weight: .semibold))
                .foregroundStyle(RColors.ink)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .background(RColors.surface.opacity(0.92))
        .overlay(Capsule().stroke(RColors.border, lineWidth: 1))
        .clipShape(Capsule())
    }
}

/// Loads `/v1/app/...` images through StudioApiClient with `X-App-Key` & `Authorization` headers.
struct AuthAsyncImage: View {
    let urlPath: String?
    let api: StudioApiClient
    var contentMode: ContentMode = .fill

    @State private var imageData: Data?

    var body: some View {
        Group {
            if let imageData, let uiImage = UIImage(data: imageData) {
                Image(uiImage: uiImage)
                    .resizable()
                    .aspectRatio(contentMode: contentMode)
            } else {
                Rectangle()
                    .fill(RColors.surface)
                    .overlay(ProgressView().tint(RColors.muted))
            }
        }
        .task(id: urlPath) {
            guard let urlPath, !urlPath.isEmpty else { return }
            if let cached = ImageCache.shared.get(urlPath) {
                self.imageData = cached
                return
            }
            if let fetched = try? await api.fetchData(pathOrURL: urlPath) {
                ImageCache.shared.set(urlPath, data: fetched)
                self.imageData = fetched
            }
        }
    }
}

final class ImageCache: @unchecked Sendable {
    static let shared = ImageCache()
    private let cache = NSCache<NSString, NSData>()
    func get(_ key: String) -> Data? { cache.object(forKey: key as NSString) as Data? }
    func set(_ key: String, data: Data) { cache.setObject(data as NSData, forKey: key as NSString) }
}
