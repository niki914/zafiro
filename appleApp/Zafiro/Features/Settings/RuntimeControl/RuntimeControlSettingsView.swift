import SwiftUI

struct RuntimeControlSettingsView: View {
    @Bindable var store: RuntimeControlSettingsStore

    init(store: RuntimeControlSettingsStore) {
        self.store = store
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("runtime_control.idle_timeout.title")
                        Spacer()
                        Text(idleTimeoutLabel)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                    }

                    Slider(
                        value: Binding(
                            get: { store.idleTimeoutSeconds },
                            set: { store.setIdleTimeoutSeconds($0) }
                        ),
                        in: 0...120,
                        step: 5,
                        onEditingChanged: { isEditing in
                            if !isEditing {
                                store.commitIdleTimeoutSeconds()
                            }
                        }
                    )

                    HStack {
                        Text("runtime_control.off")
                        Spacer()
                        Text("120s")
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)

                    Text("runtime_control.idle_timeout.summary")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)

                VStack(alignment: .leading, spacing: 6) {
                    Stepper(
                        value: Binding(
                            get: { store.retryMaxAttempts },
                            set: { store.setRetryMaxAttempts($0) }
                        ),
                        in: 0...5
                    ) {
                        HStack {
                            Text("runtime_control.retry_attempts.title")
                            Spacer()
                            Text("\(store.retryMaxAttempts)")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .monospacedDigit()
                        }
                    }

                    Text("runtime_control.retry_attempts.summary")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)
            } header: {
                Text("runtime_control.section.network")
            }

            Section {
                ZafiroMenuPickerRow(
                    titleKey: "runtime_control.repetition.title",
                    summaryKey: "runtime_control.repetition.summary",
                    selection: store.repetitionSensitivity,
                    options: RepetitionSensitivityOption.allCases.map {
                        ZafiroMenuPickerOption(
                            value: $0.rawValue,
                            localizationKey: $0.titleKey
                        )
                    },
                    onSelect: { store.setRepetitionSensitivity($0) }
                )

                ZafiroSettingsToggleRow(
                    titleKey: "runtime_control.stop_round_on_command_deny.title",
                    isOn: Binding(
                        get: { store.stopRoundOnCommandDeny },
                        set: { store.setStopRoundOnCommandDeny($0) }
                    )
                )

                ZafiroSettingsToggleRow(
                    titleKey: "runtime_control.keep_screen_on.title",
                    summaryKey: "runtime_control.keep_screen_on.summary",
                    isOn: Binding(
                        get: { store.keepScreenOn },
                        set: { store.setKeepScreenOn($0) }
                    )
                )
            } header: {
                Text("runtime_control.section.stability")
            }

            Section {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("runtime_control.compaction_threshold.title")
                        Spacer()
                        Text(compactionThresholdLabel)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                    }

                    Slider(
                        value: Binding(
                            get: { Double(store.compactionThresholdPercent) },
                            set: { store.setCompactionThresholdSliderValue($0) }
                        ),
                        in: 0...95,
                        step: 1,
                        onEditingChanged: { isEditing in
                            if !isEditing {
                                store.commitCompactionThreshold()
                            }
                        }
                    )

                    HStack {
                        Text("runtime_control.off")
                        Spacer()
                        Text("95%")
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)

                    Text("runtime_control.compaction_threshold.summary")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)
            } header: {
                Text("runtime_control.section.compaction")
            }

            ZafiroSettingsInlineErrorSection(message: store.errorMessage)
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.runtime_control.title"))
        .task {
            await store.load()
        }
    }

    private var idleTimeoutLabel: String {
        let seconds = Int(store.idleTimeoutSeconds.rounded())
        if seconds <= 0 {
            return String(localized: "runtime_control.off")
        }
        return "\(seconds)s"
    }

    private var compactionThresholdLabel: String {
        if store.compactionThresholdPercent <= 0 {
            return String(localized: "runtime_control.off")
        }
        return "\(store.compactionThresholdPercent)%"
    }
}
