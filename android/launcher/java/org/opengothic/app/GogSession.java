package org.opengothic.app;

import android.net.Uri;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.opengothic.launcher.R;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.InflaterInputStream;

/**
 * Talks to GOG over HTTPS: OAuth2 sign-in/refresh, owned games lookup, and GOG Galaxy Gen 2 depot downloads.
 */
final class GogSession {
    static final String CLIENT_ID = "46899977096215655";
    private static final String CLIENT_SECRET = "9d85c43b1482497dbbce61f6e4aa173a433796eeae2ca8c5f6129f2dc4de46d9";
    static final String REDIRECT_URI = "https://embed.gog.com/on_login_success?origin=client";
    static final String AUTH_URL = "https://auth.gog.com/auth?client_id=" + CLIENT_ID
            + "&redirect_uri=https%3A%2F%2Fembed.gog.com%2Fon_login_success%3Forigin%3Dclient"
            + "&response_type=code&layout=client2";

    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 30000;

    static final class Failure extends Exception {
        /** True when the stored GOG session is no longer valid and the user must sign in again. */
        final boolean signIn;

        Failure(String message, boolean signIn) {
            super(message);
            this.signIn = signIn;
        }
    }

    interface Progress {
        void status(String text);
        void bytes(long done, long total);
    }

    private static final class Chunk {
        final String md5;
        final String compressedMd5;
        final long size;
        final boolean compressed;

        Chunk(String md5, String compressedMd5, long size) {
            this.md5 = md5;
            this.compressedMd5 = compressedMd5;
            this.size = size;
            this.compressed = compressedMd5 != null && !compressedMd5.isEmpty();
        }

        String hash() {
            return compressed ? compressedMd5 : md5;
        }
    }

    private static final class DepotFile {
        final String relPath;
        final String productId;
        final List<Chunk> chunks;
        final long size;

        DepotFile(String relPath, String productId, List<Chunk> chunks, long size) {
            this.relPath = relPath;
            this.productId = productId;
            this.chunks = chunks;
            this.size = size;
        }
    }

    private static final class SecureLink {
        final String urlFormat;
        final Map<String, String> params;

        SecureLink(String urlFormat, Map<String, String> params) {
            this.urlFormat = urlFormat;
            this.params = params;
        }

        String forHash(String hash) {
            String basePath = params.get("path");
            if (basePath == null) basePath = "";
            while (basePath.endsWith("/")) basePath = basePath.substring(0, basePath.length() - 1);
            String chunkPath = basePath + "/" + hash.substring(0, 2) + "/" + hash.substring(2, 4) + "/" + hash;
            String url = urlFormat.replace("{path}", chunkPath);
            for (Map.Entry<String, String> e : params.entrySet()) {
                if ("path".equals(e.getKey())) continue;
                url = url.replace("{" + e.getKey() + "}", e.getValue());
            }
            return url;
        }
    }

    private volatile boolean cancelled;
    private String accessToken;
    private String userId = "";
    private String build;
    private long published;

    void cancel() {
        cancelled = true;
    }

    /** Exchanges the OAuth authorization code from WebView for tokens and saves the session. */
    void signInWithCode(String code, GogStore store) throws Failure {
        try {
            String url = "https://auth.gog.com/token?client_id=" + CLIENT_ID
                    + "&client_secret=" + CLIENT_SECRET
                    + "&grant_type=authorization_code"
                    + "&code=" + URLEncoder.encode(code, "UTF-8")
                    + "&redirect_uri=" + URLEncoder.encode(REDIRECT_URI, "UTF-8");
            JSONObject tok = getJson(url, null);
            accessToken = tok.getString("access_token");
            String refresh = tok.getString("refresh_token");
            userId = tok.optString("user_id", "");
            String[] profile = fetchProfile(userId);
            String username = profile[0];
            String avatar = profile[1];
            String account = username != null && !username.isEmpty() ? username : (userId.isEmpty() ? "gog" : userId);
            if (!store.save(new GogStore.Session(account, refresh))) {
                throw new Failure("Could not save the GOG session on this device.", false);
            }
            store.saveProfile(username, avatar);
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            Log.w("OpenGothic/GOG", "code exchange failed", e);
            throw new Failure(App.text(R.string.og_gog_sign_in_failed), false);
        }
    }

