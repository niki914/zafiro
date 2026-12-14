---
name: app-patch
description: Develop, build, debug, or maintain dynamic Java app patches with app_patch. Load when writing or editing Xposed/LSPosed hook suites, compiling Java sources to DEX, verifying runtime hook events, or troubleshooting a patch that fails to load or fire.
---

# App Patch

Zafiro compiles multi-file Java 8 sources on-device and loads them into target apps on cold start.

## Scope & Prerequisites

- **No built-in reverse engineering**: Skip analysis for simple requests using known framework APIs (Toast/dialog, Activity lifecycle) and scaffold directly. For target business logic (exact class/method/field names, sub-processes), use any reverse-engineering/decompiler MCP in your tool list; if none, tell the user to install REA (https://github.com/morluto/rea) or use MT管理器's built-in "APK MCP" or whatever the user suggests. Never guess target names.
- **New patch: ask the user first (don't verify it yourself)** — what loads Xposed modules here (LSPosed, LSPatch/NPatch, else) unless already in memory (save new answers to memory), and always ask whether the target app is ticked in scope (or is the patched build), even when the framework is known. Editing an existing patch asks neither.
- **Screen work**: When a step needs the target app on screen, load `phone-use` first and use a virtual display; fall back to the main screen only when virtual-display creation fails.

## Workflow

1. **Recon**: Confirm target package, exact class/method/field names, and process name (see Scope).
2. **Scaffold & write**: Create the suite with `app_patch`, then write/edit Java files under the returned `src_dir` using `write`/`edit`/`python`.
3. **Build**: Run `app_patch(operation="build", ...)` and fix diagnostics until it succeeds.
4. **Cold-start target** (`phone-use`): Force-stop with `shell(identity="shizuku", command="am force-stop <pkg>")` — `user` identity cannot stop other apps; use `root` if Shizuku is unavailable, and set `identity` on the creating call (fixed per session). Then launch on a virtual display via `screens` + `open` (fall back to `phone` only if virtual-display creation fails).
5. **Verify events**: Read `<events_dir>/<pkg>.jsonl` with `execute_python` and filter to the latest `pid` (unlink it and `.jsonl.1` first for a clean run).
   - **Triggering**: Exercise short, deterministic flows on the virtual display yourself. For flows needing the user's account/data or fragile UI navigation, tell the user what to do and only read events afterward.
   - **Done criterion**: Latest `pid` shows `BOOT`, every expected `HOOK_OK`, zero `RUNTIME_ERR`, zero unresolved `HOOK_ERR` (a `deferred=true` `HOOK_ERR` superseded by a matching `deferred-hooked` `HOOK_OK` is normal), and the expected `LOG`/`EMIT` after triggering.
6. **Finalize**: Mark the suite `stage="installed"` via `app_patch`.

## Layout & Delivery Rules

```text
dynamic_hooks/
├── hooks/<suite-name>/
│   ├── hook.json               # managed via app_patch
│   ├── src/                    # Java source tree (package paths); edit here
│   └── build/                  # compiler-managed (read-only)
└── events/<packageName>.jsonl  # runtime events (filter by latest pid)
```

- Only claim a patch survives without Zafiro alive when the receipt reports `file_plant=planted` (per package when `partial`).
- If `delete` or `set_enabled(false)` reports `cleanup_failed`, tell the user the local copy may remain. System-uid targets (`uid < 10000`) never load.

## Java Contract

Multi-file Java 8 (`minSdk 26`). Compile-time imports are restricted to `java.*`, `javax.crypto/net/security.*`, `android.annotation/app/content/database/graphics/net/os/text/util/view/widget.*`, `org.json.*`, and `com.niki914.xposed.api.dynamic.*` (never `de.robv.*`). Exactly **one** `public` concrete class with a public no-arg constructor must implement `DynamicHook`.

```java
package com.niki914.xposed.api.dynamic;

public interface DynamicHook {
    void onLoad(DynamicHookApi api);
}

public interface DynamicHookApi {
    // Every hook* returns a Runnable that unregisters it.
    // paramTypes: Class<?> or type strings ("com.foo.Bar", "int", "[B", "java.lang.String[]"); prefer strings for target classes.
    Runnable hookMethod(String className, String methodName, Object[] paramTypes, HookCallback callback);
    Runnable hookAllMethods(String className, String methodName, HookCallback callback);
    Runnable hookConstructor(String className, Object[] paramTypes, HookCallback callback);
    Runnable hookAllConstructors(String className, HookCallback callback);
    Runnable hookMember(Member member, HookCallback callback);
    Runnable hookBefore(String className, String methodName, Object[] paramTypes, HookAction action);
    Runnable hookAfter(String className, String methodName, Object[] paramTypes, HookAction action);

    Class<?> findClass(String className);
    Object callMethod(Object target, String methodName, Object... args);
    Object callStaticMethod(String className, String methodName, Object... args);
    Object newInstance(String className, Object... args);
    Object getField(Object target, String fieldName);
    void setField(Object target, String fieldName, Object value);
    Object getStaticField(String className, String fieldName);
    void setStaticField(String className, String fieldName, Object value);
    Object getPath(Object target, String fieldPath);

    Context appContext(); // null before Application.onCreate; read inside callbacks
    String packageName();
    String processName();
    ClassLoader classLoader();
    DynamicHookApi withClassLoader(ClassLoader classLoader); // strict view: no fallback or deferred retry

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
    Member method();
    Object thisObject();
    Object[] args();              // live array
    Object result();
    void setResult(Object value); // in before(), skips original
    Throwable throwable();
    void setThrowable(Throwable throwable);
}
```

## Minimal Example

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
                    ctx.setResult(Boolean.TRUE);
                    api.emit("gate_override", "{\"key\":\"" + key + "\"}");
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

## Runtime Notes & Troubleshooting

- **Timing**: `onLoad()` runs synchronously right after `Application.attachBaseContext` — keep it to hook registration only.
- **Late-loaded DEX & custom loaders**: String-based hooks auto-retry on future `BaseDexClassLoader`s (emitting `HOOK_ERR` with `deferred=true` up front, then `HOOK_OK` with `deferred-hooked` once loaded). For custom non-`BaseDexClassLoader` loaders, use `api.withClassLoader(loader)`.
- **Signature / class mismatches**: `HOOK_ERR` lists candidate signatures or the ClassLoader chain — read it instead of guessing.
- **No events after cold start**: Check in order:
  1. Target package is enabled in LSPosed Manager scope.
  2. `app_patch(operation="list")` shows `enabled=true`, `has_build=true`, `dirty=false`, `tripped=false`.
  3. Target code runs in a sub-process (`include_sub_processes: true`).
  4. Check fallback logcat via privileged shell (`shell(identity="shizuku"|"root", command="logcat -d -s niki914_zafiro_LogcatHookEvent")`); `user` identity only sees Zafiro's own logs.
