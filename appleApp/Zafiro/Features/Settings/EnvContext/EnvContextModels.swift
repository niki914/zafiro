import Foundation
@preconcurrency import ZafiroCore

enum EnvContextVariableDetailMode: Hashable, Sendable {
    case create
    case edit(key: String)
}

struct EnvContextVariableItem: Identifiable, Equatable, Hashable, Sendable {
    let key: String
    let value: String
    let enabled: Bool

    var id: String { key }
}

enum EnvContextValidation {
    static let keyPattern = "^[a-zA-Z0-9_-]+$"

    static var reservedKeysLowercased: Set<String> {
        [
            RuntimeEnvContextConfig.companion.KEY_DATE.lowercased(),
            RuntimeEnvContextConfig.companion.KEY_TIME.lowercased(),
            RuntimeEnvContextConfig.companion.KEY_DEVICE.lowercased(),
            RuntimeEnvContextConfig.companion.KEY_VIRTUAL_DISPLAY.lowercased(),
        ]
    }

    static func isValidKeyFormat(_ key: String) -> Bool {
        key.range(of: keyPattern, options: .regularExpression) != nil
    }

    static func isReservedKey(_ key: String) -> Bool {
        reservedKeysLowercased.contains(key.lowercased())
    }

    static func isDuplicateKey(
        _ key: String,
        previousKey: String?,
        existingKeys: [String]
    ) -> Bool {
        let lowerCandidate = key.lowercased()
        let lowerPrevious = previousKey?.lowercased()
        return existingKeys.contains { existing in
            let lowerExisting = existing.lowercased()
            if let lowerPrevious, lowerExisting == lowerPrevious {
                return false
            }
            return lowerExisting == lowerCandidate
        }
    }
}
