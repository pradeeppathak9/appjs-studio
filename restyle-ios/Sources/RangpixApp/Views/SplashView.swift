import SwiftUI

struct SplashView: View {
    var body: some View {
        ZStack {
            RColors.background.ignoresSafeArea()
            VStack(spacing: 14) {
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .fill(RColors.brand)
                    .frame(width: 80, height: 80)
                    .overlay(
                        Image(systemName: "sparkles")
                            .font(.system(size: 36, weight: .bold))
                            .foregroundStyle(RColors.onBrand)
                    )
                Text("Rangpix")
                    .font(RFont.display(34))
                    .foregroundStyle(RColors.ink)
                Text("Your photos, reimagined with AI")
                    .font(RFont.body(14))
                    .foregroundStyle(RColors.muted)
            }
        }
    }
}
