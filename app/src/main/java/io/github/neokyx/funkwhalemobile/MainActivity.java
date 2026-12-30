package io.github.neokyx.funkwhalemobile;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Unique écran natif. Il affiche l'interface embarquée (assets/), parle au serveur par
 * FunkwhaleApi, au lecteur par PlayerService, et relaie ce que seul Android sait faire :
 * partage, presse-papiers, vibration, barres système.
 */
public final class MainActivity extends Activity {

    /** Adresse réservée par Google aux fichiers embarqués ; rien n'y est jamais demandé au réseau. */
    private static final String ORIGIN = "https://appassets.androidplatform.net";
    private static final String ACTION_SHUFFLE = "io.github.neokyx.funkwhalemobile.SHUFFLE";
    private static final String ACTION_SEARCH = "io.github.neokyx.funkwhalemobile.SEARCH";

    private final ExecutorService worker = Executors.newFixedThreadPool(4);
    private FrameLayout root;
    private WebView web;
    private Shared shared;

    private PlayerService player;
    /** Commandes reçues avant que le lecteur soit relié. */
    private final List<Runnable> waiting = new ArrayList<Runnable>();

    private volatile boolean pageReady;
    private volatile boolean dark;
    private volatile int insetTop;
    private volatile int insetBottom;
    /** Raccourci touché avant que l'interface soit prête. */
    private volatile String pendingIntent;
    /** Rappel enregistré auprès d'Android 13 et plus, ou null. */
    private Object backGesture;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        shared = Shared.get(this);
        dark = isNight(getResources().getConfiguration());
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);

        root = new FrameLayout(this);
        web = createWebView();
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                return applyInsets(insets);
            }
        });
        setContentView(root);
        setBars(!dark);

        // Après une recréation, l'intention d'origine a déjà été traitée.
        if (state == null) pendingIntent = describe(getIntent());
        bindService(new Intent(this, PlayerService.class), connection, Context.BIND_AUTO_CREATE);
        web.loadUrl(ORIGIN + "/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String message = describe(intent);
        if (message == null) return;
        if (pageReady) emit("receive", message);
        else pendingIntent = message;
    }

    @Override
    protected void onStart() {
        super.onStart();
        web.onResume();
        emit("visible", "1");
    }

    /** Écran caché : l'interface s'arrête de dessiner, la musique continue dans PlayerService. */
    @Override
    protected void onStop() {
        web.onPause();
        super.onStop();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        dark = isNight(config);
        emit("nightChanged", dark ? "1" : "");
        emit("languageChanged", config.getLocales().get(0).toLanguageTag());
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        if (player != null) player.removeListener(listener);
        player = null;
        unbindService(connection);
        if (web != null) {
            root.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    // --- Lecteur ------------------------------------------------------------

    private final PlayerService.Listener listener = new PlayerService.Listener() {
        @Override
        public void onPlayer(String state) {
            emit("player", state);
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            player = ((PlayerService.Local) binder).service();
            player.setListener(listener);
            for (Runnable command : waiting) command.run();
            waiting.clear();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            player = null;
        }
    };

    private void withPlayer(Runnable command) {
        if (player != null) command.run();
        else waiting.add(command);
    }

    // --- Interface embarquée ----------------------------------------------

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private WebView createWebView() {
        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.addJavascriptInterface(new Bridge(), "FunkwhaleNative");
        view.setWebViewClient(new LocalClient());
        return view;
    }

    /** Sert les fichiers de l'APK et les pochettes, refuse tout le reste : la page n'a aucun accès au réseau. */
    private final class LocalClient extends WebViewClient {

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String path = uri.getPath();
            if (uri.toString().startsWith(ORIGIN + "/") && path != null && !path.contains("..")) {
                if (path.equals("/cover") && uri.getQueryParameter("u") != null) {
                    // Le type exact importe peu : la WebView reconnaît l'image à son contenu.
                    return new WebResourceResponse("image/jpeg", null, 200, "OK",
                            Collections.singletonMap("Cache-Control", "max-age=86400"),
                            new Cover(uri.getQueryParameter("u")));
                }
                try {
                    InputStream in = getAssets().open(path.substring(1));
                    return new WebResourceResponse(mimeType(path), "utf-8", 200, "OK",
                            Collections.singletonMap("Cache-Control", "no-store"), in);
                } catch (IOException e) {
                    // Fichier absent : réponse 404 ci-dessous.
                }
            }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                    Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            open(url);
            return true;
        }
    }

    /** Pochette téléchargée à la première lecture, pour ne pas retenir le fil réseau de la WebView. */
    private final class Cover extends InputStream {
        private final String address;
        private ByteArrayInputStream bytes;

        Cover(String address) {
            this.address = address;
        }

        private ByteArrayInputStream bytes() throws IOException {
            if (bytes == null) {
                try {
                    bytes = new ByteArrayInputStream(shared.covers.get(address));
                } catch (FunkwhaleApi.Failure e) {
                    throw new IOException(e.code);
                }
            }
            return bytes;
        }

        @Override
        public int read() throws IOException {
            return bytes().read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            return bytes().read(buffer, offset, length);
        }
    }

    private static String mimeType(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "text/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".woff2")) return "font/woff2";
        return "text/plain";
    }

    /** Appelle FunkwhaleApp.<fonction>("<message>") dans la page. */
    private void emit(final String function, final String message) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null || !pageReady) return;
                web.evaluateJavascript("FunkwhaleApp." + function + "(" + JSONObject.quote(message) + ")", null);
            }
        });
    }

    // --- Pont JavaScript ---------------------------------------------------

    public final class Bridge {

        /** État initial, lu de façon synchrone avant le premier affichage. */
        @JavascriptInterface
        public String env() {
            try {
                JSONObject out = new JSONObject();
                out.put("version", Shared.version(MainActivity.this));
                out.put("sdk", Build.VERSION.SDK_INT);
                out.put("dark", dark);
                out.put("lang", Locale.getDefault().toLanguageTag());
                out.put("insetTop", insetTop);
                out.put("insetBottom", insetBottom);
                return out.toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        /** L'interface est prête à recevoir des messages ; renvoie le raccourci en attente, s'il y en a un. */
        @JavascriptInterface
        public String ready() {
            pageReady = true;
            String message = pendingIntent;
            pendingIntent = null;
            emit("insets", insetTop + "," + insetBottom);
            return message == null ? "" : message;
        }

        @JavascriptInterface
        public void post(final String message) {
            if (worker.isShutdown()) return;
            worker.execute(new Runnable() {
                @Override
                public void run() {
                    process(message);
                }
            });
        }
    }

    private void process(String message) {
        JSONObject reply = new JSONObject();
        try {
            JSONObject call = new JSONObject(message);
            reply.put("id", call.getInt("id"));
            String cmd = call.getString("cmd");
            JSONObject args = call.optJSONObject("args");
            if (args == null) args = new JSONObject();
            try {
                JSONObject result = shared.api.handle(cmd, args);
                if (result == null) {
                    local(cmd, args, reply);
                    return;
                }
                if ("logout".equals(cmd)) forget();
                reply.put("ok", true);
                reply.put("result", result);
            } catch (FunkwhaleApi.Failure e) {
                reply.put("ok", false);
                reply.put("code", e.code);
                reply.put("message", e.getMessage());
            }
        } catch (JSONException e) {
            try {
                reply.put("ok", false);
                reply.put("code", "bad_request");
                reply.put("message", e.getMessage());
            } catch (JSONException ignored) {
                return;
            }
        }
        emit("reply", reply.toString());
    }

    /** Déconnexion : la musique s'arrête, la file et les pochettes disparaissent avec le jeton. */
    private void forget() {
        shared.covers.clear();
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                withPlayer(new Runnable() {
                    @Override
                    public void run() {
                        player.stop();
                    }
                });
            }
        });
    }

    /** Commandes qui touchent au lecteur ou au téléphone : elles s'exécutent sur le fil principal. */
    private void local(final String cmd, final JSONObject args, final JSONObject reply) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) return;
                if (cmd.startsWith("player")) {
                    withPlayer(new Runnable() {
                        @Override
                        public void run() {
                            answer(cmd, args, reply);
                        }
                    });
                } else {
                    answer(cmd, args, reply);
                }
            }
        });
    }

    private void answer(String cmd, JSONObject args, JSONObject reply) {
        try {
            boolean ok = true;
            if (cmd.startsWith("player")) ok = player.handle(cmd, args);
            else if ("copy".equals(cmd)) copy(args.getString("text"));
            else if ("share".equals(cmd)) share(args.getString("text"));
            else if ("open".equals(cmd)) ok = open(args.getString("url"));
            else if ("bars".equals(cmd)) setBars(args.optBoolean("light"));
            else if ("backWanted".equals(cmd)) setBackWanted(args.optBoolean("on"));
            else if ("clearCovers".equals(cmd)) shared.covers.clear();
            else if ("haptic".equals(cmd)) {
                web.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            } else ok = false;
            reply.put("ok", ok);
            if (ok) reply.put("result", new JSONObject());
            else reply.put("code", "unavailable");
        } catch (JSONException e) {
            return;
        }
        emit("reply", reply.toString());
    }

    // --- Fonctions du téléphone -------------------------------------------

    private void copy(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Funkwhale", text));
    }

    private void share(String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, null));
    }

    private boolean open(String url) {
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) return false;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    /** Traduit l'intention reçue en message pour l'interface, ou null s'il n'y a rien à faire. */
    private static String describe(Intent intent) {
        if (intent == null || (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null;
        if (ACTION_SHUFFLE.equals(intent.getAction())) return "shuffle";
        if (ACTION_SEARCH.equals(intent.getAction())) return "search";
        return null;
    }

    // --- Bouton Retour ------------------------------------------------------

    private void goBack() {
        if (!pageReady || web == null) {
            finish();
            return;
        }
        web.evaluateJavascript("FunkwhaleApp.back()", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) finish();
            }
        });
    }

    /** Android 8 à 12. Ensuite, c'est BackGesture qui reçoit le geste. */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        goBack();
    }

    /** Android 13 et plus : on n'intercepte Retour que si l'interface a quelque chose à fermer. */
    private void setBackWanted(boolean wanted) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (wanted && backGesture == null) {
            backGesture = BackGesture.register(this, new Runnable() {
                @Override
                public void run() {
                    goBack();
                }
            });
        } else if (!wanted && backGesture != null) {
            BackGesture.unregister(this, backGesture);
            backGesture = null;
        }
    }

    /** À part, pour qu'Android 12 et moins ne charge jamais ces classes. */
    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private static final class BackGesture {
        static Object register(Activity activity, final Runnable action) {
            OnBackInvokedCallback callback = new OnBackInvokedCallback() {
                @Override
                public void onBackInvoked() {
                    action.run();
                }
            };
            activity.getOnBackInvokedDispatcher()
                    .registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            return callback;
        }

        static void unregister(Activity activity, Object callback) {
            activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) callback);
        }
    }

    // --- Barres système et clavier ----------------------------------------

    /**
     * L'interface dessine sous les barres système, ce qu'Android 15 impose à toutes les apps.
     * Quand le clavier est ouvert, on réduit la page.
     */
    @SuppressWarnings("deprecation")
    private WindowInsets applyInsets(WindowInsets insets) {
        float density = getResources().getDisplayMetrics().density;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            placeWeb(bars.left, bars.top, bars.right, bars.bottom, keyboard, density);
            return WindowInsets.CONSUMED;
        }
        int bottom = insets.getSystemWindowInsetBottom();
        boolean keyboard = bottom > insets.getStableInsetBottom() + 80 * density;
        placeWeb(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), keyboard ? 0 : bottom, keyboard ? bottom : 0, density);
        return insets.consumeSystemWindowInsets();
    }

    private void placeWeb(int left, int top, int right, int bottom, int keyboard, float density) {
        root.setPadding(left, 0, right, keyboard);
        insetTop = Math.round(top / density);
        insetBottom = keyboard > 0 ? 0 : Math.round(bottom / density);
        emit("insets", insetTop + "," + insetBottom);
        emit("keyboard", keyboard > 0 ? "1" : "");
    }

    /** light = fond clair derrière les barres, donc icônes sombres. */
    @SuppressWarnings("deprecation")
    private void setBars(boolean light) {
        int background = light ? 0xFFF7F5EF : 0xFF1B1A1C; // --ground dans app.css
        root.setBackgroundColor(background);
        web.setBackgroundColor(background);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(light ? mask : 0, mask);
            return;
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    private static boolean isNight(Configuration config) {
        return (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }
}
