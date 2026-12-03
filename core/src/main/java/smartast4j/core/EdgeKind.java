package smartast4j.core;

/** Kind of directed relation between two symbols in the semantic graph. */
public enum EdgeKind {
    /** A usage/reference from one declaration to another (call, read, type reference, instantiation). */
    REFERENCES,
    /** Assignment or increment/decrement of a field (not a read). */
    WRITES,
    /** Method overrides a supertype method (declared or external). */
    OVERRIDES,
    /** Declaration or annotation type carries an annotation type. */
    ANNOTATED_WITH
}
