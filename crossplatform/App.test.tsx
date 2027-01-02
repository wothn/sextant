import { expect, open, test } from "nsh/test";
import { parseCents, period, totals, money } from "./src/domain";

test("金额使用整数分", () => {
  expect(parseCents("0.29")).toBe(29);
  expect(parseCents("12.3")).toBe(1230);
  expect(parseCents("1.001")).toBe(null);
  expect(parseCents("-1")).toBe(null);
  expect(parseCents("1e2")).toBe(null);
  expect(parseCents("1000000000")).toBe(null);
  expect(money(-5)).toBe("−¥0.05");
  for (let cents = 0; cents < 10000; cents++) {
    if (parseCents(money(cents).slice(1)) !== cents) throw new Error("金额往返失败 " + cents);
  }
});

test("年末与闰月按当地日历切换", () => {
  expect(period(new Date(2026, 11, 31).getTime()).end).toBe(new Date(2027, 0, 1).getTime());
  expect(period(new Date(2024, 1, 28).getTime()).tomorrow).toBe(new Date(2024, 1, 29).getTime());
});

test("转账、上月与明日不计入今日支出", () => {
  const time = new Date(2026, 0, 1).getTime();
  expect(totals([
    { time, kind: "expense", cents: 20 },
    { time, kind: "transfer", cents: 700 },
    { time, kind: "income", cents: 310 },
    { time: time - 1, kind: "expense", cents: 900 },
    { time: new Date(2026, 0, 2).getTime(), kind: "expense", cents: 80 },
  ], time)).toEqual({ expense: 100, income: 310, daily: 20 });
});

test("设置预算、记账、刷新与撤销", async () => {
  const app = await open("./tests/Memory.tsx");
  await app.waitFor("设置预算");
  await app.press("设置预算");
  await app.type("amount", "100");
  await app.press("保存");
  await app.waitFor("记一笔");
  await app.press("记一笔");
  await app.press("保存");
  expect(app.texts()).toContain("请输入有效金额，最多两位小数");
  await app.type("amount", "26.50");
  await app.type("note", "午餐");
  await app.press("保存");
  await app.waitFor("午餐");
  expect(app.texts()).toContain("预算剩余 ¥73.50");
  await app.press("撤销刚才一笔");
  await app.waitFor("这个月还没有记录");
  await app.drag("tab-body", { y: 144 });
  await app.waitFor("预算剩余 ¥100.00");
});

test("刷新后收入和转账仍在，支出不变", async () => {
  const app = await open("./tests/Memory.tsx");
  for (const [kind, value, note] of [["收入", "12.34", "稿费"], ["转账", "8", "账户间转账"]]) {
    await app.waitFor("记一笔");
    await app.press("记一笔");
    await app.press(kind);
    await app.type("amount", value);
    await app.type("note", note);
    await app.press("保存");
    await app.waitUntil(() => app.texts().some(text => text.endsWith(note)));
  }
  await app.drag("tab-body", { y: 144 });
  await app.waitFor("8.00");
  const texts = app.texts();
  expect(texts.some(text => text.endsWith(" · 账户间转账"))).toBe(true);
  expect(texts).toContain("稿费");
  expect(texts).toContain("+12.34");
  expect(texts[texts.indexOf("本月支出") + 1]).toBe("¥0.00");
});
