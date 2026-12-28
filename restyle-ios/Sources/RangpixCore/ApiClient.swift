import Foundation

/// HTTP client for AppJs Studio's `/v1/app/*` API (see `studio/docs/APPS_API.md`).
public final class StudioApiClient: @unchecked Sendable {
    public let baseURL: URL
    public let appKey: String
    public let deviceId: String
    private let session: URLSession
    private var tokenProvider: () -> String?

    public static let appFeatures = "inputs,video_output"

    public init(
        baseURL: URL,
        appKey: String,
        deviceId: String,
        session: URLSession = .shared,
        tokenProvider: @escaping () -> String? = { nil }
    ) {
        self.baseURL = baseURL
        self.appKey = appKey
        self.deviceId = deviceId
        self.session = session
        self.tokenProvider = tokenProvider
    }

    public func absoluteURL(for pathOrURL: String) -> URL? {
        if pathOrURL.hasPrefix("http://") || pathOrURL.hasPrefix("https://") {
            return URL(string: pathOrURL)
        }
        let trimmed = pathOrURL.hasPrefix("/") ? String(pathOrURL.dropFirst()) : pathOrURL
        return baseURL.appendingPathComponent(trimmed)
    }

    public func makeRequest(
        path: String,
        method: String = "GET",
        jsonBody: [String: Any]? = nil
    ) throws -> URLRequest {
        guard let url = absoluteURL(for: path) else {
            throw ApiError.network("Invalid API URL: \(path)")
        }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue(appKey, forHTTPHeaderField: "X-App-Key")
        req.setValue(deviceId, forHTTPHeaderField: "X-Device-Id")
        req.setValue(Self.appFeatures, forHTTPHeaderField: "X-App-Features")
        if let token = tokenProvider(), !token.isEmpty {
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        if let jsonBody {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONSerialization.data(withJSONObject: jsonBody)
        }
        return req
    }

    private func send<T: Decodable>(_ request: URLRequest, as type: T.Type) async throws -> T {
        let (data, response): (Data, URLResponse)
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw ApiError.network(error.localizedDescription)
        }
        guard let http = response as? HTTPURLResponse else {
            throw ApiError.network("Unexpected server response")
        }
        guard (200..<300).contains(http.statusCode) else {
            if let parsed = try? JSONDecoder().decode(ApiErrorBody.self, from: data) {
                throw ApiError.http(status: http.statusCode, code: parsed.error.code, message: parsed.error.message)
            }
            throw ApiError.http(status: http.statusCode, code: "http_error", message: "Request failed (\(http.statusCode))")
        }
        do {
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw ApiError.decoding("Could not decode response: \(error.localizedDescription)")
        }
    }

