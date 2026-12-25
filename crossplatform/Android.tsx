import { host, mount } from "nsh";
import { LedgerScreen } from "./src/LedgerScreen";
import type { Platform, Theme } from "./src/model";

const platform: Platform = {
  theme: host.params.theme as Theme,
  storage: {
    async read() { return JSON.parse(await host.call<string>("ledger", JSON.stringify({ op: "read" }))); },
    async write(command) { await host.call("ledger", JSON.stringify(command), { timeout: 0 }); },
  },
  native: {
    version: String(host.params.version),
    system: (op, payload) => host.call("system", JSON.stringify({ ...payload, op }), op === "restoreBackup" ? { timeout: 0 } : undefined),
    agent: (op, payload) => host.call("agent", JSON.stringify({ ...payload, op }), { timeout: 0 }),
    on: (event, listener) => host.on(event, listener),
  },
};
mount(() => <LedgerScreen platform={platform} />);
