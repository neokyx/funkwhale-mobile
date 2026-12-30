// Album, artiste et liste de lecture : une image, un titre, deux boutons, des morceaux.

import { cover, h, iconButton, toast } from "../dom.js";
import { explain, t } from "../i18n.js";
import { facts, length, tracksCount, year } from "../format.js";
import { share } from "../native.js";
import * as model from "../model.js";
import { albumCard, failed, mosaic, playButtons, trackList } from "../parts.js";
import { tint } from "../tint.js";
import { go } from "../routes.js";

const total = tracks => tracks.reduce((sum, x) => sum + x.duration, 0);

/** load() renvoie les morceaux ; describe() est rappelé quand ils sont connus. */
function detail({ title, picture, round = false, subtitle, link, load, listOptions, above = null, onback, web }) {
  const list = trackList(listOptions);
  const info = h("p.facts");
  const status = h("div.sentinel", h("span.spinner"));
  const heading = h("h1", title);
  const head = h("div.hero" + (round ? ".centered" : ""), picture, heading,
    link ? h("button.text.artist", { type: "button", onclick: link }, subtitle) : subtitle && h("p.artist", subtitle), info,
    playButtons(() => pending));
  const scroll = h("div.scroll", head, above, list, status);
  const small = h("span.top-title", { "aria-hidden": "true" }, title);
  const top = h("header.top.over", iconButton("back", t("back"), onback), small,
    iconButton("share", t("share"), () => share(`${title}\n${web}`).catch(failed)));
  const el = h("section.screen.detail", scroll, top);
  scroll.addEventListener("scroll", () => {
    top.classList.toggle("solid", heading.getBoundingClientRect().bottom < top.getBoundingClientRect().bottom);
  }, { passive: true });

  let pending;
  function fetch() {
    status.replaceChildren(h("span.spinner"));
    status.hidden = false;
    pending = load();
    pending.then(tracks => {
      status.hidden = true;
      list.clear();
      list.add(tracks);
      if (!tracks.length) toast(t("empty_tracks"));
    }, e => {
      status.replaceChildren(h("div.message", h("p", explain(e).text), h("button.outline", { type: "button", onclick: fetch }, t("retry"))));
    });
  }
  fetch();
  const colour = src => { if (src) tint(src).then(c => c && el.style.setProperty("--tint", c.soft)); };
  return { el, info, head, colour, tracks: () => pending };
}

export function albumScreen(album, { onback }) {
  const picture = cover(model.image(album.cover), ".big");
  const screen = detail({
    title: album.title, picture, subtitle: album.artist || t("unknown_artist"), onback,
    link: album.artistId && (() => go.artist({ id: album.artistId, name: album.artist })),
    load: () => model.albumTracks(album.id),
    listOptions: { numbered: true, owner: album.artist, context: { album: true } },
    web: model.webAddress("albums", album.id),
  });
  const describe = tracks => {
    screen.info.textContent = facts(year(album), tracksCount(tracks ? tracks.length : album.count), tracks && total(tracks) && length(total(tracks)));
  };
  describe();
  screen.tracks().then(describe, () => {});
  // Ouvert depuis un morceau, l'album arrive sans sa date.
  if (!album.date) model.album(album.id).then(full => { album.date = full.date; screen.tracks().then(describe, () => {}); }, () => {});
  screen.colour(model.image(album.cover));
  return screen;
}

export function artistScreen(artist, { onback }) {
  const picture = h("div.portrait", cover(model.image(artist.thumb), ".big.round"));
  const strip = h("ul.strip");
  const shelf = h("section.shelf", { hidden: true }, h("div.shelf-head", h("h2", t("albums"))), strip);
  const tracksHead = h("div.shelf-head", { hidden: true }, h("h2", t("tracks_title")));
  const screen = detail({
    title: artist.name, picture, round: true, onback,
    load: () => model.artistTracks(artist.id),
    listOptions: { owner: artist.name, context: { artist: true } },
    above: h("div", shelf, tracksHead),
    web: model.webAddress("artists", artist.id),
  });
  screen.tracks().then(tracks => {
    tracksHead.hidden = !tracks.length;
    screen.info.textContent = facts(tracksCount(tracks.length), total(tracks) && length(total(tracks)));
  }, () => {});
  model.albums({ artist: artist.id, sort: "release", size: 50 }).more().then(albums => {
    shelf.hidden = !albums.length;
    strip.append(...albums.map(album => albumCard({ ...album, artist: year(album) || album.artist })));
    const src = artist.thumb || (albums[0] && albums[0].thumb);
    if (!artist.thumb && src) picture.replaceChildren(cover(model.image(src), ".big.round"));
    screen.colour(model.image(src));
  }, () => {});
  return screen;
}

export function playlistScreen(list, { onback }) {
  const screen = detail({
    title: list.name, picture: mosaic(list.thumbs, ".big"), subtitle: !list.mine && list.owner ? t("by", { name: list.owner }) : "", onback,
    load: () => model.playlistTracks(list.id),
    web: model.webAddress("playlists", list.id),
  });
  screen.info.textContent = facts(tracksCount(list.count), list.duration && length(list.duration));
  screen.tracks().then(tracks => {
    screen.info.textContent = facts(tracksCount(tracks.length), total(tracks) && length(total(tracks)));
  }, () => {});
  screen.colour(model.image(list.thumbs[0]));
  return screen;
}
