// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — the guide note, Follow, progress outside the block, Show Last Takes
package sao.notegen;

import bml.api.Bml;
import bml.inspector.BlockContext;
import bml.inspector.Blocks;
import bml.inspector.Context;
import bml.inspector.InspectorProvider;
import bml.inspector.Rows;
import bml.notifications.Notifications;
import bml.notifications.Task;
import bml.pianoroll.Clip;
import bml.pianoroll.Edit;
import bml.pianoroll.Listening;
import bml.pianoroll.Note;
import bml.pianoroll.PianoRoll;
import bml.pianoroll.Preview;
import bml.pianoroll.PitchPoint;
import bml.pianoroll.Refused;
import bml.pianoroll.Stripes;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import sao.notegen.Takes.Notice;
import sao.notegen.Wire.NoteData;
import sao.notegen.Wire.Reply;

/**
 * The Generate block. Generate asks the engine for four continuations of the selected notes. The first is shown as it
 * arrives, as Bitwig's preview notes with eraser stripes, and Take flips between those that have arrived. Nothing in
 * the project changes until Apply, which is one Undo step. With a guide the last note only shows the way: the takes hide
 * it, and Apply takes it away. Other selected notes, an edit, Undo, Redo or a changed
 * value end the request and its preview; replies that come later are dropped.
 *
 * All of it runs on Bitwig's UI thread. The engine's replies and the config file come from other threads, through later.
 */
public final class GenerateUi implements InspectorProvider {
    private static final Bml.Mod MOD = Bml.mod("sao-note-generator");
    private static final String[] MODELS = {"Original", "My melodies"}; // the second is trained on the user's own clips
    private static final String STARTING = "starting…";
    private static final String STOPPED = "The note engine stopped"; // how EngineClient's own error begins

    private static final Values VALUES = new Values();
    private static final List<WeakReference<BlockContext>> built = new ArrayList<>(); // the blocks built, to refresh them

    private static final Set<String> unreadable = new HashSet<>(); // what has been logged so

    // The request, from Generate until something ends it.
    private static final Takes TAKES = new Takes();
    private static Clip clip; // where the new notes go
    private static Note guide; // the note that shows the way, or null
    private static int channel;
    private static Listening selectionWatch;
    private static Listening changeWatch;

    // Where the takes that Show Last Takes brings back belong. No Bitwig object is held: its project may be closed.
    private static WeakReference<Object> lastClip = new WeakReference<>(null);
    private static NoteData lastGuide; // or null
    private static int lastChannel;

    // What is on screen.
    private static final Stripes STRIPES = new Stripes();
    private static Preview preview;
    private static Edit previewed; // the plan the preview shows: Apply applies this same plan
    private static boolean previewPosted;
    private static boolean dragAwaited;

    // Progress, also where the block isn't in sight: a task in Bitwig's notification centre.
    private static final long SILENCE = TimeUnit.SECONDS.toNanos(60); // after this the engine counts as stuck
    private static Task task; // null when no take is being made
    private static volatile long heard; // set by the engine's reader: when the engine last said anything, in System.nanoTime
    private static long refreshed; // when progress last refreshed the blocks

    private static EngineClient engine; // null until the first request, and after closeEngine
    private static int engineNumber; // replies of an engine closed since are dropped
    private static boolean engineReady;

    /** What the button and the actions do. bitwigSelection: the Inspector panel, a menu's selection, or null.
     *  guided: the last note is a guide. The block says so from then on, so that its Generate asks the same again. */
    static void generate(Object bitwigSelection, boolean guided) {
        halt();
        if (guided) {
            VALUES.guide = 1;
        }
        try {
            ask(bitwigSelection, VALUES.guided());
        } catch (Throwable t) {
            halt(); // nothing half started
            throw t;
        } finally {
            refreshBlocks();
        }
    }

