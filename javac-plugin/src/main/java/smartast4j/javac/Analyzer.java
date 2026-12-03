package smartast4j.javac;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import smartast4j.core.Edge;
import smartast4j.core.EdgeKind;
import smartast4j.core.Graph;
import smartast4j.core.Node;
import smartast4j.core.NodeKind;
import smartast4j.linter.DeadCodeAnalyzer;
import smartast4j.linter.Reports;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Extracts a {@link Graph} from one javac compilation, delegates dead-code analysis to {@link DeadCodeAnalyzer}, and
 * emits compiler warnings and reports.
 */
final class Analyzer implements TaskListener {
    static final String TAG = "[smartast4j] ";

    private final Trees trees;
    private final Elements elements;
    private final Types types;
    private final Config config;

    private final Set<Element> declared = new LinkedHashSet<>();
    private final Map<Element, Set<Element>> edges = new HashMap<>();
    private final Set<Element> written = new HashSet<>();
    /** Main declarations referenced from test code, with the names of the test source sets referencing them. */
    private final Map<Element, Set<String>> testReferences = new HashMap<>();

    private final Set<Tree> scannedClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<String> enteredTypes = new HashSet<>();
    private final Set<String> analyzedTypes = new HashSet<>();
    private final Map<CompilationUnitTree, CharSequence> sources = new IdentityHashMap<>();
    private boolean finished;
    /** Set when an expression failed to attribute; javac still runs flow on such classes. */
    private boolean sawErrors;

    Analyzer(JavacTask task, Config config) {
        this.trees = Trees.instance(task);
        this.elements = task.getElements();
        this.types = task.getTypes();
        this.config = config;
    }

