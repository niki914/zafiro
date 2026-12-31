# Phone-Use and background virtual displays: open-source, rootless background phone automation

> Zafiro's Phone-Use uses a two-layer screen interaction mechanism — "accessibility semantic tree first, screenshot vision as the fallback" — and by default runs tasks on a background virtual display driven by Shizuku / Sui. It gives you the background agent experience of vendor phones like the Doubao Phone, but without being tied to specific hardware or a closed cloud model: configure Shizuku or Sui (no Root) on any Android 8.0+ phone and the AI operates apps in the background while your main screen stays free and undisturbed.

## Why a "background virtual display" is far more practical than taking over the main screen

Many phone automation approaches just take over your physical main screen: the moment a task starts, all you can do is watch the phone tap around by itself — you can't reply on chat apps, you can't switch apps, and one stray touch throws the whole flow off track.

Zafiro's default strategy is **Virtual First**:

- Once the device has **Shizuku or Sui** configured (neither requires Root), the agent creates a separate background virtual display for the current conversation and launches the target app directly on it;
- Your physical main screen stays completely free — keep watching videos, replying to messages, or scrolling a feed;
- A lightweight **mini floating card for the virtual display** shows on screen so you can glance at background progress whenever you like; tap the card and it smoothly expands into a full window with **direct touch injection** — if the flow reaches a password entry, a verification code, or a payment confirmation, you finish that step yourself in the expanded window and the task carries on;
- **Landscape mode** is supported (for example, when opening Chrome to look things up or fill in forms, the virtual display starts in landscape, with a wider view and less flipping back and forth);
- When you **Fork, Regenerate, or Rewind** the current conversation, the associated virtual display transfers seamlessly with the session — no reopening the app and walking the flow from the top.

If Shizuku / Sui isn't configured or virtual display creation fails, Zafiro automatically falls back to **main-screen mode** (the Android accessibility service alone is enough).

## Typical use cases

- **Delegating everyday app chores to the background**: have the AI open food-delivery, music, shopping, ticketing, or news apps on a background virtual display to do the tedious steps — searching, comparing prices, picking a song, getting ready to place an order — while you stay on the main screen doing something else.
- **Interactive web browsing (built-in `browser-use` Skill)**: for web tasks that need clicks, form filling, or a logged-in session, the agent launches Chrome on a landscape virtual display; Chrome on Android exposes the web DOM into the view tree, so the agent reads pages, clicks links, and fills forms just like it would a native app.
- **Pairing with [Dynamic Hooks](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) to verify a patch automatically**: right after writing an Xposed patch, the agent cold-starts the target app on the virtual display, walks the reproduction path, and checks the runtime Hook log — without disturbing your foreground screen at any point.

## The interaction loop underneath: semantic tree first, visual coordinates as fallback

Zafiro does not throw a full-resolution whole-screen screenshot at a multimodal model to guess coordinates at every step. The layers cooperate instead:

| Interaction layer | Applies to | How it works and what it buys you |
|---|---|---|
| **Semantic tree layer (preferred)** | Native Android apps, system settings, Chrome web pages | Dual-depth node extraction with resource pooling through the accessibility module; clicks, inputs, and scrolls by node `token`, or searches nodes by keyword; after every write operation it automatically waits for the UI to settle and returns the refreshed node tree, avoiding redundant screen reads and screenshot costs |
| **Visual pixel layer (on demand)** | Canvas / Flutter / Unity and other self-drawn interfaces, or when the view tree is empty | Captures a screen screenshot, converts to physical pixel coordinates using the real screen size and the screenshot scale factor, then taps or swipes |

A few engineering details that directly affect success rates:

- **Avoiding system edge gestures**: scrolls and swipes start from the middle of the container by default, avoiding the bottom gesture bar, the navigation bar, and floating playback bars;
- **End-of-list detection**: if two consecutive swipes produce no change in the visible node tree and no loading indicator, it stops swiping blind, preventing infinite loops;
- **Remembering UI traps**: when it runs into a stable quirk of a particular app (a misleading tappable parent container, a transparent overlay, an offset tap region), the agent notes the pattern for that app in Memory and routes around it next time.

## Permission requirements and real limits

| Run mode | Permissions required | Can it share the phone with the main screen? |
|---|---|---|
| **Background virtual display (recommended)** | Accessibility service + Shizuku or Sui (no Root) | **Yes** — the main screen stays usable and undisturbed |
| **Physical main-screen (fallback)** | Accessibility service only | No — the agent operates the visible screen directly |

- **Consent and giving up gracefully**: first use of Phone-Use asks for your explicit consent; when a permission is missing or the system refuses, it says so plainly and stops, instead of retrying forever.
- **System-level screen protection limits**: some banking, payment, or anti-screenshot/anti-recording (`FLAG_SECURE`) apps, and apps that strictly restrict secondary-display rendering, may show a black screen on a virtual display or refuse to respond; for those cases, switch back to the main screen, or handle the sensitive steps yourself in the expanded window.

---

### Related documents

- [Dynamic Hooks: writing, compiling, and debugging Xposed modules on your phone](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md)
- [CodeMode and context management](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) — how multi-step automation tasks keep context and token costs in check
- [Everyday interaction and memory](https://github.com/niki914/zafiro/blob/main/docs/android/en/daily-workflow.md) — how Memory and conversation branches move the virtual display along
- [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) — the full permission ladder and capability map
