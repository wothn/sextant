import { expect, open, test, type App, type SafeArea } from "nsh/test";
import { blankBook, type Book, type Entry } from "./src/model";
import { clockText } from "./src/dates";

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
async function android(options: { book?: Book; read?: () => Book; time?: number; reducedMotion?: boolean; write?: (req: Request) => unknown;
  system?: (req: Request) => unknown; agent?: (req: Request) => unknown; fontScale?: number; safeArea?: SafeArea } = {}) {
  const app = await open("./Android.tsx", { reducedMotion: options.reducedMotion, fontScale: options.fontScale, safeArea: options.safeArea,
    clock: options.time ? { time: options.time } : undefined, host: {
    params: { version: "0.0.1-test", theme: "system" },
    handlers: {
      ledger: (data: unknown) => {
        if (request(data).op === "read") return JSON.stringify(options.read?.() ?? options.book ?? blankBook());
        if (options.write) return options.write(request(data));
        throw new Error("本次操作不应修改账本");
      },
      system: (data: unknown) => options.system?.(request(data)) ?? null,
      agent: (data: unknown) => options.agent?.(request(data)) ?? null,
    },
  } });
  await app.waitUntil(() => app.shows("记一笔") || app.shows("账本未打开"));
  return app;
}

test("首次读失败不展示空账本，后续刷新失败保留已有数据，重试后清除错误", async () => {
  let fail = true;
  const book = blankBook();
  book.transactions = [lunch];
  const app = await android({ read: () => {
    if (fail) throw new Error("暂时无法读取");
    return book;
  } });
  await app.waitFor("账本未打开");
  expect(app.shows("还没有记录")).toBe(false);
  expect(app.shows("记一笔")).toBe(false);
  fail = false;
  await app.press("重试");
  await app.waitFor("午餐");
  fail = true;
  await app.host.send("changed");
  await app.waitFor("暂时无法读取");
  expect(app.shows("午餐")).toBe(true);
  book.transactions = [];
  fail = false;
  await app.press("重试");
  await app.waitFor("还没有记录");
  expect(app.shows("暂时无法读取")).toBe(false);
  expect(app.shows("午餐")).toBe(false);
});

test("保存成功后读取失败只重读账本，不重复写入", async () => {
  let fail = false;
  const book = blankBook();
  const app = await android({ read: () => {
    if (fail) throw new Error("暂时无法读取");
    return book;
  }, write: req => {
    book.transactions = [req.entry as Entry];
    fail = true;
    return null;
  } });
  await app.press("记一笔");
  await app.press("key-9");
  await app.press("key-save");
  await app.waitFor("更改已保存，刷新失败，请重新加载账本");
  expect(sent(app, "add").length).toBe(1);
  fail = false;
  await app.press("重试");
  await app.waitFor("¥9.00");
  expect(sent(app, "add").length).toBe(1);
});

test("明细分类和自动录入标签不被金额挤掉，大类、时间、来源和备注共用整行", async () => {
  const book = blankBook();
  const meal = { id: "meal", name: "餐饮", type: "expense" as const, parentCategoryId: null,
    includeInSpending: true, isActive: true, isBuiltIn: true, color: 0, createdAt: now };
  book.categories.push(meal, { ...meal, id: "coffee", name: "奶茶咖啡", parentCategoryId: meal.id });
  book.categories.push({ ...meal, id: "invest", name: "投资" },
    { ...meal, id: "fund", name: "基金", parentCategoryId: "invest", includeInSpending: false });
  book.paymentMethods.push({ id: "alipay", name: "支付宝", isActive: true, isBuiltIn: true, color: 0, createdAt: now });
  const company = "某某餐饮连锁经营管理有限公司第一分公司";
  book.transactions = [
    { ...lunch, id: "fund", categoryId: "fund", paymentMethodId: "alipay", description: "中证a500",
      amountCents: 200000, entryOrigin: "accessibility" },
    { ...lunch, categoryId: "coffee", description: company, entryOrigin: "notification" },
    { ...lunch, id: "manual", categoryId: "meal", description: "朋友聚餐", amountCents: 3500 },
    { ...lunch, id: "unknown", description: " ", merchantName: "小卖部" },
    { ...lunch, id: "transfer", type: "transfer", description: "转入零钱" },
  ];
  const app = await android({ book });
  await app.setViewport(320, 1000);
  const time = clockText(now);
  const coffee = "餐饮 · " + time + " · " + company;
  await app.waitFor(coffee);
  const layout = (id: string, text: string) => app.layout("id:entry-" + id + " >> " + text)!;
  const note = layout("lunch", coffee), manual = layout("manual", time + " · 朋友聚餐");
  expect(layout("lunch", "奶茶咖啡").y < note.y).toBe(true);
  expect(layout("manual", "餐饮").y < manual.y).toBe(true);
  expect(Math.abs(note.height - manual.height) <= 1).toBe(true);
  expect(layout("unknown", "小卖部").y < layout("unknown", "未分类 · " + time).y).toBe(true);
  expect(layout("transfer", "转账").y < layout("transfer", time + " · 转入零钱").y).toBe(true);
  await app.setViewport(600, 1000);
  const naturalTitle = layout("fund", "基金"), naturalBadge = layout("fund", "自动录入");
  for (const width of [320, 360, 412]) {
    await app.setViewport(width, 1000);
    const title = layout("fund", "基金"), badge = layout("fund", "自动录入");
    const amount = layout("fund", "−2,000.00");
    const subtitle = layout("fund", "投资 · " + time + " · 支付宝 · 中证a500");
    expect(title.width >= naturalTitle.width - 1 && title.x + title.width <= badge.x).toBe(true);
    expect(badge.width >= naturalBadge.width - 1 && badge.x + badge.width < amount.x).toBe(true);
    expect(Math.abs(title.y - badge.y) < 6 && Math.abs(title.y - amount.y) < 6).toBe(true);
    expect(subtitle.y >= amount.y + amount.height && subtitle.x === title.x).toBe(true);
    expect(Math.abs(subtitle.x + subtitle.width - amount.x - amount.width) <= 1).toBe(true);
  }
});

test("分析明细默认按金额排序，同金额按时间倒序，切换时间后不遗漏流水", async () => {
  const book = blankBook();
  const time = new Date(2026, 9, 4, 12).getTime();
  book.transactions = [
    { ...lunch, id: "old", description: "早餐", transactionDate: time - 1000 },
    { ...lunch, id: "large", description: "车票", transactionDate: time - 2000, amountCents: 5000 },
    { ...lunch, transactionDate: time },
  ];
  const app = await android({ book, time });
  await app.press("分析");
  await app.waitFor("查看流水");
  await app.press("查看流水");
  await app.waitFor("3 笔");
  const titles = () => app.texts().filter(t => ["午餐", "早餐", "车票"].includes(t));
  expect(titles()).toEqual(["车票", "午餐", "早餐"]);
  await app.press("时间");
  expect(titles()).toEqual(["午餐", "早餐", "车票"]);
});

test("概览和助手的右侧图标共用玻璃胶囊，两边可单独点按和朗读", async () => {
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "state") return { id: "test", ready: true, total: 0, images: [], documents: [], messages: [],
      drafts: [], suggestions: [], running: false, input: "" };
    if (msg.op === "preferences") return { configured: true, model: "deepseek-flash", models: [], servers: [], skills: [] };
    if (msg.op === "history") return [];
  } });
  await app.setViewport(320, 640);
  checkIconGroup(app, "header-actions", "收支日历", "六分仪助手");
  await app.press("收支日历");
  await app.waitFor("补记一笔");
  expect(app.shows("header-actions")).toBe(false);
  await app.press("返回");
  await app.press("六分仪助手");
  await app.waitFor("历史对话");
  checkIconGroup(app, "header-actions", "历史对话", "助手设置");
  expect(app.count("id:header-actions >> label:返回")).toBe(0);
  await app.waitFor("想聊点什么？");
  const actions = app.layout("header-actions")!, welcome = app.layout("想聊点什么？")!;
  expect(welcome.y >= actions.y + actions.height).toBe(true);
  await app.setKeyboardHeight(280);
  await app.setKeyboardHeight(0);
  expect(app.layout("想聊点什么？")!.y).toBe(welcome.y);
  expect(app.shows("回到底部")).toBe(false);
  await app.scroll("chat", 120);
  expect(app.layout("想聊点什么？")!.y < actions.y + actions.height).toBe(true);
  expect(app.layout("header-actions")).toEqual(actions);
  await app.press("历史对话");
  await app.waitFor("新建对话");
  await app.back();
  await app.setColorScheme("dark");
  await app.setViewport(844, 390);
  checkIconGroup(app, "header-actions", "历史对话", "助手设置");
  await app.press("助手设置");
  await app.waitFor("模型配置");
  await app.back();
  await app.press("返回");
  checkIconGroup(app, "header-actions", "收支日历", "六分仪助手");
});

function checkIconGroup(app: App, id: string, left: string, right: string) {
  expect(app.count("id:" + id + " >> role:button")).toBe(2);
  const group = app.layout(id)!, a = app.layout(left)!, b = app.layout(right)!;
  expect(app.viewStyle(id)?.cornerRadii).toEqual([22, 22, 22, 22]);
  expect(a.x >= group.x && b.x + b.width <= group.x + group.width).toBe(true);
  expect(a.y === b.y && a.x + a.width === b.x).toBe(true);
  for (const label of [left, right]) {
    const button = app.layout("id:" + id + " >> role:button[" + label + "]")!;
    expect(button.width >= 44 && button.height >= 44).toBe(true);
    expect(!!app.viewStyle(label)?.backgroundColor).toBe(false);
  }
}

test("主页面标题随正文滚动，概览仅固定右上角操作，进入日历再返回仍可继续浏览", async () => {
  const book = blankBook();
  book.transactions = Array.from({ length: 18 }, (_, i) => ({ ...lunch, id: "row-" + i }));
  const app = await android({ book, reducedMotion: true, safeArea: { top: 26, bottom: 18 } });
  for (const [w, h] of [[320, 640], [844, 390]]) {
    await app.setViewport(w, h);
    await app.press("tab-home");
    const actions = app.layout("header-actions")!, start = app.layout("tab-body")!;
    const month = app.layout("回到本月")!;
    expect(start.y).toBe(26);
    expect(actions.y >= start.y).toBe(true);
    expect(actions.x).toBe(app.layout("month-actions")!.x);
    expect(app.count("id:tab-body >> id:header-actions")).toBe(0);
    expect(app.layout("tab-title")!.y < actions.y + actions.height).toBe(true);
    expect(month.y >= actions.y + actions.height).toBe(true);
    await app.scroll("tab-body", 52);
    const under = app.layout("回到本月")!;
    expect(under.y < actions.y + actions.height && !under.clipped).toBe(true);
    expect(app.layout("header-actions")).toEqual(actions);
    await app.scroll("tab-body", 380);
    expect(app.layout("header-actions")).toEqual(actions);
    const first = app.layout("entry-row-0")!;
    await app.press("收支日历");
    await app.waitFor("补记一笔");
    expect(app.layout("page-body")!.y <= app.layout("返回")!.y).toBe(true);
    await app.press("返回");
    expect(app.layout("header-actions")).toEqual(actions);
    expect(app.layout("entry-row-0")!.y).toBe(first.y);
    await app.press("tab-settings");
    expect(app.shows("header-actions")).toBe(false);
    const title = app.layout("tab-title")!;
    await app.scroll("tab-body", 24);
    expect(app.layout("tab-title")!.y < title.y).toBe(true);
  }
});

test("窄屏大字时年月保留整行，回到本月提示换行，不挤压右侧按钮", async () => {
  const app = await android({ reducedMotion: true, time: new Date(2027, 0, 2).getTime(), fontScale: 1.3 });
  await app.setViewport(320, 680);
  await app.press("上个月");
  const date = app.layout("text:2026 年 12 月")!, hint = app.layout("text:回到本月")!;
  const arrows = app.layout("month-actions")!, actions = app.layout("header-actions")!;
  expect(hint.y >= date.y + date.height - 1).toBe(true);
  expect(date.x + date.width < arrows.x && arrows.y >= actions.y + actions.height).toBe(true);
  checkIconGroup(app, "month-actions", "上个月", "下个月");
  await app.press("回到本月");
  await app.waitFor("2027 年 1 月");
});

test("窄屏放大字体后首页将月度金额分行展示，预算说明仍在卡片内", async () => {
  const book = blankBook();
  book.transactions = [{ ...lunch, amountCents: 20500 }];
  const app = await android({ book, reducedMotion: true, fontScale: 2 });
  await app.setViewport(320, 800);
  const expense = app.layout("monthly-expense")!, income = app.layout("monthly-income")!, net = app.layout("monthly-net")!;
  expect(income.y >= expense.y + expense.height && net.y >= income.y + income.height).toBe(true);
  const budget = app.layout("label:设置预算")!, hint = app.layout("text:规划这个月的开销")!;
  expect(hint.x + hint.width <= budget.x + budget.width).toBe(true);
  await app.setViewport(844, 390);
  expect(app.layout("monthly-income")!.x > app.layout("monthly-expense")!.x).toBe(true);
});

