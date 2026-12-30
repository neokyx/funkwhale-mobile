import { h, icon, iconButton } from "../dom.js";
import { explain, t } from "../i18n.js";
import { cachedHome, cacheHome, host, setPref, signedIn, state } from "../state.js";
import * as model from "../model.js";
import * as player from "../player.js";
import { albumCard, failed, playlistCard, pullToRefresh } from "../parts.js";
import { go } from "../routes.js";

const OFFLINE = ["dns", "network", "timeout", "refused"];

export function homeScreen({ onsettings, onsignedout }) {
  const title = h("h1", state.podName || host());
  const notice = h("div.notice", { hidden: true, role: "status" });
  const body = h("div.shelves");
  const message = h("div.message", { hidden: true });
  const loading = h("div.sentinel", h("span.spinner"));
  const scroll = h("div.scroll");
  const shuffleButton = h("button.quick.orange", { type: "button", onclick: shuffleAll }, icon("shuffle"), t("shuffle_all"));
  scroll.append(pullToRefresh(scroll, load), notice,
    h("div.quicks", shuffleButton,
      signedIn() && h("button.quick", { type: "button", onclick: () => go.favorites() }, icon("heart"), t("favorites"))),
    body, message, loading);
  const el = h("section.screen",
    h("header.top", title, h("div.spacer"), iconButton("settings", t("settings"), onsettings)), scroll);

  async function shuffleAll() {
    shuffleButton.disabled = true;
    try {
      const tracks = await model.randomTracks();
      if (tracks.length) player.play(tracks, 0);
    } catch (e) {
      failed(e);
    } finally {
      shuffleButton.disabled = false;
    }
  }

  function shelf(name, items, card, all) {
    if (!items || !items.length) return null;
    return h("section.shelf",
      h("div.shelf-head", h("h2", name), all && h("button.text", { type: "button", onclick: all, "aria-label": `${t("see_all")} : ${name}` }, t("see_all"))),
      h("ul.strip", items.map(card)));
  }

  function render(data) {
    const library = kind => () => { setPref("library", kind); go.library(kind); };
    body.replaceChildren(...[
      shelf(t("recent_added"), data.added, albumCard, library("albums")),
      shelf(t("recent_played"), data.played, albumCard),
      shelf(t("playlists"), data.playlists, playlistCard, library("playlists")),
      shelf(t("discover"), data.random, albumCard),
    ].filter(Boolean));
  }

  async function load() {
    const optional = promise => promise.catch(() => []);
    // Le jeton n'est vérifié que par le profil : un serveur public répond aussi à un jeton révoqué.
    const check = signedIn() ? model.loadFavorites() : Promise.resolve();
    const others = Promise.all([
      signedIn() ? optional(model.recentAlbums()) : [],
      optional(model.playlists({ size: 12 }).more()),
      optional(model.randomTracks(40)),
      optional(model.podName()),
    ]);
    try {
      const [added] = await Promise.all([model.albums({ size: 12 }).more(), check]);
      const [played, playlists, random, podName] = await others;
      const shown = new Set(added.map(a => a.id));
      const rediscover = new Map(random.filter(x => x.albumId && !shown.has(x.albumId))
        .map(x => [x.albumId, { id: x.albumId, title: x.album, artist: x.artist, artistId: x.artistId, cover: x.cover, thumb: x.thumb, date: "" }]));
      const data = { added, played: played.slice(0, 12), playlists, random: [...rediscover.values()].slice(0, 12) };
      if (podName.length) state.podName = podName;
      title.textContent = state.podName || host();
      loading.hidden = true;
      notice.hidden = true;
      const empty = !added.length && !playlists.length;
      message.hidden = !empty;
      if (empty) {
        message.replaceChildren(h("h2", t("empty_home_title")), h("p", t(signedIn() ? "empty_home_text" : "empty_home_guest")));
      }
      render(data);
      cacheHome({ ...data, podName: state.podName });
    } catch (e) {
      loading.hidden = true;
      if (e.code === "unauthorized" || e.code === "signed_out") return onsignedout(explain(e).text);
      const known = body.childElementCount > 0;
      notice.hidden = false;
      notice.replaceChildren(h("span", known && OFFLINE.includes(e.code) ? t("offline") : explain(e).text),
        h("button.text", { type: "button", onclick: () => { loading.hidden = known; load(); } }, t("retry")));
    }
  }

  const cache = cachedHome();
  if (cache) {
    state.podName = cache.podName || "";
    title.textContent = state.podName || host();
    render(cache);
    loading.hidden = true;
  }
  load();
  return { el, top: () => scroll.scrollTo({ top: 0, behavior: "smooth" }), shuffleAll };
}
