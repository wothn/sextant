import { expect, test } from "nsh/test";
import { calendar, dayText, move, range } from "./src/dates";
import { calendarAmount, spendingShare } from "./src/domain";
import { catalog, groupDays, inRange, report } from "./src/insights";
import { blankBook, type Entry } from "./src/model";

test("日历周一开头，包含闰日和跨年周，按本地午夜划分月份", () => {
  const february = calendar(new Date(2024, 1, 1).getTime());
  expect(february.length).toBe(5);
  expect(dayText(february[0][0])).toBe("2024-01-29");
  expect(dayText(february[4][3])).toBe("2024-02-29");
  expect(calendar(new Date(2026, 2, 1).getTime()).length).toBe(6);
  const week = range(new Date(2027, 0, 1).getTime(), "week");
  expect(dayText(week.start)).toBe("2026-12-28");
  expect(dayText(week.end)).toBe("2027-01-04");
});

function entry(id: string, type: Entry["type"], amountCents: number, transactionDate: number, categoryId: string | null = null): Entry {
  return { id, type, amountCents, categoryId, paymentMethodId: null,
    transactionDate, createdAt: transactionDate, updatedAt: transactionDate, entryOrigin: "manual", isUserEdited: false,
    description: "", automationKind: null, merchantName: null };
}

test("日历与分析按同一口径处理跨年、转账和不计入支出的分类", () => {
  const midnight = new Date(2026, 0, 1).getTime();
  const book = blankBook();
  book.categories.push({ id: "ignore", name: "不计支出", type: "expense", isActive: true, isBuiltIn: false,
    includeInSpending: false, createdAt: midnight, parentCategoryId: null, color: 0 });
  book.transactions = [entry("previous", "expense", 100, midnight - 1), entry("current", "expense", 200, midnight),
    entry("skip", "expense", 300, midnight, "ignore"), entry("salary", "income", 500, midnight, "ignore"),
    entry("transfer", "transfer", 900, midnight)];
  const cat = catalog(book);
  const { start, end } = range(midnight, "month");
  const days = groupDays(inRange(book.transactions, start, end), cat);
  expect(days.length).toBe(1);
  expect(days[0].entries.length).toBe(4);
  expect(days[0].expense).toBe(200);
  expect(days[0].income).toBe(500);
  const year = report(book, cat, midnight, "year", "expense", midnight);
  expect(year.summary.expense).toBe(days[0].expense);
  expect(year.summary.income).toBe(days[0].income);
  expect(year.trend[0].amount).toBe(200);
  expect(year.trend.length).toBe(12);
  expect(year.trend[1].amount).toBe(0);
  expect(report(book, cat, midnight, "year", "income", midnight).trend[0].amount).toBe(500);
  expect(year.parts[0].amount).toBe(200);
  expect(report(book, cat, midnight - 1, "month", "expense", midnight).trend[30].amount).toBe(100);
});

test("未结束月份同期天数以上月长度为限，已结束月份按完整月比较", () => {
  const book = blankBook();
  const day = (month: number, date: number) => new Date(2024, month - 1, date).getTime();
  book.transactions = [entry("leap", "expense", 100, day(2, 29)), entry("early", "expense", 250, day(3, 5)),
    entry("late", "expense", 400, day(3, 30))];
  const cat = catalog(book);
  const march = (now: number) => report(book, cat, day(3, 1), "month", "expense", now);
  expect(march(day(2, 29)).future).toBe(true);
  expect(march(day(3, 5)).days).toBe(5);
  expect(march(day(3, 5)).earlier.expense).toBe(0);
  const last = march(day(3, 31));
  expect(last.days).toBe(29);
  expect(last.comparison.expense).toBe(250);
  expect(last.earlier.expense).toBe(100);
  expect(last.summary.expense).toBe(650);
  expect(march(day(4, 1)).comparison.expense).toBe(650);
  expect(report(book, cat, day(2, 29), "month", "expense", day(3, 1)).trend.length).toBe(29);
  expect(dayText(move(day(3, 31), "month", -1))).toBe("2024-02-29");
});

test("支出构成按金额排序，子类归入大类且明细不混入未分类流水", () => {
  const book = blankBook();
  const date = new Date(2026, 9, 4).getTime();
  for (const id of ["dining", "meal", "coffee", "transport"]) {
    book.categories.push({ id, name: id, type: "expense", isActive: true, isBuiltIn: false,
      includeInSpending: true, createdAt: date, parentCategoryId: ["meal", "coffee"].includes(id) ? "dining" : null, color: 0 });
  }
  book.transactions = [entry("a", "expense", 1200, date, "meal"), entry("b", "expense", 800, date, "coffee"),
    entry("c", "expense", 3000, date, "transport"), entry("d", "expense", 300, date)];
  const parts = report(book, catalog(book), date, "week", "expense", date).parts;
  expect(parts.map(p => [p.name, p.amount])).toEqual([["transport", 3000], ["dining", 2000], ["未分类", 300]]);
  expect(parts[1].rows.map(e => e.id)).toEqual(["a", "b"]);
  expect(parts[2].rows.map(e => e.id)).toEqual(["d"]);
});

test("日历金额保留分并压缩大额，极小占比与零金额区分显示", () => {
  expect([1, 1234, 100000, 1000000, 10000000000].map(calendarAmount)).toEqual(["0.01", "12.34", "1千", "1万", "1亿"]);
  expect(spendingShare(1, 100000)).toBe("<0.1%");
  expect(spendingShare(1, 1000)).toBe("0.1%");
  expect(spendingShare(1, 3)).toBe("33.3%");
  expect(spendingShare(0, 100)).toBe("0%");
  expect(spendingShare(1, 0)).toBe("—");
});
