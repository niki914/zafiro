package java.lang.invoke;

public final class LambdaMetafactory {
    public static CallSite metafactory(
            MethodHandles.Lookup caller,
            String invokedName,
            MethodType invokedType,
            MethodType samMethodType,
            MethodHandle implMethod,
            MethodType instantiatedMethodType) throws Throwable {
        throw new UnsupportedOperationException("compile-time stub");
    }

    public static CallSite altMetafactory(
            MethodHandles.Lookup caller,
            String invokedName,
            MethodType invokedType,
            MethodType samMethodType,
            MethodHandle implMethod,
            MethodType instantiatedMethodType,
            Object... args) throws Throwable {
        throw new UnsupportedOperationException("compile-time stub");
    }
}
