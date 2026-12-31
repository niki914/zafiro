import SwiftUI

struct SettingsPageDescriptionSection<Accessory: View>: View {
    private let text: LocalizedStringKey
    private let accessory: Accessory

    init(
        _ text: LocalizedStringKey,
        @ViewBuilder accessory: () -> Accessory
    ) {
        self.text = text
        self.accessory = accessory()
    }

    var body: some View {
        Section {
            EmptyView()
        } header: {
            VStack(alignment: .leading, spacing: 10) {
                Text(text)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)

                accessory
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .textCase(nil)
            .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 4, trailing: 0))
        }
    }
}

extension SettingsPageDescriptionSection where Accessory == EmptyView {
    init(_ text: LocalizedStringKey) {
        self.init(text) {
            EmptyView()
        }
    }
}
