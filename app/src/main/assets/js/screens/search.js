import { h, icon, iconButton } from "../dom.js";
import { explain, t } from "../i18n.js";
import * as model from "../model.js";
import { albumCard, artistRow, trackList } from "../parts.js";
import { go } from "../routes.js";

export function searchScreen() {
  const input = h("input", {
    type: "search", placeholder: t("search_placeholder"), "aria-label": t("search"), enterKeyHint: "search",
    autocapitalize: "off", autocomplete: "off", spellcheck: false,
  });
  const clear = iconButton("close", t("clear"), () => { input.value = ""; search(); input.focus(); });
  clear.hidden = true;
  const start = h("div.genres");
  const results = h("div.results", { hidden: true });
  const scroll = h("div.scroll", start, results);
  const el = h("section.screen", h("header.top.search-top", h("div.search-box", icon("search"), input, clear)), scroll);
  let query = "";
  let run = 0;
  let timer;
  let started = false;

  async function search() {
    clearTimeout(timer);
    const next = input.value.trim();
    clear.hidden = !input.value;
    if (next === query) return;
    query = next;
    const mine = ++run;
    start.hidden = !!query;
    results.hidden = !query;
    if (!query) return;
    if (!results.childElementCount) results.replaceChildren(h("div.sentinel", h("span.spinner")));
    try {
      const [artists, albums, tracks] = await Promise.all([
        model.artists({ q: query, size: 5 }).more(), model.albums({ q: query, size: 10 }).more(), model.tracks({ q: query, size: 30 }).more(),
      ]);
      if (mine !== run) return;
      scroll.scrollTop = 0;
      if (!artists.length && !albums.length && !tracks.length) {
        results.replaceChildren(h("div.message", h("p", t("search_none", { q: query }))));
        return;
      }
      const list = trackList();
      results.replaceChildren(...[
        artists.length && h("section.shelf", h("div.shelf-head", h("h2", t("artists"))), h("ul.rows", artists.map(artistRow))),
        albums.length && h("section.shelf", h("div.shelf-head", h("h2", t("albums"))), h("ul.strip", albums.map(albumCard))),
        tracks.length && h("section.shelf", h("div.shelf-head", h("h2", t("tracks_title"))), list),
      ].filter(Boolean));
      list.add(tracks);
    } catch (e) {
      if (mine === run) results.replaceChildren(h("div.message", h("p", explain(e).text)));
    }
  }
  input.addEventListener("input", () => { clear.hidden = !input.value; clearTimeout(timer); timer = setTimeout(search, 350); });
  input.addEventListener("keydown", e => { if (e.key === "Enter") { search(); input.blur(); } });

  async function loadGenres() {
    const names = await model.genres().catch(() => []);
    if (!names.length) return;
    start.replaceChildren(h("h2", t("genres")),
      h("ul.chips", names.map(name => h("li", h("button.chip", { type: "button", onclick: () => go.genre(name) }, name)))));
  }

  return {
    el,
    shown() { if (!started) { started = true; loadGenres(); } },
    focus: () => input.focus(),
    top: () => input.focus(),
    canBack: () => input.value !== "",
    back() {
      if (!input.value) return false;
      input.value = "";
      search();
      return true;
    },
  };
}
