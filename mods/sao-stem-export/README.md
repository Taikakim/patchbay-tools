<!-- Owner: CONTINUITY (created 2026-12-22) -->
<!-- Last edited: GHOST-NOTE 2026-12-30: describes the automatic plan, for patchbay-tools -->
# Stem Export by Plan

Exports every stem of a song in one go, with the effects of its groups and sends. Export Audio into a folder whose name ends in `stems`, and the mod makes a plan from the open project and runs it pass by pass. Any other folder exports as Bitwig always does.

Based on **Export: Stems with Bus Effects** by kalifrn (MIT).

## What you get

| Folder | Files |
|---|---|
| the export folder | the mix, group outputs, effect tracks, and tracks outside groups |
| `ingroup/` | each track through its groups' effects |
| `wet/` | what each track, or its groups, sends to the effect tracks |

Each pad of a Drum Machine gets a pass of its own. Solos are put back at the end.

## Install

1. Add the mod in Patchbay, as in the [main guide](../../README.md#install).
2. For sends and drum pads, copy `controller/SAOStems.control.js` to `~/Bitwig Studio/Controller Scripts/SAO/`. In Bitwig: **Settings > Controllers > Add controller > SAO > SAO Stems**.
3. Export Audio, and choose a folder whose name ends in `stems`.

The export takes longer the more passes the song needs. Synths don't always sound identical between passes, so stems may not add up to the mix exactly.

## A plan of your own

When `~/.config/sao/stem_plan.tsv` exists, the next export runs that instead, and renames the file to `stem_plan.tsv.used`. One line per pass, separated by tabs:

    <solo track name, or - for none> TAB <track names separated by |> TAB <output paths separated by |>

`@master` is the master track; `name#2` is the second track with that name. If a name is missing or used twice, the plan is not run and Bitwig exports as usual.

## Files

- `~/.config/sao/stem_export.log`: what each export did
- `~/.config/sao/stem_census.tsv`: every track the mod saw

Written for Bitwig 6.1.4; Patchbay translates it for 6.0 to 6.1.10 on Linux and Windows. Tried in Bitwig on 6.0.11 for Linux only, in an earlier version.
