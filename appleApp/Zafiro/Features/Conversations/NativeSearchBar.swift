import SwiftUI

#if os(iOS)
import UIKit

struct NativeSearchBar: UIViewRepresentable {
    @Binding var text: String
    @Binding var isActive: Bool
    let placeholder: String
    var onSubmit: (() -> Void)? = nil
    var onCancel: (() -> Void)? = nil

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> UISearchBar {
        let searchBar = UISearchBar()
        searchBar.delegate = context.coordinator
        searchBar.searchBarStyle = .minimal
        searchBar.backgroundColor = .clear
        searchBar.barTintColor = .clear
        searchBar.isTranslucent = true
        searchBar.backgroundImage = UIImage()
        searchBar.setBackgroundImage(UIImage(), for: .any, barMetrics: .default)
        searchBar.placeholder = placeholder
        searchBar.text = text
        searchBar.showsCancelButton = isActive || !text.isEmpty
        searchBar.returnKeyType = .search
        searchBar.enablesReturnKeyAutomatically = false
        searchBar.autocorrectionType = .no
        searchBar.autocapitalizationType = .none
        searchBar.searchTextField.writingToolsBehavior = .none
        searchBar.setContentHuggingPriority(.defaultLow, for: .horizontal)
        searchBar.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        context.coordinator.lastKnownIsActive = isActive
        return searchBar
    }

    func updateUIView(_ uiView: UISearchBar, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        coordinator.isUpdatingFromSwiftUI = true
        defer { coordinator.isUpdatingFromSwiftUI = false }

        if uiView.placeholder != placeholder {
            uiView.placeholder = placeholder
        }

        if (uiView.text ?? "") != text {
            uiView.text = text
        }

        let shouldShowCancel = isActive || !text.isEmpty
        let shouldAnimate = uiView.window != nil && !UIAccessibility.isReduceMotionEnabled
        if uiView.showsCancelButton != shouldShowCancel {
            uiView.setShowsCancelButton(shouldShowCancel, animated: shouldAnimate)
        }

        if isActive != coordinator.lastKnownIsActive {
            coordinator.lastKnownIsActive = isActive
            let isEditing = uiView.isFirstResponder || uiView.searchTextField.isFirstResponder
            if isActive {
                if uiView.window != nil && !isEditing {
                    uiView.becomeFirstResponder()
                }
            } else if isEditing {
                uiView.searchTextField.resignFirstResponder()
                uiView.resignFirstResponder()
            }
        }
    }

    func sizeThatFits(
        _ proposal: ProposedViewSize,
        uiView: UISearchBar,
        context: Context
    ) -> CGSize? {
        let width = proposal.width ?? 260
        let fitted = uiView.sizeThatFits(
            CGSize(width: max(width, 1), height: .greatestFiniteMagnitude)
        )
        let height = fitted.height > 0 ? min(max(fitted.height, 36), 44) : 44
        return CGSize(width: width, height: height)
    }

    static func dismantleUIView(_ uiView: UISearchBar, coordinator: Coordinator) {
        uiView.delegate = nil
    }

    @MainActor
    final class Coordinator: NSObject, UISearchBarDelegate {
        var parent: NativeSearchBar
        var isUpdatingFromSwiftUI = false
        var lastKnownIsActive = false
        private var isHandlingCancel = false

        init(_ parent: NativeSearchBar) {
            self.parent = parent
        }

        func searchBarTextDidBeginEditing(_ searchBar: UISearchBar) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel else { return }
            let shouldAnimate = searchBar.window != nil && !UIAccessibility.isReduceMotionEnabled
            if !searchBar.showsCancelButton {
                searchBar.setShowsCancelButton(true, animated: shouldAnimate)
            }
            lastKnownIsActive = true
            if !parent.isActive {
                parent.isActive = true
            }
        }

        func searchBar(_ searchBar: UISearchBar, textDidChange searchText: String) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel else { return }
            if parent.text != searchText {
                parent.text = searchText
            }
        }

        func searchBarTextDidEndEditing(_ searchBar: UISearchBar) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel else { return }
            let currentText = searchBar.text ?? ""
            guard currentText.isEmpty else {
                // Keep search mode and Cancel visible so users can browse results or dismiss the keyboard without wiping the query.
                let shouldAnimate = searchBar.window != nil && !UIAccessibility.isReduceMotionEnabled
                if !searchBar.showsCancelButton {
                    searchBar.setShowsCancelButton(true, animated: shouldAnimate)
                }
                return
            }

            let shouldAnimate = searchBar.window != nil && !UIAccessibility.isReduceMotionEnabled
            if searchBar.showsCancelButton {
                searchBar.setShowsCancelButton(false, animated: shouldAnimate)
            }
            lastKnownIsActive = false
            if parent.isActive {
                parent.isActive = false
            }
        }

        func searchBarSearchButtonClicked(_ searchBar: UISearchBar) {
            guard !isUpdatingFromSwiftUI else { return }
            if searchBar.isFirstResponder || searchBar.searchTextField.isFirstResponder {
                searchBar.searchTextField.resignFirstResponder()
                searchBar.resignFirstResponder()
            }
            parent.onSubmit?()
        }

        func searchBarCancelButtonClicked(_ searchBar: UISearchBar) {
            guard !isUpdatingFromSwiftUI else { return }
            isHandlingCancel = true
            defer { isHandlingCancel = false }

            let shouldAnimate = searchBar.window != nil && !UIAccessibility.isReduceMotionEnabled
            if searchBar.showsCancelButton {
                searchBar.setShowsCancelButton(false, animated: shouldAnimate)
            }
            if !(searchBar.text ?? "").isEmpty {
                searchBar.text = ""
            }
            if searchBar.isFirstResponder || searchBar.searchTextField.isFirstResponder {
                searchBar.searchTextField.resignFirstResponder()
                searchBar.resignFirstResponder()
            }
            lastKnownIsActive = false

            if let onCancel = parent.onCancel {
                onCancel()
            } else {
                if !parent.text.isEmpty {
                    parent.text = ""
                }
                if parent.isActive {
                    parent.isActive = false
                }
            }
        }
    }
}

