import Foundation

enum McpHeadersError: Error, Equatable, Sendable {
    case invalidJson
    case notObject
    case emptyKey
    case nonStringValue

    var localizationKey: String {
        switch self {
        case .invalidJson:
            "mcp.error.headers_invalid_json"
        case .notObject:
            "mcp.error.headers_not_object"
        case .emptyKey:
            "mcp.error.headers_empty_key"
        case .nonStringValue:
            "mcp.error.headers_non_string"
        }
    }
}

enum McpHeadersCodec {
    static func parse(_ raw: String) -> Result<[String: String], McpHeadersError> {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return .success([:])
        }
        guard let data = trimmed.data(using: .utf8),
              let element = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) else {
            return .failure(.invalidJson)
        }
        guard let object = element as? [String: Any] else {
            return .failure(.notObject)
        }

        var headers: [String: String] = [:]
        headers.reserveCapacity(object.count)
        for (rawKey, value) in object {
            if rawKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return .failure(.emptyKey)
            }
            guard let stringValue = value as? String else {
                return .failure(.nonStringValue)
            }
            headers[rawKey] = stringValue
        }
        return .success(headers)
    }

    static func format(_ headers: [String: String]) -> String {
        guard !headers.isEmpty else { return "" }
        let sortedKeys = headers.keys.sorted()
        var lines: [String] = ["{"]
        for (index, key) in sortedKeys.enumerated() {
            let value = headers[key] ?? ""
            let suffix = index == sortedKeys.count - 1 ? "" : ","
            lines.append("  \(jsonString(key)): \(jsonString(value))\(suffix)")
        }
        lines.append("}")
        return lines.joined(separator: "\n")
    }

    private static func jsonString(_ value: String) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: [value], options: [.withoutEscapingSlashes]),
              let encoded = String(data: data, encoding: .utf8),
              encoded.count >= 2 else {
            return "\"\""
        }
        return String(encoded.dropFirst().dropLast())
    }
}
