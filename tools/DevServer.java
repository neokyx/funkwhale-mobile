import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import io.github.neokyx.funkwhalemobile.CoverCache;
import io.github.neokyx.funkwhalemobile.FunkwhaleApi;
import io.github.neokyx.funkwhalemobile.PlayQueue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Fait tourner l'interface dans un navigateur de bureau, avec le vrai code réseau, le vrai cache
 * de pochettes et la vraie file d'attente de l'app, et un serveur Funkwhale réel. Voir tools/dev.sh.
 * Réservé au développement : écoute seulement sur 127.0.0.1.
 */
public final class DevServer {

    private static final class MemoryStore implements FunkwhaleApi.Store {
        private String base, root = "/api/v1", token, user;
        private boolean guest;
        public synchronized String baseUrl() { return base; }
        public synchronized String apiRoot() { return root; }
        public synchronized String token() { return token; }
        public synchronized String user() { return user; }
        public synchronized boolean guest() { return guest; }
        public synchronized void save(String b, String r, String t, String u) { base = b; root = r; token = t; user = u; guest = t == null; }
        public synchronized void setApiRoot(String r) { root = r; }
        public synchronized void clear() { token = null; user = null; guest = false; }
    }

    private static final PlayQueue queue = new PlayQueue();

    /** Les mêmes commandes que PlayerService, sans le son : dev-bridge.js s'en charge. */
    private static synchronized JSONObject player(String cmd, JSONObject a) throws JSONException {
        boolean load = false;
        if (cmd.equals("playerPlay")) { queue.set(a.getJSONArray("tracks"), a.optInt("index"), a.optBoolean("shuffle")); load = true; }
        else if (cmd.equals("playerNext")) { load = queue.next(a.optBoolean("automatic")); if (!load) queue.jump(0); }
        else if (cmd.equals("playerPrevious")) load = queue.previous();
        else if (cmd.equals("playerJump")) load = queue.jump(a.getInt("index"));
        else if (cmd.equals("playerAdd")) { load = queue.size() == 0; queue.add(a.getJSONArray("tracks"), a.optBoolean("next")); }
        else if (cmd.equals("playerRemove")) load = queue.remove(a.getInt("index"));
        else if (cmd.equals("playerRepeat")) queue.setRepeat(a.getString("mode"));
        else if (cmd.equals("playerShuffle")) queue.setShuffle(a.getBoolean("on"));
        else if (cmd.equals("playerStop")) queue.clear();
        else if (!cmd.equals("playerState")) return null;
        return new JSONObject().put("load", load).put("index", queue.index()).put("revision", queue.revision())
                .put("repeat", queue.repeat()).put("shuffle", queue.shuffled()).put("queue", queue.tracks());
    }

    public static void main(String[] args) throws Exception {
        final Path assets = Paths.get(args[0]).toRealPath();
        final Path shim = Paths.get(args[1]);
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 8090;
        final FunkwhaleApi api = new FunkwhaleApi(new MemoryStore(), "dev");
        final CoverCache covers = new CoverCache(Files.createTempDirectory("covers").toFile(), api);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newFixedThreadPool(12));
        server.createContext("/bridge", new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                JSONObject reply = new JSONObject();
                try {
                    JSONObject call = new JSONObject(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    reply.put("id", call.getInt("id"));
                    try {
                        String cmd = call.getString("cmd");
                        JSONObject a = call.getJSONObject("args");
                        JSONObject result = cmd.startsWith("player") ? player(cmd, a) : api.handle(cmd, a);
                        if (cmd.equals("logout")) { covers.clear(); player("playerStop", a); }
                        reply.put("ok", result != null);
                        if (result != null) reply.put("result", result); else reply.put("code", "unavailable");
                    } catch (FunkwhaleApi.Failure e) {
                        reply.put("ok", false).put("code", e.code).put("message", e.getMessage());
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
                respond(x, 200, "application/json", reply.toString().getBytes(StandardCharsets.UTF_8));
            }
        });
        server.createContext("/cover", new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                try {
                    respond(x, 200, "image/jpeg", covers.get(URLDecoder.decode(x.getRequestURI().getRawQuery().substring(2), "UTF-8")));
                } catch (FunkwhaleApi.Failure e) {
                    respond(x, 404, "text/plain", e.code.getBytes(StandardCharsets.UTF_8));
                }
            }
        });
        server.createContext("/sound", new HttpHandler() {
            private String kept = "";
            private byte[] sound;

            private synchronized byte[] load(String listen) throws IOException, FunkwhaleApi.Failure {
                if (listen.equals(kept)) return sound;
                FunkwhaleApi.Stream stream = api.stream(listen, 0);
                HttpURLConnection c = (HttpURLConnection) new URL(stream.url).openConnection();
                if (stream.authorization != null) c.setRequestProperty("Authorization", stream.authorization);
                try (InputStream in = c.getInputStream()) { sound = in.readAllBytes(); }
                kept = listen;
                return sound;
            }

            public void handle(HttpExchange x) throws IOException {
                try {
                    byte[] all = load(URLDecoder.decode(x.getRequestURI().getRawQuery().substring(2), "UTF-8"));
                    String range = x.getRequestHeaders().getFirst("Range"); // Sans lui, impossible d'avancer dans le morceau.
                    if (range == null) { respond(x, 200, "audio/mpeg", all); return; }
                    String[] ends = range.replace("bytes=", "").split("-");
                    int from = Integer.parseInt(ends[0]);
                    int to = ends.length > 1 ? Integer.parseInt(ends[1]) : all.length - 1;
                    x.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + to + "/" + all.length);
                    respond(x, 206, "audio/mpeg", Arrays.copyOfRange(all, from, to + 1));
                } catch (FunkwhaleApi.Failure e) {
                    respond(x, 404, "text/plain", e.code.getBytes(StandardCharsets.UTF_8));
                }
            }
        });
        server.createContext("/", new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                String path = x.getRequestURI().getPath();
                if (path.equals("/")) path = "/index.html";
                if (path.equals("/dev-bridge.js")) { respond(x, 200, "text/javascript", Files.readAllBytes(shim)); return; }
                Path file = assets.resolve(path.substring(1)).normalize();
                if (!file.startsWith(assets) || !Files.isRegularFile(file)) { respond(x, 404, "text/plain", new byte[0]); return; }
                byte[] body = Files.readAllBytes(file);
                if (path.equals("/index.html")) {
                    body = new String(body, StandardCharsets.UTF_8)
                            .replace("connect-src 'none'", "connect-src 'self'; media-src 'self'")
                            .replace("<script type=\"module\"", "<script src=\"dev-bridge.js\"></script>\n<script type=\"module\"")
                            .getBytes(StandardCharsets.UTF_8);
                }
                String type = path.endsWith(".js") ? "text/javascript" : path.endsWith(".css") ? "text/css"
                        : path.endsWith(".html") ? "text/html" : path.endsWith(".woff2") ? "font/woff2" : "text/plain";
                respond(x, 200, type + (type.startsWith("text/") ? "; charset=utf-8" : ""), body);
            }
        });
        server.start();
        System.out.println("http://127.0.0.1:" + port);
    }

    private static void respond(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) try (OutputStream out = x.getResponseBody()) { out.write(body); }
        x.close();
    }
}
