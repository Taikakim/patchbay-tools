// Owner: GHOST-NOTE (created 2026-12-29)
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import sao.notegen.EngineClient;
import sao.notegen.Wire.NoteData;
import sao.notegen.Wire.Reply;
import sao.notegen.Wire.Request;

public class EngineClientTest {
    static final String STOPPED = "The note engine stopped (see note_engine.log)";
    static final List<String> FAKE = List.of("/usr/bin/python3", "-u", "test/fake_engine.py");
    static final LinkedBlockingQueue<Reply> replies = new LinkedBlockingQueue<>();

    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("notegen");
        var log = dir.resolve("logs/note_engine.log");           // the folder does not exist yet
        takesErrorsAndRestarts(log);
        replacedRequest(log);
        unreadableLine(log);
        closeIsSilent(dir.resolve("close.log"), 20);             // ends at the end of stdin
        closeIsSilent(dir.resolve("stuck.log"), 21);             // has to be stopped
        missingCommand(dir.resolve("missing.log"));
        sendNeverBlocks(dir.resolve("sleep.log"));
        lostStdoutIsReportedAtOnce(dir.resolve("closed.log"), false);
        lostStdoutIsReportedAtOnce(dir.resolve("replaced.log"), true);
        deafEngineIsKilled(dir.resolve("deaf.log"));
        failingHandlerKeepsReading(dir.resolve("handler.log"));
        environmentIsAdded(dir.resolve("env.log"));
        emptyTakeKeepsTheRequestOpen(dir.resolve("empty.log"));
        progressKeepsTheRequestOpen(dir.resolve("progress.log"));
        cancel(dir.resolve("cancel.log"));
        cancelNeverStartsOrBlocks(dir.resolve("cancel2.log"));
        System.out.println("ok");
    }

    static void takesErrorsAndRestarts(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(12));
        check(next().ready(), "ready first");
        var take = next();
        check(take.id() == 12 && take.take() == 0 && take.takes() == 1 && take.notes().size() == 1, take);
        client.send(request(13));
        stopped(13);
        quiet();
        client.send(request(14));
        check(next().ready(), "a new process");
        check(next().id() == 14, "14 works");
        client.send(request(13));                                // 14 had all its takes: only 13 is open
        stopped(13);
        quiet();
        client.close();
    }

    static void replacedRequest(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(20));                                // never answered
        client.send(request(13));
        check(next().ready(), "ready");
        stopped(13);
        quiet();                                                 // none for 20
        client.close();
    }

    static void unreadableLine(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(30));
        check(next().ready(), "ready");
        check(next().id() == 30, "the take after the bad line");
        check(Files.readString(log).contains("garbage"), "bad line logged");
        client.close();
    }

    static void closeIsSilent(Path log, int id) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(id));
        check(next().ready(), "ready");
        var engine = fake(log);
        var began = System.nanoTime();
        client.close();
        check(System.nanoTime() - began < 500_000_000L, "close does not block");
        engine.onExit().get(10, TimeUnit.SECONDS);
        quiet();
    }

    static void missingCommand(Path log) throws Exception {
        var client = new EngineClient(List.of("/no/such/engine"), Map.of(), log, replies::add);
        for (int id : new int[] {5, 6}) {                        // the next send tries again
            client.send(request(id));
            stopped(id);
        }
        quiet();
        client.close();
    }

    static void sendNeverBlocks(Path log) throws Exception {
        var client = new EngineClient(List.of("sleep", "30"), Map.of(), log, replies::add);
        var began = System.nanoTime();
        client.send(big(1));
        client.send(request(2));
        check(System.nanoTime() - began < 2_000_000_000L, "send blocked");
        var engine = ProcessHandle.current().children()
                .filter(p -> p.info().command().orElse("").endsWith("/sleep")
                        && List.of(p.info().arguments().orElse(new String[0])).equals(List.of("30")))
                .findAny().orElseThrow();
        client.close();
        engine.onExit().get(10, TimeUnit.SECONDS);              // stopped although the writer is stuck
        quiet();
    }

    static void lostStdoutIsReportedAtOnce(Path log, boolean replace) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(22));                                // closes stdout and stays
        check(next().ready(), "ready");
        var engine = fake(log);
        var error = replies.poll(1500, TimeUnit.MILLISECONDS);   // before the process has to be stopped
        check(error != null && error.id() == 22 && STOPPED.equals(error.error()), "late: " + error);
        if (replace) {
            client.send(request(14));
            check(next().ready(), "a new process");
            check(next().id() == 14, "14 works");
        }
        client.close();
        engine.onExit().get(10, TimeUnit.SECONDS);
        quiet();
    }

    static void deafEngineIsKilled(Path log) throws Exception {
        var deaf = new ArrayList<>(FAKE);
        deaf.add("deaf");                                        // ignores SIGTERM, never reads
        var client = new EngineClient(deaf, Map.of(), log, replies::add);
        client.send(big(1));
        check(next().ready(), "ready");
        var engine = fake(log);
        client.close();
        engine.onExit().get(8, TimeUnit.SECONDS);
        quiet();
    }

    static void failingHandlerKeepsReading(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, reply -> {
            replies.add(reply);
            if (reply.ready()) throw new AssertionError("handler failure");
        });
        client.send(request(15));
        check(next().ready(), "ready");
        check(next().id() == 15, "the take after the failure");
        check(Files.readString(log).contains("handler failure"), "failure logged");
        client.close();
    }

    static void environmentIsAdded(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of("NOTEGEN_TEST", "set", "LD_LIBRARY_PATH", "/bitwigs"), log, replies::add);
        client.send(request(16));
        check(next().ready(), "ready");
        check(next().id() == 16, "take");
        var written = Files.readString(log);
        check(written.contains("env set True None"), written);   // ours added, HOME kept, no LD_LIBRARY_PATH
        client.close();
    }

    static void emptyTakeKeepsTheRequestOpen(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(40));                                // take 0 of 2 is empty, then it exits
        check(next().ready(), "ready");
        var empty = next();
        check(empty.id() == 40 && empty.takes() == 2 && "none".equals(empty.error()), empty);
        stopped(40);
        client.send(request(41));                                // the last take is empty, then it exits
        check(next().ready(), "ready");
        check("none".equals(next().error()), "empty");
        quiet();                                                 // nobody waits any more
        client.send(request(42));                                // an error without a take, then it exits
        check(next().ready(), "ready");
        check("failed".equals(next().error()), "failed");
        quiet();
        client.close();
    }

    static void cancel(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(20));                                // never answered
        check(next().ready(), "ready");
        client.cancel();
        client.cancel();                                         // nothing is open: not sent again
        client.send(request(14));
        check(next().id() == 14, "the same engine goes on");
        client.cancel();                                         // it has all its takes: not sent
        client.send(request(15));
        check(next().id() == 15, "15");
        check(Files.readString(log).split("cancelled", -1).length == 2, Files.readString(log));
        client.send(request(20));
        client.cancel();
        client.close();
        quiet();
    }

    static void cancelNeverStartsOrBlocks(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.cancel();
        quiet();                                                 // no ready: nothing was started
        client.close();
        client.cancel();
        check(!Files.exists(log), "not even a log");
        var deaf = new ArrayList<>(FAKE);
        deaf.add("deaf");
        client = new EngineClient(deaf, Map.of(), log, replies::add);
        client.send(big(1));                                     // the writer is stuck in this one
        check(next().ready(), "ready");
        var engine = fake(log);
        var began = System.nanoTime();
        client.cancel();
        check(System.nanoTime() - began < 500_000_000L, "cancel blocked");
        client.close();
        engine.onExit().get(8, TimeUnit.SECONDS);
        quiet();
    }

    /** The fake engine's process, from the pid it writes to its log before ready. */
    static ProcessHandle fake(Path log) throws Exception {
        return ProcessHandle.of(Long.parseLong(Files.readString(log).split("\\s+")[1])).orElseThrow();
    }

    /** More than a pipe holds. */
    static Request big(int id) {
        var many = new ArrayList<>(Collections.nCopies(5000, new NoteData(0, 1, 60, 0.5)));
        return new Request(id, 120, many, null, 8, 1, 50, null, null, false, "free", 1, null, 50);
    }

    /** Progress on the last take isn't its end: an engine that dies then must still be told. */
    static void progressKeepsTheRequestOpen(Path log) throws Exception {
        var client = new EngineClient(FAKE, Map.of(), log, replies::add);
        client.send(request(43));
        check(next().ready(), "ready");
        check(next().isProgress(), "progress is passed on");
        stopped(43);
        quiet();
        client.close();
    }

    static Request request(int id) {
        return new Request(id, 120, List.of(new NoteData(0, 1, 60, 0.5)), null, 8, 1, 50, null, null, false, "free", 1, null, 50);
    }

    static Reply next() throws InterruptedException {
        var reply = replies.poll(10, TimeUnit.SECONDS);
        check(reply != null, "no reply in 10 s");
        return reply;
    }

    static void stopped(int id) throws InterruptedException {
        var reply = next();
        if (reply.ready()) reply = next();
        check(reply.id() == id && STOPPED.equals(reply.error()), reply);
    }

    static void quiet() throws InterruptedException {
        var reply = replies.poll(1, TimeUnit.SECONDS);
        check(reply == null, reply);
    }

    static void check(boolean ok, Object shown) {
        if (!ok) throw new AssertionError(String.valueOf(shown));
    }
}
