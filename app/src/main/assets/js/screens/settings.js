import { call, env, openUrl } from "../native.js";
import { choice, confirm, h, iconButton, toast } from "../dom.js";
import { explain, t } from "../i18n.js";
import { host, prefs, setPref, state } from "../state.js";
import * as player from "../player.js";

export function settingsScreen({ ontheme, onlanguage, onlogout, onprivacy, onback }) {
  const { session } = state;
  const key = session.guest ? "logout_guest" : "logout";
  const link = (text, url) => h("button.text", { type: "button", onclick: () => openUrl(url).catch(() => {}) }, text);
  const el = h("section.screen",
    h("header.top", iconButton("back", t("back"), onback), h("h1", t("settings"))),
    h("div.scroll.page.cards",
      h("section", h("h2", t("account")),
        h("dl",
          h("div", h("dt", t("server")), h("dd", host())),
          h("div", h("dt", t("account")), h("dd", session.guest ? t("guest") : session.user)),
          h("div", h("dt", t("api_version")), h("dd", t("api_major", { n: session.api })))),
        h("button.outline", { type: "button", onclick: () => confirm({
          title: t(key + "_title"), text: t(key + "_text"), action: t(key), explain, run: onlogout,
        }) }, t(key))),
      h("section", h("h2", t("quality")),
        choice([["original", t("quality_original")], ["saver", t("quality_saver")], ["light", t("quality_light")]],
          player.player.quality, value => player.setQuality(value), t("quality"), ".column"),
        h("p.quiet", t("quality_text"))),
      h("section", h("h2", t("appearance")),
        choice([["auto", t("auto")], ["light", t("light")], ["dark", t("dark")]], prefs.theme,
          value => { setPref("theme", value); ontheme(); }, t("appearance"))),
      h("section", h("h2", t("language")),
        choice([["auto", t("auto")], ["fr", "Français"], ["en", "English"]], prefs.lang,
          value => { setPref("lang", value); onlanguage(); }, t("language"))),
      h("section", h("h2", t("storage")), h("p.quiet", t("storage_text")),
        h("button.outline", { type: "button", onclick: () => call("clearCovers").then(() => toast(t("storage_cleared")), () => {}) }, t("storage_clear"))),
      h("section", h("h2", t("about")),
        h("p.quiet", t("about_text", { version: env.version })),
        h("div.text-links",
          h("button.text", { type: "button", onclick: onprivacy }, t("privacy_link")),
          link(t("about_code"), "https://github.com/neokyx/funkwhale-mobile"),
          link(t("about_source"), "https://www.funkwhale.audio")))));
  return { el };
}
