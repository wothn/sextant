import { expect, open, test, type App } from "nsh/test";
import { blankBook, type Book, type Entry } from "./src/model";

const now = Date.now();
const lunch: Entry = { id: "lunch", type: "expense", amountCents: 1680, description: "午餐", categoryId: null,
  paymentMethodId: null, transactionDate: now, createdAt: now, updatedAt: now, entryOrigin: "manual",
  automationKind: null, merchantName: null, isUserEdited: false };
const preview = { exportedAt: now, categoryCount: 2, paymentMethodCount: 1, recurringExpenseCount: 1,
  transactionCount: 1, budgetCount: 2 };

type Request = { op: string; [key: string]: unknown };
function request(data: unknown) { return JSON.parse(data as string) as Request; }
function sent(app: App, op: string) {
  return app.host.calls().map(call => request(call.data)).filter(msg => msg.op === op);
}

// Run the production Android entry in NSH. Only Room and the OS service endpoints
// are substituted here. None of these tests need a phone, network or API key.
async function android(options: { book?: Book; time?: number; system?: (req: Request) => unknown; agent?: (req: Request) => unknown } = {}) {
  const app = await open("./Android.tsx", { clock: options.time ? { time: options.time } : undefined, host: {
    params: { version: "0.0.1-test", theme: "system" },
    handlers: {
      ledger: (data: unknown) => {
        if (request(data).op === "read") return JSON.stringify(options.book ?? blankBook());
        throw new Error("本次操作不应修改账本");
      },
      system: (data: unknown) => options.system?.(request(data)) ?? null,
      agent: (data: unknown) => options.agent?.(request(data)) ?? null,
    },
  } });
  await app.waitFor("记一笔");
  return app;
}

test("概览突出今日支出，月度汇总和预算不跟着变，历史月份保留月支出", async () => {
  const date = new Date(now), yyyy = date.getFullYear(), mm = date.getMonth();
  const month = new Date(yyyy, mm, 1).getTime();
  const book = blankBook();
  book.categories.push({ id: "free", name: "不计支出", color: 0, type: "expense", includeInSpending: false,
    isActive: true, isBuiltIn: false, createdAt: now, parentCategoryId: null });
  book.transactions = [lunch, { ...lunch, id: "other", amountCents: 2300,
    transactionDate: new Date(yyyy, mm, date.getDate() === 1 ? 2 : 1).getTime() },
    { ...lunch, id: "previous", amountCents: 1020, transactionDate: month - 1 },
    { ...lunch, id: "ignore", categoryId: "free" }, { ...lunch, id: "transfer", type: "transfer" },
    { ...lunch, id: "salary", type: "income", amountCents: 4000 }];
  book.budgetRules.push({ categoryId: "", startMonth: month, amountCents: 5000, onlyThisMonth: true });
  const app = await android({ book });
  await app.waitFor("今日支出");
  expect(app.texts()).toContain("预算剩余 ¥10.20");
  expect(app.texts()).toContain("¥39.80");
  expect(app.texts()).toContain("¥0.20");
  expect(app.texts()).toContain("¥16.80");
  expect(app.texts()).toContain("本月支出");
  expect(app.texts().indexOf("¥16.80") < app.texts().indexOf("本月支出")).toBe(true);
  expect(app.shows("刷新")).toBe(false);
  expect(app.texts().includes("一")).toBe(false);
  await app.press("上个月");
  await app.waitFor("当月支出");
  expect(app.texts()).toContain("¥10.20");
  expect(app.texts().includes("今日支出")).toBe(false);
  await app.press("回到本月");
  await app.waitFor("今日支出");
  await app.press("收支日历");
  await app.waitFor("收支日历");
  await app.back();
  await app.waitFor("收支明细");
});

test("概览下拉刷新和宿主自动通知都能重新计算今日金额", async () => {
  const book = blankBook();
  const app = await android({ book });
  await app.waitFor("今日支出");
  const reads = sent(app, "read").length;
  book.transactions.push(lunch);
  await app.drag("tab-body", { y: 156 });
  await app.waitFor("午餐");
  expect(sent(app, "read").length > reads).toBe(true);
  book.transactions.push({ ...lunch, id: "cafe", amountCents: 500, description: "咖啡" });
  await app.host.send("changed");
  await app.waitFor("¥21.80");
});

test("跨日后回到前台只更新今日数字，月末跨月后月度统计同步更新", async () => {
  const time = new Date(2026, 11, 30, 18).getTime();
  const app = await android({ time, book: { ...blankBook(), transactions: [{ ...lunch, transactionDate: time }] } });
  await app.waitFor("¥16.80");
  await app.setLifecycle("background");
  app.clock!.setSystemTime(new Date(2026, 11, 31, 23, 59, 49));
  await app.setLifecycle("active");
  await app.waitFor("¥0.00");
  await app.waitUntil(() => app.texts().indexOf("¥0.00") < app.texts().indexOf("本月支出"));
  expect(app.texts()).toContain("¥16.80");
  await app.clock!.fastForward(31_000);
  await app.waitFor("2027 年 1 月");
  expect(app.texts().includes("¥16.80")).toBe(false);
});

