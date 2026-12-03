package smartast4j.core;

import java.util.HashMap;
import java.util.Map;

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

    private static final Map<String, NodeKind> BY_LABEL = new HashMap<>();

    static {
        for (NodeKind kind : values()) {
            BY_LABEL.put(kind.label, kind);
        }
    }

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

    public static NodeKind fromLabel(String label) {
        NodeKind kind = BY_LABEL.get(label);
        if (kind == null) {
            throw new IllegalArgumentException("Unknown NodeKind: '" + label + "'");
        }
        return kind;
    }
}
