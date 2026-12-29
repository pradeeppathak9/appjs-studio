import Foundation
import SwiftUI
import RangpixCore

enum MainTab: Hashable {
    case styles
    case travel
    case creations
}

@MainActor
@Observable
final class AppStore {
    let store: KeychainStore
    let api: StudioApiClient
    let storeKit = StoreKitManager()
    let appleAuth = AppleAuthManager()

    var showSplash = true
    var config: AppClientConfig?
    var user: AppUser?
    var plans: [Plan] = []
    var catalog = TemplateCatalog(templates: [])
    var creations: [GenerationJob] = []

    var activeTab: MainTab = .styles
    var selectedTemplate: StyleTemplate?
    var pickedPhotoData: Data?
    var activeJob: GenerationJob?
    var showProfile = false
    var showSubscribe = false
    var showTopUp = false
    var topUpForTemplate: StyleTemplate?

    var busy = false
    var generating = false
    var errorMessage: String?
    var noticeMessage: String?

    var isLoggedIn: Bool { user != nil && store.sessionToken != nil }
    var credits: Int { user?.credits ?? 0 }
    var appleIapEnabled: Bool { config?.payments.appleIap ?? false }
    var topUpPacks: [AppClientConfig.AppleTopUpPack] { config?.payments.appleTopUpPacks ?? [] }

    /// Top-ups are gated strictly to active, non-trial, non-cancelled subscribers who have run out of coins.
    var canTopUp: Bool {
        guard appleIapEnabled, !topUpPacks.isEmpty, let user else { return false }
        return user.hasActiveSubscription && user.credits < catalog.minStyleCredits
    }

    func canTopUp(for template: StyleTemplate) -> Bool {
        guard appleIapEnabled, !topUpPacks.isEmpty, let user else { return false }
        return user.hasActiveSubscription && user.credits < template.creditCost
    }

    var canUpgradeFromTrial: Bool {
        guard let user else { return false }
        return user.isOnActiveTrial && !plans.isEmpty
    }

