package smartast4j.core;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * A declaration (or referenced external symbol) in the semantic graph.
 *
 * @param id               stable javadoc-style id: {@code pkg.Type}, {@code pkg.Type#m(java.lang.String)},
 *                         {@code pkg.Type#field}
 * @param binaryName       JVM binary name for types (e.g. {@code pkg.Outer$Inner}), or {@code null} for members
 * @param kind             declaration kind
 * @param name             short display name (e.g. {@code GreetingService.greet(String)})
 * @param simpleName       simple identifier (owner's simple name for constructors)
 * @param ownerId          enclosing type's {@link #id}, or {@code null} for top-level types
 * @param modifiers        lowercase Java modifiers ({@code public}, {@code private}, {@code static}, ...)
 * @param returnType       return type name for methods (e.g. {@code void}, {@code boolean}, {@code java.lang.String}),
 *                         or {@code null}
 * @param paramTypes       erased qualified parameter type names for methods and constructors
 * @param recordComponents record component simple names for {@link NodeKind#RECORD} types
 * @param file             source file path, or {@code null} when unavailable / external
 * @param position         character offset of the declaration's name in {@link #file}
 * @param line             1-based line number of the declaration's name
 * @param column           1-based column number of the declaration's name
 * @param sourceSet        source set name (e.g. {@code "main"}, {@code "test"}), or {@code null} if external
 * @param external         {@code true} for symbols referenced from libraries / outside the indexed compilation
 * @param explicit         {@code true} when explicitly written in source (not implicit ctor / synthetic record member)
 * @param suppressed       {@code true} when annotated with {@code @SuppressWarnings("unused"|"all"|"UnusedDeclaration")}
 * @param generated        {@code true} when marked with a {@code *Generated} annotation or located in a generated dir
 */
public record Node(
        String id,
        String binaryName,
        NodeKind kind,
        String name,
        String simpleName,
        String ownerId,
        Set<String> modifiers,
        String returnType,
        List<String> paramTypes,
        List<String> recordComponents,
        Path file,
        long position,
        int line,
        int column,
        String sourceSet,
        boolean external,
        boolean explicit,
        boolean suppressed,
        boolean generated) {

    public Node {
        modifiers = modifiers == null ? Set.of() : Set.copyOf(modifiers);
        paramTypes = paramTypes == null ? List.of() : List.copyOf(paramTypes);
        recordComponents = recordComponents == null ? List.of() : List.copyOf(recordComponents);
    }

    /** True if this node is a declared production ({@code main}) symbol. */
    public boolean isMain() {
        return !external && "main".equals(sourceSet);
    }
}
