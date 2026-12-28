import StoreKit
import SwiftUI
import RangpixCore

struct SubscribeView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss

    private var primaryPlan: Plan? { store.plans.first }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    VStack(spacing: 8) {
                        Text(store.canUpgradeFromTrial ? "Upgrade to full plan" : "Unlock all AI styles & Travel")
                            .font(RFont.display(28))
                            .foregroundStyle(RColors.ink)
                            .multilineTextAlignment(.center)
                        Text("Create stunning portraits, New Year GIFs, and dream travel photos in seconds.")
                            .font(RFont.body(14))
                            .foregroundStyle(RColors.muted)
                            .multilineTextAlignment(.center)
                    }
                    .padding(.top, 12)

                    if let plan = primaryPlan {
                        let skProduct = store.storeKit.product(for: plan.appleProductId)
                        let showTrial = plan.trialEnabled && (store.user?.trialUsed == false) && !store.canUpgradeFromTrial
                        let trialImages = max(1, plan.trialCredits / 10)
                        let monthlyImages = max(1, plan.creditsPerMonth / 10)

                        VStack(alignment: .leading, spacing: 12) {
                            HStack {
                                Text(plan.name)
                                    .font(RFont.body(18, weight: .bold))
                                    .foregroundStyle(RColors.ink)
                                Spacer()
                                Text(skProduct?.displayPrice ?? formatPrice(minor: plan.priceMinor, currency: plan.currency))
                                    .font(RFont.display(24))
                                    .foregroundStyle(RColors.brand)
                            }
                            Text("\(creditsLabel(plan.creditsPerMonth)) every month (~\(monthlyImages) images)")
                                .font(RFont.body(14))
                                .foregroundStyle(RColors.ink2)
                            if showTrial {
                                Text("Start with \(trialImages) images (\(creditsLabel(plan.trialCredits))) for \(formatPrice(minor: plan.trialPriceMinor, currency: plan.currency)), then \(formatPrice(minor: plan.priceMinor, currency: plan.currency))/month. Cancel anytime in App Store settings.")
                                    .font(RFont.body(13))
                                    .foregroundStyle(RColors.muted)
                            }
                        }
                        .padding(18)
                        .background(RColors.surface)
                        .overlay(RoundedRectangle(cornerRadius: 20).stroke(RColors.brand.opacity(0.6), lineWidth: 1.5))
                        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))

                        if let err = store.errorMessage {
                            Text(err)
                                .font(RFont.body(13))
                                .foregroundStyle(RColors.error)
                        }

                        PrimaryButton(
                            title: showTrial
                                ? "Try \(trialImages) images for \(formatPrice(minor: plan.trialPriceMinor, currency: plan.currency))"
                                : "Subscribe — \(skProduct?.displayPrice ?? formatPrice(minor: plan.priceMinor, currency: plan.currency))/mo",
                            loading: store.busy
                        ) {
                            Task { await store.buySubscription(plan: plan) }
                        }
                    } else {
                        Text("Plans are loading…")
                            .font(RFont.body(14))
                            .foregroundStyle(RColors.muted)
                    }

                    Button("Restore purchases") {
                        Task { await store.restorePurchases() }
                    }
                    .font(RFont.body(14, weight: .medium))
                    .foregroundStyle(RColors.ink2)

                    HStack(spacing: 16) {
                        Link("Terms", destination: URL(string: "https://appjs.tech/terms")!)
                        Link("Privacy", destination: URL(string: "https://appjs.tech/privacy")!)
                    }
                    .font(RFont.body(12))
                    .foregroundStyle(RColors.muted)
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
