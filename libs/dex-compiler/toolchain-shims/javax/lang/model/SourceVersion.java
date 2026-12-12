package javax.lang.model;

public enum SourceVersion {
    RELEASE_0("0"),
    RELEASE_1("1"),
    RELEASE_2("2"),
    RELEASE_3("3"),
    RELEASE_4("4"),
    RELEASE_5("5"),
    RELEASE_6("6"),
    RELEASE_7("7"),
    RELEASE_8("8");

    private final String name;

    SourceVersion(String name) {
        this.name = name;
    }

    @Override
    public String toString() {
        return name;
    }

    public static SourceVersion latest() {
        return RELEASE_8;
    }

    public static SourceVersion latestSupported() {
        return RELEASE_8;
    }
}
