// Owner: GHOST-NOTE (created 2026-12-29)
import java.util.List;
import java.util.Locale;
import sao.notegen.Wire;
import sao.notegen.Wire.NoteData;
import sao.notegen.Wire.Reply;
import sao.notegen.Wire.Request;

public class WireTest {
    public static void main(String[] args) {
        Locale.setDefault(Locale.GERMANY);
        var notes = List.of(new NoteData(0.5, 1, 60, 0.8));
        var bare = Wire.write(new Request(7, 120, notes, null, 8, 2, 50, null, null, false, "free", 1, null, 50));
        check(bare.equals("{\"id\":7,\"task\":\"continue\",\"tempo\":120.0,"
                + "\"notes\":[{\"start\":0.5,\"length\":1.0,\"key\":60,\"velocity\":0.8}],\"context\":[],\"key\":null,"
                + "\"length_beats\":8.0,\"takes\":2,\"variety\":50.0,\"max_jump\":null,\"range\":null,"
                + "\"in_key\":false,\"shape\":\"free\",\"instrument\":null,\"seed\":1,\"guide\":null,\"follow\":50,\"progress\":true}"), bare);
        var full = Wire.write(new Request(8, 92.5, List.of(), new Wire.Key(2, new int[] {0, 2, 3}), 4, 1, 0, 5,
                new int[] {48, 72}, true, "arch", 9, List.of(new double[] {8, 60}, new double[] {12.5, 66.25}), 0));
        check(full.contains("\"notes\":[]") && full.contains("\"key\":{\"root\":2,\"scale\":[0,2,3]}")
                && full.contains("\"max_jump\":5,\"range\":[48,72],\"in_key\":true") && full.contains("92.5")
                && full.contains("\"guide\":[[8.0,60.0],[12.5,66.25]],\"follow\":0"), full);

        var two = Wire.read("{\"id\": 7, \"take\": 1, \"takes\": 4, \"notes\": ["
                + "{\"start\": 4.0, \"length\": 0.5, \"key\": 60, \"velocity\": 0.6}, "
                + "{\"start\": 4.5, \"length\": 1.5e-1, \"key\": 62, \"velocity\": 1}]}");
        check(two.equals(new Reply(false, 7, 1, 4,
                List.of(new NoteData(4, 0.5, 60, 0.6), new NoteData(4.5, 0.15, 62, 1)), null)), two);
        var error = Wire.read("{\"id\": 3, \"error\": \"No \\\"x\\\" \\\\ \\u00e4\\n\"}");
        check(error.equals(new Reply(false, 3, 0, 0, List.of(), "No \"x\" \\ \u00e4\n")), error);
        var empty = Wire.read("{\"id\": 3, \"take\": 1, \"takes\": 4, \"error\": \"none\"}");
        check(empty.equals(new Reply(false, 3, 1, 4, List.of(), "none")), empty);
        var ready = Wire.read("{\"ready\": true}");
        check(ready.equals(new Reply(true, -1, 0, 0, List.of(), null)), ready);
        var part = Wire.read("{\"id\": 7, \"take\": 3, \"takes\": 4, \"progress\": 0.4}");
        check(part.equals(new Reply(false, 7, 3, 4, List.of(), null, 0.4)) && part.isProgress(), part);
        check(!two.isProgress() && !ready.isProgress() && !empty.isProgress(), "takes, errors and ready are no progress");
        var unread = Wire.read("{\"id\": null, \"error\": \"The request could not be read\"}");
        check(unread.id() == -1 && unread.error() != null, unread);

        for (var bad : new String[] {"nonsense", "", "{", "[1]", "{}", "{\"ready\": true} x", "{\"id\": 1}",
                "{\"id\": 1, \"notes\": [1]}", "{\"id\": \"1\", \"error\": \"e\"}", "{\"error\": \"\\u12\"}",
                "{\"id\": 1, \"notes\": [{\"start\": 1}]}",
                "{\"id\": 1.5, \"error\": \"e\"}", "{\"id\": 1e10, \"error\": \"e\"}",
                "{\"take\": 0.5, \"error\": \"e\"}", "{\"id\": 1, \"progress\": \"half\"}",
                "{\"takes\": 2.5, \"error\": \"e\"}", note("1e999", "60"), note("1", "60.5"), "[".repeat(100000)}) {
            try {
                var got = Wire.read(bad);
                throw new AssertionError("read " + bad + " as " + got);
            } catch (IllegalArgumentException expected) {
                // unreadable
            }
        }
        System.out.println("ok");
    }

    static String note(String start, String key) {
        return "{\"id\": 1, \"notes\": [{\"start\": " + start + ", \"length\": 1, \"key\": " + key
                + ", \"velocity\": 1}]}";
    }

    static void check(boolean ok, Object shown) {
        if (!ok) throw new AssertionError(String.valueOf(shown));
    }
}
