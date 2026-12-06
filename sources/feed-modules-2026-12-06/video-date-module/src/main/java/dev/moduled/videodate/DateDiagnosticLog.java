package dev.moduled.videodate;

import dev.moduled.api.ModuleLogger;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;

/** A bounded, module-only report that can be copied from the host process. */
final class DateDiagnosticLog implements ModuleLogger {
    private final ModuleLogger delegate;
    private final Deque<String> lines = new ArrayDeque<>();
    private volatile Supplier<String> counters = () -> "rendererHookInstalled=0; uiObserverInstalled=0";

    DateDiagnosticLog(ModuleLogger delegate) { this.delegate = delegate; }

    void counters(Supplier<String> counters) { this.counters = counters; }

    @Override public void log(Level level, String message) {
        append(level + ": " + message);
        delegate.log(level, message);
    }

    @Override public void log(Level level, String message, Throwable failure) {
        append(level + ": " + message + "; " + failure.getClass().getSimpleName());
        delegate.log(level, message, failure);
    }

    private synchronized void append(String line) {
        lines.addLast(line.length() > 1200 ? line.substring(0, 1200) : line);
        while (lines.size() > 48) lines.removeFirst();
    }

    String report() {
        String status;
        try { status = counters.get(); }
        catch (RuntimeException | LinkageError failure) { status = "Report counters unavailable: " + failure; }
        synchronized (this) {
            return "Video date 1.1.4\n" + status + "\n\n" + String.join("\n", lines);
        }
    }
}
