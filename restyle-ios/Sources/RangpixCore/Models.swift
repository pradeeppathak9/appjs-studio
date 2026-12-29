import Foundation

/// User-facing currency word is always "coins" (never "credits").
public func creditsLabel(_ count: Int) -> String {
    count == 1 ? "1 coin" : "\(count) coins"
}

public func formatPrice(minor: Int, currency: String) -> String {
    let symbol: String
    switch currency.uppercased() {
    case "INR": symbol = "₹"
    case "USD": symbol = "$"
    case "EUR": symbol = "€"
    default: symbol = "\(currency) "
    }
    if minor % 100 == 0 {
        return "\(symbol)\(minor / 100)"
    }
    return String(format: "%@%.2f", symbol, Double(minor) / 100.0)
}

// MARK: - App Config (/v1/app)

public struct AppClientConfig: Codable, Sendable, Equatable {
    public struct AppInfo: Codable, Sendable, Equatable {
        public let slug: String
        public let name: String
        public let description: String
        public let platform: String
    }

    public struct SignInMethods: Codable, Sendable, Equatable {
        public let google: Bool
        public let apple: Bool
        public let phone: Bool
        public let googleClientId: String?
        public let phoneProvider: String?
        public let firebaseProjectId: String?

        enum CodingKeys: String, CodingKey {
            case google, apple, phone
            case googleClientId = "google_client_id"
            case phoneProvider = "phone_provider"
            case firebaseProjectId = "firebase_project_id"
        }

        public init(
            google: Bool = false,
            apple: Bool = false,
            phone: Bool = false,
            googleClientId: String? = nil,
            phoneProvider: String? = nil,
            firebaseProjectId: String? = nil
        ) {
            self.google = google
            self.apple = apple
            self.phone = phone
            self.googleClientId = googleClientId
            self.phoneProvider = phoneProvider
            self.firebaseProjectId = firebaseProjectId
        }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            google = try c.decodeIfPresent(Bool.self, forKey: .google) ?? false
            apple = try c.decodeIfPresent(Bool.self, forKey: .apple) ?? false
            phone = try c.decodeIfPresent(Bool.self, forKey: .phone) ?? false
            googleClientId = try c.decodeIfPresent(String.self, forKey: .googleClientId)
            phoneProvider = try c.decodeIfPresent(String.self, forKey: .phoneProvider)
            firebaseProjectId = try c.decodeIfPresent(String.self, forKey: .firebaseProjectId)
        }
    }

    public struct AppleTopUpPack: Codable, Sendable, Equatable, Identifiable {
        public var id: String { productId }
        public let productId: String
        public let credits: Int
        public let priceMinor: Int
        public let currency: String

        enum CodingKeys: String, CodingKey {
            case productId = "product_id"
            case credits
            case priceMinor = "price_minor"
            case currency
        }
    }

    public struct PaymentConfig: Codable, Sendable, Equatable {
        public let provider: String
        public let googlePlay: Bool
        public let appleIap: Bool
        public let appleTopUpPacks: [AppleTopUpPack]

        enum CodingKeys: String, CodingKey {
            case provider
            case googlePlay = "google_play"
            case appleIap = "apple_iap"
            case appleTopUpPacks = "apple_topup_packs"
        }

        public init(
            provider: String = "none",
            googlePlay: Bool = false,
            appleIap: Bool = false,
            appleTopUpPacks: [AppleTopUpPack] = []
        ) {
            self.provider = provider
            self.googlePlay = googlePlay
            self.appleIap = appleIap
            self.appleTopUpPacks = appleTopUpPacks
        }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            provider = try c.decodeIfPresent(String.self, forKey: .provider) ?? "none"
            googlePlay = try c.decodeIfPresent(Bool.self, forKey: .googlePlay) ?? false
            appleIap = try c.decodeIfPresent(Bool.self, forKey: .appleIap) ?? false
            appleTopUpPacks = try c.decodeIfPresent([AppleTopUpPack].self, forKey: .appleTopUpPacks) ?? []
        }
    }

    public let app: AppInfo
    public let signIn: SignInMethods
    public let requireLogin: Bool
    public let payments: PaymentConfig

    enum CodingKeys: String, CodingKey {
        case app
        case signIn = "sign_in"
        case requireLogin = "require_login"
        case payments
    }
}