    @Override
    public void finished(TaskEvent e) {
        switch (e.getKind()) {
            case ENTER -> {
                for (Tree decl : e.getCompilationUnit().getTypeDecls()) {
                    if (decl instanceof ClassTree) {
                        Element el = trees.getElement(new TreePath(new TreePath(e.getCompilationUnit()), decl));
                        if (el instanceof TypeElement te)
                            enteredTypes.add(te.getQualifiedName().toString());
                    }
                }
            }
            case ANALYZE -> {
                TypeElement te = e.getTypeElement();
                if (te == null) return;
                analyzedTypes.add(te.getQualifiedName().toString());
                TreePath path = trees.getPath(te);
                if (path != null) {
                    new Collector(config.testSourceSetOf(fileOf(path.getCompilationUnit()))).scan(path, null);
                }
            }
            case COMPILATION -> {
                if (finished) return;
                finished = true;
                // A class that was entered but never analyzed means attribution failed; results would be garbage.
                if (sawErrors || !analyzedTypes.containsAll(enteredTypes)) return;
                Map<String, TreePath> nodePaths = new HashMap<>();
                Graph graph = buildGraph(nodePaths);
                report(DeadCodeAnalyzer.analyze(graph, config.lint), nodePaths);
            }
            default -> {}
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Collection

    private final class Collector extends TreePathScanner<Void, Void> {
        /** The declaration that references found right now are attributed to. */
        private Element origin;
        /** Depth inside local/anonymous classes, whose members are folded into {@link #origin}. */
        private int localDepth;
        /** Non-null while scanning test code: references are only recorded, nothing is declared. */
        private final String testSourceSet;

        Collector(String testSourceSet) {
            this.testSourceSet = testSourceSet;
        }

        @Override
        public Void visitClass(ClassTree tree, Void unused) {
            if (!scannedClasses.add(tree)) return null;
            if (testSourceSet != null) return super.visitClass(tree, unused);
            Element el = trees.getElement(getCurrentPath());
            if (!(el instanceof TypeElement te)) return super.visitClass(tree, unused);
            NestingKind nesting = te.getNestingKind();
            if (localDepth > 0 || nesting == NestingKind.LOCAL || nesting == NestingKind.ANONYMOUS) {
                localDepth++;
                try {
                    return super.visitClass(tree, unused);
                } finally {
                    localDepth--;
                }
            }
            declared.add(te);
            return withOrigin(te, () -> super.visitClass(tree, unused));
        }

        @Override
        public Void visitMethod(MethodTree tree, Void unused) {
            Element el = localDepth == 0 && testSourceSet == null ? trees.getElement(getCurrentPath()) : null;
            if (el == null) return super.visitMethod(tree, unused);
            declared.add(el);
            return withOrigin(el, () -> super.visitMethod(tree, unused));
        }

        @Override
        public Void visitVariable(VariableTree tree, Void unused) {
            Element el = localDepth == 0 && testSourceSet == null ? trees.getElement(getCurrentPath()) : null;
            if (el == null
                    || !(el.getKind() == ElementKind.FIELD || el.getKind() == ElementKind.ENUM_CONSTANT)
                    || !el.getEnclosingElement().equals(origin)) {
                return super.visitVariable(tree, unused);
            }
            declared.add(el);
            return withOrigin(el, () -> super.visitVariable(tree, unused));
        }

        @Override
        public Void visitIdentifier(IdentifierTree tree, Void unused) {
            reference(getCurrentPath());
            return super.visitIdentifier(tree, unused);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
            reference(getCurrentPath());
            return super.visitMemberSelect(tree, unused);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree tree, Void unused) {
            reference(getCurrentPath());
            return super.visitMemberReference(tree, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree tree, Void unused) {
            reference(getCurrentPath()); // the constructor
            return super.visitNewClass(tree, unused);
        }

        @Override
        public Void visitAssignment(AssignmentTree tree, Void unused) {
            if (getCurrentPath().getParentPath().getLeaf() instanceof AnnotationTree) {
                return super.visitAssignment(tree, unused); // @Foo(name = X): `name` is a use of Foo.name()
            }
            write(tree.getVariable());
            scan(tree.getExpression(), unused);
            return null;
        }

        @Override
        public Void visitCompoundAssignment(CompoundAssignmentTree tree, Void unused) {
            write(tree.getVariable());
            scan(tree.getExpression(), unused);
            return null;
        }

        @Override
        public Void visitUnary(UnaryTree tree, Void unused) {
            switch (tree.getKind()) {
                case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> {
                    write(tree.getExpression());
                    return null;
                }
                default -> {
                    return super.visitUnary(tree, unused);
                }
            }
        }

        private void write(ExpressionTree target) {
            ExpressionTree lhs = target;
            while (lhs instanceof ParenthesizedTree p) lhs = p.getExpression();
            Element el = trees.getElement(new TreePath(getCurrentPath(), lhs));
            if (el != null && el.getKind() == ElementKind.FIELD) {
                if (testSourceSet == null) written.add(el);
                if (lhs instanceof MemberSelectTree select) scan(select.getExpression(), null); // the receiver is read
            } else {
                scan(lhs, null);
            }
        }

        private void reference(TreePath path) {
            TypeMirror type = trees.getTypeMirror(path);
            if (type != null && type.getKind() == TypeKind.ERROR) sawErrors = true;
            if (testSourceSet != null) {
                Element target = trees.getElement(path);
                if (target != null && isNodeKind(target)) {
                    testReferences.computeIfAbsent(target, k -> new TreeSet<>()).add(testSourceSet);
                }
                return;
            }
            if (origin == null) return;
            Element target = trees.getElement(path);
            if (target == null || target.equals(origin) || !isNodeKind(target)) return;
            edges.computeIfAbsent(origin, k -> new HashSet<>()).add(target);
        }

        private Void withOrigin(Element el, java.util.function.Supplier<Void> body) {
            Element previous = origin;
            origin = el;
            try {
                return body.get();
            } finally {
                origin = previous;
            }
        }
    }

    private static boolean isNodeKind(Element el) {
        ElementKind k = el.getKind();
        return k.isClass()
                || k.isInterface()
                || k == ElementKind.METHOD
                || k == ElementKind.CONSTRUCTOR
                || k == ElementKind.FIELD
                || k == ElementKind.ENUM_CONSTANT;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Graph extraction

    private Graph buildGraph(Map<String, TreePath> nodePaths) {
        Graph.Builder builder = Graph.builder();
        Set<String> expandedAnnotations = new HashSet<>();

        for (Element el : declared) {
            String id = qualifiedName(el);
            TreePath path = trees.getPath(el);
            if (path != null) nodePaths.put(id, path);
            builder.addNode(toNode(el, id, path));
            addAnnotationEdges(builder, id, el.getAnnotationMirrors(), expandedAnnotations);

            if (el.getKind() == ElementKind.METHOD
                    && !el.getModifiers().contains(Modifier.STATIC)
                    && !el.getModifiers().contains(Modifier.PRIVATE)) {
                TypeElement owner = owner(el);
                if (owner != null) {
                    for (ExecutableElement overridden : overriddenMethods((ExecutableElement) el, owner)) {
                        builder.addEdge(new Edge(id, qualifiedName(overridden), EdgeKind.OVERRIDES, null));
                    }
                }
            }
        }

        edges.forEach((from, targets) -> {
            String fromId = qualifiedName(from);
            for (Element to : targets) {
                builder.addEdge(new Edge(fromId, qualifiedName(to), EdgeKind.REFERENCES, "main"));
            }
        });
        for (Element field : written) {
            builder.addEdge(new Edge(null, qualifiedName(field), EdgeKind.WRITES, "main"));
        }
        testReferences.forEach((target, sourceSets) -> {
            String toId = qualifiedName(target);
            for (String ss : sourceSets) {
                builder.addEdge(new Edge(null, toId, EdgeKind.REFERENCES, ss));
            }
        });

        return builder.build();
    }

    private Node toNode(Element el, String id, TreePath path) {
        Path file = null;
        long pos = 0;
        int line = 0;
        int column = 0;
        if (path != null) {
            CompilationUnitTree cu = path.getCompilationUnit();
            file = fileOf(cu);
            pos = namePosition(cu, path.getLeaf(), nameOf(el));
            line = (int) cu.getLineMap().getLineNumber(pos);
            column = (int) cu.getLineMap().getColumnNumber(pos);
        }

        TypeElement owner = owner(el);
        String ownerId = owner != null ? owner.getQualifiedName().toString() : null;
        String binaryName =
                el instanceof TypeElement te ? elements.getBinaryName(te).toString() : null;
        Set<String> modifiers =
                el.getModifiers().stream().map(Modifier::toString).collect(Collectors.toSet());

        String returnType = null;
        List<String> paramTypes = List.of();
        if (el instanceof ExecutableElement exec) {
            if (el.getKind() == ElementKind.METHOD) {
                TypeMirror rt = exec.getReturnType();
                returnType = rt.getKind() == TypeKind.VOID
                        ? "void"
                        : rt.getKind() == TypeKind.BOOLEAN
                                ? "boolean"
                                : types.erasure(rt).toString();
            }
            List<String> params = new ArrayList<>();
            for (var p : exec.getParameters()) {
                params.add(types.erasure(p.asType()).toString());
            }
            paramTypes = params;
        }

        List<String> recordComponents = List.of();
        if (el instanceof TypeElement te && te.getKind() == ElementKind.RECORD) {
            recordComponents = te.getRecordComponents().stream()
                    .map(RecordComponentElement::getSimpleName)
                    .map(Object::toString)
                    .toList();
        }

        boolean explicit = elements.getOrigin(el) == Elements.Origin.EXPLICIT;
        boolean suppressed = isSuppressed(el);
        boolean generated = isGenerated(el)
                || (file != null && config.generatedDir != null && file.startsWith(config.generatedDir));

        return new Node(
                id,
                binaryName,
                kindOf(el),
                displayName(el),
                nameOf(el),
                ownerId,
                modifiers,
                returnType,
                paramTypes,
                recordComponents,
                file,
                pos,
                line,
                column,
                "main",
                false,
                explicit,
                suppressed,
                generated);
    }

    private void addAnnotationEdges(
            Graph.Builder builder, String sourceId, List<? extends AnnotationMirror> mirrors, Set<String> expanded) {
        for (AnnotationMirror am : mirrors) {
            Element annEl = am.getAnnotationType().asElement();
            if (!(annEl instanceof TypeElement te)) continue;
            String annId = te.getQualifiedName().toString();
            builder.addEdge(new Edge(sourceId, annId, EdgeKind.ANNOTATED_WITH, null));
            expandMetaAnnotations(builder, te, annId, expanded);
        }
    }

    private void expandMetaAnnotations(Graph.Builder builder, TypeElement annType, String annId, Set<String> expanded) {
        if (annId.startsWith("java.lang.annotation.") || !expanded.add(annId)) return;
        for (AnnotationMirror meta : annType.getAnnotationMirrors()) {
            Element metaEl = meta.getAnnotationType().asElement();
            if (!(metaEl instanceof TypeElement metaTe)) continue;
            String metaId = metaTe.getQualifiedName().toString();
            builder.addEdge(new Edge(annId, metaId, EdgeKind.ANNOTATED_WITH, null));
            expandMetaAnnotations(builder, metaTe, metaId, expanded);
        }
    }

    private List<ExecutableElement> overriddenMethods(ExecutableElement method, TypeElement owner) {
        List<ExecutableElement> result = new ArrayList<>();
        Deque<TypeMirror> work = new ArrayDeque<>(types.directSupertypes(owner.asType()));
        Set<Element> seen = new HashSet<>();
        while (!work.isEmpty()) {
            Element st = types.asElement(work.poll());
            if (!(st instanceof TypeElement superType) || !seen.add(superType)) continue;
            for (Element candidate : superType.getEnclosedElements()) {
                if (candidate.getKind() == ElementKind.METHOD
                        && candidate.getSimpleName().equals(method.getSimpleName())
                        && elements.overrides(method, (ExecutableElement) candidate, owner)) {
                    result.add((ExecutableElement) candidate);
                }
            }
            work.addAll(types.directSupertypes(superType.asType()));
        }
        return result;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Reporting

    private void report(List<Reports.Finding> findings, Map<String, TreePath> nodePaths) {
        for (Reports.Finding f : findings) {
            TreePath path = nodePaths.get(f.qualifiedName());
            if (path != null) {
                trees.printMessage(
                        Diagnostic.Kind.WARNING, TAG + f.message(), path.getLeaf(), path.getCompilationUnit());
            }
        }
        Reports.write(config.report, Reports.text(findings));
        Reports.write(config.jsonReport, Reports.json(findings, config.reportBaseDir));
        Reports.write(config.sarifReport, Reports.sarif(findings, config.reportBaseDir));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Helpers

    private static TypeElement owner(Element el) {
        return el.getEnclosingElement() instanceof TypeElement te ? te : null;
    }

    private static Path fileOf(CompilationUnitTree cu) {
        java.net.URI uri = cu.getSourceFile().toUri();
        return "file".equals(uri.getScheme()) ? Path.of(uri).toAbsolutePath().normalize() : Path.of(uri.getPath());
    }

    private static boolean isSuppressed(Element el) {
        SuppressWarnings sw = el.getAnnotation(SuppressWarnings.class);
        if (sw == null) return false;
        for (String key : sw.value()) {
            if (key.equals("unused") || key.equals("all") || key.equals("UnusedDeclaration")) return true;
        }
        return false;
    }

    private static boolean isGenerated(Element el) {
        for (AnnotationMirror am : el.getAnnotationMirrors()) {
            if (am.getAnnotationType().asElement().getSimpleName().contentEquals("Generated")) return true;
        }
        return false;
    }

    private static NodeKind kindOf(Element el) {
        return switch (el.getKind()) {
            case CLASS -> NodeKind.CLASS;
            case INTERFACE -> NodeKind.INTERFACE;
            case ENUM -> NodeKind.ENUM;
            case RECORD -> NodeKind.RECORD;
            case ANNOTATION_TYPE -> NodeKind.ANNOTATION;
            case METHOD -> NodeKind.METHOD;
            case CONSTRUCTOR -> NodeKind.CONSTRUCTOR;
            case ENUM_CONSTANT -> NodeKind.ENUM_CONSTANT;
            default -> NodeKind.FIELD;
        };
    }

    /** Types by qualified name, members as {@code Owner.member(SimpleParamTypes)}. */
    private String displayName(Element el) {
        return switch (el.getKind()) {
            case METHOD -> ownerName(el) + "." + el.getSimpleName() + parameters(el, false);
            case CONSTRUCTOR -> ownerName(el) + parameters(el, false);
            case FIELD, ENUM_CONSTANT -> ownerName(el) + "." + el.getSimpleName();
            default -> ((TypeElement) el).getQualifiedName().toString();
        };
    }

    /** Javadoc-style stable id: {@code pkg.Type}, {@code pkg.Type#member(java.lang.String)}, {@code pkg.Type#field}. */
    private String qualifiedName(Element el) {
        if (el instanceof TypeElement te) return te.getQualifiedName().toString();
        String owner = owner(el).getQualifiedName().toString();
        return switch (el.getKind()) {
            case METHOD -> owner + "#" + el.getSimpleName() + parameters(el, true);
            case CONSTRUCTOR -> owner + "#" + el.getEnclosingElement().getSimpleName() + parameters(el, true);
            default -> owner + "#" + el.getSimpleName();
        };
    }

    private String ownerName(Element member) {
        TypeElement owner = owner(member);
        String qualified = owner.getQualifiedName().toString();
        String pkg = elements.getPackageOf(owner).getQualifiedName().toString();
        return pkg.isEmpty() ? qualified : qualified.substring(pkg.length() + 1);
    }

    private String parameters(Element el, boolean qualified) {
        List<String> names = new ArrayList<>();
        for (var p : ((ExecutableElement) el).getParameters()) {
            names.add(qualified ? types.erasure(p.asType()).toString() : simpleTypeName(p.asType()));
        }
        return "(" + String.join(qualified ? "," : ", ", names) + ")";
    }

    private static String simpleTypeName(TypeMirror type) {
        if (type instanceof ArrayType array) return simpleTypeName(array.getComponentType()) + "[]";
        if (type instanceof DeclaredType declared)
            return declared.asElement().getSimpleName().toString();
        return type.toString();
    }

    private static String nameOf(Element el) {
        return el.getKind() == ElementKind.CONSTRUCTOR
                ? el.getEnclosingElement().getSimpleName().toString()
                : el.getSimpleName().toString();
    }

    /** Offset of the declaration's name, so line numbers point at it rather than at leading annotations. */
    private long namePosition(CompilationUnitTree cu, Tree leaf, String name) {
        SourcePositions positions = trees.getSourcePositions();
        long start = positions.getStartPosition(cu, leaf);
        ModifiersTree modifiers = leaf instanceof ClassTree c
                ? c.getModifiers()
                : leaf instanceof MethodTree m
                        ? m.getModifiers()
                        : leaf instanceof VariableTree v ? v.getModifiers() : null;
        if (modifiers != null) start = Math.max(start, positions.getEndPosition(cu, modifiers));
        if (start < 0) return 0;
        CharSequence src = sources.computeIfAbsent(cu, unit -> {
            try {
                return unit.getSourceFile().getCharContent(true);
            } catch (IOException e) {
                return "";
            }
        });
        Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(src);
        return start < src.length() && m.find((int) start) ? m.start() : start;
    }
}
