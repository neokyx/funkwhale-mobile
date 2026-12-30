// Ce que l'interface sait du lecteur. La musique elle-même est jouée par PlayerService.java.

import { call } from "./native.js";

const listeners = new Set();
export const player = {
  status: "idle", wanted: false, index: -1, queue: [], revision: -1, position: 0, duration: 0,
  repeat: "off", shuffle: false, quality: "original", error: null, sleep: null, at: 0,
};

export const track = () => player.queue[player.index] || null;
export const position = () => {
  const now = player.position + (player.status === "playing" ? performance.now() - player.at : 0);
  return player.duration ? Math.min(now, player.duration) : now;
};
/** Durée avant l'arrêt programmé, en millisecondes, « track », ou null. */
export const sleep = () => (typeof player.sleep === "number" ? Math.max(0, player.sleep - (performance.now() - player.at)) : player.sleep);

/** Renvoie de quoi se désabonner. fn reçoit vrai quand le morceau a changé. */
export function onPlayer(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

let onskip = () => {};
export const onSkipped = fn => { onskip = fn; };

export function receiveState(text) {
  const next = JSON.parse(text);
  if (next.skippedTitle !== undefined) return onskip(next.skippedTitle);
  const before = track();
  Object.assign(player, next, { at: performance.now() });
  const after = track();
  for (const fn of listeners) fn((before && before.id) !== (after && after.id), !!next.queue);
}

const send = (cmd, args) => call(cmd, args).catch(() => {});
export const refresh = () => send("playerState");
export const play = (tracks, index = 0) => send("playerPlay", { tracks, index, shuffle: false });
export const playShuffled = tracks => send("playerPlay", { tracks, index: -1, shuffle: true });
export const toggle = () => send("playerToggle");
export const next = () => send("playerNext");
export const previous = () => send("playerPrevious");
export const seek = ms => send("playerSeek", { position: Math.round(ms) });
export const jump = index => send("playerJump", { index });
export const add = (tracks, asNext) => send("playerAdd", { tracks, next: asNext });
export const remove = index => send("playerRemove", { index });
export const setShuffle = on => send("playerShuffle", { on });
export const cycleRepeat = () => send("playerRepeat", { mode: { off: "all", all: "one", one: "off" }[player.repeat] });
export const setQuality = mode => send("playerQuality", { mode });
export const setSleep = args => send("playerSleep", args);
