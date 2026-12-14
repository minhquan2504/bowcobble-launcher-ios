package com.movtery.zalithlauncher.bow;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public class SyncTest {
    interface Attempt { void run() throws Exception; }
    static void reject(Attempt operation) throws Exception {
        try { operation.run(); } catch (IOException | IllegalArgumentException expected) { return; }
        throw new AssertionError("Unexpected acceptance");
    }
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        String feed = Files.readString(dir.resolve("live.json"));
        var normal = BowSync.plan(feed, BowSync.Mode.STANDARD);
        var lite = BowSync.plan(feed, BowSync.Mode.LITE);
        if (!normal.pack.key.equals("mobile-mrpack") || normal.id().equals(lite.id()))
            throw new AssertionError("Standard must be independent");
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
        System.out.println("PASS " + plan.id());
    }
}
