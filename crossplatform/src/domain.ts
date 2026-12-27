export type Kind = "expense" | "income" | "transfer";

export const kinds: Record<Kind, string> = {
  expense: "支出", income: "收入", transfer: "转账",
};

export function calendarAmount(cents: number) {
  if (cents >= 10_000_000_000) return Math.round(cents / 1_000_000_000) / 10 + "亿";
  if (cents >= 1_000_000) return Math.round(cents / 100_000) / 10 + "万";
  if (cents >= 100_000) return Math.round(cents / 10_000) / 10 + "千";
  return String(cents / 100);
}

export function spendingShare(amount: number, total: number) {
  if (total <= 0) return "—";
  const percent = amount / total * 100;
  return percent > 0 && percent < 0.1 ? "<0.1%" : Math.round(percent * 10) / 10 + "%";
}

// Keep the fractional part decimal all the way to the integer-cent boundary.
export function parseCents(text: string): number | null {
  const match = /^(\d{1,9})(?:[.。](\d{1,2}))?$/.exec(text.trim());
  if (!match) return null;
  return Number(match[1]) * 100 + Number((match[2] ?? "").padEnd(2, "0"));
}

export function money(cents: number): string {
  const value = Math.abs(cents);
  return (cents < 0 ? "−" : "") + "¥" + Math.floor(value / 100) + "."
    + String(value % 100).padStart(2, "0");
}

// Calendar boundaries in local time, including days of 23 or 25 hours.
export function period(time: number) {
  const date = new Date(time);
  const y = date.getFullYear(), m = date.getMonth(), d = date.getDate();
  return {
    start: new Date(y, m, 1).getTime(),
    end: new Date(y, m + 1, 1).getTime(),
    today: new Date(y, m, d).getTime(),
    tomorrow: new Date(y, m, d + 1).getTime(),
    label: `${y} 年 ${m + 1} 月`,
  };
}

type RecordAmount = { time: number; kind: string; cents: number };

export function totals(entries: readonly RecordAmount[], now: number) {
  const { start, end, today, tomorrow } = period(now);
  let expense = 0, income = 0, daily = 0;
  for (const entry of entries) {
    if (entry.time < start || entry.time >= end) continue;
    if (entry.kind === "income") income += entry.cents;
    if (entry.kind === "expense") {
      expense += entry.cents;
      if (entry.time >= today && entry.time < tomorrow) daily += entry.cents;
    }
  }
  return { expense, income, daily };
}

export function timestamp(time: number) {
  const d = new Date(time);
  const pad = (v: number) => String(v).padStart(2, "0");
  return `${d.getMonth() + 1} 月 ${d.getDate()} 日  ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
