package org.opengothic.app;

import android.content.Context;
import org.opengothic.launcher.R;

import java.io.File;
import java.util.Collection;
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
        /** Tells the versions of a game apart where its downloads and settings are kept by store ID. */
        final String suffix;
        /** Steam grants the license on request. */
        final boolean free;
        /** The branch to download on Steam and GOG, null for the default one. */
        final String branch;

        Game(String folder, String name, String title, int appId, int gogId, boolean free, String branch, String suffix) {
            this.folder = folder;
            this.name = name;
            this.title = title;
            this.appId = appId;
            this.gogId = gogId;
            this.free = free;
            this.branch = branch;
            this.suffix = suffix;
        }

        String steamKey() {
            return appId + suffix;
        }

        String gogKey() {
            return gogId + suffix;
        }
    }

    static final Game[] GAMES = {
        new Game("Gothic1", "Gothic", "Gothic", 65540, 1207658682, false, null, ""),
        new Game("Gothic2", "Gothic II", "Gothic II: Gold Edition", 39510, 1207658718, false, null, ""),
        // The last version before 2.0, which does not load older saves
        new Game("Archolos", "Archolos", "The Chronicles of Myrtana: Archolos", 1467450, 1565201708, true, "v1.2.11", ""),
    };

    /** Installs next to the older version and shares its cover, see version(). */
    static final Game ARCHOLOS2 =
            new Game("Archolos2", "Archolos 2.0", "The Chronicles of Myrtana: Archolos 2.0", 1467450, 1565201708, true, null, "_2");

    /** Every installation the launcher keeps; GAMES has one entry per cover. */
    static final Game[] ALL = {GAMES[0], GAMES[1], GAMES[2], ARCHOLOS2};

    /** The free Hardcore DLC of Archolos 2.0. */
    static final int HARDCORE_APP = 2079620;
    static final int HARDCORE_GOG = 1701636450;

    private static final String VERSION = "archolos_version";
    static final String ARCHOLOS_1 = "1", ARCHOLOS_2 = "2", ARCHOLOS_HARDCORE = "2hc";

    private Library() {
    }

    static Game byFolder(String folder) {
        for (Game g : ALL) {
            if (g.folder.equals(folder)) return g;
        }
        return null;
    }

    /** The game on the cover, in the version the player chose for Archolos. */
    static Game version(File root, Game cover) {
        return cover == GAMES[2] && !ARCHOLOS_1.equals(archolosVersion(root)) ? ARCHOLOS2 : cover;
    }

    /** Players who already have the older version, or saves of it, stay on it until they switch. */
    static String archolosVersion(File root) {
        String chosen = App.prefs().getString(VERSION, null);
        if (chosen != null) return chosen;
        if (root == null) return ARCHOLOS_1;
        Game old = GAMES[2];
        boolean used = installed(root, old) || staging(root, old).isDirectory() || !Backups.files(new File(new File(root, "User"), old.folder)).isEmpty();
        String version = used ? ARCHOLOS_1 : ARCHOLOS_2;
        chooseArcholos(version);
        return version;
    }

    static void chooseArcholos(String version) {
        App.prefs().edit().putString(VERSION, version).apply();
    }

    static boolean hardcore(File root, Game game) {
        return game == ARCHOLOS2 && ARCHOLOS_HARDCORE.equals(archolosVersion(root));
    }

    /** Short name of the version of Archolos the cover stands for, or null for the other games. */
    static String archolosVersionName(File root, Game game) {
        if (game == GAMES[2]) return "1.x";
        return game != ARCHOLOS2 ? null : hardcore(root, game) ? "2.0 Hardcore" : "2.0";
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

    /**
     * Saves and settings. Gothic II without the addon and the Hardcore mode of Archolos keep their own, as their saves do not load
     * in the normal game.
     */
    static String userFolder(File root, Game game) {
        if (hardcore(root, game)) return "Archolos2Hardcore";
        return classic(root, game) ? "Gothic2Classic" : game.folder;
    }

    /** The save folder of the version of the game that is not chosen, or null for a game with only one. */
    static File otherUser(File root, Game game) {
        String other = "Gothic2".equals(game.folder) ? "Gothic2Classic" : game == ARCHOLOS2 ? "Archolos2Hardcore" : null;
        if (other == null) return null;
        return new File(new File(root, "User"), other.equals(userFolder(root, game)) ? game.folder : other);
    }

    /** What a folder from userFolder() belongs to. */
    static String userTitle(String userFolder) {
        if ("Gothic2Classic".equals(userFolder)) return App.text(R.string.og_edition_classic);
        if ("Archolos2Hardcore".equals(userFolder)) return ARCHOLOS2.title + " Hardcore";
        Game game = byFolder(userFolder);
        return game != null ? game.title : userFolder;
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

    /**
     * The store's own code for a language, which can be saved from the other store or be one the game does not have.
     * A download without a language depot would lack the files of every language.
     */
    static String storeLanguage(String wanted, Collection<String> available, String fallback) {
        if (available.contains(wanted)) return wanted;
        for (String code : available) {
            if (languageName(code).equals(languageName(wanted))) return code;
        }
        return fallback;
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
