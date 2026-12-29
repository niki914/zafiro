import SwiftUI

struct ZafiroSettingsToggleRow: View {
    private let title: ZafiroSettingsText
    private let summary: ZafiroSettingsText?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let isOn: Binding<Bool>
    private let isDisabled: Bool

    @State private var hapticTick = 0

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        isOn: Binding<Bool>,
        isDisabled: Bool = false
    ) {
        self.title = .localized(titleKey)
        self.summary = summaryKey.map(ZafiroSettingsText.localized)
        self.leadingIcon = leadingIcon
        self.isOn = isOn
        self.isDisabled = isDisabled
    }

    init(
        verbatimTitle: String,
        verbatimSummary: String? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        isOn: Binding<Bool>,
        isDisabled: Bool = false
    ) {
        self.title = .verbatim(verbatimTitle)
        self.summary = verbatimSummary.map(ZafiroSettingsText.verbatim)
        self.leadingIcon = leadingIcon
        self.isOn = isOn
        self.isDisabled = isDisabled
    }

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            ZafiroSettingsRowContent(
                title: title,
                summary: summary,
                leadingIcon: leadingIcon,
                trailing: .none,
                titleLineLimit: 2,
                summaryLineLimit: 2
            )

            toggleControl
                .labelsHidden()
                .fixedSize()
                .disabled(isDisabled)
        }
        .padding(.horizontal, ZafiroSettingsRowMetrics.horizontalInset)
        .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
        .frame(
            maxWidth: .infinity,
            minHeight: ZafiroSettingsRowMetrics.minHeight,
            alignment: .leading
        )
        .contentShape(Rectangle())
        // WHY: List cell insets are removed so top/bottom margins around the switch toggle cleanly with zero fake text press box; UISwitch consumes its own touches.
        .onTapGesture {
            guard !isDisabled else { return }
            ZafiroOutsideTapDismissGate.markInteractiveTap()
            hapticTick &+= 1
            isOn.wrappedValue.toggle()
        }
        .opacity(isDisabled ? 0.45 : 1)
        .zafiroSelectionHaptic(trigger: hapticTick)
        .listRowInsets(EdgeInsets())
        .alignmentGuide(.listRowSeparatorLeading) { _ in
            ZafiroSettingsRowMetrics.horizontalInset
        }
        .accessibilityElement(children: .ignore)
        .accessibilityRepresentation {
            accessibilityToggleRepresentation
        }
    }

    @ViewBuilder
    private var toggleControl: some View {
        switch title {
        case .localized(let key):
            Toggle(key, isOn: isOn)
        case .verbatim(let string):
            Toggle(isOn: isOn) {
                Text(verbatim: string)
            }
        }
    }

    @ViewBuilder
    private var accessibilityToggleRepresentation: some View {
        if let summary {
            toggleControl
                .disabled(isDisabled)
                .accessibilityHint(summaryTextView(summary))
        } else {
            toggleControl
                .disabled(isDisabled)
        }
    }

    private func summaryTextView(_ text: ZafiroSettingsText) -> Text {
        switch text {
        case .localized(let key):
            Text(key)
        case .verbatim(let string):
            Text(verbatim: string)
        }
    }
}

struct ZafiroSettingsSplitToggleRow<Subtitle: View>: View {
    private let title: ZafiroSettingsText
    private let isTitleMonospaced: Bool
    private let summaryKey: LocalizedStringKey?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let accessibilityToggleLabel: LocalizedStringKey?
    private let isOn: Binding<Bool>
    private let isToggleDisabled: Bool
    private let isRowDisabled: Bool
    private let onTap: () -> Void
    private let subtitle: Subtitle

