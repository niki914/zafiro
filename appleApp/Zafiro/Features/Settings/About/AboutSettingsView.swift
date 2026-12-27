import Foundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

struct AboutSettingsView: View {
    @Environment(\.openURL) private var openURL

    init() {}

    var body: some View {
        List {
            headerSection

            Section("settings.about.section.links") {
                externalLinkRow(
                    titleKey: "settings.about.author_homepage",
                    systemImage: "person.crop.circle",
                    url: AboutLinks.authorHomepage
                )
                externalLinkRow(
                    titleKey: "settings.about.github",
                    systemImage: "chevron.left.forwardslash.chevron.right",
                    url: AboutLinks.github
                )
                externalLinkRow(
                    titleKey: "settings.about.afdian",
                    systemImage: "heart",
                    url: AboutLinks.afdian
                )
                externalLinkRow(
                    titleKey: "settings.about.telegram",
                    systemImage: "paperplane",
                    url: AboutLinks.telegram
                )
            }

            Section("settings.about.section.feedback") {
                Button {
                    openFeedbackIssue(
                        title: AboutLinks.featureTitle,
                        body: String(localized: "settings.about.feedback.feature.template")
                    )
                } label: {
                    feedbackRowLabel(
                        titleKey: "settings.about.feedback_feature",
                        systemImage: "lightbulb"
                    )
                }
                .buttonStyle(.plain)

                Button {
                    openFeedbackIssue(
                        title: AboutLinks.bugTitle,
                        body: bugReportBody
                    )
                } label: {
                    feedbackRowLabel(
                        titleKey: "settings.about.feedback_bug",
                        systemImage: "ladybug"
                    )
                }
                .buttonStyle(.plain)
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .modifier(AboutSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.about.title"))
    }

    private var headerSection: some View {
        Section {
            VStack(spacing: 10) {
                Image("ZafiroGem")
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 64, height: 64)
                    .foregroundStyle(Color.accentColor)
                    .accessibilityHidden(true)

                Text("app.name")
                    .font(.title2.weight(.bold))
                    .foregroundStyle(.primary)

                Text("settings.about.description")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                Text("settings.about.version_format \(appVersionDisplay)")
                    .font(.footnote.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
        }
        .listRowBackground(Color.clear)
    }

    private func externalLinkRow(
        titleKey: String,
        systemImage: String,
        url: URL
    ) -> some View {
        Link(destination: url) {
            HStack(spacing: 12) {
                Image(systemName: systemImage)
                    .font(.body)
                    .foregroundStyle(.secondary)
                    .frame(width: 24)

                Text(LocalizedStringKey(titleKey))
                    .foregroundStyle(.primary)

                Spacer(minLength: 8)

                Image(systemName: "arrow.up.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
    }

    private func feedbackRowLabel(
        titleKey: String,
        systemImage: String
    ) -> some View {
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.body)
                .foregroundStyle(.secondary)
                .frame(width: 24)

            Text(LocalizedStringKey(titleKey))
                .foregroundStyle(.primary)

            Spacer(minLength: 8)

            Image(systemName: "arrow.up.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        }
        .contentShape(Rectangle())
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

private struct AboutSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}

#Preview("About Settings") {
    NavigationStack {
        AboutSettingsView()
    }
}
