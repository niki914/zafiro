import CoreFoundation
import Foundation

enum TurnToolPresentation {
    static let phoneUseTools: Set<String> = [
        "screen_operation",
        "screens",
        "screen_operation_accessibility",
        "screen_operation_shell",
    ]

    static let openTools: Set<String> = [
        "open",
        "launch_app",
        "open_uri",
    ]

    static func displayNameKey(forTool name: String) -> String? {
        if phoneUseTools.contains(name) {
            return "chat.tool.display.phone_use"
        }
        if openTools.contains(name) {
            return "chat.tool.display.open"
        }
        switch name {
        case "shell":
            return "chat.tool.display.shell"
        case "ssh":
            return "chat.tool.display.ssh"
        case "load_skill":
            return "chat.tool.display.load_skill"
        case "execute_python":
            return "chat.tool.display.execute_python"
        case "execute_js":
            return "chat.tool.display.execute_js"
        case "codemode":
            return "chat.tool.display.codemode"
        case "create_custom_tool":
            return "chat.tool.display.create_custom_tool"
        case "memory":
            return "chat.tool.display.memory"
        case "notify":
            return "chat.tool.display.notify"
        case "read_custom_tool":
            return "chat.tool.display.read_custom_tool"
        case "find_installed_apps":
            return "chat.tool.display.find_installed_apps"
        case "screenshot":
            return "chat.tool.display.screenshot"
        case "view_image":
            return "chat.tool.display.view_image"
        case "py_meta_tools":
            return "chat.tool.display.py_meta_tools"
        default:
            return nil
        }
    }

    static func subtitle(forTool name: String, argumentsJson: String?) -> String? {
        guard let args = parseJsonObject(argumentsJson) else { return nil }

        if let explicitIntent = stringValue(args["ui_intent"]), !explicitIntent.isEmpty {
            return preview(of: explicitIntent)
        }

        let fallbackKeys: [String]
        switch name {
        case "load_skill":
            fallbackKeys = ["id"]
        case "open":
            fallbackKeys = ["app_name", "package_name", "name", "uri", "url", "app"]
        case "open_uri":
            fallbackKeys = ["uri", "url"]
        case "launch_app":
            fallbackKeys = ["name", "package_name", "app"]
        case "screen_operation", "screens":
            fallbackKeys = ["operation", "action"]
        case "find_installed_apps":
            fallbackKeys = ["query", "keyword"]
        case "notify":
            fallbackKeys = ["content", "title"]
        case "memory":
            fallbackKeys = ["content", "query"]
        case "view_image":
            fallbackKeys = ["path", "uri"]
        case "screenshot":
            fallbackKeys = ["screen"]
        case "screen_operation_accessibility", "screen_operation_shell":
            fallbackKeys = ["action"]
        default:
            return nil
        }

        for key in fallbackKeys {
            if let value = stringValue(args[key]), !value.isEmpty {
                return preview(of: value)
            }
        }
        return nil
    }

    static func commandInput(forTool name: String, argumentsJson: String?) -> String? {
        guard let args = parseJsonObject(argumentsJson) else { return nil }

        let keys: [String]
        switch name {
        case "shell", "ssh":
            keys = ["command", "action"]
        case "execute_python", "execute_js", "codemode":
            keys = ["code"]
        case "py_meta_tools":
            keys = ["tool", "action"]
        default:
            return nil
        }

        for key in keys {
            if let value = stringValue(args[key]) {
                let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
                if !clean.isEmpty {
                    return clean
                }
            }
        }
        return nil
    }

    static func formatConciseOutput(name: String, rawResult: String?) -> String? {
        guard let rawResult else { return nil }
        let trimmedRaw = rawResult.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedRaw.isEmpty else { return nil }

        let unwrapped: String
        if trimmedRaw.hasPrefix("#!tool-result") {
            if let range = trimmedRaw.range(of: "\n\n") {
                unwrapped = trimmedRaw[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
            } else {
                unwrapped = trimmedRaw
                    .dropFirst("#!tool-result".count)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
            }
        } else {
            unwrapped = trimmedRaw
        }

        if let json = parseJsonObject(unwrapped) {
            let stdoutParts = ["stdout", "output", "stderr"]
                .compactMap { stringValue(json[$0]) }
                .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            if !stdoutParts.isEmpty {
                return stdoutParts.joined(separator: "\n")
            }

            if name == "find_installed_apps", let dataArray = json["data"] as? [[String: Any]], !dataArray.isEmpty {
                let apps = dataArray.compactMap { item -> String? in
                    let appName = stringValue(item["app_name"])
                    let pkg = stringValue(item["package_name"])
                    if let appName, !appName.isEmpty, let pkg, !pkg.isEmpty {
                        return "\(appName) (\(pkg))"
                    }
                    if let appName, !appName.isEmpty { return appName }
                    if let pkg, !pkg.isEmpty { return pkg }
                    return nil
                }
                if !apps.isEmpty {
                    return apps.joined(separator: "\n")
                }
            }

            if let message = stringValue(json["message"]),
               !message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return message
            }

            if let dataText = primitiveString(json["data"]),
               !dataText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return dataText
            }
        }

        return unwrapped.isEmpty ? nil : unwrapped
    }

    static func preview(of input: String?) -> String? {
        guard let input else { return nil }
        for line in input.components(separatedBy: .newlines) {
            let collapsed = line
                .components(separatedBy: .whitespacesAndNewlines)
                .filter { !$0.isEmpty }
                .joined(separator: " ")
            if !collapsed.isEmpty {
                return collapsed
            }
        }
        return nil
    }

    static func icon(forTool name: String) -> ChatActionIcon {
        if phoneUseTools.contains(name) || name == "screenshot" {
            return .system("iphone")
        }
        if openTools.contains(name) {
            return .system("arrow.up.right.square")
        }
        if name.localizedCaseInsensitiveContains("python") {
            return .asset("PythonLogo")
        }
        if name == "codemode"
            || name == "execute_js"
            || name.localizedCaseInsensitiveContains("shell")
            || name.localizedCaseInsensitiveContains("ssh") {
            return .system("terminal")
        }
        if name == "view_image" {
            return .system("photo")
        }
        if name == "write" || name == "edit" {
            return .system("pencil")
        }
        if name.localizedCaseInsensitiveContains("skill") {
            return .system("book")
        }
        return .system("wrench.fill")
    }

    private static func parseJsonObject(_ raw: String?) -> [String: Any]? {
        guard let raw else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix("{"),
              let data = trimmed.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        return object
    }

    private static func stringValue(_ value: Any?) -> String? {
        value as? String
    }

    private static func primitiveString(_ value: Any?) -> String? {
        guard let value else { return nil }
        if let string = value as? String {
            return string
        }
        if let number = value as? NSNumber {
            if CFGetTypeID(number) == CFBooleanGetTypeID() {
                return number.boolValue ? "true" : "false"
            }
            return number.stringValue
        }
        return nil
    }
}
