import SwiftUI
#if os(iOS)
import UIKit
#endif

struct ZafiroMenuPickerOption<Value: Hashable>: Identifiable {
    let value: Value
    let localizationKey: String?
    let plainLabel: String?

    var id: Value { value }

    init(value: Value, localizationKey: String) {
        self.value = value
        self.localizationKey = localizationKey
        self.plainLabel = nil
    }

    init(value: Value, verbatim: String) {
        self.value = value
        self.localizationKey = nil
        self.plainLabel = verbatim
    }

    var resolvedTitle: String {
        if let plainLabel {
            return plainLabel
        }
        if let localizationKey {
            return String(localized: String.LocalizationValue(localizationKey))
        }
        return ""
    }
}

struct ZafiroMenuPickerRow<Value: Hashable>: View {
    private let titleKey: LocalizedStringKey
    private let summaryKey: LocalizedStringKey?
    private let leadingSystemImage: String?
    private let selection: Value
    private let options: [ZafiroMenuPickerOption<Value>]
    private let isDisabled: Bool
    private let onSelect: (Value) -> Void

    @State private var selectionTick = 0

    init(
        titleKey: LocalizedStringKey,
        summaryKey: LocalizedStringKey? = nil,
        leadingSystemImage: String? = nil,
        selection: Value,
        options: [ZafiroMenuPickerOption<Value>],
        isDisabled: Bool = false,
        onSelect: @escaping (Value) -> Void
    ) {
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.leadingSystemImage = leadingSystemImage
        self.selection = selection
        self.options = options
        self.isDisabled = isDisabled
        self.onSelect = onSelect
    }

    private var selectedOption: ZafiroMenuPickerOption<Value>? {
        options.first { $0.value == selection } ?? options.first
    }

    private var leadingIcon: ZafiroSettingsLeadingIcon {
        leadingSystemImage.map(ZafiroSettingsLeadingIcon.system) ?? .none
    }

    private var isInteractive: Bool {
        !(isDisabled || options.isEmpty)
    }

