// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — starts the C++ engine; Windows
package sao.notegen;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** How the engine is started, from the paths in the config file. */
public final class EngineSetup {
    private static final Path FOLDER = Path.of(System.getProperty("user.home"), ".config", "sao");
    static final Path CONFIG = FOLDER.resolve("note_generator.properties");
    static final Path LOG = FOLDER.resolve("note_engine.log");
    /** On the processor only, with its threads limited: without the limit a take is many times slower.
     *  PASSIVE: waiting threads sleep; otherwise a busy machine can stall the engine, which runs at low priority. */
    static final Map<String, String> ENVIRONMENT = Map.of("OMP_NUM_THREADS", "8", "OMP_WAIT_POLICY", "PASSIVE", "MKL_NUM_THREADS", "8",
            "OPENBLAS_NUM_THREADS", "8", "ROCR_VISIBLE_DEVICES", "-1", "PYTHONPATH", "");

    private EngineSetup() {}

    /** The command. An IOException's message is one sentence for the user, naming the file. It reads from disk, and
     *  a model's drive may be away: not for Bitwig's UI thread.
     *  With "program" it is the C++ engine; without it, the older Python one ("python", "engine" and "lora"). */
    public static List<String> command(Path config, boolean ownModel) throws IOException {
        if (!Files.exists(config)) throw new IOException("the file " + config + " is missing: run the installer (see the README)");
        var paths = new Properties();
        try (var in = Files.newBufferedReader(config)) {
            paths.load(in);
        } catch (IOException | IllegalArgumentException e) {
            throw new IOException("the file " + config + " can't be read", e);
        }
        if (paths.containsKey("program")) {
            return List.of(path(paths, "program", config), "--model", path(paths, ownModel ? "own_model" : "model", config));
        }
        var command = new ArrayList<>(List.of(path(paths, "python", config), "-u", path(paths, "engine", config)));
        if (ownModel) command.addAll(List.of("--lora", path(paths, "lora", config)));
        return command;
    }

    private static String path(Properties paths, String name, Path config) throws IOException {
        var path = paths.getProperty(name, "").trim();
        if (path.isEmpty()) throw new IOException("the file " + config + " has no path for " + name + (name.equals("own_model") ? ": set Model to Original" : ""));
        if (!Files.exists(Path.of(path))) {
            throw new IOException("the " + name + " path in " + config + " does not exist: " + path);
        }
        return path;
    }
}
