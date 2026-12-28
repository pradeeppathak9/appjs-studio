import StoreKit
import SwiftUI
import RangpixCore

/// Consumable StoreKit 2 coin top-up packs (gated strictly to active non-trial subscribers out of coins).
struct TopUpView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let forTemplate: StyleTemplate?

    @State private var selectedPack: AppClientConfig.AppleTopUpPack?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("Top up coins")
                        .font(RFont.display(28))
                        .foregroundStyle(RColors.ink)
                    Text("Bought coins never expire and stay in your balance.")
                        .font(RFont.body(14))
                        .foregroundStyle(RColors.muted)

                    let eligible = store.canTopUp || (forTemplate.map { store.canTopUp(for: $0) } ?? false)
                    if !eligible {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("Top-ups are available for active subscribers when coins run out.")
                                .font(RFont.body(14))
                                .foregroundStyle(RColors.ink2)
                            PrimaryButton(title: "View plans") {
                                dismiss()
                                store.showSubscribe = true
                            }
                        }
                        .padding(16)
                        .background(RColors.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                    } else {
                        VStack(spacing: 10) {
                            ForEach(store.topUpPacks) { pack in
                                let sk = store.storeKit.product(for: pack.productId)
                                let isSelected = (selectedPack ?? store.topUpPacks.first)?.id == pack.id
                                Button {
                                    selectedPack = pack
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(creditsLabel(pack.credits))
                                                .font(RFont.body(17, weight: .bold))
                                                .foregroundStyle(RColors.ink)
                                            Text("~\(max(1, pack.credits / 10)) images")
                                                .font(RFont.body(12))
                                                .foregroundStyle(RColors.muted)
                                        }
                                        Spacer()
                                        Text(sk?.displayPrice ?? formatPrice(minor: pack.priceMinor, currency: pack.currency))
                                            .font(RFont.display(22))
                                            .foregroundStyle(RColors.brand)
                                    }
                                    .padding(16)
                                    .background(isSelected ? RColors.brandTint : RColors.surface)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 16)
                                            .stroke(isSelected ? RColors.brand : RColors.border, lineWidth: isSelected ? 1.5 : 1)
                                    )
                                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if let err = store.errorMessage {
                            Text(err)
                                .font(RFont.body(13))
                                .foregroundStyle(RColors.error)
                        }

                        if let chosen = selectedPack ?? store.topUpPacks.first {
                            let sk = store.storeKit.product(for: chosen.productId)
                            PrimaryButton(
                                title: "Buy \(creditsLabel(chosen.credits)) · \(sk?.displayPrice ?? formatPrice(minor: chosen.priceMinor, currency: chosen.currency))",
                                loading: store.busy
                            ) {
                                Task { await store.buyTopUp(pack: chosen) }
                            }
                        }
                    }
                }
                .padding(20)
            }
            .background(RColors.background.ignoresSafeArea())
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Close") { dismiss() }
                        .foregroundStyle(RColors.ink)
                }
            }
        }
    }
}
