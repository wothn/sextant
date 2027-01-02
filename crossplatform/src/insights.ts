import { kinds, parseCents, period, type Kind } from "./domain";
import { dayDistance, dayText, move, parseTime, plusDays, plusMonths, range } from "./dates";
import type { Book, Budget, Entry, Filter, Interval } from "./model";

export function catalog(book: Book) {
  const categories = new Map(book.categories.map(c => [c.id, c]));
  const sources = new Map(book.paymentMethods.map(p => [p.id, p.name]));
  const root = (id: string | null) => {
    let current = categories.get(id ?? "");
    const seen = new Set<string>();
    while (current?.parentCategoryId && !seen.has(current.id)) {
      seen.add(current.id);
      const parent = categories.get(current.parentCategoryId);
      if (!parent) break;
      current = parent;
    }
    return current;
  };
  function category(id: string | null, fallback = "未分类") {
    const c = categories.get(id ?? "");
    const parent = categories.get(c?.parentCategoryId ?? "");
    return c ? (parent ? parent.name + " · " : "") + c.name : fallback;
  }
  function counts(row: Entry) {
    const cat = categories.get(row.categoryId ?? "");
    return row.type !== "transfer" && (row.type === "income" || !cat?.isActive || cat.includeInSpending);
  }
  function payment(id: string | null) { return sources.get(id ?? "") ?? ""; }
  return { categories, sources, category, payment, root, counts };
}
export type Catalog = ReturnType<typeof catalog>;
export function byTime(a: Entry, b: Entry) {
  return b.transactionDate - a.transactionDate || b.createdAt - a.createdAt || b.id.localeCompare(a.id);
}
export function inRange(rows: readonly Entry[], start: number, end: number) {
  return rows.filter(e => e.transactionDate >= start && e.transactionDate < end);
}
export function sum(rows: readonly Entry[], cat: Catalog) {
  let income = 0, expense = 0;
  for (const row of rows) {
    if (row.type === "income") income += row.amountCents;
    if (row.type === "expense" && cat.counts(row)) expense += row.amountCents;
  }
  return { income, expense, net: income - expense };
}
// Paged lists are in time order. Finish the last visible day for its totals, then stop.
export function groupDays(rows: readonly Entry[], cat: Catalog, limit = rows.length) {
  const days = new Map<number, Entry[]>();
  for (let i = 0; i < rows.length; i++) {
    const row = rows[i];
    const day = period(row.transactionDate).today;
    const group = days.get(day);
    if (group) group.push(row);
    else if (i < limit) days.set(day, [row]);
    else break;
  }
  let remaining = limit;
  return Array.from(days, ([day, entries]) => {
    const visible = entries.length > remaining ? entries.slice(0, remaining) : entries;
    remaining -= visible.length;
    return { day, entries: visible, ...sum(entries, cat) };
  });
}
export function checkFilter(f: Filter): string {
  const from = parseTime(f.from), to = parseTime(f.to);
  const min = parseCents(f.min), max = parseCents(f.max);
  if ((f.from && from === null) || (f.to && to === null)) return "请按 年-月-日 填写有效日期";
  if (from !== null && to !== null && from > to) return "开始日期不能晚于结束日期";
  if ((f.min && min === null) || (f.max && max === null)) return "金额最多保留两位小数";
  if (min !== null && max !== null && min > max) return "最低金额不能超过最高金额";
  return "";
}
export function filtered(book: Book, cat: Catalog, f: Filter, anchor: number) {
  const month = f.monthOnly && !f.from && !f.to ? period(anchor) : undefined;
  const start = f.from ? parseTime(f.from)! : month?.start ?? -Infinity;
  const end = f.to ? plusDays(parseTime(f.to)!, 1) : month?.end ?? Infinity;
  const min = parseCents(f.min) ?? 0, max = parseCents(f.max) ?? Infinity;
  const q = f.query.trim().toLowerCase();
  return book.transactions.filter(e => e.transactionDate >= start && e.transactionDate < end &&
    (!f.type || e.type === f.type) && e.amountCents >= min && e.amountCents <= max &&
    (!f.categoryId || e.categoryId === f.categoryId || cat.root(e.categoryId)?.id === f.categoryId) &&
    (!f.paymentId || f.paymentId === e.paymentMethodId) &&
    (!q || [e.description, e.merchantName, cat.category(e.categoryId), cat.payment(e.paymentMethodId), kinds[e.type]]
      .some(t => t?.toLowerCase().includes(q))));
}

