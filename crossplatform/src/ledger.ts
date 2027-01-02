import { batch, cleanup, computed, effect, lifecycle, setColorScheme, signal, untracked, type JSX } from "nsh";
import { createNavStack } from "nsh/base";
import type { Directory } from "./EntryCategories";
import { period } from "./domain";
import { byTime, budgets, catalog, filtered, inRange, report, sum } from "./insights";
import { blankBook, emptyFilter, type Category, type Entry, type Intent, type Interval, type Item,
  type Mutation, type Plan, type Platform, type Rule, type Theme } from "./model";

export type Tab = "home" | "analytics" | "plans" | "settings";
export type Route =
  | { page: "main" | "calendar" | "filter" | "categories" | "payments" | "merchants" | "automation" |
    "backup" | "appearance" | "agent" | "agentSettings" | "agentModel" | "history" | "memory" | "skills" | "servers" | "about" }
  | { page: "entry"; entry?: Entry; day?: number; plan?: Plan; draft?: QuickDraft; onSaved?: () => void; fromDock?: boolean }
  | { page: "entryCategory"; directory: Directory }
  | { page: "form"; title: string; render: () => JSX.Element }
  | { page: "date"; initial: number; choose: (day: number) => void }
  | { page: "budget"; category?: string }
  | { page: "plan"; plan?: Plan }
  | { page: "category"; item?: Category; parent?: Category; income?: boolean }
  | { page: "payment"; item?: Item }
  | { page: "merchant"; rule: Rule }
  | { page: "detail"; title: string; ids: string[] }
  | { page: "choice"; title: string; selected: string; options: Option[]; choose: (value: string) => void };
export type Option = { id: string; label: string; detail?: string; icon?: string };
export type EntryRoute = Extract<Route, { page: "entry" }>;
export type SheetRoute = Extract<Route, { page: "entry" | "entryCategory" }>;
export type QuickDraft = Pick<Entry, "amountCents" | "type" | "description" | "categoryId">;
export interface Prompt {
  title: string;
  message: string;
  submit: string;
  confirm: () => void;
  cancel?: () => void;
}

export function errorText(cause: unknown) {
  const message = cause instanceof Error ? cause.message : String(cause);
  return message.match(/[\u3400-\u9fff][^\n]*/)?.[0].slice(0, 160) ?? "操作失败，请重试";
}

