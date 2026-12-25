import SwiftUI

struct HomeView: View {
    let store: HomeStore

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                headerSection
                activeModelCard
                chatSlotCard
                quickActionsSection
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 24)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle(Text("app.name"))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .toolbar {
            ToolbarItem(placement: leadingToolbarPlacement) {
                Button {
                    store.send(.openConversationsDrawer)
                } label: {
                    Image(systemName: "sidebar.left")
                }
                .accessibilityLabel(Text("home.toolbar.conversations"))
            }

            ToolbarItem(placement: trailingToolbarPlacement) {
                Button {
                    store.send(.navigate(.settings))
                } label: {
                    Image(systemName: "gearshape")
                }
                .accessibilityLabel(Text("home.toolbar.settings"))
            }
        }
        .task {
            store.send(.onAppear)
        }
    }

    private var headerSection: some View {
        VStack(spacing: 10) {
            Image(systemName: "sparkles")
                .font(.system(size: 36, weight: .semibold))
                .foregroundStyle(.tint)

            Text("app.name")
                .font(.title2.weight(.semibold))

            Label("home.runtime.ready_badge", systemImage: "checkmark.circle.fill")
                .font(.footnote.weight(.medium))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .zafiroGlassCapsule()
        }
        .padding(.top, 8)
    }

    private var activeModelCard: some View {
        Button {
            store.send(.navigate(.modelConfigs))
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Label("home.active_model.section_title", systemImage: "cpu")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)

                    Spacer()

                    if store.state.isLoadingModelSummary {
                        ProgressView()
                            .controlSize(.small)
                    } else {
                        Image(systemName: "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                }

                if let activeModel = store.state.activeModel {
                    Text(activeModel.displayName)
                        .font(.headline)
                        .foregroundStyle(.primary)

                    if !activeModel.subtitle.isEmpty {
                        Text(activeModel.subtitle)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                } else {
                    Text("home.active_model.empty_subtitle")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .zafiroGlassCard()
        }
        .buttonStyle(.plain)
    }

    private var chatSlotCard: some View {
        VStack(spacing: 10) {
            Image(systemName: "bubble.left.and.text.bubble.right")
                .font(.system(size: 28))
                .foregroundStyle(.secondary)

            Text("home.chat_slot.title")
                .font(.headline)

            Text("home.chat_slot.body")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 20)
        .padding(.vertical, 28)
        .zafiroGlassCard()
    }

    private var quickActionsSection: some View {
        HStack(spacing: 12) {
            Button {
                store.send(.navigate(.settings))
            } label: {
                Label("home.quick_actions.settings", systemImage: "gearshape")
                    .font(.subheadline.weight(.medium))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .zafiroGlassCard(cornerRadius: 14)
            }
            .buttonStyle(.plain)

            Button {
                store.send(.navigate(.logs))
            } label: {
                Label("home.quick_actions.logs", systemImage: "doc.text.magnifyingglass")
                    .font(.subheadline.weight(.medium))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .zafiroGlassCard(cornerRadius: 14)
            }
            .buttonStyle(.plain)
        }
    }

    private var leadingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarLeading
        #else
        .navigation
        #endif
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .primaryAction
        #endif
    }
}
