package com.niki914.xposed.api.dynamic;

import java.lang.reflect.Member;

/**
 * Invocation context handed to HookCallback methods.
 * args() returns the live argument array: mutating an element changes
 * the actual argument. In before(), calling setResult() skips the
 * original invocation and uses the value as its return value.
 */
public interface HookContext {
    /** The hooked Method or Constructor being invoked. */
    Member method();

    Object thisObject();

    Object[] args();

    Object result();

    void setResult(Object value);

    Throwable throwable();

    void setThrowable(Throwable throwable);
}
