package smartast4j.javac;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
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
import smartast4j.core.JsonlCodec;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Extracts a rich {@link Graph} from one javac compilation, optionally writes {@code graph.jsonl}, delegates
 * dead-code analysis to {@link DeadCodeAnalyzer}, and emits compiler warnings and reports.
 */
final class Analyzer implements TaskListener {
    static final String TAG = "[smartast4j] ";

    private record DeclInfo(String sourceSet, TreePath path, Path file, long position, int line, int column) {}

    private record RawEdge(
            Element from, Element to, EdgeKind kind, Path file, int line, int column, String sourceSet) {}

    private final Trees trees;
    private final Elements elements;
    private final Types types;
    private final Config config;

    /** Declared elements (main and test) mapped to their source set and pre-desugar declaration location. */
    private final Map<Element, DeclInfo> declared = new LinkedHashMap<>();

    private final List<RawEdge> rawEdges = new ArrayList<>();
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
                    CompilationUnitTree cu = path.getCompilationUnit();
                    String testSet = config.testSourceSetOf(fileOf(cu));
                    String sourceSet = testSet != null ? testSet : "main";
                    new Collector(sourceSet, cu).scan(path, null);
                }
            }
            case COMPILATION -> {
                if (finished) return;
                finished = true;
                // A class that was entered but never analyzed means attribution failed; results would be garbage.
                if (sawErrors || !analyzedTypes.containsAll(enteredTypes)) return;
                Map<String, TreePath> nodePaths = new HashMap<>();
                Graph graph = buildGraph(nodePaths);
                if (config.graphOut != null) {
                    JsonlCodec.write(graph, config.graphOut);
                }
                if (config.lintEnabled) {
                    report(DeadCodeAnalyzer.analyze(graph, config.lint), nodePaths);
                }
            }
            default -> {}
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Collection

    private final class Collector extends TreePathScanner<Void, Void> {
        /** The declaration that edges found right now are attributed to. */
        private Element origin;
        /** Depth inside local/anonymous classes, whose members are folded into {@link #origin}. */
        private int localDepth;
        /** Source set name for this compilation unit ({@code "main"}, {@code "test"}, ...). */
        private final String sourceSet;

        private final CompilationUnitTree cu;
        private final Path file;
        /** Annotation trees directly attached to a declaration (emitted as ANNOTATED_WITH instead of REFERENCES). */
        private final Set<AnnotationTree> declarationAnnotations = Collections.newSetFromMap(new IdentityHashMap<>());
        /** Trees already emitted with a specific edge kind so visitIdentifier/visitMemberSelect won't duplicate them. */
        private final Set<Tree> handled = Collections.newSetFromMap(new IdentityHashMap<>());

        Collector(String sourceSet, CompilationUnitTree cu) {
            this.sourceSet = sourceSet;
            this.cu = cu;
            this.file = fileOf(cu);
        }

        @Override
        public Void visitClass(ClassTree tree, Void unused) {
            if (!scannedClasses.add(tree)) return null;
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
            recordDeclaration(te, getCurrentPath());
            if (tree.getModifiers() != null) {
                declarationAnnotations.addAll(tree.getModifiers().getAnnotations());
            }
            return withOrigin(te, () -> {
                if (tree.getExtendsClause() != null) {
                    recordSupertype(getCurrentPath(), tree.getExtendsClause(), EdgeKind.EXTENDS);
                }
                EdgeKind implKind = te.getKind() == ElementKind.INTERFACE ? EdgeKind.EXTENDS : EdgeKind.IMPLEMENTS;
                for (Tree iface : tree.getImplementsClause()) {
                    recordSupertype(getCurrentPath(), iface, implKind);
                }
                return super.visitClass(tree, unused);
            });
        }

        private void recordSupertype(TreePath parentPath, Tree superTree, EdgeKind kind) {
            TreePath path = new TreePath(parentPath, superTree);
            Tree leaf = superTree;
            while (true) {
                if (leaf instanceof AnnotatedTypeTree at) {
                    leaf = at.getUnderlyingType();
                    path = new TreePath(path, leaf);
                } else if (leaf instanceof ParameterizedTypeTree pt) {
                    leaf = pt.getType();
                    path = new TreePath(path, leaf);
                } else {
                    break;
                }
            }
            checkError(path);
            Element target = trees.getElement(path);
            if (target != null && !target.equals(origin) && isNodeKind(target)) {
                recordEdge(origin, target, kind, leaf);
                handled.add(leaf);
            }
        }

        @Override
        public Void visitMethod(MethodTree tree, Void unused) {
            Element el = localDepth == 0 ? trees.getElement(getCurrentPath()) : null;
            if (el == null) return super.visitMethod(tree, unused);
            recordDeclaration(el, getCurrentPath());
            if (tree.getModifiers() != null) {
                declarationAnnotations.addAll(tree.getModifiers().getAnnotations());
            }
            return withOrigin(el, () -> super.visitMethod(tree, unused));
        }

        @Override
        public Void visitVariable(VariableTree tree, Void unused) {
            Element el = localDepth == 0 ? trees.getElement(getCurrentPath()) : null;
            if (el == null
                    || !(el.getKind() == ElementKind.FIELD || el.getKind() == ElementKind.ENUM_CONSTANT)
                    || !el.getEnclosingElement().equals(origin)) {
                return super.visitVariable(tree, unused);
            }
            recordDeclaration(el, getCurrentPath());
            if (tree.getModifiers() != null) {
                declarationAnnotations.addAll(tree.getModifiers().getAnnotations());
            }
            return withOrigin(el, () -> super.visitVariable(tree, unused));
        }

        @Override
        public Void visitAnnotation(AnnotationTree tree, Void unused) {
            if (origin != null && declarationAnnotations.contains(tree)) {
                Tree annType = tree.getAnnotationType();
                TreePath annPath = new TreePath(getCurrentPath(), annType);
                checkError(annPath);
                Element target = trees.getElement(annPath);
                if (target != null && !target.equals(origin) && isNodeKind(target)) {
                    recordEdge(origin, target, EdgeKind.ANNOTATED_WITH, tree);
                    handled.add(annType);
                }
            }
            return super.visitAnnotation(tree, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree tree, Void unused) {
            ExpressionTree select = tree.getMethodSelect();
            TreePath selectPath = new TreePath(getCurrentPath(), select);
            checkError(selectPath);
            Element target = trees.getElement(selectPath);
            if (origin != null && target != null && isNodeKind(target)) {
                if (!isImplicitObjectSuperCall(tree, target)) {
                    recordEdge(origin, target, EdgeKind.CALLS, select);
                }
                handled.add(select);
            }
            return super.visitMethodInvocation(tree, unused);
        }

        private boolean isImplicitObjectSuperCall(MethodInvocationTree tree, Element target) {
            if (target.getKind() != ElementKind.CONSTRUCTOR) return false;
            TypeElement owner = owner(target);
            if (owner == null || !owner.getQualifiedName().contentEquals("java.lang.Object")) return false;
            return trees.getSourcePositions().getEndPosition(cu, tree) < 0;
        }

        @Override
        public Void visitNewClass(NewClassTree tree, Void unused) {
            TreePath path = getCurrentPath();
            checkError(path);
            Element target = trees.getElement(path);
            if (origin != null
                    && target != null
                    && !target.equals(origin)
                    && target.getKind() == ElementKind.CONSTRUCTOR
                    && isNodeKind(target)) {
                recordEdge(origin, target, EdgeKind.INSTANTIATES, tree);
            }
            return super.visitNewClass(tree, unused);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree tree, Void unused) {
            TreePath path = getCurrentPath();
            checkError(path);
            Element target = trees.getElement(path);
            if (origin != null && target != null && !target.equals(origin) && isNodeKind(target)) {
                EdgeKind kind = switch (target.getKind()) {
                    case CONSTRUCTOR -> EdgeKind.INSTANTIATES;
                    case METHOD -> EdgeKind.CALLS;
                    default -> EdgeKind.REFERENCES;
                };
                recordEdge(origin, target, kind, tree);
            }
            return super.visitMemberReference(tree, unused);
        }

        @Override
        public Void visitIdentifier(IdentifierTree tree, Void unused) {
            if (!handled.contains(tree)) {
                recordReferenceOrRead(getCurrentPath());
            }
            return super.visitIdentifier(tree, unused);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
            if (!handled.contains(tree) && !isArrayLength(tree)) {
                recordReferenceOrRead(getCurrentPath());
            }
            return super.visitMemberSelect(tree, unused);
        }

        private boolean isArrayLength(MemberSelectTree tree) {
            if (!tree.getIdentifier().contentEquals("length")) return false;
            TypeMirror exprType = trees.getTypeMirror(new TreePath(getCurrentPath(), tree.getExpression()));
            return exprType != null && exprType.getKind() == TypeKind.ARRAY;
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
            TreePath lhsPath = new TreePath(getCurrentPath(), lhs);
            checkError(lhsPath);
            Element el = trees.getElement(lhsPath);
            if (el != null && el.getKind() == ElementKind.FIELD && isNodeKind(el)) {
                if (origin != null) {
                    recordEdge(origin, el, EdgeKind.WRITES, lhs);
                }
                handled.add(lhs);
            }
            scan(target, null);
        }

        private void recordReferenceOrRead(TreePath path) {
            checkError(path);
            if (origin == null) return;
            Element target = trees.getElement(path);
            if (target == null || target.equals(origin) || !isNodeKind(target)) return;
            EdgeKind kind = (target.getKind() == ElementKind.FIELD || target.getKind() == ElementKind.ENUM_CONSTANT)
                    ? EdgeKind.READS
                    : EdgeKind.REFERENCES;
            recordEdge(origin, target, kind, path.getLeaf());
        }

        private void checkError(TreePath path) {
            TypeMirror type = trees.getTypeMirror(path);
            if (type != null && type.getKind() == TypeKind.ERROR) sawErrors = true;
        }

        private void recordDeclaration(Element el, TreePath path) {
            if (declared.containsKey(el)) return;
            long pos = namePosition(cu, path.getLeaf(), nameOf(el));
            int line = (int) cu.getLineMap().getLineNumber(pos);
            int col = (int) cu.getLineMap().getColumnNumber(pos);
            declared.put(el, new DeclInfo(sourceSet, path, file, pos, line, col));
        }

        private void recordEdge(Element from, Element to, EdgeKind kind, Tree site) {
            long pos = sitePosition(cu, site);
            int line = 0;
            int col = 0;
            if (pos >= 0) {
                line = (int) cu.getLineMap().getLineNumber(pos);
                col = (int) cu.getLineMap().getColumnNumber(pos);
            }
            rawEdges.add(new RawEdge(from, to, kind, file, line, col, sourceSet));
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
        if (k == ElementKind.FIELD) {
            String name = el.getSimpleName().toString();
            if ("this".equals(name) || "super".equals(name) || "class".equals(name)) return false;
        }
        boolean supported = k.isClass()
                || k.isInterface()
                || k == ElementKind.METHOD
                || k == ElementKind.CONSTRUCTOR
                || k == ElementKind.FIELD
                || k == ElementKind.ENUM_CONSTANT;
        if (!supported) return false;
        if (!(el instanceof TypeElement) && owner(el) == null) return false;
        return !isLocalOrAnonymous(el);
    }

    private static boolean isLocalOrAnonymous(Element el) {
        Element cur = el;
        while (cur != null) {
            if (cur instanceof TypeElement te) {
                NestingKind nk = te.getNestingKind();
                if (nk == NestingKind.LOCAL || nk == NestingKind.ANONYMOUS) return true;
            }
            cur = cur.getEnclosingElement();
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Graph extraction

    private Graph buildGraph(Map<String, TreePath> nodePaths) {
        Graph.Builder builder = Graph.builder();
        Set<String> expandedAnnotations = new HashSet<>();
        Set<String> expandedSupertypes = new HashSet<>();

        for (Map.Entry<Element, DeclInfo> entry : declared.entrySet()) {
            Element el = entry.getKey();
            DeclInfo info = entry.getValue();
            String sourceSet = info.sourceSet();
            String id = qualifiedName(el);
            if (info.path() != null) nodePaths.put(id, info.path());
            Node node = toDeclaredNode(el, id, info);
            builder.addNode(node);

            // Ensure any synthetic/mirror annotations and meta-annotation chains are represented
            for (AnnotationMirror am : el.getAnnotationMirrors()) {
                Element annEl = am.getAnnotationType().asElement();
                if (!(annEl instanceof TypeElement annTe)) continue;
                String annId = annTe.getQualifiedName().toString();
                ensureExternalNode(builder, annTe);
                builder.addEdge(new Edge(id, annId, EdgeKind.ANNOTATED_WITH, null));
                expandMetaAnnotations(builder, annTe, expandedAnnotations);
            }

            if (el.getKind() == ElementKind.METHOD
                    && !el.getModifiers().contains(Modifier.STATIC)
                    && !el.getModifiers().contains(Modifier.PRIVATE)) {
                TypeElement owner = owner(el);
                if (owner != null) {
                    for (ExecutableElement overridden : overriddenMethods((ExecutableElement) el, owner)) {
                        ensureExternalNode(builder, overridden);
                        builder.addEdge(new Edge(
                                id,
                                qualifiedName(overridden),
                                EdgeKind.OVERRIDES,
                                node.file(),
                                node.line(),
                                node.column(),
                                sourceSet));
                    }
                }
            }
        }

        for (RawEdge re : rawEdges) {
            String fromId = re.from() != null ? qualifiedName(re.from()) : null;
            String toId = qualifiedName(re.to());
            if (re.from() != null) ensureExternalNode(builder, re.from());
            ensureExternalNode(builder, re.to());
            builder.addEdge(new Edge(fromId, toId, re.kind(), re.file(), re.line(), re.column(), re.sourceSet()));

            if (re.kind() == EdgeKind.ANNOTATED_WITH && re.to() instanceof TypeElement annTe) {
                expandMetaAnnotations(builder, annTe, expandedAnnotations);
            } else if ((re.kind() == EdgeKind.EXTENDS || re.kind() == EdgeKind.IMPLEMENTS)
                    && re.to() instanceof TypeElement superTe) {
                expandExternalSupertypes(builder, superTe, expandedSupertypes);
            }
        }

        return builder.build();
    }

    private Node toDeclaredNode(Element el, String id, DeclInfo info) {
        Path file = info.file();
        boolean explicit = elements.getOrigin(el) == Elements.Origin.EXPLICIT;
        boolean suppressed = isSuppressed(el);
        boolean generated = isGenerated(el)
                || (file != null && config.generatedDir != null && file.startsWith(config.generatedDir));

        return createNode(
                el,
                id,
                file,
                info.position(),
                info.line(),
                info.column(),
                info.sourceSet(),
                config.module,
                false,
                explicit,
                suppressed,
                generated);
    }

    private void ensureExternalNode(Graph.Builder builder, Element el) {
        if (declared.containsKey(el)) return;
        String id = qualifiedName(el);
        builder.addNode(createNode(el, id, null, 0, 0, 0, null, null, true, false, false, false));
        TypeElement owner = owner(el);
        if (owner != null && !declared.containsKey(owner)) {
            ensureExternalNode(builder, owner);
        }
    }

    private Node createNode(
            Element el,
            String id,
            Path file,
            long pos,
            int line,
            int column,
            String sourceSet,
            String module,
            boolean external,
            boolean explicit,
            boolean suppressed,
            boolean generated) {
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
                sourceSet,
                module,
                external,
                explicit,
                suppressed,
                generated);
    }

    private void expandMetaAnnotations(Graph.Builder builder, TypeElement annType, Set<String> expanded) {
        if (declared.containsKey(annType)) return;
        String annId = annType.getQualifiedName().toString();
        if (annId.startsWith("java.lang.annotation.") || !expanded.add(annId)) return;
        for (AnnotationMirror meta : annType.getAnnotationMirrors()) {
            Element metaEl = meta.getAnnotationType().asElement();
            if (!(metaEl instanceof TypeElement metaTe)) continue;
            String metaId = metaTe.getQualifiedName().toString();
            ensureExternalNode(builder, metaTe);
            builder.addEdge(new Edge(annId, metaId, EdgeKind.ANNOTATED_WITH, null));
            expandMetaAnnotations(builder, metaTe, expanded);
        }
    }

    private void expandExternalSupertypes(Graph.Builder builder, TypeElement type, Set<String> expanded) {
        if (declared.containsKey(type)) return;
        String typeId = type.getQualifiedName().toString();
        if ("java.lang.Object".equals(typeId) || !expanded.add(typeId)) return;
        TypeMirror superclass = type.getSuperclass();
        if (superclass != null && superclass.getKind() == TypeKind.DECLARED) {
            Element supEl = types.asElement(superclass);
            if (supEl instanceof TypeElement supTe && !supTe.getQualifiedName().contentEquals("java.lang.Object")) {
                ensureExternalNode(builder, supTe);
                builder.addEdge(new Edge(typeId, supTe.getQualifiedName().toString(), EdgeKind.EXTENDS, null));
                expandExternalSupertypes(builder, supTe, expanded);
            }
        }
        EdgeKind ifaceKind = type.getKind() == ElementKind.INTERFACE ? EdgeKind.EXTENDS : EdgeKind.IMPLEMENTS;
        for (TypeMirror iface : type.getInterfaces()) {
            Element ifaceEl = types.asElement(iface);
            if (ifaceEl instanceof TypeElement ifaceTe) {
                ensureExternalNode(builder, ifaceTe);
                builder.addEdge(new Edge(typeId, ifaceTe.getQualifiedName().toString(), ifaceKind, null));
                expandExternalSupertypes(builder, ifaceTe, expanded);
            }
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

    private CharSequence sourceOf(CompilationUnitTree cu) {
        return sources.computeIfAbsent(cu, unit -> {
            try {
                return unit.getSourceFile().getCharContent(true);
            } catch (IOException e) {
                return "";
            }
        });
    }

    /** Exact character offset of a reference or call site, pointing at the member name for {@code MemberSelectTree}. */
    private long sitePosition(CompilationUnitTree cu, Tree site) {
        SourcePositions positions = trees.getSourcePositions();
        if (site instanceof MemberSelectTree ms) {
            long exprEnd = positions.getEndPosition(cu, ms.getExpression());
            long selectStart = positions.getStartPosition(cu, ms);
            long searchFrom = exprEnd >= 0 ? exprEnd : selectStart;
            if (searchFrom >= 0) {
                CharSequence src = sourceOf(cu);
                String name = ms.getIdentifier().toString();
                Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(src);
                if (searchFrom < src.length() && m.find((int) searchFrom)) {
                    long selectEnd = positions.getEndPosition(cu, ms);
                    if (selectEnd < 0 || m.start() < selectEnd) return m.start();
                }
            }
            return selectStart;
        }
        return positions.getStartPosition(cu, site);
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
        CharSequence src = sourceOf(cu);
        Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(src);
        return start < src.length() && m.find((int) start) ? m.start() : start;
    }
}
