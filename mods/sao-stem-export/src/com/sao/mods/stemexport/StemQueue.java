package com.sao.mods.stemexport;

import bitwig.obf.QCL; // a track's mixer section (volume, pan, mute, solo)
import bitwig.obf.Tim; // a track in the project
import bitwig.obf.cTt; // the render settings an export task runs with
import com.bitwig.flt.document.core.master.vae; // the project document
import com.bitwig.ramona.core.HTX; // the document's host: runs work later on the document thread
import com.bitwig.ramona.core.HmA; // a document context, entered while that work runs

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One export run from a plan: passes rendered one after another. Each pass solos one track
 * (or none) and renders a list of tracks' own outputs to files. When the queue ends (done,
 * cancelled or failed) every track's solo and the project's Solo as Cue are put back.
 * Everything here runs on the document thread.
 */
final class StemQueue {
    /** padTrack/padNote: a Drum Machine pad to solo first (controller track index and MIDI note), or -1. */
    record Pass(Tim solo, List<Tim> targets, String[] paths, int padTrack, int padNote) {
    }

    private static volatile StemQueue active;

    final vae document;
    final boolean wave;
    final double from;
    final double to;
    private final List<Pass> passes;
    private final HTX host;
    private final HmA context;
    private final Map<Tim, Boolean> solos = new LinkedHashMap<>();
    private final boolean soloAsCue;
    private cTt settings;
    private int index;
    private boolean cancelled;
    private boolean finished;
    private boolean restored;
    private final java.util.Set<Integer> padTracks = new java.util.LinkedHashSet<>(); // pads soloed via the controller
    private int padSoloed = -1; // the controller track whose pad solo is on now, or -1

    private StemQueue(StemExport.Request request, List<Pass> passes) {
        this.document = request.document();
        this.wave = request.wave();
        this.from = request.from();
        this.to = request.to();
        this.passes = passes;
        this.host = document.Bpz(); // the document's host
        this.context = host.bBj(); // the context the document's work runs in
        for (Object item : document.dpt().gwb()) { // every track in the project, groups' contents included
            if (item instanceof Tim track) {
                solos.put(track, mixer(track).jYd()); // its solo state
            }
        }
        solos.putIfAbsent(document.PrM(), mixer(document.PrM()).jYd());
        this.soloAsCue = document.UnV(); // the project's Solo as Cue switch
    }

    Pass pass(int i) {
        return passes.get(i);
    }

    int count() {
        return passes.size();
    }

    boolean isLast(int i) {
        return i + 1 == passes.size();
    }

