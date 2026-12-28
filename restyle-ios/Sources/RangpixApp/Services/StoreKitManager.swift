import Foundation
import StoreKit
import RangpixCore

/// StoreKit 2 manager for subscriptions (auto-renewable + introductory offer) and consumable coin packs.
/// Works locally in Xcode Simulator with `Config/Rangpix.storekit` without an Apple Developer account.
@MainActor
@Observable
final class StoreKitManager {
    private(set) var products: [String: Product] = [:]
    private(set) var loadingProducts = false
    private var updatesTask: Task<Void, Never>?

    func loadProducts(ids: [String]) async {
        let unique = Array(Set(ids.filter { !$0.isEmpty }))
        guard !unique.isEmpty else { return }
        loadingProducts = true
        defer { loadingProducts = false }
        if let loaded = try? await Product.products(for: unique) {
            var map = products
            for p in loaded { map[p.id] = p }
            products = map
        }
    }

    func product(for id: String?) -> Product? {
        guard let id else { return nil }
        return products[id]
    }

    func startTransactionListener(onVerified: @escaping @MainActor (String, Product.ProductType) async -> Bool) {
        updatesTask?.cancel()
        updatesTask = Task {
            for await result in Transaction.updates {
                guard case .verified(let tx) = result else { continue }
                let ok = await onVerified(result.jwsRepresentation, tx.productType)
                if ok { await tx.finish() }
            }
        }
    }

    enum PurchaseOutcome {
        case verified(jws: String, finish: () async -> Void)
        case userCancelled
        case pending
    }

    func purchase(product: Product, appAccountToken: UUID?) async throws -> PurchaseOutcome {
        var options: Set<Product.PurchaseOption> = []
        if let appAccountToken {
            options.insert(.appAccountToken(appAccountToken))
        }
        let result = try await product.purchase(options: options)
        switch result {
        case .success(let verification):
            switch verification {
            case .verified(let tx):
                return .verified(jws: verification.jwsRepresentation) {
                    await tx.finish()
                }
            case .unverified(_, let err):
                throw err
            }
        case .userCancelled:
            return .userCancelled
        case .pending:
            return .pending
        @unknown default:
            return .pending
        }
    }

    func restorePurchases() async throws {
        try await AppStore.sync()
    }
}
