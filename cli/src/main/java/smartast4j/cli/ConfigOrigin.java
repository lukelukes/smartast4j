package smartast4j.cli;

/** Source layer where an effective configuration setting originated, ordered from highest to lowest precedence. */
public enum ConfigOrigin {
    FLAG("flag"),
    ENV("env"),
    PROJECT("project"),
    USER("user"),
    SYSTEM("system"),
    DEFAULT("default");

    private final String label;

    ConfigOrigin(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    @Override
    public String toString() {
        return label;
    }
}
