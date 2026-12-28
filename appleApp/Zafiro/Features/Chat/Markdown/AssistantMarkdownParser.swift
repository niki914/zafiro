import Foundation
import Textual

@MainActor
struct AssistantMarkdownParser: MarkupParser {
    static let shared = AssistantMarkdownParser()

    private let baseParser = AttributedStringMarkdownParser.markdown(syntaxExtensions: [.math])

    func attributedString(for input: String) throws -> AttributedString {
        try baseParser.attributedString(for: Self.normalizeDisplayMath(input))
    }

    /// Normalizes standalone `$$...$$` display math blocks (outside fenced code blocks) into
    /// Textual's native ` ```math ` fenced code block so Foundation CommonMark does not split
    /// multi-line formulas or parse `_`/`*` emphasis inside LaTeX.
    nonisolated static func normalizeDisplayMath(_ markdown: String) -> String {
        guard markdown.contains("$$") else { return markdown }

        let lines = splitLinesPreservingEndings(markdown)
        var output = ""
        output.reserveCapacity(markdown.utf8.count + 32)

        var openFence: FenceState?
        var pendingMathRaw: [Substring]?
        var pendingMathBody: [Substring] = []
        var lastEmittedWasBlank = true
        var needsBlankLineBeforeNext = false

        func emitMathFence(_ bodyLines: [Substring]) {
            if !lastEmittedWasBlank {
                output.append("\n")
            }
            needsBlankLineBeforeNext = false
            let fence = String(repeating: "`", count: mathFenceLength(for: bodyLines))
            output.append(fence)
            output.append("math\n")
            for bodyLine in bodyLines {
                output.append(contentsOf: bodyLine)
                output.append("\n")
            }
            output.append(fence)
            output.append("\n")
            lastEmittedWasBlank = false
            needsBlankLineBeforeNext = true
        }

        for line in lines {
            let content = stripLineEnding(line)

            if let fence = openFence {
                output.append(contentsOf: line)
                if isClosingFence(content, matching: fence) {
                    openFence = nil
                }
                lastEmittedWasBlank = false
                continue
            }

            if pendingMathRaw != nil {
                let (spaces, _) = leadingIndentCount(content)
                let trimmed = content.trimmingCharacters(in: .whitespaces)
                if spaces <= 3 && trimmed == "$$" {
                    emitMathFence(pendingMathBody)
                    pendingMathRaw = nil
                    pendingMathBody.removeAll(keepingCapacity: true)
                } else {
                    pendingMathRaw?.append(line)
                    pendingMathBody.append(content)
                }
                continue
            }

            let trimmed = content.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty {
                needsBlankLineBeforeNext = false
                output.append(contentsOf: line)
                lastEmittedWasBlank = true
                continue
            }

            if let opened = parseOpeningFence(content) {
                if needsBlankLineBeforeNext {
                    output.append("\n")
                    needsBlankLineBeforeNext = false
                }
                openFence = opened
                output.append(contentsOf: line)
                lastEmittedWasBlank = false
                continue
            }

            let (spaces, _) = leadingIndentCount(content)
            if spaces <= 3 && trimmed == "$$" {
                pendingMathRaw = [line]
                pendingMathBody.removeAll(keepingCapacity: true)
                continue
            }

            if spaces <= 3, let singleLineLatex = parseSingleLineDisplayMath(trimmed) {
                emitMathFence([singleLineLatex])
                continue
            }

            if needsBlankLineBeforeNext {
                output.append("\n")
                needsBlankLineBeforeNext = false
            }
            output.append(contentsOf: line)
            lastEmittedWasBlank = false
        }

        // Preserve unclosed streaming `$$` blocks verbatim until the closing fence arrives.
        if let unclosed = pendingMathRaw {
            if needsBlankLineBeforeNext {
                output.append("\n")
            }
            for rawLine in unclosed {
                output.append(contentsOf: rawLine)
            }
        }

        return output
    }

