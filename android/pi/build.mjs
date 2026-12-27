import { build } from "esbuild";
import { readFile, writeFile } from "node:fs/promises";

const dir = "../app/build/generated/pi";
const result = await build({
  entryPoints: ["loop.mjs"], bundle: true, format: "iife", platform: "browser",
  target: "es2022", minify: true, legalComments: "inline", metafile: true,
  outfile: dir + "/sextant-pi.js",
});
const packages = new Set(Object.keys(result.metafile.outputs).flatMap(file =>
  Object.entries(result.metafile.outputs[file].inputs)
    .filter(([, data]) => data.bytesInOutput > 0)
    .map(([path]) => path.match(/^node_modules\/((?:@[^/]+\/)?[^/]+)/)?.[1]).filter(Boolean)));
let notices = "";
for (const pkg of [...packages].sort()) {
  const root = "node_modules/" + pkg;
  const meta = JSON.parse(await readFile(root + "/package.json"));
  const license = await readFile(pkg.startsWith("@earendil-works/pi-") ? "LICENSE.pi" : root + "/LICENSE", "utf8");
  notices += pkg + " " + meta.version + "\n" + license + "\n\n";
}
await writeFile(dir + "/sextant-pi-licenses.txt", notices);
