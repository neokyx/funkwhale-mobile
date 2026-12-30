// Préférences, session et dernier accueil connu.

const read = (key, fallback) => {
  try { return JSON.parse(localStorage.getItem(key)) || fallback; } catch (e) { return fallback; }
};
const write = (key, value) => {
  try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) { /* espace plein : sans gravité */ }
};

export const prefs = Object.assign({ theme: "auto", lang: "auto", sort: "recent", library: "albums" }, read("prefs", {}));
export function setPref(key, value) {
  prefs[key] = value;
  write("prefs", prefs);
}

export const state = {
  session: { connected: false, baseUrl: null, user: null, guest: false, api: 1 },
  podName: "",
  favorites: new Set(),
};

export const host = () => (state.session.baseUrl || "").replace(/^https?:\/\//, "");
export const signedIn = () => state.session.connected && !state.session.guest;

const cacheId = () => state.session.baseUrl + " " + state.session.user;
export function cachedHome() {
  const cache = read("home", null);
  return cache && cache.id === cacheId() ? cache.data : null;
}
export const cacheHome = data => write("home", { id: cacheId(), data });
export const clearCache = () => localStorage.removeItem("home");
