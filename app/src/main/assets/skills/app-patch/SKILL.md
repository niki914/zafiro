---
name: app-patch
description: Develop, build, debug, or maintain dynamic Java app patches with app_patch. Load when writing or editing Xposed/LSPosed hook suites, compiling Java sources to DEX, verifying runtime hook events, or troubleshooting a patch that fails to load or fire.
---

# App Patch

Zafiro compiles multi-file Java 8 sources on-device into a single `.dex` and loads it into the target app on cold start via LSPosed (`InMemoryDexClassLoader`). Root required.

## Scope & Prerequisites

- **No built-in reverse engineering**: Zafiro only builds, loads, and observes patches. Skip analysis for simple requests you can write from known framework APIs (inject a Toast/dialog, hook basic components such as Activity lifecycle): scaffold directly. For target business logic (exact class/method/field names, sub-processes), first check whether your own tool list already offers a reverse-engineering/decompiler MCP and use it; if none, tell the user to install REA (https://github.com/morluto/rea) or use MT管理器's built-in "APK MCP". Never guess target names.
- **New patch: ask the user first (don't verify it yourself)** — what loads Xposed modules here (LSPosed, LSPatch/NPatch, else), unless memory already has it; save new answers to memory. Always also ask whether the target app is ticked in scope (or is the patched build), even when the framework is known. Editing an existing patch asks neither — it already loads. Proceed, wait for the tick, or stop, based on what they tell you.
- **Screen work**: When a step needs the target app on screen (cold-start exercise, verification), load `phone-use` first and run the app on a virtual display; fall back to the main screen only when virtual-display creation fails, per `phone-use`.

## Workflow

1. **Recon**: Confirm target package name, exact class/method/field names, and process name — from known framework APIs if the request is simple, otherwise from your reverse-engineering MCP (see Scope).
2. **Scaffold**: Call `app_patch(operation="create", name="<slug>", targets=["com.example.app"])` (use `{"package_name": "...", "include_sub_processes": true}` when sub-processes are involved). Record `src_dir` and `events_dir` from the reply. Suites start `enabled=true`.
3. **Write Java**: Use `execute_python` to create or update `.java` files under `src_dir` (Python avoids shell quoting/escaping corruption).
4. **Build**: Call `app_patch(operation="build", name="<slug>")`. Fix any `src/...:line:col` diagnostics and rebuild until `build` succeeds. A successful build automatically clears any prior crash-loop trip for that suite.
5. **Cold-start target** (load `phone-use` first): force-stop, then relaunch the app on a virtual display so `Application.attachBaseContext` pulls the new DEX without hijacking the user's main screen:
   - `shell(identity="shizuku", command="am force-stop com.example.app")` — the default `user` identity is Zafiro's own UID and cannot stop other apps; use `identity="root"` when Shizuku is unavailable. Identity is fixed per session, so set it on the creating call.
   - Open or reuse a virtual display via `screens`, then `open(kind="global", screen="vd-*", package_name="com.example.app")`. Fall back to the main screen (`phone`) only when virtual-display creation fails.
6. **Verify events**: Use `execute_python` to read `<events_dir>/com.example.app.jsonl` and filter to the latest `pid`. To reset noisy logs before a clean run, unlink that file (and its `.jsonl.1` if present) first.
   - **Triggering**: Exercise the target feature on the virtual display yourself when it is a short, deterministic flow. When verification needs the user's account or data, a long or fragile flow, or anything you cannot reproduce, hand it back: tell the user exactly what to tap/do in the app, then only read events — do not burn turns fighting the UI.
   - **Done criterion**: Latest `pid` shows `BOOT`, every expected `HOOK_OK`, zero `HOOK_ERR`/`RUNTIME_ERR`, and the expected `LOG`/`EMIT` after the feature runs (by you or the user).
7. **Finalize**: Once verified, call `app_patch(operation="set_stage", name="<slug>", stage="installed")`. Note that `stage` (`draft` vs `installed`) is an organizational label only; runtime loading depends solely on `enabled`.

## File Planting (DEX Delivery)

- `build` / `set_enabled(true)` / `move` may also plant the built DEX locally via root; only claim it survives without Zafiro alive when the receipt says `file_plant=planted` (per package in the detail when `partial`), otherwise expect CP fallback only.
- `delete` / `set_enabled(false)` remove the planted copy; `cleanup_failed` means it may remain — tell the user, don't claim removal. System-uid targets (uid < 10000) never load.

```text
dynamic_hooks/
├── hooks/
│   └── <suite-name>/               # slug: [a-zA-Z0-9][a-zA-Z0-9_-]{0,63}
│       ├── hook.json               # manifest (name, description, targets, stage, enabled); manage via app_patch
│       ├── src/                    # Java source tree (package paths); read/write via execute_python
│       └── build/                  # compiler-managed (read-only)
│           ├── classes.dex         # compiled single DEX loaded at target cold start
│           └── build_state.json    # SHA-256 sourceHash, toolchainFingerprint, entryClass, dexSizeBytes
├── events/
│   └── <packageName>.jsonl         # append-only runtime events (rotates to .jsonl.1 at 2 MB)
└── crash_loop.json                 # engine-managed trip ledger keyed by <suite>::<pkg>::<process>
```

Each line in `events/<packageName>.jsonl` is a JSON object:

| Field | Meaning |
| --- | --- |
| `bundleId` | Suite name |
| `packageName` / `processName` / `pid` | Target identity; filter by latest `pid` to isolate the current run |
| `generation` / `timestampMs` | Per-process load counter and epoch ms |
| `type` | `BOOT` (onLoad finished; `payloadJson` has `{"versionCode":...}`), `HOOK_OK`, `HOOK_ERR` (includes candidate signatures), `RUNTIME_ERR` (caught exception stack), `LOG`, `EMIT` |
| `tag` / `message` / `payloadJson` | Structured label, human message, and JSON string payload |

## Java Contract

Compiled code targets `com.niki914.xposed.api.dynamic.*` only — never import `de.robv.*`. Exactly **one** `public` concrete class with a public no-arg constructor must implement `DynamicHook`.

```java
package com.niki914.xposed.api.dynamic;

public interface DynamicHook {
    void onLoad(DynamicHookApi api);
}

public interface DynamicHookApi {
    // Every registration returns a Runnable: run() it to unregister that hook.
    // paramTypes elements: Class objects (int.class, String.class, api.findClass("com.example.app.Foo"))
    // or type strings ("com.example.app.Foo", "int", "[B", "java.lang.String[]").
    // Prefer string names for target-app classes so typos report back verbatim.
    Runnable hookMethod(String className, String methodName, Object[] paramTypes, HookCallback callback);
    Runnable hookAllMethods(String className, String methodName, HookCallback callback);
    Runnable hookConstructor(String className, Object[] paramTypes, HookCallback callback);
    Runnable hookBefore(String className, String methodName, Object[] paramTypes, HookAction action);
    Runnable hookAfter(String className, String methodName, Object[] paramTypes, HookAction action);

    Class<?> findClass(String className);
    Object callMethod(Object target, String methodName, Object... args);
    Object callStaticMethod(String className, String methodName, Object... args);
    Object newInstance(String className, Object... args);
    // getField/setField: any visibility, inherited fields included.
    Object getField(Object target, String fieldName);
    void setField(Object target, String fieldName, Object value);
    Object getStaticField(String className, String fieldName);
    void setStaticField(String className, String fieldName, Object value);
    Object getPath(Object target, String fieldPath); // dot-separated ("a.b.c"), null-safe

    Context appContext(); // null before Application.onCreate; read inside hook callbacks
    String packageName();
    String processName();
    ClassLoader classLoader();

    void log(String message);
    void emit(String tag, String json);
    String dump(Object obj, int maxDepth);
}

public interface HookCallback {
    default void before(HookContext ctx) {}
    default void after(HookContext ctx) {}
}

@FunctionalInterface
public interface HookAction { void run(HookContext ctx); }

public interface HookContext {
    Object thisObject();
    Object[] args();              // live array; mutating elements changes arguments
    Object result();
    void setResult(Object value); // in before(), skips original method
    Throwable throwable();
    void setThrowable(Throwable throwable);
}
```

## Minimal Multi-File Demo

`src/com/example/patch/MainHook.java`:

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
                if ("demo_flag".equals(key)) {
                    long vc = VersionHelper.versionCode(api);
                    ctx.setResult(Boolean.TRUE);
                    api.emit("gate_override", "{\"key\":\"" + key + "\",\"vc\":" + vc + "}");
                }
            }
        );

        api.hookAfter(
            "com.example.app.ProfileViewModel",
            "bind",
            new Object[] { "com.example.app.model.User" },
            ctx -> {
                Object name = api.getPath(ctx.args()[0], "profile.displayName");
                api.log("bound user=" + name);
            }
        );
    }
}
```

`src/com/example/patch/VersionHelper.java`:

```java
package com.example.patch;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import com.niki914.xposed.api.dynamic.DynamicHookApi;