    public func fetchData(pathOrURL: String) async throws -> Data {
        let req = try makeRequest(path: pathOrURL, method: "GET")
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ApiError.network("Could not load media")
        }
        return data
    }

    // MARK: - Config & Auth

    public func appConfig() async throws -> AppClientConfig {
        try await send(try makeRequest(path: "/v1/app"), as: AppClientConfig.self)
    }

    public func signInApple(idToken: String, name: String? = nil) async throws -> SignInResponse {
        var body: [String: Any] = ["id_token": idToken]
        if let name, !name.isEmpty { body["name"] = name }
        return try await send(
            try makeRequest(path: "/v1/app/auth/apple", method: "POST", jsonBody: body),
            as: SignInResponse.self
        )
    }

    public func signInGoogle(idToken: String) async throws -> SignInResponse {
        try await send(
            try makeRequest(path: "/v1/app/auth/google", method: "POST", jsonBody: ["id_token": idToken]),
            as: SignInResponse.self
        )
    }

    public func signInFirebase(idToken: String) async throws -> SignInResponse {
        try await send(
            try makeRequest(path: "/v1/app/auth/firebase", method: "POST", jsonBody: ["id_token": idToken]),
            as: SignInResponse.self
        )
    }

    public func sendOtp(phone: String) async throws -> OtpSendResponse {
        try await send(
            try makeRequest(path: "/v1/app/auth/otp/send", method: "POST", jsonBody: ["phone": phone]),
            as: OtpSendResponse.self
        )
    }

    public func verifyOtp(challengeId: String, code: String) async throws -> SignInResponse {
        try await send(
            try makeRequest(
                path: "/v1/app/auth/otp/verify",
                method: "POST",
                jsonBody: ["challenge_id": challengeId, "code": code]
            ),
            as: SignInResponse.self
        )
    }

    public func logout() async throws {
        let req = try makeRequest(path: "/v1/app/auth/logout", method: "POST")
        _ = try? await session.data(for: req)
    }

    public func me() async throws -> AppUser {
        try await send(try makeRequest(path: "/v1/app/me"), as: AppUser.self)
    }

    public func deleteAccount() async throws {
        let req = try makeRequest(path: "/v1/app/me", method: "DELETE")
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else {
            throw ApiError.network("Unexpected response")
        }
        guard (200..<300).contains(http.statusCode) else {
            if let parsed = try? JSONDecoder().decode(ApiErrorBody.self, from: data) {
                throw ApiError.http(status: http.statusCode, code: parsed.error.code, message: parsed.error.message)
            }
            throw ApiError.http(status: http.statusCode, code: "delete_failed", message: "Could not delete account")
        }
    }

    // MARK: - Plans & Apple StoreKit 2 IAP

    public func plans() async throws -> [Plan] {
        try await send(try makeRequest(path: "/v1/app/plans"), as: [Plan].self)
    }

    public func verifyAppleSubscription(signedTransaction: String) async throws -> PaymentOrder {
        try await send(
            try makeRequest(
                path: "/v1/app/subscriptions/apple",
                method: "POST",
                jsonBody: ["signed_transaction": signedTransaction]
            ),
            as: PaymentOrder.self
        )
    }

    public func verifyAppleTopUp(signedTransaction: String) async throws -> TopUpOrder {
        try await send(
            try makeRequest(
                path: "/v1/app/topups/apple",
                method: "POST",
                jsonBody: ["signed_transaction": signedTransaction]
            ),
            as: TopUpOrder.self
        )
    }

    // MARK: - Templates & Generations

    public func templates() async throws -> [StyleTemplate] {
        let res = try await send(try makeRequest(path: "/v1/app/templates"), as: TemplatesResponse.self)
        return res.templates
    }

    public func generations() async throws -> [GenerationJob] {
        try await send(try makeRequest(path: "/v1/app/generations"), as: [GenerationJob].self)
    }

    public func generationStatus(id: String) async throws -> GenerationJob {
        try await send(try makeRequest(path: "/v1/app/generations/\(id)"), as: GenerationJob.self)
    }

    public func generationGif(id: String) async throws -> Data {
        try await fetchData(pathOrURL: "/v1/app/generations/\(id)/gif")
    }

    public func reportGeneration(id: String, reason: String, note: String?) async throws {
        var body: [String: Any] = ["reason": reason]
        if let note, !note.isEmpty { body["note"] = note }
        let req = try makeRequest(path: "/v1/app/generations/\(id)/report", method: "POST", jsonBody: body)
        let (_, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw ApiError.network("Could not submit report")
        }
    }

    public static func buildMultipartBody(
        boundary: String,
        files: [(fieldName: String, filename: String, mimeType: String, data: Data)],
        variables: [String: String]
    ) throws -> Data {
        var body = Data()
        for file in files {
            body.append(Data("--\(boundary)\r\n".utf8))
            body.append(Data("Content-Disposition: form-data; name=\"\(file.fieldName)\"; filename=\"\(file.filename)\"\r\n".utf8))
            body.append(Data("Content-Type: \(file.mimeType)\r\n\r\n".utf8))
            body.append(file.data)
            body.append(Data("\r\n".utf8))
        }
        if !variables.isEmpty {
            let json = try JSONSerialization.data(withJSONObject: variables)
            body.append(Data("--\(boundary)\r\n".utf8))
            body.append(Data("Content-Disposition: form-data; name=\"variables\"\r\n\r\n".utf8))
            body.append(json)
            body.append(Data("\r\n".utf8))
        }
        body.append(Data("--\(boundary)--\r\n".utf8))
        return body
    }

    public func createGeneration(
        slug: String,
        files: [(fieldName: String, filename: String, mimeType: String, data: Data)],
        variables: [String: String] = [:]
    ) async throws -> GenerationJob {
        let boundary = "Rangpix-\(UUID().uuidString)"
        var req = try makeRequest(path: "/v1/app/templates/\(slug)/generations", method: "POST")
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        req.httpBody = try Self.buildMultipartBody(boundary: boundary, files: files, variables: variables)
        return try await send(req, as: GenerationJob.self)
    }
}