// MARK: - Auth & User (/v1/app/me, /v1/app/auth/*)

public struct PlanRef: Codable, Sendable, Equatable {
    public let id: String
    public let slug: String
    public let name: String
}

public struct UserSubscription: Codable, Sendable, Equatable {
    public let id: String
    public let plan: PlanRef
    public let status: String
    public let provider: String
    public let trial: Bool
    public let trialEndsAt: String?
    public let currentPeriodStart: String?
    public let currentPeriodEnd: String?
    public let nextCreditGrantAt: String?
    public let cancelAtPeriodEnd: Bool

    enum CodingKeys: String, CodingKey {
        case id, plan, status, provider, trial
        case trialEndsAt = "trial_ends_at"
        case currentPeriodStart = "current_period_start"
        case currentPeriodEnd = "current_period_end"
        case nextCreditGrantAt = "next_credit_grant_at"
        case cancelAtPeriodEnd = "cancel_at_period_end"
    }
}

public struct AppUser: Codable, Sendable, Equatable {
    public let id: String
    public let name: String?
    public let email: String?
    public let phone: String?
    public let photoUrl: String?
    public let signIn: String
    public let credits: Int
    public let subscription: UserSubscription?
    public let trialUsed: Bool

    enum CodingKeys: String, CodingKey {
        case id, name, email, phone, credits, subscription
        case photoUrl = "photo_url"
        case signIn = "sign_in"
        case trialUsed = "trial_used"
    }

    public var initials: String {
        let source = (name?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 }
            ?? email
            ?? phone
            ?? "R"
        let parts = source.split(whereSeparator: { $0 == " " || $0 == "@" || $0 == "." })
        let letters = parts.prefix(2).compactMap { $0.first }.map { String($0).uppercased() }.joined()
        return letters.isEmpty ? "R" : letters
    }

    /// Active full subscription (non-trial, non-cancelled). Only these users can buy coin top-ups.
    public var hasActiveSubscription: Bool {
        guard let sub = subscription else { return false }
        return sub.status == "active" && !sub.trial && !sub.cancelAtPeriodEnd && sub.provider != "trial"
    }

    /// Active paid trial (can upgrade early when out of coins).
    public var isOnActiveTrial: Bool {
        guard let sub = subscription else { return false }
        return sub.status == "active" && sub.trial && !sub.cancelAtPeriodEnd
    }
}

public struct SignInResponse: Codable, Sendable, Equatable {
    public let token: String
    public let expiresAt: String
    public let isNew: Bool
    public let user: AppUser

    enum CodingKeys: String, CodingKey {
        case token, user
        case expiresAt = "expires_at"
        case isNew = "is_new"
    }
}

public struct OtpSendResponse: Codable, Sendable, Equatable {
    public let challengeId: String
    public let phone: String
    public let expiresInS: Int
    public let resendAfterS: Int

    enum CodingKeys: String, CodingKey {
        case phone
        case challengeId = "challenge_id"
        case expiresInS = "expires_in_s"
        case resendAfterS = "resend_after_s"
    }
}

// MARK: - Plans & Orders

public struct Plan: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let slug: String
    public let name: String
    public let description: String
    public let priceMinor: Int
    public let currency: String
    public let billingPeriod: String
    public let creditsPerMonth: Int
    public let badge: String?
    public let trialEnabled: Bool
    public let trialDays: Int
    public let trialCredits: Int
    public let trialPriceMinor: Int
    public let appleProductId: String?

    enum CodingKeys: String, CodingKey {
        case id, slug, name, description, currency, badge
        case priceMinor = "price_minor"
        case billingPeriod = "billing_period"
        case creditsPerMonth = "credits_per_month"
        case trialEnabled = "trial_enabled"
        case trialDays = "trial_days"
        case trialCredits = "trial_credits"
        case trialPriceMinor = "trial_price_minor"
        case appleProductId = "apple_product_id"
    }
}

