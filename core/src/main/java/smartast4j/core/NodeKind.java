package smartast4j.core;

/** Kind of a declaration node in the semantic graph. */
public enum NodeKind {
    CLASS("class", true),
    INTERFACE("interface", true),
    ENUM("enum", true),
    RECORD("record", true),
    ANNOTATION("annotation", true),
    METHOD("method", false),
    CONSTRUCTOR("constructor", false),
    FIELD("field", false),
    ENUM_CONSTANT("enum constant", false);

    private final String label;
    private final boolean type;

    NodeKind(String label, boolean type) {
        this.label = label;
        this.type = type;
    }

    /** Human-readable and report-schema kind label (e.g. {@code "class"}, {@code "enum constant"}). */
    public String label() {
        return label;
    }

    public boolean isType() {
        return type;
    }
}
