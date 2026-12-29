import SwiftUI

@main
struct RangpixApp: App {
    @State private var appStore = AppStore()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(appStore)
                .preferredColorScheme(.dark)
                .task {
                    await appStore.bootstrap()
                }
        }
    }
}

private struct RootView: View {
    @Environment(AppStore.self) private var store

    var body: some View {
        ZStack {
            RColors.background.ignoresSafeArea()
            if store.showSplash {
                SplashView()
            } else if !store.isLoggedIn && (store.config?.requireLogin ?? true) {
                LoginView()
            } else {
                MainTabView()
            }
        }
    }
}