test("日历在出现重试提示时让出空间，恢复后首行仍能点击", async () => {
  let fail = false;
  const app = await android({ reducedMotion: true, time: new Date(2027, 0, 2).getTime(), read: () => {
    if (fail) throw new Error("无法更新流水");
    return blankBook();
  } });
  await app.press("收支日历");
  const start = app.layout("page-body")!.y;
  const back = app.layout("返回")!;
  expect(start <= back.y).toBe(true);
  checkIconGroup(app, "calendar-actions", "上月", "下月");
  expect(app.layout("calendar-actions")!.x > back.x + back.width).toBe(true);
  fail = true;
  await app.host.send("changed");
  await app.waitFor("无法更新流水");
  const retry = app.layout("重试")!;
  expect(retry.y >= back.y + back.height).toBe(true);
  expect(app.layout("page-body")!.y >= retry.y + retry.height).toBe(true);
  fail = false;
  await app.press("重试");
  await app.waitUntil(() => !app.shows("重试"));
  expect(app.layout("page-body")!.y).toBe(start);
  await app.press("上月");
  await app.waitFor("2026 年 12 月");
  await app.press("返回");
  await app.waitFor("当月支出");
});

test("概览和计划的月份胶囊可双向切月，回到本月入口独立", async () => {
  const app = await android({ reducedMotion: true, time: new Date(2026, 11, 18, 12).getTime() });
  await app.setViewport(320, 640);
  for (const tab of ["概览", "计划"]) {
    await app.press(tab);
    await app.waitFor("2026 年 12 月");
    checkIconGroup(app, "month-actions", "上个月", "下个月");
    await app.press("下个月");
    await app.waitFor("2027 年 1 月");
    await app.press("上个月");
    await app.waitFor("2026 年 12 月");
    await app.press("上个月");
    await app.waitFor("2026 年 11 月");
    const current = app.layout("回到本月")!;
    expect(current.x + current.width <= app.layout("month-actions")!.x).toBe(true);
    await app.press("回到本月");
    await app.waitFor("2026 年 12 月");
  }
});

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

test("概览金额动画期间只读出目标值，连续切月和中途折返后停在最后选中的月份", async () => {
  const time = new Date(2027, 0, 2, 12).getTime();
  const book = blankBook();
  book.transactions = [{ ...lunch, transactionDate: time },
    { ...lunch, id: "dec", transactionDate: new Date(2026, 11, 30).getTime(), amountCents: 287460 },
    { ...lunch, id: "nov", transactionDate: new Date(2026, 10, 30).getTime(), amountCents: 12946628907 }];
  const app = await android({ book, time });
  await app.setViewport(320, 760);
  const clock = app.clock!;
  clock.pause();
  const rolling = () => !!app.layout("overview-roll");
  const amount = () => app.texts("overview-amount");
  expect(rolling()).toBe(false);
  expect(amount()).toEqual(["¥16.80"]);
  await app.press("上个月");
  await clock.runFor(110);
  expect(rolling()).toBe(true);
  expect(amount()).toEqual(["¥2874.60"]);
  await app.press("下个月");
  await clock.runFor(60);
  expect(amount()).toEqual(["¥16.80"]);
  await app.press("上个月");
  await clock.runFor(50);
  await app.press("上个月");
  await clock.runFor(200);
  expect(rolling()).toBe(true);
  expect(amount()).toEqual(["¥129466289.07"]);
  await clock.runFor(320);
  expect(rolling()).toBe(false);
  expect(amount()).toEqual(["¥129466289.07"]);
  await app.press("回到本月");
  await clock.runFor(510);
  expect(rolling()).toBe(false);
  expect(amount()).toEqual(["¥16.80"]);
});

test("概览金额相同或系统减少动态效果时不滚动", async () => {
  const time = new Date(2027, 0, 2, 12).getTime();
  const book = blankBook();
  book.transactions = [{ ...lunch, transactionDate: time },
    { ...lunch, id: "dec", transactionDate: new Date(2026, 11, 30).getTime() }];
  for (const reducedMotion of [false, true]) {
    const app = await android({ book, time, reducedMotion });
    app.clock!.pause();
    await app.press("上个月");
    expect(app.texts("overview-amount")).toEqual(["¥16.80"]);
    expect(!!app.layout("overview-roll")).toBe(false);
    await app.press("上个月");
    expect(app.texts("overview-amount")).toEqual(["¥0.00"]);
    expect(!!app.layout("overview-roll")).toBe(!reducedMotion);
  }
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

test("首页明细按时间跨年连续展示，搜索默认查全部时间，筛选结果只标笔数", async () => {
  const time = new Date(2027, 0, 1).getTime();
  const book = blankBook();
  book.transactions = [
    { ...lunch, id: "last", description: "上月午餐", transactionDate: time - 1, amountCents: 1234567890 },
    { ...lunch, id: "older", description: "年终奖", type: "income", transactionDate: new Date(2026, 10, 30).getTime() },
    { ...lunch, transactionDate: time },
  ];
  const app = await android({ book, time, reducedMotion: true });
  await app.setViewport(320, 1000);
  const titles = () => app.texts().filter(t => ["午餐", "上月午餐", "年终奖"].includes(t));
  expect(titles()).toEqual(["午餐", "上月午餐", "年终奖"]);
  expect(app.texts()).toContain("昨天  周四");
  expect(app.texts()).toContain("2026年11月30日  周一");
  expect(app.texts("monthly-expense")).toEqual(["¥16.80"]);
  expect(app.texts("monthly-income")).toEqual(["¥0.00"]);
  await app.press("筛选");
  await app.waitFor("全部时间");
  await app.type("query", "午餐");
  await app.press("应用筛选");
  await app.waitFor("筛选结果");
  expect(titles()).toEqual(["午餐", "上月午餐"]);
  expect(app.texts()).toContain("2 笔");
  expect(app.texts().some(t => t.includes("笔 · 支"))).toBe(false);
  expect(app.texts("monthly-expense")).toEqual(["¥16.80"]);
  await app.press("清除");
  await app.waitFor("收支明细");
  expect(titles()).toEqual(["午餐", "上月午餐", "年终奖"]);
});

test("筛选可限定面板月份或自选日期，清除后恢复全部流水", async () => {
  const time = new Date(2027, 0, 1).getTime();
  const book = blankBook();
  book.transactions = [{ ...lunch, transactionDate: time }, { ...lunch, id: "last", transactionDate: time - 1 }];
  const app = await android({ book, time, reducedMotion: true });
  await app.press("上个月");
  await app.press("筛选");
  await app.press("全部时间");
  await app.waitFor("2026 年 12 月");
  await app.press("应用筛选");
  await app.waitFor("筛选结果");
  expect(app.shows("entry-last")).toBe(true);
  expect(app.shows("entry-lunch")).toBe(false);
  await app.press("筛选");
  await app.press("2026 年 12 月");
  await app.type("id:开始日期", "2027-01-01");
  await app.press("应用筛选");
  expect(app.shows("entry-lunch")).toBe(true);
  expect(app.shows("entry-last")).toBe(false);
  await app.press("筛选");
  await app.press("清除筛选");
  await app.waitFor("收支明细");
  expect(app.shows("entry-lunch") && app.shows("entry-last")).toBe(true);
});

test("跨月明细按批展示，分页处的日小计包含当天尚未展开的流水", async () => {
  const time = new Date(2027, 0, 1).getTime();
  const book = blankBook();
  book.transactions = Array.from({ length: 42 }, (_, i) => ({ ...lunch, id: "row" + i,
    transactionDate: i === 41 ? new Date(2026, 11, 30).getTime() : time - i, amountCents: 100 }));
  const app = await android({ book, time, reducedMotion: true });
  expect(app.texts()).toContain("支 ¥40.00");
  expect(app.shows("entry-row39")).toBe(true);
  expect(app.shows("entry-row40")).toBe(false);
  await app.press("再看 2 笔");
  expect(app.shows("entry-row40") && app.shows("entry-row41")).toBe(true);
  expect(app.texts()).toContain("支 ¥40.00");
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
  expect(app.shows("entry-lunch")).toBe(true);
});

test("点按时玻璃只浮起一次，快速反向继续滑动，横竖屏切换时立即归位", async () => {
  const app = await android({ time: now });
  await app.setViewport(411, 914);
  const clock = app.clock!;
  clock.pause();
  const phase = () => ["rest", "tap", "drag"].filter(mode => app.layout("dock-" + mode));
  expect(phase()).toEqual(["rest"]);
  // Keep the resting tint and the moving lens on a single surface.
  expect(!!app.layout("dock-indicator")).toBe(false);
  expect(app.layout("dock")?.height).toBe(70);
  await app.press("设置");
  expect(app.accessibility("tab-settings")?.selected).toBe(true);
  expect(!!app.layout("dock-indicator")).toBe(false);
  for (let i = 0; i < 5; i++) {
    await clock.runFor(34);
    expect(phase()).toEqual(["tap"]);
    expect(!!app.layout("dock-indicator")).toBe(false);
    expect(app.accessibility("tab-settings")?.pressed).toBe("false");
  }
  await app.press("概览");
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  for (let i = 0; i < 10; i++) {
    await clock.runFor(38);
    expect(phase()).toEqual(["tap"]);
  }
  await clock.runFor(100);
  expect(phase()).toEqual(["rest"]);
  await app.press("分析");
  await clock.runFor(135);
  expect(phase()).toEqual(["tap"]);
  await clock.runFor(230);
  expect(phase()).toEqual(["rest"]);
  await app.press("设置");
  await clock.runFor(120);
  await app.setViewport(914, 411);
  expect(phase()).toEqual(["rest"]);
  expect(!!app.layout("dock-indicator")).toBe(false);
  expect(app.layout("dock")?.width).toBe(70);
  expect(app.accessibility("tab-settings")?.selected).toBe(true);
  await app.press("概览");
  await clock.runFor(160);
  expect(phase()).toEqual(["tap"]);
  await app.setLifecycle("background");
  await app.setLifecycle("active");
  expect(phase()).toEqual(["rest"]);
  expect(!!app.layout("dock-indicator")).toBe(false);
  expect(app.accessibility("tab-home")?.selected).toBe(true);
});

test("按住横拖只预览目标，松手切页，越过边界或反向仍能定位", async () => {
  const app = await android();
  await app.setViewport(390, 844);
  await app.waitFor("收支明细");
  expect(!!app.layout("dock-rest")).toBe(true);
  await app.dragAndHold("tab-home", "tab-plans", { hold: 550 });
  expect(app.shows("收支明细")).toBe(true);
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  expect(app.accessibility("tab-plans")?.pressed).toBe("true");
  expect(!!app.layout("dock-drag")).toBe(true);
  await app.drop();
  await app.waitFor("周期支出");
  expect(app.accessibility("tab-plans")?.selected).toBe(true);
  await app.waitUntil(() => !!app.layout("dock-rest"));
  await app.drag("tab-plans", { x: 240 });
  await app.waitFor("备份与恢复");
  await app.drag("tab-settings", "tab-analytics", { hold: 10 });
  await app.waitFor("查看流水");
  await app.press("概览");
  await app.waitFor("今日支出");
});

test("从两侧拖到加号附近，松手选中预览的相邻页，只有点按才记账", async () => {
  const app = await android();
  await app.setViewport(390, 844);
  await app.waitFor("点中间的「＋」记下第一笔");
  await app.dragAndHold("tab-home", "记一笔");
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  expect(app.accessibility("tab-analytics")?.pressed).toBe("true");
  expect(app.shows("保存")).toBe(false);
  await app.drop();
  expect(app.accessibility("tab-analytics")?.selected).toBe(true);
  await app.drag("tab-analytics", "tab-plans");
  await app.waitFor("周期支出");
  await app.drag("tab-plans", "记一笔");
  expect(app.accessibility("tab-plans")?.selected).toBe(true);
  expect(app.shows("保存")).toBe(false);
  await app.press("记一笔");
  await app.waitFor("保存");
});

test("拖过加号中心就预览另一侧，快速松手和横屏侧栏使用同一落点", async () => {
  const app = await android();
  for (const [w, h] of [[411, 914], [914, 411]]) {
    await app.setViewport(w, h);
    const delta = (distance: number) => w > h ? { y: distance } : { x: distance };
    const step = w > h ? app.layout("记一笔")!.height : app.layout("记一笔")!.width;
    await app.press("分析");
    await app.dragAndHold("tab-analytics", delta(step + 12), { hold: 0 });
    expect(app.accessibility("tab-analytics")?.selected).toBe(true);
    expect(app.accessibility("tab-plans")?.pressed).toBe("true");
    expect(app.accessibility("tab-settings")?.pressed).toBe("false");
    await app.drop();
    expect(app.accessibility("tab-plans")?.selected).toBe(true);
    await app.drag("tab-plans", delta(-step - 12), { hold: 0 });
    expect(app.accessibility("tab-analytics")?.selected).toBe(true);
    await app.drag("tab-settings", delta(-2 * step - 12));
    expect(app.accessibility("tab-analytics")?.selected).toBe(true);
    expect(app.shows("保存")).toBe(false);
  }
});

test("减少动态效果时保持五个独立的触控区域，支持横竖屏拖动", async () => {
  const app = await android({ reducedMotion: true });
  for (const [w, h] of [[320, 640], [914, 411]]) {
    await app.setViewport(w, h);
    const slots = ["tab-home", "tab-analytics", "记一笔", "tab-plans", "tab-settings"].map(id => app.layout(id)!);
    for (let i = 0; i < slots.length; i++) {
      const box = slots[i], prior = slots[i - 1];
      expect(Math.min(box.height, box.width) >= 48).toBe(true);
      expect(box.clipped || box.hidden).toBe(false);
      if (prior) expect(w > h ? prior.y + prior.height <= box.y + 1 : prior.x + prior.width <= box.x + 1).toBe(true);
    }
    const middle = slots[2];
    const bar = app.layout("dock")!;
    expect(Math.abs(middle.x + middle.width / 2 - bar.x - bar.width / 2) < 1).toBe(true);
    expect(Math.abs(middle.y + middle.height / 2 - bar.y - bar.height / 2) < 1).toBe(true);
    await app.press("设置");
    expect(!!app.layout("dock-rest")).toBe(true);
    expect(!!app.layout("dock-glass")).toBe(true);
    await app.press("概览");
    const idle = app.viewStyle("dock-glass")!.backgroundColor;
    await app.dragAndHold("tab-home", "tab-analytics");
    expect(app.viewStyle("dock-glass")!.backgroundColor === idle).toBe(false);
    await app.drop();
    expect(app.viewStyle("dock-glass")!.backgroundColor).toBe(idle);
    await app.press("概览");
    await app.drag("tab-home", "tab-settings");
    await app.waitFor("备份与恢复");
    await app.drag("tab-settings", "tab-home");
    await app.waitFor("今日支出");
  }
});

test("按下已选页签立即浮起，被系统取消后回到当前页面", async () => {
  const app = await android({ time: now });
  app.clock!.pause();
  expect(!!app.layout("dock-rest")).toBe(true);
  await app.touch([{ id: 1, actions: [{ type: "down", target: "tab-home" }] }]);
  expect(app.accessibility("tab-home")?.pressed).toBe("true");
  await app.clock!.runFor(220);
  expect(!!app.layout("dock-drag")).toBe(true);
  await app.touch([{ id: 1, actions: [{ type: "cancel" }] }]);
  await app.clock!.runFor(700);
  expect(!!app.layout("dock-rest")).toBe(true);
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  await app.press("分析");
  expect(app.shows("查看流水")).toBe(true);
});

test("按住其他页签时只预览，系统取消后不残留高亮", async () => {
  const app = await android({ time: now });
  const clock = app.clock!;
  clock.pause();
  await app.touch([{ id: 1, actions: [{ type: "down", target: "tab-settings" }] }]);
  expect(!!app.layout("dock-rest")).toBe(true);
  await clock.runFor(220);
  expect(app.accessibility("tab-settings")?.pressed).toBe("true");
  expect(app.accessibility("tab-home")?.selected).toBe(true);
  await app.touch([{ id: 1, actions: [{ type: "cancel" }] }]);
  await clock.runFor(900);
  expect(!!app.layout("dock-rest")).toBe(true);
  expect(app.accessibility("tab-settings")?.pressed).toBe("false");
  expect(app.shows("今日支出")).toBe(true);
});

test("滑离导航取消选中，窄屏和横屏使用实际标签间距", async () => {
  const app = await android();
  await app.setViewport(320, 625);
  await app.drag("tab-home", { x: 124, y: -96 });
  expect(app.shows("收支明细")).toBe(true);
  await app.drag("tab-home", "tab-settings");
  await app.waitFor("备份与恢复");
  const narrow = app.layout("dock-rest")!;
  await app.setViewport(390, 844);
  expect(app.layout("dock-rest")!.width).toBe(narrow.width + 70);
  expect(app.accessibility("tab-settings")?.selected).toBe(true);
  await app.dragAndHold("tab-settings", "tab-plans");
  await app.setViewport(320, 625);
  await app.drop();
  expect(app.layout("dock-rest")!.width).toBe(narrow.width);
  expect(app.accessibility("tab-settings")?.selected).toBe(true);
  expect(app.accessibility("tab-plans")?.pressed).toBe("false");
  await app.setViewport(914, 411);
  await app.drag("tab-settings", "tab-analytics");
  await app.waitFor("查看流水");
  await app.drag("tab-analytics", "tab-home");
  await app.waitFor("今日支出");
  await app.press("记一笔");
  await app.waitFor("保存");
});

test("斜向拖动只牵动玻璃，标签位置不变，偏离太远时横竖屏都能取消", async () => {
  const app = await android();
  for (const [w, h] of [[411, 914], [914, 411]]) {
    await app.setViewport(w, h);
    const home = app.layout("tab-home")!, target = app.layout("tab-analytics")!;
    const along = { x: target.x - home.x, y: target.y - home.y };
    const diagonal = (d: number) => w > h ? { ...along, x: d } : { ...along, y: -d };
    await app.dragAndHold("tab-home", diagonal(36));
    expect(app.layout("tab-analytics")?.x).toBe(target.x);
    expect(app.layout("tab-analytics")?.y).toBe(target.y);
    expect(app.accessibility("tab-analytics")?.pressed).toBe("true");
    expect(app.accessibility("tab-home")?.selected).toBe(true);
    await app.drop();
    await app.waitFor("查看流水");
    await app.press("概览");
    await app.dragAndHold("tab-home", diagonal(80));
    expect(app.accessibility("tab-analytics")?.pressed).toBe("false");
    expect(app.accessibility("tab-home")?.selected).toBe(true);
    await app.drop();
    expect(app.accessibility("tab-home")?.selected).toBe(true);
    expect(app.accessibility("tab-analytics")?.pressed).toBe("false");
  }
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
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.shows("放弃这笔记录？")).toBe(false);
  await app.setViewport(850, 370);
  await app.waitFor("新增周期支出");
  await app.press("设置");
  await app.waitFor("备份与恢复");
  await app.setViewport(320, 625);
  await app.press("概览");
  await app.waitFor("收支明细");
});

test("新增面板下滑或返回直接丢弃，编辑已有流水仍需确认", async () => {
  const app = await android({ book: { ...blankBook(), transactions: [lunch] } });
  await app.press("记一笔");
  await app.press("key-5");
  await app.type("note", "临时");
  await app.drag("entry-grip", { y: 320 });
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.shows("放弃这笔记录？")).toBe(false);
  await app.press("记一笔");
  expect(app.value("amount")).toBe("");
  expect(app.value("note")).toBe("");
  await app.press("key-6");
  await app.host.send("navigate", { destination: "transaction", id: lunch.id });
  await app.waitFor("编辑流水");
  expect(app.value("amount")).toBe("16.80");
  expect(!!app.layout("entry-keypad")).toBe(false);
  await app.type("note", "加菜");
  await app.back();
  await app.waitFor("放弃这笔记录？");
  await app.back();
  expect(app.value("note")?.includes("加菜")).toBe(true);
  expect(sent(app, "add").length + sent(app, "edit").length).toBe(0);
});

