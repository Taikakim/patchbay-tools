<!-- Owner: GHOST-NOTE (created 2026-12-29) -->
# Piano Roll: Generate

Continues a line you have started. Select notes, press **Generate**, and up to four different continuations appear after the last selected note, one at a time. Listen to them in place, keep one with **Apply**, or click away and nothing has changed.

The notes are written by a small program on this computer, on the processor, at low priority so that Bitwig comes first. Nothing is sent anywhere. It runs [Orpheus Music Transformer](https://huggingface.co/asigalov61/Orpheus-Music-Transformer) by asigalov61 (Apache 2.0).

Continuing notes and the guide note have been tried in Bitwig and work.

## Install

Follow the [main guide](../../README.md#install): it installs the program that writes the notes, its model, and this mod.

## Use it

1. In the piano roll, select the notes to continue. They must be in one clip, and a selected clip counts as all its notes. More notes give it more to go on; it reads up to the last 16 bars.
2. In the Inspector, press the button in the block **Generate**, at the top. The first time takes a little longer, while the program starts.
3. The first take appears as striped preview notes. Press play to hear it with the rest of the track.
4. Drag **Take** to hear the others. They arrive one after another, each a few seconds after the one before.
5. **Apply** writes the take you see into the clip. One Undo takes it out again.

Selecting other notes, dragging a clip's end, editing, Undo, Redo or changing a value in the block takes the preview away. Pressing **Generate** again asks for four new takes. Takes still being made are stopped. **Show Last Takes**, in the block and in the right-click menu, brings back those that were ready, until newer ones are made or Bitwig is closed. It works after Apply too: Undo first, then pick another take.

**Continue Notes** in the notes' right-click menu does the same as the button. You can give it a shortcut in Settings > Shortcuts.

If the block is missing although notes are selected, a time selection is active: Bitwig's Inspector shows that instead. Click a note, or use the right-click menu, which works either way.

While takes are being made, a bar in Bitwig's notifications shows how far they are. **Cancel** there makes no more and keeps those that are ready. If the program says nothing for a minute it is stopped, and a message says so.

### Draw where the melody goes

1. In the same clip, after the phrase, add one long note where the new melody should be. Its start and end are the melody's start and end. It must be at least a beat long.
2. Bend its pitch curve to the direction you want. Without a bend it means: stay around this height.
3. Select the phrase and the long note, and choose **Continue Along Last Note** in the right-click menu. Or set **Guide** to Last Note in the block and press **Generate**. The menu entry sets Guide too, so **Generate** then asks for four new takes along the same note.
4. Listen to the takes. The long note is hidden while a take shows. **Apply** writes the take and removes the long note, in one Undo step, and sets Guide back to Off.

**Follow** sets how closely the melody keeps to the curve.

| Row | What it does |
|---|---|
| Guide | Off: all selected notes are the melody. Last Note: the last one only shows the way |
| Follow | How closely to keep to the guide or the shape. 0 %: not at all. 50 %: about 2 semitones away on average. 100 %: about 1, and the takes are more alike. Off when there is nothing to follow |
| Length | How much to write, in bars of 4 beats, counted from the bar line nearest to the end of the last selected note, or from that end if no bar line is within a beat. Not used with a guide |
| Variety | Low stays with the most expected notes, high takes more chances |
| Max Jump | The largest step from one note to the next, in semitones. Off: any |
| In Key | On: only notes of the project's key. If a selected note is outside that key, a message says so: turn In Key off or set the key |
| Shape | Leans the line up, down, or up and back, over the whole length. Follow sets how strongly. Not used with a guide |
| Model | Original, or My melodies: a model of your own, if you have one (see Files). Changing it ends the preview, and the next Generate starts the program again |
| Generate | Asks for four takes, new ones each time |
| Takes | How far it is: the take being made, then how many are ready |
| Take | Which take you see and hear. A number that hasn't arrived yet does nothing |
| Apply | Writes the take you see into the clip |
| Show Last Takes | Brings back the takes that went away. Select any note of the same clip first |

New notes stay between 5 semitones below the lowest selected note and 7 above the highest, and all have the selection's middle velocity. With a guide the range widens to reach all of its curve. If the limits leave no note to choose, or only the same note again, Max Jump widens a semitone at a time, and if that does not help, In Key gives way.

In **Settings > Mods**, section **Generate**:

- **Play the preview:** off shows the takes without playing them.

## Good to know

- The new notes keep the selection's grid: 16ths, 8th triplets, 16th triplets or 32nds, the first of these that all selected notes start on. If none fits, the selection counts as played freely and the new notes aren't moved to a grid.
- Takes may repeat the selection, or each other, above all after a short figure that repeats itself. More Variety or a longer selection helps.
- If the new notes would pass the end of the clip, a message says so, and the takes are made anyway. Bitwig may not play the part past the end.
- Notes already in the clip after the selection stay. Where a new note lands on one of the same pitch, Apply shortens or replaces the old one. The preview shows the old note whole, and a message says so.
- Take and Apply work only while the notes you asked on are selected. In another project they are off.
- Of a very crowded selection, such as a dense drum clip, only about the last 1,300 notes are read.
- Curved lines in a guide's pitch curve are read as straight lines between their points.
- Pitch bends in the phrase aren't read, and new notes have none.
- With **Play the preview** off, the guide note still sounds.
- End the preview before exporting or bouncing: it may be included otherwise.

## Files

- `~/.config/sao/note_generator.properties`: where things are, one path each. `program` is the note engine, `model` the original model, `own_model` a model of your own (optional). Changes count from the next time the program starts.
- `~/.config/sao/note_engine.log`: what the program reports. Look here after "The note engine stopped".
- `~/.BitwigStudio/log/BitwigStudio.log`: errors of the block itself. Bitwig begins a new one at each start.

## What it does not do yet

- Only continues. It doesn't fill gaps, vary a line or write a harmony.
- Works on selected notes, not on clips selected in the arranger, and doesn't listen to the other tracks.
- Written for Bitwig 6.1.4; Patchbay translates it for 6.0 to 6.1.10 on Linux and Windows. Tried in Bitwig on 6.0.11 for Linux only, in an earlier version. After a Bitwig update it may be unavailable.

## For developers

Build: see the [main guide](../../README.md#build-it-yourself). `Song.java` and `BitwigDrags.java` hold everything that uses Bitwig's internal names. The rest that needs no Bitwig is tested, from this folder:

    J=/usr/lib/jvm/java-25-openjdk/bin    # the bin folder of a JDK 21 or later
    $J/javac --release 21 -d /tmp/notegen-test src/sao/notegen/{Wire,EngineClient,Takes,Values,Guide,EngineSetup}.java test/*.java
    for t in WireTest EngineClientTest TakesTest ValuesTest; do $J/java -cp /tmp/notegen-test $t; done
