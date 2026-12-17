package com.movtery.zalithlauncher.bow;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;

/** Only the selected pack, controls and allowlisted delta files are installable. Never trust arbitrary hosts. */
public final class BowSync {
    public enum Mode {
        STANDARD("mobile-mrpack", "standard", "BowCobble-Standard", 60),
        LITE("mobile-lite", "lite", "BowCobble-Lite", 30);
        public final String key;
        public final String tier;
        public final String profileName;
        public final int fps;
        Mode(String key, String tier, String profileName, int fps) {
            this.key = key;
            this.tier = tier;
            this.profileName = profileName;
            this.fps = fps;
        }
    }

    public static final String ORIGIN = "https://bowcobble.io.vn";
    private static final String API = ORIGIN + "/api/downloads";
    private static final String MANIFEST_API = ORIGIN + "/api/launcher/manifest";
    private static final String MANAGED_FILE = ".bow-managed.json";
    private static final long MAX_FEED_BYTES = 262144L;
    private static final long MAX_MANIFEST_BYTES = 2L << 20;
    private static final long MAX_FILE_BYTES = 256L << 20;
    private static final Set<String> ALLOWED_HOSTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "bowcobble.io.vn",
        "www.bowcobble.io.vn",
        "cdn.modrinth.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )));
    private static final Set<String> ALLOWED_APK_HOSTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "bowcobble.io.vn",
        "www.bowcobble.io.vn",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )));
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public final Artifact pack, controls;
    public final String apkVersion;

    private BowSync(Artifact pack, Artifact controls, String apkVersion) {
        this.pack = pack;
        this.controls = controls;
        this.apkVersion = apkVersion;
    }

    public String id() { return pack.key + "-" + pack.hash + "-" + controls.hash; }

    public interface ProgressListener {
        void onProgress(int done, int total, String currentFile, long bytesDone, long totalBytes);
    }

    private static HttpsURLConnection openUrl(String fullUrl, boolean allowRedirects) throws IOException {
        String current = fullUrl;
        for (int hop = 0; hop <= 5; hop++) {
            validateHttpsUrl(current, ALLOWED_HOSTS);
            HttpsURLConnection c = (HttpsURLConnection)new URL(current).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(45000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept-Encoding", "identity");
            try {
                int code = c.getResponseCode();
                if (allowRedirects && (code == 301 || code == 302 || code == 303 || code == 307 || code == 308)) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect");
                    current = URI.create(current).resolve(loc).toString();
                    continue;
                }
                if (code != 200) throw new IOException("HTTP " + code);
                return c;
            } catch (IOException e) {
                c.disconnect();
                throw e;
            }
        }
        throw new IOException("Too many redirects");
    }

    private static HttpsURLConnection open(String path) throws IOException {
        return openUrl(API + path, false);
    }

    private static String readBounded(InputStream in, long limit) throws IOException {
        try (ByteArrayOutputStream b = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                if (b.size() + n > limit) throw new IOException("Manifest too large");
                b.write(buf, 0, n);
            }
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static BowSync check(Mode mode) throws IOException {
        HttpsURLConnection c = open("");
        try (InputStream in = c.getInputStream()) {
            return plan(readBounded(in, MAX_FEED_BYTES), mode);
        } finally { c.disconnect(); }
    }

    static BowSync plan(String feed, Mode mode) throws IOException {
        JsonObject root = JsonParser.parseString(feed).getAsJsonObject();
        if (!root.has("ok") || !root.get("ok").getAsBoolean()) throw new IOException("No release");
        Artifact pack = null, control = null;
        String apkVer = null;
        for (var value : root.getAsJsonArray("artifacts")) {
            var entry = value.getAsJsonObject();
            String key = entry.get("key").getAsString();
            if (key.equals(mode.key) && pack == null) pack = new Artifact(entry, MAX_FILE_BYTES);
            else if (key.equals("mobile-controls-zl2") && control == null) control = new Artifact(entry, 2L << 20);
            else if (key.equals(mode.key) || key.equals("mobile-controls-zl2")) throw new IOException("Duplicate file");
            else if (key.equals("bow-android") && entry.has("available") && entry.get("available").getAsBoolean()
                && entry.has("version") && !entry.get("version").isJsonNull()) {
                apkVer = entry.get("version").getAsString().trim();
            }
        }
        if (pack == null || control == null) throw new IOException("Incomplete release");
        return new BowSync(pack, control, apkVer);
    }

    public static DeltaManifest checkManifest(Mode mode) throws IOException {
        String url = MANIFEST_API + "?platform=android&tier=" + mode.tier;
        HttpsURLConnection c = openUrl(url, false);
        try (InputStream in = c.getInputStream()) {
            return parseManifest(readBounded(in, MAX_MANIFEST_BYTES));
        } finally { c.disconnect(); }
    }

    static DeltaManifest parseManifest(String raw) throws IOException {
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
        if (!root.has("files") || !root.get("files").isJsonArray()) throw new IOException("Legacy manifest");
        String platform = optString(root, "platform");
        if (platform != null && !platform.equalsIgnoreCase("android")) throw new IOException("Unsupported platform");
        JsonArray arr = root.getAsJsonArray("files");
        if (arr.size() == 0) throw new IOException("Empty manifest");

        String packVersion = optString(root, "packVersion");
        String packUpdatedAt = optString(root, "packUpdatedAt");
        String androidLatest = optString(root, "androidLatestVersion");
        String minAndroid = optString(root, "minAndroidVersion");
        String apkUrl = null;
        if (root.has("apkDownload") && !root.get("apkDownload").isJsonNull()) {
            JsonElement el = root.get("apkDownload");
            String candidate = el.isJsonPrimitive() ? el.getAsString()
                : el.isJsonObject() ? optString(el.getAsJsonObject(), "url") : null;
            if (candidate != null && !candidate.isEmpty()) {
                apkUrl = resolveAllowedUrl(candidate, ALLOWED_APK_HOSTS);
            }
        }

        List<DeltaFile> files = new ArrayList<>(arr.size());
        Set<String> seen = new HashSet<>();
        boolean hasModeField = platform != null;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) throw new IOException("Invalid file entry");
            JsonObject obj = el.getAsJsonObject();
            String rel = normalizeSafeRelPath(optString(obj, "path"));
            if (!seen.add(rel)) throw new IOException("Duplicate path: " + rel);
            String rawUrl = optString(obj, "url");
            if (rawUrl == null || rawUrl.isEmpty()) throw new IOException("Missing url for " + rel);
            String resolvedUrl = resolveAllowedUrl(rawUrl, ALLOWED_HOSTS);
            String sha1 = optString(obj, "sha1");
            String sha512 = optString(obj, "sha512");
            if (sha1 != null) sha1 = sha1.toLowerCase(Locale.ROOT);
            if (sha512 != null) sha512 = sha512.toLowerCase(Locale.ROOT);
            boolean valid1 = sha1 != null && sha1.matches("[0-9a-f]{40}");
            boolean valid512 = sha512 != null && sha512.matches("[0-9a-f]{128}");
            if (!valid1 && !valid512) throw new IOException("Missing checksum for " + rel);
            if (!valid1) sha1 = "";
            if (!valid512) sha512 = "";
            long size = obj.has("size") && !obj.get("size").isJsonNull() ? obj.get("size").getAsLong() : -1L;
            if (size < 0 || size > MAX_FILE_BYTES) throw new IOException("Invalid size for " + rel);
            String mode = optString(obj, "mode");
            if (mode != null && !mode.isEmpty()) hasModeField = true;
            if (!"seed".equals(mode)) mode = "sync";
            resolvedUrl = appendVersionIfInternal(resolvedUrl, sha1);
            files.add(new DeltaFile(rel, resolvedUrl, sha1, sha512, size, mode));
        }
        if (!hasModeField) throw new IOException("Legacy manifest");
        return new DeltaManifest(packVersion, packUpdatedAt, androidLatest, minAndroid, apkUrl,
            Collections.unmodifiableList(files));
    }

    public static DeltaPlan diff(File profileDir, DeltaManifest manifest) throws IOException {
        Map<String, JsonObject> managed = readManaged(profileDir);
        Set<String> wanted = new HashSet<>();
        List<DeltaFile> toDownload = new ArrayList<>();
        long totalBytes = 0L;

        for (DeltaFile f : manifest.files) {
            wanted.add(f.path);
            File target = safeResolve(profileDir, f.path);
            if ("seed".equals(f.mode)) {
                if (!target.isFile()) {
                    toDownload.add(f);
                    totalBytes += Math.max(0L, f.size);
                }
                continue;
            }
            if (!target.isFile()) {
                toDownload.add(f);
                totalBytes += Math.max(0L, f.size);
                continue;
            }
            if (f.size > 0 && target.length() != f.size) {
                toDownload.add(f);
                totalBytes += f.size;
                continue;
            }
            if (matchesManagedFast(target, f, managed.get(f.path))) {
                continue;
            }
            if (!verifyFileHash(target, f.sha1, f.sha512)) {
                toDownload.add(f);
                totalBytes += Math.max(0L, f.size);
            }
        }

        List<String> toDelete = new ArrayList<>();
        for (Map.Entry<String, JsonObject> e : managed.entrySet()) {
            String rel = e.getKey();
            if (wanted.contains(rel)) continue;
            JsonObject meta = e.getValue();
            if ("seed".equals(optString(meta, "mode"))) continue;
            try {
                String safe = normalizeSafeRelPath(rel);
                File oldFile = safeResolve(profileDir, safe);
                if (oldFile.isFile()) toDelete.add(safe);
            } catch (IOException ignored) {
                // ignore malformed managed key
            }
        }
        return new DeltaPlan(Collections.unmodifiableList(toDownload), Collections.unmodifiableList(toDelete), totalBytes);
    }

    public static SyncResult applyDelta(File profileDir, DeltaManifest manifest, ProgressListener listener) throws IOException {
        if (!profileDir.isDirectory() && !profileDir.mkdirs()) {
            throw new IOException("Cannot create profile dir");
        }
        Map<String, JsonObject> prevManaged = readManaged(profileDir);
        DeltaPlan plan = diff(profileDir, manifest);
        int total = plan.toDownload.size();
        int downloaded = 0;
        long bytesDone = 0L;

        for (DeltaFile f : plan.toDownload) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
            File target = safeResolve(profileDir, f.path);
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Cannot create dir for " + f.path);
            }
            if (listener != null) listener.onProgress(downloaded, total, f.path, bytesDone, plan.totalBytes);
            HttpsURLConnection c = openUrl(f.url, true);
            try (InputStream in = c.getInputStream()) {
                receiveDeltaFile(in, target, f);
            } finally {
                c.disconnect();
            }
            downloaded++;
            bytesDone += Math.max(0L, f.size);
            if (listener != null) listener.onProgress(downloaded, total, f.path, bytesDone, plan.totalBytes);
        }

        int deleted = 0;
        int backedUp = 0;
        for (String rel : plan.toDelete) {
            File oldFile = safeResolve(profileDir, rel);
            if (!oldFile.isFile()) continue;
            JsonObject meta = prevManaged.get(rel);
            String rec1 = meta != null ? optString(meta, "sha1") : null;
            String rec512 = meta != null ? optString(meta, "sha512") : null;
            boolean hasHash = (rec1 != null && !rec1.isEmpty()) || (rec512 != null && !rec512.isEmpty());
            if (hasHash && verifyFileHash(oldFile, rec1 != null ? rec1 : "", rec512 != null ? rec512 : "")) {
                if (oldFile.delete()) deleted++;
            } else {
                File backup = safeResolve(new File(profileDir, ".bow-backup"), rel);
                File bp = backup.getParentFile();
                if (bp != null) bp.mkdirs();
                moveReplace(oldFile, backup);
                backedUp++;
            }
        }

        JsonObject nextFiles = new JsonObject();
        for (DeltaFile f : manifest.files) {
            File target = safeResolve(profileDir, f.path);
            if (!target.isFile()) continue;
            JsonObject m = new JsonObject();
            m.addProperty("size", target.length());
            m.addProperty("mtimeMs", target.lastModified());
            m.addProperty("sha1", f.sha1);
            m.addProperty("sha512", f.sha512);
            m.addProperty("mode", f.mode);
            nextFiles.add(f.path, m);
        }
        JsonObject doc = new JsonObject();
        doc.addProperty("version", manifest.packVersion != null ? manifest.packVersion : "0.5.5");
        doc.add("files", nextFiles);
        File managedFile = new File(profileDir, MANAGED_FILE);
        File tmp = File.createTempFile("bow-managed-", ".tmp", profileDir);
        try {
            Files.write(tmp.toPath(), GSON.toJson(doc).getBytes(StandardCharsets.UTF_8));
            moveReplace(tmp, managedFile);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }

        int skipped = Math.max(0, manifest.files.size() - downloaded);
        return new SyncResult(downloaded, skipped, deleted, backedUp, bytesDone);
    }

    static void receiveDeltaFile(InputStream in, File target, DeltaFile f) throws IOException {
        String algo = (f.sha512 != null && !f.sha512.isEmpty()) ? "SHA-512" : "SHA-1";
        String expected = "SHA-512".equals(algo) ? f.sha512 : f.sha1;
        MessageDigest digest;
        try { digest = MessageDigest.getInstance(algo); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        File tmp = File.createTempFile("bow-delta-", ".part", target.getParentFile());
        try {
            long count = 0L;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) != -1;) {
                    count += n;
                    if (count > MAX_FILE_BYTES || (f.size > 0 && count > f.size) || Thread.currentThread().isInterrupted()) {
                        throw new IOException("Interrupted or oversized: " + f.path);
                    }
                    digest.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            String actual = toHex(digest.digest());
            if ((f.size > 0 && count != f.size) || !expected.equalsIgnoreCase(actual)) {
                throw new IOException("Checksum mismatch for " + f.path);
            }
            moveReplace(tmp, target);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
    }

    public static void migrateLegacyProfile(File versionsHome, String legacyName, String targetName) {
        if (versionsHome == null || legacyName == null || targetName == null || legacyName.equals(targetName)) return;
        File src = new File(versionsHome, legacyName);
        File dst = new File(versionsHome, targetName);
        if (!src.isDirectory() || !dst.isDirectory()) return;
        for (String item : Arrays.asList("options.txt", "servers.dat", "screenshots", "saves", "config", "xaero")) {
            File from = new File(src, item);
            File to = new File(dst, item);
            if (!from.exists() || to.exists()) continue;
            try {
                copyRecursive(from, to);
            } catch (IOException ignored) {
                // best-effort user data migration; never abort install
            }
        }
    }

    private static void copyRecursive(File from, File to) throws IOException {
        if (Files.isSymbolicLink(from.toPath())) return;
        if (from.isDirectory()) {
            if (!to.isDirectory() && !to.mkdirs()) return;
            File[] children = from.listFiles();
            if (children == null) return;
            for (File child : children) {
                copyRecursive(child, new File(to, child.getName()));
            }
        } else if (from.isFile()) {
            File parent = to.getParentFile();
            if (parent != null) parent.mkdirs();
            Files.copy(from.toPath(), to.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    public static int compareSemver(String a, String b) {
        int[] pa = parseSemver(a);
        int[] pb = parseSemver(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
        }
        return 0;
    }

    private static int[] parseSemver(String raw) {
        int[] out = new int[] { 0, 0, 0 };
        if (raw == null) return out;
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        String[] parts = s.split("\\.");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try { out[i] = Integer.parseInt(parts[i]); } catch (NumberFormatException ignored) { out[i] = 0; }
        }
        return out;
    }

    private static Map<String, JsonObject> readManaged(File profileDir) {
        Map<String, JsonObject> out = new LinkedHashMap<>();
        File f = new File(profileDir, MANAGED_FILE);
        if (!f.isFile()) return out;
        try {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            if (root.has("files") && root.get("files").isJsonObject()) {
                JsonObject files = root.getAsJsonObject("files");
                for (Map.Entry<String, JsonElement> e : files.entrySet()) {
                    if (e.getValue().isJsonObject()) out.put(e.getKey(), e.getValue().getAsJsonObject());
                }
            }
        } catch (Exception ignored) {
            // corrupted managed file falls back to full verification
        }
        return out;
    }

    private static boolean matchesManagedFast(File target, DeltaFile f, JsonObject meta) {
        if (meta == null) return false;
        if (!meta.has("size") || !meta.has("mtimeMs")) return false;
        if (meta.get("size").getAsLong() != target.length()) return false;
        if (Math.abs(meta.get("mtimeMs").getAsLong() - target.lastModified()) > 2L) return false;
        if (f.sha512 != null && !f.sha512.isEmpty()) {
            return f.sha512.equalsIgnoreCase(optString(meta, "sha512"));
        }
        if (f.sha1 != null && !f.sha1.isEmpty()) {
            return f.sha1.equalsIgnoreCase(optString(meta, "sha1"));
        }
        return false;
    }

    private static boolean verifyFileHash(File file, String sha1, String sha512) throws IOException {
        if (sha512 != null && !sha512.isEmpty()) {
            return sha512.equalsIgnoreCase(hashFile(file, "SHA-512"));
        }
        if (sha1 != null && !sha1.isEmpty()) {
            return sha1.equalsIgnoreCase(hashFile(file, "SHA-1"));
        }
        return false;
    }

    private static String hashFile(File file, String algo) throws IOException {
        MessageDigest d;
        try { d = MessageDigest.getInstance(algo); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) != -1;) d.update(buf, 0, n);
        }
        return toHex(d.digest());
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return hex.toString();
    }

    private static void moveReplace(File tmp, File target) throws IOException {
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String normalizeSafeRelPath(String raw) throws IOException {
        if (raw == null || raw.isEmpty() || raw.indexOf('\0') >= 0 || raw.indexOf('\\') >= 0 || raw.indexOf(':') >= 0) {
            throw new IOException("Unsafe path");
        }
        String s = raw.trim();
        if (s.isEmpty() || s.startsWith("/")) throw new IOException("Unsafe path");
        String[] parts = s.split("/");
        List<String> clean = new ArrayList<>();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (".".equals(p) || "..".equals(p)) throw new IOException("Path traversal: " + raw);
            clean.add(p);
        }
        if (clean.isEmpty()) throw new IOException("Unsafe path");
        return String.join("/", clean);
    }

    private static File safeResolve(File root, String rel) throws IOException {
        String base = root.getCanonicalPath();
        File dest = new File(root, rel).getCanonicalFile();
        String prefix = base.endsWith(File.separator) ? base : base + File.separator;
        if (!dest.getPath().startsWith(prefix)) throw new IOException("Path escapes root: " + rel);
        return dest;
    }

    private static String resolveAllowedUrl(String raw, Set<String> hosts) throws IOException {
        String s = raw.trim();
        if (s.startsWith("/")) {
            s = ORIGIN + s;
        }
        validateHttpsUrl(s, hosts);
        return s;
    }

    private static void validateHttpsUrl(String raw, Set<String> hosts) throws IOException {
        URI uri;
        try { uri = URI.create(raw); }
        catch (IllegalArgumentException e) { throw new IOException("Invalid URL"); }
        if (!"https".equalsIgnoreCase(uri.getScheme())) throw new IOException("Non-HTTPS URL rejected");
        if (uri.getRawUserInfo() != null) throw new IOException("Credentials in URL rejected");
        String host = uri.getHost();
        if (host == null || !hosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw new IOException("Disallowed host: " + host);
        }
    }

    private static String appendVersionIfInternal(String url, String sha1) {
        if (sha1 == null || sha1.isEmpty()) return url;
        if (!url.contains("/api/launcher/files/") || url.contains("?v=") || url.contains("&v=")) return url;
        return url + (url.contains("?") ? "&" : "?") + "v=" + sha1;
    }

    private static String optString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return null;
        return obj.get(key).getAsString();
    }

    public static final class DeltaFile {
        public final String path, url, sha1, sha512, mode;
        public final long size;
        DeltaFile(String path, String url, String sha1, String sha512, long size, String mode) {
            this.path = path;
            this.url = url;
            this.sha1 = sha1;
            this.sha512 = sha512;
            this.size = size;
            this.mode = mode;
        }
    }

    public static final class DeltaManifest {
        public final String packVersion, packUpdatedAt, androidLatestVersion, minAndroidVersion, apkDownloadUrl;
        public final List<DeltaFile> files;
        DeltaManifest(String packVersion, String packUpdatedAt, String androidLatestVersion,
                      String minAndroidVersion, String apkDownloadUrl, List<DeltaFile> files) {
            this.packVersion = packVersion;
            this.packUpdatedAt = packUpdatedAt;
            this.androidLatestVersion = androidLatestVersion;
            this.minAndroidVersion = minAndroidVersion;
            this.apkDownloadUrl = apkDownloadUrl;
            this.files = files;
        }
    }

    public static final class DeltaPlan {
        public final List<DeltaFile> toDownload;
        public final List<String> toDelete;
        public final long totalBytes;
        DeltaPlan(List<DeltaFile> toDownload, List<String> toDelete, long totalBytes) {
            this.toDownload = toDownload;
            this.toDelete = toDelete;
            this.totalBytes = totalBytes;
        }
        public boolean isUpToDate() { return toDownload.isEmpty() && toDelete.isEmpty(); }
    }

    public static final class SyncResult {
        public final int downloaded, skipped, deleted, backedUp;
        public final long bytes;
        SyncResult(int downloaded, int skipped, int deleted, int backedUp, long bytes) {
            this.downloaded = downloaded;
            this.skipped = skipped;
            this.deleted = deleted;
            this.backedUp = backedUp;
            this.bytes = bytes;
        }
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
                String hex = toHex(digest.digest());
                if (count != size || !hash.contentEquals(hex)) throw new IOException("File verification failed");
                moveReplace(tmp, target);
            } finally { Files.deleteIfExists(tmp.toPath()); }
        }
    }
}
