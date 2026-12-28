import SwiftUI
#if os(macOS)
import AppKit
#endif

@main
struct ZafiroApp: App {
    @State private var container = AppContainer()

    var body: some Scene {
        WindowGroup {
            RootShellView(container: container)
                .preferredColorScheme(container.appPreferencesStore.preferredColorScheme)
                .environment(\.zafiroMarkdownScale, container.appPreferencesStore.markdownScale)
                .task {
                    await container.appPreferencesStore.load()
                }
                #if os(macOS)
                .frame(minWidth: 420, minHeight: 580)
                .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in
                    container.shutdown()
                }
                #endif
        }
    }
}