    /** Refreshes the access token from the stored refresh token, saving any rotated refresh token. */
    void resume(GogStore store) throws Failure {
        GogStore.Session saved = store.load();
        if (saved == null) throw new Failure(App.text(R.string.og_gog_session_ended), true);
        try {
            String url = "https://auth.gog.com/token?client_id=" + CLIENT_ID
                    + "&client_secret=" + CLIENT_SECRET
                    + "&grant_type=refresh_token"
                    + "&refresh_token=" + URLEncoder.encode(saved.refreshToken, "UTF-8");
            JSONObject tok = getJson(url, null);
            accessToken = tok.getString("access_token");
            String uid = tok.optString("user_id", "");
            if (!uid.isEmpty()) userId = uid;
            String nextRefresh = tok.optString("refresh_token", "");
            if (!nextRefresh.isEmpty() && !nextRefresh.equals(saved.refreshToken)) {
                store.save(new GogStore.Session(saved.account, nextRefresh));
            }
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            Log.w("OpenGothic/GOG", "token refresh failed", e);
            throw new Failure(App.text(R.string.og_gog_connection_failed), false);
        }
    }

    /** Reads the user's owned supported games and their available Gen 2 Windows languages/sizes. */
    void readLibrary(GogStore store) throws Failure {
        try {
            String[] profile = fetchProfile(userId);
            store.saveProfile(profile[0], profile[1]);

            Set<Integer> allOwned = ownedProducts();
            Set<Integer> supported = new HashSet<>();
            for (Library.Game g : Library.GAMES) {
                if (g.gogId != 0 && allOwned.contains(g.gogId)) supported.add(g.gogId);
            }
            if (allOwned.contains(Library.HARDCORE_GOG)) supported.add(Library.HARDCORE_GOG);
            store.saveOwned(supported);

            for (Library.Game g : Library.ALL) {
                if (g.gogId != 0 && supported.contains(g.gogId)) {
                    Map<String, Long> sizes = fetchLanguages(g);
                    if (!sizes.isEmpty()) store.saveLanguages(g, sizes);
                    store.saveBuild(g, build, published);
                }
            }
        } catch (Failure e) {
            throw e;
        } catch (Exception e) {
            Log.w("OpenGothic/GOG", "readLibrary failed", e);
            throw new Failure(App.text(R.string.og_gog_connection_failed), false);
        }
    }

    /** Games and DLC of the account by product ID. */
    private Set<Integer> ownedProducts() throws IOException, JSONException, Failure {
        JSONArray owned = getJson("https://embed.gog.com/user/data/games", accessToken).optJSONArray("owned");
        Set<Integer> ret = new HashSet<>();
        for (int i = 0; owned != null && i < owned.length(); ++i) ret.add(owned.optInt(i, 0));
        return ret;
    }

    /** The build of the last game this session asked about, changes with every version. */
    String build() {
        return build;
    }

    /** When that build came out, in milliseconds, 0 when unknown. */
    long published() {
        return published;
    }

