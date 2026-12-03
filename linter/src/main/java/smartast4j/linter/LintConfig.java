package smartast4j.linter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Dead-code analysis configuration. Annotation lists add to the defaults; matching follows meta-annotations, so
 * {@code @GetMapping} matches {@code RequestMapping} and {@code @Service} matches {@code Component}.
 */
public final class LintConfig {
    public static final Set<String> DEFAULT_ENTRY_POINT_ANNOTATIONS = Set.of(
            // Spring
            "org.springframework.context.annotation.Bean",
            "org.springframework.web.bind.annotation.RequestMapping",
            "org.springframework.web.bind.annotation.ExceptionHandler",
            "org.springframework.web.bind.annotation.ModelAttribute",
            "org.springframework.web.bind.annotation.InitBinder",
            "org.springframework.messaging.handler.annotation.MessageMapping",
            "org.springframework.messaging.simp.annotation.SubscribeMapping",
            "org.springframework.graphql.data.method.annotation.SchemaMapping",
            "org.springframework.graphql.data.method.annotation.BatchMapping",
            "org.springframework.scheduling.annotation.Scheduled",
            "org.springframework.scheduling.annotation.Schedules",
            "org.springframework.context.event.EventListener",
            "org.springframework.kafka.annotation.KafkaListener",
            "org.springframework.kafka.annotation.KafkaHandler",
            "org.springframework.amqp.rabbit.annotation.RabbitListener",
            "org.springframework.amqp.rabbit.annotation.RabbitHandler",
            "org.springframework.jms.annotation.JmsListener",
            "org.springframework.boot.context.properties.bind.ConstructorBinding",
            "org.springframework.boot.context.properties.ConstructorBinding",
            // Lifecycle
            "jakarta.annotation.PostConstruct",
            "jakarta.annotation.PreDestroy",
            "javax.annotation.PostConstruct",
            "javax.annotation.PreDestroy",
            // JAX-RS (HttpMethod is the meta-annotation on @GET, @POST, ...)
            "jakarta.ws.rs.Path",
            "jakarta.ws.rs.HttpMethod",
            "javax.ws.rs.Path",
            "javax.ws.rs.HttpMethod",
            // Jackson: every Jackson annotation is meta-annotated with this
            "com.fasterxml.jackson.annotation.JacksonAnnotation",
            // Bean Validation methods called reflectively
            "jakarta.validation.constraints.AssertTrue",
            "jakarta.validation.constraints.AssertFalse",
            "javax.validation.constraints.AssertTrue",
            "javax.validation.constraints.AssertFalse",
            // JPA lifecycle callbacks (entity listeners live outside @Entity classes)
            "jakarta.persistence.PrePersist",
            "jakarta.persistence.PostPersist",
            "jakarta.persistence.PreUpdate",
            "jakarta.persistence.PostUpdate",
            "jakarta.persistence.PreRemove",
            "jakarta.persistence.PostRemove",
            "jakarta.persistence.PostLoad",
            "javax.persistence.PrePersist",
            "javax.persistence.PostPersist",
            "javax.persistence.PreUpdate",
            "javax.persistence.PostUpdate",
            "javax.persistence.PreRemove",
            "javax.persistence.PostRemove",
            "javax.persistence.PostLoad");

    /** Keep annotated methods and constructors, but not fields: an injected field nobody reads is still unused. */
    public static final Set<String> INJECTION_ANNOTATIONS = Set.of(
            "org.springframework.beans.factory.annotation.Autowired",
            "org.springframework.beans.factory.annotation.Value",
            "jakarta.inject.Inject",
            "javax.inject.Inject");

    public static final Set<String> DEFAULT_KEEP_ALL_MEMBERS_ANNOTATIONS = Set.of(
            "jakarta.persistence.Entity",
            "jakarta.persistence.Embeddable",
            "jakarta.persistence.MappedSuperclass",
            "javax.persistence.Entity",
            "javax.persistence.Embeddable",
            "javax.persistence.MappedSuperclass",
            "org.springframework.boot.context.properties.ConfigurationProperties");

    public static final Set<String> DEFAULT_INSTANTIATED_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Component",
            "jakarta.inject.Named",
            "jakarta.inject.Singleton",
            "javax.inject.Named",
            "javax.inject.Singleton",
            "jakarta.ws.rs.ext.Provider",
            "javax.ws.rs.ext.Provider",
            "jakarta.persistence.Converter",
            "javax.persistence.Converter");

    private final Set<String> entryPointAnnotations = new HashSet<>(DEFAULT_ENTRY_POINT_ANNOTATIONS);
    private final Set<String> injectionAnnotations = new HashSet<>(INJECTION_ANNOTATIONS);
    private final Set<String> keepAllMembersAnnotations = new HashSet<>(DEFAULT_KEEP_ALL_MEMBERS_ANNOTATIONS);
    private final Set<String> instantiatedAnnotations = new HashSet<>(DEFAULT_INSTANTIATED_ANNOTATIONS);
    private final List<Pattern> excludeClasses = new ArrayList<>();
    private final List<Path> resourceDirs = new ArrayList<>();
    private boolean beanConventions = true;
    private boolean reportEnumConstants = false;

    public Set<String> entryPointAnnotations() {
        return entryPointAnnotations;
    }

    public Set<String> injectionAnnotations() {
        return injectionAnnotations;
    }

    public Set<String> keepAllMembersAnnotations() {
        return keepAllMembersAnnotations;
    }

    public Set<String> instantiatedAnnotations() {
        return instantiatedAnnotations;
    }

    public List<Path> resourceDirs() {
        return resourceDirs;
    }

    public boolean beanConventions() {
        return beanConventions;
    }

    public void setBeanConventions(boolean beanConventions) {
        this.beanConventions = beanConventions;
    }

    public boolean reportEnumConstants() {
        return reportEnumConstants;
    }

    public void setReportEnumConstants(boolean reportEnumConstants) {
        this.reportEnumConstants = reportEnumConstants;
    }

    public void addExcludeGlob(String glob) {
        excludeClasses.add(glob(glob));
    }

    public boolean isExcluded(String qualifiedName) {
        for (Pattern p : excludeClasses) {
            if (p.matcher(qualifiedName).matches()) return true;
        }
        return false;
    }

    public static List<String> list(String value) {
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    public static Pattern glob(String glob) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    regex.append(".*");
                    i++;
                } else {
                    regex.append("[^.]*");
                }
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
    }
}
