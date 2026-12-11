# Dynamically loaded dex code references these types and is resolved
# against the module classloader at runtime, so names must survive
# obfuscation in consuming apps.
-keep interface com.niki914.xposed.api.dynamic.** { *; }
-keep class com.niki914.xposed.api.dynamic.** { *; }
# Implementations live in the module (xposed-runtime) but their only callers
# are dynamically loaded dex bundles, so R8 cannot see the calls: keep members
# of every in-module implementation of the dynamic contract.
-keepclassmembers class * implements com.niki914.xposed.api.dynamic.** { *; }
