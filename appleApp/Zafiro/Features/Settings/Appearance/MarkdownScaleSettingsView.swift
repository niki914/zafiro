import CoreGraphics
import SwiftUI

struct MarkdownScaleSettingsView: View {
    let store: AppPreferencesStore

    @State private var draftScale: CGFloat
    @State private var hasUserEdited = false
    @State private var hasPendingCommit = false

    init(store: AppPreferencesStore) {
        self.store = store
        _draftScale = State(initialValue: store.markdownScale)
    }

    private var draftPercent: Int {
        Int((draftScale * 100).rounded())
    }

    private var isAtDefault: Bool {
        abs(draftScale - AppPreferencesStore.defaultMarkdownScale) <= 0.001
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                AssistantMarkdownView(
                    text: AssistantMarkdownSample.previewText,
                    isStreaming: false,
                    scaleOverride: draftScale
                )
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
                .background(previewCardBackground, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(maxWidth: 760)
            .frame(maxWidth: .infinity)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            scaleControlCard
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 12)
                .frame(maxWidth: 760)
                .frame(maxWidth: .infinity)
        }
        .background(pageBackground)
        .modifier(MarkdownScaleSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.appearance.markdown_scale.title"))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .task {
            if !store.isLoaded {
                await store.load()
            }
            if !hasUserEdited {
                draftScale = store.markdownScale
            }
        }
        .onDisappear {
            if hasPendingCommit {
                hasPendingCommit = false
                store.setMarkdownScale(draftScale)
            }
        }
    }

    private var scaleControlCard: some View {
        VStack(spacing: 10) {
            HStack(alignment: .center, spacing: 12) {
                Text("settings.appearance.markdown_scale.title")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)

                Spacer(minLength: 8)

                Text("\(draftPercent)%")
                    .font(.subheadline.weight(.bold).monospacedDigit())
                    .foregroundStyle(Color.accentColor)

                Button("settings.appearance.markdown_scale.reset") {
                    hasUserEdited = true
                    hasPendingCommit = false
                    draftScale = AppPreferencesStore.defaultMarkdownScale
                    store.setMarkdownScale(AppPreferencesStore.defaultMarkdownScale)
                }
                .font(.caption.weight(.medium))
                .disabled(isAtDefault)
            }

            HStack(spacing: 12) {
                Text("A")
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)

                Slider(
                    value: Binding(
                        get: { draftScale },
                        set: { newValue in
                            hasUserEdited = true
                            hasPendingCommit = true
                            draftScale = newValue
                        }
                    ),
                    in: AppPreferencesStore.markdownScaleRange,
                    step: AppPreferencesStore.markdownScaleStep
                ) { editing in
                    if !editing, hasPendingCommit {
                        hasPendingCommit = false
                        store.setMarkdownScale(draftScale)
                    }
                }
                .accessibilityLabel(Text("settings.appearance.markdown_scale.title"))
                .accessibilityValue(Text("\(draftPercent)%"))

                Text("A")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundStyle(.primary)
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 14)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
        )
    }

    private var pageBackground: Color {
        #if os(iOS)
        Color(uiColor: .systemGroupedBackground)
        #else
        Color(nsColor: .windowBackgroundColor)
        #endif
    }

    private var previewCardBackground: Color {
        #if os(iOS)
        Color(uiColor: .secondarySystemGroupedBackground)
        #else
        Color(nsColor: .controlBackgroundColor)
        #endif
    }
}

private struct MarkdownScaleSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
