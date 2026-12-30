package com.sao.mods.stemexport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;

/** The mod's files under ~/.config/sao/. */
final class Files2 {
    static final Path DIR = Path.of(System.getProperty("user.home"), ".config", "sao");
    static final Path PLAN = DIR.resolve("stem_plan.tsv");
    static final Path CENSUS = DIR.resolve("stem_census.tsv");
    static final Path LOG = DIR.resolve("stem_export.log");

    private Files2() {
    }

    static void log(String line) {
        try {
            Files.createDirectories(DIR);
            Files.writeString(LOG, LocalTime.now().withNano(0) + " " + line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // logging is a courtesy
        }
        StemExport.MOD.log(line);
    }
}
