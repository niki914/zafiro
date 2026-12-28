import Foundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

struct AboutSettingsView: View {
    @Environment(\.openURL) private var openURL
    @State private var telemetryEnabled = true
    @State private var isTelemetryDialogPresented = false

    init() {}

    var body: some View {
        List {
            SettingsPageDescriptionSection("settings.about.description")

            Section {
                ZafiroSettingsActionRow(
                    titleKey: "settings.about.author_homepage",
                    leadingIcon: .asset("GitHubLogo"),
                    trailing: .externalLink
                ) {
                    openURL(AboutLinks.authorHomepage)
                }

                ZafiroSettingsActionRow(
                    titleKey: "settings.about.github",
                    leadingIcon: .asset("GitHubLogo"),
                    trailing: .externalLink
                ) {
                    openURL(AboutLinks.github)
                }

                ZafiroSettingsActionRow(
                    titleKey: "settings.about.afdian",
                    leadingIcon: .asset("AfdianLogo"),
                    trailing: .externalLink
                ) {
                    openURL(AboutLinks.afdian)
                }

                ZafiroSettingsActionRow(
                    titleKey: "settings.about.telegram",
                    leadingIcon: .asset("TelegramLogo"),
                    trailing: .externalLink
                ) {
                    openURL(AboutLinks.telegram)
                }

                ZafiroSettingsActionRow(
                    titleKey: "settings.about.feedback_feature",
                    leadingIcon: .system("exclamationmark.bubble"),
                    trailing: .externalLink
                ) {
                    openFeedbackIssue(
                        title: AboutLinks.featureTitle,
                        body: String(localized: "settings.about.feedback.feature.template")
                    )
                }

                ZafiroSettingsActionRow(
                    titleKey: "settings.about.feedback_bug",
                    leadingIcon: .system("ladybug"),
                    trailing: .externalLink
                ) {
                    openFeedbackIssue(
                        title: AboutLinks.bugTitle,
                        body: bugReportBody
                    )
                }

                ZafiroSettingsSplitToggleRow(
                    titleKey: "settings.about.telemetry.title",
                    summaryKey: "settings.about.telemetry.summary",
                    leadingIcon: .system("chart.bar"),
                    isOn: $telemetryEnabled,
                    onTap: { isTelemetryDialogPresented = true }
                )

                ZafiroSettingsValueRow(
                    titleKey: "settings.about.version",
                    value: appVersionDisplay
                )
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.about.title"))
        .alert(
            Text("settings.about.telemetry.dialog.title"),
            isPresented: $isTelemetryDialogPresented
        ) {
            Button("settings.about.telemetry.dialog.positive") {
                openURL(AboutLinks.telemetryDoc)
            }
            Button("settings.about.telemetry.dialog.negative", role: .cancel) {}
        } message: {
            Text("settings.about.telemetry.dialog.text")
        }
    }

    private func openFeedbackIssue(title: String, body: String) {
        guard let url = AboutLinks.buildIssueURL(title: title, body: body) else { return }
        openURL(url)
    }

    private var appVersionDisplay: String {
        let info = Bundle.main.infoDictionary
        let shortVersion = (info?["CFBundleShortVersionString"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let buildVersion = (info?["CFBundleVersion"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let version = (shortVersion?.isEmpty == false ? shortVersion : nil) ?? "1.0"
        if let buildVersion, !buildVersion.isEmpty {
            return "\(version) (\(buildVersion))"
        }
        return version
    }

    private var bugReportBody: String {
        let template = String(localized: "settings.about.feedback.bug.template")
        return template
            .replacingOccurrences(of: "{{appVersion}}", with: appVersionDisplay)
            .replacingOccurrences(of: "{{osVersion}}", with: osVersionDisplay)
            .replacingOccurrences(of: "{{deviceModel}}", with: AboutDeviceInfo.modelIdentifier)
    }

    private var osVersionDisplay: String {
        #if os(iOS)
        let device = UIDevice.current
        return "\(device.systemName) \(device.systemVersion)"
        #elseif os(macOS)
        return "macOS \(ProcessInfo.processInfo.operatingSystemVersionString)"
        #else
        return ProcessInfo.processInfo.operatingSystemVersionString
        #endif
    }
}

private enum AboutLinks {
    static let authorHomepage = URL(string: "https://github.com/niki914")!
    static let github = URL(string: "https://github.com/niki914/zafiro")!
    static let afdian = URL(string: "https://afdian.com/a/niki914")!
    static let telegram = URL(string: "https://t.me/+ZPX2xtSl6RwyZGNl")!
    static let telemetryDoc = URL(string: "https://github.com/niki914/zafiro/blob/main/docs/TELEMETRY.md")!

    static let featureTitle = "[FEATURE] "
    static let bugTitle = "[BUG] "

    static func buildIssueURL(title: String, body: String) -> URL? {
        var components = URLComponents()
        components.scheme = "https"
        components.host = "github.com"
        components.path = "/niki914/zafiro/issues/new"
        components.queryItems = [
            URLQueryItem(name: "title", value: title),
            URLQueryItem(name: "body", value: body),
        ]
        return components.url
    }
}

private enum AboutDeviceInfo {
    static var modelIdentifier: String {
        #if os(macOS)
        if let hwModel = sysctlString(name: "hw.model") {
            return hwModel
        }
        #endif
        var systemInfo = utsname()
        uname(&systemInfo)
        let mirror = Mirror(reflecting: systemInfo.machine)
        let identifier = mirror.children.reduce(into: "") { result, element in
            guard let value = element.value as? Int8, value != 0 else { return }
            result.append(Character(UnicodeScalar(UInt8(value))))
        }
        return identifier.isEmpty ? "Unknown" : identifier
    }

    #if os(macOS)
    private static func sysctlString(name: String) -> String? {
        var size = 0
        guard sysctlbyname(name, nil, &size, nil, 0) == 0, size > 1 else {
            return nil
        }
        var buffer = [CChar](repeating: 0, count: size)
        guard sysctlbyname(name, &buffer, &size, nil, 0) == 0 else {
            return nil
        }
        let value = String(cString: buffer).trimmingCharacters(in: .whitespacesAndNewlines)
        return value.isEmpty ? nil : value
    }
    #endif
}

#Preview("About Settings") {
    NavigationStack {
        AboutSettingsView()
    }
}
