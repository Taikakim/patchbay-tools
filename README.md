<!-- Owner: GHOST-NOTE (created 2026-12-30) -->
# Patchbay tools

Mods for Bitwig Studio, loaded with [Patchbay](https://github.com/shaboogen-dev/Patchbay).

| Mod | What it does |
|---|---|
| [Piano Roll: Generate](mods/sao-note-generator/README.md) | Continues the melody you have selected. Up to four takes, heard in place; draw the direction with a note's pitch curve |
| [Stem Export by Plan](mods/sao-stem-export/README.md) | Exports every stem of a song in one go, with the effects of its groups and sends |

They are for Bitwig 6.0 to 6.1.10 on Linux and Windows. Patchbay mods use Bitwig's internals, which change with every version, so save your work before you load one, and try it on a copy of a project first.

| | Tried in Bitwig | Checked outside Bitwig only |
|---|---|---|
| Linux | 6.0.11, with earlier versions of these mods | 6.0.11 and 6.1.4 with these versions |
| Windows | **not yet** | 6.0.11 with the mods; the melody program under Wine |

"Checked" means that Patchbay could prepare the mods for that Bitwig without an error. For the other versions we checked only that everything the mods use exists there. If you try them on Windows, expect surprises.

The melodies are written on your own computer, by a small program that runs on the processor. No data is sent out.

## The model is Orpheus

The melodies come from **[Orpheus Music Transformer](https://huggingface.co/asigalov61/Orpheus-Music-Transformer)**, made and trained by **[asigalov61](https://huggingface.co/asigalov61)** (Project Los Angeles / Tegridy Code) and shared under the Apache 2.0 licence. We did not train it. All its musical knowledge is their work: please visit their page, which also has larger models, live demos and the training code.

What we made is the part around it: the mod, the program that runs the model without Python, and the rules for key, range, jumps and direction. The model file the installer downloads is their medium model, `Orpheus_Music_Transformer_Trained_Model_128497_steps_0.6934_loss_0.7927_acc.pth`, converted to another file format and compressed to 8 bits, with nothing else changed.

## Install

You need Bitwig 6.0 or later, a 64-bit Intel or AMD processor, about 1 GB of memory and 1 GB of disk. The ready-made program needs Windows 10 or later, or a Linux from about 2024 or later (glibc 2.38: Ubuntu 24.04, Fedora 39, Debian 13, or any rolling one).

**1. Get Patchbay.** Follow [its own guide](https://github.com/shaboogen-dev/Patchbay) until it starts and finds your Bitwig.

**2. Install the melody program** (only for Generate).

*On Windows:* download `melody-engine-…-windows-x64.zip` from this repository's [Releases](https://github.com/Taikakim/patchbay-tools/releases) page. Right-click it, choose **Extract All**, and double-click `install.cmd` in the new folder. Windows may warn that it does not know the program, because it isn't signed: **More info > Run anyway**.

*On Linux,* in a terminal:

    git clone https://github.com/Taikakim/patchbay-tools
    cd patchbay-tools
    ./install.sh

Either way the model (510 MB) is downloaded and checked, and one test melody is written. It ends with "The note engine works". On an older Linux, `./install.sh --build` compiles the program instead; that needs git, cmake and a C++ compiler.

**3. Add the mods.** Download the ZIP files of the mods from this repository's Releases page. Save your project and quit Bitwig. In Patchbay: **Mods > Add Mod…**, choose a ZIP, tick it, and click **Load**. The frameworks Generate needs are ticked with it. The first start can take a minute.

**4. Try it.** Open a clip with a short melody and select its notes. In the Inspector, press **Generate** in the block at the top. After a few seconds striped notes appear after your melody: press play. **Apply** keeps them, clicking away drops them.

### If something is wrong

| What you see | What to do |
|---|---|
| No Generate block in the Inspector | Select notes, not a time range. If it is still missing, see Bitwig's log, `BitwigStudio.log` (on Linux in `~/.BitwigStudio/log/`) |
| "the file … is missing: run the installer" | Step 2 has not finished; run it again |
| "The note engine stopped" | See `.config/sao/note_engine.log` in your home folder |
| `install.sh` stops with `GLIBC_… not found` in its log | Run `./install.sh --build` |

### Remove it

Quit Bitwig, untick the mod in Patchbay and click **Load**. The program and model are in `~/.local/share/patchbay-tools` (Windows: `%LOCALAPPDATA%\patchbay-tools`), the settings in `.config/sao` in your home folder: delete those folders if nothing else of yours is in them.

## A model of your own

Generate can use a second model, chosen with **Model: My melodies**. If you have trained a LoRA adapter for the Orpheus medium model (`Orpheus_Music_Transformer_Trained_Model_128497…pth`), make a model file from it and install it. No trainer is included, and the adapter must be in the simple format described at the top of `engine/tools/convert.py`; files from PEFT are not. This step needs Python with torch, numpy and gguf:

    python engine/tools/convert.py ORPHEUS.pth mine.gguf --adapter ADAPTER.pt
    ./install.sh --own-model mine.gguf        (Windows: install.cmd -OwnModel mine.gguf)

The file is used where it is, so keep it there.

## Build it yourself

- **The program:** `./install.sh --build`. Its tests: `python3 engine/tests/test_engine.py PROGRAM MODEL.gguf`. How it works and what it says: [engine/README.md](engine/README.md).
- **The mods:** put, or link, a folder from `mods/` into the `Mods` folder of a Patchbay workspace, then run `python3 tools/build_mod.py sao-note-generator --out ../out` in its `BML` folder. Raise the version in `mod.json` first: it does not overwrite a ZIP.
- **A release:** `./package.sh MODEL.gguf` puts the program and the model in `dist/` and their checksums in `install.sha256`. With mingw-w64 installed it makes the Windows ZIP too.

## Licence

Our own code is MIT, see [LICENSE](LICENSE). The model is Orpheus Music Transformer by asigalov61, under Apache 2.0. The libraries, and the mod our stem export is based on, are by others too: [NOTICE.md](NOTICE.md).
