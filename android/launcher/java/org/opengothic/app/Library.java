package org.opengothic.app;

import android.content.Context;
import org.opengothic.launcher.R;

import java.io.File;
import java.util.Locale;

/** The games of the launcher, where each one lives and what Steam calls it. */
final class Library {
    static final class Game {
        /** Folder in the app's external files and the name written to game.txt for the engine. */
        final String folder;
        final String name;
        final String title;
        final int appId;
        final int gogId;
        /** Steam grants the license on request. */
        final boolean free;
        /** The branch to download on Steam and GOG, null for the default one. */
        final String branch;

        Game(String folder, String name, String title, int appId, int gogId, boolean free, String branch) {
            this.folder = folder;
            this.name = name;
            this.title = title;
            this.appId = appId;
            this.gogId = gogId;
            this.free = free;
            this.branch = branch;
        }
    }

    static final Game[] GAMES = {
        new Game("Gothic1", "Gothic", "Gothic", 65540, 1207658682, false, null),
        new Game("Gothic2", "Gothic II", "Gothic II: Gold Edition", 39510, 1207658718, false, null),
        // The last version before 2.0: the engine does not run 2.0 yet, and 2.0 does not load older saves
        new Game("Archolos", "Archolos", "The Chronicles of Myrtana: Archolos", 1467450, 1565201708, true, "v1.2.11"),
    };

    private Library() {
    }

    static Game byFolder(String folder) {
        for (Game g : GAMES) {
            if (g.folder.equals(folder)) return g;
        }
        return null;
    }

    static Game byApp(int appId) {
        for (Game g : GAMES) {
            if (g.appId == appId) return g;
        }
        return null;
    }

    static File root(Context context) {
        return context.getExternalFilesDir(null);
    }

    static boolean installed(File root, Game game) {
        return root != null && GameFiles.isInstallation(new File(root, game.folder));
    }

    /** Download in progress or paused; DepotDownloader resumes from it. */
    static File staging(File root, Game game) {
        return new File(root, game.folder + ".download");
    }

    /** Gothic II plays without the addon when the player chose it and Steam's Classic mod is in the game folder. */
    static boolean classic(File root, Game game) {
        return "Gothic2".equals(game.folder) && App.prefs().getBoolean("g2_classic", false)
                && root != null && !GameFiles.classicMods(new File(root, game.folder)).isEmpty();
    }

    /** Saves and settings; Gothic II without the addon keeps its own, as its saves do not load in Night of the Raven. */
    static String userFolder(File root, Game game) {
        return classic(root, game) ? "Gothic2Classic" : game.folder;
    }

    static File user(File root, Game game) {
        return new File(new File(root, "User"), userFolder(root, game));
    }

    /** Store language names (Steam names and GOG codes), shown in the language itself. */
    static String languageName(String code) {
        switch (code) {
            case "english":
            case "en":
            case "en-US": return "English";
            case "german":
            case "de":
            case "de-DE": return "Deutsch";
            case "polish":
            case "pl":
            case "pl-PL": return "Polski";
            case "russian":
            case "ru":
            case "ru-RU": return "Русский";
            case "french":
            case "fr":
            case "fr-FR": return "Français";
            case "italian":
            case "it":
            case "it-IT": return "Italiano";
            case "spanish":
            case "es":
            case "es-ES": return "Español";
            case "es_mx":
            case "es-MX": return "Español (AL)";
            case "czech":
            case "cz":
            case "cs-CZ": return "Čeština";
            case "hungarian":
            case "hu":
            case "hu-HU": return "Magyar";
            case "ukrainian":
            case "uk":
            case "uk-UA": return "Українська";
            default: return code.isEmpty() ? code : Character.toUpperCase(code.charAt(0)) + code.substring(1);
        }
    }

    /** The GOG Gen 2 language code matching the phone, so the picker can preselect it. */
    static String gogPhoneLanguage() {
        switch (Locale.getDefault().getLanguage()) {
            case "de": return "de-DE";
            case "pl": return "pl-PL";
            case "ru": return "ru-RU";
            case "fr": return "fr-FR";
            case "it": return "it-IT";
            case "es": return "es-ES";
            case "cs": return "cs-CZ";
            case "hu": return "hu-HU";
            case "uk": return "uk-UA";
            default: return "en-US";
        }
    }

    /** The Steam language matching the phone, so the picker can preselect it. */
    static String phoneLanguage() {
        switch (Locale.getDefault().getLanguage()) {
            case "de": return "german";
            case "pl": return "polish";
            case "ru": return "russian";
            case "fr": return "french";
            case "it": return "italian";
            case "es": return "spanish";
            case "cs": return "czech";
            case "hu": return "hungarian";
            case "uk": return "ukrainian";
            default: return "english";
        }
    }

    static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return App.text(R.string.og_size_gb, bytes / (1024.0 * 1024 * 1024));
        return App.text(R.string.og_size_mb, Math.max(1, bytes / (1024 * 1024)));
    }
}
