import SwiftUI
import RangpixCore

struct LoginView: View {
    @Environment(AppStore.self) private var store
    @State private var phoneInput = ""
    @State private var otpChallenge: OtpSendResponse?
    @State private var otpCode = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    BeforeAfterHeroCard()
                        .padding(.top, 8)

                    VStack(spacing: 6) {
                        Text("Turn any photo into art")
                            .font(RFont.display(28))
                            .foregroundStyle(RColors.ink)
                            .multilineTextAlignment(.center)
                        Text("AI portraits, trending styles & dream travel photos in seconds.")
                            .font(RFont.body(14))
                            .foregroundStyle(RColors.muted)
                            .multilineTextAlignment(.center)
                    }

                    if let err = store.errorMessage {
                        Text(err)
                            .font(RFont.body(13))
                            .foregroundStyle(RColors.error)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 12)
                    }

                    if let challenge = otpChallenge {
                        otpSection(challenge: challenge)
                    } else {
                        authButtons
                    }
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 32)
            }
            .background(RColors.background.ignoresSafeArea())
        }
    }

    @ViewBuilder
    private var authButtons: some View {
        VStack(spacing: 12) {
            // Sign in with Apple (required alongside Google Sign-In per App Store Guideline 4.8)
            if store.config?.signIn.apple ?? true {
                Button {
                    Task { await store.signInWithApple() }
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "apple.logo")
                            .font(.system(size: 18, weight: .semibold))
                        Text("Continue with Apple")
                            .font(RFont.body(16, weight: .semibold))
                    }
                    .foregroundStyle(.black)
                    .frame(maxWidth: .infinity)
                    .frame(height: 54)
                    .background(Color.white)
                    .clipShape(RoundedRectangle(cornerRadius: 27, style: .continuous))
                }
                .disabled(store.busy)
            }

            if store.config?.signIn.google ?? true {
                Button {
                    Task { await store.signInWithGoogle() }
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "g.circle.fill")
                            .font(.system(size: 18, weight: .semibold))
                        Text("Continue with Google")
                            .font(RFont.body(16, weight: .semibold))
                    }
                    .foregroundStyle(RColors.ink)
                    .frame(maxWidth: .infinity)
                    .frame(height: 54)
                    .background(RColors.surface)
                    .overlay(RoundedRectangle(cornerRadius: 27).stroke(RColors.border, lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 27, style: .continuous))
                }
                .disabled(store.busy)
            }

            if store.config?.signIn.phone ?? true {
                HStack {
                    Rectangle().fill(RColors.border).frame(height: 1)
                    Text("or phone number")
                        .font(RFont.body(12))
                        .foregroundStyle(RColors.muted)
                    Rectangle().fill(RColors.border).frame(height: 1)
                }
                .padding(.vertical, 4)

                HStack(spacing: 10) {
                    Text("+91")
                        .font(RFont.body(15, weight: .semibold))
                        .foregroundStyle(RColors.ink)
                        .padding(.horizontal, 14)
                        .frame(height: 52)
                        .background(RColors.surface)
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(RColors.border, lineWidth: 1))
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                    TextField("10-digit mobile number", text: $phoneInput)
                        .keyboardType(.phonePad)
                        .font(RFont.body(15))
                        .foregroundStyle(RColors.ink)
                        .padding(.horizontal, 14)
                        .frame(height: 52)
                        .background(RColors.surface)
                        .overlay(RoundedRectangle(cornerRadius: 14).stroke(RColors.border, lineWidth: 1))
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }

                PrimaryButton(
                    title: "Send OTP",
                    loading: store.busy,
                    disabled: phoneInput.filter(\.isNumber).count < 10
                ) {
                    Task {
                        if let res = await store.sendOtp(phone: phoneInput) {
                            otpChallenge = res
                            otpCode = ""
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func otpSection(challenge: OtpSendResponse) -> some View {
        VStack(spacing: 14) {
            Text("Enter the 6-digit code sent to \(challenge.phone)")
                .font(RFont.body(14))
                .foregroundStyle(RColors.ink2)

            TextField("000000", text: $otpCode)
                .keyboardType(.numberPad)
                .multilineTextAlignment(.center)
                .font(RFont.display(26))
                .foregroundStyle(RColors.ink)
                .frame(height: 56)
                .background(RColors.surface)
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(RColors.borderStrong, lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

            PrimaryButton(
                title: "Verify & Continue",
                loading: store.busy,
                disabled: otpCode.filter(\.isNumber).count < 6
            ) {
                Task {
                    _ = await store.verifyOtp(challengeId: challenge.challengeId, code: otpCode)
                }
            }

            Button("Change number") {
                otpChallenge = nil
                otpCode = ""
            }
            .font(RFont.body(14, weight: .medium))
            .foregroundStyle(RColors.muted)
        }
    }
}

private struct BeforeAfterHeroCard: View {
    var body: some View {
        ZStack {
            HStack(spacing: 0) {
                if let before = bundledImage("sample_before") {
                    Image(uiImage: before)
                        .resizable()
                        .scaledToFill()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .clipped()
                } else {
                    RColors.surface
                }
                if let after = bundledImage("sample_after") {
                    Image(uiImage: after)
                        .resizable()
                        .scaledToFill()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .clipped()
                } else {
                    RColors.raised
                }
            }
            Rectangle()
                .fill(RColors.brand)
                .frame(width: 2)
        }
        .frame(height: 290)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(
            HStack {
                Text("Photo")
                    .font(RFont.body(11, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(RColors.scrim)
                    .clipShape(Capsule())
                Spacer()
                Text("Paris Golden Hour")
                    .font(RFont.body(11, weight: .semibold))
                    .foregroundStyle(RColors.onBrand)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(RColors.brand)
                    .clipShape(Capsule())
            }
            .padding(12),
            alignment: .bottom
        )
    }

    private func bundledImage(_ name: String) -> UIImage? {
        if let url = Bundle.main.url(forResource: name, withExtension: "webp", subdirectory: "Images")
            ?? Bundle.main.url(forResource: name, withExtension: "webp"),
           let data = try? Data(contentsOf: url) {
            return UIImage(data: data)
        }
        return UIImage(named: name)
    }
}
