// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — progress replies
package sao.notegen;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The note engine as a child process. send, cancel and close never block: a writer thread per process does the writing,
 *  so a full pipe (the engine still loading) cannot stall the caller. All threads are daemons; if the JVM goes,
 *  the closed stdin ends the engine. */
public final class EngineClient {
    private static final String STOPPED = "The note engine stopped (see note_engine.log)";

    private record Engine(Process process, ExecutorService writer) {}

    private final List<String> command;
    private final Map<String, String> env;
    private final Path log;
    private final Consumer<Wire.Reply> onReply;
    private final Object lock = new Object();
    private Engine engine;              // guarded by lock; a reader whose engine this no longer is stays silent
    private Integer open;               // guarded by lock: the id still waiting for takes

    public EngineClient(List<String> command, Map<String, String> env, Path log, Consumer<Wire.Reply> onReply) {
        this.command = List.copyOf(command);
        this.env = Map.copyOf(env);
        this.log = log;
        this.onReply = onReply;
    }

    /** Replaces any open request. Failures arrive through onReply. */
    public void send(Wire.Request r) {
        synchronized (lock) {
            open = r.id();
            if (engine == null || !engine.process().isAlive()) {
                try {
                    engine = start();
                } catch (IOException | RuntimeException e) {
                    engine = null;
                    open = null;
                    note("cannot start " + command + ": " + e);
                    daemon(() -> deliver(stopped(r.id()))).start();
                    return;
                }
            }
            write(Wire.write(r));
        }
    }

    /** Stops the open request, if takes of it are still to come. Never starts an engine. */
    public void cancel() {
        synchronized (lock) {
            if (engine == null || open == null) return;
            open = null;
            write(Wire.CANCEL);
        }
    }

    /** Queues one line for the engine. Called under the lock. */
    private void write(String text) {
        var line = (text + "\n").getBytes(StandardCharsets.UTF_8);
        var process = engine.process();
        engine.writer().execute(() -> {
            try {
                process.getOutputStream().write(line);
                process.getOutputStream().flush();
            } catch (IOException e) {
                note("cannot write to the engine: " + e);
                process.toHandle().destroy();   // the reader then reports it
            }
        });
    }

    /** Ends the process without a reply; it is stopped if closing its stdin does not end it. */
    public void close() {
        synchronized (lock) {
            var old = engine;
            engine = null;
            open = null;
            if (old == null) return;
            old.writer().execute(() -> {        // queued under the lock: its reader may shut the writer down
                try {
                    old.process().getOutputStream().close();
                } catch (IOException e) {
                    // already gone
                }
            });
            old.writer().shutdown();
            daemon(() -> stop(old.process())).start();
        }
    }

    private Engine start() throws IOException {
        if (log.getParent() != null) Files.createDirectories(log.getParent());
        var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.appendTo(log.toFile()));
        builder.environment().putAll(env);
        builder.environment().remove("LD_LIBRARY_PATH");    // Bitwig sets its own: not for another program
        var started = new Engine(builder.start(), Executors.newSingleThreadExecutor(EngineClient::daemon));
        daemon(() -> read(started)).start();
        return started;
    }

    private void read(Engine from) {
        try (var in = new BufferedReader(
                new InputStreamReader(from.process().getInputStream(), StandardCharsets.UTF_8))) {
            for (var line = in.readLine(); line != null; line = in.readLine()) {
                Wire.Reply reply;
                try {
                    reply = Wire.read(line);
                } catch (IllegalArgumentException e) {
                    note("skipped an unreadable line: " + line);
                    continue;
                }
                synchronized (lock) {
                    if (engine != from) continue;       // closed or replaced: only drain its output
                    // The last take, or an error that names no take (0 of 0).
                    if (open != null && reply.id() == open && !reply.isProgress() && reply.take() >= reply.takes() - 1) open = null;
                }
                deliver(reply);
            }
        } catch (IOException e) {
            note("cannot read from the engine: " + e);
        }
        Integer lost = null;
        synchronized (lock) {
            if (engine == from) {
                engine = null;
                lost = open;
                open = null;
            }
            from.writer().shutdown();                   // also when send has already replaced the dead process
        }
        if (lost != null) deliver(stopped(lost));       // first: stopping can take seconds
        stop(from.process());                           // it may have closed stdout and lived on
    }

    /** Signals through the handle: Process.destroy also closes stdin, which blocks while a write is stuck. */
    private static void stop(Process process) {
        var handle = process.toHandle();
        try {
            if (process.waitFor(2, TimeUnit.SECONDS)) return;
            handle.destroy();
            if (!process.waitFor(2, TimeUnit.SECONDS)) handle.destroyForcibly();
        } catch (InterruptedException e) {
            handle.destroyForcibly();
        }
    }

    private static Wire.Reply stopped(int id) {
        return new Wire.Reply(false, id, 0, 0, List.of(), STOPPED);
    }

    private void deliver(Wire.Reply reply) {
        try {
            onReply.accept(reply);
        } catch (Throwable e) {          // an Error too: the reader must go on
            note("the reply handler failed: " + e);
        }
    }

    private void note(String text) {
        try {
            Files.writeString(log, "[mod] " + text + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("note engine: " + text);
        }
    }

    private static Thread daemon(Runnable task) {
        var thread = new Thread(task, "note-engine");
        thread.setDaemon(true);
        return thread;
    }
}