    init() {
        let kc = KeychainStore()
        self.store = kc
        let baseStr = (Bundle.main.object(forInfoDictionaryKey: "APPJS_BASE_URL") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let baseURL = URL(string: (baseStr?.isEmpty == false ? baseStr! : "https://studio.appjs.tech/api"))!
        let appKey = (Bundle.main.object(forInfoDictionaryKey: "APPJS_APP_KEY") as? String) ?? ""
        self.api = StudioApiClient(
            baseURL: baseURL,
            appKey: appKey,
            deviceId: kc.deviceId,
            tokenProvider: { kc.sessionToken }
        )
    }

    func bootstrap() async {
        let start = Date()
        storeKit.startTransactionListener { [weak self] jws, type in
            guard let self else { return false }
            return await self.syncAppleTransaction(jws: jws, isSubscription: type == .autoRenewable)
        }
        await refreshAll()
        let elapsed = Date().timeIntervalSince(start)
        if elapsed < 0.75 {
            try? await Task.sleep(for: .seconds(0.75 - elapsed))
        }
        showSplash = false
    }

    func refreshAll() async {
        do {
            config = try await api.appConfig()
        } catch {
            errorMessage = error.localizedDescription
        }
        if store.sessionToken != nil {
            do {
                user = try await api.me()
            } catch ApiError.http(let status, _, _) where status == 401 {
                store.sessionToken = nil
                user = nil
            } catch {
                errorMessage = error.localizedDescription
            }
        }
        if let fetchedPlans = try? await api.plans() {
            plans = fetchedPlans
        }
        if isLoggedIn || config?.requireLogin == false {
            if let list = try? await api.templates() {
                catalog = TemplateCatalog(templates: list)
            }
            if let jobs = try? await api.generations() {
                creations = jobs
            }
        }
        let productIds = plans.compactMap(\.appleProductId) + topUpPacks.map(\.productId)
        await storeKit.loadProducts(ids: productIds)
    }

    // MARK: - Sign-in

    func signInWithApple() async {
        busy = true
        errorMessage = nil
        defer { busy = false }
        do {
            let cred = try await appleAuth.signIn()
            let res = try await api.signInApple(idToken: cred.identityToken, name: cred.fullName)
            store.sessionToken = res.token
            user = res.user
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func signInWithGoogle() async {
        busy = true
        errorMessage = nil
        defer { busy = false }
        do {
            let idToken = try await GoogleAuthManager.signIn(serverClientID: config?.signIn.googleClientId)
            let res = try await api.signInGoogle(idToken: idToken)
            store.sessionToken = res.token
            user = res.user
            await refreshAll()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func sendOtp(phone: String) async -> OtpSendResponse? {
        busy = true
        errorMessage = nil
        defer { busy = false }
        do {
            return try await api.sendOtp(phone: phone)
        } catch {
            errorMessage = error.localizedDescription
            return nil
        }
    }

    func verifyOtp(challengeId: String, code: String) async -> Bool {
        busy = true
        errorMessage = nil
        defer { busy = false }
        do {
            let res = try await api.verifyOtp(challengeId: challengeId, code: code)
            store.sessionToken = res.token
            user = res.user
            await refreshAll()
            return true
        } catch {
            errorMessage = error.localizedDescription
            return false
        }
    }

    func logout() async {
        try? await api.logout()
        store.sessionToken = nil
        user = nil
        creations = []
        selectedTemplate = nil
        pickedPhotoData = nil
        showProfile = false
    }

    func deleteAccount() async {
        busy = true
        errorMessage = nil
        defer { busy = false }
        do {
            try await api.deleteAccount()
            store.sessionToken = nil
            user = nil
            creations = []
            showProfile = false
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    // MARK: - Style Selection & Generation

    func openTemplateFromHome(_ template: StyleTemplate) {
        // Clear any previously picked photo when selecting a fresh style from Home/Travel.
        pickedPhotoData = nil
        selectedTemplate = template
    }

    func switchTemplateInUpload(_ template: StyleTemplate) {
        selectedTemplate = template
    }

    func generate(template: StyleTemplate, photoData: Data, variables: [String: String]) async {
        if credits < template.creditCost {
            if canTopUp(for: template) {
                topUpForTemplate = template
                showTopUp = true
            } else {
                showSubscribe = true
            }
            return
        }
        generating = true
        errorMessage = nil
        defer { generating = false }
        let slotName = template.inputs.first?.name ?? "photo"
        do {
            var job = try await api.createGeneration(
                slug: template.slug,
                files: [(slotName, "photo.jpg", "image/jpeg", photoData)],
                variables: variables
            )
            if let remaining = job.credits, let current = user {
                user = AppUser(
                    id: current.id, name: current.name, email: current.email, phone: current.phone,
                    photoUrl: current.photoUrl, signIn: current.signIn, credits: remaining,
                    subscription: current.subscription, trialUsed: current.trialUsed
                )
            }
            // Poll until succeeded or failed
            for attempt in 0..<45 {
                if job.status == "succeeded" || job.status == "failed" { break }
                try await Task.sleep(for: .seconds(attempt < 15 ? 2 : 4))
                job = try await api.generationStatus(id: job.id)
            }
            if job.status == "succeeded" {
                activeJob = job
                if let latest = try? await api.generations() { creations = latest }
            } else {
                errorMessage = job.error?.message ?? "Could not generate image. Coins were refunded."
                if let refreshed = try? await api.me() { user = refreshed }
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    // MARK: - StoreKit 2 Purchases

    func buySubscription(plan: Plan) async {
        guard let pid = plan.appleProductId, let product = storeKit.product(for: pid) else {
            errorMessage = "This plan isn't available on the App Store yet."
            return
        }
        busy = true
        errorMessage = nil
        noticeMessage = nil
        defer { busy = false }
        do {
            let outcome = try await storeKit.purchase(product: product, appAccountToken: user.flatMap { UUID(uuidString: $0.id) })
            switch outcome {
            case .verified(let jws, let finish):
                let order = try await api.verifyAppleSubscription(signedTransaction: jws)
                if order.status == "active" {
                    await finish()
                    user = try await api.me()
                    noticeMessage = "Plan active! You have \(creditsLabel(credits))."
                    showSubscribe = false
                }
            case .userCancelled:
                noticeMessage = "Purchase cancelled."
            case .pending:
                noticeMessage = "Purchase pending approval."
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func buyTopUp(pack: AppClientConfig.AppleTopUpPack) async {
        guard let product = storeKit.product(for: pack.productId) else {
            errorMessage = "This coin pack isn't available on the App Store yet."
            return
        }
        busy = true
        errorMessage = nil
        noticeMessage = nil
        defer { busy = false }
        do {
            let outcome = try await storeKit.purchase(product: product, appAccountToken: user.flatMap { UUID(uuidString: $0.id) })
            switch outcome {
            case .verified(let jws, let finish):
                let order = try await api.verifyAppleTopUp(signedTransaction: jws)
                if order.status == "paid" {
                    await finish()
                    user = try await api.me()
                    noticeMessage = "Added \(creditsLabel(order.credits))!"
                    showTopUp = false
                }
            case .userCancelled:
                noticeMessage = "Purchase cancelled."
            case .pending:
                noticeMessage = "Purchase pending approval."
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func restorePurchases() async {
        busy = true
        errorMessage = nil
        defer { busy = false }
        do {
            try await storeKit.restorePurchases()
            if let refreshed = try? await api.me() { user = refreshed }
            noticeMessage = "Purchases restored."
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func syncAppleTransaction(jws: String, isSubscription: Bool) async -> Bool {
        do {
            if isSubscription {
                let order = try await api.verifyAppleSubscription(signedTransaction: jws)
                if order.status == "active", let refreshed = try? await api.me() { user = refreshed }
                return order.status == "active"
            } else {
                let order = try await api.verifyAppleTopUp(signedTransaction: jws)
                if order.status == "paid", let refreshed = try? await api.me() { user = refreshed }
                return order.status == "paid"
            }
        } catch {
            return false
        }
    }
}
