// Owner: GHOST-NOTE (created 2026-12-29)
import java.util.List;
import java.util.Set;
import sao.notegen.Takes;
import sao.notegen.Takes.Notice;
import sao.notegen.Wire.NoteData;
import sao.notegen.Wire.Reply;

public class TakesTest {
    public static void main(String[] args) {
        var takes = new Takes();
        check(takes.shown().isEmpty() && takes.count() == 0, "nothing before a request");
        check(!takes.add(take(0, 0, 50)) && !takes.isCurrent(error(-1)), "no request, no reply");

        int old = takes.start(4, Set.of());
        int id = takes.start(4, Set.of());
        check(id != old, "a new id");
        check(takes.isCurrent(id) && !takes.isCurrent(old) && !takes.isIdle(), "the new request is current");
        check(!takes.add(take(old, 0, 60)) && takes.count() == 0 && takes.shown().isEmpty(), "an old id changes nothing");

        check(takes.add(take(id, 0, 61)) && key(takes) == 61 && takes.place() == 0, "the first take is shown at once");
        takes.show(2);
        check(key(takes) == 61 && takes.place() == 0, "take 2 isn't there yet");
        check(takes.add(take(id, 1, 62)) && key(takes) == 61, "a later take waits behind the shown one");
        takes.show(1);
        check(key(takes) == 62 && takes.place() == 1, "flipped while others are arriving");

        check(!takes.add(error(id)) && takes.count() == 2 && key(takes) == 62, "an error adds nothing");
        check(takes.isCurrent(error(id)) && takes.isCurrent(error(-1)) && !takes.isCurrent(error(old)), "whose error");
        check(takes.add(take(id, 3, 64)) && takes.count() == 3, "a take after a failed one still counts");
        takes.show(2);
        check(key(takes) == 64, "and follows without a gap");
        takes.show(-1);
        check(key(takes) == 64, "no take before the first");
        check(!takes.add(new Reply(false, id, 1, 4, List.of(), null)), "a take without notes");
        check(!takes.add(new Reply(true, -1, 0, 0, List.of(), null)), "ready isn't a take");

        takes.clear();
        check(!takes.add(take(id, 2, 63)) && takes.shown().isEmpty() && takes.count() == 0, "late after clear");
        check(!takes.isCurrent(error(id)) && !takes.isCurrent(error(-1)), "nobody waits after clear");
        check(takes.isIdle() && !takes.isCurrent(id) && !takes.isCurrent(0), "idle after clear");
        check(takes.start(4, Set.of()) != id, "ids are never used again");
        notices();
        askedOn();
        failures();
        progress();
        parts();
        lastTakes();
        System.out.println("ok");
    }

    /** Each once per request, and none without one. */
    static void notices() {
        var takes = new Takes();
        check(!takes.once(Notice.ERROR) && !takes.isWaiting(), "nothing to tell without a request");
        int id = takes.start(4, Set.of());
        check(takes.isWaiting(), "waiting for the first take");
        check(takes.once(Notice.NOT_DRAWN) && !takes.once(Notice.NOT_DRAWN), "once");
        check(takes.isWaiting() && takes.once(Notice.CUTS), "each kind by itself");
        check(takes.once(Notice.ERROR) && !takes.once(Notice.ERROR), "four takes can fail alike");
        check(!takes.isWaiting(), "the user knows already that it went wrong");
        takes.start(4, Set.of());
        check(takes.isWaiting() && takes.once(Notice.ERROR), "a new request starts over");
        id = takes.start(4, Set.of());
        takes.add(take(id, 0, 60));
        check(!takes.isWaiting(), "the first take is here");
        takes.clear();
        check(!takes.isWaiting() && !takes.once(Notice.CUTS), "ended");
    }

    /** A take without notes is told only when no take has any; an error that ends the request always. */
    static void failures() {
        var takes = new Takes();
        int id = takes.start(3, Set.of());
        check(!takes.fail(empty(id, 0)) && !takes.fail(empty(id, 1)) && takes.fail(empty(id, 2)), "all three are empty");
        id = takes.start(3, Set.of());
        check(!takes.fail(empty(id, 0)), "one of three");
        takes.add(new Reply(false, id, 1, 3, List.of(new NoteData(4, 1, 60, 0.8)), null));
        check(!takes.fail(empty(id, 2)), "the last is empty, but one has notes");
        check(!takes.fail(empty(id - 1, 2)) && !takes.fail(error(id - 1)), "another request's");
        check(takes.fail(error(id)) && takes.fail(error(-1)), "these end the request");
        takes.clear();
        check(!takes.fail(error(id)) && !takes.fail(error(-1)), "nobody asks");
    }

    static void progress() {
        var takes = new Takes();
        check(takes.progress().isEmpty(), "no request");
        int id = takes.start(4, Set.of());
        check(takes.progress().equals("making 1 of 4"), takes.progress());
        takes.add(take(id, 0, 60));
        check(takes.progress().equals("making 2 of 4"), takes.progress());
        takes.fail(empty(id, 1, 4));
        takes.add(take(id - 1, 0, 60));
        check(takes.progress().equals("making 3 of 4"), takes.progress());
        takes.add(take(id, 2, 60));
        takes.add(take(id, 3, 60));
        check(takes.progress().equals("3 ready"), takes.progress());
        id = takes.start(4, Set.of());
        takes.fail(error(id));
        check(takes.progress().isEmpty(), "ended without a take");
        id = takes.start(4, Set.of());
        takes.add(take(id, 0, 60));
        takes.fail(error(id));
        check(takes.progress().equals("1 ready"), "the engine stopped after one");
        takes.clear();
        check(takes.progress().isEmpty(), "ended");
    }

