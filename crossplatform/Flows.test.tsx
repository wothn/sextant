import { expect, open, test, type App } from "nsh/test";
import { quickDraft } from "./src/quick";
import { checkFilter, effectiveBudgets } from "./src/insights";
import { chargeForecast, dailyBudget, dayText, parseTime, nextCharge, monthly } from "./src/dates";
import { emptyFilter, type Category, type Plan } from "./src/model";

const memory = "./tests/Memory.tsx";

function transactionText(app: App, note: string) {
  return app.texts().find(text => text.endsWith(" · 微信 · " + note));
}

async function record(app: App, note: string, amount: string) {
  await app.waitFor("记一笔");
  await app.press("记一笔");
  await app.type("amount", amount);
  await app.type("note", note);
  await app.press("id:entry-sheet >> 餐饮");
  await app.press("保存");
  await app.waitUntil(() => !!transactionText(app, note));
}

test("离线助手只产生明确金额的草稿", () => {
  expect(quickDraft("午餐 26.50", [])).toEqual({ description: "午餐", type: "expense", amountCents: 2650, categoryId: null });
  expect(quickDraft("收入 稿费 ３０．１元", [])?.amountCents).toBe(3010);
  expect(quickDraft("转账 20 现金", [])?.type).toBe("transfer");
  for (const invalid of ["10.999", "午餐 1.234", "-20 午饭", "午饭0", "买水4咖啡10", "午餐1e5", "输入文字"]) {
    expect(quickDraft(invalid, [])).toBe(null);
  }
});

test("商户规则优先，停用分类和不明确的分类不可自动选中", () => {
  const meal: Category = { id: "meal", name: "日常用餐", color: 0, type: "expense", parentCategoryId: null,
    includeInSpending: true, isActive: true, isBuiltIn: true, createdAt: 1 };
  const custom = { ...meal, id: "custom", name: "家庭消费" };
  const rules = [{ merchantKey: "晚餐", merchantName: "晚餐", categoryId: "custom" }];
  expect(quickDraft("晚餐 32.5", [meal, custom], rules)?.categoryId).toBe("custom");
  expect(quickDraft("晚餐 32.5", [meal, { ...custom, isActive: false }], rules)?.categoryId).toBe("meal");
  expect(quickDraft("晚餐 32.5", [meal, { ...meal, id: "other" }])?.categoryId).toBe(null);
  expect(quickDraft("转账 32.5 晚餐", [meal, custom], rules)?.categoryId).toBe(null);
});

test("预算继承、当月例外和停用互不覆盖", () => {
  const jan = new Date(2026, 0, 1).getTime(), feb = new Date(2026, 1, 1).getTime(), mar = new Date(2026, 2, 1).getTime();
  const rules = [
    { categoryId: "", startMonth: feb, amountCents: 9000, onlyThisMonth: true },
    { categoryId: "", startMonth: jan, amountCents: 8000, onlyThisMonth: false },
    { categoryId: "a", startMonth: jan, amountCents: 6500, onlyThisMonth: false },
    { categoryId: "a", startMonth: feb, amountCents: 0, onlyThisMonth: true },
  ];
  expect(effectiveBudgets(rules, feb).map(b => b.amountCents)).toEqual([9000]);
  expect(effectiveBudgets(rules, mar).map(b => b.amountCents)).toEqual([8000, 6500]);
  expect(effectiveBudgets(rules, jan - 1).length).toBe(0);
});

test("月末扣费保留首日、结束日不再扣费，筛选阻止无效时间和金额", () => {
  const plan: Plan = { id: "one", name: "房租", amountCents: 1999, cycle: "monthly", categoryId: null,
    paymentMethodId: null, customDays: null, anchorDate: parseTime("2024-01-31")!, endedAt: null,
    note: "", isActive: true, createdAt: 1, updatedAt: 1 };
  expect(parseTime("2026-02-29")).toBe(null);
  expect(dayText(nextCharge(plan, parseTime("2024-02-01")!)!)).toBe("2024-02-29");
  expect(dayText(nextCharge(plan, parseTime("2024-03-01")!)!)).toBe("2024-03-31");
  expect(nextCharge({ ...plan, endedAt: parseTime("2024-03-31") }, parseTime("2024-03-02")!)).toBe(null);
  expect(nextCharge({ ...plan, isActive: false }, plan.anchorDate)).toBe(null);
  expect(monthly({ ...plan, cycle: "yearly" })).toBe(167);
  expect(checkFilter({ ...emptyFilter(), min: "10", max: "9.99" })).toBe("最低金额不能超过最高金额");
  expect(checkFilter({ ...emptyFilter(), from: "2026-04-30", to: "2026-04-01" })).toBe("开始日期不能晚于结束日期");
});

test("未来 30 天包含今天和重复扣款，按本地日期合计并排除停止日", () => {
  const today = parseTime("2024-01-31")!;
  const plan: Plan = { id: "rent", name: "房租", amountCents: 10000, cycle: "monthly", categoryId: null,
    paymentMethodId: null, customDays: null, anchorDate: today, endedAt: null, note: "",
    isActive: true, createdAt: 1, updatedAt: 1 };
  const result = chargeForecast([plan, { ...plan, id: "lunch", amountCents: 200, cycle: "weekly",
    endedAt: parseTime("2024-02-14", "12:30")! }, { ...plan, isActive: false },
    { ...plan, anchorDate: parseTime("2024-03-01")! }], today);
  expect(result.days.length).toBe(30);
  expect(result.days[0].items.length).toBe(2);
  expect(result.days[7].amount).toBe(200);
  expect(result.days[14].amount).toBe(0);
  expect(result.days[29].amount).toBe(10000);
  expect(result.total).toBe(20400);
  expect(result.count).toBe(4);
  expect(dailyBudget(today, today, 320)).toEqual({ days: 1, cents: 320 });
  expect(dailyBudget(parseTime("2024-02-01")!, today, 3000)).toEqual({ days: 29, cents: 103 });
  expect(dailyBudget(today, today, -100)?.cents).toBe(0);
  expect(dailyBudget(today, parseTime("2024-02-01")!, 100)).toBe(null);
});