    /**
     * Downloads the game's GOG Gen 2 depot files directly into staging (only Data, _work, System ini files). Files already there
     * are checked, and only the parts that do not match are downloaded.
     */
    void download(Library.Game game, File staging, String language, GogStore store, Progress progress) throws Failure {
        ExecutorService pool = null;
        try {
            if (game.gogId == 0) throw new Failure("This game is not available on GOG.", false);
            if (!staging.exists() && !staging.mkdirs()) {
                throw new Failure(App.text(R.string.og_storage_unavailable), false);
            }

            progress.status(App.text(R.string.og_connecting));
            JSONObject manifest = fetchBuildManifest(game);
            JSONArray depots = manifest.optJSONArray("depots");
            if (depots == null || depots.length() == 0) {
                throw new Failure("No Windows build found on GOG.", false);
            }

            String wantedLang = normalizeLang(language, depots);
            List<DepotFile> files = new ArrayList<>();
            Map<String, SecureLink> links = new HashMap<>();
            long totalSize = 0;

            for (int i = 0; i < depots.length(); ++i) {
                checkCancelled();
                JSONObject dep = depots.optJSONObject(i);
                if (dep == null || !depotMatchesLanguage(dep, wantedLang)) continue;
                String hash = dep.optString("manifest", "");
                String productId = dep.optString("productId", String.valueOf(game.gogId));
                if (hash.length() < 4) continue;

                JSONObject dm = getZlibJson("https://gog-cdn-fastly.gog.com/content-system/v2/meta/"
                        + hash.substring(0, 2) + "/" + hash.substring(2, 4) + "/" + hash);
                JSONObject depotObj = dm.optJSONObject("depot");
                JSONArray items = depotObj == null ? null : depotObj.optJSONArray("items");
                if (items == null) continue;

                for (int j = 0; j < items.length(); ++j) {
                    JSONObject item = items.optJSONObject(j);
                    if (item == null || !"DepotFile".equals(item.optString("type"))) continue;
                    String rawPath = item.optString("path", "").replace('\\', '/');
                    List<String> parts = splitPath(rawPath);
                    int at = gameSubfolder(parts);
                    if (at < 0) continue;
                    String rel = String.join("/", parts.subList(at, parts.size()));
                    JSONArray chArr = item.optJSONArray("chunks");
                    List<Chunk> chunks = new ArrayList<>();
                    long fileSize = 0;
                    if (chArr != null) {
                        for (int k = 0; k < chArr.length(); ++k) {
                            JSONObject c = chArr.optJSONObject(k);
                            if (c == null) continue;
                            long sz = c.optLong("size", 0);
                            chunks.add(new Chunk(c.optString("md5", ""), c.optString("compressedMd5", ""), sz));
                            fileSize += sz;
                        }
                    }
                    files.add(new DepotFile(rel, productId, chunks, fileSize));
                    totalSize += fileSize;
                }
            }

            if (files.isEmpty()) {
                throw new Failure(App.text(R.string.og_err_unrecognized, game.title), false);
            }

            // Fetch secure CDN links per productId
            Set<String> missing = new HashSet<>();
            for (DepotFile df : files) {
                if (links.containsKey(df.productId) || missing.contains(df.productId)) continue;
                try {
                    links.put(df.productId, fetchSecureLink(df.productId));
                } catch (IOException | Failure e) {
                    // A build lists the files of every DLC, also of the ones the account does not have
                    if (df.productId.equals(String.valueOf(game.gogId)) || ownedProducts().contains(Integer.parseInt(df.productId))) throw e;
                    missing.add(df.productId);
                }
            }
            for (DepotFile df : files) if (missing.contains(df.productId)) totalSize -= df.size;
            files.removeIf(df -> missing.contains(df.productId));

            final long totalBytes = Math.max(1, totalSize);
            final AtomicLong doneBytes = new AtomicLong();
            final AtomicLong lastReport = new AtomicLong();
            final AtomicReference<Throwable> firstError = new AtomicReference<>();

            pool = Executors.newFixedThreadPool(4);
            List<Future<?>> futures = new ArrayList<>();
            for (final DepotFile df : files) {
                futures.add(pool.submit(() -> {
                    if (cancelled || firstError.get() != null) return;
                    try {
                        downloadDepotFile(df, staging, links, doneBytes, totalBytes, lastReport, progress);
                    } catch (Throwable t) {
                        firstError.compareAndSet(null, t);
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception e) {
                    firstError.compareAndSet(null, e);
                }
            }
            checkCancelled();
            Throwable err = firstError.get();
            if (err != null) {
                if (err instanceof Failure) throw (Failure) err;
                if (err instanceof InterruptedIOException) throw (InterruptedIOException) err;
                throw new IOException(err);
            }
            progress.bytes(totalBytes, totalBytes);
        } catch (Failure e) {
            throw e;
        } catch (InterruptedIOException e) {
            throw new Failure("Cancelled", false);
        } catch (Exception e) {
            Log.e("OpenGothic/GOG", "download failed", e);
            throw new Failure(App.text(R.string.og_err_download, e), false);
        } finally {
            if (pool != null) pool.shutdownNow();
        }
    }

    private void downloadDepotFile(DepotFile df, File staging, Map<String, SecureLink> links,
                                   AtomicLong doneBytes, long totalBytes, AtomicLong lastReport,
                                   Progress progress) throws IOException, Failure, JSONException {
        File outFile = new File(staging, df.relPath);
        byte[] buf = new byte[64 * 1024];
        // An update can change an archive and keep its size, so the size alone does not tell
        boolean[] have = new boolean[df.chunks.size()];
        if (outFile.isFile()) {
            boolean complete = outFile.length() == df.size;
            try (RandomAccessFile old = new RandomAccessFile(outFile, "r")) {
                long at = 0;
                for (int i = 0; i < have.length; ++i) {
                    checkCancelled();
                    Chunk c = df.chunks.get(i);
                    have[i] = GameFiles.hasPart(old, at, c.size, c.md5, buf);
                    complete &= have[i];
                    at += c.size;
                    if (have[i]) reportProgress(doneBytes.addAndGet(c.size), totalBytes, lastReport, progress);
                }
            }
            if (complete) return;
        }
        File parent = outFile.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            synchronized (GogSession.class) {
                if (!parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create " + parent);
                }
            }
        }
        File part = new File(parent, outFile.getName() + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            long at = 0;
            for (int i = 0; i < have.length; ++i) {
                checkCancelled();
                Chunk c = df.chunks.get(i);
                if (have[i]) GameFiles.copyPart(outFile, at, c.size, out, buf);
                else if (c.size > 0) downloadChunk(df.productId, c, links, out, buf, doneBytes, totalBytes, lastReport, progress);
                at += c.size;
            }
        } catch (IOException | Failure | JSONException e) {
            if (part.exists()) part.delete();
            throw e;
        }
        if (outFile.exists()) outFile.delete();
        if (!part.renameTo(outFile)) throw new IOException("Could not move " + outFile.getName());
    }

    private void downloadChunk(String productId, Chunk c, Map<String, SecureLink> links,
                               FileOutputStream out, byte[] buf, AtomicLong doneBytes,
                               long totalBytes, AtomicLong lastReport, Progress progress)
            throws IOException, Failure, JSONException {
        String hash = c.hash();
        for (int attempt = 0; attempt < 3; ++attempt) {
            checkCancelled();
            SecureLink link;
            synchronized (links) {
                link = links.get(productId);
            }
            String url = link.forHash(hash);
            HttpURLConnection conn = open(url, null);
            try {
                int code = conn.getResponseCode();
                if ((code == 401 || code == 403) && attempt < 2) {
                    SecureLink fresh = fetchSecureLink(productId);
                    synchronized (links) {
                        links.put(productId, fresh);
                    }
                    continue;
                }
                if (code != 200) {
                    if (attempt < 2) continue;
                    throw new IOException("HTTP " + code + " fetching chunk " + hash);
                }
                try (InputStream raw = conn.getInputStream();
                     InputStream in = c.compressed ? new InflaterInputStream(raw) : raw) {
                    for (int n; (n = in.read(buf)) >= 0; ) {
                        checkCancelled();
                        if (n == 0) continue;
                        out.write(buf, 0, n);
                        long done = doneBytes.addAndGet(n);
                        reportProgress(done, totalBytes, lastReport, progress);
                    }
                }
                return;
            } finally {
                conn.disconnect();
            }
        }
    }

    private static void reportProgress(long done, long total, AtomicLong lastReport, Progress progress) {
        long now = System.currentTimeMillis();
        long prev = lastReport.get();
        if (now - prev >= 250 && lastReport.compareAndSet(prev, now)) {
            progress.bytes(done, total);
        }
    }

    private JSONObject fetchBuildManifest(Library.Game game) throws IOException, JSONException, Failure {
        JSONObject builds = getJson("https://content-system.gog.com/products/" + game.gogId + "/os/windows/builds?generation=2", accessToken);
        JSONArray items = builds.optJSONArray("items");
        if (items == null || items.length() == 0) throw new IOException("No Gen 2 builds for " + game.gogId);
        JSONObject chosen = null;
        for (int i = 0; i < items.length(); ++i) {
            JSONObject b = items.optJSONObject(i);
            if (b != null && (game.branch == null ? b.isNull("branch") : game.branch.equals(b.optString("branch")))) {
                chosen = b;
                break;
            }
        }
        if (chosen == null && game.branch != null) throw new IOException("No build " + game.branch + " for " + game.gogId);
        if (chosen == null) chosen = items.optJSONObject(0);
        build = chosen.optString("build_id", "");
        Date date = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT).parse(chosen.optString("date_published"), new ParsePosition(0));
        published = date == null ? 0 : date.getTime();
        String link = chosen.getString("link");
        return getZlibJson(link);
    }

    private Map<String, Long> fetchLanguages(Library.Game game) throws IOException, JSONException, Failure {
        JSONObject manifest = fetchBuildManifest(game);
        JSONArray depots = manifest.optJSONArray("depots");
        Map<String, Long> sizes = new LinkedHashMap<>();
        if (depots == null) return sizes;

        long common = 0;
        Map<String, Long> perLang = new LinkedHashMap<>();
        for (int i = 0; i < depots.length(); ++i) {
            JSONObject dep = depots.optJSONObject(i);
            if (dep == null) continue;
            long size = dep.optLong("size", 0);
            JSONArray langs = dep.optJSONArray("languages");
            if (langs == null || langs.length() == 0) {
                common += size;
                continue;
            }
            boolean isCommon = false;
            for (int j = 0; j < langs.length(); ++j) {
                if ("*".equals(langs.optString(j))) {
                    isCommon = true;
                    break;
                }
            }
            if (isCommon) {
                common += size;
            } else {
                for (int j = 0; j < langs.length(); ++j) {
                    String l = langs.optString(j, "");
                    if (!l.isEmpty()) perLang.put(l, perLang.getOrDefault(l, 0L) + size);
                }
            }
        }
        if (perLang.isEmpty()) {
            if (common > 0) sizes.put("en-US", common);
        } else {
            for (Map.Entry<String, Long> e : perLang.entrySet()) {
                sizes.put(e.getKey(), e.getValue() + common);
            }
        }
        return sizes;
    }

    private SecureLink fetchSecureLink(String productId) throws IOException, JSONException, Failure {
        JSONObject obj = getJson("https://content-system.gog.com/products/" + productId
                + "/secure_link?_version=2&generation=2&path=/", accessToken);
        JSONArray urls = obj.optJSONArray("urls");
        if (urls == null || urls.length() == 0) throw new IOException("No secure_link URLs for " + productId);
        JSONObject first = urls.getJSONObject(0);
        String format = first.getString("url_format");
        Map<String, String> params = new HashMap<>();
        JSONObject p = first.optJSONObject("parameters");
        if (p != null) {
            Iterator<String> keys = p.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                params.put(k, String.valueOf(p.get(k)));
            }
        }
        return new SecureLink(format, params);
    }

