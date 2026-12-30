// Produit docs/confidentialite.html, la version web de la politique,
// à partir du texte affiché dans l'app (assets/js/privacy.js).
// Usage : node tools/make-privacy.mjs
import { readFileSync, writeFileSync } from "node:fs";
const root = new URL("../", import.meta.url);
const assets = new URL("app/src/main/assets/", root);
const source = readFileSync(new URL("js/privacy.js", assets), "utf8");
const { policies } = await import("data:text/javascript;base64," + Buffer.from(source).toString("base64"));
const font = readFileSync(new URL("fonts/bricolage.woff2", assets)).toString("base64");

const esc = s => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
const block = x => (Array.isArray(x) ? `<ul>\n${x.map(i => `<li>${esc(i)}</li>`).join("\n")}\n</ul>` : `<p>${esc(x)}</p>`);
const article = (lang, p) => `<article id="${lang}" lang="${lang}">
<header><div>
<h1>${esc(p.title)}</h1>
<p class="lead">${esc(p.summary)}</p>
<p class="date">${esc(p.date)}. ${lang === "fr" ? '<a href="#en" hreflang="en" lang="en">Read in English</a>' : '<a href="#fr" hreflang="fr" lang="fr">Lire en français</a>'}</p>
</div></header>
${p.sections.map(([title, ...content]) => `<section>\n<h2>${esc(title)}</h2>\n<div>\n${content.map(block).join("\n")}\n</div>\n</section>`).join("\n")}
</article>`;

writeFileSync(new URL("docs/confidentialite.html", root), `<!DOCTYPE html>
<html lang="fr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(policies.fr.title)}</title>
<style>
@font-face { font-family: Bricolage; src: url(data:font/woff2;base64,${font}) format("woff2"); font-weight: 200 800; }
:root { color-scheme: light dark; --ground: light-dark(#f7f5ef, #1b1a1c); --ink: light-dark(#2b2729, #f2ede7); --soft: light-dark(#675f61, #b1a8a6); --line: light-dark(#e5e0d6, #3a373b); --mat: linear-gradient(100deg, #05769d, #054f6d); }
:root[data-theme=light] { color-scheme: light; }
:root[data-theme=dark] { color-scheme: dark; }
* { box-sizing: border-box; margin: 0; }
body { background: var(--ground); color: var(--ink); font: 400 1.0625rem/1.6 Bricolage, system-ui, sans-serif; overflow-wrap: anywhere; }
header { background: var(--mat); color: #fff; padding: 3rem 0 2.5rem; }
header > div, section { max-width: 62rem; margin: 0 auto; }
header > div { padding: 0 1.25rem; }
h1 { font-size: clamp(2rem, 6vw, 3rem); line-height: 1.06; font-weight: 750; letter-spacing: -.02em; max-width: 18em; text-wrap: balance; overflow-wrap: normal; }
.lead { font-size: 1.25rem; line-height: 1.45; max-width: 38rem; margin-top: 1.25rem; }
.date { margin-top: 1.25rem; color: #dcf0f6; }
header a { color: #ffffff; display: inline-block; padding: .5rem 0; }
section { padding: 1.75rem 1.25rem; border-top: 1px solid var(--line); }
header + section { border-top: 0; }
h2 { font-size: 1.25rem; line-height: 1.3; font-weight: 700; margin-bottom: .75rem; }
section p, ul { max-width: 40rem; }
section p + p, p + ul, ul + p { margin-top: .75rem; }
ul { padding-left: 1.25rem; }
li + li { margin-top: .5rem; }
li::marker { color: var(--soft); }
:focus-visible { outline: 3px solid #ff7a2f; outline-offset: 3px; }
article + article { margin-top: 3rem; }
article:last-of-type { padding-bottom: 3rem; }
@media (min-width: 52rem) { section { display: grid; grid-template-columns: 17rem minmax(0, 1fr); gap: 2.5rem; } h2 { margin: 0; } }
</style>
</head>
<body>
${article("fr", policies.fr)}
${article("en", policies.en)}
</body>
</html>
`);
console.log("docs/confidentialite.html");
