import Foundation
import Testing
@testable import RangpixCore

@Test func creditsLabelAlwaysUsesCoins() {
    #expect(creditsLabel(0) == "0 coins")
    #expect(creditsLabel(1) == "1 coin")
    #expect(creditsLabel(50) == "50 coins")
}

@Test func priceFormatting() {
    #expect(formatPrice(minor: 900, currency: "INR") == "₹9")
    #expect(formatPrice(minor: 49900, currency: "INR") == "₹499")
    #expect(formatPrice(minor: 49950, currency: "INR") == "₹499.50")
}

@Test func decodeAppConfigWithAppleFields() throws {
    let json = """
    {
      "app": {"slug": "restyle-ai-ios", "name": "Rangpix", "description": "", "platform": "ios"},
      "sign_in": {
        "google": true,
        "apple": true,
        "phone": true,
        "google_client_id": "123.apps.googleusercontent.com",
        "phone_provider": "msg91",
        "firebase_project_id": null
      },
      "require_login": true,
      "payments": {
        "provider": "none",
        "google_play": false,
        "apple_iap": true,
        "apple_topup_packs": [
          {"product_id": "com.appjs.restyle.coins_100", "credits": 100, "price_minor": 9900, "currency": "INR"}
        ]
      }
    }
    """
    let cfg = try JSONDecoder().decode(AppClientConfig.self, from: Data(json.utf8))
    #expect(cfg.signIn.apple == true)
    #expect(cfg.signIn.google == true)
    #expect(cfg.signIn.phone == true)
    #expect(cfg.payments.appleIap == true)
    #expect(cfg.payments.appleTopUpPacks.count == 1)
    #expect(cfg.payments.appleTopUpPacks[0].credits == 100)
}

@Test func templateCatalogSplitsTravelAndStyles() {
    func makeTemplate(_ slug: String, category: String, tags: [String] = []) -> StyleTemplate {
        StyleTemplate(
            id: slug,
            slug: slug,
            title: slug,
            description: "",
            mediaType: "image",
            version: 1,
            inputs: [TemplateInputSlot(name: "photo", label: "Photo", required: true)],
            variables: [],
            coverUrl: nil,
            beforeUrl: nil,
            coverGifUrl: nil,
            category: category,
            tags: tags,
            gif: false,
            creditCost: 10
        )
    }

    let catalog = TemplateCatalog(templates: [
        makeTemplate("travel-anywhere", category: "Travel", tags: ["new"]),
        makeTemplate("paris-eiffel", category: "Travel", tags: ["trending"]),
        makeTemplate("dubai-night", category: "Travel"),
        makeTemplate("cinematic-noir", category: "Cinematic", tags: ["trending"]),
        makeTemplate("retro-90s", category: "Retro"),
    ])

    #expect(catalog.travelAnywhere?.slug == "travel-anywhere")
    #expect(catalog.travelDestinations.map(\.slug) == ["paris-eiffel", "dubai-night"])
    #expect(catalog.styles.map(\.slug) == ["cinematic-noir", "retro-90s"])
    #expect(catalog.trending.map(\.slug) == ["paris-eiffel", "cinematic-noir"])
    #expect(catalog.categories.map(\.name) == ["Cinematic", "Retro"])
}

@Test func apiClientHeadersAndMultipartBody() throws {
    let client = StudioApiClient(
        baseURL: URL(string: "https://studio.appjs.tech/api")!,
        appKey: "cak_test_123",
        deviceId: "dev_abc",
        tokenProvider: { "cas_tok_999" }
    )
    let req = try client.makeRequest(path: "/v1/app/me")
    #expect(req.url?.absoluteString == "https://studio.appjs.tech/api/v1/app/me")
    #expect(req.value(forHTTPHeaderField: "X-App-Key") == "cak_test_123")
    #expect(req.value(forHTTPHeaderField: "X-Device-Id") == "dev_abc")
    #expect(req.value(forHTTPHeaderField: "X-App-Features") == "inputs,video_output")
    #expect(req.value(forHTTPHeaderField: "Authorization") == "Bearer cas_tok_999")

    let multipart = try StudioApiClient.buildMultipartBody(
        boundary: "B1",
        files: [("photo", "me.jpg", "image/jpeg", Data("JPEG".utf8))],
        variables: ["destination": "Paris"]
    )
    let text = String(decoding: multipart, as: UTF8.self)
    #expect(text.contains("name=\"photo\"; filename=\"me.jpg\""))
    #expect(text.contains("name=\"variables\""))
    #expect(text.contains("Paris"))
}

@Test func appUserSubscriptionEligibility() {
    let activeSub = UserSubscription(
        id: "s1",
        plan: PlanRef(id: "p1", slug: "monthly", name: "Monthly"),
        status: "active",
        provider: "apple_iap",
        trial: false,
        trialEndsAt: nil,
        currentPeriodStart: nil,
        currentPeriodEnd: nil,
        nextCreditGrantAt: nil,
        cancelAtPeriodEnd: false
    )
    let user = AppUser(
        id: "u1",
        name: "Pradeep Pathak",
        email: "p@example.com",
        phone: nil,
        photoUrl: nil,
        signIn: "apple",
        credits: 0,
        subscription: activeSub,
        trialUsed: true
    )
    #expect(user.initials == "PP")
    #expect(user.hasActiveSubscription == true)
    #expect(user.isOnActiveTrial == false)
}