test("面板收起动画期间从小组件再次记账，金额和备注均清空", async () => {
  const app = await android({ time: now });
  const clock = app.clock!;
  clock.pause();
  await app.press("记一笔");
  await clock.runFor(500);
  await app.press("key-1");
  await app.type("note", "不要保存");
  await app.back();
  await clock.runFor(100);
  await app.host.send("navigate", { destination: "entry" });
  await clock.runFor(500);
  expect(app.value("amount")).toBe("");
  expect(app.value("note")).toBe("");
  expect(sent(app, "add").length).toBe(0);
});

test("窄屏和横屏保留大按键，输入法接替数字键盘，收起后保留金额和备注", async () => {
  const app = await android({ reducedMotion: true });
  await app.press("记一笔");
  await app.press("key-7");
  for (const [w, h, ime] of [[320, 625, 280], [390, 844, 330], [914, 411, 200]]) {
    await app.setViewport(w, h);
    const panel = app.layout("entry-sheet")!;
    expect(panel.y > 0 && panel.y + panel.height <= h).toBe(true);
    for (const id of ["key-1", "key-0", "key-save", "key-delete", "key-clear"]) {
      const key = app.layout(id)!;
      expect(!key.clipped && !key.hidden && Math.min(key.width, key.height) >= 48).toBe(true);
      expect(key.y + key.height <= h && key.x + key.width <= w).toBe(true);
    }
    await app.setKeyboardHeight(ime);
    expect(!!app.layout("entry-keypad")).toBe(false);
    const field = app.layout("note")!, button = app.layout("收起键盘")!;
    expect(!field.clipped && field.y + field.height <= button.y).toBe(true);
    expect(button.y + button.height < h - ime).toBe(true);
    await app.setKeyboardHeight(0);
    expect(app.value("amount")).toBe("7");
  }
  await app.type("note", "宽屏输入");
  await app.setViewport(360, 740);
  expect(app.value("note")).toBe("宽屏输入");
});

test("面板键盘只录入两位小数，改日期时间、分类和支付来源后仅保存一笔", async () => {
  const book = blankBook();
  book.categories = ["餐饮", "交通", "购物", "住房", "咖啡"].map((name, id) => ({
    id: String(id), name, type: "expense", parentCategoryId: null, includeInSpending: true,
    isActive: true, isBuiltIn: false, color: 0, createdAt: now,
  }));
  book.paymentMethods = [{ id: "card", name: "储蓄卡", isActive: true, isBuiltIn: false, color: 0, createdAt: now }];
  book.transactions = [{ ...lunch, categoryId: "4" }];
  const app = await android({ book, reducedMotion: true, write: req => {
    if (req.op !== "add") throw new Error("意外写入");
    book.transactions.push(req.entry as Entry);
    return null;
  } });
  await app.press("记一笔");
  await app.press("id:entry-sheet >> 咖啡");
  await app.press("收入");
  expect(!!app.layout("id:entry-sheet >> 咖啡")).toBe(false);
  await app.press("支出");
  await app.press("餐饮");
  for (const key of ["0", "1", "8", ".", ".", "5", "0", "8"]) await app.press("key-" + key);
  expect(app.value("amount")).toBe("18.50");
  await app.press("key-delete");
  expect(app.value("amount")).toBe("18.5");
  await app.press("支付来源");
  await app.press("储蓄卡");
  await app.press("选择日期");
  await app.clear("time");
  await app.type("time", "0945");
  await app.press("昨天");
  await app.type("note", "早餐");
  expect(sent(app, "add").length).toBe(0);
  await app.press("key-save");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(sent(app, "add").length).toBe(1);
  const entry = sent(app, "add")[0].entry as Entry;
  expect([entry.amountCents, entry.categoryId, entry.paymentMethodId, entry.description]).toEqual([1850, "0", "card", "早餐"]);
  const date = new Date(now);
  date.setDate(date.getDate() - 1);
  date.setHours(9, 45, 0, 0);
  expect(entry.transactionDate).toBe(date.getTime());
});

function pickerBook() {
  const book = blankBook();
  const category = (id: string, name: string, parentCategoryId: string | null = null, isActive = true) => ({
    name, id, parentCategoryId, isActive, type: "expense" as const, color: 0, createdAt: now, isBuiltIn: true, includeInSpending: true,
  });
  book.categories = [
    category("food", "餐饮"), category("drink", "奶茶咖啡", "food"), category("eat", "日常用餐", "food"),
    category("travel", "交通"), category("taxi", "打车", "travel"), category("subway", "公交地铁", "travel"),
    category("old", "已停用", "travel", false), category("shop", "购物"), category("living", "住房"),
    category("edu", "学习成长"), category("reading", "书籍资料", "edu"), category("custom", "自定义分类"),
  ];
  book.paymentMethods = ["支付宝", "微信"].map((name, i) => ({
    id: String(i), name, isActive: true, isBuiltIn: true, color: 0, createdAt: now,
  }));
  book.settings = [{ key: "last_payment_method_id", value: "0" }];
  return book;
}

test("快捷分类只展开当前大类，切换不会带入上次的子类，数字键盘保持原位", async () => {
  const book = pickerBook();
  const app = await android({ book, reducedMotion: true, write: () => null });
  await app.press("记一笔");
  await app.press("key-6");
  const keypad = app.layout("entry-keypad")!;
  await app.press("餐饮");
  await app.press("奶茶咖啡");
  expect(app.texts()).toContain("餐饮 · 奶茶咖啡");
  expect(app.shows("打车")).toBe(false);
  await app.press("交通");
  expect(app.shows("奶茶咖啡")).toBe(false);
  expect(app.shows("已停用")).toBe(false);
  await app.press("打车");
  expect(app.texts()).toContain("交通 · 打车");
  expect(app.layout("entry-keypad")!.y).toBe(keypad.y);
  await app.press("key-save");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  const saved = sent(app, "add")[0].entry as Entry;
  expect([saved.categoryId, saved.paymentMethodId]).toEqual(["taxi", "1"]);
});

test("左右拖动只浏览大类，全部固定且不会误改选择或关闭面板", async () => {
  const book = pickerBook();
  const app = await android({ book, reducedMotion: true, write: () => null });
  await app.setViewport(360, 740);
  await app.press("记一笔");
  await app.press("key-8");
  await app.press("餐饮");
  await app.press("奶茶咖啡");
  const all = app.layout("分类")!, panel = app.layout("entry-sheet")!;
  expect(app.layout("自定义分类")!.clipped).toBe(true);
  await app.drag("购物", { x: -165, y: 12 });
  expect(app.layout("餐饮")!.clipped).toBe(true);
  expect(app.layout("自定义分类")!.clipped).toBe(false);
  expect(app.layout("分类")!.x).toBe(all.x);
  expect(app.layout("entry-sheet")!.y).toBe(panel.y);
  expect(app.texts()).toContain("餐饮 · 奶茶咖啡");
  await app.drag("学习成长", { x: 180 });
  expect(app.layout("餐饮")!.clipped).toBe(false);
  expect(app.layout("分类")!.x).toBe(all.x);
  await app.press("key-save");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  const entry = sent(app, "add")[0].entry as Entry;
  expect([entry.categoryId, entry.amountCents]).toEqual(["drink", 800]);
});