test("按住横拖只预览目标，松手切页，越过边界或反向仍能定位", async () => {
  const app = await android();
  await app.setViewport(390, 844);
  await app.waitFor("收支明细");
  const idle = app.viewStyle("dock-glass")?.backgroundColor;
  await app.dragAndHold("tab-home", "tab-plans", { hold: 550 });
  expect(app.shows("收支明细")).toBe(true);
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  expect(app.accessibility("tab-plans")?.pressed).toBe("true");
  expect(app.viewStyle("dock-glass")?.backgroundColor === idle).toBe(false);
  await app.drop();
  await app.waitFor("周期支出");
  expect(app.accessibility("tab-plans")?.selected).toBe(true);
  expect(app.viewStyle("dock-glass")?.backgroundColor).toBe(idle);
  await app.drag("tab-plans", { x: 240 });
  await app.waitFor("备份与恢复");
  await app.drag("tab-settings", "tab-analytics", { hold: 10 });
  await app.waitFor("查看流水");
  await app.press("概览");
  await app.waitFor("今日支出");
});

test("按住玻璃选中项时系统取消手势，滑块回到当前页面", async () => {
  const app = await android();
  const idle = app.viewStyle("dock-glass")?.backgroundColor;
  await app.touch([{ id: 1, actions: [{ type: "down", target: "tab-home" }, { type: "pause", duration: 220 }] }]);
  await app.waitUntil(() => app.accessibility("tab-home")?.pressed === "true");
  expect(app.viewStyle("dock-glass")?.backgroundColor === idle).toBe(false);
  await app.touch([{ id: 1, actions: [{ type: "cancel" }] }]);
  expect(app.viewStyle("dock-glass")?.backgroundColor).toBe(idle);
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  await app.press("分析");
  await app.waitFor("查看流水");
});

test("滑离导航取消选中，窄屏和横屏使用实际标签间距", async () => {
  const app = await android();
  await app.setViewport(320, 625);
  await app.drag("tab-home", { x: 124, y: -96 });
  expect(app.shows("收支明细")).toBe(true);
  await app.drag("tab-home", "tab-settings");
  await app.waitFor("备份与恢复");
  await app.setViewport(914, 411);
  await app.drag("tab-settings", "tab-analytics");
  await app.waitFor("查看流水");
  await app.drag("tab-analytics", "tab-home");
  await app.waitFor("今日支出");
  await app.press("记一笔");
  await app.waitFor("保存");
});

test("手势中途回到后台或旋转屏幕，玻璃预览复位且不误切页", async () => {
  const app = await android();
  await app.setViewport(390, 844);
  await app.dragAndHold("tab-home", "tab-settings");
  expect(app.accessibility("tab-settings")?.pressed).toBe("true");
  await app.setLifecycle("background");
  await app.setLifecycle("active");
  await app.drop();
  await app.waitFor("收支明细");
  expect(app.accessibility("tab-settings")?.pressed).toBe("false");
  await app.dragAndHold("tab-home", "tab-plans");
  await app.setViewport(914, 411);
  await app.drop();
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  await app.drag("tab-home", "tab-plans");
  await app.waitFor("周期支出");
});

test("Android 备份先预览，取消保留账本，确认成功后重新载入", async () => {
  const book = blankBook();
  const app = await android({ book });
  await app.press("设置");
  await app.press("备份与恢复");
  await app.press("选择备份文件");
  expect(sent(app, "import").length).toBe(1);
  await app.host.send("backupPreview", preview);
  await app.waitFor("用备份替换当前账本？");
  await app.back();
  expect(sent(app, "dismissBackup").length).toBe(1);
  expect(sent(app, "restoreBackup").length).toBe(0);
  await app.press("选择备份文件");
  await app.host.send("backupPreview", preview);
  await app.press("覆盖并恢复");
  expect(sent(app, "restoreBackup").length).toBe(1);
  book.transactions.push(lunch);
  await app.host.send("restored");
  await app.waitFor("午餐");
  expect(app.texts()).toContain("¥16.80");
});

test("从独立版迁入只在主动点按后预览，取消不会写入账本", async () => {
  const app = await android();
  await app.press("设置");
  await app.press("备份与恢复");
  await app.waitFor("预览剪贴板备份");
  expect(sent(app, "previewClipboardBackup").length).toBe(0);
  await app.press("预览剪贴板备份");
  expect(sent(app, "previewClipboardBackup").length).toBe(1);
  expect(sent(app, "restoreBackup").length).toBe(0);
  await app.host.send("backupPreview", preview);
  await app.waitFor("用备份替换当前账本？");
  await app.back();
  expect(sent(app, "dismissBackup").length).toBe(1);
  expect(sent(app, "restoreBackup").length).toBe(0);
});

