---
name: reviewing
description: "Guidelines for high-ROI, read-only code reviews: scope control, functional correctness, architecture/performance/complexity/error checks, pragmatic approval bar, and structured output."
---

# Code Review Guidelines

Perform code reviews as a **read-only** audit focused on **high-ROI** defects. Modify files only when explicitly authorized.

## Scope & Context

- **Explicit scope first**: When given a specific file list, module, or parallel-work constraint (e.g., sibling tasks still editing, skip builds or unmerged shared files), stay strictly within that scope.
- **Default target**: When no explicit scope is specified, inspect uncommitted working-tree changes (`git status` and `git diff`, covering staged, unstaged, and untracked files).
- **Context baseline**: Follow the repository's conventions (consult `AGENTS.md` / `CLAUDE.md` if not already in your context) and any spec, design doc, or approved deviation whitelist referenced in the task. Respect explicit design decisions and whitelisted adaptations rather than flagging them as drift.

## Review Dimensions

Evaluate changes across five high-ROI dimensions:

1. **Correctness & spec alignment**: Behavioral accuracy, state consistency, edge-case logic, and conformance to the task's requirements or spec.
2. **Architecture & conventions**: Conformance to module boundaries, layering, naming, and repository conventions (including any project lint or static-check rules if present).
3. **Performance & lifecycle**: Resource or memory leaks (retained references, uncancelled async work or subscriptions), main-thread blocking, avoidable heavy allocations, and redundant UI re-renders.
4. **Reuse & complexity**: Significant duplication, over-engineering, speculative abstractions, or needlessly convoluted logic.
5. **Errors & boundaries**: Fault tolerance and fallbacks on critical paths (I/O, network, parsing, null/optional boundaries, cancellation).

## Pragmatic Bar

- **High-ROI signal only**: Surface issues with real correctness, stability, or maintainability impact. Skip low-ROI nitpicks (minor formatting preferences, negligible benign edge cases, personal taste).
- **Speculative edge-case gate**: Skip theoretical races, strict timing windows, or tiny-funnel edge cases that normal human input speed and real business sequencing cannot realistically hit. Only raise a low-probability edge case when its real-world impact justifies the complexity, and state the concrete failure mode, likelihood, and complexity cost for sign-off first.
- **Truth over theater**: When changes are sound (~90%+ solid with no real bugs), approve directly. Zero findings is a strong, expected outcome—never manufacture issues or overachieve just to look thorough.

## Output Format (In the user's language)

Structure every review in two parts:

1. **Verdict**: One-line decision (`Approve` / `Approve after fixes` / `Refactor required`).
2. **Findings**: Ordered from highest to lowest severity. Each finding states:
   - **Location**: File path and symbol or line range.
   - **Issue**: Root cause and impact.
   - **Fix**: Concrete remediation.
   *(When clean, state "No blocking findings.")*

## Examples

### Pragmatic Approval (Truth Over Theater)

- **Good**: Diff cleanly fixes a null boundary with a matching unit test and no regressions.
  Output: **Verdict**: Approve. **Findings**: No blocking findings.
- **Bad**: Suggesting three stylistic renames and a hypothetical concurrency guard on a single-threaded helper just to populate the Findings list.

### Speculative Edge-Case Gate

- **Good**: "Unplugging and replugging within 10ms could race port cleanup (low likelihood on physical USB). Adding a serialized actor queue adds ~40 lines—confirm whether to harden this now."
- **Bad**: Blocking approval on a theoretical microsecond race and demanding a concurrency rewrite without weighing likelihood or cost.

## Completion Criteria

Verify before delivering the review:

- Every finding maps to an actual symbol/line within the reviewed scope.
- Verdict and severity-ordered Findings match the Output Format.
- Zero files were modified unless explicitly authorized.