    var body: some View {
        #if os(iOS)
        HStack(alignment: .center, spacing: 12) {
            ZafiroSettingsRowContent(
                titleKey: titleKey,
                summaryKey: summaryKey,
                leadingIcon: leadingIcon
            )

            trailingPickerVisual
                .hidden()
        }
        .padding(.horizontal, ZafiroSettingsRowMetrics.horizontalInset)
        .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
        .frame(
            maxWidth: .infinity,
            minHeight: ZafiroSettingsRowMetrics.minHeight,
            alignment: .leading
        )
        .accessibilityHidden(true)
        .overlay {
            RowPopUpMenuProxy(
                selection: selection,
                options: options,
                isEnabled: isInteractive
            ) { value in
                selectionTick &+= 1
                onSelect(value)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .accessibilityLabel(Text(titleKey))
            .accessibilityValue(selectedOption.map { Text(verbatim: $0.resolvedTitle) } ?? Text(verbatim: ""))
            .accessibilityHint(summaryKey.map { Text($0) } ?? Text(verbatim: ""))
        }
        .opacity(isDisabled ? 0.45 : 1)
        .zafiroSelectionHaptic(trigger: selectionTick)
        .listRowInsets(EdgeInsets())
        .alignmentGuide(.listRowSeparatorLeading) { _ in
            ZafiroSettingsRowMetrics.horizontalInset
        }
        #else
        Menu {
            ForEach(options) { option in
                Button {
                    selectionTick &+= 1
                    onSelect(option.value)
                } label: {
                    optionMenuLabel(option)
                }
            }
        } label: {
            HStack(alignment: .center, spacing: 12) {
                ZafiroSettingsRowContent(
                    titleKey: titleKey,
                    summaryKey: summaryKey,
                    leadingIcon: leadingIcon
                )

                trailingPickerVisual
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .tint(.primary)
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .disabled(!isInteractive)
        .opacity(isDisabled ? 0.45 : 1)
        .zafiroSelectionHaptic(trigger: selectionTick)
        #endif
    }

    private var trailingPickerVisual: some View {
        HStack(spacing: 4) {
            if let selectedOption {
                optionText(selectedOption)
                    .font(.subheadline)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            Image(systemName: "chevron.up.chevron.down")
                .font(.caption.weight(.medium))
                .accessibilityHidden(true)
        }
        .foregroundStyle(.secondary)
    }

    @ViewBuilder
    private func optionMenuLabel(_ option: ZafiroMenuPickerOption<Value>) -> some View {
        if option.value == selection {
            if let plainLabel = option.plainLabel {
                Label {
                    Text(verbatim: plainLabel)
                } icon: {
                    Image(systemName: "checkmark")
                }
            } else {
                Label(LocalizedStringKey(option.localizationKey ?? ""), systemImage: "checkmark")
            }
        } else {
            optionText(option)
        }
    }

    @ViewBuilder
    private func optionText(_ option: ZafiroMenuPickerOption<Value>) -> some View {
        if let plainLabel = option.plainLabel {
            Text(verbatim: plainLabel)
        } else {
            Text(LocalizedStringKey(option.localizationKey ?? ""))
        }
    }
}

#if os(iOS)
private final class TrailingPopUpMenuUIButton: UIButton {
    // WHY: Expand hit-testing to the full row container without widening frame/bounds, keeping the menu anchor and native pop-up morph strictly on the trailing value.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        guard isEnabled, let container = superview else {
            return super.point(inside: point, with: event)
        }
        return container.bounds.contains(convert(point, to: container))
    }
}

private final class RowPopUpMenuProxyView: UIView {
    let button = TrailingPopUpMenuUIButton(type: .system)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear

        button.translatesAutoresizingMaskIntoConstraints = false
        button.showsMenuAsPrimaryAction = true
        button.changesSelectionAsPrimaryAction = true
        button.tintColor = .secondaryLabel
        button.setContentHuggingPriority(.required, for: .horizontal)
        button.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        addSubview(button)

        NSLayoutConstraint.activate([
            button.trailingAnchor.constraint(
                equalTo: trailingAnchor,
                constant: -ZafiroSettingsRowMetrics.horizontalInset
            ),
            button.centerYAnchor.constraint(equalTo: centerYAnchor),
            button.leadingAnchor.constraint(
                greaterThanOrEqualTo: leadingAnchor,
                constant: ZafiroSettingsRowMetrics.horizontalInset
            ),
        ])
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard button.isEnabled, self.point(inside: point, with: event) else {
            return nil
        }
        return button
    }
}

private struct RowPopUpMenuProxy<Value: Hashable>: UIViewRepresentable {
    let selection: Value
    let options: [ZafiroMenuPickerOption<Value>]
    let isEnabled: Bool
    let onSelect: (Value) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onSelect: onSelect)
    }

    func makeUIView(context: Context) -> RowPopUpMenuProxyView {
        let proxyView = RowPopUpMenuProxyView()
        context.coordinator.onSelect = onSelect
        apply(to: proxyView.button, coordinator: context.coordinator, forceMenuUpdate: true)
        return proxyView
    }

    func updateUIView(_ uiView: RowPopUpMenuProxyView, context: Context) {
        context.coordinator.onSelect = onSelect
        apply(to: uiView.button, coordinator: context.coordinator, forceMenuUpdate: false)
    }

    private func apply(
        to button: TrailingPopUpMenuUIButton,
        coordinator: Coordinator,
        forceMenuUpdate: Bool
    ) {
        button.isEnabled = isEnabled
        let selectedTitle = (options.first { $0.value == selection } ?? options.first)?.resolvedTitle ?? ""

        if forceMenuUpdate || coordinator.needsMenuRebuild(selection: selection, options: options) {
            button.configuration = makeConfiguration(title: selectedTitle)
            if options.isEmpty {
                button.menu = nil
            } else {
                button.menu = buildMenu(options: options, selection: selection, coordinator: coordinator)
            }
            coordinator.record(selection: selection, options: options)
        }
    }

    private func makeConfiguration(title: String) -> UIButton.Configuration {
        var configuration = UIButton.Configuration.plain()
        configuration.title = title
        configuration.baseForegroundColor = .secondaryLabel
        configuration.baseBackgroundColor = .clear
        configuration.background = .clear()
        configuration.background.backgroundColorTransformer = UIConfigurationColorTransformer { _ in .clear }
        configuration.cornerStyle = .fixed
        configuration.indicator = .popup
        configuration.indicatorColorTransformer = UIConfigurationColorTransformer { _ in .secondaryLabel }
        configuration.contentInsets = .zero
        configuration.titleLineBreakMode = .byTruncatingTail
        configuration.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { incoming in
            var outgoing = incoming
            outgoing.font = .preferredFont(forTextStyle: .subheadline)
            return outgoing
        }
        return configuration
    }

    private func buildMenu(
        options: [ZafiroMenuPickerOption<Value>],
        selection: Value,
        coordinator: Coordinator
    ) -> UIMenu {
        let actions = options.map { option in
            let value = option.value
            return UIAction(
                title: option.resolvedTitle,
                state: value == selection ? .on : .off
            ) { [weak coordinator] _ in
                coordinator?.onSelect(value)
            }
        }
        return UIMenu(title: "", options: .singleSelection, children: actions)
    }

    final class Coordinator {
        var onSelect: (Value) -> Void
        private var lastSelection: Value?
        private var lastValues: [Value] = []
        private var lastTitles: [String] = []

        init(onSelect: @escaping (Value) -> Void) {
            self.onSelect = onSelect
        }

        func needsMenuRebuild(
            selection: Value,
            options: [ZafiroMenuPickerOption<Value>]
        ) -> Bool {
            if lastSelection != selection || lastValues.count != options.count {
                return true
            }
            for (index, option) in options.enumerated() {
                if lastValues[index] != option.value || lastTitles[index] != option.resolvedTitle {
                    return true
                }
            }
            return false
        }

        func record(
            selection: Value,
            options: [ZafiroMenuPickerOption<Value>]
        ) {
            lastSelection = selection
            lastValues = options.map(\.value)
            lastTitles = options.map(\.resolvedTitle)
        }
    }
}
#endif