test("小组件和通知能直达对应页面，跳转不会静默丢掉编辑", async () => {
  const app = await android({ book: { ...blankBook(), transactions: [lunch] } });
  const navigate = (destination: string, id?: string) => app.host.send("navigate", { destination, id });
  await navigate("transaction", lunch.id);
  await app.waitFor("编辑流水");
  expect(app.value("amount")).toBe("16.80");
  await app.type("note", "加菜");
  await navigate("budget");
  await app.waitFor("放弃修改并跳转？");
  await app.back();
  expect(app.value("note")?.includes("加菜")).toBe(true);
  await navigate("budget");
  await app.press("放弃并前往");
  await app.waitFor("设置预算");
  await navigate("recurring");
  await app.waitFor("新增周期支出");
  await navigate("income");
  await app.waitFor("收入构成");
  await navigate("expense");
  await app.waitFor("支出构成");
  await navigate("entry");
  expect(app.value("amount")).toBe("");
  await app.back();
  await navigate("home");
  await app.waitFor("午餐");
});

test("宽屏侧栏可以切页，旋转和明暗切换都保留记账草稿", async () => {
  const app = await android();
  await app.setViewport(914, 411);
  await app.press("计划");
  await app.waitFor("设置预算");
  await app.press("周期支出");
  await app.waitFor("新增周期支出");
  await app.press("记一笔");
  await app.type("amount", "6.80");
  await app.setColorScheme("dark");
  await app.setViewport(360, 740);
  expect(app.value("amount")).toBe("6.80");
  await app.back();
  await app.waitFor("放弃这笔记录？");
  await app.setViewport(850, 370);
  await app.press("放弃");
  await app.waitFor("新增周期支出");
  await app.press("设置");
  await app.waitFor("备份与恢复");
  await app.setViewport(320, 625);
  await app.press("概览");
  await app.waitFor("收支明细");
});

test("自动记账从宿主读取授权状态，保存支付内容之前需要确认", async () => {
  const settings: Record<string, boolean> = { diagnosticsEnabled: true, wechatEnabled: true };
  const app = await android({ system: msg => {
    if (msg.op === "setAutomation") settings[String(msg.key)] = !!msg.value;
    if (msg.op === "automation") return { settings, connected: true, authorized: true, results: true, count: 0,
      events: [{ id: "event", time: now, source: "微信", channel: "通知", status: "Failed", reason: "amount_missing" }],
      diagnostics: [] };
  } });
  await app.press("设置");
  await app.press("自动记账");
  await app.waitFor("监听中");
  await app.press("微信");
  expect(sent(app, "setAutomation")).toEqual([{ op: "setAutomation", key: "wechatEnabled", value: false }]);
  await app.scroll("page-body", 700);
  await app.press("重试");
  expect(sent(app, "retryEvent")[0]?.id).toBe("event");
  await app.press("记录支付内容");
  await app.waitFor("记录支付内容？");
  await app.back();
  expect(sent(app, "setAutomation").length).toBe(1);
  await app.press("记录支付内容");
  await app.press("开始记录");
  expect(sent(app, "setAutomation").at(-1)).toEqual({ op: "setAutomation", key: "diagnosticContentEnabled", value: true });
});

test("助手只能在点按后批准当前请求，查看对话不会自动授权", async () => {
  const state = { id: "first", running: true, ready: true, total: 1, steps: [], drafts: [], documents: [], images: [],
    messages: [{ id: "m", role: "assistant", text: "正在核对账目", images: [], documents: [], parts: [], drafts: [],
      sources: [], details: [], reports: [] }], stream: "", suggestions: [], input: "",
    approval: { id: "approve-once", title: "读取远程清单", text: "仅本次读取" } };
  const app = await android({ agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, model: "local-test", servers: [], skills: [] };
    if (msg.op === "history") return [{ id: "first", title: "上月账本", time: now, preview: "记录" }];
  } });
  await app.press("六分仪助手");
  await app.waitFor("仅允许这次");
  await app.press("复制");
  expect(sent(app, "copyText")).toEqual([{ op: "copyText", text: "正在核对账目" }]);
  await app.press("历史对话");
  await app.waitFor("上月账本");
  await app.back();
  expect(sent(app, "approve").length).toBe(0);
  await app.press("仅允许这次");
  expect(sent(app, "approve")).toEqual([{ op: "approve", id: state.approval.id, approve: true }]);
  expect(sent(app, "send").length).toBe(0);
});

test("新版提示只出现一次，查看说明不触发下载或安装", async () => {
  const update = { version: "1.0.1", notes: "更清晰的预算明细", supported: true, show: true, progress: 0 };
  const app = await android({ system: msg => msg.op === "version" ? update : null });
  await app.host.send("update", update);
  await app.waitFor("查看更新");
  await app.press("查看更新");
  await app.waitFor("下载更新");
  expect(sent(app, "dismissUpdate").length).toBe(1);
  expect(sent(app, "download").length + sent(app, "install").length).toBe(0);
  await app.back();
  await app.host.send("update", update);
  expect(app.texts().includes("查看更新")).toBe(false);
});
