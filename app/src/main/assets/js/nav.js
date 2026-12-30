import { call } from "./native.js";
import { closeAllSheets, closeTopSheet, sheetIsOpen } from "./dom.js";

// Trois onglets, chacun avec sa pile d'écrans ; le lecteur passe par-dessus.
// Un écran est { el, back?(), canBack?(), shown?() }.

const container = () => document.getElementById("app");
let isDark = () => false;
let tabs = {};
let tab = null;
let overlay = null;
let ontab = () => {};
export const setDarkProbe = fn => { isDark = fn; };
export const onTabChange = fn => { ontab = fn; };

const stack = () => tabs[tab] || [];
export const current = () => stack()[stack().length - 1];
export const currentTab = () => tab;

export function refreshBars() {
  call("bars", { light: !isDark() && !overlay }).catch(() => {});
}

// Android 13 et plus : le système doit savoir d'avance si l'app veut le geste Retour.
// Sinon il montre l'aperçu de l'écran d'accueil et ferme l'app lui-même.
let backWanted = null;
function announceBack() {
  const top = current();
  const wanted = !!overlay || stack().length > 1 || sheetIsOpen() || tab !== Object.keys(tabs)[0]
    || !!(top && top.canBack && top.canBack());
  if (wanted === backWanted) return;
  backWanted = wanted;
  call("backWanted", { on: wanted }).catch(() => {});
}

export function watchBack() {
  const observer = new MutationObserver(announceBack);
  const what = { subtree: true, childList: true, attributes: true, attributeFilter: ["class", "hidden"] };
  for (const id of ["app", "sheets", "player"]) observer.observe(document.getElementById(id), what);
  document.addEventListener("input", announceBack);
  announceBack();
}

/** Repart de zéro avec ces onglets : { nom: écran }. Le premier est celui d'accueil. */
export function reset(roots) {
  closeAllSheets();
  if (overlay) overlay.close();
  tabs = Object.fromEntries(Object.entries(roots).map(([name, screen]) => [name, [screen]]));
  tab = null;
  container().replaceChildren();
  openTab(Object.keys(roots)[0]);
}

/** Ouvre un onglet ; retoucher l'onglet actif ramène à son premier écran. */
export function openTab(name) {
  closeAllSheets();
  if (name === tab) {
    if (stack().length > 1) while (stack().length > 1) pop();
    else if (current().top) current().top();
    return;
  }
  for (const screen of stack()) screen.el.hidden = true;
  tab = name;
  for (const screen of stack()) {
    screen.el.hidden = false;
    if (!screen.el.isConnected) container().append(screen.el);
  }
  ontab(name);
  refreshBars();
  if (current().shown) current().shown();
}

export function push(screen) {
  const below = current();
  if (below.el.contains(document.activeElement)) document.activeElement.blur();
  below.el.inert = true;
  stack().push(screen);
  screen.el.classList.add("entering");
  container().append(screen.el);
  screen.el.offsetHeight;
  screen.el.classList.remove("entering");
  if (screen.shown) screen.shown();
}

export function pop() {
  if (stack().length < 2) return false;
  const top = stack().pop();
  current().el.inert = false;
  top.el.classList.add("entering");
  setTimeout(() => top.el.remove(), 220);
  if (current().shown) current().shown();
  return true;
}

/** Le lecteur plein écran, ou null quand il se referme. */
export function setOverlay(value) {
  overlay = value;
  for (const id of ["app", "dock"]) document.getElementById(id).inert = !!value;
  refreshBars();
  announceBack();
}

/** Bouton Retour d'Android. Renvoie false s'il faut quitter l'app. */
export function back() {
  if (closeTopSheet()) return true;
  if (overlay) {
    overlay.close();
    return true;
  }
  const top = current();
  if (top && top.back && top.back()) return true;
  if (pop()) return true;
  const first = Object.keys(tabs)[0];
  if (!tab || tab === first) return false;
  openTab(first);
  return true;
}
