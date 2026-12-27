import { Ledger } from "sextant-native";
import { platform } from "nsh";
import { FileDialog } from "nsh/desktop";
import { writeFile } from "fs/promises";
import { homedir } from "os";
import type { Platform, Preview } from "./src/model";

export function standalone(memory = false): Platform {
  const db = new Ledger(memory);
  const command = (op: string) => db.request(JSON.stringify({ op }));
  const desktop = ["windows", "macos", "linux"].includes(platform.os);
  return { saveFile: desktop ? async content => {
    const path = await FileDialog.saveFile({ fileName: `sextant-${Date.now()}.json`,
      title: "保存六分仪备份", directory: homedir() + "/Downloads",
      filters: [{ name: "六分仪备份", extensions: ["json"] }] });
    if (!path) return false;
    if (!path.toLowerCase().endsWith(".json")) throw new Error("请使用 .json 文件名");
    if (new TextEncoder().encode(content).byteLength > 8 * 1024 * 1024) throw new Error("桌面版备份暂限 8 MB");
    try { await writeFile(path, content); }
    catch { throw new Error("保存失败，请选择可写的位置后重试"); }
    return true;
  } : undefined, storage: {
    async read() { return JSON.parse(await command("read")); },
    async write(change) { await db.request(JSON.stringify(change)); },
    export: () => command("export"),
    async inspect(text) {
      return JSON.parse(await db.request(JSON.stringify({ op: "inspect", book: JSON.parse(text) }))) as Preview;
    },
    async restore() { await command("confirm"); },
    discard() { void command("discard").catch(() => {}); },
  } };
}