    private static void ask(Object bitwigSelection, boolean guided) {
        Set<Note> selected = new HashSet<>(PianoRoll.selection(bitwigSelection).notes()); // each once, wherever it is repeated
        List<Note> notes = new ArrayList<>(selected);
        if (notes.isEmpty()) {
            throw new Refused("select notes first");
        }
        if (notes.stream().map(Note::clip).distinct().count() > 1) {
            throw new Refused("select notes of one clip");
        }
        Note way = guided ? takeGuide(notes) : null;
        Note last = notes.stream().max(Comparator.comparingDouble(Note::end)).orElseThrow();
        if (last.clip() == null) {
            throw new Refused("the notes' clip can't be read");
        }

        double tempo = read("the tempo", Song::tempo, Double.NaN);
        boolean tempoRead = !Double.isNaN(tempo);
        Wire.Key key = read("the key", () -> Song.key(last), null);
        List<double[]> points = way == null ? null : Guide.points(data(way), curve(way));
        Wire.Request request = VALUES.request(TAKES.start(Values.TAKES, selected), notes.stream().map(GenerateUi::data).toList(),
                tempoRead ? tempo : 120, key, ThreadLocalRandom.current().nextInt(1_000_000), points);
        // Passing the clip's end is only told. It becomes a refusal (throw new Refused) once the end that Song works
        // out is confirmed in Bitwig. Until then a wrong one must not block the tool.
        List<String> notices = Values.notices(request, tempoRead,
                read("the clip's end", () -> Song.end(last.clip()), Double.NaN));

        clip = last.clip();
        guide = way;
        channel = last.channel();
        listen();
        startProgress(request.id());
        send(request, notices);
    }

    /** Ends the request when other notes are selected or the project changes. */
    private static void listen() {
        selectionWatch = PianoRoll.onSelectionChange(selection -> guarded("a new selection", () -> {
            if (!TAKES.isAskedOn(selection.notes())) {
                endedByUser("stopped, other notes were selected");
            }
        }));
        changeWatch = PianoRoll.onChange(() -> guarded("a change", // an edit, Undo or Redo
                () -> endedByUser("stopped, the project was changed")));
    }

    /**
     * Brings back the takes of the last request that had any: a change of any kind takes the preview away, also one made
     * by mistake. Any selected note of the same clip will do.
     */
    static void showLastTakes(Object bitwigSelection) {
        List<Note> notes = PianoRoll.selection(bitwigSelection).notes();
        halt(); // takes on screen become the last ones
        try {
            if (!TAKES.hasLast()) {
                throw new Refused("there are no takes to show yet");
            }
            if (!isLastClip(notes)) {
                throw new Refused("the last takes belong to another clip; select a note there");
            }
            Clip own = notes.get(0).clip();
            Note way = lastGuide == null ? null : own.notesBetween(lastGuide.start(), lastGuide.start() + lastGuide.length())
                    .stream().filter(note -> data(note).equals(lastGuide)).findFirst().orElse(null); // null: applied or edited
            TAKES.recall(new HashSet<>(notes));
            clip = own;
            guide = way;
            channel = lastChannel;
            listen();
            later("showing the last takes", GenerateUi::showTake); // Bitwig takes no preview inside a click
        } finally {
            refreshBlocks();
        }
    }

    private static boolean isLastClip(List<Note> notes) {
        Object last = lastClip.get();
        return last != null && !notes.isEmpty()
                && notes.stream().allMatch(note -> note.clip() != null && note.clip().bitwigClip() == last);
    }

    private static NoteData data(Note note) {
        return new NoteData(note.start(), note.end() - note.start(), note.key(), note.velocity());
    }

    /** Takes the guide out of the notes and returns it. */
    private static Note takeGuide(List<Note> notes) {
        try {
            return notes.remove(Guide.of(notes.stream().map(GenerateUi::data).toList()));
        } catch (IllegalArgumentException e) {
            throw new Refused(e.getMessage());
        }
    }

