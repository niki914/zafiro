import SwiftUI

struct ZafiroFullScreenEditorLayout<Content: View>: View {
    private let descriptionKey: LocalizedStringKey
    private let errorMessage: String?
    private let onDismissError: (() -> Void)?
    private let onBackgroundTap: (() -> Void)?
    private let content: Content

    init(
        descriptionKey: LocalizedStringKey,
        errorMessage: String? = nil,
        onDismissError: (() -> Void)? = nil,
        onBackgroundTap: (() -> Void)? = nil,
        @ViewBuilder content: () -> Content
    ) {
        self.descriptionKey = descriptionKey
        self.errorMessage = errorMessage
        self.onDismissError = onDismissError
        self.onBackgroundTap = onBackgroundTap
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(descriptionKey)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
                .onTapGesture { onBackgroundTap?() }

            if let trimmedError = errorMessage?.trimmingCharacters(in: .whitespacesAndNewlines),
               !trimmedError.isEmpty {
                errorBanner(trimmedError)
            }

            content
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background {
            ZafiroFullScreenEditorColors.pageBackground
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture { onBackgroundTap?() }
        }
    }

    private func errorBanner(_ message: String) -> some View {
        HStack(alignment: .center, spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(.red)
                .accessibilityHidden(true)

            Text(message)
                .font(.subheadline)
                .foregroundStyle(.red)
                .fixedSize(horizontal: false, vertical: true)

            Spacer(minLength: 8)

            if let onDismissError {
                Button(action: onDismissError) {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .frame(width: 24, height: 24)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("common.close"))
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(
            ZafiroFullScreenEditorColors.cardBackground,
            in: RoundedRectangle(cornerRadius: 12, style: .continuous)
        )
    }
}

struct ZafiroFullScreenEditorCard<Content: View>: View {
    private let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        content
            .background(
                ZafiroFullScreenEditorColors.cardBackground,
                in: RoundedRectangle(cornerRadius: 14, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.06), lineWidth: 0.5)
            )
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

struct ZafiroFullScreenTextEditor: View {
    @Binding private var text: String
    private let placeholderKey: LocalizedStringKey
    private let isMonospaced: Bool
    private let disablesAutocorrection: Bool
    private let isDisabled: Bool
    private let isFocused: FocusState<Bool>.Binding

    init(
        text: Binding<String>,
        placeholderKey: LocalizedStringKey,
        isMonospaced: Bool = false,
        disablesAutocorrection: Bool = false,
        isDisabled: Bool = false,
        isFocused: FocusState<Bool>.Binding
    ) {
        self._text = text
        self.placeholderKey = placeholderKey
        self.isMonospaced = isMonospaced
        self.disablesAutocorrection = disablesAutocorrection
        self.isDisabled = isDisabled
        self.isFocused = isFocused
    }

    var body: some View {
        ZafiroFullScreenEditorCard {
            ZStack(alignment: .topLeading) {
                TextEditor(text: $text)
                    .font(isMonospaced ? .body.monospaced() : .body)
                    .scrollContentBackground(.hidden)
                    .scrollDismissesKeyboard(.interactively)
                    .autocorrectionDisabled(disablesAutocorrection)
                    #if os(iOS)
                    .textInputAutocapitalization(disablesAutocorrection ? .never : .sentences)
                    #endif
                    .focused(isFocused)
                    .disabled(isDisabled)
                    .padding(.horizontal, editorHorizontalPadding)
                    .padding(.vertical, editorVerticalPadding)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                if text.isEmpty {
                    Text(placeholderKey)
                        .font(isMonospaced ? .body.monospaced() : .body)
                        .foregroundStyle(.tertiary)
                        .allowsHitTesting(false)
                        .padding(.horizontal, placeholderHorizontalInset)
                        .padding(.vertical, 12)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    // WHY: match UITextView/NSTextView lineFragmentPadding (5pt) and UIKit top textContainerInset (8pt).
    private var editorHorizontalPadding: CGFloat {
        #if os(iOS)
        8
        #else
        10
        #endif
    }

    private var editorVerticalPadding: CGFloat {
        #if os(iOS)
        4
        #else
        12
        #endif
    }

    private var placeholderHorizontalInset: CGFloat {
        editorHorizontalPadding + 5
    }
}

private enum ZafiroFullScreenEditorColors {
    static var pageBackground: Color {
        #if os(iOS)
        Color(uiColor: .systemGroupedBackground)
        #else
        Color(nsColor: .windowBackgroundColor)
        #endif
    }

    static var cardBackground: Color {
        #if os(iOS)
        Color(uiColor: .secondarySystemGroupedBackground)
        #else
        Color(nsColor: .controlBackgroundColor)
        #endif
    }
}