test("从全部选中屏外大类后定位到选项，旋转时保留选择，收支切换重置位置", async () => {
  const book = pickerBook();
  book.categories.push({ ...book.categories[0], id: "wages", name: "工资", type: "income" });
  const app = await android({ book, reducedMotion: true });
  await app.setViewport(320, 625);
  await app.press("记一笔");
  expect(app.layout("学习成长")!.clipped).toBe(true);
  await app.press("分类");
  await app.press("group-edu");
  await app.press("书籍资料");
  for (const [w, h] of [[320, 625], [914, 411], [360, 740]]) {
    await app.setViewport(w, h);
    const selected = app.layout("学习成长")!;
    expect(!selected.clipped && selected.x + selected.width <= app.layout("分类")!.x).toBe(true);
    expect(app.texts()).toContain("学习成长 · 书籍资料");
  }
  await app.press("收入");
  const x = app.layout("工资")!.x;
  await app.drag("工资", { x: -100 });
  expect(app.layout("工资")!.x).toBe(x);
  expect(app.shows("书籍资料")).toBe(false);
  await app.press("支出");
  expect(app.layout("餐饮")!.clipped).toBe(false);
  expect(!!app.layout("entry-subcategories")).toBe(false);
  await app.drag("entry-grip", { y: 360 });
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(sent(app, "add").length).toBe(0);
});

test("子类横滑和大类横滑互不带动，金额与子类选择保持不变", async () => {
  const book = pickerBook();
  for (let i = 0; i < 8; i++) book.categories.push({ ...book.categories[1], id: "dish" + i, name: "自定义餐饮" + i });
  const app = await android({ book, reducedMotion: true });
  await app.setViewport(360, 740);
  await app.press("记一笔");
  await app.press("key-3");
  await app.press("餐饮");
  await app.press("奶茶咖啡");
  const x = app.layout("餐饮")!.x;
  const start = app.layout("日常用餐")!.x;
  await app.drag("自定义餐饮0", { x: -148, y: 7 });
  const moved = app.layout("日常用餐")!.x;
  expect(moved < start - 50).toBe(true);
  expect(app.layout("餐饮")!.x).toBe(x);
  await app.drag("购物", { x: -154 });
  expect(app.layout("日常用餐")!.x).toBe(moved);
  expect(app.value("amount")).toBe("3");
  expect(app.texts()).toContain("餐饮 · 奶茶咖啡");
});

test("分类操作只占一行，大类、子类和搜索结果都能滚到操作后面", async () => {
  const book = pickerBook();
  for (let i = 0; i < 24; i++) {
    book.categories.push({ ...book.categories[0], id: "root" + i, name: "大类" + i });
    book.categories.push({ ...book.categories[1], id: "leaf" + i, name: "子类" + i });
  }
  const app = await android({ book, reducedMotion: true, fontScale: 1.3 });
  await app.setViewport(320, 625);
  await app.press("记一笔");
  await app.press("分类");
  const actions = app.layout("category-actions")!;
  const back = app.layout("id:entry-sheet >> label:返回")!;
  const input = app.layout("搜索选项")!, clear = app.layout("不选分类")!;
  expect(actions.height).toBe(back.height);
  expect(back.x + back.width < input.x && input.x + input.width < clear.x && !clear.clipped).toBe(true);
  expect(input.y).toBe(back.y);
  expect(clear.y).toBe(back.y);
  const checkScroll = async (list: string, first: string) => {
    expect(app.layout(list)!.y).toBe(actions.y);
    expect(app.layout(first)!.y >= actions.y + actions.height).toBe(true);
    await app.scroll(list, 44);
    expect(app.layout(first)!.y < actions.y + actions.height).toBe(true);
    expect(app.layout("category-actions")).toEqual(actions);
  };
  await checkScroll("category-groups", "group-food");
  await checkScroll("category-children", "pick-root-food");
  await app.type("搜索选项", "子类");
  await checkScroll("category-search-results", "pick-root-food");
  await app.press("清空搜索");
  await app.press("不选分类");
  expect(app.shows("entry-fields")).toBe(true);
});

test("全部分类按大类浏览，跨组搜索后仍可返回修改或仅选择大类", async () => {
  const app = await android({ book: pickerBook(), reducedMotion: true, write: () => null });
  await app.press("记一笔");
  await app.press("key-2");
  await app.press("分类");
  await app.press("group-travel");
  expect(app.shows("打车")).toBe(true);
  expect(app.shows("奶茶咖啡")).toBe(false);
  expect(app.shows("已停用")).toBe(false);
  await app.type("搜索选项", "书籍");
  expect(app.shows("学习成长")).toBe(true);
  expect(app.shows("打车")).toBe(false);
  await app.press("书籍资料");
  expect(app.texts()).toContain("学习成长 · 书籍资料");
  await app.press("分类");
  expect(app.shows("书籍资料")).toBe(true);
  await app.press("group-food");
  await app.press("pick-root-food");
  expect(app.value("amount")).toBe("2");
  await app.press("key-save");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect((sent(app, "add")[0].entry as Entry).categoryId).toBe("food");
});

test("编辑流水沿用记账的快捷分类和分组搜索，返回保留草稿，保存才修改原流水", async () => {
  const book = pickerBook();
  book.transactions = [{ ...lunch, categoryId: "taxi" }];
  const app = await android({ book, reducedMotion: true, write: () => null });
  await app.setViewport(360, 800);
  await app.press("entry-lunch");
  await app.waitFor("编辑流水");
  expect(app.layout("交通")!.x < app.layout("餐饮")!.x).toBe(true);
  expect(app.shows("公交地铁")).toBe(true);
  expect(app.shows("已停用")).toBe(false);
  await app.press("打车");
  expect(app.shows("交通 · 打车")).toBe(false);
  await app.press("餐饮");
  await app.press("奶茶咖啡");
  await app.type("note", "加菜");
  await app.press("全部分类");
  await app.waitFor("pick-child-drink");
  await app.press("group-travel");
  await app.back();
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.texts()).toContain("餐饮 · 奶茶咖啡");
  expect(app.shows("放弃这笔记录？")).toBe(false);
  await app.press("label:分类");
  await app.type("搜索选项", "书籍");
  await app.press("pick-child-reading");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.layout("学习成长")!.clipped).toBe(false);
  expect(app.texts()).toContain("学习成长 · 书籍资料");
  expect(app.value("amount")).toBe("16.80");
  expect(app.value("note")?.includes("加菜")).toBe(true);
  expect(sent(app, "edit").length).toBe(0);
  await app.press("保存");
  await app.waitUntil(() => sent(app, "edit").length > 0);
  const saved = sent(app, "edit")[0].entry as Entry;
  expect([saved.id, saved.categoryId, saved.amountCents]).toEqual([lunch.id, "reading", 1680]);
  expect(sent(app, "add").length).toBe(0);
});

test("编辑流水可只选大类或清空分类，切到转账后隐藏分类", async () => {
  const book = pickerBook();
  book.transactions = [{ ...lunch, categoryId: "drink" }];
  const app = await android({ book, reducedMotion: true, write: () => null });
  await app.press("entry-lunch");
  await app.press("label:分类");
  await app.press("group-travel");
  await app.press("pick-root-travel");
  expect(app.shows("打车")).toBe(true);
  await app.back();
  await app.waitFor("放弃这笔记录？");
  await app.back();
  await app.press("全部分类");
  await app.press("不选分类");
  expect(app.shows("不选分类")).toBe(true);
  expect(!!app.layout("entry-subcategories")).toBe(false);
  await app.press("餐饮");
  await app.press("转账");
  expect(!!app.layout("entry-categories")).toBe(false);
  expect(app.shows("分类")).toBe(false);
  await app.press("支出");
  await app.press("保存");
  await app.waitUntil(() => sent(app, "edit").length > 0);
  expect((sent(app, "edit")[0].entry as Entry).categoryId).toBe(null);
});

test("筛选页的快捷分类和分组搜索共用选择，按大类包含子类，按子类只匹配该项", async () => {
  const book = pickerBook();
  book.transactions = [{ ...lunch, categoryId: "drink" }, { ...lunch, id: "meal", categoryId: "eat" },
    { ...lunch, id: "taxi", categoryId: "taxi" }];
  const app = await android({ book, reducedMotion: true });
  await app.press("筛选");
  await app.press("餐饮");
  await app.press("应用筛选");
  await app.waitFor("筛选结果");
  expect(app.shows("entry-lunch") && app.shows("entry-meal")).toBe(true);
  expect(app.shows("entry-taxi")).toBe(false);
  await app.press("筛选");
  await app.press("label:分类");
  await app.waitFor("pick-child-drink");
  await app.press("group-travel");
  await app.back();
  expect(app.shows("日常用餐")).toBe(true);
  await app.press("label:全部分类");
  await app.type("搜索选项", "奶茶");
  await app.press("pick-child-drink");
  expect(app.texts()).toContain("餐饮 · 奶茶咖啡");
  await app.press("应用筛选");
  expect(app.shows("entry-lunch")).toBe(true);
  expect(app.shows("entry-meal") || app.shows("entry-taxi")).toBe(false);
});

test("筛选全部收支时可选收入分类，清除分类保留其他条件，切换类型重置分类", async () => {
  const book = pickerBook();
  book.categories.push({ ...book.categories[0], id: "wages", name: "工资", type: "income" });
  const app = await android({ book, reducedMotion: true });
  await app.press("筛选");
  await app.type("query", "奖金");
  await app.type("最低金额", "20");
  await app.press("label:分类");
  expect(app.shows("group-food") && app.shows("group-wages")).toBe(true);
  await app.press("group-wages");
  expect(app.layout("工资")!.clipped).toBe(false);
  await app.press("label:分类");
  await app.press("id:entry-sheet >> 全部分类");
  expect(app.texts()).toContain("全部分类");
  expect(app.value("query")).toBe("奖金");
  expect(app.value("最低金额")).toBe("20");
  await app.press("收入");
  expect(app.shows("餐饮")).toBe(false);
  await app.press("工资");
  await app.press("支出");
  expect(app.texts()).toContain("全部分类");
  await app.press("label:分类");
  expect(app.shows("group-food")).toBe(true);
  expect(app.shows("group-wages")).toBe(false);
  await app.back();
  await app.press("转账");
  expect(app.shows("entry-categories") || app.shows("label:分类")).toBe(false);
});

test("多分类横屏搜索时首个匹配就在键盘上方，选到末尾的大类也能直接找回", async () => {
  const book = pickerBook();
  for (let i = 0; i < 3; i++) book.categories.push({ ...book.categories[1], id: "extra" + i, name: "子类" + i });
  for (let i = 0; i < 30; i++) {
    book.categories.push({ ...book.categories[0], id: "group" + i, name: "自定义大类" + i });
    book.categories.push({ ...book.categories[1], id: "leaf" + i, name: "自定义小类" + i, parentCategoryId: "group" + i });
  }
  const app = await android({ book, reducedMotion: true, safeArea: { top: 24, bottom: 24 } });
  await app.setViewport(914, 411);
  await app.press("记一笔");
  await app.press("分类");
  const last = app.layout("pick-child-extra2")!;
  expect(!last.clipped && last.y === app.layout("pick-child-drink")!.y).toBe(true);
  await app.setViewport(740, 340);
  await app.type("搜索选项", "自定义小类29");
  await app.setKeyboardHeight(162);
  const match = app.layout("pick-child-leaf29")!;
  expect(!match.clipped && match.y + match.height <= 340 - 162).toBe(true);
  await app.setViewport(720, 360);
  await app.setKeyboardHeight(239);
  const actions = app.layout("category-actions")!, first = app.layout("pick-child-leaf29")!;
  expect(actions.y >= 24 && first.y >= actions.y + actions.height).toBe(true);
  expect(!first.clipped && first.y + first.height <= 360 - 239).toBe(true);
  await app.press("pick-child-leaf29");
  await app.setKeyboardHeight(0);
  await app.setViewport(411, 914);
  expect(app.shows("自定义小类29")).toBe(true);
  await app.press("分类");
  expect(app.layout("group-group29")!.clipped).toBe(false);
  expect(app.shows("自定义小类29")).toBe(true);
  await app.press("不选分类");
  expect(!!app.layout("entry-subcategories")).toBe(false);
  expect(sent(app, "add").length).toBe(0);
});

test("支付来源和日期的标题随选项滚走，横屏时返回键原地可用", async () => {
  const book = pickerBook();
  for (let i = 0; i < 10; i++) book.paymentMethods.push({ ...book.paymentMethods[0], id: "pay" + i, name: "来源" + i });
  const app = await android({ book, reducedMotion: true });
  await app.setViewport(844, 390);
  await app.press("记一笔");
  await app.press("key-6");
  const back = "id:entry-sheet >> label:返回";
  for (const id of ["entry-payment", "entry-date"]) {
    await app.press(id);
    const button = app.layout(back)!, title = app.layout("entry-options-title")!;
    expect(app.layout("entry-options")!.y).toBe(button.y);
    expect(title.y).toBe(button.y);
    await app.scroll("entry-options", 36);
    expect(app.layout("entry-options-title")!.y < title.y).toBe(true);
    expect(app.layout(back)).toEqual(button);
    await app.press(back);
    expect(app.value("amount")).toBe("6");
  }
});

