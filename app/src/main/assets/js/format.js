import { language, plural, t } from "./i18n.js";

/** 187 secondes deviennent « 3:07 ». */
export function clock(seconds) {
  const s = Math.max(0, Math.floor(seconds || 0));
  const two = n => String(n).padStart(2, "0");
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`;
}

/** Durée d'un album ou d'une liste : « 24 min », « 1 h 05 ». */
export function length(seconds) {
  const minutes = Math.max(1, Math.round(seconds / 60));
  return minutes < 60 ? t("minutes", { n: minutes })
    : t("hours", { h: Math.floor(minutes / 60), m: String(minutes % 60).padStart(2, "0") });
}

export const year = album => (album.date || "").slice(0, 4);

export const facts = (...parts) => parts.filter(Boolean).join(" · ");

export const tracksCount = n => (n ? plural("tracks", n) : "");

export const sortNames = names => [...names].sort((a, b) => a.localeCompare(b, language()));
