import Foundation
import UIKit
#if canImport(GoogleSignIn)
import GoogleSignIn
#endif

@MainActor
enum GoogleAuthManager {
    static func signIn(serverClientID: String?) async throws -> String {
        #if canImport(GoogleSignIn)
        guard let rootVC = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .flatMap(\.windows)
            .first(where: { $0.isKeyWindow })?.rootViewController else {
            throw NSError(domain: "GoogleAuth", code: -1, userInfo: [
                NSLocalizedDescriptionKey: "No active window for Google Sign-In."
            ])
        }
        if let iosClientID = Bundle.main.object(forInfoDictionaryKey: "GIDClientID") as? String, !iosClientID.isEmpty {
            GIDSignIn.sharedInstance.configuration = GIDConfiguration(
                clientID: iosClientID,
                serverClientID: serverClientID
            )
        }
        let result = try await GIDSignIn.sharedInstance.signIn(withPresenting: rootVC)
        guard let idToken = result.user.idToken?.tokenString else {
            throw NSError(domain: "GoogleAuth", code: -2, userInfo: [
                NSLocalizedDescriptionKey: "Google Sign-In did not return an ID token."
            ])
        }
        return idToken
        #else
        throw NSError(domain: "GoogleAuth", code: -3, userInfo: [
            NSLocalizedDescriptionKey: "Add GoogleSignIn-iOS via Swift Package Manager in Xcode to enable Google Sign-In."
        ])
        #endif
    }
}
