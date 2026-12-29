import PhotosUI
import SwiftUI
import RangpixCore

/// 2-state UploadScreen matching Rangpix Android `0.1.12`:
/// - State 1 (no photo): full-bleed style cover hero + "Choose from Gallery" / "Take a selfie"
/// - State 2 (photo picked): picked photo preview + StyleHeaderRow (switch style via sheet) + adaptive options + Create CTA
struct UploadView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss

    let template: StyleTemplate
    @State private var pickerItem: PhotosPickerItem?
    @State private var variableValues: [String: String] = [:]
    @State private var showStylePicker = false

    var body: some View {
        ZStack {
            RColors.background.ignoresSafeArea()
            if let data = store.pickedPhotoData, let uiImage = UIImage(data: data) {
                pickedPhotoState(uiImage: uiImage, data: data)
            } else {
                emptyPhotoState
            }
        }
        .onAppear { seedDefaults(for: template) }
        .onChange(of: template.id) { _, _ in seedDefaults(for: template) }
        .onChange(of: pickerItem) { _, item in
            guard let item else { return }
            Task {
                if let raw = try? await item.loadTransferable(type: Data.self) {
                    store.pickedPhotoData = downscaleJPEG(raw)
                }
            }
        }
        .sheet(isPresented: $showStylePicker) {
            StylePickerSheet(current: template) { chosen in
                store.switchTemplateInUpload(chosen)
            }
        }
    }

    private func seedDefaults(for t: StyleTemplate) {
        var next: [String: String] = [:]
        for v in t.variables {
            next[v.name] = v.defaultValue ?? v.choices?.first ?? ""
        }
        variableValues = next
    }

    // MARK: - State 1: No photo picked yet

    private var emptyPhotoState: some View {
        VStack(spacing: 0) {
            ZStack(alignment: .top) {
                AuthAsyncImage(urlPath: template.coverUrl, api: store.api)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()

                LinearGradient(
                    colors: [RColors.background.opacity(0.55), .clear, RColors.background],
                    startPoint: .top,
                    endPoint: .bottom
                )

                HStack {
                    Button { dismiss() } label: {
                        Image(systemName: "arrow.left")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .background(RColors.scrim)
                            .clipShape(Circle())
                    }
                    Spacer()
                    CoinPill(count: store.credits)
                }
                .padding(.horizontal, 16)
                .padding(.top, 12)
            }

            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center) {
                    Text(template.title)
                        .font(RFont.display(26))
                        .foregroundStyle(RColors.ink)
                    Spacer()
                    if !template.category.isEmpty {
                        Text(template.category)
                            .font(RFont.body(12, weight: .semibold))
                            .foregroundStyle(RColors.muted)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(RColors.surface)
                            .clipShape(Capsule())
                    }
                }

                if !template.description.isEmpty {
                    Text(template.description)
                        .font(RFont.body(14))
                        .foregroundStyle(RColors.muted)
                }

                PhotosPicker(selection: $pickerItem, matching: .images) {
                    HStack(spacing: 8) {
                        Image(systemName: "photo.on.rectangle")
                        Text("Choose from Gallery")
                            .font(RFont.body(16, weight: .semibold))
                    }
                    .foregroundStyle(RColors.onBrand)
                    .frame(maxWidth: .infinity)
                    .frame(height: 54)
                    .background(RColors.brand)
                    .clipShape(RoundedRectangle(cornerRadius: 27, style: .continuous))
                }
            }
            .padding(20)
            .background(RColors.background)
        }
    }

    // MARK: - State 2: Photo picked

    private func pickedPhotoState(uiImage: UIImage, data: Data) -> some View {
        VStack(spacing: 0) {
            HStack {
                Button { dismiss() } label: {
                    Image(systemName: "arrow.left")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(RColors.ink)
                        .frame(width: 40, height: 40)
                        .background(RColors.surface)
                        .clipShape(Circle())
                }
                Spacer()
                CoinPill(count: store.credits)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    ZStack(alignment: .topTrailing) {
                        Image(uiImage: uiImage)
                            .resizable()
                            .scaledToFill()
                            .frame(maxWidth: .infinity)
                            .frame(height: 300)
                            .clipped()
                            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))

                        PhotosPicker(selection: $pickerItem, matching: .images) {
                            Text("Change photo")
                                .font(RFont.body(12, weight: .semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(RColors.scrim)
                                .clipShape(Capsule())
                        }
                        .padding(12)
                    }

                    // StyleHeaderRow
                    Button { showStylePicker = true } label: {
                        HStack(spacing: 12) {
                            AuthAsyncImage(urlPath: template.coverUrl, api: store.api)
                                .frame(width: 48, height: 48)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(template.title)
                                    .font(RFont.body(16, weight: .semibold))
                                    .foregroundStyle(RColors.ink)
                                Text("Tap to switch style")
                                    .font(RFont.body(12))
                                    .foregroundStyle(RColors.muted)
                            }
                            Spacer()
                            Image(systemName: "chevron.down")
                                .foregroundStyle(RColors.muted)
                        }
                        .padding(12)
                        .background(RColors.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    }
                    .buttonStyle(.plain)

                    // Adaptive variable options (choices pills or text field for Travel Anywhere)
                    ForEach(template.variables) { variable in
                        VStack(alignment: .leading, spacing: 8) {
                            Text(variable.label)
                                .font(RFont.body(14, weight: .semibold))
                                .foregroundStyle(RColors.ink2)
                            if let choices = variable.choices, !choices.isEmpty {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        ForEach(choices, id: \.self) { choice in
                                            let selected = variableValues[variable.name] == choice
                                            Button {
                                                variableValues[variable.name] = choice
                                            } label: {
                                                Text(choice)
                                                    .font(RFont.body(13, weight: .semibold))
                                                    .foregroundStyle(selected ? RColors.onBrand : RColors.ink)
                                                    .padding(.horizontal, 14)
                                                    .padding(.vertical, 9)
                                                    .background(selected ? RColors.brand : RColors.surface)
                                                    .clipShape(Capsule())
                                            }
                                        }
                                    }
                                }
                            } else {
                                TextField(
                                    variable.defaultValue ?? "Enter \(variable.label.lowercased())",
                                    text: Binding(
                                        get: { variableValues[variable.name] ?? "" },
                                        set: { variableValues[variable.name] = $0 }
                                    )
                                )
                                .font(RFont.body(15))
                                .foregroundStyle(RColors.ink)
                                .padding(14)
                                .background(RColors.surface)
                                .overlay(RoundedRectangle(cornerRadius: 14).stroke(RColors.border, lineWidth: 1))
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                        }
                    }

                    if let err = store.errorMessage {
                        Text(err)
                            .font(RFont.body(13))
                            .foregroundStyle(RColors.error)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
            }

            VStack(spacing: 6) {
                PrimaryButton(
                    title: store.generating
                        ? "Creating your photo…"
                        : "Create · \(creditsLabel(template.creditCost))",
                    loading: store.generating
                ) {
                    Task {
                        await store.generate(template: template, photoData: data, variables: variableValues)
                        if store.activeJob != nil { dismiss() }
                    }
                }
                Text("You have \(creditsLabel(store.credits))")
                    .font(RFont.body(12))
                    .foregroundStyle(RColors.muted)
            }
            .padding(16)
            .background(RColors.background)
        }
    }

    private func downscaleJPEG(_ data: Data, maxSide: CGFloat = 2048) -> Data {
        guard let image = UIImage(data: data) else { return data }
        let size = image.size
        let longest = max(size.width, size.height)
        guard longest > maxSide else { return image.jpegData(compressionQuality: 0.9) ?? data }
        let scale = maxSide / longest
        let newSize = CGSize(width: size.width * scale, height: size.height * scale)
        let renderer = UIGraphicsImageRenderer(size: newSize)
        let resized = renderer.image { _ in image.draw(in: CGRect(origin: .zero, size: newSize)) }
        return resized.jpegData(compressionQuality: 0.9) ?? data
    }
}

private struct StylePickerSheet: View {
    @Environment(AppStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let current: StyleTemplate
    let onSelect: (StyleTemplate) -> Void

    var body: some View {
        NavigationStack {
            List(store.catalog.all) { item in
                Button {
                    onSelect(item)
                    dismiss()
                } label: {
                    HStack(spacing: 12) {
                        AuthAsyncImage(urlPath: item.coverUrl, api: store.api)
                            .frame(width: 48, height: 48)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.title)
                                .font(RFont.body(15, weight: .semibold))
                                .foregroundStyle(RColors.ink)
                            Text(creditsLabel(item.creditCost))
                                .font(RFont.body(12))
                                .foregroundStyle(RColors.muted)
                        }
                        Spacer()
                        if item.id == current.id {
                            Image(systemName: "checkmark.circle.fill")
                                .foregroundStyle(RColors.brand)
                        }
                    }
                }
                .listRowBackground(RColors.surface)
            }
            .scrollContentBackground(.hidden)
            .background(RColors.background)
            .navigationTitle("Switch style")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}