    @State private var hapticTick = 0

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        accessibilityToggleLabel: LocalizedStringKey? = nil,
        isOn: Binding<Bool>,
        isToggleDisabled: Bool = false,
        isRowDisabled: Bool = false,
        onTap: @escaping () -> Void,
        @ViewBuilder subtitle: () -> Subtitle
    ) {
        self.title = .localized(titleKey)
        self.isTitleMonospaced = false
        self.summaryKey = summaryKey
        self.leadingIcon = leadingIcon
        self.accessibilityToggleLabel = accessibilityToggleLabel
        self.isOn = isOn
        self.isToggleDisabled = isToggleDisabled
        self.isRowDisabled = isRowDisabled
        self.onTap = onTap
        self.subtitle = subtitle()
    }

    init(
        verbatimTitle: String,
        isTitleMonospaced: Bool = false,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        isOn: Binding<Bool>,
        isToggleDisabled: Bool = false,
        isRowDisabled: Bool = false,
        onTap: @escaping () -> Void,
        @ViewBuilder subtitle: () -> Subtitle
    ) {
        self.title = .verbatim(verbatimTitle)
        self.isTitleMonospaced = isTitleMonospaced
        self.summaryKey = nil
        self.leadingIcon = leadingIcon
        self.accessibilityToggleLabel = nil
        self.isOn = isOn
        self.isToggleDisabled = isToggleDisabled
        self.isRowDisabled = isRowDisabled
        self.onTap = onTap
        self.subtitle = subtitle()
    }

    var body: some View {
        HStack(alignment: .center, spacing: 0) {
            Button {
                hapticTick &+= 1
                onTap()
            } label: {
                HStack(alignment: .center, spacing: 12) {
                    if leadingIcon != .none {
                        ZafiroSettingsLeadingIconView(icon: leadingIcon)
                    }

                    VStack(alignment: .leading, spacing: 2) {
                        title.textView
                            .font(isTitleMonospaced ? .body.monospaced() : .body)
                            .foregroundStyle(.primary)
                            .lineLimit(2)

                        if let summaryKey {
                            Text(summaryKey)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
                        }

                        subtitle
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.leading, ZafiroSettingsRowMetrics.horizontalInset)
                .padding(.trailing, 8)
                .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(isRowDisabled)
            .opacity(isRowDisabled ? 0.45 : 1)

            HStack {
                toggleControl
                    .labelsHidden()
                    .fixedSize()
                    .disabled(isToggleDisabled || isRowDisabled)
            }
            .padding(.leading, 8)
            .padding(.trailing, ZafiroSettingsRowMetrics.horizontalInset)
            .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
            .frame(maxHeight: .infinity, alignment: .center)
            .contentShape(Rectangle())
            .onTapGesture {
                guard !(isToggleDisabled || isRowDisabled) else { return }
                hapticTick &+= 1
                isOn.wrappedValue.toggle()
            }
        }
        .frame(maxWidth: .infinity, minHeight: ZafiroSettingsRowMetrics.minHeight)
        .fixedSize(horizontal: false, vertical: true)
        .zafiroSelectionHaptic(trigger: hapticTick)
        .listRowInsets(EdgeInsets())
        .alignmentGuide(.listRowSeparatorLeading) { _ in
            ZafiroSettingsRowMetrics.horizontalInset
        }
    }

    @ViewBuilder
    private var toggleControl: some View {
        if let accessibilityToggleLabel {
            Toggle(accessibilityToggleLabel, isOn: isOn)
        } else {
            switch title {
            case .localized(let key):
                Toggle(key, isOn: isOn)
            case .verbatim(let string):
                Toggle(isOn: isOn) {
                    Text(verbatim: string)
                }
            }
        }
    }
}

extension ZafiroSettingsSplitToggleRow where Subtitle == EmptyView {
    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        isOn: Binding<Bool>,
        isToggleDisabled: Bool = false,
        isRowDisabled: Bool = false,
        onTap: @escaping () -> Void
    ) {
        self.init(
            titleKey: titleKey,
            summaryKey: summaryKey,
            leadingIcon: leadingIcon,
            accessibilityToggleLabel: nil,
            isOn: isOn,
            isToggleDisabled: isToggleDisabled,
            isRowDisabled: isRowDisabled,
            onTap: onTap,
            subtitle: { EmptyView() }
        )
    }

    init(
        verbatimTitle: String,
        isTitleMonospaced: Bool = false,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        isOn: Binding<Bool>,
        isToggleDisabled: Bool = false,
        isRowDisabled: Bool = false,
        onTap: @escaping () -> Void
    ) {
        self.init(
            verbatimTitle: verbatimTitle,
            isTitleMonospaced: isTitleMonospaced,
            leadingIcon: leadingIcon,
            isOn: isOn,
            isToggleDisabled: isToggleDisabled,
            isRowDisabled: isRowDisabled,
            onTap: onTap,
            subtitle: { EmptyView() }
        )
    }
}