public struct PaymentOrder: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let status: String
    public let gateway: String
    public let plan: PlanRef
    public let amountMinor: Int
    public let currency: String
    public let trialDays: Int?
    public let error: String?

    enum CodingKeys: String, CodingKey {
        case id, status, gateway, plan, currency, error
        case amountMinor = "amount_minor"
        case trialDays = "trial_days"
    }
}

public struct TopUpOrder: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let status: String
    public let credits: Int
    public let amountMinor: Int
    public let currency: String
    public let error: String?

    enum CodingKeys: String, CodingKey {
        case id, status, credits, currency, error
        case amountMinor = "amount_minor"
    }
}

// MARK: - Templates & Generations

public struct TemplateInputSlot: Codable, Sendable, Equatable, Identifiable {
    public var id: String { name }
    public let name: String
    public let label: String
    public let required: Bool
}

public struct TemplateVariable: Codable, Sendable, Equatable, Identifiable {
    public var id: String { name }
    public let name: String
    public let label: String
    public let defaultValue: String?
    public let maxLength: Int?
    public let choices: [String]?

    enum CodingKeys: String, CodingKey {
        case name, label, choices
        case defaultValue = "default"
        case maxLength = "max_length"
    }
}

public struct StyleTemplate: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let slug: String
    public let title: String
    public let description: String
    public let mediaType: String
    public let version: Int
    public let inputs: [TemplateInputSlot]
    public let variables: [TemplateVariable]
    public let coverUrl: String?
    public let beforeUrl: String?
    public let coverGifUrl: String?
    public let category: String
    public let tags: [String]
    public let gif: Bool
    public let creditCost: Int

    enum CodingKeys: String, CodingKey {
        case id, slug, title, description, version, inputs, variables, category, tags, gif
        case mediaType = "media_type"
        case coverUrl = "cover_url"
        case beforeUrl = "before_url"
        case coverGifUrl = "cover_gif_url"
        case creditCost = "credit_cost"
    }

    public var isNew: Bool { tags.contains("new") }
    public var isTrending: Bool { tags.contains("trending") }
    public var hasBeforeAfterSplit: Bool { tags.contains("before-after-split") }
    public var isTravel: Bool { category.caseInsensitiveCompare("Travel") == .orderedSame }
}

public struct TemplatesResponse: Codable, Sendable, Equatable {
    public let templates: [StyleTemplate]
}

public struct GenerationAsset: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let url: String
    public let mimeType: String
    public let width: Int?
    public let height: Int?

    enum CodingKeys: String, CodingKey {
        case id, url, width, height
        case mimeType = "mime_type"
    }
}

public struct GenerationInput: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let slot: String
    public let url: String
}

public struct GenerationTemplateRef: Codable, Sendable, Equatable {
    public let id: String
    public let slug: String
    public let title: String
    public let version: Int
}

public struct GenerationErrorInfo: Codable, Sendable, Equatable {
    public let code: String
    public let message: String?
}

public struct GenerationJob: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let status: String
    public let mediaType: String
    public let template: GenerationTemplateRef?
    public let inputs: [GenerationInput]
    public let assets: [GenerationAsset]
    public let error: GenerationErrorInfo?
    public let credits: Int?
    public let createdAt: String?

    enum CodingKeys: String, CodingKey {
        case id, status, template, inputs, assets, error, credits
        case mediaType = "media_type"
        case createdAt = "created_at"
    }

    public var primaryAssetUrl: String? { assets.first?.url }
    public var primaryInputUrl: String? { inputs.first?.url }
}

public struct ApiErrorBody: Codable, Sendable {
    public struct Detail: Codable, Sendable {
        public let code: String
        public let message: String
        public let field: String?
    }
    public let error: Detail
}

public enum ApiError: Error, LocalizedError, Sendable {
    case http(status: Int, code: String, message: String)
    case network(String)
    case decoding(String)

    public var errorDescription: String? {
        switch self {
        case .http(_, _, let msg): return msg
        case .network(let msg): return msg
        case .decoding(let msg): return msg
        }
    }
}