    private static String normalizeLang(String lang, JSONArray depots) {
        if (lang == null || lang.isEmpty()) return "en-US";
        if (lang.contains("-")) return lang;
        // Map short codes ("en", "de", "pl", ...) to matching BCP-47 tag present in depots
        String prefix = "cz".equals(lang) ? "cs-" : (lang + "-");
        for (int i = 0; i < depots.length(); ++i) {
            JSONObject dep = depots.optJSONObject(i);
            JSONArray langs = dep == null ? null : dep.optJSONArray("languages");
            if (langs == null) continue;
            for (int j = 0; j < langs.length(); ++j) {
                String l = langs.optString(j, "");
                if (l.startsWith(prefix)) return l;
            }
        }
        return "en-US";
    }

    private static boolean depotMatchesLanguage(JSONObject dep, String wantedLang) {
        JSONArray langs = dep.optJSONArray("languages");
        if (langs == null || langs.length() == 0) return true;
        for (int i = 0; i < langs.length(); ++i) {
            String l = langs.optString(i, "");
            if ("*".equals(l) || wantedLang.equalsIgnoreCase(l)) return true;
        }
        return false;
    }

    private static List<String> splitPath(String path) {
        List<String> out = new ArrayList<>();
        for (String part : path.split("/")) {
            if (!part.isEmpty() && !part.equals(".") && !part.equals("..")) out.add(part);
        }
        return out;
    }

