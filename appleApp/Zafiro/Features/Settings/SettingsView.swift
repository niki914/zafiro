import SwiftUI

struct SettingsView: View {
    let store: SettingsStore
    let onNavigate: (RootRoute) -> Void

    var body: some View {
        List {
            Section("settings.section.model") {
                Button {
                    onNavigate(.modelConfigs)
                } label: {
                    HStack {
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("settings.model.title")
                                    .foregroundStyle(.primary)
                                Text(modelSummaryText)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        } icon: {
                            Image(systemName: "cpu")
                        }

                        Spacer()

                        Image(systemName: "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }

            Section("settings.section.diagnostics") {
                Button {
                    onNavigate(.logs)
                } label: {
                    HStack {
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("settings.logs.title")
                                    .foregroundStyle(.primary)
                                Text("settings.logs.subtitle")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        } icon: {
                            Image(systemName: "doc.text.magnifyingglass")
                        }

                        Spacer()

                        Image(systemName: "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }

            Section("settings.section.runtime") {
                LabeledContent("settings.runtime.status", value: "ZafiroCore")
                VStack(alignment: .leading, spacing: 4) {
                    Text("settings.runtime.data_dir")
                        .font(.subheadline)
                    Text(store.state.dataDir)
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("settings.runtime.logs_dir")
                        .font(.subheadline)
                    Text(store.state.logsDir)
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                }
            }
        }
        .navigationTitle(Text("settings.title"))
        .task {
            store.send(.onAppear)
        }
    }

    private var modelSummaryText: String {
        if let active = store.state.activeModel {
            return active.subtitle.isEmpty ? active.displayName : "\(active.displayName) · \(active.subtitle)"
        }
        return String(localized: "settings.model.not_configured")
    }
}
