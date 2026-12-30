// Barre du bas (morceau en cours et onglets) et lecteur plein écran.

import { cover, h, icon, iconButton, sheet, toast } from "./dom.js";
import { haptic } from "./native.js";
import { explain, t } from "./i18n.js";
import { clock } from "./format.js";
import { signedIn } from "./state.js";
import * as model from "./model.js";
import * as nav from "./nav.js";
import * as p from "./player.js";
import { heart, trackMenu } from "./parts.js";
import { tint } from "./tint.js";
import { go } from "./routes.js";

const TABS = [["home", "home"], ["library", "library"], ["search", "search"]];
let dispose = () => {};

export function createDock() {
  dispose();
  const dock = document.getElementById("dock");
  const layer = document.getElementById("player");
  const { player } = p;

  // --- Morceau en cours ---------------------------------------------------------

  const miniCover = h("span");
  const miniTitle = h("span.name");
  const miniArtist = h("span.sub");
  const miniLine = h("i.line");
  const miniPlay = iconButton("play", t("play"), press(p.toggle));
  const mini = h("div.mini", { hidden: true },
    h("button.mini-main", { type: "button", "aria-label": t("open_player"), onclick: open }, miniCover, h("span.row-text", miniTitle, miniArtist)),
    miniPlay, iconButton("next", t("next"), press(p.next)), miniLine);

  const buttons = TABS.map(([name, symbol]) => h("button.tab", { type: "button", onclick: () => nav.openTab(name) }, icon(symbol), h("span", t(name))));
  dock.replaceChildren(mini, h("nav.tabs", buttons));
  dock.hidden = false;
  nav.onTabChange(name => buttons.forEach((b, i) => {
    if (TABS[i][0] === name) b.setAttribute("aria-current", "page"); else b.removeAttribute("aria-current");
  }));

  // --- Plein écran ------------------------------------------------------------------

  const bigCover = h("div.full-cover");
  const title = h("h2");
  const artist = h("button.text.artist", { type: "button", onclick: () => leave(x => x.artistId && go.artist({ id: x.artistId, name: x.artist })) });
  const like = signedIn() ? heart({ id: 0 }) : null;
  const slider = h("input.slider", { type: "range", min: 0, max: 1000, step: 1, value: 0, "aria-label": t("progress") });
  const elapsed = h("span");
  const remaining = h("span");
  const shuffle = iconButton("shuffle", "", press(() => p.setShuffle(!player.shuffle)), ".mode");
  const repeat = iconButton("repeat", "", press(p.cycleRepeat), ".mode");
  const playButton = h("button.play", { type: "button", onclick: press(p.toggle) });
  const problem = h("p.problem", { hidden: true, role: "alert" });
  const timer = h("button.timer", { type: "button", onclick: chooseSleep });
  const full = h("section.full", { role: "dialog", "aria-modal": "true", "aria-label": t("now_playing"), tabIndex: -1 },
    h("header.full-top", iconButton("down", t("close_player"), close), h("p.album"), iconButton("more", t("more", { title: "" }).trim(), () => {
      const now = p.track();
      if (now) trackMenu(now, { before: close });
    })),
    bigCover,
    h("div.full-text", h("div.titles", title, artist), like),
    problem,
    h("div.progress", slider, h("div.times", elapsed, remaining)),
    h("div.controls", shuffle, iconButton("previous", t("previous"), press(p.previous), ".skip"), playButton,
      iconButton("next", t("next"), press(p.next), ".skip"), repeat),
    h("footer.full-bottom", timer, h("button.timer", { type: "button", onclick: openQueue }, icon("queue"), t("queue"))));
  layer.replaceChildren(full);
  layer.hidden = true;
  layer.classList.remove("shown");
  const albumLine = full.querySelector(".album");
  let shown = false;
  let dragging = false;

  function press(fn) {
    return () => { haptic(); fn(); };
  }

  function open() {
    if (shown || !p.track()) return;
    shown = true;
    layer.hidden = false;
    layer.offsetHeight;
    layer.classList.add("shown");
    full.style.transform = "";
    nav.setOverlay({ close });
    full.focus({ preventScroll: true });
    update(true);
    tick();
  }

  function close() {
    if (!shown) return;
    shown = false;
    layer.classList.remove("shown");
    full.style.transform = "";
    nav.setOverlay(null);
    setTimeout(() => { if (!shown) layer.hidden = true; }, 260);
  }

  function leave(fn) {
    const now = p.track();
    close();
    if (now) fn(now);
  }

  // Tirer vers le bas depuis la pochette ou l'en-tête referme le lecteur.
  let from = null;
  let moved = 0;
  full.addEventListener("touchstart", e => { from = e.target.closest("input, .controls, .full-bottom") ? null : e.touches[0].clientY; moved = 0; }, { passive: true });
  full.addEventListener("touchmove", e => {
    if (from === null) return;
    moved = Math.max(0, e.touches[0].clientY - from);
    full.style.transition = "none";
    full.style.transform = `translateY(${moved}px)`;
  }, { passive: true });
  const drop = () => {
    if (from === null) return;
    from = null;
    full.style.transition = "";
    if (moved > 120) close(); else full.style.transform = "";
  };
  full.addEventListener("touchend", drop);
  full.addEventListener("touchcancel", drop);

  slider.addEventListener("input", () => { dragging = true; paint(slider.value / 1000 * player.duration); });
  slider.addEventListener("change", () => {
    dragging = false;
    p.seek(slider.value / 1000 * player.duration);
  });

  // --- Affichage --------------------------------------------------------------------------

  function paint(ms) {
    const part = player.duration ? Math.min(1, ms / player.duration) : 0;
    miniLine.style.transform = `scaleX(${part})`;
    if (!shown) return;
    if (!dragging) slider.value = Math.round(part * 1000);
    slider.style.setProperty("--part", part * 100 + "%");
    slider.setAttribute("aria-valuetext", `${clock(ms / 1000)} / ${clock(player.duration / 1000)}`);
    elapsed.textContent = clock(ms / 1000);
    remaining.textContent = player.duration ? "-" + clock((player.duration - ms) / 1000) : "";
  }

  let ticking = null;
  function tick() {
    clearTimeout(ticking);
    ticking = null;
    if (!dragging) paint(p.position());
    paintTimer();
    if (player.status === "playing" && !document.hidden) ticking = setTimeout(tick, shown ? 250 : 1000);
  }

  function paintTimer() {
    const left = p.sleep();
    const text = left === "track" ? t("sleep_set_track") : left ? t("sleep_set", { n: Math.max(1, Math.ceil(left / 60000)) }) : t("sleep");
    if (timer.dataset.text === text) return;
    timer.dataset.text = text;
    timer.classList.toggle("on", !!left);
    timer.replaceChildren(icon("timer"), text);
  }

  let coverShown = null;
  function update(changed) {
    const now = p.track();
    mini.hidden = !now;
    if (!now) return close();
    const waiting = player.status === "loading";
    const symbol = player.wanted ? "pause" : "play";
    miniPlay.replaceChildren(waiting ? h("span.spinner") : icon(symbol));
    miniPlay.setAttribute("aria-label", t(symbol));
    playButton.replaceChildren(waiting ? h("span.spinner") : icon(symbol));
    playButton.setAttribute("aria-label", t(symbol));
    full.classList.toggle("paused", !player.wanted);

    if (changed || coverShown !== now.id) {
      coverShown = now.id;
      miniTitle.textContent = title.textContent = now.title;
      miniArtist.textContent = artist.textContent = now.artist || t("unknown_artist");
      albumLine.textContent = now.album;
      miniCover.replaceChildren(cover(model.image(now.thumb), ".small"));
      bigCover.replaceChildren(cover(model.image(now.cover), ".big"));
      if (like) like.set(now);
      const src = model.image(now.cover);
      const paintTint = c => {
        if (coverShown !== now.id) return;
        layer.style.setProperty("--tint-top", c ? c.top : "");
        layer.style.setProperty("--tint-bottom", c ? c.bottom : "");
      };
      if (src) tint(src).then(paintTint); else paintTint(null);
    }

    shuffle.setAttribute("aria-pressed", String(player.shuffle));
    shuffle.setAttribute("aria-label", t(player.shuffle ? "shuffle_on" : "shuffle_off"));
    repeat.setAttribute("aria-pressed", String(player.repeat !== "off"));
    repeat.setAttribute("aria-label", t("repeat_" + player.repeat));
    repeat.replaceChildren(icon(player.repeat === "one" ? "repeatone" : "repeat"));
    problem.hidden = !player.error;
    if (player.error) problem.textContent = explain({ code: player.error }).text;
    tick();
  }

  let lastError = null;
  const stop = p.onPlayer(changed => {
    update(changed);
    if (player.error && player.error !== lastError && !shown) toast(explain({ code: player.error }).text);
    lastError = player.error;
  });
  const onvisible = () => { if (!document.hidden) tick(); };
  document.addEventListener("visibilitychange", onvisible);
  dispose = () => { stop(); clearTimeout(ticking); document.removeEventListener("visibilitychange", onvisible); };
  update(true);

  // --- File d'attente ----------------------------------------------------------------------------

  function openQueue() {
    const list = h("ul.tracks.queue");
    function fill() {
      list.replaceChildren(...player.queue.map((track, i) => h("li.row" + (i === player.index ? ".current" : i < player.index ? ".past" : ""),
        h("button.row-main", { type: "button", "aria-current": i === player.index ? "true" : "false", onclick: press(() => p.jump(i)) },
          h("span.lead.pic", cover(model.image(track.thumb), ".small"), h("span.bars", { "aria-hidden": "true" }, h("i"), h("i"), h("i"))),
          h("span.row-text", h("span.name", track.title), h("span.sub", track.artist || t("unknown_artist")))),
        iconButton("close", `${t("queue_remove")} : ${track.title}`, press(() => p.remove(i))))));
      list.classList.toggle("still", player.status !== "playing");
    }
    fill();
    const off = p.onPlayer((changed, queueChanged) => {
      if (!player.queue.length) closeSheet();
      else if (changed || queueChanged) fill();
      list.classList.toggle("still", player.status !== "playing");
    });
    const closeSheet = sheet(t("queue"), list, { onclose: off });
    const now = list.querySelector(".current");
    if (now) now.scrollIntoView({ block: "center" });
  }

  function chooseSleep() {
    const set = args => { p.setSleep(args); closeSheet(); };
    const line = (text, args) => h("li", h("button.action", { type: "button", onclick: () => set(args) }, h("span", text)));
    const closeSheet = sheet(t("sleep"), [h("p.sheet-sub", t("sleep_text")), h("ul.actions",
      p.sleep() && line(t("sleep_off"), { minutes: 0 }),
      line(t("sleep_track"), { track: true }),
      [15, 30, 45, 60].map(n => line(t("sleep_minutes", { n }), { minutes: n })))]);
  }

  return { open, close };
}

export function removeDock() {
  dispose();
  dispose = () => {};
  document.getElementById("dock").hidden = true;
  document.getElementById("dock").replaceChildren();
}
