// Owner: GHOST-NOTE (created 2026-12-29)
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import sao.notegen.EngineSetup;
import sao.notegen.Guide;
import sao.notegen.Values;
import sao.notegen.Wire;
import sao.notegen.Wire.NoteData;

/** The request made from the block's values, and the engine's command made from the config file. */
public class ValuesTest {
    static final List<NoteData> NOTES = List.of(new NoteData(5, 1.5, 62, 0.7), new NoteData(4, 1, 60, 0.8));

    public static void main(String[] args) throws Exception {
        var values = new Values();
        var key = new Wire.Key(2, new int[] {0, 2, 3});
        var r = values.request(7, NOTES, 137.5, key, 99);
        check(r.id() == 7 && r.tempo() == 137.5 && r.key() == key && r.seed() == 99, r);
        check(r.lengthBeats() == 16 && r.takes() == 4 && r.variety() == 50 && r.maxJump() == null, "defaults: " + r);
        check(r.inKey() && r.shape().equals("free") && r.range() == null, "defaults: " + r);
        check(r.notes().get(0).start() == 4 && r.notes().get(1).start() == 5, "in time order");

        values.length = 3;
        values.variety = 80;
        values.maxJump = 12;
        values.inKey = 0;
        values.shape = 3;
        r = values.request(8, NOTES, 120, null, 0);
        check(r.lengthBeats() == 32 && r.variety() == 80 && r.maxJump() == 12 && !r.inKey(), r);
        check(r.shape().equals("arch") && r.key() == null, r);
        check(Values.LENGTHS[3].equals("8 bars") && Values.JUMPS[12].equals("12 st") && Values.JUMPS.length == 13, "labels");

        values.length = 0;                                       // 4 beats from the end at 6.5
        r = values.request(9, NOTES, 120, null, 0);
        check(!Values.passesEnd(r, 10.5) && Values.passesEnd(r, 10), "clip end");
        check(!Values.passesEnd(r, Double.NaN), "an unknown clip end");
        for (double length : new double[] {0.1, 0.27}) {         // from the bar line at 4, not from 3.85 or 4.02
            r = values.request(9, List.of(new NoteData(3.75, length, 60, 0.8)), 120, null, 0);
            check(!Values.passesEnd(r, 8) && Values.passesEnd(r, 7.9), "the length counts from the bar line");
        }

        r = values.request(10, NOTES, 120, null, 0);             // In Key is off here: the key isn't missed
        check(Values.notices(r, true, 99).isEmpty() && Values.notices(r, true, Double.NaN).isEmpty(), "nothing to tell");
        values.inKey = 1;
        check(Values.notices(values.request(11, NOTES, 120, new Wire.Key(0, new int[] {0, 2}), 0), true, 99).isEmpty(),
                "the key is known");
        r = values.request(12, NOTES, 120, null, 0);
        check(Values.notices(r, false, 5).equals(List.of("the tempo can't be read, using 120",
                "the key can't be read, so any note may come", "the notes run past the clip's end; to hear them all, make the clip longer and press Generate again")), Values.notices(r, false, 5));

        var outside = "some selected notes are outside the project's key; turn In Key off or set the key";
        r = values.request(13, NOTES, 120, new Wire.Key(10, new int[] {0, 2, 4}), 0);     // Bb, C, D: 60 and 62 are in
        check(Values.notices(r, true, 99).isEmpty(), "in a key whose root is above the notes");
        r = values.request(14, NOTES, 120, new Wire.Key(0, new int[] {0, 4, 7}), 0);      // 62 is out
        check(Values.notices(r, true, 99).equals(List.of(outside)), Values.notices(r, true, 99));
        values.inKey = 0;
        r = values.request(15, NOTES, 120, new Wire.Key(0, new int[] {0, 4, 7}), 0);
        check(Values.notices(r, true, 99).isEmpty(), "In Key is off");

        guides();
        config();
        System.out.println("ok");
    }

