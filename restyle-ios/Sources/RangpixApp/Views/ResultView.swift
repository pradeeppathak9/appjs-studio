import SwiftUI
import RangpixCore

struct ResultView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss

    let job: GenerationJob
    @State private var splitRatio: CGFloat = 0.5
    @State private var showReportSheet = false
    @State private var reportReason = "other"
    @State private var reportNote = ""
    @State private var statusBanner: String?
    @State private var resultImage: UIImage?

    var body: some View {
        ZStack {
            RColors.background.ignoresSafeArea()
            VStack(spacing: 16) {
                HStack {
                    Button { dismiss() } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(RColors.ink)
                            .frame(width: 40, height: 40)
                            .background(RColors.surface)
                            .clipShape(Circle())
                    }
                    Spacer()
                    Text(job.template?.title ?? "Result")
                        .font(RFont.body(16, weight: .semibold))
                        .foregroundStyle(RColors.ink)
                    Spacer()
                    Button { showReportSheet = true } label: {
                        Image(systemName: "flag")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(RColors.muted)
                            .frame(width: 40, height: 40)
                            .background(RColors.surface)
                            .clipShape(Circle())
                    }
                }
                .padding(.horizontal, 16)

                // Interactive Before / After viewer
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        AuthAsyncImage(urlPath: job.primaryAssetUrl, api: store.api, contentMode: .fit)
                            .frame(width: geo.size.width, height: geo.size.height)

                        if let beforePath = job.primaryInputUrl {
                            AuthAsyncImage(urlPath: beforePath, api: store.api, contentMode: .fit)
                                .frame(width: geo.size.width, height: geo.size.height)
                                .mask(
                                    HStack(spacing: 0) {
                                        Rectangle().frame(width: geo.size.width * splitRatio)
                                        Spacer(minLength: 0)
                                    }
                                )

                            Rectangle()
                                .fill(RColors.brand)
                                .frame(width: 2, height: geo.size.height)
                                .offset(x: geo.size.width * splitRatio - 1)
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { value in
                                splitRatio = min(max(value.location.x / max(geo.size.width, 1), 0.05), 0.95)
                            }
                    )
                }
                .padding(.horizontal, 16)

                if let statusBanner {
                    Text(statusBanner)
                        .font(RFont.body(13, weight: .medium))
                        .foregroundStyle(RColors.brand)
                }

                HStack(spacing: 12) {
                    PrimaryButton(title: "Save photo") {
                        if let img = resultImage {
                            UIImageWriteToSavedPhotosAlbum(img, nil, nil, nil)
                            statusBanner = "Saved to Photos!"
                        }
                    }
                    if let img = resultImage {
                        ShareLink(item: Image(uiImage: img), preview: SharePreview(job.template?.title ?? "Rangpix", image: Image(uiImage: img))) {
                            Image(systemName: "square.and.arrow.up")
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(RColors.ink)
                                .frame(width: 54, height: 54)
                                .background(RColors.surface)
                                .clipShape(Circle())
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
            }
        }
        .task {
            if let path = job.primaryAssetUrl, let data = try? await store.api.fetchData(pathOrURL: path) {
                resultImage = UIImage(data: data)
            }
        }
        .sheet(isPresented: $showReportSheet) {
            NavigationStack {
                Form {
                    Picker("Reason", selection: $reportReason) {
                        Text("Sexual content").tag("sexual")
                        Text("Violent").tag("violent")
                        Text("Hateful").tag("hateful")
                        Text("Illegal / likeness misuse").tag("illegal")
                        Text("Other").tag("other")
                    }
                    TextField("Optional note", text: $reportNote)
                }
                .navigationTitle("Report image")
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Submit") {
                            Task {
                                try? await store.api.reportGeneration(id: job.id, reason: reportReason, note: reportNote)
                                showReportSheet = false
                                statusBanner = "Thanks — our team will review it."
                            }
                        }
                    }
                }
            }
        }
    }
}