export function createLedger(platform: Platform) {
  const { storage, native } = platform;
  const nav = createNavStack<Route>([{ page: "main" }]);
  // New entries and the editor’s category picker overlay the current page.
  // The saved entry stays on the navigation stack with its draft intact.
  const sheet = signal<SheetRoute | null>(null);
  const tab = signal<Tab>("home");
  const now = signal(Date.now()), anchor = signal(Date.now()), analysisDate = signal(Date.now());
  const mode = signal<Interval>("month"), metric = signal<"expense" | "income">("expense");
  const theme = signal<Theme>(platform.theme ?? "system");
  const book = signal(blankBook()), ready = signal(false), busy = signal(false);
  const error = signal(""), notice = signal(""), prompt = signal<Prompt | null>(null);
  const undo = signal<{ label: string; action: Mutation } | null>(null);
  const filter = signal(emptyFilter());
  const planTab = signal<"budget" | "recurring">("budget");
  const cat = computed(() => catalog(book()));
  const month = computed(() => period(anchor()));
  const filtering = computed(() => Object.values(filter()).some(Boolean));
  const rows = computed(() => filtering() ? filtered(book(), cat(), filter(), anchor()) : book().transactions);
  const monthRows = computed(() => inRange(book().transactions, month().start, month().end));
  const summary = computed(() => sum(monthRows(), cat()));
  const plans = computed(() => budgets(book(), cat(), anchor()));
  const total = computed(() => plans().find(r => !r.categoryId));
  const analysis = computed(() => report(book(), cat(), analysisDate(), mode(), metric(), now()));
  const setting = (name: string) => book().settings.find(s => s.key === name)?.value;
  const top = () => sheet() ?? nav.routes().at(-1)!;
  const guards = signal(new Map<Route, () => boolean>());
  let pending = false, alive = true, initial = true, restorePending = false;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const incoming: Intent[] = [];

  function toast(message: string) {
    clearTimeout(timer);
    notice.set(message);
    timer = setTimeout(() => notice.set(""), 2800);
  }
  function go(route: Route) {
    if (busy() || sheet()) return;
    error.set("");
    if (route.page === "entryCategory" || (route.page === "entry" && !route.entry)) sheet.set(route);
    else nav.push(route);
  }
  function back() {
    if (busy()) return;
    error.set("");
    if (sheet()) sheet.set(null);
    else nav.pop();
  }
  function watchDraft(snapshot: () => unknown) {
    const route = untracked(top);
    const saved = JSON.stringify(untracked(snapshot));
    const changed = () => JSON.stringify(snapshot()) !== saved;
    guards.update(old => new Map(old).set(route, changed));
    cleanup(() => guards.update(old => {
      if (old.get(route) !== changed) return old;
      const current = new Map(old);
      current.delete(route);
      return current;
    }));
  }
  const dirty = (route: Route) => guards().get(route)?.() ?? false;
  function requestBack(route = top()) {
    if (busy() || route !== top()) return;
    if (!dirty(route)) { back(); return; }
    confirm({ title: route.page === "entry" ? "放弃这笔记录？" : "放弃修改？",
      message: "返回后，刚刚填写的内容将不会保存。", submit: "放弃", confirm: back });
  }
  function page(value: Tab) {
    if (busy()) return;
    nav.popToRoot();
    error.set("");
    tab.set(value);
  }
  function detail(title: string, entries: Entry[]) {
    go({ page: "detail", title, ids: entries.map(e => e.id) });
  }
  function handleIntent() {
    if (!ready() || busy() || prompt()) return;
    if (restorePending) {
      restorePending = false;
      selectMonth(Date.now());
      page("home");
    }
    if (!incoming.length) return;
    const req = incoming.shift()!;
    const pushes = ["agent", "transaction", "entry"].includes(req.destination);
    if (sheet()?.page === "entry" && req.destination === "entry") return;
    if (!pushes && nav.routes().some(dirty)) {
      confirm({ title: "放弃修改并跳转？", message: "从小组件打开新页面后，正在编辑的内容会丢失。",
        submit: "放弃并前往", confirm: () => navigate(req) });
    } else navigate(req);
  }
  function navigate(req: Intent) {
    sheet.set(null);
    const { destination, id } = req;
    if (destination === "agent") {
      if (top().page !== "agent") go({ page: "agent" });
    } else if (destination === "transaction") {
      const entry = book().transactions.find(e => e.id === id);
      if (entry) go({ page: "entry", entry });
      else toast("找不到这笔记录");
    } else if (destination === "entry") go({ page: "entry" });
    else if (destination === "budget" || destination === "recurring") {
      anchor.set(Date.now());
      planTab.set(destination);
      page("plans");
      const plan = book().recurringExpenses.find(p => p.id === id);
      if (plan) go({ page: "plan", plan });
    } else if (destination === "expense" || destination === "income") {
      mode.set("month");
      analysisDate.set(Date.now());
      metric.set(destination);
      page("analytics");
    } else {
      selectMonth(Date.now());
      page("home");
      if (destination === "today") go({ page: "calendar" });
    }
  }
  function selectMonth(date: number) {
    anchor.set(date);
    filter.set(emptyFilter());
  }
  function tick() {
    const t = Date.now();
    if (period(t).start !== period(now()).start && period(anchor()).start === period(now()).start &&
        !filter().from && !filter().to && !filter().monthOnly) anchor.set(t);
    if (period(t).today !== period(now()).today) {
      if (period(analysisDate()).today === period(now()).today) analysisDate.set(t);
      now.set(t);
    }
  }
  async function read() {
    const next = await storage.read();
    next.transactions.sort(byTime);
    if (!alive) return;
    batch(() => {
      tick();
      book.set(next);
      const pref = setting("theme_preference");
      const value = pref === "light" || pref === "dark" || pref === "dynamic" ? pref : "system";
      if (value !== theme()) {
        theme.set(value);
        setColorScheme(value === "dynamic" ? "system" : value);
      }
      ready.set(true);
    });
  }
  async function run(operation: () => Promise<void>, done?: () => void) {
    if (busy() || !alive) return;
    busy.set(true);
    error.set("");
    let ok = false;
    try {
      await operation();
      ok = true;
    } catch (cause) { error.set(errorText(cause)); }
    finally { busy.set(false); }
    if (!alive) return;
    if (ok) done?.();
    if (pending) {
      pending = false;
      void refresh();
    } else handleIntent();
  }
  function refresh() {
    if (busy()) { pending = true; return; }
    return run(read);
  }
  function write(command: Mutation, done?: () => void) {
    let reloadFailed = false;
    return run(async () => {
      await storage.write(command);
      pending = false;
      undo.set(null);
      try { await read(); }
      catch { reloadFailed = true; }
    }, () => {
      if (command.op === "add" && !reloadFailed) {
        const saved = book().transactions.find(e => e.id === command.entry.id);
        if (saved) undo.set({ label: "撤销刚才一笔", action: { op: "delete", id: saved.id, expected: saved.updatedAt } });
      } else if (command.op === "delete") {
        undo.set({ label: "撤销删除", action: { op: "restore", id: command.id } });
      }
      done?.();
      if (reloadFailed) {
        ready.set(false);
        error.set("更改已保存，刷新失败，请重新加载账本");
      }
    });
  }
  function undoLast() {
    const item = undo();
    if (item) return write(item.action, () => { undo.set(null); toast("已撤销"); });
  }
  function confirm(value: Prompt) { if (!busy()) prompt.set(value); }
  function cancelPrompt() { const old = prompt(); prompt.set(null); old?.cancel?.(); handleIntent(); }
  function acceptPrompt() { const old = prompt(); prompt.set(null); old?.confirm(); }

  if (native) {
    cleanup(native.on("changed", () => { void refresh(); }));
    cleanup(native.on<Intent>("navigate", request => { incoming.push(request); void refresh(); }));
    cleanup(native.on<string>("message", toast));
    cleanup(native.on("restored", () => {
      undo.set(null);
      restorePending = true;
      void refresh();
    }));
  }
  effect(() => {
    if (lifecycle() !== "active") return;
    if (!initial) void Promise.resolve().then(refresh);
    initial = false;
    const clock = setInterval(tick, 30000);
    return () => clearInterval(clock);
  });
  cleanup(() => { alive = false; clearTimeout(timer); });
  void Promise.resolve().then(() => {
    if (!alive) return;
    const pref = theme();
    setColorScheme(pref === "dynamic" ? "system" : pref);
    if (!busy()) void refresh();
  });
  return { platform, native, storage, nav, sheet, tab, now, anchor, analysisDate, mode, metric, theme, book, cat, setting,
    rows, month, monthRows, summary, filter, filtering, plans, total, planTab, analysis, ready, busy, error, notice, undo, prompt,
    toast, confirm, cancelPrompt, acceptPrompt, run, refresh, write, undoLast, go, page, top, back,
    watchDraft, dirty, requestBack, selectMonth, detail };
}
export type LedgerState = ReturnType<typeof createLedger>;
