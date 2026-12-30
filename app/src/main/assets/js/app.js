import "./compat.js";
import { call, env, onReply, ready } from "./native.js";
import { setLanguage, t } from "./i18n.js";
import { closeAllSheets, toast } from "./dom.js";
import { clearCache, prefs, state } from "./state.js";
import * as nav from "./nav.js";
import * as model from "./model.js";
import * as player from "./player.js";
import { createDock, removeDock } from "./dock.js";
import { go } from "./routes.js";
import { connectScreen } from "./screens/connect.js";
import { homeScreen } from "./screens/home.js";
import { libraryScreen, tracksScreen } from "./screens/library.js";
import { searchScreen } from "./screens/search.js";
import { albumScreen, artistScreen, playlistScreen } from "./screens/detail.js";
import { settingsScreen } from "./screens/settings.js";
import { privacyScreen } from "./screens/privacy.js";

const page = document.documentElement;
let systemDark = env.dark;
let systemLang = env.lang;
let main = null;
let waitingShortcut = null;

const isDark = () => (prefs.theme === "auto" ? systemDark : prefs.theme === "dark");
nav.setDarkProbe(isDark);

function applyTheme() {
  page.dataset.theme = isDark() ? "dark" : "light";
  nav.refreshBars();
}

const applyLanguage = () => setLanguage(prefs.lang === "auto" ? systemLang || "en" : prefs.lang);

function applyInsets(top, bottom) {
  page.style.setProperty("--inset-top", top + "px");
  page.style.setProperty("--inset-bottom", bottom + "px");
}

// --- Parcours -----------------------------------------------------------------

const onback = () => nav.pop();
const showPrivacy = () => nav.push(privacyScreen({ onback }));

go.album = album => nav.push(albumScreen(album, { onback }));
go.artist = artist => nav.push(artistScreen(artist, { onback }));
go.playlist = list => nav.push(playlistScreen(list, { onback }));
go.favorites = () => nav.push(tracksScreen({ title: t("favorites"), source: model.favorites, empty: t("empty_favorites"), onback }));
go.genre = name => nav.push(tracksScreen({ title: name, source: () => model.tracks({ tag: name }), empty: t("empty_tracks"), onback }));
go.library = kind => { nav.openTab("library"); main.library.open(kind); };

function showConnect(notice) {
  main = null;
  removeDock();
  nav.reset({ connect: connectScreen({ onconnected: showMain, onprivacy: showPrivacy, notice }) });
}

function showMain() {
  main = { home: homeScreen({ onsettings: openSettings, onsignedout: signedOut }), library: libraryScreen(), search: searchScreen() };
  main.dock = createDock();
  nav.reset({ home: main.home, library: main.library, search: main.search });
  player.refresh();
  if (waitingShortcut) {
    const name = waitingShortcut;
    waitingShortcut = null;
    receive(name);
  }
}

function openSettings() {
  nav.push(settingsScreen({
    onback,
    ontheme: applyTheme,
    onprivacy: showPrivacy,
    onlanguage: () => { applyLanguage(); showMain(); openSettings(); },
    onlogout: async () => {
      state.session = await model.logout();
      forget();
      showConnect();
    },
  }));
}

function forget() {
  state.favorites = new Set();
  state.podName = "";
  clearCache();
}

/** Jeton refusé ou effacé : on garde l'adresse du serveur et on redemande de se connecter. */
async function signedOut(reason) {
  if (!main) return;
  main = null;
  const { user } = state.session;
  state.session = await model.logout().catch(() => ({ connected: false, baseUrl: state.session.baseUrl }));
  state.session.user = user;
  forget();
  showConnect([reason, t("connect_again")].filter(Boolean).join(" "));
}

/** Raccourcis de l'icône : « Au hasard » et « Rechercher ». */
function receive(name) {
  if (!main) {
    waitingShortcut = name;
    return;
  }
  closeAllSheets();
  main.dock.close();
  if (name === "search") {
    if (nav.currentTab() !== "search") nav.openTab("search");
    main.search.focus();
  } else if (name === "shuffle") {
    main.home.shuffleAll();
  }
}

player.onSkipped(title => toast(t("skipped", { title })));

// --- Fonctions appelées par MainActivity ----------------------------------------

window.FunkwhaleApp = {
  reply: onReply,
  player: player.receiveState,
  back: () => nav.back(),
  receive,
  visible: () => { if (main) player.refresh(); },
  keyboard: value => page.classList.toggle("typing", value === "1"),
  nightChanged: value => { systemDark = value === "1"; applyTheme(); },
  languageChanged: value => {
    if (value === systemLang) return;
    systemLang = value;
    if (prefs.lang !== "auto") return;
    applyLanguage();
    if (main) showMain();
    else showConnect();
  },
  insets: value => applyInsets(...value.split(",")),
};

applyInsets(env.insetTop || 0, env.insetBottom || 0);
applyLanguage();
applyTheme();
nav.watchBack();
waitingShortcut = ready() || null;

call("session").then(session => {
  state.session = session;
  if (session.connected) showMain();
  else showConnect();
});