    /** The note's pitch curve as {beat in the clip, semitones}, in time order. A curved line counts as straight. */
    private static List<double[]> curve(Note note) {
        double toClip = note.start() - note.curveTime(note.start());
        return note.pitchCurve().stream().sorted(Comparator.comparingDouble(PitchPoint::time))
                .map(p -> new double[] {p.time() + toClip, p.semitones()}).toList();
    }

    // Progress.

    private static void startProgress(int id) {
        heard = System.nanoTime();
        task = Notifications.task("Generate", () -> later("Cancel", () -> {
            if (TAKES.isCurrent(id)) {
                stopMaking();
            }
        }));
        showProgress();
        watch(id);
    }

    /** The bar and its text, or its end when no take is being made. */
    private static void showProgress() {
        if (task == null) {
            return;
        }
        if (!TAKES.isMaking()) {
            task.finish();
            task = null;
            return;
        }
        task.status(engineReady ? TAKES.progress() : STARTING);
        task.progress(TAKES.done()); // 0 shows Bitwig's busy animation
    }

    /** Makes no more takes. Those that have arrived stay. */
    private static void stopMaking() {
        if (TAKES.count() == 0) {
            haltAndRefresh();
            return;
        }
        if (engine != null) {
            engine.cancel();
        }
        TAKES.stop();
        showProgress();
        refreshBlocks();
    }

