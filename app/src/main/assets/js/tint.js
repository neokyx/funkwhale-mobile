// Couleur dominante d'une pochette, pour teinter le lecteur et l'en-tête des albums.
// L'image vient de l'app elle-même (cover?u=…), le canvas peut donc être lu.

const SIDE = 24;
const known = new Map();

export function tint(src) {
  if (!known.has(src)) known.set(src, compute(src));
  return known.get(src);
}

async function compute(src) {
  const image = new Image();
  image.src = src;
  try { await image.decode(); } catch (e) { return null; }
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = SIDE;
  const context = canvas.getContext("2d", { willReadFrequently: true });
  context.drawImage(image, 0, 0, SIDE, SIDE);
  const data = context.getImageData(0, 0, SIDE, SIDE).data;

  // Teintes regroupées par tranches de 24°, les couleurs vives comptant davantage.
  const bins = Array.from({ length: 15 }, () => ({ weight: 0, x: 0, y: 0, s: 0 }));
  let gray = 0;
  for (let i = 0; i < data.length; i += 4) {
    const [hue, sat, light] = toHsl(data[i] / 255, data[i + 1] / 255, data[i + 2] / 255);
    const weight = sat * (1 - Math.abs(light - 0.5) * 1.6);
    if (weight < 0.08) { gray++; continue; }
    const bin = bins[Math.floor(hue / 24) % 15];
    bin.weight += weight;
    bin.x += Math.cos(hue * Math.PI / 180) * weight;
    bin.y += Math.sin(hue * Math.PI / 180) * weight;
    bin.s += sat * weight;
  }
  const best = bins.reduce((a, b) => (b.weight > a.weight ? b : a));
  const hue = best.weight ? Math.round((Math.atan2(best.y, best.x) * 180 / Math.PI + 360) % 360) : 200;
  const mostlyGray = gray > SIDE * SIDE * 0.9;
  const sat = mostlyGray ? 10 : Math.round(Math.min(62, Math.max(28, (best.s / best.weight) * 70)));
  // Clarté bridée : le texte blanc du lecteur reste lisible quelle que soit la pochette.
  return { soft: `hsl(${hue} ${sat}% 50% / .28)`, top: `hsl(${hue} ${sat}% 25%)`, bottom: `hsl(${hue} ${Math.round(sat * 0.8)}% 10%)` };
}

function toHsl(r, g, b) {
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const light = (max + min) / 2;
  const range = max - min;
  if (!range) return [0, 0, light];
  const sat = range / (1 - Math.abs(2 * light - 1));
  const hue = max === r ? ((g - b) / range + 6) % 6 : max === g ? (b - r) / range + 2 : (r - g) / range + 4;
  return [hue * 60, sat, light];
}
