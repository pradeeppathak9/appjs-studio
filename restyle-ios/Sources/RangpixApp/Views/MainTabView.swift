import SwiftUI
import RangpixCore

struct MainTabView: View {
    @Environment(AppStore.self) private var store

    var body: some View {
        @Bindable var store = store
        TabView(selection: $store.activeTab) {
            StylesHomeView()
                .tabItem { Label("Styles", systemImage: "sparkles") }
                .tag(MainTab.styles)

            TravelView()
                .tabItem { Label("Travel", systemImage: "airplane") }
                .tag(MainTab.travel)

            MyCreationsView()
                .tabItem { Label("My creations", systemImage: "photo.on.rectangle.angled") }
                .tag(MainTab.creations)
        }
        .tint(RColors.brand)
        .sheet(isPresented: $store.showProfile) {
            ProfileView()
        }
        .sheet(isPresented: $store.showSubscribe) {
            SubscribeView()
        }
        .sheet(isPresented: $store.showTopUp) {
            TopUpView(forTemplate: store.topUpForTemplate)
        }
        .fullScreenCover(item: $store.selectedTemplate) { template in
            UploadView(template: template)
        }
        .fullScreenCover(item: $store.activeJob) { job in
            ResultView(job: job)
        }
    }
}

struct TopBarHeader: View {
    @Environment(AppStore.self) private var store
    let title: String
    var subtitle: String? = nil

    var body: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(RFont.display(28))
                    .foregroundStyle(RColors.ink)
                if let subtitle {
                    Text(subtitle)
                        .font(RFont.body(13))
                        .foregroundStyle(RColors.muted)
                }
            }
            Spacer()
            HStack(spacing: 10) {
                Button {
                    if store.canTopUp {
                        store.topUpForTemplate = nil
                        store.showTopUp = true
                    } else if store.user?.hasActiveSubscription != true {
                        store.showSubscribe = true
                    }
                } label: {
                    CoinPill(count: store.credits, compact: true)
                }

                Button {
                    store.showProfile = true
                } label: {
                    Text(store.user?.initials ?? "R")
                        .font(RFont.body(13, weight: .bold))
                        .foregroundStyle(RColors.ink)
                        .frame(width: 36, height: 36)
                        .background(RColors.surface)
                        .overlay(Circle().stroke(RColors.border, lineWidth: 1))
                        .clipShape(Circle())
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
    }
}
