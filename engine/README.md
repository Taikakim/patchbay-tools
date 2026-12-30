<!-- Owner: GHOST-NOTE (created 2026-12-30) -->
# The note engine

Continues a melody with the [Orpheus Music Transformer](https://huggingface.co/asigalov61/Orpheus-Music-Transformer), on the processor.

    melody-engine --model MODEL.gguf [--threads N]

`N` is half the processor's threads, at most 8, unless you set it. The program runs at low priority, and its threads sleep while they wait.

| File | What is in it |
|---|---|
| `src/model.cpp` | the network, on ggml, with an attention cache |
| `src/melody.cpp` | the melody rules: grid, range, key, jumps, guide. Knows nothing of the network |
| `src/request.h`, `src/main.cpp` | the protocol |
| `tools/convert.py` | the original checkpoint, or it and an adapter, to a model file |
| `tests/` | `melody-tests` needs no model, `test_engine.py` does |

## Protocol

One JSON object per line. It says `{"ready": true}` when it can be asked. Closing its input ends it, after it has answered what was asked.

    {"id": 1, "task": "continue", "tempo": 140, "length_beats": 16, "takes": 4, "variety": 50, "seed": 7,
     "notes": [{"start": 0, "length": 0.5, "key": 60, "velocity": 0.8}],
     "key": {"root": 9, "scale": [0, 2, 3, 5, 7, 8, 10]}, "in_key": true,
     "max_jump": 7, "range": null, "shape": "free"}

(One line in reality.) Times are in beats, at most 10 million from 0; `velocity` is 0 to 1, `range` is `[low, high]` as MIDI notes, `shape` is `free`, `rise`, `fall` or `arch`. `key`, `max_jump` and `range` may be `null`. The last 64 beats of `notes` are read, and at most about 1,300 notes. These may be left out:

| Field | What it does |
|---|---|
| `guide` | `[[beat, pitch], …]`, a direction to follow. The new notes fill its time; `length_beats` and `shape` don't count |
| `follow` | 0 to 100, how closely to keep to the guide or shape; 25 if left out |
| `progress` | `true`: also says how far a take is |

Replies:

    {"id": 1, "take": 0, "takes": 4, "progress": 0.25}
    {"id": 1, "take": 0, "takes": 4, "notes": [{"start": 4.0, "length": 0.5, "key": 63, "velocity": 0.8}]}
    {"id": 1, "take": 1, "takes": 4, "error": "No notes came back; try more variety or a wider range"}
    {"id": 1, "error": "Generating failed (see the engine log)"}

A newer request, or `{"cancel": true}`, stops the running one, and nothing more is said about it. The same request with the same seed usually gives the same notes, but not always: tiny rounding differences can tip a close choice.

## How close it is to the original

Measured on 10 melodies, about 650 choices the model made in each run, against PyTorch at full precision:

| | Average distance (KL, nats) | Same first choice |
|---|---|---|
| this program, 16-bit model file | under 0.00001 | 100 % |
| this program, 8-bit model file (the one we ship) | 0.0003 | 99.1 % |
| PyTorch at 16 bits (bfloat16) | 0.0005 | 98.8 % |

On a Ryzen 9 9900X with 8 threads a note takes about 32 ms and the program uses 0.6 GB of memory.