    private static int gameSubfolder(List<String> parts) {
        for (int i = 0; i < parts.size() - 1; ++i) {
            String name = parts.get(i);
            if (name.equalsIgnoreCase("Data") || name.equalsIgnoreCase("_work")) return i;
            if (name.equalsIgnoreCase("System")) {
                String file = parts.get(parts.size() - 1);
                boolean ini = i == parts.size() - 2 &&
                        (file.equalsIgnoreCase("GothicGame.ini") || file.equalsIgnoreCase("TheChroniclesOfMyrtana.ini"));
                return ini ? i : -1;
            }
        }
        return -1;
    }

    /** Returns {username, avatarUrl} from GOG users API. */
    private String[] fetchProfile(String fallbackUserId) {
        String username = "";
        String avatar = "";
        String uid = fallbackUserId == null ? "" : fallbackUserId;
        if (!uid.isEmpty()) {
            try {
                JSONObject u = getJson("https://users.gog.com/users/" + uid, accessToken);
                username = u.optString("username", "");
                avatar = extractAvatar(u);
            } catch (Exception ignored) {
                // Avatar is optional
            }
        }
        return new String[] {username, avatar};
    }

    private static String extractAvatar(JSONObject obj) {
        Object av = obj.opt("avatar");
        if (av instanceof String) {
            String s = (String) av;
            if (s.startsWith("http")) return s;
            if (s.startsWith("//")) return "https:" + s;
        } else if (av instanceof JSONObject) {
            JSONObject a = (JSONObject) av;
            for (String k : new String[] {"medium", "sdk_img_184", "large", "small", "medium_2x", "small_2x", "menu_small_2", "menu_small"}) {
                String s = a.optString(k, "");
                if (s.startsWith("http")) return s;
                if (s.startsWith("//")) return "https:" + s;
            }
            Iterator<String> keys = a.keys();
            while (keys.hasNext()) {
                String s = a.optString(keys.next(), "");
                if (s.startsWith("http")) return s;
                if (s.startsWith("//")) return "https:" + s;
            }
        }
        return "";
    }

