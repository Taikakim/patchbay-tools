#!/usr/bin/env python3
# Owner: GHOST-NOTE (created 2026-12-30)
"""The finished program with a real model: python3 test_engine.py MELODY-ENGINE MODEL.gguf. Needs only Python itself."""
import json
import subprocess
import sys
import time

PROGRAM = sys.argv[1:3]


def request(number, **changes):
    return {"id": number, "task": "continue", "tempo": 140, "key": {"root": 9, "scale": [0, 1, 4, 5, 7, 8, 10]}, "in_key": True,
            "notes": [{"start": i / 4, "length": .25, "key": k, "velocity": .8} for i, k in enumerate([57, 57, 58, 57, 61, 57, 58, 64] * 2)],
            "length_beats": 16, "takes": 2, "variety": 50, "max_jump": 7, "range": None, "shape": "free", "seed": 7, **changes}


class Engine:
    def __init__(self):
        self.started = time.time()
        self.process = subprocess.Popen([PROGRAM[0], "--model", PROGRAM[1]], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.DEVNULL, text=True)
        assert self.read() == {"ready": True}

    def send(self, message):
        self.process.stdin.write((message if type(message) is str else json.dumps(message)) + "\n")
        self.process.stdin.flush()

    def read(self):
        return json.loads(self.process.stdout.readline())


def main():
    engine = Engine()
    print(f"ready after {time.time() - engine.started:.1f} s")

    start = time.time()
    engine.send(request(1))
    takes = [engine.read() for _ in range(2)]
    seconds = time.time() - start
    count = sum(len(t["notes"]) for t in takes)
    print(f"2 takes of 4 bars, {count} notes: {seconds:.1f} s, {seconds / count * 1000:.0f} ms a note")
    assert [(t["id"], t["take"], t["takes"]) for t in takes] == [(1, 0, 2), (1, 1, 2)]
    for take in takes:
        assert all(4 <= n["start"] and n["start"] + n["length"] <= 20 + 1e-6 and 0 <= n["key"] <= 127 for n in take["notes"])
        assert all((n["key"] - 9) % 12 in (0, 1, 4, 5, 7, 8, 10) for n in take["notes"])
    engine.send(request(2))
    assert [engine.read()["notes"] for _ in range(2)] == [t["notes"] for t in takes], "the same seed gives the same takes"

    engine.send(request(3, progress=True, guide=[[5, 60], [13, 72]], follow=50))
    replies = [engine.read()]
    while replies[-1].get("take") != 1 or "progress" in replies[-1]:
        replies.append(engine.read())
    told = [r["progress"] for r in replies if "progress" in r]
    assert told and all(0 <= p <= 1 for p in told)
    assert all(5 <= n["start"] < 13 for r in replies for n in r.get("notes", []))

    engine.send(request(4, takes=4, length_beats=64))
    time.sleep(.3)
    start = time.time()
    engine.send(request(5, takes=1, length_beats=4))                      # the newer one replaces the running one
    assert engine.read()["id"] == 5
    engine.send(request(6, takes=4, length_beats=64))
    time.sleep(.3)
    engine.send({"cancel": True})
    engine.send("not a request")
    assert engine.read() == {"id": None, "error": "The request could not be read"}
    print(f"replaced, cancelled and answered again within {time.time() - start - .3:.1f} s")
    engine.send(request(7, notes=[]))
    assert engine.read() == {"id": 7, "error": "Select some notes first"}
    engine.send(request(8, range=[90, 60]))
    assert engine.read() == {"id": 8, "error": "Generating failed (see the engine log)"}
    crowd = [{"start": i / 50, "length": .1, "key": 40 + i % 50, "velocity": .5} for i in range(4000)]
    engine.send(request(20, notes=crowd))
    time.sleep(.3)
    start = time.time()
    engine.send(request(21, takes=1, length_beats=4))
    assert engine.read()["id"] == 21
    print(f"a crowded selection stopped, and the next answered, within {time.time() - start:.1f} s")
    assert time.time() - start < 6
    long = [{"start": i / 4, "length": .2, "key": 50 + i % 13, "velocity": .5} for i in range(2000)]
    engine.send(request(9, notes=long, takes=1, length_beats=4))
    assert engine.read()["notes"]

    with open(f"/proc/{engine.process.pid}/status") as f:
        print(next(line.strip() for line in f if line.startswith("VmHWM")))
    time.sleep(1)
    with open(f"/proc/{engine.process.pid}/stat") as f:
        ticks = f.read().split()[13:15]
    time.sleep(1)
    with open(f"/proc/{engine.process.pid}/stat") as f:
        idle = sum(map(int, f.read().split()[13:15])) - sum(map(int, ticks))
    assert idle <= 2, "it uses the processor while it waits"
    engine.send(request(10, takes=1, length_beats=4))
    engine.process.stdin.close()                                          # the end: queued work is answered, then it stops
    assert engine.read()["id"] == 10 and engine.process.wait(20) == 0

    engine = Engine()
    engine.send(request(11, takes=4, length_beats=64, progress=True))
    engine.process.stdout.close()                                         # nobody listens: it must not go on for long
    engine.process.wait(60)
    for arguments in ([], ["--model", "/no/such/file.gguf"], ["--model", sys.argv[0]]):
        bad = subprocess.run([PROGRAM[0], *arguments], input="", capture_output=True, text=True, timeout=60)
        assert bad.returncode in (1, 2) and bad.stderr and not bad.stdout
    print("all passed")


if __name__ == "__main__":
    main()
