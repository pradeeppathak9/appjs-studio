import SwiftUI
import RangpixCore

struct StylesHomeView: View {
    @Environment(AppStore.self) private var store
    @State private var selectedCategory = "All"
    @State private var shuffleSeed = UInt64.random(in: .min ... .max)

    private let gridColumns = [
        GridItem(.flexible(), spacing: 12),
        GridItem(.flexible(), spacing: 12),
    ]

    var body: some View {
        let tiles = store.catalog.mainScrollStyles(category: selectedCategory, seed: shuffleSeed)

        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                TopBarHeader(title: "Rangpix")

                if selectedCategory == "All", !store.catalog.trending.isEmpty {
                    TabView {
                        ForEach(store.catalog.trending) { template in
                            TrendingHeroCard(template: template, api: store.api) {
                                store.openTemplateFromHome(template)
                            }
                            .padding(.horizontal, 16)
                        }
                    }
                    .tabViewStyle(.page(indexDisplayMode: .automatic))
                    .frame(height: 340)
                }

                if store.catalog.categoryNames.count > 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(store.catalog.categoryNames, id: \.self) { label in
                                let isSelected = selectedCategory == label
                                Button {
                                    selectedCategory = label
                                } label: {
                                    Text(label)
                                        .font(RFont.body(14, weight: .semibold))
                                        .foregroundStyle(isSelected ? RColors.onBrand : RColors.ink)
                                        .padding(.horizontal, 18)
                                        .frame(height: 40)
                                        .background(isSelected ? RColors.ink : Color.clear)
                                        .clipShape(Capsule())
                                        .overlay(
                                            Capsule()
                                                .stroke(isSelected ? RColors.ink : RColors.border, lineWidth: 1)
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }

                LazyVGrid(columns: gridColumns, spacing: 12) {
                    ForEach(tiles) { template in
                        TemplateTileCard(template: template, api: store.api) {
                            store.openTemplateFromHome(template)
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
            .padding(.bottom, 28)
        }
        .background(RColors.background.ignoresSafeArea())
        .refreshable { await store.refreshAll() }
    }
}

struct TrendingHeroCard: View {
    let template: StyleTemplate
    let api: StudioApiClient
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .bottomLeading) {
                AuthAsyncImage(urlPath: template.coverUrl, api: api)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()

                LinearGradient(
                    colors: [.clear, .clear, RColors.background.opacity(0.92)],
                    startPoint: .top,
                    endPoint: .bottom
                )

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        if template.isNew {
                            Text("New")
                                .font(RFont.body(11, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(RColors.red)
                                .clipShape(Capsule())
                        }
                        Spacer()
                        CoinPill(count: template.creditCost, compact: true)
                    }
                    Spacer()
                    Text(template.title)
                        .font(RFont.display(24))
                        .foregroundStyle(.white)
                    if !template.description.isEmpty {
                        Text(template.description)
                            .font(RFont.body(13))
                            .foregroundStyle(RColors.ink2)
                            .lineLimit(2)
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

struct TemplateTileCard: View {
    let template: StyleTemplate
    let api: StudioApiClient
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            ZStack(alignment: .bottomLeading) {
                AuthAsyncImage(urlPath: template.coverUrl, api: api)
                    .frame(maxWidth: .infinity)
                    .frame(height: 210)
                    .clipped()

                LinearGradient(
                    colors: [.clear, RColors.background.opacity(0.88)],
                    startPoint: .center,
                    endPoint: .bottom
                )

                VStack(alignment: .leading) {
                    HStack {
                        if template.isNew {
                            Text("New")
                                .font(RFont.body(10, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(RColors.red)
                                .clipShape(Capsule())
                        }
                        Spacer()
                        CoinPill(count: template.creditCost, compact: true)
                    }
                    Spacer()
                    Text(template.title)
                        .font(RFont.body(14, weight: .semibold))
                        .foregroundStyle(.white)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }
                .padding(10)
            }
            .frame(height: 210)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