    /** Every track the mod can see, by name, to the census file (also tells us which name getter is right). */
    static void writeCensus(vae document) {
        StringBuilder sb = new StringBuilder("index\tname\tdocument_path\tsolo\tactive\n");
        int i = 0;
        for (Object item : document.dpt().gwb()) {
            if (item instanceof Tim t) {
                sb.append(i++).append('\t').append(name(t)).append('\t').append(path(t)).append('\t')
                  .append(mixer(t).jYd()).append('\t').append(isActive(t)).append('\n');
            }
        }

        try {
            Files.createDirectories(Files2.DIR);
            Files.writeString(Files2.CENSUS, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Files2.log("could not write the census: " + e);
        }
    }

    /** True when the track itself is active (not deactivated in Bitwig). Superclass nUD.nRz() on 6.0.11. */
    static boolean isActive(Tim t) {
        return t.nRz();
    }

    /** The track's name as the user sees it (Bitwig 6.0.11: aI_(); BXt() is the type, nz() the auto name). */
    static String name(Tim t) {
        return call(t, "aI_");
    }

    /** Where the track sits in the document, e.g. ".../track_group/owned_main_tracks#1/master_track". */
    static String path(Tim t) {
        return call(t, "GZ3");
    }

    private static String call(Object o, String method) {
        try {
            java.lang.reflect.Method m = o.getClass().getMethod(method);
            m.setAccessible(true);
            return String.valueOf(m.invoke(o));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "?" + method;
        }
    }

    /** Discovery aid: every String getter of every track in the document, so the name the user sees can be found. */
    static void dumpGetters(vae document) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        List<Object> items = new ArrayList<>();
        for (Object item : document.dpt().gwb()) {
            items.add(item);
        }
        items.add(document.PrM());
        for (Object item : items) {
            sb.append(i++).append('\t').append(item.getClass().getName());
            for (java.lang.reflect.Method me : item.getClass().getMethods()) {
                if (me.getReturnType() != String.class || java.lang.reflect.Modifier.isStatic(me.getModifiers())) {
                    continue;
                }
                Class<?>[] ps = me.getParameterTypes();
                try {
                    me.setAccessible(true);
                    if (ps.length == 0) {
                        sb.append('\t').append(me.getName()).append('=').append(me.invoke(item));
                    } else if (ps.length == 1 && ps[0] == int.class) {
                        for (int a = 0; a < 3; a++) {
                            sb.append('\t').append(me.getName()).append('(').append(a).append(")=").append(me.invoke(item, a));
                        }
                    }
                } catch (Throwable e) {
                    sb.append('\t').append(me.getName()).append("=!").append(e.getClass().getSimpleName());
                }
            }
            sb.append('\n');
        }
        try {
            Files.writeString(Files2.DIR.resolve("stem_census_getters.tsv"), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Files2.log("could not write the getter dump: " + e);
        }
    }

    /** The folder chosen in the dialog (the parent of its first file path), or null. */
    static Path dialogDir(StemExport.Request request) {
        String[] asked = request.paths();
        if (asked == null || asked.length == 0 || asked[0] == null) {
            return null;
        }
        return Path.of(asked[0]).getParent();
    }

    /** A stem export is asked for by choosing a folder whose name ends in "stems". */
    static boolean wanted(StemExport.Request request) {
        Path dir = dialogDir(request);
        return dir != null && dir.getFileName() != null
                && dir.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith("stems");
    }

    private static final String ROOT_MASTER = "float_document/track_group/master_track";

    private static String parent(String path) {
        int cut = path.lastIndexOf('/');
        return cut < 0 ? null : path.substring(0, cut);
    }

    static String safe(String s) {
        String t = s.replaceAll("[^A-Za-z0-9._-]+", "_").replaceAll("^_+|_+$", "");
        if (t.length() > 60) {
            t = t.substring(0, 60);
        }
        return t.isEmpty() ? "track" : t;
    }

    // The project's structure, kept for the drum pad passes added once the controller has answered.
    private Path dir;
    private final List<Tim> fx = new ArrayList<>();
    private final Map<Tim, Integer> idx = new HashMap<>();
    private final Map<Tim, List<Tim>> ancestors = new HashMap<>();
    private final Map<Tim, String> label = new HashMap<>(); // name as the user sees it; groups without " Master"
    private final Map<String, List<Tim>> leavesByName = new HashMap<>();
    private final List<Tim> soloOrder = new ArrayList<>();
    private final java.util.Set<Tim> activeTracks = new java.util.HashSet<>();
    private Map<String, java.util.Set<String>> sends; // track name -> effect tracks it sends to; null: unknown, use all

    private String stem(Tim t) {
        return String.format("%02d_%s", idx.get(t), safe(label.get(t)));
    }

    /**
     * The plan for this project, built from its structure, or null (Bitwig exports as usual).
     * Pass 1, nothing soloed: the mix, every group's output, every effect track, every track outside groups.
     * Then one pass per track and per group, soloed: the groups enclosing it (it through their FX) and every
     * effect track (its wet; silent ones are dropped afterwards by post_stems.py). Drum pads are added in start().
     */
    static StemQueue plan(StemExport.Request request) throws IOException {
        if (!wanted(request)) {
            return null;
        }
        if (active != null) {
            Files2.log("a stem export is already running; exporting as Bitwig does");
            return null;
        }
        Path dir = dialogDir(request);
        Files2.log("stem export into " + dir);
        vae document = request.document();
        Tim master = null;
        List<Tim> groups = new ArrayList<>();
        List<Tim> leaves = new ArrayList<>();
        List<Tim> fx = new ArrayList<>();
        Map<Tim, Integer> idx = new HashMap<>();
        Map<String, Tim> groupAt = new HashMap<>(); // a group's container path -> its output track
        Map<Tim, String> label = new HashMap<>();
        Map<Tim, String> where = new HashMap<>();
        int i = 0;
        for (Object item : document.dpt().gwb()) {
            if (!(item instanceof Tim t)) {
                continue;
            }
            String p = path(t);
            String n = name(t);
            idx.put(t, i++);
            where.put(t, p);
            label.put(t, n);
            if (p.endsWith(ROOT_MASTER)) {
                master = t;
            } else if (p.substring(p.lastIndexOf('/') + 1).startsWith("owned_effect_tracks")) {
                fx.add(t);
            } else if (p.endsWith("/master_track")) { // a group appears as its output channel, "<group> Master"
                groups.add(t);
                groupAt.put(parent(p), t);
                if (n.endsWith(" Master")) {
                    label.put(t, n.substring(0, n.length() - " Master".length()));
                }
            } else {
                leaves.add(t);
            }
        }
        if (master == null) {
            Files2.log("the project's Master track was not found; exporting as Bitwig does");
            return null;
        }
        Map<Tim, List<Tim>> anc = new HashMap<>();
        for (Tim t : idx.keySet()) {
            List<Tim> up = new ArrayList<>();
            String c = where.get(t);
            if (groups.contains(t)) {
                c = parent(c); // start from the group's container
            }
            for (c = parent(c); c != null; c = parent(c)) {
                Tim g = groupAt.get(c);
                if (g != null && g != t) {
                    up.add(g); // innermost first
                }
            }
            anc.put(t, up);
        }
        java.util.Set<Tim> activeTracks = new java.util.HashSet<>();
        for (Tim t : sortByIndex(idx.keySet(), idx)) {
            boolean on = isActive(t);
            if (on) {
                for (Tim g : anc.get(t)) {
                    if (!isActive(g)) {
                        on = false;
                        break;
                    }
                }
            }
            if (on) {
                activeTracks.add(t);
            } else if (t != master) {
                Files2.log("skipping deactivated track: " + String.format("%02d_%s", idx.get(t), label.get(t)));
            }
        }
        List<Pass> passes = new ArrayList<>();
        StemQueue q = new StemQueue(request, passes);
        q.dir = dir;
        for (Tim f : fx) {
            if (activeTracks.contains(f)) {
                q.fx.add(f);
            }
        }
        q.idx.putAll(idx);
        q.ancestors.putAll(anc);
        q.label.putAll(label);
        q.activeTracks.addAll(activeTracks);
        for (Tim t : leaves) {
            q.leavesByName.computeIfAbsent(label.get(t), k -> new ArrayList<>()).add(t);
        }
        List<Tim> targets = new ArrayList<>(List.of(master));
        List<String> paths = new ArrayList<>(List.of(dir.resolve("mix").toString()));
        for (Tim t : sortByIndex(idx.keySet(), idx)) {
            if (!activeTracks.contains(t)) {
                continue;
            }
            String kind = groups.contains(t) ? "group" : fx.contains(t) ? "fxbus"
                    : (leaves.contains(t) && anc.get(t).isEmpty()) ? "dry" : null;
            if (kind != null) {
                targets.add(t);
                paths.add(dir.resolve(kind).resolve(q.stem(t)).toString());
            }
        }
        passes.add(q.pass(null, targets, paths, -1, -1));
        for (Tim t : sortByIndex(idx.keySet(), idx)) {
            if ((groups.contains(t) || leaves.contains(t)) && activeTracks.contains(t)) {
                q.soloOrder.add(t); // their passes are added in start(), once the controller has listed the sends
            }
        }
        return q;
    }

    private static List<Tim> sortByIndex(java.util.Collection<Tim> ts, Map<Tim, Integer> idx) {
        List<Tim> out = new ArrayList<>(ts);
        out.sort(java.util.Comparator.comparingInt(idx::get));
        return out;
    }

    /** t soloed: its own output too if ownToo, the groups enclosing it, every effect track. Null if nothing to render. */
    private Pass soloPass(Tim t, String stem, boolean ownToo, int padTrack, int padNote) throws IOException {
        List<Tim> targets = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        if (ownToo) {
            targets.add(t);
            paths.add(dir.resolve("pads").resolve(stem).toString());
        }
        for (Tim g : ancestors.get(t)) {
            targets.add(g);
            paths.add(dir.resolve("ingroup").resolve(stem + "__in_" + safe(label.get(g))).toString());
        }
        java.util.Set<String> fed = fedBy(t);
        for (Tim f : fx) {
            if (fed != null && !fed.contains(label.get(f))) {
                continue;
            }
            targets.add(f);
            paths.add(dir.resolve("wet").resolve(stem + "__via_" + safe(label.get(f))).toString());
        }
        return targets.isEmpty() ? null : pass(t, targets, paths, padTrack, padNote);
    }

    private Pass pass(Tim solo, List<Tim> targets, List<String> paths, int padTrack, int padNote) throws IOException {
        for (String p : paths) {
            Files.createDirectories(Path.of(p).getParent());
        }
        return new Pass(solo, List.copyOf(targets), paths.toArray(new String[0]), padTrack, padNote);
    }

    /** Effect tracks reached by t's own sends and its groups' sends, or null when unknown (then all are rendered). */
    private java.util.Set<String> fedBy(Tim t) {
        if (sends == null) {
            return null;
        }
        java.util.Set<String> out = new java.util.HashSet<>();
        List<Tim> chain = new ArrayList<>(List.of(t));
        chain.addAll(ancestors.get(t));
        for (Tim c : chain) {
            java.util.Set<String> s = sends.get(label.get(c));
            if (s != null && s.contains("?")) {
                return null; // the controller could not read this track's sends
            }
            if (s != null) {
                out.addAll(s);
            }
        }
        return out;
    }

    /** The controller's send list: rows trackIndex, trackName, effectTrackName ("?" when unreadable). */
    private void readSends(String map) {
        if (map == null) {
            Files2.log("no send list (is the SAO Stems controller enabled?); every effect track is rendered in every pass");
            sends = null;
            return;
        }
        sends = new HashMap<>();
        for (String row : map.split("\\n")) {
            String[] c = row.split("\\t", -1);
            if (c.length == 3) {
                sends.computeIfAbsent(c[1], k -> new java.util.HashSet<>()).add(c[2]); // same-named tracks share a set
            }
        }
    }

    private void addSoloPasses() throws IOException {
        for (Tim t : soloOrder) {
            Pass p = soloPass(t, stem(t), false, -1, -1);
            if (p != null) {
                passes.add(p);
            }
        }
    }

    /** Adds one pass per Drum Machine pad, from the controller's list (track index, track name, note, pad name). */
    private void addPadPasses(String kits) throws IOException {
        int added = 0;
        for (String row : kits.split("\n")) {
            String[] c = row.split("\t", -1);
            if (c.length != 4) {
                continue;
            }
            List<Tim> same = leavesByName.get(c[1]);
            if (same == null || same.size() != 1) {
                Files2.log("drum pads of '" + c[1] + "' skipped: " + (same == null ? "no such track" : "the name is used twice"));
                continue;
            }
            Tim t = same.get(0);
            if (!activeTracks.contains(t)) {
                Files2.log("drum pads of deactivated track '" + c[1] + "' skipped");
                continue;
            }
            int note = Integer.parseInt(c[2]);
            String stem = String.format("%s__%03d_%s", stem(t), note, safe(c[3]));
            Pass p = soloPass(t, stem, ancestors.get(t).isEmpty(), Integer.parseInt(c[0]), note);
            if (p != null) {
                passes.add(p);
                added++;
            }
        }
        Files2.log(added + " drum pad passes");
    }

    /** Starts the first pass. Called from the document's export call. */
    void start(cTt exportSettings) {
        active = this;
        settings = exportSettings;
        // Drum pads are known to the controller script only; ask it off the document thread, then run.
        Thread t = new Thread(() -> {
            String map = Osc.callText("/sao/sendmap", 0, 0, 60000);
            String kits = Osc.callText("/sao/drumkits", 0, 0, 30000);
            host.asyncExec(() -> {
                host.FhI(context);
                try {
                    readSends(map);
                    addSoloPasses();
                    if (kits == null) {
                        Files2.log("no drum pad list (is the SAO Stems controller enabled?); pads are not split");
                    } else {
                        addPadPasses(kits);
                    }
                    Files2.log("running a plan of " + passes.size() + " passes");
                    runPass(0);
                } catch (Throwable e) {
                    stop("could not start the plan", e);
                } finally {
                    host.Vko();
                }
            });
        }, "sao-stem-kits");
        t.setDaemon(true);
        t.start();
    }

    void cancel() {
        cancelled = true;
    }

    /** A pass finished. True when the next pass should run; false when the queue has ended. */
    boolean passDone(int pass, boolean success) {
        if (finished || pass != index) {
            return false;
        }
        if (!success || cancelled || isLast(pass)) {
            finished = true;
            return false;
        }
        index++;
        return true;
    }

    /** Starts the next pass on the host's queue, once the finished task has unwound. */
    void scheduleNext() {
        host.asyncExec(() -> {
            host.FhI(context); // enter the document's context
            try {
                runPass(index);
            } catch (Throwable t) {
                stop("the plan stopped", t);
            } finally {
                host.Vko(); // leave it
            }
        });
    }

    private void runPass(int i) {
        Pass p = pass(i);
        boolean padChange = p.padTrack() >= 0 || padSoloed >= 0;
        if (!padChange) {
            render(i);
            return;
        }
        // Pads are reached through the controller script, which answers later: wait off the document thread.
        Thread t = new Thread(() -> {
            boolean ok = true;
            if (padSoloed >= 0 && padSoloed != p.padTrack()) {
                ok = Osc.ok(Osc.call("/sao/padsolo", padSoloed, -1, 3000)); // the previous drum track's solos back
                if (ok) {
                    padSoloed = -1;
                }
            }
            if (ok && p.padTrack() >= 0) {
                padTracks.add(p.padTrack());
                String reply = Osc.call("/sao/padsolo", p.padTrack(), p.padNote(), 3000);
                ok = Osc.ok(reply);
                if (ok) {
                    padSoloed = p.padTrack();
                } else {
                    Files2.log("pass " + (i + 1) + ": pad solo failed: " + reply);
                }
            }
            try {
                Thread.sleep(250); // let the engine take the new solo before rendering
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            boolean go = ok;
            host.asyncExec(() -> {
                host.FhI(context);
                try {
                    if (go) {
                        render(i);
                    } else {
                        stop("the plan stopped at pass " + (i + 1), new IllegalStateException("pad solo failed"));
                    }
                } catch (Throwable e) {
                    stop("the plan stopped", e);
                } finally {
                    host.Vko();
                }
            });
        }, "sao-stem-pad");
        t.setDaemon(true);
        t.start();
    }

    private void render(int i) {
        isolate(pass(i).solo());
        new StemPassTask(this, i).gGl(settings); // start Bitwig's export task for this pass
    }

    /** Solos only this track (none for null) and turns Solo as Cue off. */
    private void isolate(Tim track) {
        List<?> current = document.dpt().gwb();
        if (track != null && !current.contains(track)) {
            throw new IllegalStateException("a track was removed during the export");
        }
        if (document.UnV()) {
            document.TW(false); // Solo as Cue off, or solo wouldn't silence the other tracks on the master
        }
        for (Tim each : solos.keySet()) {
            if (each == document.PrM() || current.contains(each)) {
                mixer(each).gGl(false); // unsolo
            }
        }
        if (track != null) {
            mixer(track).gGl(true); // solo
        }
    }

    /** Puts every solo and Solo as Cue back. Safe to call more than once. */
    void restore() {
        if (restored) {
            return;
        }
        restored = true;
        finished = true;
        if (active == this) {
            active = null;
        }
        List<?> current;
        try {
            current = document.dpt().gwb();
        } catch (Throwable t) {
            Files2.log("could not restore the solos: the project is gone: " + t);
            return;
        }
        for (Map.Entry<Tim, Boolean> entry : solos.entrySet()) {
            Tim track = entry.getKey();
            if (track != document.PrM() && !current.contains(track)) {
                continue; // removed meanwhile
            }
            try {
                mixer(track).gGl(entry.getValue());
            } catch (Throwable t) {
                Files2.log("could not restore a track's solo: " + t);
            }
        }
        try {
            if (document.UnV() != soloAsCue) {
                document.TW(soloAsCue);
            }
        } catch (Throwable t) {
            Files2.log("could not restore Solo as Cue: " + t);
        }
        if (!padTracks.isEmpty()) {
            List<Integer> tracks = new ArrayList<>(padTracks);
            Thread t = new Thread(() -> {
                for (int track : tracks) {
                    if (!Osc.ok(Osc.call("/sao/padsolo", track, -1, 3000))) {
                        Files2.log("could not restore the pad solos of controller track " + track);
                    }
                }
                Files2.log("pad solos restored");
            }, "sao-stem-pad-restore");
            t.setDaemon(true);
            t.start();
        }
        Files2.log("solos restored");
    }

    private void stop(String what, Throwable t) {
        Files2.log(what + ": " + t);
        cancelled = true;
        finished = true;
        restore();
        try {
            document.pHh("Plan export stopped: " + (t.getMessage() == null ? what : t.getMessage())); // Bitwig's export error message
        } catch (Throwable ignored) {
            // the message is a courtesy
        }
    }

    private static QCL mixer(Tim track) {
        return track.iJo(); // the track's mixer section
    }
}