    /// Returns `true` when the markdown contains at least one non-math fenced code block and every
    /// such block is blank/whitespace-only. Used to hide copy affordances on empty code blocks.
    nonisolated static func containsOnlyBlankCodeBlocks(in markdown: String) -> Bool {
        guard markdown.contains("```") || markdown.contains("~~~") else { return false }

        let lines = splitLinesPreservingEndings(markdown)
        var openFence: FenceState?
        var openIsMath = false
        var currentBody = ""
        var foundCodeFence = false

        for line in lines {
            let content = stripLineEnding(line)
            if let fence = openFence {
                if isClosingFence(content, matching: fence) {
                    if !openIsMath {
                        foundCodeFence = true
                        if !currentBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            return false
                        }
                    }
                    currentBody = ""
                    openFence = nil
                    openIsMath = false
                } else if !openIsMath {
                    currentBody.append(contentsOf: content)
                }
            } else if let opened = parseOpeningFence(content) {
                openFence = opened
                openIsMath = opened.languageHint == "math"
                currentBody = ""
            }
        }

        if openFence != nil && !openIsMath {
            foundCodeFence = true
            if !currentBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return false
            }
        }

        return foundCodeFence
    }

    // MARK: - Helpers

    private struct FenceState {
        let character: Character
        let length: Int
        let languageHint: String
    }

    nonisolated private static func splitLinesPreservingEndings(_ string: String) -> [Substring] {
        var result: [Substring] = []
        var lineStart = string.startIndex
        var cursor = string.startIndex

        while cursor < string.endIndex {
            if string[cursor] == "\n" {
                let next = string.index(after: cursor)
                result.append(string[lineStart..<next])
                lineStart = next
                cursor = next
            } else {
                cursor = string.index(after: cursor)
            }
        }

        if lineStart < string.endIndex {
            result.append(string[lineStart..<string.endIndex])
        }

        return result
    }

    nonisolated private static func stripLineEnding(_ line: Substring) -> Substring {
        var end = line.endIndex
        if end > line.startIndex && line[line.index(before: end)] == "\n" {
            end = line.index(before: end)
        }
        if end > line.startIndex && line[line.index(before: end)] == "\r" {
            end = line.index(before: end)
        }
        return line[..<end]
    }

    nonisolated private static func leadingIndentCount(_ line: Substring) -> (spaces: Int, index: Substring.Index) {
        var count = 0
        var idx = line.startIndex
        while idx < line.endIndex && line[idx] == " " && count < 4 {
            count += 1
            idx = line.index(after: idx)
        }
        return (count, idx)
    }

    nonisolated private static func parseOpeningFence(_ line: Substring) -> FenceState? {
        let (spaces, idx) = leadingIndentCount(line)
        guard spaces <= 3, idx < line.endIndex else { return nil }

        let fenceChar = line[idx]
        guard fenceChar == "`" || fenceChar == "~" else { return nil }

        var count = 0
        var cursor = idx
        while cursor < line.endIndex && line[cursor] == fenceChar {
            count += 1
            cursor = line.index(after: cursor)
        }
        guard count >= 3 else { return nil }

        let infoString = line[cursor...]
        if fenceChar == "`" && infoString.contains("`") {
            return nil
        }

        let language = infoString
            .trimmingCharacters(in: .whitespaces)
            .split(whereSeparator: \.isWhitespace)
            .first
            .map { $0.lowercased() } ?? ""

        return FenceState(character: fenceChar, length: count, languageHint: language)
    }

    nonisolated private static func isClosingFence(_ line: Substring, matching fence: FenceState) -> Bool {
        let (spaces, idx) = leadingIndentCount(line)
        guard spaces <= 3, idx < line.endIndex else { return false }

        var count = 0
        var cursor = idx
        while cursor < line.endIndex && line[cursor] == fence.character {
            count += 1
            cursor = line.index(after: cursor)
        }
        guard count >= fence.length else { return false }

        return line[cursor...].allSatisfy { $0 == " " || $0 == "\t" }
    }

    nonisolated private static func parseSingleLineDisplayMath(_ trimmed: String) -> Substring? {
        guard trimmed.count > 4, trimmed.hasPrefix("$$"), trimmed.hasSuffix("$$") else {
            return nil
        }
        let inner = trimmed.dropFirst(2).dropLast(2)
        guard !inner.contains("$$") else { return nil }
        let innerTrimmed = inner.trimmingCharacters(in: .whitespaces)
        guard !innerTrimmed.isEmpty else { return nil }
        return Substring(innerTrimmed)
    }

    nonisolated private static func mathFenceLength(for bodyLines: [Substring]) -> Int {
        var maxRun = 0
        for line in bodyLines {
            var currentRun = 0
            for ch in line {
                if ch == "`" {
                    currentRun += 1
                    if currentRun > maxRun {
                        maxRun = currentRun
                    }
                } else {
                    currentRun = 0
                }
            }
        }
        return max(3, maxRun + 1)
    }
}
