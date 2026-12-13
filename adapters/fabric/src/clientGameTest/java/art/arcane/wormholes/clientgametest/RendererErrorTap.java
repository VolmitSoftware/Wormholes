package art.arcane.wormholes.clientgametest;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects every error the mod's renderer or its mesher threads log while installed, including errors a mod logs from a
 * mesher thread: a portal view that failed, blinked out or meshed against a wrong neighbourhood.
 */
final class RendererErrorTap extends AbstractAppender implements AutoCloseable {
    private final List<String> errors = new ArrayList<>();

    private RendererErrorTap() {
        super("WormholesRendererErrorTap", null, null, true, Property.EMPTY_ARRAY);
    }

    static RendererErrorTap install() {
        RendererErrorTap tap = new RendererErrorTap();
        tap.start();
        ((LoggerContext) LogManager.getContext(false)).getRootLogger().addAppender(tap);
        return tap;
    }

    @Override
    public void append(LogEvent event) {
        if (!event.getLevel().isMoreSpecificThan(Level.ERROR)) {
            return;
        }
        String thread = event.getThreadName() == null ? "" : event.getThreadName();
        String logger = event.getLoggerName() == null ? "" : event.getLoggerName();
        String message = event.getMessage() == null ? "" : event.getMessage().getFormattedMessage();
        if (thread.startsWith("Wormholes") || logger.startsWith("art.arcane.wormholes") || message.contains("Native portal")) {
            synchronized (errors) {
                errors.add("[" + thread + "] " + logger + ": " + message);
            }
        }
    }

    List<String> errors() {
        synchronized (errors) {
            return List.copyOf(errors);
        }
    }

    @Override
    public void close() {
        ((LoggerContext) LogManager.getContext(false)).getRootLogger().removeAppender(this);
        stop();
    }
}
