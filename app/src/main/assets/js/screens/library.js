import { choice, h, icon, iconButton, sheet } from "../dom.js";
import { t } from "../i18n.js";
import { prefs, setPref, signedIn } from "../state.js";
import * as model from "../model.js";
import { albumCard, artistRow, endless, playlistRow, pullToRefresh, trackList } from "../parts.js";

export function libraryScreen() {
  const options = [["albums", t("albums")], ["artists", t("artists")], ["playlists", t("playlists")]];
  let kind = options.some(([k]) => k === prefs.library) ? prefs.library : "albums";
  let started = false;

  const sortButton = iconButton("sort", t("sort"), chooseSort);
  const scroll = h("div.scroll");
  const list = h("ul");
  const tabs = choice([["albums", t("albums")], ["artists", t("artists")], ["playlists", t("playlists_short")]], kind, show, t("library"), ".pills");
  const pages = endless({
    scroll,
    source: () => ({ albums: () => model.albums({ sort: prefs.sort }), artists: model.artists, playlists: model.playlists })[kind](),
    clear: () => { list.className = kind === "albums" ? "grid" : "rows"; list.replaceChildren(); },
    add: items => list.append(...items.map({ albums: albumCard, artists: artistRow, playlists: playlistRow }[kind])),
    empty: () => t("empty_" + kind),
  });
  scroll.append(pullToRefresh(scroll, () => pages.reload()), list, pages.el);
  const el = h("section.screen", h("header.top", h("h1", t("library")), h("div.spacer"), sortButton), h("div.tabs-row", tabs), scroll);
  document.addEventListener("playlists", () => { if (started && kind === "playlists") pages.reload(); });

  function show(next) {
    kind = next;
    setPref("library", kind);
    tabs.select(kind);
    sortButton.hidden = kind !== "albums";
    scroll.scrollTop = 0;
    pages.reload();
  }

  function chooseSort() {
    const close = sheet(t("sort"), h("ul.actions", ["recent", "title", "release"].map(key =>
      h("li", h("button.action", { type: "button", "aria-pressed": String(prefs.sort === key), onclick: () => {
        setPref("sort", key);
        close();
        scroll.scrollTop = 0;
        pages.reload();
      } }, h("span", t("sort_" + key)), prefs.sort === key && icon("check"))))));
  }

  sortButton.hidden = kind !== "albums";
  return {
    el,
    open: show,
    shown: () => { if (!started) { started = true; pages.reload(); } },
    top: () => scroll.scrollTo({ top: 0, behavior: "smooth" }),
  };
}

/** Liste de morceaux qui se charge au défilement : favoris ou genre. */
export function tracksScreen({ title, source, empty, onback }) {
  const scroll = h("div.scroll");
  const list = trackList();
  const pages = endless({ scroll, source, add: list.add, clear: list.clear, empty: () => empty });
  scroll.append(list, pages.el);
  const el = h("section.screen", h("header.top", iconButton("back", t("back"), onback), h("h1", title)), scroll);
  pages.reload();
  return { el };
}

export const favoritesAllowed = signedIn;
