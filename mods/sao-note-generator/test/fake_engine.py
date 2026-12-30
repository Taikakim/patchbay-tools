# Owner: GHOST-NOTE (created 2026-12-29)
"""Stand-in for note_engine.py in EngineClientTest: ready, then one take per request. The id picks a misbehaviour:
13 exits, 20 never answers, 21 never answers and ignores the end of stdin, 22 closes stdout and lingers, 30 writes an
unreadable line first, 40 and 41 send an empty take (the first, the last) and exit, 42 a failure and exits, 43 progress on its only take and exits. Started with "deaf" it ignores SIGTERM and never reads stdin."""
import json
import os
import signal
import sys
import time

print(f"pid {os.getpid()}", file=sys.stderr, flush=True)
print(f"env {os.environ.get('NOTEGEN_TEST')} {'HOME' in os.environ} {os.environ.get('LD_LIBRARY_PATH')}", file=sys.stderr, flush=True)
if "deaf" in sys.argv:
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
print(json.dumps({"ready": True}), flush=True)
if "deaf" in sys.argv:
    time.sleep(30)
    sys.exit()
for line in sys.stdin:
    req = json.loads(line)
    if "cancel" in req:
        print("cancelled", file=sys.stderr, flush=True)
        continue
    if req["id"] in (40, 41):
        print(json.dumps({"id": req["id"], "take": req["id"] - 40, "takes": 2, "error": "none"}), flush=True)
        sys.exit(1)
    if req["id"] == 42:
        print(json.dumps({"id": 42, "error": "failed"}), flush=True)
        sys.exit(1)
    if req["id"] == 43:
        print(json.dumps({"id": 43, "take": 0, "takes": 1, "progress": 0.5}), flush=True)
        sys.exit(1)
    if req["id"] == 13:
        sys.exit(1)
    if req["id"] == 21:
        time.sleep(60)
    if req["id"] == 22:
        os.close(1)
        time.sleep(30)
        os._exit(1)
    if req["id"] == 30:
        print("garbage", flush=True)
    if req["id"] not in (20, 21):
        note = {"start": 4.0, "length": 0.5, "key": 60, "velocity": 0.6}
        print(json.dumps({"id": req["id"], "take": 0, "takes": req["takes"], "notes": [note]}), flush=True)
