package smartast4j.javac;

import com.sun.source.util.JavacTask;
import com.sun.source.util.Plugin;

/**
 * javac plugin that reports declarations unreachable from entry points within the current compilation.
 *
 * <p>Usage: {@code -Xplugin:"SmartAst4j key=value ..."} with the plugin jar on the processor path. Options are
 * documented in {@link Config}; {@code config=<file URI>} loads them from a properties file.
 */
public final class SmartAst4jJavacPlugin implements Plugin {
    public static final String NAME = "SmartAst4j";

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public void init(JavacTask task, String... args) {
        task.addTaskListener(new Analyzer(task, Config.parse(args)));
    }
}
