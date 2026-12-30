package io.github.neokyx.funkwhalemobile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.net.ssl.SSLException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Client de l'API de Funkwhale, versions 1.x (/api/v1) et 2.x (/api/v2).
 * N'utilise aucune classe Android, ce qui permet de l'exécuter tel quel
 * sur un PC (voir tools/DevServer.java).
 *
 * Le jeton reste de ce côté : il n'est jamais renvoyé à l'interface.
 */
public class FunkwhaleApi {

    /** Où sont conservés l'adresse du serveur et le jeton. */
    public interface Store {
        /** Origine du serveur, par exemple « https://musique.exemple.org ». */
        String baseUrl();
        /** « /api/v1 » ou « /api/v2 ». */
        String apiRoot();
        String token();
        String user();
        /** Vrai si l'on écoute sans compte. */
        boolean guest();
        /** token est null pour une écoute sans compte. */
        void save(String baseUrl, String apiRoot, String token, String user) throws Failure;
        void setApiRoot(String apiRoot);
        void clear();
    }

    /** Erreur prévue, avec un code stable que l'interface sait traduire. */
    public static final class Failure extends Exception {
        public final String code;

        public Failure(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** Adresse à donner au lecteur. authorization est null si le jeton ne doit pas y être envoyé. */
    public static final class Stream {
        public final String url;
        public final String authorization;

        Stream(String url, String authorization) {
            this.url = url;
            this.authorization = authorization;
        }
    }

    private static final class Response {
        int status;
        String location;
        byte[] body;

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /** Ce qu'on sait d'un serveur avant d'y envoyer un secret. */
    private static final class Pod {
        String base;
        String root;
        boolean open;
    }

    static final String V1 = "/api/v1";
    static final String V2 = "/api/v2";
    private static final String NODEINFO = "/api/v1/instance/nodeinfo/2.0/";
    private static final String APP_NAME = "Funkwhale Mobile";
    /** Funkwhale 2 refuse les droits groupés « read » et « write » : on les nomme un par un. */
    private static final String SCOPES = "read:libraries read:favorites read:playlists read:profile read:listenings"
            + " write:favorites write:playlists write:listenings";

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 25000;
    /** La conversion en MP3 et la récupération d'un morceau fédéré se font avant la première réponse. */
    private static final int STREAM_TIMEOUT_MS = 90000;
    private static final int MAX_JSON_BYTES = 12 * 1024 * 1024;
    private static final int MAX_COVER_BYTES = 10 * 1024 * 1024;
    private static final List<String> METHODS = Arrays.asList("GET", "POST", "DELETE");

    private final Store store;
    private final String userAgent;

    public FunkwhaleApi(Store store, String version) {
        this.store = store;
        this.userAgent = "FunkwhaleMobile/" + version + " (Android)";
    }

    /** Exécute une commande de l'interface, ou renvoie null si elle n'est pas pour cette classe. */
    public JSONObject handle(String cmd, JSONObject args) throws Failure, JSONException {
        if ("session".equals(cmd)) return session();
        if ("connect".equals(cmd)) return connect(args);
        if ("logout".equals(cmd)) {
            store.clear();
            return session();
        }
        if ("api".equals(cmd)) {
            return api(args.getString("method"), args.getString("path"), args.optJSONObject("body"));
        }
        return null;
    }

    private boolean connected() {
        return store.baseUrl() != null && (store.guest() || store.token() != null);
    }

    private JSONObject session() throws JSONException {
        JSONObject out = new JSONObject();
        out.put("connected", connected());
        out.put("baseUrl", store.baseUrl() == null ? JSONObject.NULL : store.baseUrl());
        out.put("user", store.user() == null ? JSONObject.NULL : store.user());
        out.put("guest", store.guest());
        out.put("api", V2.equals(store.apiRoot()) ? 2 : 1);
        return out;
    }

    // --- Connexion ---------------------------------------------------------

    private JSONObject connect(JSONObject args) throws Failure, JSONException {
        String mode = args.optString("mode", "account");
        Pod pod = probe(normalize(args.getString("url")));

        if ("guest".equals(mode)) {
            if (!pod.open) throw new Failure("guest_closed", "Anonymous access is disabled");
            store.save(pod.base, pod.root, null, null);
            return session();
        }

        String token;
        if ("token".equals(mode)) {
            token = args.optString("token", "").trim();
            if (!isHeaderSafe(token)) throw new Failure("wrong_token", "Invalid token");
        } else {
            token = tokenFor(pod, args.getString("username").trim(), args.getString("password"));
        }

        Response me = send(pod.base + pod.root + "/users/me/", "GET", null, "Bearer " + token, READ_TIMEOUT_MS);
        if (me.status == 403) throw new Failure("token_scope", "HTTP 403");
        String user = expectObject(me, "wrong_token").optString("username", "");
        if (user.length() == 0) throw new Failure("not_funkwhale", "Unexpected /users/me response");
        store.save(pod.base, pod.root, token, user);
        return session();
    }

    /**
     * Le mot de passe ne sert qu'ici, à obtenir un jeton aux droits limités. On reprend celui que
     * l'app a déjà créé pour ce compte, plutôt que d'en ajouter un à chaque connexion.
     */
    private String tokenFor(Pod pod, String username, String password) throws Failure, JSONException {
        String basic = "Basic " + base64((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        String apps = pod.base + pod.root + "/oauth/apps/";

        JSONArray known = expectObject(send(apps + "?page_size=50", "GET", null, basic, READ_TIMEOUT_MS),
                "wrong_credentials").optJSONArray("results");
        for (int i = 0; known != null && i < known.length(); i++) {
            JSONObject app = known.optJSONObject(i);
            if (app == null || !APP_NAME.equals(app.optString("name"))) continue;
            String token = app.isNull("token") ? "" : app.optString("token");
            if (words(app.optString("scopes")).equals(words(SCOPES)) && isHeaderSafe(token)) return token;
        }

        JSONObject body = new JSONObject();
        body.put("name", APP_NAME);
        body.put("scopes", SCOPES);
        body.put("redirect_uris", "urn:ietf:wg:oauth:2.0:oob");
        String token = expectObject(send(apps, "POST", body.toString(), basic, READ_TIMEOUT_MS), "wrong_credentials")
                .optString("token", "");
        if (!isHeaderSafe(token)) throw new Failure("no_token", "No token in response");
        return token;
    }

    private static Set<String> words(String text) {
        return new HashSet<String>(Arrays.asList(text.trim().split("\\s+")));
    }

    /** Accepte ce que les gens collent vraiment : « pod.org », « https://pod.org/library?page=2 », etc. */
    static String normalize(String input) throws Failure {
        String text = input.trim();
        if (text.length() == 0) throw new Failure("bad_url", "Empty address");
        if (!text.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) text = "https://" + text;
        try {
            URL url = new URL(text);
            String scheme = url.getProtocol().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) throw new Failure("bad_url", "Unsupported scheme");
            // Lettres (accents compris), chiffres, points, tirets ; ou une adresse IPv6 entre crochets.
            boolean host = url.getHost().matches("[\\p{L}\\p{N}_-]+(\\.[\\p{L}\\p{N}_-]+)*\\.?|\\[[0-9A-Fa-f:.]+\\]");
            if (!host || url.getUserInfo() != null) throw new Failure("bad_url", "Invalid host");
            return origin(url); // Funkwhale s'installe toujours à la racine d'un domaine.
        } catch (MalformedURLException e) {
            throw new Failure("bad_url", "Invalid address");
        }
    }

    private static String origin(URL url) {
        String scheme = url.getProtocol().toLowerCase(Locale.ROOT);
        String port = url.getPort() == -1 || url.getPort() == url.getDefaultPort() ? "" : ":" + url.getPort();
        return scheme + "://" + url.getHost().toLowerCase(Locale.ROOT) + port;
    }

    /** Vérifie que l'adresse répond comme un Funkwhale et trouve sa version, sans envoyer de secret. */
    private Pod probe(String base) throws Failure {
        Pod pod = new Pod();
        pod.base = base;
        Response info;
        for (int hop = 0; ; hop++) {
            try {
                info = send(pod.base + NODEINFO, "GET", null, null, READ_TIMEOUT_MS);
            } catch (Failure e) {
                if (!e.code.equals("timeout")) throw e;
                info = new Response(); // Les statistiques d'un petit serveur peuvent être longues à calculer.
                info.body = new byte[0];
            }
            if (!isRedirect(info)) break;
            if (hop == 4) throw new Failure("not_funkwhale", "Too many redirects");
            URL next;
            try {
                next = new URL(new URL(pod.base + NODEINFO), info.location);
            } catch (MalformedURLException e) {
                throw new Failure("not_funkwhale", "Invalid redirect");
            }
            // Une page de connexion ou de parking n'est pas le même serveur à une autre adresse.
            if (!next.getPath().replaceAll("/+$", "").equals(NODEINFO.replaceAll("/+$", ""))) {
                throw new Failure("not_funkwhale", "Redirected to " + next);
            }
            if (pod.base.startsWith("https://") && !next.getProtocol().equalsIgnoreCase("https")) {
                throw new Failure("insecure_redirect", "Redirected to plain HTTP");
            }
            String moved = normalize(next.toString());
            if (moved.equals(pod.base)) break;
            pod.base = moved;
        }

        // Cette page peut être en panne alors que la musique marche : elle ne donne qu'un indice.
        boolean two = true;
        Object data = info.status == 200 ? parse(info.text()) : null;
        if (data instanceof JSONObject) {
            JSONObject software = ((JSONObject) data).optJSONObject("software");
            if (software != null && software.has("name")
                    && !"funkwhale".equalsIgnoreCase(software.optString("name"))) {
                throw new Failure("not_funkwhale", "This is " + software.optString("name"));
            }
            if (software != null) two = !software.optString("version").matches("[01](\\D.*)?");
        }
        Response r = findRoot(pod, two);
        if (r == null) {
            throw new Failure(info.status >= 500 ? "server_down" : "not_funkwhale", "HTTP " + info.status);
        }
        return pod;
    }

    /** Essaie les deux versions de l'API sur la liste des albums ; renvoie null si aucune ne répond. */
    private Response findRoot(Pod pod, boolean twoFirst) throws Failure {
        String[] roots = twoFirst ? new String[] {V2, V1} : new String[] {V1, V2};
        Response down = null;
        for (String root : roots) {
            Response r = send(pod.base + root + "/albums/?page_size=1", "GET", null, null, READ_TIMEOUT_MS);
            Object data = parse(r.text());
            boolean open = r.status == 200 && data instanceof JSONObject && ((JSONObject) data).has("results");
            boolean closed = (r.status == 401 || r.status == 403) && data instanceof JSONObject;
            if (open || closed) {
                pod.root = root;
                pod.open = open;
                return r;
            }
            if (r.status == 429) throw new Failure("throttled", "HTTP 429");
            if (r.status >= 500) down = r;
        }
        if (down != null) throw new Failure("server_down", "HTTP " + down.status);
        return null;
    }

    // --- Appels API --------------------------------------------------------

    private JSONObject api(String method, String path, JSONObject body) throws Failure, JSONException {
        if (!connected()) throw new Failure("signed_out", "Not connected");
        if (!METHODS.contains(method) || !path.startsWith("/") || path.contains("..") || path.contains("#")) {
            throw new Failure("bad_request", "Invalid call");
        }
        String base = store.baseUrl();
        Response r = call(base + store.apiRoot() + path, method, body);
        Object data = parse(r.text());
        if (r.status == 404 && data == null && moved()) {
            r = call(base + store.apiRoot() + path, method, body);
            data = parse(r.text());
        }

        // Les jetons d'écoute temporaires du profil n'ont rien à faire dans l'interface.
        if (path.startsWith("/users/me") && data instanceof JSONObject) ((JSONObject) data).remove("tokens");
        JSONObject out = new JSONObject();
        out.put("status", r.status);
        out.put("api", V2.equals(store.apiRoot()) ? 2 : 1);
        out.put("data", data == null ? JSONObject.NULL : data);
        return out;
    }

    private Response call(String address, String method, JSONObject body) throws Failure {
        Response r = send(address, method, body == null ? null : body.toString(), authorization(), READ_TIMEOUT_MS);
        // Suivre une redirection enverrait le jeton à une autre adresse.
        if (isRedirect(r)) throw new Failure("redirected", "Redirected to " + r.location);
        return r;
    }

    /** Le serveur est-il passé de la version 1 à la 2 depuis la connexion ? Si oui, on s'adapte. */
    private boolean moved() throws Failure {
        Pod pod = new Pod();
        pod.base = store.baseUrl();
        String before = store.apiRoot();
        if (findRoot(pod, V1.equals(before)) == null || pod.root.equals(before)) return false;
        store.setApiRoot(pod.root);
        return true;
    }

    private String authorization() {
        String token = store.token();
        return token == null ? null : "Bearer " + token;
    }

    /** Signale une écoute, pour l'historique et les statistiques du compte. Sans compte, ne fait rien. */
    public void listened(long track) throws Failure, JSONException {
        if (store.token() != null) api("POST", "/history/listenings/", new JSONObject().put("track", track));
    }

    // --- Images et musique ---------------------------------------------------

    /** Télécharge une pochette. Le jeton n'accompagne que les demandes faites au serveur lui-même. */
    public byte[] cover(String address) throws Failure {
        if (!connected()) throw new Failure("signed_out", "Not connected");
        String current = local(address);
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = null;
            try {
                c = open(current, isHome(current) ? authorization() : null, READ_TIMEOUT_MS);
                c.setRequestProperty("Accept", "image/*");
                int status = c.getResponseCode();
                if (status >= 300 && status < 400 && c.getHeaderField("Location") != null) {
                    current = follow(current, c.getHeaderField("Location"));
                    continue;
                }
                String type = c.getContentType();
                if (status != 200 || type == null || !type.toLowerCase(Locale.ROOT).startsWith("image/")) {
                    throw new Failure("no_cover", "HTTP " + status);
                }
                return read(c.getInputStream(), MAX_COVER_BYTES);
            } catch (IOException e) {
                throw explain(e);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new Failure("no_cover", "Too many redirects");
    }

    /**
     * Prépare la lecture : vérifie que le morceau est accessible et suit les redirections, par exemple
     * vers un stockage S3, sans y envoyer le jeton. listen est le « listen_url » du morceau.
     */
    public Stream stream(String listen, int maxBitrate) throws Failure {
        if (!connected()) throw new Failure("signed_out", "Not connected");
        String path = listen.replaceFirst("^/api/v[12]/", store.apiRoot() + "/");
        if (!path.startsWith("/")) throw new Failure("bad_request", "Invalid track address");
        if (maxBitrate > 0) path += (path.contains("?") ? "&" : "?") + "to=mp3&max_bitrate=" + maxBitrate;
        String current = store.baseUrl() + path;
        boolean retried = false;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = null;
            try {
                String authorization = isHome(current) ? authorization() : null;
                c = open(current, authorization, STREAM_TIMEOUT_MS);
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Range", "bytes=0-0");
                int status = c.getResponseCode();
                if (status == 200 || status == 206) return new Stream(current, authorization);
                if (status >= 300 && status < 400 && c.getHeaderField("Location") != null) {
                    current = follow(current, c.getHeaderField("Location"));
                    continue;
                }
                if (status == 404 && !retried && isHome(current)) {
                    retried = true;
                    String before = store.apiRoot();
                    if (moved()) {
                        current = store.baseUrl() + path.replaceFirst("^" + before + "/", store.apiRoot() + "/");
                        continue;
                    }
                }
                if (status == 401) throw new Failure("unauthorized", "HTTP 401");
                if (status == 429) throw new Failure("throttled", "HTTP 429");
                throw new Failure(status >= 500 ? "server_down" : "unplayable", "HTTP " + status);
            } catch (IOException e) {
                throw explain(e);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new Failure("unplayable", "Too many redirects");
    }

    /**
     * Un serveur mal réglé peut annoncer ses fichiers en http:// ou sous un autre port que celui
     * utilisé : pour le même nom d'hôte, on garde l'adresse avec laquelle on s'est connecté.
     */
    private String local(String address) throws Failure {
        if (address.startsWith("/") && !address.startsWith("//")) return store.baseUrl() + address;
        try {
            URL url = new URL(address);
            URL home = new URL(store.baseUrl());
            if (!url.getProtocol().matches("(?i)https?")) throw new Failure("bad_request", "Unsupported scheme");
            return url.getHost().equalsIgnoreCase(home.getHost()) ? store.baseUrl() + url.getFile() : address;
        } catch (MalformedURLException e) {
            throw new Failure("bad_request", "Invalid address");
        }
    }

    private boolean isHome(String address) {
        try {
            return origin(new URL(address)).equals(store.baseUrl());
        } catch (MalformedURLException e) {
            return false;
        }
    }

    private static String follow(String from, String location) throws Failure {
        try {
            URL next = new URL(new URL(from), location);
            if (!next.getProtocol().matches("(?i)https?")) throw new Failure("redirected", "Unsupported scheme");
            if (from.startsWith("https://") && !next.getProtocol().equalsIgnoreCase("https")) {
                throw new Failure("insecure_redirect", "Redirected to plain HTTP");
            }
            return next.toString();
        } catch (MalformedURLException e) {
            throw new Failure("redirected", "Invalid redirect");
        }
    }

    // --- Réponses ------------------------------------------------------------

    private static boolean isRedirect(Response r) {
        return r.status >= 300 && r.status < 400 && r.location != null;
    }

    /** Objet JSON d'une réponse réussie ; refused est le code d'erreur à employer pour un 401. */
    private static JSONObject expectObject(Response r, String refused) throws Failure {
        if (r.status == 401) throw new Failure(refused, "HTTP 401");
        if (r.status == 429) throw new Failure("throttled", "HTTP 429");
        if (isRedirect(r)) throw new Failure("redirected", "Redirected to " + r.location);
        Object data = parse(r.text());
        if (r.status >= 200 && r.status < 300 && data instanceof JSONObject) return (JSONObject) data;
        if (data instanceof JSONObject && ((JSONObject) data).has("detail")) {
            throw new Failure("server", ((JSONObject) data).optString("detail"));
        }
        throw new Failure(r.status >= 500 ? "server_down" : "not_funkwhale", "HTTP " + r.status);
    }

    /** Un objet ou une liste, sinon null : la page d'erreur d'un serveur web n'est pas du JSON. */
    private static Object parse(String body) {
        String text = body.trim();
        if (!text.startsWith("{") && !text.startsWith("[")) return null;
        try {
            return new JSONTokener(text).nextValue();
        } catch (JSONException e) {
            return null;
        }
    }

    private static boolean isHeaderSafe(String value) {
        return value.matches("[\\x21-\\x7e]{1,4096}");
    }

    /** android.util.Base64 n'existe pas sur PC et java.util.Base64 date d'Android 8, notre minimum. */
    private static String base64(byte[] bytes) {
        return java.util.Base64.getEncoder().encodeToString(bytes);
    }

    // --- HTTP --------------------------------------------------------------

    private HttpURLConnection open(String address, String authorization, int readTimeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(readTimeout);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", userAgent);
        if (authorization != null) c.setRequestProperty("Authorization", authorization);
        return c;
    }

    private Response send(String address, String method, String body, String authorization, int readTimeout)
            throws Failure {
        HttpURLConnection c = null;
        try {
            c = open(address, authorization, readTimeout);
            c.setRequestMethod(method);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setDoOutput(true);
                // Longueur fixe : empêche Android de rejouer en silence un envoi.
                c.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = c.getOutputStream();
                try {
                    out.write(bytes);
                } finally {
                    out.close();
                }
            }
            Response r = new Response();
            r.status = c.getResponseCode();
            r.location = c.getHeaderField("Location");
            r.body = read(r.status >= 400 ? c.getErrorStream() : c.getInputStream(), MAX_JSON_BYTES);
            return r;
        } catch (IOException e) {
            throw explain(e);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static Failure explain(IOException e) {
        String message = String.valueOf(e.getMessage());
        if (e instanceof UnknownHostException) return new Failure("dns", message);
        if (e instanceof SocketTimeoutException) return new Failure("timeout", message);
        if (e instanceof SSLException) return new Failure("tls", message);
        if (e instanceof ConnectException || e instanceof NoRouteToHostException) return new Failure("refused", message);
        return new Failure("network", message);
    }

    private static byte[] read(InputStream in, int limit) throws IOException {
        if (in == null) return new byte[0];
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
                if (out.size() > limit) throw new IOException("Response too large");
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
