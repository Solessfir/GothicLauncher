package org.opengothic.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public class GameFilesTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void file(Path path, byte[] content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, content);
    }

    /** A VDF catalog with one world entry and one directory entry, the layout GameFiles.worldNames reads. */
    private static byte[] vdf(String world) {
        byte[] data = new byte[296 + 2 * 80];
        byte[] signature = "PSVDSC_V2.00\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(signature, 0, data, 256, signature.length);
        data[272] = 2;
        data[289] = 1; // catalog offset 296
        data[288] = 40;
        String[] names = {"WORLDS", world};
        for (int i = 0; i < 2; ++i) {
            int at = 296 + i * 80;
            byte[] name = String.format("%-64s", names[i]).getBytes(StandardCharsets.ISO_8859_1);
            System.arraycopy(name, 0, data, at, 64);
            if (i == 0) data[at + 75] = (byte) 0x80;
        }
        return data;
    }

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        Path game = root.resolve("game");
        file(game.resolve("DATA/Worlds.vdf"), vdf("WORLD.ZEN"));
        file(game.resolve("_work/Data/Scripts/_compiled/GOTHIC.DAT"), new byte[] {1});
        file(game.resolve("_work/tools/plugin.dll"), new byte[] {1});
        file(game.resolve("System/GothicGame.ini"), new byte[] {1});
        file(game.resolve("System/Gothic.exe"), new byte[] {1});
        file(game.resolve("System/Gothic.ini"), new byte[] {1});
        file(game.resolve("System/g2_classic.ini"), new byte[] {1});
        file(game.resolve("Saves/savegame1/SAVEDAT.SAV"), new byte[] {1});
        file(game.resolve("manual.pdf"), new byte[] {1});

        check(GameFiles.isInstallation(game.toFile()), "Data and _work are matched in any case");
        check("Gothic1".equals(GameFiles.detect(game.toFile())), "WORLD.ZEN is Gothic 1");
        GameFiles.prune(game.toFile());
        check(Files.exists(game.resolve("DATA/Worlds.vdf")), "Data stays");
        check(Files.exists(game.resolve("_work/Data/Scripts/_compiled/GOTHIC.DAT")), "Scripts stay");
        check(Files.exists(game.resolve("System/GothicGame.ini")), "The game ini stays");
        check(Files.exists(game.resolve("System/g2_classic.ini")), "The Classic ini stays");
        check(!Files.exists(game.resolve("_work/tools/plugin.dll")), "Windows libraries go");
        check(!Files.exists(game.resolve("System/Gothic.exe")), "Executables go");
        check(!Files.exists(game.resolve("System/Gothic.ini")), "Desktop settings go");
        check(!Files.exists(game.resolve("Saves")), "Original saves go");
        check(!Files.exists(game.resolve("manual.pdf")), "Everything else goes");
        check(GameFiles.musicFiles(game.toFile()) == 0, "A copy without music has no segments");
        file(game.resolve("DATA/Music.vdf"), vdf("KH_DAYSTD.SGT"));
        check(GameFiles.musicFiles(game.toFile()) == 1, "Music packed in an archive counts");
        Files.delete(game.resolve("DATA/Music.vdf"));
        file(game.resolve("_work/Data/MUSIC/newworld/KH_DayStd.SGT"), new byte[] {1});
        file(game.resolve("_work/Data/MUSIC/newworld/KH_DayStd.dls"), new byte[] {1});
        check(GameFiles.musicFiles(game.toFile()) == 1, "Music segments are counted in any case");

        Path notr = root.resolve("notr");
        file(notr.resolve("Data/Worlds_Addon.vdf"), vdf("ADDONWORLD.ZEN"));
        Files.createDirectories(notr.resolve("_work"));
        check("Gothic2".equals(GameFiles.detect(notr.toFile())), "The addon world is Gothic II");
        file(notr.resolve("system/TheChroniclesOfMyrtana.ini"), new byte[] {1});
        check("Archolos".equals(GameFiles.detect(notr.toFile())), "The Archolos ini wins over the worlds");
        check(!GameFiles.isArcholos2(notr.toFile()), "Archolos before 2.0");
        Path archolos2 = root.resolve("archolos2");
        file(archolos2.resolve("Data/KM_Patches.mod"), new byte[] {1});
        check(GameFiles.isArcholos2(archolos2.toFile()), "Archolos 2.0 has patches");
        check("Archolos2".equals(GameFiles.detect(archolos2.toFile())), "Archolos 2.0 installs next to the older version");
        file(archolos2.resolve("System/TheChroniclesOfMyrtana.ini"), new byte[] {1});
        check("Archolos2".equals(GameFiles.detect(archolos2.toFile())), "The patches win over the ini of the older version");
        check(GameFiles.isInstallation(archolos2.toFile()), "Archolos 2.0 has no _work folder");
        check(!GameFiles.hasHardcore(archolos2.toFile()), "Hardcore is a separate download");
        file(archolos2.resolve("Data/KM_Patches_Hardcore.mod"), new byte[] {1});
        check(GameFiles.hasHardcore(archolos2.toFile()), "The Hardcore archive is found");
        check(GameFiles.damaged(archolos2.toFile()).equals(java.util.Arrays.asList("MENU.DAT")), "Archolos 2.0 without its language archive is incomplete");
        file(archolos2.resolve("Data/KM_ScriptsEN.mod"), new byte[0]);
        check(!GameFiles.damaged(archolos2.toFile()).isEmpty(), "An empty language archive brings no scripts");
        file(archolos2.resolve("Data/KM_ScriptsEN.mod"), vdf("MENU.DAT"));
        check(GameFiles.damaged(archolos2.toFile()).isEmpty(), "The language archive brings the scripts");
        Files.delete(archolos2.resolve("Data/KM_ScriptsEN.mod"));
        file(archolos2.resolve("Data/ModVDF/KM_ScriptsEN.mod"), vdf("MENU.DAT"));
        check(GameFiles.damaged(archolos2.toFile()).isEmpty(), "Archives in subfolders count, the engine reads them too");
        Files.delete(archolos2.resolve("Data/ModVDF/KM_ScriptsEN.mod"));
        file(archolos2.resolve("_work/Data/Scripts/_compiled/Menu.dat"), new byte[] {1});
        check(GameFiles.damaged(archolos2.toFile()).isEmpty(), "Loose scripts count too");
        check(GameFiles.damaged(notr.toFile()).isEmpty(), "Only Archolos 2.0 is checked for scripts");

        file(notr.resolve("Data/ModVDF/g2_classic.mod"), new byte[] {1});
        file(notr.resolve("Data/ModVDF/g2_classic_en.mod"), new byte[] {1});
        check(GameFiles.classicMods(notr.toFile()).equals(java.util.Arrays.asList("g2_classic.mod", "g2_classic_en.mod")), "Both Classic archives are found");
        check(GameFiles.CLASSIC_INI.equals(GameFiles.classicIni(notr.toFile())), "A missing Classic ini is written");
        String written = new String(Files.readAllBytes(notr.resolve("system/g2_classic.ini")), java.nio.charset.StandardCharsets.ISO_8859_1);
        check(written.contains("VDF=g2_classic.mod g2_classic_en.mod"), "The written ini lists the archives");
        file(notr.resolve("system/g2_classic.ini"), new byte[] {'s'});
        GameFiles.classicIni(notr.toFile());
        check(Files.readAllBytes(notr.resolve("system/g2_classic.ini")).length == 1, "Steam's Classic ini is kept");

        Path parts = root.resolve("parts.bin");
        Files.write(parts, "oldsame".getBytes(StandardCharsets.UTF_8));
        String same = "51037a4a37730f52c8732586d3aaa316"; // md5 of "same"
        byte[] buffer = new byte[3];
        try (RandomAccessFile in = new RandomAccessFile(parts.toFile(), "r")) {
            check(GameFiles.hasPart(in, 3, 4, same, buffer), "An unchanged part is found");
            check(!GameFiles.hasPart(in, 2, 4, same, buffer), "Changed bytes of the same size are noticed");
            check(!GameFiles.hasPart(in, 5, 4, same, buffer), "A part past the end is missing");
        }
        ByteArrayOutputStream copy = new ByteArrayOutputStream();
        GameFiles.copyPart(parts.toFile(), 3, 4, copy, buffer);
        check("same".equals(copy.toString("UTF-8")), "Only the part is copied");

        Path dated = root.resolve("dated");
        file(dated.resolve("DATA/old.mod"), new byte[] {1});
        file(dated.resolve("DATA/new.mod"), new byte[] {1});
        Files.setLastModifiedTime(dated.resolve("DATA/old.mod"), java.nio.file.attribute.FileTime.fromMillis(1000));
        Files.setLastModifiedTime(dated.resolve("DATA/new.mod"), java.nio.file.attribute.FileTime.fromMillis(5000));
        check(GameFiles.lastWritten(dated.toFile()) == 5000, "The newest archive dates the installation");
        check(GameFiles.lastWritten(root.resolve("nothing").toFile()) == 0, "No archives, no date");

        Path empty = root.resolve("empty");
        Files.createDirectories(empty.resolve("Data"));
        check(GameFiles.detect(empty.toFile()) == null, "No worlds, no game");
    }
}
