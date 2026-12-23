// Writes the website's own answers, for comparing with the Swift port: node ios/Tests/parity.mjs > expected.txt
import { readFileSync } from "node:fs";
import lemmatizer from "wink-lemmatizer";
const normalize = (v) => v.normalize("NFKC").toLowerCase().replace(/[’]/g, "'").replace(/^[^a-z]+|[^a-z']+$/g, "");
const candidates = (v) => { const w = normalize(v); if (!w) return []; const l = [lemmatizer.verb(w), lemmatizer.noun(w), lemmatizer.adjective(w)].map(normalize).filter(Boolean); return [...new Set([...l.filter((c) => c !== w), w])]; };
const base = readFileSync("ios/Gist/Resources/lexicon.txt", "utf8").split("\n").map((l) => l.slice(0, -1));
const words = new Set(base);
for (const l of readFileSync("ios/Gist/Resources/exceptions.txt", "utf8").split("\n")) words.add(l.split(" ")[1]);
base.forEach((w, i) => { if (i % 3 === 0) for (const e of ["s", "es", "ed", "ing", "er", "est", "'s"]) { words.add(w + e); if (w.endsWith("e")) words.add(w.slice(0, -1) + e); if (w.endsWith("y")) words.add(w.slice(0, -1) + "i" + e); } });
for (const w of ["Women’s", "“Hello”", "3rd", "", "dogs'", "Policies", "constructor"]) words.add(w);
console.log([...words].map((w) => `${w}\t${candidates(w).join(",")}`).join("\n"));