    /** How far the take being made is, and all of them together. */
    static void parts() {
        var takes = new Takes();
        check(!takes.advance(part(1, 0, .5)) && takes.done() == 0, "no request");
        int id = takes.start(4, Set.of());
        check(takes.done() == 0 && takes.advance(part(id, 0, .5)) && takes.done() == .125, "half of the first of four");
        check(takes.progress().equals("making 1 of 4, 50 %"), takes.progress());
        check(!takes.advance(part(id - 1, 0, .9)) && !takes.advance(part(id, 0, .4)) && takes.done() == .125, "old, or back");
        takes.add(take(id, 0, 60));
        check(takes.done() == .25 && takes.progress().equals("making 2 of 4"), "the second begins at nothing");
        check(!takes.advance(part(id, 0, .9)), "the first is over");
        takes.fail(empty(id, 1, 4));
        check(takes.done() == .5 && takes.isMaking(), "an empty take is done too");
        takes.add(take(id, 2, 60));
        takes.add(take(id, 3, 60));
        check(takes.done() == 1 && !takes.isMaking() && !takes.advance(part(id, 3, 1)), "all done");
        takes.clear();
        check(takes.done() == 0 && !takes.isMaking(), "ended");
        id = takes.start(4, Set.of());
        takes.add(take(id, 0, 60));
        takes.stop();
        check(!takes.isMaking() && !takes.isIdle() && takes.count() == 1 && takes.progress().equals("1 ready"), "stopped early");
        check(!takes.add(take(id, 1, 61)) && !takes.fail(empty(id, 1, 4)) && !takes.fail(error(id)) && !takes.isMaking()
                && takes.count() == 1, "a take that was on its way changes nothing");
        id = takes.start(4, Set.of());
        check(takes.add(take(id, 0, 60)) && takes.isMaking(), "a new request starts over");
    }

    /** Takes that went away with their preview come back, on whatever notes are selected then. */
    static void lastTakes() {
        var takes = new Takes();
        check(!takes.hasLast() && !takes.recall(Set.of("a")), "nothing to bring back");
        int id = takes.start(4, Set.of("a", "b"));
        takes.add(take(id, 0, 60));
        takes.add(take(id, 1, 62));
        takes.show(1);
        check(!takes.hasLast(), "these are still here");
        takes.clear();
        takes.clear();
        check(takes.hasLast() && takes.isIdle(), "kept, also when cleared twice");
        check(takes.recall(Set.of("a")) && takes.count() == 2 && key(takes) == 62, "back, at the take last seen");
        check(takes.isAskedOn(Set.of("a")) && !takes.isMaking() && !takes.isWaiting() && !takes.isIdle(), "complete");
        check(takes.progress().equals("2 ready") && !takes.isCurrent(id), takes.progress());
        check(!takes.add(take(id, 2, 63)) && takes.count() == 2, "the old request stays over");
        takes.show(0);
        takes.clear();
        check(takes.recall(Set.of("a")) && takes.place() == 0, "again");

        id = takes.start(4, Set.of("c"));
        takes.clear();
        check(takes.hasLast() && takes.recall(Set.of("a")) && key(takes) == 60, "a request without takes loses nothing");
        id = takes.start(4, Set.of("c"));
        takes.add(take(id, 0, 70));
        takes.clear();
        check(takes.recall(Set.of("c")) && takes.count() == 1 && key(takes) == 70, "only the newest are kept");
    }

    static Reply part(int id, int take, double part) {
        return new Reply(false, id, take, 4, List.of(), null, part);
    }

    static Reply empty(int id, int take) {
        return empty(id, take, 3);
    }

    static Reply empty(int id, int take, int takes) {
        return new Reply(false, id, take, takes, List.of(), "none");
    }

    static void askedOn() {
        var takes = new Takes();
        check(!takes.isAskedOn(Set.of()) && !takes.isAskedOn(Set.of("a")), "no request is asked on anything");
        takes.start(4, Set.of("a", "b"));
        check(takes.isAskedOn(List.of("b", "a", "a")), "the same notes, in any order, one of them twice");
        check(!takes.isAskedOn(List.of("a")) && !takes.isAskedOn(List.of("a", "b", "c")), "fewer or more");
        check(!takes.isAskedOn(List.of("c", "d")) && !takes.isAskedOn(List.of()), "others or none");
        takes.clear();
        check(!takes.isAskedOn(List.of("a", "b")) && !takes.isAskedOn(List.of()), "ended");
    }

    static Reply take(int id, int take, int key) {
        return new Reply(false, id, take, 4, List.of(new NoteData(4, 1, key, 0.8)), null);
    }

    static Reply error(int id) {
        return new Reply(false, id, 0, 0, List.of(), "no");
    }

    static int key(Takes takes) {
        return takes.shown().get(0).key();
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
