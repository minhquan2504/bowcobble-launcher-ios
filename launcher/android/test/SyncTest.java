package com.movtery.zalithlauncher.bow;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public class SyncTest {
    interface Attempt { void run() throws Exception; }
    static void reject(Attempt operation) throws Exception {
        try { operation.run(); } catch (IOException | IllegalArgumentException expected) { return; }
        throw new AssertionError("Unexpected acceptance");
    }
    static String sha1Hex(byte[] data) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-1").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        String feed = Files.readString(dir.resolve("live.json"));
        var normal = BowSync.plan(feed, BowSync.Mode.STANDARD);
        var lite = BowSync.plan(feed, BowSync.Mode.LITE);
        if (!normal.pack.key.equals("mobile-mrpack") || normal.id().equals(lite.id()))
            throw new AssertionError("Standard must be independent");
        if (!"BowCobble-Standard".equals(BowSync.Mode.STANDARD.profileName)
            || !"BowCobble-Lite".equals(BowSync.Mode.LITE.profileName))
            throw new AssertionError("Stable profile names required");
        reject(() -> BowSync.plan(feed.replace("mobile-mrpack", "other"), BowSync.Mode.STANDARD));
        reject(() -> BowSync.plan(feed.replace(normal.pack.hash, "bad"), BowSync.Mode.STANDARD));
        reject(() -> BowSync.plan(feed.replace("/api/downloads/mobile-mrpack", "https://example.org"), BowSync.Mode.STANDARD));
        BowSync.plan(feed.replace("mobile-lite", "other"), BowSync.Mode.STANDARD);
        BowSync.plan(feed.replace("mobile-mrpack", "other"), BowSync.Mode.LITE);
        var plan = lite;
        if (!plan.pack.key.equals("mobile-lite") || !plan.controls.key.equals("mobile-controls-zl2"))
            throw new AssertionError("Wrong artifacts");
        reject(() -> BowSync.plan(feed.replace("mobile-lite", "other"), BowSync.Mode.LITE));
        reject(() -> BowSync.plan(feed.replace(plan.pack.hash, "bad"), BowSync.Mode.LITE));
        reject(() -> BowSync.plan(feed.replace("/api/downloads/mobile-lite", "https://example.org"), BowSync.Mode.LITE));
        for (var item : Arrays.asList(plan.pack, normal.pack, plan.controls)) {
            File source = dir.resolve(item == plan.controls ? "controls.json" : item.key + ".mrpack").toFile();
            File target = dir.resolve(item.key + ".verified").toFile();
            Files.writeString(target.toPath(), "previous");
            reject(() -> item.receive(new ByteArrayInputStream(new byte[1]), target));
            reject(() -> item.receive(new ByteArrayInputStream(new byte[(int)item.size]), target));
            reject(() -> item.receive(new ByteArrayInputStream(new byte[(int)item.size+1]), target));
            if (!Files.readString(target.toPath()).equals("previous")) throw new AssertionError("Lost previous pack");
            try (var in = new FileInputStream(source)) { item.receive(in, target); }
            if (Files.mismatch(source.toPath(),target.toPath()) != -1) throw new AssertionError("Mismatch");
            Files.delete(target.toPath());
        }

        // Delta manifest parse, diff (sync vs seed), host/traversal guards, semver & legacy migration
        byte[] modBytes = "cobble-ranked-bytes".getBytes(StandardCharsets.UTF_8);
        String modSha1 = sha1Hex(modBytes);
        byte[] optBytes = "renderDistance:4\n".getBytes(StandardCharsets.UTF_8);
        String optSha1 = sha1Hex(optBytes);
        String deltaJson = "{"
            + "\"platform\":\"android\",\"tier\":\"lite\",\"packVersion\":\"0.5.5\","
            + "\"androidLatestVersion\":\"1.0.3\",\"minAndroidVersion\":\"1.0.1\","
            + "\"apkDownload\":{\"url\":\"/api/downloads/bow-android\"},"
            + "\"files\":["
            + "{\"path\":\"mods/ranked.jar\",\"url\":\"/api/launcher/files/mods/ranked.jar\",\"size\":" + modBytes.length + ",\"sha1\":\"" + modSha1 + "\",\"mode\":\"sync\"},"
            + "{\"path\":\"options.txt\",\"url\":\"/api/launcher/files/ios/options.txt\",\"size\":" + optBytes.length + ",\"sha1\":\"" + optSha1 + "\",\"mode\":\"seed\"}"
            + "]}";
        var mf = BowSync.parseManifest(deltaJson);
        if (!"1.0.3".equals(mf.androidLatestVersion) || !mf.apkDownloadUrl.equals("https://bowcobble.io.vn/api/downloads/bow-android"))
            throw new AssertionError("APK update metadata mismatch");
        if (!mf.files.get(0).url.contains("?v=" + modSha1))
            throw new AssertionError("Internal file URL must append ?v=<sha1>");

        // Reject untrusted host, path traversal, and legacy PC-only manifest without mode/platform
        reject(() -> BowSync.parseManifest(deltaJson.replace("/api/launcher/files/mods/ranked.jar", "https://evil.example/x.jar")));
        reject(() -> BowSync.parseManifest(deltaJson.replace("mods/ranked.jar", "../evil.jar")));
        reject(() -> BowSync.parseManifest("{\"files\":[{\"path\":\"mods/a.jar\",\"url\":\"https://cdn.modrinth.com/a.jar\",\"sha1\":\"" + modSha1 + "\",\"size\":1}]}"));

        // Diff: missing both initially
        Path profileDir = dir.resolve("BowCobble-Lite");
        Files.createDirectories(profileDir.resolve("mods"));
        var d1 = BowSync.diff(profileDir.toFile(), mf);
        if (d1.toDownload.size() != 2 || d1.totalBytes != modBytes.length + optBytes.length)
            throw new AssertionError("Expected 2 missing files");

        // Receive verified delta file + write custom user options.txt (seed must be preserved!)
        BowSync.receiveDeltaFile(new ByteArrayInputStream(modBytes), profileDir.resolve("mods/ranked.jar").toFile(), mf.files.get(0));
        reject(() -> BowSync.receiveDeltaFile(new ByteArrayInputStream("tampered-ranked-byt".getBytes(StandardCharsets.UTF_8)),
            profileDir.resolve("mods/ranked.jar").toFile(), mf.files.get(0)));
        Files.writeString(profileDir.resolve("options.txt"), "renderDistance:10\nfov:0.4\n");
        var d2 = BowSync.diff(profileDir.toFile(), mf);
        if (!d2.isUpToDate())
            throw new AssertionError("Expected up-to-date when sync matches & seed already exists");

        // Sync file modified -> flagged; seed still ignored
        Files.writeString(profileDir.resolve("mods/ranked.jar"), "old");
        var d3 = BowSync.diff(profileDir.toFile(), mf);
        if (d3.toDownload.size() != 1 || !"mods/ranked.jar".equals(d3.toDownload.get(0).path))
            throw new AssertionError("Expected only sync file to be redownloaded");

        // Semver & legacy migration
        if (BowSync.compareSemver("1.0.3", "1.0.2") <= 0 || BowSync.compareSemver("1.0.2", "1.0.2") != 0)
            throw new AssertionError("compareSemver failed");
        Path versions = dir.resolve("versions");
        Files.createDirectories(versions.resolve("BowCobble-deadbeef1234/screenshots"));
        Files.createDirectories(versions.resolve("BowCobble-Standard"));
        Files.writeString(versions.resolve("BowCobble-deadbeef1234/options.txt"), "lang:vi_vn\n");
        Files.writeString(versions.resolve("BowCobble-deadbeef1234/screenshots/pic.png"), "png");
        Path outside = dir.resolve("secret-outside.txt");
        Files.writeString(outside, "do-not-copy");
        Files.createSymbolicLink(versions.resolve("BowCobble-deadbeef1234/screenshots/link.txt"), outside);
        BowSync.migrateLegacyProfile(versions.toFile(), "BowCobble-deadbeef1234", "BowCobble-Standard");
        if (!Files.exists(versions.resolve("BowCobble-Standard/options.txt"))
            || !Files.exists(versions.resolve("BowCobble-Standard/screenshots/pic.png")))
            throw new AssertionError("Legacy profile migration failed");
        if (Files.exists(versions.resolve("BowCobble-Standard/screenshots/link.txt")))
            throw new AssertionError("Legacy profile migration must skip symlinks");

        System.out.println("PASS " + plan.id());
    }
}