final class VersionHelper {
    static long versionCode(DynamicHookApi api) {
        Context ctx = api.appContext();
        if (ctx == null) return -1L;
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(api.packageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? info.getLongVersionCode()
                : info.versionCode;
        } catch (Throwable t) {
            return -1L;
        }
    }
}
```

## Limits & Troubleshooting

- **Compiler classpath (`stubs.jar`)**: Java 8 (`-8`, lambdas supported), `minSdk 26`. Compile-time imports are restricted to `java.*`, `javax.crypto/net/security.*`, `android.annotation/app/content/database/graphics/net/os/text/util/view/widget.*`, `org.json.*`, and `com.niki914.xposed.api.dynamic.*`. Reference target-app classes via string names and `api` reflection helpers.
- **Size & IPC bounds**: Total source size caps at **512 KB** UTF-8, output must fit in a **single DEX** (no `classes2.dex`). Planted suites are read from the target's local files (no Binder transfer); the CP fallback bundle for one package+process is soft-capped at **512 KB** total DEX (a single suite is never excluded by the cap) and may exclude suites beyond the cap. Keep patches compact and avoid embedding large blobs or lookup tables in Java.
- **Runtime guardrails**: `log`/`emit` and `RUNTIME_ERR` are each rate-limited to **60/s**; `message`/`payloadJson` truncate at **8,192 chars**; `dump()` caps at depth **5**, **4,096 chars**, **16** collection items, and **24** fields/object.
- **Timing**: `onLoad()` runs synchronously right after `Application.attachBaseContext` (before `onCreate`). Keep `onLoad()` fast (hook registration only) and read `api.appContext()` inside callbacks.
- **Signature mismatches**: `HOOK_ERR` events automatically list candidate method/constructor signatures on the target class — read them directly instead of guessing.
- **Version branching**: The engine does not gate suites by `versionCode`; handle version differences inside Java via `PackageInfo.getLongVersionCode()`.
- **Crash-loop protection**: Two consecutive dispatches within 60s without a `BOOT` event trip the suite for that `suite::pkg::process`. Rebuilding clears the trip automatically, or call `app_patch(operation="reset_trip", name=...)`.
- **No events after cold start**: Check in order:
  1. Target package is enabled in LSPosed Manager scope.
  2. `app_patch(operation="list")` shows `enabled=true`, `has_build=true`, `dirty=false`, `tripped=false`.
  3. Target code runs in a sub-process — enable `include_sub_processes: true` on the target.
  4. Check the fallback logcat channel via a privileged shell (`shell(identity="shizuku"|"root", command="logcat -d -s niki914_zafiro_LogcatHookEvent")`); the default `user` identity only sees Zafiro's own logs.
