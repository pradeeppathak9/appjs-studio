import SwiftUI
import RangpixCore

struct MyCreationsView: View {
    @Environment(AppStore.self) private var store
    private let columns = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                TopBarHeader(title: "My creations")

                let succeeded = store.creations.filter { $0.status == "succeeded" && $0.primaryAssetUrl != nil }
                if succeeded.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "photo.stack")
                            .font(.system(size: 40))
                            .foregroundStyle(RColors.muted)
                        Text("No creations yet")
                            .font(RFont.body(17, weight: .semibold))
                            .foregroundStyle(RColors.ink)
                        Text("Pick a style or Travel destination to create your first AI photo.")
                            .font(RFont.body(14))
                            .foregroundStyle(RColors.muted)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 80)
                    .padding(.horizontal, 32)
                } else {
                    LazyVGrid(columns: columns, spacing: 12) {
                        ForEach(succeeded) { job in
                            Button {
                                store.activeJob = job
                            } label: {
                                ZStack(alignment: .bottomLeading) {
                                    AuthAsyncImage(urlPath: job.primaryAssetUrl, api: store.api)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 220)
                                        .clipped()
                                    LinearGradient(
                                        colors: [.clear, RColors.background.opacity(0.85)],
                                        startPoint: .center,
                                        endPoint: .bottom
                                    )
                                    Text(job.template?.title ?? "Creation")
                                        .font(RFont.body(13, weight: .semibold))
                                        .foregroundStyle(.white)
                                        .lineLimit(1)
                                        .padding(10)
                                }
                                .frame(height: 220)
                                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                            }
                            .buttonStyle(.plain)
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
