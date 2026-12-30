import { call, openUrl } from "../native.js";
import { busy, choice, field, h, icon, textInput } from "../dom.js";
import { explain, t } from "../i18n.js";
import { state } from "../state.js";

/** Droits demandés par FunkwhaleApi.SCOPES, préremplis sur la page de création de jeton du serveur. */
const SCOPES = "read:libraries read:favorites read:playlists read:profile read:listenings write:favorites write:playlists write:listenings";

/** Le disque de l'icône, qui flotte. */
function sea() {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 400 150");
  svg.setAttribute("preserveAspectRatio", "xMinYMax slice");
  svg.setAttribute("class", "sea");
  svg.setAttribute("aria-hidden", "true");
  const wave = (y, amp, from) => {
    let d = `M${from} ${y}`;
    for (let x = from, up = true; x < 520; x += 40, up = !up) d += ` q20 ${up ? -amp : amp} 40 0`;
    return d + " V160 H-80 Z";
  };
  svg.innerHTML = `<g class="record"><circle cx="86" cy="76" r="62"/><circle class="groove" cx="86" cy="76" r="50"/><circle class="groove" cx="86" cy="76" r="38"/><circle class="label" cx="86" cy="76" r="23"/><circle class="hole" cx="86" cy="76" r="5"/></g>`
    + `<path class="wave far" d="${wave(104, 20, -80)}"/><path class="wave near" d="${wave(124, 20, -60)}"/>`;
  return svg;
}

export function connectScreen({ onconnected, onprivacy, notice }) {
  const { session } = state;
  const server = textInput({ value: session.baseUrl ? session.baseUrl.replace(/^https:\/\//, "") : "", inputMode: "url", enterKeyHint: "next" });
  const username = textInput({ autocomplete: "username", enterKeyHint: "next", value: session.user || "" });
  const password = textInput({ type: "password", autocomplete: "current-password", enterKeyHint: "go" });
  const token = textInput({ type: "password", enterKeyHint: "go" });
  let mode = "account";

  const http = h("p.warn", { hidden: true }, icon("warning"), t("connect_http"));
  const checkHttp = () => { http.hidden = mode === "guest" || !/^\s*http:\/\//i.test(server.value); };
  server.addEventListener("input", checkHttp);

  const serverField = field(t("connect_server"), server, { hint: t("connect_server_hint") });
  const passwordField = field(t("connect_password"), password, { hint: t("connect_password_help") });
  const tokenField = field(t("connect_token"), token);
  const tokenHelp = h("button.text", { type: "button", onclick: () => {
    const typed = server.value.trim().replace(/^(https?:\/\/[^/]+|[^/]+).*$/i, "$1");
    if (!typed) return serverField.setError(t("e_need_server"));
    openUrl(`${/^https?:\/\//i.test(typed) ? typed : "https://" + typed}/settings/applications/new?name=Funkwhale%20Mobile&scopes=${encodeURIComponent(SCOPES)}`).catch(() => {});
  } }, t("connect_token_help"));

  const panels = {
    account: h("div.group", field(t("connect_user"), username), passwordField),
    token: h("div.group", { hidden: true }, tokenField, tokenHelp),
    guest: h("p.quiet", { hidden: true }, t("connect_guest_help")),
  };
  const submit = h("button.primary.wide", { type: "submit" }, t("connect_action"));
  const tabs = choice([["account", t("connect_with_account")], ["token", t("connect_with_token")], ["guest", t("connect_with_guest")]],
    mode, value => {
      mode = value;
      for (const [name, el] of Object.entries(panels)) el.hidden = name !== mode;
      submit.textContent = t(mode === "guest" ? "connect_guest_action" : "connect_action");
      error.hidden = true;
      checkHttp();
    }, t("account"));
  const error = h("p.form-error", { hidden: true, role: "alert" });
  const form = h("form", { noValidate: true, onsubmit: connect },
    serverField, http, tabs, panels.account, panels.token, panels.guest, error, submit,
    h("button.text", { type: "button", onclick: onprivacy }, t("privacy_link")));
  checkHttp();

  async function connect(e) {
    e.preventDefault();
    error.hidden = true;
    const args = { mode, url: server.value.trim() };
    if (!args.url) return serverField.setError(t("e_need_server"));
    if (mode === "account") {
      args.username = username.value.trim();
      args.password = password.value;
      if (!args.username || !args.password) return passwordField.setError(t("e_need_credentials"));
    } else if (mode === "token") {
      args.token = token.value.trim();
      if (!args.token) return tokenField.setError(t("e_need_token"));
    }
    const done = busy(submit, t("connect_busy"));
    try {
      state.session = await call("connect", args);
      password.value = token.value = "";
      if (document.activeElement) document.activeElement.blur();
      onconnected();
    } catch (err) {
      error.textContent = explain(err).text;
      error.hidden = false;
      error.scrollIntoView({ block: "nearest" });
    } finally {
      done();
    }
  }

  return {
    el: h("section.screen.connect",
      h("div.connect-head",
        sea(),
        h("h1", t("connect_title")), h("p.lead", notice || t("connect_lead"))),
      form),
  };
}
