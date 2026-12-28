import StoreKit
import SwiftUI
import RangpixCore

struct ProfileView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var showDeleteConfirm = false
    @State private var showManageSubscriptions = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if let user = store.user {
                        HStack(spacing: 14) {
                            Text(user.initials)
                                .font(RFont.body(18, weight: .bold))
                                .foregroundStyle(RColors.ink)
                                .frame(width: 52, height: 52)
                                .background(RColors.surface)
                                .clipShape(Circle())
                            VStack(alignment: .leading, spacing: 3) {
                                Text(user.name ?? "Rangpix User")
                                    .font(RFont.body(18, weight: .bold))
                                    .foregroundStyle(RColors.ink)
                                if let identity = user.email ?? user.phone {
                                    Text(identity)
                                        .font(RFont.body(13))
                                        .foregroundStyle(RColors.muted)
                                }
                            }
                        }

                        BalanceCard(user: user)

                        VStack(spacing: 2) {
                            if user.hasActiveSubscription {
                                profileRow(icon: "creditcard", title: "Manage subscription") {
                                    showManageSubscriptions = true
                                }
                                if store.canTopUp {
                                    profileRow(icon: "plus.circle", title: "Top up coins") {
                                        dismiss()
                                        store.topUpForTemplate = nil
                                        store.showTopUp = true
                                    }
                                }
                            } else {
                                profileRow(icon: "sparkles", title: user.subscription != nil ? "Subscribe again" : "Subscribe") {
                                    dismiss()
                                    store.showSubscribe = true
                                }
                            }

                            profileRow(icon: "arrow.clockwise", title: "Restore purchases") {
                                Task { await store.restorePurchases() }
                            }

                            profileRow(icon: "rectangle.portrait.and.arrow.right", title: "Log out") {
                                Task { await store.logout() }
                            }

                            Button {
                                showDeleteConfirm = true
                            } label: {
                                Text("Delete account")
                                    .font(RFont.body(15, weight: .semibold))
                                    .foregroundStyle(RColors.error)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.vertical, 16)
                            }
                        }
                    }
                }
                .padding(20)
            }
            .background(RColors.background.ignoresSafeArea())
            .navigationTitle("Profile")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Close") { dismiss() }
                        .foregroundStyle(RColors.ink)
                }
            }
            .manageSubscriptionsSheet(isPresented: $showManageSubscriptions)
            .alert("Delete account?", isPresented: $showDeleteConfirm) {
                Button("Cancel", role: .cancel) {}
                Button("Delete", role: .destructive) {
                    Task { await store.deleteAccount() }
                }
            } message: {
                Text("This permanently removes your personal details and remaining coins.")
            }
        }
    }

    private func profileRow(icon: String, title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .frame(width: 22)
                    .foregroundStyle(RColors.ink2)
                Text(title)
                    .font(RFont.body(15, weight: .medium))
                    .foregroundStyle(RColors.ink)
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(RColors.muted)
            }
            .padding(.vertical, 16)
        }
    }
}

private struct BalanceCard: View {
    let user: AppUser

    private var headerLabel: String {
        guard let sub = user.subscription, sub.status == "active", !sub.cancelAtPeriodEnd else {
            return "No active plan"
        }
        return sub.trial ? "\(sub.plan.name) · trial" : sub.plan.name
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(headerLabel)
                .font(RFont.body(14, weight: .semibold))
                .foregroundStyle(RColors.onBrand.opacity(0.82))
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text("\(user.credits)")
                    .font(RFont.display(44))
                    .foregroundStyle(RColors.onBrand)
                Text(user.credits == 1 ? "coin left" : "coins left")
                    .font(RFont.body(16, weight: .semibold))
                    .foregroundStyle(RColors.onBrand.opacity(0.85))
            }
            Text("An image takes 10 coins.")
                .font(RFont.body(13))
                .foregroundStyle(RColors.onBrand.opacity(0.75))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(20)
        .background(RColors.brand)
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}
