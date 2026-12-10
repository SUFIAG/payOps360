// Fails when en and ar message files do not have the same keys (run in CI and before release).
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("../messages/", import.meta.url));
const flatten = (obj, prefix = "") =>
  Object.entries(obj).flatMap(([k, v]) => (v && typeof v === "object" ? flatten(v, `${prefix}${k}.`) : [`${prefix}${k}`]));

let problems = 0;
for (const file of readdirSync(join(root, "en"))) {
  const en = new Set(flatten(JSON.parse(readFileSync(join(root, "en", file), "utf8"))));
  const ar = new Set(flatten(JSON.parse(readFileSync(join(root, "ar", file), "utf8"))));
  for (const k of en) if (!ar.has(k)) { console.error(`ar/${file} is missing ${k}`); problems++; }
  for (const k of ar) if (!en.has(k)) { console.error(`en/${file} is missing ${k}`); problems++; }
}
if (problems) { console.error(`${problems} message key mismatch(es)`); process.exit(1); }
console.log("Message files match.");