test("窄屏两倍字号时，日期快捷操作换行，时间和年月保留足够空间", async () => {
  const app = await android({ reducedMotion: true, fontScale: 2, time: new Date(2027, 0, 2).getTime() });
  await app.setViewport(320, 630);
  await app.press("记一笔");
  await app.press("entry-date");
  const field = app.layout("time")!, yesterday = app.layout("昨天")!;
  expect(!field.clipped && field.width > 120 && yesterday.y >= field.y + field.height).toBe(true);
  await app.press("上月");
  const month = app.layout("id:entry-sheet >> text:2026 年 12 月")!;
  expect(month.width > 150 && month.x + month.width < app.layout("calendar-actions")!.x).toBe(true);
  await app.press("完成");
  expect(app.shows("entry-date")).toBe(true);
});

test("日期和时分跟随补记时间，备注独占一行且不覆盖其他字段", async () => {
  const app = await android({ book: pickerBook(), reducedMotion: true, time: now });
  await app.press("记一笔");
  expect(app.shows("微信")).toBe(true);
  await app.press("选择日期");
  await app.clear("time");
  await app.type("time", "0815");
  await app.press("昨天");
  const yesterday = new Date(now);
  yesterday.setDate(yesterday.getDate() - 1);
  const pad = (n: number) => String(n).padStart(2, "0");
  const day = [yesterday.getFullYear(), pad(yesterday.getMonth() + 1), pad(yesterday.getDate())].join("-");
  expect(app.texts().some(t => t.includes(day) && t.includes("08:15"))).toBe(true);
  await app.press("餐饮");
  await app.type("note", "与朋友吃饭后去超市采购");
  for (const [width, height] of [[411,914],[360,740],[320,625],[914,411],[740,340]]) {
    await app.setViewport(width, height);
    const date = app.layout("entry-date")!, pay = app.layout("entry-payment")!, note = app.layout("note")!;
    expect(date.y + date.height <= note.y && pay.y + pay.height <= note.y).toBe(true);
    expect(!note.clipped && !date.clipped && !pay.clipped && note.width > date.width).toBe(true);
  }
  await app.press("清空备注");
  expect(app.value("note")).toBe("");
  expect(app.shows("微信")).toBe(true);
});

test("四种支付来源在选择列表与记账页使用相同图标", async () => {
  const book = blankBook();
  const methods = [["银行卡", "payment"], ["微信", "chat"], ["支付宝", "alipay"], ["现金", "cash"]];
  book.paymentMethods = methods.map(([name], i) => ({
    id: String(i), name, isActive: true, isBuiltIn: true, color: 0, createdAt: now,
  }));
  const app = await android({ book, reducedMotion: true });
  await app.press("记一笔");
  for (const [name, icon] of methods) {
    await app.press("entry-payment");
    expect(app.layout(name + " >> id:icon-" + icon)?.clipped).toBe(false);
    await app.press(name);
    expect(app.shows(name)).toBe(true);
    expect(app.layout("id:entry-payment >> id:icon-" + icon)?.clipped).toBe(false);
  }
});

test("微信停用后回退到可用来源，编辑已有记录不覆盖来源", async () => {
  const book = pickerBook();
  book.paymentMethods[1].isActive = false;
  const app = await android({ book, reducedMotion: true, write: () => null });
  await app.press("记一笔");
  expect(app.shows("支付宝")).toBe(true);
  await app.press("key-3");
  await app.press("key-save");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect((sent(app, "add")[0].entry as Entry).paymentMethodId).toBe("0");
  book.paymentMethods[1].isActive = true;
  book.transactions = [{ ...lunch, paymentMethodId: null }];
  await app.host.send("navigate", { destination: "transaction", id: lunch.id });
  await app.waitFor("编辑流水");
  await app.type("note", "加菜");
  await app.press("保存");
  await app.waitUntil(() => sent(app, "edit").length > 0);
  expect((sent(app, "edit")[0].entry as Entry).paymentMethodId).toBe(null);
});

test("写入失败时保留输入，重试成功只入账一次", async () => {
  const book = blankBook();
  let retry = false;
  const app = await android({ book, write: req => {
    if (!retry) throw new Error("写入中断");
    book.transactions.push(req.entry as Entry);
    return null;
  } });
  await app.press("记一笔");
  await app.press("key-9");
  await app.press("key-save");
  await app.waitFor("写入中断");
  expect(app.value("amount")).toBe("9");
  retry = true;
  await app.press("key-save");
  await app.waitFor("¥9.00");
  expect(book.transactions.length).toBe(1);
  expect(book.transactions[0].amountCents).toBe(900);
  expect(app.shows("写入中断")).toBe(false);
});

test("放弃失败的草稿会清理错误提示", async () => {
  const app = await android({ write: () => { throw new Error("暂时无法写入"); } });
  await app.press("记一笔");
  await app.press("key-9");
  await app.press("key-00");
  await app.press("key-save");
  await app.waitFor("暂时无法写入");
  expect(app.value("amount")).toBe("900");
  await app.press("key-clear");
  expect(app.value("amount")).toBe("");
  await app.back();
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.shows("暂时无法写入")).toBe(false);
});

test("仅授权不算运行，支付页面可单独识别，停用全部支付应用后停止运行", async () => {
  const settings = { enabled: true, wechatEnabled: true, alipayEnabled: false, paymentPageEnabled: false };
  const state = { settings, connected: false, authorized: true, pageAuthorized: true, results: true,
    count: 0, events: [], diagnostics: [] };
  const app = await android({ system: msg => msg.op === "automation" ? state : null });
  await app.press("设置");
  await app.press("自动记账");
  await app.waitFor("未连接");
  expect(app.shows("请检查支付应用和系统授权")).toBe(true);
  settings.paymentPageEnabled = true;
  await app.host.send("automationChanged");
  await app.waitFor("运行中");
  state.connected = true;
  settings.wechatEnabled = false;
  await app.host.send("automationChanged");
  await app.waitFor("监听中");
  expect(app.shows("运行中")).toBe(false);
  expect(app.shows("请检查支付应用和系统授权")).toBe(true);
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

test("长期记忆先说明外发范围，计划进度和暂停使用各自保存", async () => {
  const entry = { id: "camera", text: "我计划买富士相机", time: now, kind: "计划", status: "ACTIVE",
    paused: false, archived: false, version: 3, automatic: true, hasSource: true, sentAt: now };
  const memory = { mode: "OFF", generation: 2, entries: [entry] };
  const app = await android({ agent: msg => {
    if (msg.op === "memory") return memory;
    if (msg.op === "mode") memory.mode = String(msg.mode);
    if (msg.op === "editMemory") { entry.status = String(msg.status); entry.version++; }
    if (msg.op === "pauseMemory") { entry.paused = !entry.paused; entry.version++; }
    if (msg.op === "memorySource") return { id: "original", message: "original-user", title: "相机和旅行",
      text: entry.text + "。去日本时带着。", start: 0, end: entry.text.length, time: now };
    if (msg.op === "preferences") return { configured: true, skills: [], servers: [] };
  } });
  await app.setViewport(390, 1150);
  await app.press("设置");
  await app.press("助手设置");
  await app.press("长期记忆");
  await app.press("智能");
  await app.waitFor("开启智能记忆？");
  expect(sent(app, "mode").length).toBe(0);
  await app.press("开启");
  expect(sent(app, "mode")).toEqual([{ op: "mode", mode: "SMART" }]);
  await app.press(entry.text);
  await app.press("查看原聊天");
  await app.waitFor("相机和旅行");
  expect(app.shows("回到这条消息")).toBe(true);
  await app.back();
  await app.press("计划进度");
  await app.press("暂缓");
  await app.press("保存");
  await app.waitFor("全部记忆 · 1");
  expect(sent(app, "editMemory")[0]?.status).toBe("DEFERRED");
  expect(sent(app, "editMemory")[0]?.version).toBe(3);
  expect(sent(app, "pauseMemory").length).toBe(0);
  await app.press(entry.text);
  await app.press("暂停使用这条记忆");
  await app.waitFor("全部记忆 · 1");
  expect(sent(app, "pauseMemory")).toEqual([{ op: "pauseMemory", id: "camera", version: 4 }]);
  await app.press(entry.text);
  await app.waitFor("恢复使用这条记忆");
  expect(app.shows("暂缓")).toBe(true);
  await app.press("删除记忆");
  await app.waitFor("删除这条记忆？");
  await app.back();
  expect(sent(app, "removeMemory").length).toBe(0);
});

test("长期记忆从设置定位到原对话的来源消息", async () => {
  const entry = { id: "name", text: "以后叫我小林", time: now, kind: "交流", version: 4, hasSource: true };
  let opened = false;
  const app = await android({ agent: msg => {
    if (msg.op === "memory") return { mode: "MANUAL", generation: 2, entries: [entry] };
    if (msg.op === "preferences") return { configured: true, skills: [], servers: [] };
    if (msg.op === "memorySource") return { id: "chat", message: "source", title: "称呼",
      text: entry.text, start: 0, end: entry.text.length };
    if (msg.op === "open") opened = true;
    if (msg.op === "state") return { id: opened ? "chat" : "other", ready: true, running: false,
      drafts: [], documents: [], images: [], input: "", stream: "", suggestions: [], total: 1,
      focusMessage: opened ? "source" : undefined, messages: [{ id: "source", role: "user", text: entry.text,
        parts: [], images: [], documents: [], drafts: [], sources: [], details: [], reports: [] }] };
  } });
  await app.setViewport(390, 1100);
  await app.press("设置");
  await app.press("助手设置");
  await app.press("长期记忆");
  await app.press(entry.text);
  await app.press("查看原聊天");
  await app.press("回到这条消息");
  await app.waitFor("这条消息是记忆来源");
  expect(sent(app, "open")).toEqual([{ op: "open", id: "chat", focus: "source" }]);
});

test("长期记忆回执、原文引用和确认只响应用户操作", async () => {
  const ref = { id: "plan", version: 2 };
  const state = { id: "first", ready: true, total: 1, running: true, drafts: [], documents: [], images: [],
    savedMemories: [ref], messages: [{ id: "answer", role: "assistant", text: "已处理", hasMemory: true,
      images: [], documents: [], parts: [], drafts: [], sources: [], details: [], reports: [] }],
    approval: { id: "p", title: "将计划改为「暂缓」？", text: "进行中 → 暂缓", approve: "暂缓计划", decline: "保持原样" },
    stream: "", suggestions: [], input: "" };
  const app = await android({ agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, skills: [], servers: [] };
    if (msg.op === "memoryUses") return [{ via: "recall", entry: null }, { via: "background", entry: null }];
  } });
  await app.setViewport(390, 1100);
  await app.press("六分仪助手");
  await app.waitFor("记住了");
  expect(sent(app, "approve").length).toBe(0);
  await app.press("本次带入的记忆");
  await app.waitFor("主动查询");
  expect(app.shows("自动带入")).toBe(true);
  expect(app.shows("此版本已不可用")).toBe(true);
  await app.back();
  await app.press("保持原样");
  expect(sent(app, "approve")).toEqual([{ op: "approve", id: "p", approve: false }]);
  await app.press("撤销");
  expect(sent(app, "removeMemory")).toEqual([{ op: "removeMemory", ...ref }]);
});

test("助手设置只展示入口，模型单独编辑并保护草稿，设备端脚本独立保存", async () => {
  const config = { configured: false, model: "deepseek-flash", models: ["deepseek-flash"], reasoning: "DEFAULT",
    webMode: "BUILT_IN", script: true, skills: [], servers: [] };
  const app = await android({ agent: msg => {
    if (msg.op === "script") config.script = !!msg.enabled;
    return config;
  } });
  await app.press("设置");
  await app.press("助手设置");
  await app.waitFor("模型配置");
  expect(app.shows("API Key")).toBe(false);
  expect(app.shows("保存")).toBe(false);
  await app.press("设备端脚本");
  expect(sent(app, "script")).toEqual([{ op: "script", enabled: false }]);
  await app.press("模型配置");
  await app.waitFor("API Key");
  await app.type("API Key", "test-key");
  await app.back();
  await app.waitFor("放弃修改？");
  await app.back();
  await app.press("保存");
  await app.waitFor("技能与工具");
  expect(sent(app, "save")).toEqual([{ op: "save", key: "test-key", removeKey: false, model: "deepseek-flash",
    reasoning: "DEFAULT", webMode: "BUILT_IN" }]);
});

test("测试 MCP 连接只读工具数量，修改地址后清除结果", async () => {
  const app = await android({ agent: msg => {
    if (msg.op === "testServer") return 3;
    return { configured: false, skills: [], servers: [], script: true };
  } });
  await app.press("设置");
  await app.press("助手设置");
  await app.press("MCP 服务");
  await app.press("添加服务");
  await app.type("HTTPS 地址", "https://tools.example.org/mcp");
  await app.press("测试连接");
  await app.waitFor("连接成功，发现 3 个工具");
  expect(sent(app, "testServer")).toEqual([{ op: "testServer", endpoint: "https://tools.example.org/mcp", token: "", removeToken: false }]);
  await app.clear("HTTPS 地址");
  expect(app.shows("连接成功，发现 3 个工具")).toBe(false);
  expect(sent(app, "server").length).toBe(0);
  expect(sent(app, "send").length).toBe(0);
});

