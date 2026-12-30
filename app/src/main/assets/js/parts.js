// Morceaux d'interface communs à plusieurs écrans.

import { cover, h, icon, iconButton, sheet, field, textInput, busy, toast } from "./dom.js";
import { haptic, share } from "./native.js";
import { explain, plural, t } from "./i18n.js";
import { clock, facts, length, tracksCount, year } from "./format.js";
import { signedIn, state } from "./state.js";
import * as model from "./model.js";
import * as player from "./player.js";
import { go } from "./routes.js";

export const failed = e => toast(explain(e).text);

// --- Albums, artistes, listes --------------------------------------------------

export const albumCard = album => h("li.card",
  h("button", { type: "button", onclick: () => go.album(album) },
    cover(model.image(album.cover)),
    h("span.name", album.title),
    h("span.sub", album.artist || t("unknown_artist"))));

export const artistRow = artist => h("li.row",
  h("button.row-main", { type: "button", onclick: () => go.artist(artist) },
    cover(model.image(artist.thumb), ".round.small"),
    h("span.row-text", h("span.name", artist.name), artist.count > 0 && h("span.sub", plural("albums", artist.count)))));

export function mosaic(thumbs, extra = "") {
  const shown = thumbs.length >= 4 ? thumbs.slice(0, 4) : thumbs.slice(0, 1);
  return shown.length > 1 ? h("div.mosaic" + extra, shown.map(src => cover(model.image(src)))) : cover(model.image(shown[0]), extra);
}

export const playlistCard = list => h("li.card",
  h("button", { type: "button", onclick: () => go.playlist(list) },
    mosaic(list.thumbs),
    h("span.name", list.name),
    h("span.sub", tracksCount(list.count))));

export const playlistRow = list => h("li.row",
  h("button.row-main", { type: "button", onclick: () => go.playlist(list) },
    mosaic(list.thumbs, ".small"),
    h("span.row-text", h("span.name", list.name),
      h("span.sub", facts(tracksCount(list.count), list.duration && length(list.duration), !list.mine && list.owner)))));

// --- Morceaux ------------------------------------------------------------------

const bars = () => h("span.bars", { "aria-hidden": "true" }, h("i"), h("i"), h("i"));

/**
 * Liste de morceaux. numbered montre le numéro de piste au lieu de la pochette ; owner est l'artiste
 * déjà nommé en haut de l'écran, pour ne nommer que les autres.
 */
export function trackList({ numbered = false, owner = null, context = {} } = {}) {
  const el = h("ul.tracks");
  let items = [];
  const rows = new Map();

  function row(track, i) {
    const sub = facts(track.artist !== owner && (track.artist || t("unknown_artist")), !numbered && track.album);
    const li = h("li.row",
      h("button.row-main", { type: "button", onclick: () => { haptic(); player.play(items, items.indexOf(track)); } },
        h("span.lead" + (numbered ? "" : ".pic"), numbered ? h("span.no", String(track.position || i + 1)) : cover(model.image(track.thumb), ".small"), bars()),
        h("span.row-text", h("span.name", track.title), sub && h("span.sub", sub)),
        track.duration > 0 && h("span.time", clock(track.duration))),
      iconButton("more", t("more", { title: track.title }), () => trackMenu(track, context)));
    rows.set(li, track);
    return li;
  }

  function mark() {
    const now = player.track();
    for (const [li, track] of rows) {
      const on = !!now && now.id === track.id;
      li.classList.toggle("current", on);
      li.classList.toggle("still", on && player.player.status !== "playing");
      li.querySelector(".row-main").setAttribute("aria-current", on ? "true" : "false");
    }
  }
  const stop = player.onPlayer(() => (el.isConnected ? mark() : stopIfGone()));
  let wasShown = false;
  function stopIfGone() { if (wasShown) stop(); }

  el.add = tracks => {
    const first = items.length;
    let disc = first ? items[first - 1].disc || 1 : 1;
    const many = numbered && new Set(tracks.map(x => x.disc || 1)).size > 1;
    items = items.concat(tracks);
    tracks.forEach((track, i) => {
      if (many && ((track.disc || 1) !== disc || i + first === 0)) {
        disc = track.disc || 1;
        el.append(h("li.disc", t("disc", { n: disc })));
      }
      el.append(row(track, first + i));
    });
    wasShown = true;
    mark();
  };
  el.clear = () => { items = []; rows.clear(); el.replaceChildren(); };
  el.items = () => items;
  return el;
}

