import SwiftUI

enum ZafiroSettingsLeadingIcon: Equatable {
    case none
    case system(String)
    case asset(String)
}

enum ZafiroSettingsTrailingAccessory: Equatable {
    case none
    case chevron
    case externalLink
    case value(String)
    case valueWithChevron(String)
}

private enum ZafiroSettingsText {
    case localized(LocalizedStringKey)
    case verbatim(String)

    @ViewBuilder
    var textView: some View {
        switch self {
        case .localized(let key):
            Text(key)
        case .verbatim(let string):
            Text(verbatim: string)
        }
    }
}

struct ZafiroSettingsLeadingIconView: View {
    let icon: ZafiroSettingsLeadingIcon

    var body: some View {
        switch icon {
        case .none:
            EmptyView()
        case .system(let name):
            Image(systemName: name)
                .font(.system(size: 17, weight: .regular))
                .foregroundStyle(.secondary)
                .frame(width: 24, height: 24, alignment: .center)
                .accessibilityHidden(true)
        case .asset(let name):
            Image(name)
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(width: 19, height: 19)
                .frame(width: 24, height: 24, alignment: .center)
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
        }
    }
}

enum ZafiroSettingsRowMetrics {
    #if os(iOS)
    static let horizontalInset: CGFloat = 20
    static let verticalInset: CGFloat = 11
    static let minHeight: CGFloat = 44
    #else
    static let horizontalInset: CGFloat = 10
    static let verticalInset: CGFloat = 6
    static let minHeight: CGFloat = 32
    #endif
}

extension View {
    @ViewBuilder
    func zafiroSelectionHaptic<T: Equatable>(trigger: T) -> some View {
        #if os(iOS)
        self.sensoryFeedback(.selection, trigger: trigger)
        #else
        self
        #endif
    }
}