    static void guides() {
        var phrase = List.of(new NoteData(1, 1.1, 62, .7), new NoteData(0, 1, 60, .8));          // sounds until 2.1
        var values = new Values();
        check(values.guide == 0 && !values.guided(), "off at first");
        values.length = 0;
        values.follow = 70;
        var points = Guide.points(new NoteData(2, 6, 60, .8), List.of(new double[] {3, 5}, new double[] {6, -1.5}));
        var r = values.request(1, phrase, 120, null, 0, points);
        check(r.follow() == 70 && r.guide() == points && r.notes().size() == 2, "the guide isn't a note of the line");
        check(!Values.passesEnd(r, 8) && Values.passesEnd(r, 7.9), "a guide ends where it ends, whatever Length says");
        check(values.request(1, phrase, 120, null, 0).guide() == null, "none");

        same(points, 2, 65, 3, 65, 6, 58.5, 8, 58.5);
        same(Guide.points(new NoteData(4, 4, 60, .8), List.of()), 4, 60, 8, 60);                 // no curve: level
        // Points outside the note, as after a trim: cut where the note begins and ends.
        same(Guide.points(new NoteData(4, 4, 60, .8), List.of(new double[] {2, 0}, new double[] {10, 8})), 4, 62, 8, 66);
        same(Guide.points(new NoteData(4, 4, 60, .8), List.of(new double[] {5, 0}, new double[] {5, 12})), 4, 60, 5, 60, 5, 72, 8, 72);
        same(Guide.points(new NoteData(4, 4, 60, .8), List.of(new double[] {4, 1}, new double[] {8, 2})), 4, 61, 8, 62);
        same(Guide.points(new NoteData(4, 4, 60, .8), List.of(new double[] {1, 3}, new double[] {2, 7})), 4, 67, 8, 67);

        check(Guide.of(List.of(phrase.get(0), phrase.get(1), new NoteData(2, 8, 60, 1))) == 2, "the last, in any order");
        check(Guide.of(List.of(new NoteData(2.5, 8, 60, 1), phrase.get(0))) == 0, "the last, in any order");
        refuses(List.of(phrase.get(0), phrase.get(1), new NoteData(3, 0.9, 60, 1)), "the guide note is too short: make it at least a beat long");
        refuses(List.of(new NoteData(2, 8, 60, 1)), "select the notes to continue and, after them, the guide note");
        refuses(List.of(phrase.get(0), new NoteData(1.5, 8, 60, 1)), "the guide note must start after the other notes end");
        refuses(List.of(phrase.get(0), new NoteData(1, 8, 60, 1)), "the guide note must start after the other notes end");
    }

    static void same(List<double[]> points, double... numbers) {
        var got = points.stream().flatMapToDouble(java.util.Arrays::stream).toArray();
        check(java.util.Arrays.equals(got, numbers), java.util.Arrays.toString(got));
    }

    static void refuses(List<NoteData> notes, String why) {
        try {
            Guide.of(notes);
        } catch (IllegalArgumentException e) {
            check(e.getMessage().equals(why), e.getMessage());
            return;
        }
        throw new AssertionError("should refuse: " + why);
    }

    static void config() throws Exception {
        var dir = Files.createTempDirectory("notegen");
        var file = dir.resolve("note_generator.properties");
        fails(file, false, "missing");
        var python = Files.createFile(dir.resolve("python")).toString();
        var engine = Files.createFile(dir.resolve("engine.py")).toString();
        var lora = dir.resolve("lora.pt");
        Files.writeString(file, "python=" + python + " \nengine=" + engine + "\nlora=" + lora + "\n");
        check(EngineSetup.command(file, false).equals(List.of(python, "-u", engine)), "without the trained model");
        fails(file, true, lora.toString());                      // only asked for with the trained model
        Files.createFile(lora);
        check(EngineSetup.command(file, true).equals(List.of(python, "-u", engine, "--lora", lora.toString())), "with it");
        Files.writeString(file, "python=" + python + "\nengine=" + engine + "\nprogram=" + python + "\nmodel=" + engine + "\n");
        check(EngineSetup.command(file, false).equals(List.of(python, "--model", engine)), "the C++ engine comes first");
        fails(file, true, "own_model");                          // no model of one's own
        Files.writeString(file, Files.readString(file) + "own_model=" + lora + "\n");
        check(EngineSetup.command(file, true).equals(List.of(python, "--model", lora.toString())), "with one's own model");
        Files.writeString(file, "python=" + python + "\n");
        fails(file, false, "engine");
    }

    static void fails(Path file, boolean trained, String word) {
        try {
            EngineSetup.command(file, trained);
        } catch (IOException e) {
            check(e.getMessage().contains(word) && e.getMessage().contains(file.toString()), e.getMessage());
            return;
        }
        throw new AssertionError("should fail: " + word);
    }

    static void check(boolean ok, Object what) {
        if (!ok) throw new AssertionError(String.valueOf(what));
    }
}