#elseif os(macOS)
import AppKit

struct NativeSearchBar: NSViewRepresentable {
    @Binding var text: String
    @Binding var isActive: Bool
    let placeholder: String
    var onSubmit: (() -> Void)? = nil
    var onCancel: (() -> Void)? = nil

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeNSView(context: Context) -> NSSearchField {
        let searchField = NSSearchField()
        searchField.delegate = context.coordinator
        searchField.target = context.coordinator
        searchField.action = #selector(Coordinator.handleSearchAction(_:))
        searchField.placeholderString = placeholder
        searchField.stringValue = text
        searchField.sendsSearchStringImmediately = true
        searchField.sendsWholeSearchString = false
        searchField.bezelStyle = .roundedBezel
        searchField.focusRingType = .default
        searchField.setContentHuggingPriority(.defaultLow, for: .horizontal)
        searchField.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        context.coordinator.lastKnownIsActive = isActive
        return searchField
    }

    func updateNSView(_ nsView: NSSearchField, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        coordinator.isUpdatingFromSwiftUI = true
        defer { coordinator.isUpdatingFromSwiftUI = false }

        if nsView.placeholderString != placeholder {
            nsView.placeholderString = placeholder
        }

        if nsView.stringValue != text {
            nsView.stringValue = text
        }

        if isActive != coordinator.lastKnownIsActive {
            coordinator.lastKnownIsActive = isActive
            guard let window = nsView.window else { return }
            let isEditing = Self.isEditing(nsView, in: window)
            if isActive && !isEditing {
                window.makeFirstResponder(nsView)
            } else if !isActive && isEditing {
                window.makeFirstResponder(nil)
            }
        }
    }

    private static func isEditing(_ searchField: NSSearchField, in window: NSWindow) -> Bool {
        window.firstResponder === searchField ||
            (searchField.currentEditor() != nil && window.firstResponder === searchField.currentEditor())
    }

    func sizeThatFits(
        _ proposal: ProposedViewSize,
        nsView: NSSearchField,
        context: Context
    ) -> CGSize? {
        let width = proposal.width ?? 260
        let intrinsicHeight = nsView.intrinsicContentSize.height
        let height = intrinsicHeight > 0 ? max(intrinsicHeight, 24) : 28
        return CGSize(width: width, height: height)
    }

    static func dismantleNSView(_ nsView: NSSearchField, coordinator: Coordinator) {
        nsView.delegate = nil
        nsView.target = nil
        nsView.action = nil
    }

    @MainActor
    final class Coordinator: NSObject, NSSearchFieldDelegate {
        var parent: NativeSearchBar
        var isUpdatingFromSwiftUI = false
        var lastKnownIsActive = false
        private var isHandlingCancel = false

        init(_ parent: NativeSearchBar) {
            self.parent = parent
        }

        func controlTextDidBeginEditing(_ obj: Notification) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel else { return }
            lastKnownIsActive = true
            if !parent.isActive {
                parent.isActive = true
            }
        }

        func controlTextDidChange(_ obj: Notification) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel,
                  let searchField = obj.object as? NSSearchField else { return }
            let newValue = searchField.stringValue
            if parent.text != newValue {
                parent.text = newValue
            }
            if newValue.isEmpty {
                let isEditing = searchField.window.map { NativeSearchBar.isEditing(searchField, in: $0) } ?? false
                if !isEditing {
                    lastKnownIsActive = false
                    if parent.isActive {
                        parent.isActive = false
                    }
                }
            }
        }

        func controlTextDidEndEditing(_ obj: Notification) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel,
                  let searchField = obj.object as? NSSearchField else { return }
            guard searchField.stringValue.isEmpty else { return }
            lastKnownIsActive = false
            if parent.isActive {
                parent.isActive = false
            }
        }

        func control(
            _ control: NSControl,
            textView: NSTextView,
            doCommandBy commandSelector: Selector
        ) -> Bool {
            guard !isUpdatingFromSwiftUI else { return false }
            if commandSelector == #selector(NSResponder.cancelOperation(_:)) {
                isHandlingCancel = true
                defer { isHandlingCancel = false }

                if let searchField = control as? NSSearchField {
                    searchField.stringValue = ""
                    searchField.window?.makeFirstResponder(nil)
                }
                lastKnownIsActive = false

                if let onCancel = parent.onCancel {
                    onCancel()
                } else {
                    if !parent.text.isEmpty {
                        parent.text = ""
                    }
                    if parent.isActive {
                        parent.isActive = false
                    }
                }
                return true
            }

            if commandSelector == #selector(NSResponder.insertNewline(_:)) {
                control.window?.makeFirstResponder(nil)
                parent.onSubmit?()
                return true
            }

            return false
        }

        @objc func handleSearchAction(_ sender: NSSearchField) {
            guard !isUpdatingFromSwiftUI, !isHandlingCancel else { return }
            let value = sender.stringValue
            if parent.text != value {
                parent.text = value
            }
        }
    }
}
#endif
