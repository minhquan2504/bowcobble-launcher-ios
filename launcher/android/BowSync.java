package com.movtery.zalithlauncher.bow;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/** Only the selected pack and its control layout are installable. Never accept a host from the feed. */
public final class BowSync {
    public enum Mode {
        STANDARD("mobile-mrpack", 60), LITE("mobile-lite", 30);
        public final String key;
        public final int fps;
        Mode(String key, int fps) { this.key = key; this.fps = fps; }
    }

    private static final String API = "https://bowcobble.io.vn/api/downloads";
    public final Artifact pack, controls;
    private BowSync(Artifact pack, Artifact controls) { this.pack = pack; this.controls = controls; }

    public String id() { return pack.key + "-" + pack.hash + "-" + controls.hash; }

    private static HttpsURLConnection open(String path) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection)new URL(API + path).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(45000);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Accept-Encoding", "identity");
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            return c;
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
    }

    public static BowSync check(Mode mode) throws IOException {
        HttpsURLConnection c = open("");
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream b = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                if (b.size() + n > 262144) throw new IOException("Manifest too large");
                b.write(buf, 0, n);
            }
            return plan(new String(b.toByteArray(), StandardCharsets.UTF_8), mode);
        } finally { c.disconnect(); }
    }

    static BowSync plan(String feed, Mode mode) throws IOException {
        JsonObject root = JsonParser.parseString(feed).getAsJsonObject();
        if (!root.get("ok").getAsBoolean()) throw new IOException("No release");
        Artifact pack = null, control = null;
        for (var value : root.getAsJsonArray("artifacts")) {
            var entry = value.getAsJsonObject();
            String key = entry.get("key").getAsString();
            if (key.equals(mode.key) && pack == null) pack = new Artifact(entry, 256L << 20);
            else if (key.equals("mobile-controls-zl2") && control == null) control = new Artifact(entry, 2L << 20);
            else if (key.equals(mode.key) || key.equals("mobile-controls-zl2")) throw new IOException("Duplicate file");
        }
        if (pack == null || control == null) throw new IOException("Incomplete release");
        return new BowSync(pack, control);
    }

    public static final class Artifact {
        public final String key, hash;
        public final long size;
        private Artifact(JsonObject e, long limit) throws IOException {
            key = e.get("key").getAsString();
            if (!e.get("available").getAsBoolean() ||
                !("/api/downloads/" + key).equals(e.get("downloadUrl").getAsString()))
                throw new IOException("Unavailable file");
            hash = e.get("sha256").getAsString();
            size = e.get("sizeBytes").getAsLong();
            if (!hash.matches("[0-9a-f]{64}") || size < 1 || size > limit) throw new IOException("Invalid metadata");
        }

        public void download(File target) throws IOException {
            HttpsURLConnection c = open("/" + key);
            try (var in = c.getInputStream()) { receive(in, target); }
            finally { c.disconnect(); }
        }

        void receive(InputStream in, File target) throws IOException {
            MessageDigest digest;
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
            File tmp = File.createTempFile("bow-", ".part", target.getParentFile());
            try {
                long count = 0;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) != -1;) {
                        count += n;
                        if (count > size || Thread.currentThread().isInterrupted()) throw new IOException("Interrupted or oversized");
                        digest.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
                if (count != size || !hash.contentEquals(hex)) throw new IOException("File verification failed");
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp.toPath()); }
        }
    }
}
