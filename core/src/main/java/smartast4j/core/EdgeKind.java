package smartast4j.core;

import java.util.HashMap;
import java.util.Map;

/** Kind of directed relation between two symbols in the semantic graph. */
public enum EdgeKind {
    /** Class extends superclass, or interface extends superinterface. */
    EXTENDS("extends"),
    /** Class, enum, or record implements an interface. */
    IMPLEMENTS("implements"),
    /** Method overrides a supertype method (declared or external). */
    OVERRIDES("overrides"),
    /** Declaration carries an annotation, or annotation type carries a meta-annotation. */
    ANNOTATED_WITH("annotated_with"),
    /** Invocation of a method or explicit constructor ({@code super()}/{@code this()}), or method reference. */
    CALLS("calls"),
    /** Object creation ({@code new Foo()}) or constructor reference ({@code Foo::new}). */
    INSTANTIATES("instantiates"),
    /** Read of a field or enum constant. */
    READS("reads"),
    /** Assignment, compound assignment, or increment/decrement of a field (not a read). */
    WRITES("writes"),
    /** Type reference, class literal, annotation attribute, or other reference not covered by a more specific kind. */
    REFERENCES("references");

    private static final Map<String, EdgeKind> BY_LABEL = new HashMap<>();

    static {
        for (EdgeKind kind : values()) {
            BY_LABEL.put(kind.label, kind);
        }
    }

    private final String label;

    EdgeKind(String label) {
        this.label = label;
    }

    /** Stable lowercase snake_case wire label (e.g. {@code "annotated_with"}, {@code "calls"}). */
    public String label() {
        return label;
    }

    public static EdgeKind fromLabel(String label) {
        EdgeKind kind = BY_LABEL.get(label);
        if (kind == null) {
            throw new IllegalArgumentException("Unknown EdgeKind: '" + label + "'");
        }
        return kind;
    }
}
