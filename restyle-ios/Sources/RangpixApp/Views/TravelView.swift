import SwiftUI
import RangpixCore

struct TravelView: View {
    @Environment(AppStore.self) private var store
    private let columns = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                TopBarHeader(title: "Travel", subtitle: "Your AI Passport")

                if let hero = store.catalog.travelAnywhere {
                    TravelAnywhereHeroCard(template: hero, api: store.api) {
                        store.openTemplateFromHome(hero)
                    }
                    .padding(.horizontal, 16)
                }

                if !store.catalog.travelDestinations.isEmpty {
                    Text("Popular destinations")
                        .font(RFont.body(18, weight: .bold))
                        .foregroundStyle(RColors.ink)
                        .padding(.horizontal, 16)

                    LazyVGrid(columns: columns, spacing: 12) {
                        ForEach(store.catalog.travelDestinations) { dest in
                            TemplateTileCard(template: dest, api: store.api) {
                                store.openTemplateFromHome(dest)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
            .padding(.bottom, 28)
        }
        .background(RColors.background.ignoresSafeArea())
        .refreshable { await store.refreshAll() }
    }
}

private struct TravelAnywhereHeroCard: View {
    let template: StyleTemplate
    let api: StudioApiClient
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .bottomLeading) {
                AuthAsyncImage(urlPath: template.coverUrl, api: api)
                    .frame(maxWidth: .infinity)
                    .frame(height: 330)
                    .clipped()

                LinearGradient(
                    colors: [.clear, .clear, RColors.background.opacity(0.92)],
                    startPoint: .top,
                    endPoint: .bottom
                )

                VStack(alignment: .leading) {
                    HStack {
                        Label("Anywhere", systemImage: "mappin.and.ellipse")
                            .font(RFont.body(12, weight: .semibold))
                            .foregroundStyle(RColors.onBrand)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(RColors.brand)
                            .clipShape(Capsule())
                        Spacer()
                        CoinPill(count: template.creditCost, compact: true)
                    }
                    Spacer()
                    HStack(alignment: .bottom) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(template.title)
                                .font(RFont.display(26))
                                .foregroundStyle(.white)
                            Text("Type any city, landmark, or dream destination")
                                .font(RFont.body(13))
                                .foregroundStyle(RColors.ink2)
                        }
                        Spacer()
                        Text("Go now")
                            .font(RFont.body(14, weight: .semibold))
                            .foregroundStyle(RColors.onBrand)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(RColors.brand)
                            .clipShape(Capsule())
                    }
                }
                .padding(16)
            }
            .frame(height: 330)
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