    private JSONObject getZlibJson(String url) throws IOException, JSONException, Failure {
        byte[] raw = getBytes(url, null);
        // GOG v2 meta endpoints are zlib-compressed JSON; fall back to raw UTF-8 if uncompressed
        try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(raw))) {
            return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new JSONObject(new String(raw, StandardCharsets.UTF_8));
        }
    }

    private JSONObject getJson(String url, String bearer) throws IOException, JSONException, Failure {
        return new JSONObject(new String(getBytes(url, bearer), StandardCharsets.UTF_8));
    }

    private byte[] getBytes(String url, String bearer) throws IOException, Failure {
        HttpURLConnection conn = open(url, bearer);
        try {
            int code = conn.getResponseCode();
            if (code == 401 || (code == 400 && url.contains("/token"))) {
                throw new Failure(App.text(R.string.og_gog_session_ended), true);
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " from " + Uri.parse(url).getHost());
            }
            try (InputStream in = conn.getInputStream()) {
                return readAll(in);
            }
        } finally {
            conn.disconnect();
        }
    }

    private byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        for (int n; (n = in.read(buf)) >= 0; ) {
            checkCancelled();
            if (n > 0) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static HttpURLConnection open(String url, String bearer) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT);
        conn.setReadTimeout(READ_TIMEOUT);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "GothicLauncher");
        if (bearer != null) conn.setRequestProperty("Authorization", "Bearer " + bearer);
        return conn;
    }

    private void checkCancelled() throws InterruptedIOException {
        if (cancelled) throw new InterruptedIOException("Cancelled");
    }
}
