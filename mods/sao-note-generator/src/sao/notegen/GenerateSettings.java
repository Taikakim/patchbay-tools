// Owner: GHOST-NOTE (created 2026-12-29)
// Last edited: GHOST-NOTE 2026-12-30 — Original is the default model: the other needs a model of your own
package sao.notegen;

import bml.api.Bml;
import bml.preferences.Page;
import bml.preferences.PreferenceProvider;
import bml.preferences.Preferences;
import bml.preferences.Section;

/** The mod's section on the Settings > Mods page, and the model chosen in the block, kept between sessions. */
public final class GenerateSettings implements PreferenceProvider {
    private static final bml.api.Settings STORE = Bml.mod("sao-note-generator").settings();
    private static final String KEY_PLAY_PREVIEW = "play_preview";
    private static final String KEY_TRAINED_MODEL = "trained_model";

    private static volatile boolean playPreview = STORE.getBoolean(KEY_PLAY_PREVIEW, true);
    private static volatile boolean trainedModel = STORE.getBoolean(KEY_TRAINED_MODEL, false);

    /** The preview plays whenever the clip plays. Read for each new preview. */
    static boolean playPreview() {
        return playPreview;
    }

    /** The engine starts with the model trained on the user's own clips. Read when it starts. */
    static boolean trainedModel() {
        return trainedModel;
    }

    private static void setPlayPreview(boolean value) {
        playPreview = value;
        GenerateUi.guarded("saving a setting", () -> STORE.putBoolean(KEY_PLAY_PREVIEW, value));
    }

    static void setTrainedModel(boolean value) {
        if (value == trainedModel) {
            return;
        }
        trainedModel = value;
        GenerateUi.guarded("saving a setting", () -> STORE.putBoolean(KEY_TRAINED_MODEL, value));
        GenerateUi.later("changing the model", GenerateUi::closeEngine);
    }

    @Override
    public void declare(Preferences preferences) {
        Page mods = preferences.page("mods", "Mods"); // the page every mod shares: this exact ID
        Section section = preferences.section(mods, "sao-note-generator", "Generate");
        preferences.checkbox("play_preview", "Play the preview")
                   .in(section)
                   .value(GenerateSettings::playPreview, GenerateSettings::setPlayPreview);
    }
}