const action = (name, text, onclick, extra = "") =>
  h("li", h("button.action" + extra, { type: "button", onclick }, icon(name), h("span", text)));

export function trackMenu(track, { album: hideAlbum = false, artist: hideArtist = false, before = () => {}, remove = null } = {}) {
  const run = fn => () => { close(); fn(); };
  const leave = fn => run(() => { before(); fn(); });
  const liked = state.favorites.has(track.id);
  const close = sheet(track.title, [
    h("p.sheet-sub", facts(track.artist || t("unknown_artist"), track.album)),
    h("ul.actions",
      action("playnext", t("play_next"), run(() => { player.add([track], true); toast(t("added_next")); })),
      action("playlast", t("play_last"), run(() => { player.add([track], false); toast(t("added_last")); })),
      remove && action("trash", t("queue_remove"), run(remove)),
      signedIn() && action("heart", t(liked ? "favorite_remove" : "favorite_add"),
        run(() => model.setFavorite(track.id, !liked).catch(failed)), liked ? ".liked" : ""),
      signedIn() && action("add", t("playlist_add"), run(() => choosePlaylist([track]))),
      !hideAlbum && track.albumId && action("disc", t("go_album"), leave(() => go.album({ id: track.albumId, title: track.album, artist: track.artist, artistId: track.artistId, cover: track.cover }))),
      !hideArtist && track.artistId && action("person", t("go_artist"), leave(() => go.artist({ id: track.artistId, name: track.artist }))),
      action("share", t("share"), run(() => share(`${track.title} – ${track.artist}\n${model.webAddress("tracks", track.id)}`).catch(failed)))),
  ]);
}

export function heart(track, extra = "") {
  const button = iconButton("heart", "", () => {
    haptic();
    model.setFavorite(track.id, !state.favorites.has(track.id)).catch(failed);
  }, ".heart" + extra);
  const update = () => {
    const on = state.favorites.has(track.id);
    button.classList.toggle("liked", on);
    button.setAttribute("aria-pressed", String(on));
    button.setAttribute("aria-label", t(on ? "favorite_remove" : "favorite_add"));
  };
  button.set = next => { track = next; update(); };
  update();
  document.addEventListener("favorites", update);
  return button;
}

// --- Ajouter à une liste -----------------------------------------------------------

export function choosePlaylist(tracks) {
  const ids = tracks.map(x => x.id);
  const list = h("ul.actions", h("li.loading", h("span.spinner")));
  const error = h("p.form-error", { hidden: true, role: "alert" });
  const name = textInput({ maxLength: 100, autocapitalize: "sentences", enterKeyHint: "done" });
  const nameField = field(t("playlist_name"), name);
  const create = h("button.primary.wide", { type: "submit" }, t("playlist_create"));
  const form = h("form.stack", { noValidate: true, hidden: true, onsubmit: async e => {
    e.preventDefault();
    if (!name.value.trim()) return nameField.setError(t("e_need_name"));
    const done = busy(create, t("playlist_creating"));
    try {
      await addTo(await model.createPlaylist(name.value.trim()));
    } catch (err) {
      nameField.setError(explain(err).text);
      done();
    }
  } }, nameField, create);
  const close = sheet(t("playlist_add"), [list, form, error]);

  async function addTo(playlist) {
    await model.addToPlaylist(playlist.id, ids);
    close();
    toast(t("playlist_added", { name: playlist.name }));
    document.dispatchEvent(new CustomEvent("playlists"));
  }

  const fresh = action("plus", t("playlist_new"), () => { list.hidden = true; form.hidden = false; name.focus(); });
  model.playlists({ scope: "me", size: 50, playable: null }).more().then(found => {
    list.replaceChildren(fresh, ...found.map(p => action("queue", p.name, () => addTo(p).catch(e => {
      error.textContent = explain(e).text;
      error.hidden = false;
    }))));
  }, e => { list.replaceChildren(fresh); error.textContent = explain(e).text; error.hidden = false; });
}