export function effectiveBudgets(rules: readonly Budget[], month: number) {
  const selected = new Map<string, Budget>();
  for (const rule of rules) {
    if (rule.startMonth > month || (rule.onlyThisMonth && rule.startMonth !== month)) continue;
    const prev = selected.get(rule.categoryId);
    if (!prev || rule.onlyThisMonth || (!prev.onlyThisMonth && prev.startMonth <= rule.startMonth)) {
      selected.set(rule.categoryId, rule);
    }
  }
  return Array.from(selected.values()).filter(r => r.amountCents > 0);
}
export function budgets(book: Book, cat: Catalog, month: number) {
  const { start, end } = period(month);
  const entries = inRange(book.transactions, start, end).filter(e => e.type === "expense");
  return effectiveBudgets(book.budgetRules, start)
    .filter(r => !r.categoryId || cat.categories.get(r.categoryId)?.isActive)
    .map(r => {
      const rows = entries.filter(e => !r.categoryId ? cat.counts(e) :
        e.categoryId === r.categoryId || cat.root(e.categoryId)?.id === r.categoryId);
      const spent = rows.reduce((n, e) => n + e.amountCents, 0);
      return { ...r, rows, spent, left: r.amountCents - spent };
    });
}
export function report(book: Book, cat: Catalog, anchor: number, mode: Interval, metric: Exclude<Kind, "transfer">, now: number) {
  const { start, end, label } = range(anchor, mode);
  const prev = move(start, mode, -1);
  const current = start <= now && now < end;
  const days = current ? Math.min(dayDistance(start, now) + 1, dayDistance(prev, start)) : null;
  const thisEnd = days ? plusDays(start, days) : end;
  const lastEnd = days ? plusDays(prev, days) : start;
  const entries = inRange(book.transactions, start, end);
  const comparison = sum(inRange(entries, start, thisEnd), cat);
  const previous = inRange(book.transactions, prev, lastEnd);
  const earlier = sum(previous, cat);
  const summary = sum(entries, cat);
  const include = (row: Entry) => row.type === metric && cat.counts(row);
  const rows = entries.filter(include);
  const parts = new Map<string, { id: string; name: string; rows: Entry[]; amount: number; comparable: number; previous: number }>();
  const bucket = (time: number) => mode === "year" ? period(time).start : period(time).today;
  const values = new Map<number, number>();
  for (const row of rows) {
    const root = cat.root(row.categoryId);
    const id = root?.id ?? "";
    const item = parts.get(id) ?? { id, name: root?.name ?? "未分类", rows: [] as Entry[], amount: 0, comparable: 0, previous: 0 };
    item.rows.push(row);
    item.amount += row.amountCents;
    if (row.transactionDate < thisEnd) item.comparable += row.amountCents;
    parts.set(id, item);
    const key = bucket(row.transactionDate);
    values.set(key, (values.get(key) ?? 0) + row.amountCents);
  }
  for (const row of previous.filter(include)) {
    const part = parts.get(cat.root(row.categoryId)?.id ?? "");
    if (part) part.previous += row.amountCents;
  }
  const trend = Array.from({ length: mode === "year" ? 12 : dayDistance(start, end) }, (_, i) => {
    const date = mode === "year" ? plusMonths(start, i) : plusDays(start, i);
    return { date, label: mode === "year" ? (i + 1) + "月" : dayText(date).slice(5), amount: values.get(date) ?? 0 };
  });
  return { start, end, label, rows, summary, comparison, earlier, days, future: now < start, trend,
    peak: Math.max(1, ...trend.map(x => x.amount)), parts: [...parts.values()].sort((a, b) => b.amount - a.amount) };
}