test("助手输入框聚焦后展开，按钮落到底行，跟随键盘收起并保留同一份多行草稿", async () => {
  const app = await android({ time: now, agent: msg => {
    if (msg.op === "preferences") return { configured: true, model: "deepseek-flash", models: ["deepseek-flash"], skills: [], servers: [] };
    if (msg.op === "state") return { id: "draft", ready: true, total: 0, documents: [], images: [], messages: [],
      drafts: [], suggestions: [], input: "" };
  } });
  await app.setViewport(411, 891);
  await app.press("六分仪助手");
  await app.waitFor("发送");
  const clock = app.clock!;
  await clock.runFor(400);
  clock.pause();
  const field = () => app.layout("composer")!;
  const attach = () => app.layout("添加附件")!;
  const compact = field(), bottom = attach().y;
  expect(attach().x + attach().width <= compact.x).toBe(true);
  expect(!!app.layout("本轮工具")).toBe(false);
  await app.press("发送");
  await clock.runFor(100);
  const moving = field().width;
  expect(moving > compact.width).toBe(true);
  await app.setKeyboardHeight(300);
  await clock.runFor(230);
  const wide = field().width;
  expect(wide > moving).toBe(true);
  expect(!!app.layout("本轮工具")).toBe(false);
  expect(!!app.layout("切换模型")).toBe(true);
  expect(sent(app, "send").length).toBe(0);
  const draft = "午饭 32 元\n交通 8 元";
  await app.type("composer", draft);
  await clock.runFor(60);
  expect(field().height > compact.height).toBe(true);
  expect(attach().y >= field().y + field().height - 1).toBe(true);
  expect(app.layout("发送")!.y).toBe(attach().y);
  for (const h of [300, 225, 150, 75, 0]) {
    await app.setKeyboardHeight(h);
    await clock.runFor(17);
    expect(Math.abs(field().width - (compact.width + (wide - compact.width) * h / 300)) < 3).toBe(true);
    expect(Math.abs(attach().y - (bottom - h)) < 2).toBe(true);
  }
  expect(field().height).toBe(compact.height);
  expect(!!app.layout("本轮工具")).toBe(false);
  expect(app.value("composer")).toBe(draft);
  await app.type("composer", "");
  await clock.runFor(320);
  expect(field().width).toBe(wide);
  await app.back();
  await clock.runFor(320);
  expect(field().width).toBe(compact.width);
  await app.press("发送");
  expect(sent(app, "send")[0].text).toBe(draft);
});

test("窄屏减少动态效果时输入区最多展开五行，关闭模型面板保留长草稿", async () => {
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: false, model: "deepseek-flash", models: ["deepseek-flash"], skills: [], servers: [] };
    if (msg.op === "state") return { id: "draft", ready: true, total: 0, documents: [], images: [], messages: [],
      drafts: [], suggestions: [], input: "" };
  } });
  await app.setViewport(320, 640);
  await app.press("六分仪助手");
  await app.waitFor("生成草稿");
  const compact = app.layout("composer")!;
  await app.press("生成草稿");
  await app.waitFor("切换模型");
  const draft = "一\n二\n三\n四\n五\n六\n七\n八";
  await app.type("composer", draft);
  const large = app.layout("composer")!;
  expect(large.width > compact.width && large.height > compact.height).toBe(true);
  expect(large.height <= compact.height + 4 * 22).toBe(true);
  expect(app.layout("查流水")!.x + 44 <= app.layout("生成草稿")!.x).toBe(true);
  await app.press("切换模型");
  await app.waitFor("选择模型");
  await app.back();
  expect(app.value("composer")).toBe(draft);
  expect(sent(app, "send").length).toBe(0);
});

test("聊天附件和模型使用按钮上方的列表，技能与 MCP 由全局设置控制", async () => {
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "state") return { id: "draft", running: false, ready: true, total: 0, drafts: [],
      documents: [], images: [], messages: [], stream: "", suggestions: [], input: "" };
    if (msg.op === "preferences") return { configured: true, model: "deepseek-flash", models: ["deepseek-flash", "deepseek-v4-pro"],
      servers: [{ id: "tools", name: "对账工具", enabled: true }], skills: [{ id: "review", name: "月度复盘", enabled: true }] };
  } });
  await app.setViewport(360, 760);
  await app.press("六分仪助手");
  await app.waitFor("发送");
  await app.type("composer", "复盘");
  await app.waitFor("切换模型");
  await app.press("添加附件");
  await app.waitFor("拍照");
  const photo = app.layout("拍照")!, image = app.layout("图片")!, file = app.layout("文件")!;
  expect(photo.x === image.x && image.x === file.x && photo.y < image.y && image.y < file.y).toBe(true);
  expect(file.y + file.height <= app.layout("添加附件")!.y).toBe(true);
  for (const label of ["本轮工具", "月度复盘", "对账工具", "关闭选项"]) expect(app.shows(label)).toBe(false);
  await app.press("图片");
  expect(sent(app, "pick")).toEqual([{ op: "pick", kind: "image" }]);
  await app.type("composer", "");
  await app.waitFor("切换模型");
  expect(app.texts("切换模型")).toEqual(["deepseek-flash"]);
  const toggle = app.layout("切换模型")!, chevron = app.layout("model-chevron")!;
  expect(chevron.x > toggle.x && chevron.x + chevron.width <= toggle.x + toggle.width).toBe(true);
  expect(app.accessibility("切换模型")?.expanded).toBe(false);
  await app.press("切换模型");
  await app.waitFor("选择模型");
  expect(app.accessibility("切换模型")?.expanded).toBe(true);
  expect(app.shows("默认")).toBe(false);
  expect(app.shows("模型配置")).toBe(false);
  const last = app.layout("deepseek-v4-pro")!;
  expect(last.y + last.height <= app.layout("切换模型")!.y).toBe(true);
  await app.back();
  expect(app.shows("选择模型")).toBe(false);
  expect(app.accessibility("切换模型")?.expanded).toBe(false);
  expect(app.value("composer")).toBe("复盘");
  await app.press("发送");
  expect(sent(app, "send")[0]).toEqual({ op: "send", id: "draft", text: "复盘", edit: "", interrupt: null });
});

test("助手展开附件或收到迟到的提交回执时保留新输入", async () => {
  const state = { id: "draft", running: false, ready: true, total: 0, drafts: [], documents: [], images: [],
    messages: [], stream: "", suggestions: [], input: "今天支出" };
  const app = await android({ agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, model: "local-test", servers: [], skills: [] };
  } });
  await app.press("六分仪助手");
  await app.waitFor("发送");
  await app.press("添加附件");
  await app.waitFor("拍照");
  expect(app.value("composer")).toBe("今天支出");
  await app.back();
  await app.press("发送");
  expect(sent(app, "send")[0].text).toBe("今天支出");
  await app.clear("composer");
  await app.type("composer", "下个月的预算");
  expect(app.value("composer")).toBe("下个月的预算");
  await app.host.send("agentAccepted", "今天支出");
  expect(app.value("composer")).toBe("下个月的预算");
  expect(sent(app, "send").length).toBe(1);
  await app.press("发送");
  await app.host.send("agentAccepted", "下个月的预算");
  expect(app.value("composer")).toBe("");
});

test("助手未配置模型时按商户查本机流水，不触发发送或写入", async () => {
  const book = blankBook();
  book.transactions = [{ ...lunch, merchantName: "Corner Cafe" }, { ...lunch, id: "other", description: "晚餐" }];
  const app = await android({ book, agent: msg => {
    if (msg.op === "state") return { id: "one", ready: true, running: false, total: 0, drafts: [],
      documents: [], images: [], messages: [], stream: "", suggestions: [], input: "" };
    if (msg.op === "preferences") return { configured: false, servers: [], skills: [] };
  } });
  await app.press("六分仪助手");
  await app.waitFor("本机查账与记账");
  await app.type("composer", "cafe");
  await app.waitUntil(() => !!app.layout("查流水"));
  await app.press("查流水");
  await app.waitFor("查流水 · cafe");
  expect(app.shows("午餐")).toBe(true);
  expect(app.shows("晚餐")).toBe(false);
  expect(sent(app, "send").length).toBe(0);
});

test("每轮思考在对应回答前独立展开，显示模型正文和工具摘要", async () => {
  const base = { images: [], documents: [], drafts: [], sources: [], details: [], reports: [], role: "assistant", model: "测试模型" };
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op !== "state") return;
    const open = msg.expanded as Record<string, boolean>;
    const messages = ["甲", "乙"].map(id => ({ ...base, id, text: id + "回答", parts: [{ text: id + "回答" }],
      process: { id, thinking: true, elapsed: 1500, steps: open[id] ? [
        { id: "model", reasoning: id + "思考正文", status: "completed" },
        { id: "tool", tool: "query_ledger", elapsed: 220, summary: id + "查询摘要", status: "completed" },
      ] : null } }));
    return { id: "chat", ready: true, messages, total: 2, running: false, images: [], documents: [], drafts: [], suggestions: [] };
  } });
  await app.setViewport(360, 980);
  await app.press("六分仪助手");
  await app.waitFor("乙回答");
  expect(app.shows("甲思考正文")).toBe(false);
  const y = (label: string) => app.layout(label)!.y;
  expect(y("process-甲") < y("甲回答") && y("甲回答") < y("process-乙") && y("process-乙") < y("乙回答")).toBe(true);
  await app.press("process-甲");
  await app.waitFor("甲思考正文");
  expect(app.accessibility("process-甲")?.expanded).toBe(true);
  expect(app.shows("查询账本 · 0.2 秒")).toBe(true);
  expect(y("甲思考正文") < y("甲查询摘要") && y("甲查询摘要") < y("甲回答")).toBe(true);
  expect(app.shows("乙思考正文")).toBe(false);
  await app.press("process-乙");
  await app.press("process-甲");
  expect(app.shows("甲思考正文")).toBe(false);
  expect(app.shows("乙思考正文")).toBe(true);
  expect(sent(app, "state").at(-1)?.expanded).toEqual({ 甲: false, 乙: true });
  expect(sent(app, "send").length).toBe(0);
});

test("思考随生成更新，手动展开在流式回复落盘后保留且只显示一次", async () => {
  const base = { images: [], documents: [], drafts: [], sources: [], details: [], reports: [], parts: [] };
  let running = true, reasoning = "按月核对", stream = "", speaking = "";
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op !== "state") return;
    const expanded = (msg.expanded as Record<string, boolean>).run ?? running;
    const process = { id: "run", thinking: true, elapsed: 680, steps: expanded ? [{ id: "step", reasoning }] : null };
    const question = { ...base, id: "q", role: "user", text: "复盘", process: running ? process : null };
    const answer = { ...base, id: "a", role: "assistant", text: "月报", parts: [{ text: "月报" }], process };
    return { id: "c", runId: "run", running, stream, speaking, activity: "正在思考", ready: true, total: running ? 1 : 2,
      images: [], documents: [], drafts: [], suggestions: [], messages: running ? [question] : [question, answer] };
  } });
  await app.press("六分仪助手");
  await app.waitFor(reasoning);
  expect(app.count("text:正在思考")).toBe(1);
  await app.press("process-run");
  reasoning = "按月核对并汇总";
  stream = "正在生成月报";
  await app.host.send("agentChanged");
  await app.waitFor(stream);
  expect(app.shows(reasoning)).toBe(false);
  await app.press("process-run");
  await app.waitFor(reasoning);
  expect(app.layout(reasoning)!.y < app.layout(stream)!.y).toBe(true);
  running = false;
  stream = "";
  await app.host.send("agentChanged");
  await app.waitFor("月报");
  expect(app.count("process-run")).toBe(1);
  expect(app.layout(reasoning)!.y < app.layout("月报")!.y).toBe(true);
  await app.press("朗读");
  expect(sent(app, "speech")).toEqual([{ op: "speech", id: "a" }]);
  speaking = "a";
  await app.host.send("agentChanged");
  await app.waitFor("停止朗读");
  expect(app.texts().includes("停止朗读")).toBe(false);
  await app.press("停止朗读");
  expect(sent(app, "speech")[1]).toEqual({ op: "speech", id: "a" });
});

test("流式回复和结束时复用已显示的贴纸，贴纸改变后才重新加载", async () => {
  const base = { images: [], documents: [], drafts: [], sources: [], details: [], reports: [], parts: [] };
  const pixel = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
  let stream = "", running = true, sticker = "递茶";
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "thumbnail") return pixel;
    if (msg.op !== "state") return;
    const history = { ...base, id: "old", role: "assistant", text: "辛苦了", parts: [{ text: "辛苦了" }, { text: "", sticker }] };
    const question = { ...base, id: "q", role: "user", text: "今天花了多少？" };
    const answer = { ...base, id: "a", role: "assistant", text: "今天花了 20 元", parts: [{ text: "今天花了 20 元" }] };
    const messages = running ? [history, question] : [history, question, answer];
    return { id: "c", ready: true, running, stream, total: messages.length, messages,
      images: [], documents: [], drafts: [], suggestions: [] };
  } });
  await app.press("六分仪助手");
  await app.waitFor("label:递茶");
  for (const text of ["今天", "今天花了", "今天花了 20"]) {
    stream = text;
    await app.host.send("agentChanged");
    await app.waitFor(stream);
    expect(app.shows("label:递茶")).toBe(true);
  }
  running = false;
  stream = "";
  await app.host.send("agentChanged");
  await app.waitFor("今天花了 20 元");
  expect(app.count("label:递茶")).toBe(1);
  expect(sent(app, "thumbnail")).toEqual([{ op: "thumbnail", id: "递茶", sticker: true, full: false }]);
  sticker = "收到";
  await app.host.send("agentChanged");
  await app.waitFor("label:收到");
  expect(app.shows("label:递茶")).toBe(false);
  expect(sent(app, "thumbnail").map(m => m.id)).toEqual(["递茶", "收到"]);
});