test("编辑和删除原流水，撤销后恢复修改后的分值", async () => {
  const app = await open(memory);
  await record(app, "牛肉面", "18");
  await app.press(transactionText(app, "牛肉面")!);
  await app.clear("amount");
  await app.type("amount", "19.50");
  await app.press("保存");
  await app.waitFor("¥19.50");
  await app.press(transactionText(app, "牛肉面")!);
  await app.scroll("page-body", 380);
  await app.press("删除流水");
  await app.press("确认删除");
  await app.waitFor("撤销删除");
  await app.press("撤销删除");
  await app.waitUntil(() => !!transactionText(app, "牛肉面"));
  expect(app.texts()).toContain("¥19.50");
});
test("从分类选择返回保留输入，关闭新增面板直接丢弃，再打开为空", async () => {
  const app = await open(memory);
  await app.waitFor("记一笔");
  await app.press("记一笔");
  await app.type("amount", "12.34");
  await app.press("分类");
  await app.back();
  expect(app.value("amount")).toBe("12.34");
  await app.back();
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.shows("放弃这笔记录？")).toBe(false);
  await app.press("记一笔");
  expect(app.value("amount")).toBe("");
  await app.type("note", "不保存");
  await app.press("返回");
  await app.waitUntil(() => !app.layout("entry-sheet"));
  expect(app.shows("放弃这笔记录？")).toBe(false);
  await app.waitFor("这个月还没有记录");
});
test("按备注筛选、清除和分析下钻", async () => {
  const app = await open(memory);
  await record(app, "午餐", "10");
  await record(app, "宵夜", "22");
  await app.press("筛选");
  await app.type("query", "午餐");
  await app.press("应用筛选");
  await app.waitFor("筛选结果");
  expect(!!transactionText(app, "午餐")).toBe(true);
  expect(!!transactionText(app, "宵夜")).toBe(false);
  await app.press("清除");
  await app.waitUntil(() => !!transactionText(app, "宵夜"));
  await app.press("分析");
  await app.waitFor("查看流水");
  expect(app.texts()).toContain("¥32.00");
  await app.press("查看流水");
  await app.waitFor("2 笔");
  const notes = app.texts().filter(text => text.includes(" · 微信 · ")).map(text => text.split(" · ").pop());
  expect(notes).toEqual(["宵夜", "午餐"]);
  await app.back();
  await app.press("年");
  expect(app.texts()).toContain("¥32.00");
});
test("新增分类和支付来源，可从记账页选择", async () => {
  const app = await open(memory);
  await app.waitFor("设置");
  await app.press("设置");
  await app.press("分类管理");
  await app.press("新增分类");
  await app.type("category-name", "短途出游");
  await app.press("保存");
  await app.waitFor("分类管理");
  await app.back();
  await app.press("支付来源");
  await app.press("新增来源");
  await app.type("payment-name", "零钱罐");
  await app.press("保存");
  await app.waitFor("零钱罐");
  await app.back();
  await app.press("记一笔");
  await app.press("分类");
  await app.type("搜索选项", "短途出游");
  await app.press("短途出游");
  await app.press("id:entry-sheet >> 支付来源");
  await app.press("零钱罐");
  await app.type("amount", "9.9");
  await app.press("保存");
  await app.waitFor("设置");
  await app.press("概览");
  await app.waitFor("短途出游");
  expect(app.texts().some(x => x.includes("零钱罐"))).toBe(true);
});
test("新增周期计划，在计划中停用和恢复", async () => {
  const app = await open(memory);
  await app.waitFor("计划");
  await app.press("计划");
  await app.press("周期支出");
  await app.press("新增周期支出");
  await app.type("plan-name", "健身会员");
  await app.type("amount", "39");
  await app.scroll("page-body", 620);
  await app.press("保存");
  await app.waitFor("健身会员");
  expect(app.texts()).toContain("¥39.00");
  await app.press("查看扣费安排");
  await app.waitFor("30 天扣费安排");
  expect(app.texts()).toContain("健身会员");
  await app.back();
  await app.press("健身会员");
  await app.scroll("page-body", 650);
  await app.press("启用计划");
  await app.press("保存");
  await app.waitFor("健身会员");
  expect(app.texts()).toContain("¥0.00");
  await app.press("健身会员");
  await app.scroll("page-body", 650);
  await app.press("启用计划");
  await app.press("保存");
  await app.waitFor("健身会员");
  expect(app.texts()).toContain("¥39.00");
});
test("未接入云服务时生成草稿，保存之前不入账", async () => {
  const app = await open(memory);
  await app.waitFor("六分仪助手");
  await app.press("六分仪助手");
  await app.type("一句话记账", "早餐 12.5");
  await app.press("生成草稿");
  expect(app.value("amount")).toBe("12.50");
  expect(app.value("note")).toBe("早餐");
  expect(app.texts()).toContain("餐饮 · 日常用餐");
  await app.back();
  expect(app.value("一句话记账")).toBe("早餐 12.5");
  await app.press("生成草稿");
  await app.press("保存");
  await app.waitFor("1 笔");
  expect(app.value("一句话记账")).toBe("");
  await app.back();
  await app.waitUntil(() => !!transactionText(app, "早餐"));
  expect(app.texts()).toContain("日常用餐");
});
