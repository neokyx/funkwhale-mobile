// Traduit les réponses de Funkwhale 1.x et 2.x en objets simples, les mêmes pour les deux.
//
// Ce qui change en 2.x : « artist_credit » (plusieurs artistes) remplace « artist », les listes de
// lecture ont un uuid au lieu d'un id, et les albums se parcourent avec un curseur, sans total.

import { api, call } from "./native.js";
import { state } from "./state.js";

const coverUrl = address => (address ? "cover?u=" + encodeURIComponent(address) : "");

function pickCover(large, ...sources) {
  for (const source of sources) {
    const urls = source && source.urls;
    if (!urls) continue;
    const found = (large && urls.large_square_crop) || urls.medium_square_crop || urls.original || urls.source;
    if (found) return found;
  }
  return "";
}

function artistOf(o) {
  if (o.artist) return { name: o.artist.name || "", id: o.artist.id };
  const credits = [...(o.artist_credit || [])].sort((a, b) => a.index - b.index);
  return {
    name: credits.map(c => (c.credit || (c.artist && c.artist.name) || "") + (c.joinphrase || "")).join("").trim(),
    id: credits[0] && credits[0].artist ? credits[0].artist.id : null,
  };
}

/** Les champs lus par PlayerService sont ceux-ci : ne pas les renommer d'un seul côté. */
export function toTrack(o) {
  const artist = artistOf(o);
  const album = o.album || null;
  const upload = (o.uploads || []).find(u => u.duration) || (o.uploads || [])[0];
  return {
    id: o.id,
    title: o.title,
    artist: artist.name,
    artistId: artist.id,
    album: album ? album.title : "",
    albumId: album ? album.id : null,
    cover: pickCover(true, o.cover, album && album.cover),
    thumb: pickCover(false, o.cover, album && album.cover),
    duration: upload && upload.duration ? upload.duration : 0,
    position: o.position,
    disc: o.disc_number,
    listen: o.listen_url,
    // La recherche ne dit pas toujours si un morceau est lisible : dans le doute, on propose.
    playable: o.is_playable !== false || !(o.uploads && "is_playable" in o),
  };
}

export function toAlbum(o, artist) {
  const by = artistOf(o);
  return {
    id: o.id,
    title: o.title,
    artist: by.name || (artist && artist.name) || "",
    artistId: by.id || (artist && artist.id) || null,
    date: o.release_date || "",
    count: o.tracks_count || 0,
    cover: pickCover(true, o.cover),
    thumb: pickCover(false, o.cover),
  };
}

export function toArtist(o) {
  const albums = (o.albums || []).filter(a => a.is_playable !== false);
  return {
    id: o.id,
    name: o.name,
    count: albums.length,
    thumb: pickCover(false, o.cover, o.attachment_cover, ...albums.map(a => a.cover)),
  };
}

export function toPlaylist(o) {
  const owner = (o.user && o.user.username) || (o.actor && (o.actor.preferred_username || o.actor.name)) || "";
  return {
    id: o.uuid || o.id,
    name: o.name,
    owner,
    count: o.tracks_count || 0,
    duration: o.duration || 0,
    thumbs: o.album_covers || [],
    mine: !!owner && owner === state.session.user && (!o.actor || o.actor.is_local !== false),
  };
}

export const image = coverUrl;

/**
 * Liste paginée. more() renvoie les éléments suivants et done dit s'il en reste.
 * L'adresse « next » donnée par le serveur sert seulement pour ses paramètres.
 */
export function pager(path, convert) {
  let next = path;
  const seen = new Set();
  const self = {
    done: false,
    total: null,
    async more() {
      const page = await api("GET", next);
      const results = page.results || [];
      if (typeof page.count === "number") self.total = page.count;
      const query = page.next ? page.next.split("?")[1] : "";
      self.done = !query || !results.length;
      next = path.split("?")[0] + "?" + query;
      // Un ajout sur le serveur entre deux pages décale la suite : on écarte les doublons.
      return results.map(convert).filter(item => item && item.id && !seen.has(item.id) && seen.add(item.id));
    },
  };
  return self;
}

async function all(path, convert, limit = 500) {
  const list = pager(path, convert);
  const items = [];
  while (!list.done && items.length < limit) items.push(...await list.more());
  return items;
}