struct ZafiroSettingsRowContent: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let title: ZafiroSettingsText
    private let summary: ZafiroSettingsText?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let trailing: ZafiroSettingsTrailingAccessory
    private let titleLineLimit: Int?
    private let summaryLineLimit: Int?

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        trailing: ZafiroSettingsTrailingAccessory = .none,
        titleLineLimit: Int? = 2,
        summaryLineLimit: Int? = 2
    ) {
        self.title = .localized(titleKey)
        self.summary = summaryKey.map(ZafiroSettingsText.localized)
        self.leadingIcon = leadingIcon
        self.trailing = trailing
        self.titleLineLimit = titleLineLimit
        self.summaryLineLimit = summaryLineLimit
    }

    init(
        verbatimTitle: String,
        verbatimSummary: String? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        trailing: ZafiroSettingsTrailingAccessory = .none,
        titleLineLimit: Int? = 2,
        summaryLineLimit: Int? = 2
    ) {
        self.title = .verbatim(verbatimTitle)
        self.summary = verbatimSummary.map(ZafiroSettingsText.verbatim)
        self.leadingIcon = leadingIcon
        self.trailing = trailing
        self.titleLineLimit = titleLineLimit
        self.summaryLineLimit = summaryLineLimit
    }

    fileprivate init(
        title: ZafiroSettingsText,
        summary: ZafiroSettingsText?,
        leadingIcon: ZafiroSettingsLeadingIcon,
        trailing: ZafiroSettingsTrailingAccessory,
        titleLineLimit: Int?,
        summaryLineLimit: Int?
    ) {
        self.title = title
        self.summary = summary
        self.leadingIcon = leadingIcon
        self.trailing = trailing
        self.titleLineLimit = titleLineLimit
        self.summaryLineLimit = summaryLineLimit
    }

    var body: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize, let valueText = trailingValueText {
                HStack(alignment: .center, spacing: 12) {
                    if leadingIcon != .none {
                        ZafiroSettingsLeadingIconView(icon: leadingIcon)
                    }

                    VStack(alignment: .leading, spacing: 4) {
                        centerContent
                        Text(verbatim: valueText)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }

                    Spacer(minLength: 4)

                    trailingIndicatorView
                }
            } else {
                HStack(alignment: .center, spacing: 12) {
                    if leadingIcon != .none {
                        ZafiroSettingsLeadingIconView(icon: leadingIcon)
                    }

                    centerContent

                    if trailing != .none {
                        Spacer(minLength: 8)
                        trailingAccessoryView
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }

    private var centerContent: some View {
        VStack(alignment: .leading, spacing: 2) {
            title.textView
                .foregroundStyle(.primary)
                .lineLimit(titleLineLimit)

            if let summary {
                summary.textView
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(summaryLineLimit)
            }
        }
    }

    private var trailingValueText: String? {
        switch trailing {
        case .value(let text), .valueWithChevron(let text):
            text.isEmpty ? nil : text
        case .none, .chevron, .externalLink:
            nil
        }
    }

    @ViewBuilder
    private var trailingIndicatorView: some View {
        switch trailing {
        case .chevron, .valueWithChevron:
            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        case .externalLink:
            Image(systemName: "arrow.up.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        case .none, .value:
            EmptyView()
        }
    }

    @ViewBuilder
    private var trailingAccessoryView: some View {
        switch trailing {
        case .none:
            EmptyView()
        case .chevron:
            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        case .externalLink:
            Image(systemName: "arrow.up.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        case .value(let text):
            if !text.isEmpty {
                Text(verbatim: text)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
        case .valueWithChevron(let text):
            HStack(spacing: 6) {
                if !text.isEmpty {
                    Text(verbatim: text)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
        }
    }
}

struct ZafiroSettingsActionRow: View {
    private let title: ZafiroSettingsText
    private let summary: ZafiroSettingsText?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let trailing: ZafiroSettingsTrailingAccessory
    private let titleLineLimit: Int?
    private let isDisabled: Bool
    private let action: () -> Void

    @State private var hapticTick = 0

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        trailing: ZafiroSettingsTrailingAccessory = .none,
        isDisabled: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = .localized(titleKey)
        self.summary = summaryKey.map(ZafiroSettingsText.localized)
        self.leadingIcon = leadingIcon
        self.trailing = trailing
        self.titleLineLimit = 2
        self.isDisabled = isDisabled
        self.action = action
    }

    init(
        verbatimTitle: String,
        verbatimSummary: String? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        trailing: ZafiroSettingsTrailingAccessory = .none,
        titleLineLimit: Int? = nil,
        isDisabled: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = .verbatim(verbatimTitle)
        self.summary = verbatimSummary.map(ZafiroSettingsText.verbatim)
        self.leadingIcon = leadingIcon
        self.trailing = trailing
        self.titleLineLimit = titleLineLimit
        self.isDisabled = isDisabled
        self.action = action
    }

    var body: some View {
        Button {
            ZafiroOutsideTapDismissGate.markInteractiveTap()
            hapticTick += 1
            action()
        } label: {
            ZafiroSettingsRowContent(
                title: title,
                summary: summary,
                leadingIcon: leadingIcon,
                trailing: trailing,
                titleLineLimit: titleLineLimit,
                summaryLineLimit: 2
            )
        }
        .tint(.primary)
        .disabled(isDisabled)
        .opacity(isDisabled ? 0.45 : 1)
        .zafiroSelectionHaptic(trigger: hapticTick)
    }
}

struct ZafiroSettingsNavigationRow<Value: Hashable>: View {
    private let value: Value
    private let titleKey: LocalizedStringKey
    private let summaryKey: LocalizedStringKey?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let trailingText: String?

    init(
        value: Value,
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        trailingText: String? = nil
    ) {
        self.value = value
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.leadingIcon = leadingIcon
        self.trailingText = trailingText
    }

    var body: some View {
        NavigationLink(value: value) {
            ZafiroSettingsRowContent(
                titleKey: titleKey,
                summaryKey: summaryKey,
                leadingIcon: leadingIcon,
                trailing: trailingText.flatMap { $0.isEmpty ? nil : .value($0) } ?? .none
            )
        }
    }
}

struct ZafiroSettingsDestinationRow<Destination: View>: View {
    private let titleKey: LocalizedStringKey
    private let summaryKey: LocalizedStringKey?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let trailingText: String?
    private let destination: () -> Destination

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        trailingText: String? = nil,
        @ViewBuilder destination: @escaping () -> Destination
    ) {
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.leadingIcon = leadingIcon
        self.trailingText = trailingText
        self.destination = destination
    }

    var body: some View {
        NavigationLink {
            destination()
        } label: {
            ZafiroSettingsRowContent(
                titleKey: titleKey,
                summaryKey: summaryKey,
                leadingIcon: leadingIcon,
                trailing: trailingText.flatMap { $0.isEmpty ? nil : .value($0) } ?? .none
            )
        }
    }
}

struct ZafiroSettingsValueRow: View {
    private let titleKey: LocalizedStringKey
    private let summaryKey: LocalizedStringKey?
    private let leadingIcon: ZafiroSettingsLeadingIcon
    private let value: String?

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingIcon: ZafiroSettingsLeadingIcon = .none,
        value: String? = nil
    ) {
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.leadingIcon = leadingIcon
        self.value = value
    }

    var body: some View {
        ZafiroSettingsRowContent(
            titleKey: titleKey,
            summaryKey: summaryKey,
            leadingIcon: leadingIcon,
            trailing: value.flatMap { $0.isEmpty ? nil : .value($0) } ?? .none
        )
    }
}

struct ZafiroSettingsToggleRow: View {
    private let titleKey: LocalizedStringKey
    private let summaryKey: LocalizedStringKey?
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
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.leadingIcon = leadingIcon
        self.isOn = isOn
        self.isDisabled = isDisabled
    }

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            ZafiroSettingsRowContent(
                titleKey: titleKey,
                summaryKey: summaryKey,
                leadingIcon: leadingIcon
            )

            Toggle(titleKey, isOn: isOn)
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
    private var accessibilityToggleRepresentation: some View {
        if let summaryKey {
            Toggle(titleKey, isOn: isOn)
                .disabled(isDisabled)
                .accessibilityHint(Text(summaryKey))
        } else {
            Toggle(titleKey, isOn: isOn)
                .disabled(isDisabled)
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
}
