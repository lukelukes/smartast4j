package smartast4j.gradle;

import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/** {@code smartast4j { ... }}. Annotation lists add to the built-in Spring/Jakarta/Jackson defaults. */
public abstract class SmartAst4jExtension {
    /** Annotations (or meta-annotations) whose annotated type or member is always kept. */
    public abstract ListProperty<String> getEntryPointAnnotations();

    /** Type annotations that keep the type and all its members (like {@code @Entity}). */
    public abstract ListProperty<String> getKeepAllMembersAnnotations();

    /** Type annotations marking framework-instantiated types; keeps the type and its constructors. */
    public abstract ListProperty<String> getInstantiatedAnnotations();

    /** Globs on qualified class names never reported: {@code *} within a package segment, {@code **} across. */
    public abstract ListProperty<String> getExcludeClasses();

    /** Keep getters, setters and public no-arg constructors of used classes. Default true. */
    public abstract Property<Boolean> getBeanConventions();

    /** Report unused enum constants. Default false, since they are often reached by name. */
    public abstract Property<Boolean> getReportEnumConstants();

    /**
     * Source sets whose code counts as tests: compiled alongside main, never keeping main code alive, and named in
     * "only used from tests (...)" findings. Defaults to every source set except {@code main}; {@code []} turns this
     * off and compiles main alone.
     */
    public abstract ListProperty<String> getTestSourceSets();

    /** Fail the task when anything is reported. Default false. */
    public abstract Property<Boolean> getFailOnFindings();
}
