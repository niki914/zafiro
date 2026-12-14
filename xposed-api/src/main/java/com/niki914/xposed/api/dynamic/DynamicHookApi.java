package com.niki914.xposed.api.dynamic;

import android.content.Context;
import java.lang.reflect.Member;

/**
 * Operations available to a dynamically compiled hook in the target process.
 * None of these methods declare checked exceptions: failures are reported
 * through the hook event channel instead of escaping into the target app.
 * Every hook registration returns a Runnable that unregisters it when run.
 */
public interface DynamicHookApi {

    /**
     * Hook one method signature. Each paramTypes element is either a Class
     * object (int.class, String.class, api.findClass("com.foo.a")) or a type
     * name string ("com.foo.a", "int", "[B"). Prefer the string form for
     * target-app classes: a misspelled name is reported back verbatim.
     */
    Runnable hookMethod(String className, String methodName, Object[] paramTypes, HookCallback callback);

    /** Hook every overload of the named method on the class. */
    Runnable hookAllMethods(String className, String methodName, HookCallback callback);

    /** Hook one constructor signature; paramTypes elements as in hookMethod. */
    Runnable hookConstructor(String className, Object[] paramTypes, HookCallback callback);

    /** Hook every constructor of the named class. */
    Runnable hookAllConstructors(String className, HookCallback callback);

    /** Hook a reflectively obtained Method or Constructor directly. */
    Runnable hookMember(Member member, HookCallback callback);

    /** Single-phase convenience over hookMethod: run before the original. */
    default Runnable hookBefore(String className, String methodName, Object[] paramTypes, HookAction action) {
        return hookMethod(className, methodName, paramTypes, new HookCallback() {
            @Override
            public void before(HookContext ctx) {
                action.run(ctx);
            }
        });
    }

    /** Single-phase convenience over hookMethod: run after the original. */
    default Runnable hookAfter(String className, String methodName, Object[] paramTypes, HookAction action) {
        return hookMethod(className, methodName, paramTypes, new HookCallback() {
            @Override
            public void after(HookContext ctx) {
                action.run(ctx);
            }
        });
    }

    /** Find a class by fully qualified name on the target classloader, or null if absent. */
    Class<?> findClass(String className);

    /** Invoke a method reflectively; return value or null for void methods. */
    Object callMethod(Object target, String methodName, Object... args);

    /** Invoke a static method on a named class (target classloader). */
    Object callStaticMethod(String className, String methodName, Object... args);

    /** Construct an instance of a named class reflectively. */
    Object newInstance(String className, Object... args);

    /** Read a declared field (any visibility, inherited fields included). */
    Object getField(Object target, String fieldName);

    /** Write a declared field (any visibility, inherited fields included). */
    void setField(Object target, String fieldName, Object value);

    /** Read a static field on a named class (any visibility). */
    Object getStaticField(String className, String fieldName);

    /** Write a static field on a named class (any visibility). */
    void setStaticField(String className, String fieldName, Object value);

    /**
     * Follow a dot-separated field path ("a.b.c") from target through nested
     * fields. Returns null as soon as any intermediate value is null.
     */
    default Object getPath(Object target, String fieldPath) {
        if (target == null || fieldPath == null) {
            return null;
        }
        Object current = target;
        for (String part : fieldPath.split("\\.")) {
            if (current == null) {
                return null;
            }
            current = getField(current, part);
        }
        return current;
    }

    /**
     * Target app's Application context, or null before Application.onCreate.
     * Usable from hook callbacks; do not rely on it during onLoad registration.
     */
    Context appContext();

    String packageName();

    String processName();

    ClassLoader classLoader();

    /**
     * Return a lightweight view bound to a specific ClassLoader, sharing rate
     * limiters and event transport. Returns this unchanged when classLoader is null.
     */
    DynamicHookApi withClassLoader(ClassLoader classLoader);

    /** Plain debug line to the hook owner. Keep it short; it crosses a process boundary. */
    void log(String message);

    /** Structured event: a short tag plus a JSON payload string. */
    void emit(String tag, String json);

    /** Bounded reflective rendering of an object graph for debug output. */
    String dump(Object obj, int maxDepth);
}
