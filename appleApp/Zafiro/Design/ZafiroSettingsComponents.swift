import SwiftUI

struct ZafiroSettingsInlineErrorSection: View {
    private let message: String?
    private let tone: Color
    private let onDismiss: (() -> Void)?

    init(
        message: String?,
        tone: Color = .red,
        onDismiss: (() -> Void)? = nil
    ) {
        self.message = message
        self.tone = tone
        self.onDismiss = onDismiss
    }

    @ViewBuilder
    var body: some View {
        if let trimmedMessage = message?.trimmingCharacters(in: .whitespacesAndNewlines),
           !trimmedMessage.isEmpty {
            Section {
                HStack(alignment: .center, spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(tone)
                        .accessibilityHidden(true)

                    Text(trimmedMessage)
                        .font(.subheadline)
                        .foregroundStyle(tone)

                    Spacer(minLength: 8)

                    if let onDismiss {
                        Button(action: onDismiss) {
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
            }
        }
    }
}

struct ZafiroSettingsEmptyStateRow: View {
    private let titleKey: LocalizedStringKey
    private let messageKey: LocalizedStringKey?
    private let actionTitleKey: LocalizedStringKey?
    private let actionSystemImage: String?
    private let onAction: (() -> Void)?

    init(
        titleKey: LocalizedStringKey,
        messageKey: LocalizedStringKey? = nil,
        actionTitleKey: LocalizedStringKey? = nil,
        actionSystemImage: String? = "plus",
        onAction: (() -> Void)? = nil
    ) {
        self.titleKey = titleKey
        self.messageKey = messageKey
        self.actionTitleKey = actionTitleKey
        self.actionSystemImage = actionSystemImage
        self.onAction = onAction
    }

    var body: some View {
        VStack(spacing: 6) {
            Text(titleKey)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            if let messageKey {
                Text(messageKey)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }

            if let actionTitleKey, let onAction {
                Button(action: onAction) {
                    if let actionSystemImage {
                        Label(actionTitleKey, systemImage: actionSystemImage)
                            .font(.subheadline.weight(.medium))
                    } else {
                        Text(actionTitleKey)
                            .font(.subheadline.weight(.medium))
                    }
                }
                .buttonStyle(.borderless)
                .foregroundStyle(Color.accentColor)
                .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .padding(.horizontal, 8)
    }
}

struct ZafiroSettingsDeleteAction {
    let titleKey: LocalizedStringKey
    let isEnabled: Bool
    let disabledReasonKey: LocalizedStringKey?
    let onRequestDelete: () -> Void

    init(
        titleKey: LocalizedStringKey,
        isEnabled: Bool = true,
        disabledReasonKey: LocalizedStringKey? = nil,
        onRequestDelete: @escaping () -> Void
    ) {
        self.titleKey = titleKey
        self.isEnabled = isEnabled
        self.disabledReasonKey = disabledReasonKey
        self.onRequestDelete = onRequestDelete
    }
}

struct ZafiroSettingsDetailChrome: ViewModifier {
    let hasUnsavedChanges: Bool
    let isSaving: Bool
    let isSaveDisabled: Bool
    let discardTitleKey: LocalizedStringKey
    let discardMessageKey: LocalizedStringKey
    let discardConfirmKey: LocalizedStringKey
    let discardCancelKey: LocalizedStringKey
    let deleteAction: ZafiroSettingsDeleteAction?
    let onBeforeToolbarAction: (() -> Void)?
    let onSave: () -> Void
    let onDiscard: () -> Void

    @State private var isDiscardAlertPresented = false

    func body(content: Content) -> some View {
        content
            .navigationBarBackButtonHidden(hasUnsavedChanges)
            .toolbar {
                if hasUnsavedChanges {
                    ToolbarItem(placement: ZafiroToolbarPlacement.leading) {
                        Button {
                            onBeforeToolbarAction?()
                            isDiscardAlertPresented = true
                        } label: {
                            Label("common.back", systemImage: "chevron.backward")
                        }
                        .disabled(isSaving)
                    }
                }

                ToolbarItemGroup(placement: ZafiroToolbarPlacement.confirmation) {
                    if isSaving {
                        ProgressView()
                    } else {
                        Button("common.save") {
                            onBeforeToolbarAction?()
                            onSave()
                        }
                        .fontWeight(.semibold)
                        .disabled(isSaveDisabled)
                    }

                    if let deleteAction {
                        Menu {
                            if deleteAction.isEnabled {
                                Button(role: .destructive) {
                                    onBeforeToolbarAction?()
                                    deleteAction.onRequestDelete()
                                } label: {
                                    Label(deleteAction.titleKey, systemImage: "trash")
                                }
                            } else {
                                Button(role: .destructive) {
                                } label: {
                                    Text(deleteAction.titleKey)
                                    if let reasonKey = deleteAction.disabledReasonKey {
                                        Text(reasonKey)
                                    }
                                    Image(systemName: "trash")
                                }
                                .disabled(true)
                            }
                        } label: {
                            Image(systemName: "ellipsis")
                                .accessibilityLabel(Text("chat.toolbar.more"))
                        }
                        .disabled(isSaving)
                    }
                }
            }
            .alert(
                Text(discardTitleKey),
                isPresented: $isDiscardAlertPresented
            ) {
                Button(discardConfirmKey, role: .destructive) {
                    onDiscard()
                }
                Button(discardCancelKey, role: .cancel) {}
            } message: {
                Text(discardMessageKey)
            }
    }
}

extension View {
    func zafiroEditableDetailChrome(
        hasUnsavedChanges: Bool,
        isSaving: Bool,
        isSaveDisabled: Bool,
        discardTitleKey: LocalizedStringKey,
        discardMessageKey: LocalizedStringKey,
        discardConfirmKey: LocalizedStringKey,
        discardCancelKey: LocalizedStringKey,
        deleteAction: ZafiroSettingsDeleteAction? = nil,
        onBeforeToolbarAction: (() -> Void)? = nil,
        onSave: @escaping () -> Void,
        onDiscard: @escaping () -> Void
    ) -> some View {
        modifier(
            ZafiroSettingsDetailChrome(
                hasUnsavedChanges: hasUnsavedChanges,
                isSaving: isSaving,
                isSaveDisabled: isSaveDisabled,
                discardTitleKey: discardTitleKey,
                discardMessageKey: discardMessageKey,
                discardConfirmKey: discardConfirmKey,
                discardCancelKey: discardCancelKey,
                deleteAction: deleteAction,
                onBeforeToolbarAction: onBeforeToolbarAction,
                onSave: onSave,
                onDiscard: onDiscard
            )
        )
    }
}
