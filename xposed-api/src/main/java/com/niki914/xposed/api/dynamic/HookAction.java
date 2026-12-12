package com.niki914.xposed.api.dynamic;

/**
 * Single-phase hook action, usable as a lambda. HookCallback remains the
 * choice when both before and after phases are needed in one registration.
 */
@FunctionalInterface
public interface HookAction {
    void run(HookContext ctx);
}