test("助手刷新相同内容不重建历史卡片，内容变化后按最新顺序打开", async () => {
  const base = { images: [], documents: [], drafts: [], sources: [], details: [], reports: [], parts: [] };
  let stream = "正在";
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "detail") return [];
    if (msg.op !== "state") return;
    const order = stream === "正在" ? ["餐饮", "交通"] : ["交通", "餐饮"];
    const messages = [
      { ...base, id: "q", role: "user", text: "汇总", documents: [{ id: "doc", name: "账单.csv", local: true }] },
      { ...base, id: "a", role: "assistant", text: "上月支出",
        details: order.map(name => ({ title: name + "明细", amount: 100, count: 1 })),
        reports: [{ title: "月报", format: "CSV", count: 2, preview: order.join("、") }],
        sources: order.map(name => ({ title: name + "来源", url: "https://example.org/" + name })) },
      { ...base, id: "next", role: "user", text: "本月呢？" },
    ];
    return { id: "c", ready: true, running: true, stream, total: messages.length, messages, images: [], documents: [],
      drafts: [], suggestions: [{ name: "月度复盘", url: "https://example.org/review" }] };
  } });
  await app.setViewport(390, 1400);
  await app.press("六分仪助手");
  await app.waitFor("餐饮、交通");
  const mounted = app.workCounts().mountItems;
  await app.host.send("agentChanged");
  expect(app.workCounts().mountItems).toBe(mounted);
  stream = "正在汇总";
  await app.host.send("agentChanged");
  await app.waitFor("交通、餐饮");
  await app.press("餐饮来源");
  await app.press("作为附件");
  await app.press("餐饮明细");
  expect(sent(app, "source")).toEqual([{ op: "source", id: "a", index: 1 }]);
  expect(sent(app, "report")).toEqual([{ op: "report", id: "a", index: 0, attach: true }]);
  expect(sent(app, "detail")).toEqual([{ op: "detail", id: "a", index: 1 }]);
});

test("增量思考、正文和最终消息只更新对应内容，已显示的贴纸只加载一次", async () => {
  const base = { images: [], documents: [], drafts: [], sources: [], details: [], reports: [], parts: [] };
  const history = { ...base, id: "old", role: "assistant", text: "休息一下", parts: [{ text: "休息一下" }, { sticker: "递茶" }] };
  const step = { id: "step", reasoning: "先按月" };
  const process = { id: "run", thinking: true, elapsed: 120, steps: [step] };
  const question = { ...base, id: "q", role: "user", text: "本月呢？", process };
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "thumbnail") return "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
    if (msg.op === "state") return { id: "c", revision: 1, ready: true, running: true, runId: "run", activity: "正在思考",
      total: 2, messages: [history, question], stream: "", images: [], documents: [], drafts: [], suggestions: [] };
  } });
  await app.setViewport(390, 1040);
  await app.press("六分仪助手");
  await app.waitFor("label:递茶");
  const send = (revision: number, change: object) => app.host.send("agentDelta", { id: "c", revision, ...change });
  const tool = { id: "tool", tool: "query_ledger", summary: "共两笔", elapsed: 180 };
  await send(2, { process: { ...process, messageId: "q", elapsed: 300, steps: [{ id: "step", append: "汇总" }, tool] } });
  await app.waitFor("先按月汇总");
  expect(app.shows("共两笔")).toBe(true);
  await send(3, { append: "本月**餐饮" });
  await app.waitFor("本月餐饮");
  await send(3, { append: "重复" });
  await send(4, { append: "**合计 20 元。", process: { ...process, messageId: "q", elapsed: 560, steps: [] } });
  await app.waitFor("本月餐饮合计 20 元。");
  expect(app.shows("先按月汇总")).toBe(true);
  await send(5, { stream: "重新核对中" });
  await app.waitFor("重新核对中");
  const answer = { ...base, id: "a", role: "assistant", text: "餐饮共 20 元。", parts: [{ text: "餐饮共 20 元。" }],
    process: { ...process, steps: [{ ...step, reasoning: "先按月汇总" }, tool] } };
  await send(6, { fields: { running: false, total: 3 }, order: ["old", "q", "a"],
    stream: "", messages: [{ ...question, process: null }, answer] });
  await app.waitFor("餐饮共 20 元。");
  expect(app.shows("重新核对中")).toBe(false);
  expect(app.count("process-run")).toBe(1);
  expect(app.shows("id:message-a >> text:先按月汇总")).toBe(true);
  expect(sent(app, "thumbnail").length).toBe(1);
  expect(sent(app, "state").map(msg => msg.watch)).toEqual([true]);
});

test("增量漏包时重读对话，切换后丢弃迟到的旧回复并清除待确认请求", async () => {
  let id = "first", revision = 1, stream = "上一次";
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "state") return { id, revision, stream, ready: true, running: true, total: 0, images: [],
      documents: [], drafts: [], suggestions: [], messages: [] };
  } });
  await app.press("六分仪助手");
  await app.waitFor(stream);
  revision = 4;
  stream = "已恢复的正文";
  await app.host.send("agentDelta", { id, revision: 3, append: "缺少开头" });
  await app.waitFor(stream);
  expect(sent(app, "state").length).toBe(2);
  await app.host.send("agentDelta", { id, revision: 5, fields: { approval: { id: "approval", title: "需要授权", text: "读取文件" } } });
  await app.waitFor("仅允许这次");
  await app.host.send("agentDelta", { id, revision: 6, fields: { approval: null } });
  expect(app.shows("仅允许这次")).toBe(false);
  id = "second";
  revision = 7;
  stream = "新对话";
  await app.host.send("agentChanged");
  await app.waitFor(stream);
  await app.host.send("agentDelta", { id: "first", revision: 6, append: "旧内容" });
  await app.host.send("agentDelta", { id, revision: 8, append: "继续" });
  await app.waitFor("新对话继续");
  expect(sent(app, "state").length).toBe(3);
  expect(sent(app, "approve").length).toBe(0);
});

test("长对话只挂载附近的消息，向上读、流式追加和加载旧消息时保留阅读位置", async () => {
  const base = { role: "assistant", images: [], documents: [], drafts: [], sources: [], details: [], reports: [] };
  const messages = Array.from({ length: 100 }, (_, i) => ({ ...base, id: "m" + i, text: "答复 " + i, parts: [{ text: "答复 " + i }] }));
  let revision = 0, stream = "今天";
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "state") return { id: "c", ready: true, running: true, revision: ++revision, total: messages.length,
      images: [], documents: [], drafts: [], suggestions: [], messages: messages.slice(-Number(msg.limit)), stream };
  } });
  await app.setViewport(360, 640);
  await app.press("六分仪助手");
  await app.waitFor("答复 99");
  expect(app.count("label:复制") < 40).toBe(true);
  expect(app.shows("message-m60")).toBe(false);
  await app.scroll("chat", -580);
  await app.waitFor("回到底部");
  const y = app.layout("message-m93")!.y;
  const append = "的收入是 123 元。".repeat(40);
  stream += append;
  await app.host.send("agentDelta", { id: "c", revision: ++revision, append });
  expect(app.layout("message-m93")!.y).toBe(y);
  await app.wheel("chat", { y: -7000 });
  const first = app.layout("message-m60")!.y;
  await app.press("更早的消息");
  expect(sent(app, "state").map(msg => msg.limit)).toEqual([40, 80]);
  expect(app.layout("message-m60")!.y).toBe(first);
  await app.wheel("chat", { y: -7000 });
  await app.waitFor("答复 20");
  await app.press("id:message-m20 >> label:朗读");
  expect(sent(app, "speech")).toEqual([{ op: "speech", id: "m20" }]);
  await app.press("回到底部");
  expect(app.shows("回到底部")).toBe(false);
  expect(app.layout(stream)!.y + app.layout(stream)!.height <= app.layout("composer-surface")!.y).toBe(true);
});

test("长对话切换到等长对话时从末条开始，不沿用上一段对话的滚动位置", async () => {
  const base = { role: "assistant", images: [], documents: [], drafts: [], sources: [], details: [], reports: [] };
  let id = "甲", revision = 0;
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "state") return { id, ready: true, running: false, revision: ++revision, total: 40,
      images: [], documents: [], drafts: [], suggestions: [], messages: Array.from({ length: 40 }, (_, i) => ({ ...base,
        id: id + i, text: id + i, parts: [{ text: id + i }] })), stream: "" };
  } });
  await app.setViewport(360, 640);
  await app.press("六分仪助手");
  await app.waitFor("甲39");
  const bottom = app.layout("甲39")!.y;
  await app.scroll("chat", -500);
  expect(app.shows("回到底部")).toBe(true);
  id = "乙";
  await app.host.send("agentChanged");
  await app.waitFor("乙39");
  expect(app.layout("乙39")!.y).toBe(bottom);
  expect(app.shows("回到底部")).toBe(false);
});

test("读取对话期间缓存增量，只回放快照之后的新文字并持续跟随", async () => {
  let finish: (() => void) | undefined;
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "state") return new Promise(resolve => {
      finish = () => resolve({ id: "c", revision: 2, ready: true, running: true, total: 0,
        images: [], documents: [], drafts: [], suggestions: [], messages: [], stream: "摘要" });
    });
  } });
  await app.setViewport(360, 640);
  await app.press("六分仪助手");
  await app.waitUntil(() => !!finish);
  await app.host.send("agentDelta", { id: "c", revision: 2, append: "快照已含" });
  await app.host.send("agentDelta", { id: "c", revision: 3, append: "如下" });
  finish!();
  await app.waitFor("摘要如下");
  const more = "早餐和午餐共 28 元。".repeat(80);
  await app.host.send("agentDelta", { id: "c", revision: 4, append: more });
  const text = app.layout("摘要如下" + more)!;
  const composer = app.layout("composer-surface")!;
  expect(text.y < 0 && text.y + text.height <= composer.y).toBe(true);
  expect(app.shows("回到底部")).toBe(false);
  expect(sent(app, "state").length).toBe(1);
});

test("助手在后台完成且没有后续增量时，回到前台补齐最终消息", async () => {
  const answer = { id: "a", role: "assistant", text: "后台汇总完成", parts: [{ text: "后台汇总完成" }],
    images: [], documents: [], drafts: [], sources: [], details: [], reports: [] };
  let running = true;
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op === "state") return { id: "c", ready: true, running, revision: running ? 1 : 3, total: running ? 0 : 1,
      images: [], documents: [], drafts: [], suggestions: [], messages: running ? [] : [answer], stream: running ? "正在汇总" : "" };
  } });
  await app.press("六分仪助手");
  await app.waitFor("正在汇总");
  await app.setLifecycle("background");
  running = false;
  await app.setLifecycle("active");
  await app.waitFor("后台汇总完成");
  expect(app.shows("正在汇总")).toBe(false);
  await app.setLifecycle("background");
  await app.setLifecycle("active");
  expect(sent(app, "state").length).toBe(2);
});

test("手动展开很长的思考内容时保留开头，收起后继续跟随末条消息", async () => {
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "preferences") return { configured: true, models: [] };
    if (msg.op !== "state") return;
    const steps = (msg.expanded as Record<string, boolean>).turn ?
      [{ id: "long", reasoning: "先按日期汇总。\n".repeat(50) }] : null;
    return { id: "long", ready: true, total: 1, running: false, images: [], documents: [], drafts: [], suggestions: [],
      messages: [{ id: "a", text: "已完成统计。", role: "assistant", parts: [{ text: "已完成统计。" }],
        images: [], documents: [], drafts: [], sources: [], details: [], reports: [],
        process: { id: "turn", thinking: true, elapsed: 1250, steps } }] };
  } });
  await app.setViewport(360, 640);
  await app.press("六分仪助手");
  await app.waitFor("process-turn");
  const top = app.layout("process-turn")!.y;
  await app.press("process-turn");
  expect(app.layout("process-turn")!.y).toBe(top);
  expect(app.shows("回到底部")).toBe(true);
  await app.press("process-turn");
  expect(app.shows("回到底部")).toBe(false);
  expect(app.shows("已完成统计。")).toBe(true);
});

