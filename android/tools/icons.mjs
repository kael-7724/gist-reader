// Writes Icons.kt and the launcher icon from lucide (the website's icon set) and the Gist mark: node android/tools/icons.mjs
import { readFileSync, writeFileSync } from "node:fs";
const names = { book: "book-open", bookmark: "bookmark", stack: "layers", quote: "quote", chart: "chart-no-axes-column", library: "library", newspaper: "newspaper", lookup: "text-search", marker: "highlighter", letters: "a-large-small", settings: "settings", plus: "plus", trash: "trash-2", speaker: "volume-2", copy: "copy", upload: "cloud-upload", synced: "cloud-check", sparkles: "sparkles", redo: "rotate-cw", top: "arrow-up-to-line", eye: "eye", eyeOff: "eye-off", more: "ellipsis", close: "x", go: "arrow-right", back: "arrow-left", paste: "clipboard-paste", file: "file-up", type: "text-cursor-input", sun: "sun", moon: "moon", auto: "sun-moon", chevron: "chevron-right", down: "chevron-down", updown: "chevrons-up-down", key: "key-round", users: "users", logout: "log-out", search: "search", check: "check", alert: "circle-alert", link: "external-link", pencil: "pencil", share: "share-2", languages: "languages", choose: "list-checks", cards: "gallery-vertical-end", columns: "columns-2", offline: "wifi-off" };
const n = (v) => String(+(+v).toFixed(3));
const ellipse = (x, y, rx, ry) => `M${n(x - rx)} ${n(y)}a${n(rx)} ${n(ry)} 0 1 0 ${n(2 * rx)} 0a${n(rx)} ${n(ry)} 0 1 0 ${n(-2 * rx)} 0`;
// Lucide writes arc flags without spaces ("0 0022 17"), which Android's parser does not read.
const arcs = (d) => d.replace(/([aA])([^a-zA-Z]*)/g, (_, c, body) => {
  const out = []; let i = 0, rest = body.trim();
  while (rest) { const m = rest.match(i % 7 === 3 || i % 7 === 4 ? /^[\s,]*([01])/ : /^[\s,]*(-?(?:\d+\.?\d*|\.\d+))/); out.push(m[1]); rest = rest.slice(m[0].length).trim(); i++; }
  return c + out.join(" ");
});
const shape = ([tag, a]) => {
  const v = (k, d = 0) => +(a[k] ?? d);
  // Joined paths must each start from their own absolute point.
  if (tag === "path") return arcs(a.d).replace(/^m\s*(-?[\d.]+)[\s,]*(-?[\d.]+)\s*(?=(.?))/, (_, x, y, next) => `M${x} ${y}${/[-\d.]/.test(next) ? "l" : ""}`);
  if (tag === "circle") return ellipse(v("cx"), v("cy"), v("r"), v("r"));
  if (tag === "ellipse") return ellipse(v("cx"), v("cy"), v("rx"), v("ry"));
  if (tag === "line") return `M${a.x1} ${a.y1}L${a.x2} ${a.y2}`;
  if (tag === "polyline" || tag === "polygon") return "M" + a.points.trim().split(/\s+/).join(" ") + (tag === "polygon" ? "z" : "");
  if (tag === "rect") { const [x, y, w, h] = [v("x"), v("y"), v("width"), v("height")], r = Math.min(v("rx", a.ry ?? 0), w / 2, h / 2); return r ? `M${n(x + r)} ${n(y)}h${n(w - 2 * r)}a${n(r)} ${n(r)} 0 0 1 ${n(r)} ${n(r)}v${n(h - 2 * r)}a${n(r)} ${n(r)} 0 0 1 ${n(-r)} ${n(r)}h${n(2 * r - w)}a${n(r)} ${n(r)} 0 0 1 ${n(-r)} ${n(-r)}v${n(2 * r - h)}a${n(r)} ${n(r)} 0 0 1 ${n(r)} ${n(-r)}z` : `M${n(x)} ${n(y)}h${n(w)}v${n(h)}h${n(-w)}z`; }
  throw new Error(tag);
};
const lines = [];
for (const [name, file] of Object.entries(names)) {
  const source = readFileSync(`node_modules/lucide-react/dist/esm/icons/${file}.mjs`, "utf8");
  const nodes = Function(`return ${source.match(/__iconNode = (\[[\s\S]*?\]);\nconst/)[1]}`)();
  lines.push(`    val ${name} by icon("${nodes.map(shape).join("")}")`);
}
const mark = readFileSync("ios/Gist/Resources/Assets.xcassets/Mark.imageset/mark.svg", "utf8").match(/ d="([^"]+)"/)[1];
const short = mark.replace(/-?\d+\.\d+/g, (v) => String(+(+v).toFixed(1)));
const parts = short.match(/.{1,30000}/gs);
writeFileSync("android/app/src/main/kotlin/gist/ui/Icons.kt", `package gist.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun icon(path: String) = lazy {
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}

/** Written by android/tools/icons.mjs from lucide, the website's own icon set (ISC licence). */
object Icons {
${lines.join("\n")}
    val mark by lazy { ImageVector.Builder(defaultWidth = 100.dp, defaultHeight = 100.dp, viewportWidth = 100f, viewportHeight = 100f).addPath(addPathNodes(${parts.map((p) => `"${p}"`).join(" + ")}), fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero).build() }
}
`);
const vector = (tint) => `<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:scaleX="0.46" android:scaleY="0.46" android:translateX="31" android:translateY="31">
        <path android:fillColor="${tint}" android:pathData="${short}" />
    </group>
</vector>
`;
writeFileSync("android/app/src/main/res/drawable/ic_front.xml", vector("#1F1F1D"));
console.log(Object.keys(names).length, "icons; mark", mark.length, "→", short.length);
