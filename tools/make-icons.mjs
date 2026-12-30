// Génère assets/js/icons.js à partir de lucide-static (licence ISC).
// Usage : node tools/make-icons.mjs <dossier lucide-static/icons>
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
const names = {
  add: "list-plus", back: "arrow-left", check: "check", close: "x", down: "chevron-down", heart: "heart",
  home: "house", library: "library", more: "ellipsis", music: "music", next: "skip-forward", pause: "pause",
  person: "user", play: "play", playnext: "list-start", playlast: "list-end", plus: "plus", previous: "skip-back",
  queue: "list-music", refresh: "refresh-cw", repeat: "repeat", repeatone: "repeat-1", search: "search",
  settings: "settings", share: "share-2", shuffle: "shuffle", sort: "arrow-down-up", timer: "timer",
  trash: "trash-2", disc: "disc-3", warning: "triangle-alert",
};
const out = Object.entries(names).map(([key, file]) => {
  const svg = readFileSync(join(process.argv[2], file + ".svg"), "utf8");
  const body = svg.replace(/<!--[\s\S]*?-->/g, "").replace(/^[\s\S]*?<svg[^>]*>/, "").replace(/<\/svg>\s*$/, "");
  return `  ${key}: ${JSON.stringify(body.replace(/\s*\n\s*/g, "").trim())},`;
});
writeFileSync(new URL("../app/src/main/assets/js/icons.js", import.meta.url),
  "// Icônes Lucide (https://lucide.dev), licence ISC. Fichier généré par tools/make-icons.mjs.\nexport default {\n" + out.join("\n") + "\n};\n");
