# Dynamic Hooks: an AI agent that writes, compiles, and debugs Xposed / LSPosed modules on your phone

> Zafiro's Dynamic Hooks let an AI agent write multi-file Java 8 Hook code directly on an Android phone, compile it into DEX with the on-device ECJ compiler, implant it into the target app, and cold-start test it on a virtual display to verify it works — compatible with module loaders such as LSPosed, LSPatch, and NPatch, with no computer, no manual APK packaging and installation, and no phone restart anywhere in the loop.

## What it actually feels like to use

The traditional way to write an Xposed / LSPosed module is a heavy chain: open Android Studio on your computer, set up Gradle, look up the target classes, write the Hook, compile an APK, push it to the phone and install it, select the scope in LSPosed, force-stop the target app, open it by hand to reproduce the behavior, dig through logcat, then go back to the computer and edit the code again.

In Zafiro the whole process collapses into a closed loop inside one conversation:

1. You tell Zafiro what you want — for example "block this app's splash-screen ads", "intercept this popup", or "Hook this method and log its arguments on every call";
2. The agent creates a patch pack and writes the Java source, compiling it to DEX locally on the phone (if there are syntax or signature errors, the compiler diagnostics go straight back to the agent, which fixes them until it compiles cleanly);
3. Once the compiled artifact is implanted, the agent force-stops the target app, launches it on a **background virtual display**, drives the UI through the triggering path itself, and reads the structured runtime event log to confirm the Hook fired;
4. You just watch the virtual-display floating window from the side — **no computer to touch, no new APK to install by hand, no phone restart, and no repeatedly tapping through the app yourself to test** — and once the agent checks that `BOOT` and `HOOK_OK` all pass with no runtime errors, the patch is live.

## What it's concretely good for

- **Removing splash ads and interfering popups**: intercepting known ad SDK initialization, skipping splash countdowns, intercepting specific promotional dialogs or upgrade prompts.
- **Customizing app behavior**: changing return values of toggle methods, hiding UI entries you don't need, fine-tuning the interaction behavior of apps you use every day.
- **Reverse engineering and runtime debugging**: Hooking a target method or constructor, printing its arguments and return value from the callback, or reading fields deep in an object graph with `api.getPath(...)`, together with `api.emit(...)` outputting structured JSON events to pin down a problem.
- **Lightweight, centralized management**: instead of installing a separate Xposed APK for every small tweak, all patch packs live in Zafiro's Hook management page, ready to enable, disable, edit, or delete at any time.

## How the "no computer, no packaging, self-verifying" part works underneath

The entire chain runs locally on the phone, in five steps:

1. **A controlled Dynamic Hook Java contract (Java 8, `minSdk 26`)**
   The agent does not import `de.robv.android.xposed.*` directly. Instead it writes multi-file Java 8 source against the `com.niki914.xposed.api.dynamic.*` API that Zafiro provides (implementing a `DynamicHook` with a public no-arg constructor). The API covers method and constructor Hooking (`hookBefore`, `hookAfter`, `hookMethod`, `hookAllMethods`, `hookConstructor`, `hookAllConstructors`, `hookMember`), reflective calls and field access (`callMethod`, `getField`, `setField`, `getPath`), binding to a specific ClassLoader (`withClassLoader`), and logging and event output (`log`, `emit`, `dump`).
2. **An on-device DEX compiler (`libs/dex-compiler`)**
   The source is compiled and packaged into DEX locally on the phone by ECJ, with no dependency on any cloud build server. Compile-time imports are restricted to commonly used Java / Android framework packages plus a `com.niki914.xposed.api.dynamic.*` allowlist.
3. **Dynamic implantation and deferred-loading retries**
   The compiled DEX pack is implanted locally by package name, and registers itself by synchronously calling `onLoad(DynamicHookApi)` right after the target app cold-starts and `Application.attachBaseContext` runs. If the target class lives in a DEX loaded later, a string-based Hook automatically retries when the new `BaseDexClassLoader` appears (emitting a `HOOK_ERR` with `deferred=true` first, then a `HOOK_OK` with `deferred-hooked` once it lands).
4. **Virtual-display self-testing and structured event checks**
   The agent cold-starts the target app via Shizuku or Root with `am force-stop <packageName>`, brings it up on the virtual display and triggers the relevant screen, then reads `dynamic_hooks/events/<packageName>.jsonl` and checks, for the latest `pid`: `BOOT`, every expected `HOOK_OK`, zero `RUNTIME_ERR`, and the `LOG` / `EMIT` records after triggering. If a class name or parameter signature is wrong, the `HOOK_ERR` carries candidate method signatures or the ClassLoader chain back to the agent, which fixes the code from real runtime information instead of guessing.
5. **Exception circuit breaker and backup migration**
   The host runtime has a callback circuit breaker built in (it automatically `tripped`s to protect the host when an exception storm occurs); patch packs can also be exported and migrated in full as part of a [`.zafiro` backup](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) **Hooks** group.

## A minimal source example

```java
package com.example.patch;

import com.niki914.xposed.api.dynamic.DynamicHook;
import com.niki914.xposed.api.dynamic.DynamicHookApi;

public class MainHook implements DynamicHook {
    @Override
    public void onLoad(DynamicHookApi api) {
        api.hookBefore(
            "com.example.app.FeatureGate",
            "isEnabled",
            new Object[] { "java.lang.String", "int" },
            ctx -> {
                String key = (String) ctx.args()[0];
                if ("splash_ad".equals(key)) {
                    ctx.setResult(Boolean.FALSE);
                    api.emit("ad_blocked", "{\"key\":\"" + key + "\"}");
                }
            }
        );
    }
}
```

## Prerequisites and boundaries

| Item | Details |
|---|---|
| **Module loader and permissions** | Implanting a pack requires **Root**, and the target app must be in the scope of **LSPosed** (or a compatible loader such as **LSPatch** or **NPatch**); cold-starting the target app requires Shizuku or Root |
| **Is a decompiler built in?** | **No.** When only standard Android framework APIs are involved (Toast, Dialog, Activity lifecycle, and the like) the agent can write the Hook directly; when obfuscated class names or business methods of the target app are involved, the agent **will not guess class names** — you provide them, or you connect a decompilation service over [MCP](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) (such as [REA](https://github.com/morluto/rea) or the "APK MCP" built into MT Manager) |
| **Is a phone restart needed?** | **No restart needed**; but freshly compiled DEX only loads when the target app **cold-starts** (force-stop and reopen) |
| **System-process protection** | Dynamic Hooks **never** load into system processes with `uid < 10000`, so a mistaken Hook can't destabilize the system framework or trigger a reboot loop |
| **First-time creation consent** | Creating an App Patch pack for the first time asks for one explicit, one-time consent |
| **Verification paths that need accounts or private pages** | For trigger paths that need a personal login state or complex manual steps, the agent has you operate the UI yourself for a moment, then comes back and reads the runtime events to check the result |

---

### Related documents

- [Phone-Use and background virtual displays](https://github.com/niki914/zafiro/blob/main/docs/android/en/virtual-display-phone-use.md) — how the agent opens and tests the target app on a virtual display
- [Two-way MCP](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) — connect REA or MT Manager's APK MCP to join up "decompile and analyze → write the Hook → verify on the virtual display"
- [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) — how Hook packs migrate with a `.zafiro` backup
- [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) — the full permission ladder and capability map