const query = (path, params) => path + "?" + Object.entries({ playable: "true", ...params })
  .filter(([, v]) => v !== null).map(([k, v]) => k + "=" + encodeURIComponent(v)).join("&");

const SORTS = { recent: "-creation_date", title: "title", release: "-release_date" };

export const albums = ({ sort = "recent", artist = null, q = null, size = 30 } = {}) =>
  pager(query("/albums/", { ordering: SORTS[sort], artist, q, page_size: size }), o => toAlbum(o));
export const artists = ({ q = null, size = 30 } = {}) =>
  pager(query("/artists/", { ordering: "name", q, page_size: size }), toArtist);
export const playlists = ({ q = null, scope = null, size = 30, playable = "true" } = {}) =>
  pager(query("/playlists/", { ordering: "-modification_date", q, scope, page_size: size, playable }), toPlaylist);
export const tracks = ({ q = null, tag = null, size = 30 } = {}) =>
  pager(query("/tracks/", { q, tag, page_size: size }), toTrack);
export const favorites = () =>
  pager(query("/favorites/tracks/", { playable: null, scope: "me", ordering: "-creation_date", page_size: 50 }),
    o => o.track && toTrack(o.track));

export const albumTracks = id => all(query("/tracks/", { album: id, ordering: "disc_number,position", page_size: 50 }), toTrack);
export const artistTracks = id => all(query("/tracks/", { artist: id, ordering: "-album__release_date,disc_number,position", page_size: 50 }), toTrack);
export const randomTracks = (n = 50) => api("GET", query("/tracks/", { ordering: "random", page_size: n })).then(p => p.results.map(toTrack));
export const album = id => api("GET", `/albums/${id}/`).then(o => toAlbum(o));
export const artist = id => api("GET", `/artists/${id}/`).then(toArtist);
export const playlist = id => api("GET", `/playlists/${id}/`).then(toPlaylist);
export const playlistTracks = id => api("GET", `/playlists/${id}/tracks/`)
  .then(p => p.results.map(o => o.track && toTrack(o.track)).filter(o => o && o.playable));

/** Derniers albums écoutés, sans doublon. */
export async function recentAlbums() {
  const page = await api("GET", "/history/listenings/?scope=me&ordering=-creation_date&page_size=40");
  const found = new Map();
  for (const { track } of page.results) {
    if (!track || !track.album || found.has(track.album.id)) continue;
    found.set(track.album.id, toAlbum(track.album, artistOf(track)));
  }
  return [...found.values()];
}

export const genres = () => api("GET", "/tags/?ordering=name&page_size=50").then(p => p.results.map(o => o.name));

export async function podName() {
  const settings = await api("GET", "/instance/settings/");
  const entry = (Array.isArray(settings) ? settings : []).find(s => s.section === "instance" && s.name === "name");
  return (entry && entry.value) || "";
}

// --- Favoris ----------------------------------------------------------------

export async function loadFavorites() {
  const { results } = await api("GET", "/favorites/tracks/all/");
  state.favorites = new Set(results.map(f => f.track));
  document.dispatchEvent(new CustomEvent("favorites"));
}

export async function setFavorite(id, on) {
  const change = value => {
    if (value) state.favorites.add(id); else state.favorites.delete(id);
    document.dispatchEvent(new CustomEvent("favorites", { detail: { id, on: value } }));
  };
  change(on);
  try {
    await api("POST", on ? "/favorites/tracks/" : "/favorites/tracks/remove/", { track: id });
  } catch (e) {
    change(!on);
    throw e;
  }
}

// --- Listes de lecture ---------------------------------------------------------

export const createPlaylist = name => api("POST", "/playlists/", { name, privacy_level: "me" }).then(toPlaylist);
export const addToPlaylist = (id, ids) => api("POST", `/playlists/${id}/add/`, { tracks: ids, allow_duplicates: true });

/** Adresse publique, à partager : /library/albums/12 et ainsi de suite, identique en 1.x et 2.x. */
export const webAddress = (kind, id) => `${state.session.baseUrl}/library/${kind}/${id}`;

export const logout = () => call("logout");