// --- Chargement au fil du défilement --------------------------------------------------

/** Remplit `add` page par page. Renvoie { el, reload } ; el va sous la liste, dans la zone qui défile. */
export function endless({ scroll, source, add, clear, empty, onerror = () => {} }) {
  const spinner = h("div.sentinel", h("span.spinner"));
  const message = h("div.message", { hidden: true });
  const el = h("div", message, spinner);
  let list = null;
  let run = 0;
  let loading = false;
  let count = 0;

  async function load() {
    if (loading || !list || list.done) return;
    const mine = run;
    loading = true;
    spinner.hidden = false;
    message.hidden = true;
    try {
      const items = await list.more();
      if (mine !== run) return;
      count += items.length;
      if (items.length) add(items);
      spinner.hidden = list.done;
      if (list.done && !count) show(h("p", empty()));
    } catch (e) {
      if (mine !== run) return;
      spinner.hidden = true;
      onerror(e);
      show(h("p", explain(e).text), h("button.outline", { type: "button", onclick: () => { loading = false; load(); } }, t("retry")));
      return;
    } finally {
      if (mine === run) loading = false;
    }
    // L'écran est haut : la première page ne suffit pas toujours à le remplir.
    if (mine === run && !list.done && near()) load();
  }
  const near = () => spinner.isConnected && spinner.getBoundingClientRect().top < scroll.getBoundingClientRect().bottom + 500;
  function show(...content) {
    message.replaceChildren(...content);
    message.hidden = false;
  }

  scroll.addEventListener("scroll", () => { if (near()) load(); }, { passive: true });
  function reload() {
    run++;
    loading = false;
    count = 0;
    list = source();
    clear();
    return load();
  }
  return { el, reload };
}

/** Tirer vers le bas pour actualiser. */
export function pullToRefresh(scroll, refresh) {
  const el = h("div.pull", { "aria-hidden": "true" }, icon("refresh"));
  let startY = null;
  let distance = 0;
  scroll.addEventListener("touchstart", e => { startY = scroll.scrollTop <= 0 ? e.touches[0].clientY : null; }, { passive: true });
  scroll.addEventListener("touchmove", e => {
    if (startY === null) return;
    distance = scroll.scrollTop > 0 ? 0 : Math.max(0, Math.min(90, (e.touches[0].clientY - startY) * 0.45));
    el.style.height = distance + "px";
    el.classList.toggle("armed", distance > 56);
  }, { passive: true });
  const release = async () => {
    if (startY === null) return;
    startY = null;
    const armed = distance > 56;
    distance = 0;
    if (armed) {
      haptic();
      el.classList.add("spinning");
      el.style.height = "52px";
      await refresh();
      el.classList.remove("spinning");
    }
    el.classList.remove("armed");
    el.style.height = "0";
  };
  scroll.addEventListener("touchend", release);
  scroll.addEventListener("touchcancel", release);
  return el;
}

/** Boutons Lire et Aléatoire en tête d'un album, d'un artiste ou d'une liste. */
export function playButtons(getTracks) {
  const start = shuffled => async e => {
    const button = e.currentTarget;
    haptic();
    button.disabled = true;
    try {
      const tracks = await getTracks();
      if (!tracks.length) toast(t("empty_tracks"));
      else if (shuffled) player.playShuffled(tracks);
      else player.play(tracks, 0);
    } catch (err) {
      failed(err);
    } finally {
      button.disabled = false;
    }
  };
  return h("div.play-buttons",
    h("button.primary", { type: "button", onclick: start(false) }, icon("play"), t("play")),
    h("button.outline", { type: "button", onclick: start(true) }, icon("shuffle"), t("shuffle")));
}

export { year };