test("引用单独预览，取消编辑恢复引文和追问，发送时才合并原文", async () => {
  const base = { images: [], documents: [], parts: [], drafts: [], sources: [], details: [], reports: [] };
  const state = { id: "first", ready: true, running: false, total: 2, drafts: [], documents: [], images: [],
    lastUser: "q", messages: [{ ...base, id: "q", role: "user", text: "查账" },
      { ...base, id: "a", role: "assistant", text: "餐饮 200\n交通 100" }], stream: "", suggestions: [], input: "与上月比呢" };
  const app = await android({ agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, servers: [], skills: [] };
  } });
  await app.press("六分仪助手");
  await app.waitFor("引用");
  for (const action of ["复制", "编辑重发", "引用", "朗读"]) {
    expect(app.count("role:button[" + action + "]")).toBe(action === "复制" ? 2 : 1);
    expect(app.texts().includes(action)).toBe(false);
  }
  await app.press("引用");
  const draft = "> 餐饮 200\n> 交通 100\n\n与上月比呢";
  await app.waitFor("取消引用");
  expect(app.value("composer")).toBe("与上月比呢");
  expect(app.texts("quote-preview")[0].includes("餐饮 200 交通 100")).toBe(true);
  expect(app.layout("quote-preview")!.y < app.layout("composer")!.y).toBe(true);
  await app.press("取消引用");
  expect(app.shows("quote-preview")).toBe(false);
  expect(app.value("composer")).toBe("与上月比呢");
  await app.press("引用");
  await app.press("编辑重发");
  expect(app.shows("quote-preview")).toBe(false);
  expect(app.value("composer")).toBe("查账");
  await app.type("composer", "本月");
  await app.press("取消编辑");
  expect(app.shows("quote-preview")).toBe(true);
  expect(app.value("composer")).toBe("与上月比呢");
  expect(sent(app, "send").length).toBe(0);
  await app.press("发送");
  expect(sent(app, "send")[0].text).toBe(draft);
  await app.host.send("agentAccepted", draft);
  expect(app.value("composer")).toBe("");
  expect(app.shows("quote-preview")).toBe(false);
});

test("历史引用与恢复的草稿分开显示原文和追问，重新编辑也不露出标记", async () => {
  const quote = "> **本月**餐饮\n> \n> 预算还剩 200 元。\n\n";
  const state = { id: "quoted", ready: true, running: false, total: 1, drafts: [], documents: [], images: [],
    lastUser: "q", messages: [{ id: "q", role: "user", text: quote + "每天还有多少？", images: [], documents: [],
      parts: [], drafts: [], sources: [], details: [], reports: [] }], suggestions: [], input: quote + "加上交通呢？" };
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, models: [] };
  } });
  await app.press("六分仪助手");
  await app.waitFor("quoted-message");
  expect(app.shows("每天还有多少？")).toBe(true);
  expect(app.value("composer")).toBe("加上交通呢？");
  expect(app.texts("quoted-message")).toEqual(app.texts("quote-preview"));
  expect(app.texts().some(t => t.includes("> ") || t.includes("**"))).toBe(false);
  await app.press("编辑重发");
  expect(app.value("composer")).toBe("每天还有多少？");
  await app.press("取消引用");
  await app.press("发送");
  expect(sent(app, "send")[0].text).toBe("每天还有多少？");
  await app.host.send("agentAccepted", "每天还有多少？");
  expect(app.value("composer")).toBe("加上交通呢？");
  expect(app.shows("quote-preview")).toBe(true);
  await app.press("id:quote-preview >> label:查看引用");
  await app.waitFor("编辑引用");
  await app.press("编辑引用");
  expect(app.value("引文")).toBe("**本月**餐饮\n\n预算还剩 200 元。");
  await app.clear("引文");
  await app.type("引文", "预算还剩 200 元。");
  await app.press("保存引用");
  await app.waitFor("quote-preview");
  expect(app.value("composer")).toBe("加上交通呢？");
  expect(app.texts("quote-preview")[0].includes("本月")).toBe(false);
  expect(app.texts("quoted-message")[0].includes("本月")).toBe(true);
  await app.press("发送");
  expect(sent(app, "send")[1].text).toBe("> 预算还剩 200 元。\n\n加上交通呢？");
});

test("消息能滑过顶栏和输入栏背后，键盘和引用展开也不遮住末条操作", async () => {
  const messages = Array.from({ length: 8 }, (_, i) => ({ id: "m" + i, role: "assistant", text: "答复 " + i,
    parts: [{ text: "答复 " + i }], images: [], documents: [], drafts: [], sources: [], details: [], reports: [] }));
  const state = { id: "scroll", ready: true, running: false, total: messages.length, drafts: [], documents: [], images: [],
    messages, suggestions: [], input: "" };
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, model: "deepseek-flash", models: ["deepseek-flash"] };
  } });
  await app.setViewport(360, 800);
  await app.press("六分仪助手");
  await app.waitFor("答复 7");
  const check = () => {
    const chat = app.layout("chat")!, bar = app.layout("composer-surface")!, last = app.layout("id:chat >> text:答复 7")!;
    const actions = app.layout("header-actions")!;
    expect(chat.y <= actions.y).toBe(true);
    expect(chat.y + chat.height >= bar.y + bar.height).toBe(true);
    expect(last.y >= actions.y + actions.height).toBe(true);
    expect(last.y + last.height + 44 <= bar.y).toBe(true);
  };
  check();
  await app.type("composer", "对比上周");
  await app.setKeyboardHeight(300);
  check();
  await app.press("引用 >> nth=7");
  await app.waitFor("quote-preview");
  check();
  await app.type("composer", "\n再按周汇总");
  check();
  await app.setKeyboardHeight(0);
  check();
  expect(app.shows("回到底部")).toBe(false);
});

test("助手顶栏下出现重试提示时，消息列表让出空间并在恢复后重新铺满", async () => {
  let fail = false;
  const app = await android({ reducedMotion: true, read: () => {
    if (fail) throw new Error("账本读取失败");
    return blankBook();
  }, agent: msg => {
    if (msg.op === "preferences") return { configured: false, model: "", models: [] };
    if (msg.op === "state") return { id: "retry", ready: true, total: 0, images: [], documents: [], messages: [],
      drafts: [], suggestions: [], running: false, input: "" };
  } });
  await app.press("六分仪助手");
  await app.waitFor("本机查账与记账");
  const origin = app.layout("chat")!.y;
  fail = true;
  await app.host.send("changed");
  await app.waitFor("账本读取失败");
  const buttons = app.layout("header-actions")!, retry = app.layout("重试")!;
  expect(retry.y >= buttons.y + buttons.height).toBe(true);
  expect(app.layout("chat")!.y >= retry.y + retry.height).toBe(true);
  fail = false;
  await app.press("重试");
  await app.waitUntil(() => !app.shows("重试"));
  expect(app.layout("chat")!.y).toBe(origin);
});

test("窄屏带引用输入多行追问时，输入栏不盖住标题且能切换模型", async () => {
  const state = { id: "small", ready: true, running: false, total: 1, drafts: [], documents: [], images: [],
    messages: [{ id: "a", role: "assistant", text: "上个月的账单", parts: [{ text: "上个月的账单" }], images: [],
      documents: [], drafts: [], sources: [], details: [], reports: [] }], suggestions: [], input: "" };
  const app = await android({ reducedMotion: true, agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return { configured: true, model: "deepseek-v4-pro", models: ["deepseek-flash", "deepseek-v4-pro"] };
  } });
  await app.setViewport(320, 640);
  await app.press("六分仪助手");
  await app.waitFor("引用");
  const header = app.layout("header-actions")!;
  expect(app.layout("id:chat >> text:上个月的账单")!.y > header.y + header.height).toBe(true);
  await app.press("引用");
  await app.setKeyboardHeight(320);
  const lines = "一\n二\n三\n四\n五\n六";
  await app.type("composer", lines);
  const bar = app.layout("composer-surface")!, chat = app.layout("chat")!;
  expect(bar.y >= header.y + header.height + 24 && bar.y + bar.height <= chat.y + chat.height).toBe(true);
  expect(app.layout("model-chevron")!.width > 0).toBe(true);
  await app.press("切换模型");
  await app.waitFor("选择模型");
  await app.back();
  expect(app.value("composer")).toBe(lines);
  expect(app.shows("取消引用")).toBe(true);
});

test("助手清空搜索后忽略迟到的搜索结果", async () => {
  const item = { id: "first", title: "全部对话中的记录", time: now, preview: "记录" };
  let finish: (() => void) | undefined;
  const app = await android({ agent: msg => {
    if (msg.op === "state") return { id: "first", ready: true, running: false, total: 0, drafts: [],
      documents: [], images: [], messages: [], stream: "", suggestions: [], input: "" };
    if (msg.op === "preferences") return { configured: true, servers: [], skills: [] };
    if (msg.op === "history") return msg.query ? new Promise(resolve => {
      finish = () => resolve([{ ...item, title: "过期结果" }]);
    }) : [item];
  } });
  await app.press("六分仪助手");
  await app.press("历史对话");
  await app.waitFor(item.title);
  await app.type("搜索对话", "旧关键词");
  await app.waitUntil(() => !!finish);
  await app.press("清空搜索");
  await app.waitFor(item.title);
  finish!();
  await app.press("管理");
  await app.waitFor("重命名");
  expect(app.shows(item.title)).toBe(true);
  expect(app.shows("过期结果")).toBe(false);
});

test("单条历史也能搜索正文、置顶、改名、归档和恢复", async () => {
  const item = { id: "one", title: "上月账本", time: now, preview: "记录", pinned: false, archived: false };
  const app = await android({ agent: msg => {
    if (msg.op === "state") return { id: "one", ready: true, running: false, total: 0, drafts: [],
      documents: [], images: [], messages: [], stream: "", suggestions: [], input: "" };
    if (msg.op === "preferences") return { configured: true, servers: [], skills: [] };
    if (msg.op === "history") return [{ ...item, preview: msg.query === "咖啡" ? "早上的咖啡" : "记录" }];
    if (msg.op === "pin") item.pinned = !!msg.enabled;
    if (msg.op === "archive") item.archived = !!msg.enabled;
    if (msg.op === "rename") item.title = String(msg.title);
  } });
  await app.press("六分仪助手");
  await app.press("历史对话");
  await app.waitFor("上月账本");
  await app.press("管理");
  await app.press("置顶");
  await app.waitFor("管理");
  await app.press("管理");
  await app.waitFor("取消置顶");
  await app.press("重命名");
  await app.clear("对话名称");
  await app.type("对话名称", "旅行开销");
  await app.press("保存名称");
  await app.waitFor("旅行开销");
  await app.press("管理");
  await app.press("归档");
  await app.waitFor("还没有历史对话");
  await app.type("搜索对话", "咖啡");
  await app.waitFor("旅行开销");
  expect(sent(app, "history").at(-1)?.query).toBe("咖啡");
  await app.press("清空搜索");
  await app.press("已归档");
  await app.waitFor("管理");
  await app.press("管理");
  await app.press("取消归档");
  await app.waitFor("还没有归档对话");
  expect(sent(app, "archive")).toEqual([{ op: "archive", id: "one", enabled: true }, { op: "archive", id: "one", enabled: false }]);
  expect(sent(app, "open").length).toBe(0);
});

test("回复中切换下一个模型，追加指令和排队发送都不会中断或批准工具", async () => {
  const config = { configured: true, model: "deepseek-flash", models: ["deepseek-flash", "deepseek-v4-pro"],
    servers: [], skills: [] };
  const queue: { id: string; text: string; model: string; active: boolean; steer: boolean }[] = [];
  const state = { id: "conversation", runId: "run", ready: true, running: true, total: 1, drafts: [],
    activeModel: "deepseek-flash", queue, images: [], documents: [], stream: "", suggestions: [], input: "",
    messages: [], approval: { id: "approval", title: "远程工具", text: "需要授权" } };
  const app = await android({ agent: msg => {
    if (msg.op === "state") return state;
    if (msg.op === "preferences") return config;
    if (msg.op === "selectModel") { config.model = String(msg.model); return config; }
    if (msg.op === "send") queue.push({ id: "item-" + queue.length, text: String(msg.text), active: true,
      model: msg.mode === "steer" ? state.activeModel : config.model, steer: msg.mode === "steer" });
    if (msg.op === "removeQueued") queue.splice(queue.findIndex(item => item.id === msg.id), 1);
  } });
  await app.press("六分仪助手");
  await app.waitFor("仅允许这次");
  await app.type("composer", "");
  await app.waitFor("切换模型");
  await app.press("切换模型");
  await app.waitFor("deepseek-v4-pro");
  await app.press("deepseek-v4-pro");
  await app.waitFor("停止任务");
  expect(sent(app, "selectModel")).toEqual([{ op: "selectModel", model: "deepseek-v4-pro" }]);
  await app.type("composer", "排除房租");
  await app.press("追加指令");
  expect(sent(app, "send")[0]).toEqual({ op: "send", id: "conversation", mode: "steer", text: "排除房租", runId: "run" });
  await app.host.send("agentAccepted", "排除房租");
  await app.host.send("agentChanged");
  await app.type("composer", "下月预算");
  await app.press("排队发送");
  expect(sent(app, "send")[1]).toEqual({ op: "send", id: "conversation", mode: "queue", text: "下月预算", runId: "run" });
  await app.host.send("agentAccepted", "下月预算");
  await app.host.send("agentChanged");
  await app.waitFor("队列 · 2");
  await app.press("队列 · 2");
  await app.waitFor("待追加 · deepseek-flash");
  await app.waitFor("排队中 · deepseek-v4-pro");
  await app.press("移出队列 · 排除房租");
  await app.host.send("agentChanged");
  await app.waitFor("收起 · 1");
  expect(sent(app, "removeQueued")[0].id).toBe("item-0");
  state.running = false;
  queue[0].active = false;
  await app.host.send("agentChanged");
  await app.waitFor("按顺序继续发送");
  await app.press("按顺序继续发送");
  expect(sent(app, "resumeQueue")[0].id).toBe("item-1");
  expect(sent(app, "stop").length).toBe(0);
  expect(sent(app, "approve").length).toBe(0);
});

test("助手只能在点按后批准当前请求，查看对话不会自动授权", async () => {
  const state = { id: "first", running: true, ready: true, total: 1, drafts: [], documents: [], images: [],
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