    /** Looks in every few seconds: an engine that has said nothing for a minute is stuck, and is ended. */
    private static void watch(int id) {
        CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS).execute(() -> later("watching the engine", () -> {
            if (!TAKES.isCurrent(id) || !TAKES.isMaking()) {
                return;
            }
            if (System.nanoTime() - heard < SILENCE) {
                watch(id);
                return;
            }
            endEngine();
            stopMaking();
            toast("the note engine said nothing for a minute and was stopped; Generate starts it again");
        }));
    }

    // The engine.

    private static void send(Wire.Request request, List<String> notices) {
        if (engine == null) {
            openThenSend(request, notices);
            return;
        }
        engine.send(request);
        if (!engineReady) {
            notices.add(STARTING);
        }
        if (!notices.isEmpty()) {
            toast(String.join("; ", notices)); // one, as Bitwig shows only the newest
        }
    }

    /** Reads the config file on a thread of its own: a path on a drive that is away can take long to answer. */
    private static void openThenSend(Wire.Request request, List<String> notices) {
        boolean trained = GenerateSettings.trainedModel();
        Thread thread = new Thread(() -> guarded("reading the config file", () -> {
            List<String> command;
            try {
                command = EngineSetup.command(EngineSetup.CONFIG, trained);
            } catch (IOException e) {
                later("the config file", () -> {
                    if (TAKES.isCurrent(request.id())) {
                        haltAndRefresh();
                        toast(e.getMessage());
                    }
                });
                return;
            }
            later("starting the engine", () -> {
                if (!TAKES.isCurrent(request.id())) {
                    return; // ended, or asked again, meanwhile
                }
                if (engine == null) {
                    int number = ++engineNumber;
                    engine = new EngineClient(command, EngineSetup.ENVIRONMENT, EngineSetup.LOG,
                            reply -> {
                                heard = System.nanoTime(); // here, as Bitwig may be busy for long
                                later("a reply", () -> replied(reply, number));
                            });
                }
                send(request, notices);
            });
        }), "note-generator-setup");
        thread.setDaemon(true);
        thread.start();
    }

    /** The model setting changed: the next Generate starts the engine anew. */
    static void closeEngine() {
        haltAndRefresh();
        endEngine();
    }

    private static void endEngine() {
        engineNumber++;
        engineReady = false;
        if (engine != null) {
            EngineClient closing = engine;
            engine = null;
            closing.close();
        }
    }

    private static void replied(Reply reply, int number) {
        if (number != engineNumber) {
            return;
        }
        if (reply.isProgress()) {
            if (TAKES.advance(reply)) {
                showProgress();
                long now = System.nanoTime();
                if (now - refreshed > TimeUnit.MILLISECONDS.toNanos(250)) {
                    refreshed = now;
                    refreshBlocks();
                }
            }
            return;
        }
        if (reply.ready()) {
            if (engineReady && !TAKES.isIdle()) {
                toast(STARTING); // it had ended unnoticed between requests, and this one started it again
            }
            engineReady = true;
            showProgress();
            return;
        }
        if (reply.error() != null) {
            if (reply.error().startsWith(STOPPED)) {
                engineReady = false; // the next request starts it again
            }
            if (TAKES.fail(reply) && TAKES.once(Notice.ERROR)) {
                toast(reply.error());
            }
            showProgress();
            refreshBlocks(); // which take is being made
            return;
        }
        if (TAKES.add(reply)) {
            lastClip = new WeakReference<>(clip.bitwigClip());
            lastGuide = guide == null ? null : data(guide);
            lastChannel = channel;
            showProgress();
            refreshBlocks();
            if (!takeOnScreen()) { // the first, or those before could not be drawn
                TAKES.show(TAKES.count() - 1);
                showTake();
            }
        }
    }

    // The preview.

    /** The shown take, in place of what was on screen. A failure is told once per request. */
    private static void showTake() {
        if (waitsForDrag()) {
            return;
        }
        try {
            draw();
        } catch (Throwable t) {
            log("showing a take failed", t);
            if (TAKES.once(Notice.NOT_DRAWN)) {
                toast(t instanceof Refused ? t.getMessage() : "a take can't be shown, see Bitwig's log");
            }
        }
    }

    /** While a value is dragged in the Inspector its preview must stay (see BitwigDrags): asks again shortly. */
    private static boolean waitsForDrag() {
        if (TAKES.isIdle() || !reads("Bitwig's own preview", () -> BitwigDrags.isDraggingValue(clip))) {
            return false;
        }
        if (!dragAwaited) {
            dragAwaited = true;
            CompletableFuture.delayedExecutor(200, TimeUnit.MILLISECONDS).execute(() -> later("showing a take", () -> {
                dragAwaited = false;
                if (!TAKES.isIdle()) {
                    showTake();
                }
            }));
        }
        return true;
    }

    /** Bitwig is about to look for a preview of its own (see BitwigDrags). Called at every step of its drags. */
    static void bitwigDrags() {
        if (preview == null) {
            return;
        }
        try {
            haltAndRefresh();
        } catch (Throwable t) {
            log("ending the preview before a drag failed", t);
        }
    }

    /** Only from an event of its own: Bitwig takes no preview inside others. */
    private static void draw() {
        endPreview();
        List<NoteData> notes = TAKES.shown();
        if (notes.isEmpty()) {
            return; // ended meanwhile
        }
        Edit edit = PianoRoll.edit("Generate Notes");
        if (guide != null) {
            edit.remove(guide); // first: a new note on its key would cut it
        }
        for (NoteData note : notes) {
            edit.add(clip, channel, note.key(), note.start(), note.length(), note.velocity(), null); // null: the selection stays
        }
        Preview shown = edit.preview(true, true, GenerateSettings.playPreview());
        preview = shown;
        previewed = edit;
        shown.onEnded(() -> guarded("the preview's end", () -> endedElsewhere(shown)));
        refreshBlocks();
        STRIPES.show(shown.drawn());
        // Besides taking the guide away the plan only adds, so what else it changes are notes of the same pitch that
        // Apply cuts. The preview leaves them whole.
        if (!shown.removed().containsAll(shown.changed()) && TAKES.once(Notice.CUTS)) {
            toast("Apply will shorten or replace notes already there");
        }
    }

    /** Take was changed. Flipping quickly: the latest wins. */
    private static void flip(Object panel, int place) {
        if (!isOurs(panel)) {
            return;
        }
        TAKES.show(place);
        if (!previewPosted) {
            previewPosted = true;
            PianoRoll.later(() -> {
                previewPosted = false;
                guarded("showing a take", GenerateUi::showTake);
            });
        }
    }

    /**
     * Whether the panel shows the notes the request was asked on. The request and its preview outlive a change of
     * project, and a closed project's preview may still say it is shown, so only this keeps Take and Apply off the
     * block of another project. What can't be read isn't ours.
     */
    private static boolean isOurs(Object panel) {
        return !TAKES.isIdle() && reads("the block's notes",
                () -> Song.showsNotes(panel) && TAKES.isAskedOn(PianoRoll.selection(panel).notes()));
    }

    private static boolean takeOnScreen() {
        return preview != null && preview.isShown();
    }

    private static void apply(Object panel) {
        if (!takeOnScreen()) {
            return;
        }
        if (!isOurs(panel)) {
            haltAndRefresh();
            toast("nothing applied, other notes are selected here");
            return;
        }
        Edit onScreen = previewed;
        boolean guided = guide != null;
        haltAndRefresh();
        onScreen.apply();
        if (guided) { // the guide is gone: the last note is melody again
            VALUES.guide = 0;
            refreshBlocks();
        }
    }

    /** Bitwig ended the preview: its own preview or edit, a change, Undo or Redo. This runs inside what ended it. */
    private static void endedElsewhere(Preview shown) {
        if (preview != shown) {
            return;
        }
        preview = null;
        previewed = null;
        TAKES.clear();
        STRIPES.clear();
        later("the preview's end", () -> {
            if (TAKES.isIdle()) { // not asked again meanwhile
                haltAndRefresh();
            }
        });
    }

    private static void endPreview() {
        STRIPES.clear();
        previewed = null;
        if (preview != null) {
            Preview ending = preview;
            preview = null;
            ending.end();
        }
    }

    /** No request, no preview, nothing listening. */
    private static void halt() {
        TAKES.clear();
        if (engine != null) {
            engine.cancel(); // does nothing when all takes have come
        }
        clip = null;
        guide = null;
        showProgress(); // its end
        if (selectionWatch != null) {
            selectionWatch.stop();
            selectionWatch = null;
        }
        if (changeWatch != null) {
            changeWatch.stop();
            changeWatch = null;
        }
        endPreview();
    }

    /** An edit or another selection. Said only when the user is still waiting: a preview is seen to go. */
    private static void endedByUser(String why) {
        boolean waiting = TAKES.isWaiting();
        haltAndRefresh();
        if (waiting) {
            toast(why);
        }
    }

    private static void haltAndRefresh() {
        refreshBlocks();
        halt();
    }

    // The block.

    @Override
    public void declare(Blocks blocks) {
        blocks.block("generate", "Generate")
              .in(Context.NOTE)
              .top() // at the bottom it is below Bitwig's blocks, out of sight
              .content(context -> {
                  built.removeIf(block -> block.get() == null);
                  built.add(new WeakReference<>(context));
                  return Rows.column(
                          Rows.choice(context, "Guide", Values.GUIDES, () -> VALUES.guide,
                                  value -> changed(() -> VALUES.guide = value)).row(),
                          Rows.number(context, "Follow", 0, 100, Values.FOLLOW, " %", false, () -> VALUES.follow,
                                  value -> changed(() -> VALUES.follow = (int) value), VALUES::leads),
                          Rows.steps(context, "Length", Values.LENGTHS, Values.LENGTH, () -> VALUES.length,
                                  value -> changed(() -> VALUES.length = value), () -> !VALUES.guided()),
                          Rows.number(context, "Variety", 0, 100, Values.VARIETY, " %", false, () -> VALUES.variety,
                                  value -> changed(() -> VALUES.variety = (int) value)),
                          Rows.steps(context, "Max Jump", Values.JUMPS, Values.MAX_JUMP, () -> VALUES.maxJump,
                                  value -> changed(() -> VALUES.maxJump = value)),
                          Rows.choice(context, "In Key", Values.OFF_ON, () -> VALUES.inKey,
                                  value -> changed(() -> VALUES.inKey = value)).row(),
                          Rows.choice(context, "Shape", Values.SHAPES, () -> VALUES.shape,
                                  value -> changed(() -> VALUES.shape = value), () -> !VALUES.guided()).row(),
                          Rows.choice(context, "Model", MODELS, () -> GenerateSettings.trainedModel() ? 1 : 0,
                                  value -> GenerateSettings.setTrainedModel(value == 1)).row(),
                          Rows.button(context, "Generate",
                                  () -> guarded("Generate", () -> generateFrom(context.panel())),
                                  () -> hasNotes(context.panel())),
                          Rows.text(context, "Takes", TAKES::progress),
                          Rows.number(context, "Take", 1, Values.TAKES, 1, "", false, () -> TAKES.place() + 1,
                                  value -> guarded("Take", () -> flip(context.panel(), (int) value - 1)),
                                  () -> TAKES.count() > 0 && isOurs(context.panel())),
                          Rows.button(context, "Apply", () -> guarded("Apply", () -> apply(context.panel())),
                                  () -> takeOnScreen() && isOurs(context.panel())),
                          Rows.button(context, "Show Last Takes",
                                  () -> guarded("Show Last Takes", () -> showLastFrom(context.panel())),
                                  () -> hasLastTakes(context.panel())));
              });
    }

    /** The button. A panel that shows no notes itself could give those of another project's editor. */
    private static void generateFrom(Object panel) {
        if (!Song.showsNotes(panel)) {
            throw new Refused("select notes first");
        }
        generate(panel, false);
    }

    private static void showLastFrom(Object panel) {
        if (!Song.showsNotes(panel)) {
            throw new Refused("select notes first");
        }
        showLastTakes(panel);
    }

    private static boolean hasLastTakes(Object panel) {
        return TAKES.hasLast() && reads("the last takes' clip",
                () -> Song.showsNotes(panel) && isLastClip(PianoRoll.selection(panel).notes()));
    }

    /** The user changed a value: the takes were made with another. */
    private static void changed(Runnable set) {
        guarded("a changed value", () -> {
            set.run();
            haltAndRefresh();
        });
    }

    private static boolean hasNotes(Object panel) {
        return reads("the selected notes", () -> !PianoRoll.selection(panel).notes().isEmpty());
    }

    /** False also when it can't be read. Refused is an ordinary answer (nothing selected); the rest is logged, once each. */
    private static boolean reads(String what, BooleanSupplier ask) {
        try {
            return ask.getAsBoolean();
        } catch (Refused e) {
            return false;
        } catch (Throwable t) {
            if (unreadable.add(what)) { // asked at every refresh
                log(what + " can't be read", t);
            }
            return false;
        }
    }

    /** Reads every block's rows again, once the event being handled is finished. */
    private static void refreshBlocks() {
        later("refreshing the block", () -> {
            built.removeIf(block -> block.get() == null);
            for (WeakReference<BlockContext> block : built) {
                BlockContext context = block.get();
                if (context != null) {
                    Rows.refresh(context);
                }
            }
        });
    }

    // Nothing thrown here reaches Bitwig.

    static void later(String what, Runnable task) {
        PianoRoll.later(() -> guarded(what, task));
    }

    static void guarded(String what, Runnable task) {
        try {
            task.run();
        } catch (Refused e) {
            toast(e.getMessage());
        } catch (Throwable t) {
            log(what + " failed", t);
            toast("something went wrong, see Bitwig's log");
        }
    }

    /** What can't be read is logged, and the request goes on with otherwise. */
    private static <T> T read(String what, Supplier<T> get, T otherwise) {
        try {
            return get.get();
        } catch (Throwable t) {
            log(what + " can't be read", t);
            return otherwise;
        }
    }

    private static void toast(String text) {
        try {
            Notifications.toast("Generate: " + text);
        } catch (Throwable t) {
            log("a message could not be shown: " + text, t);
        }
    }

    private static void log(String text, Throwable t) {
        try {
            MOD.log(text, t);
        } catch (Throwable ignored) {
            // nothing more to do
        }
    }
}
