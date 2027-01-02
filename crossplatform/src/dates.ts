import type { Interval, Plan } from "./model";
import { period } from "./domain";

export const pad = (n: number) => String(n).padStart(2, "0");
export const weekdays = ["一", "二", "三", "四", "五", "六", "日"];
export function dayText(time: number) {
  const d = new Date(time);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}
export function clockText(time: number) {
  const d = new Date(time);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
export function shortDate(time: number) {
  const d = new Date(time);
  return `${d.getMonth() + 1}月${d.getDate()}日`;
}
export function groupDate(time: number, now: number) {
  const d = new Date(time);
  const t = period(now).today;
  const year = d.getFullYear() === new Date(now).getFullYear() ? "" : d.getFullYear() + "年";
  const label = time === t ? "今天" : time === plusDays(t, -1) ? "昨天" : year + shortDate(time);
  return label + "  周" + weekdays[(d.getDay() + 6) % 7];
}
export function parseTime(day: string, clock = "00:00"): number | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day) || !/^\d{2}:\d{2}$/.test(clock)) return null;
  const [y, m, d] = day.split("-").map(Number);
  const [h, min] = clock.split(":").map(Number);
  const date = new Date(y, m - 1, d, h, min);
  return y >= 1900 && y <= 9999 && dayText(date.getTime()) === day && clockText(date.getTime()) === clock
    ? date.getTime() : null;
}
export function plusDays(time: number, days: number) {
  const d = new Date(time);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + days).getTime();
}
export function plusMonths(time: number, months: number) {
  const d = new Date(time);
  const last = new Date(d.getFullYear(), d.getMonth() + months + 1, 0);
  return new Date(d.getFullYear(), d.getMonth() + months, Math.min(last.getDate(), d.getDate())).getTime();
}
// Count local calendar days independently of transitions into or out of daylight saving.
export function dayDistance(a: number, b: number) {
  const atUTC = (t: number) => {
    const d = new Date(t);
    return Date.UTC(d.getFullYear(), d.getMonth(), d.getDate());
  };
  return (atUTC(b) - atUTC(a)) / 86400000;
}
export function move(anchor: number, mode: Interval, offset: number) {
  return mode === "week" ? plusDays(anchor, offset * 7) : plusMonths(anchor, offset * (mode === "year" ? 12 : 1));
}
export function range(anchor: number, mode: Interval) {
  const d = new Date(anchor);
  const start = mode === "week" ? plusDays(anchor, -((d.getDay() + 6) % 7)) :
    mode === "year" ? new Date(d.getFullYear(), 0, 1).getTime() : period(anchor).start;
  const end = move(start, mode, 1);
  const label = mode === "week" ? `${shortDate(start)} – ${shortDate(end - 1)}` :
    mode === "year" ? d.getFullYear() + " 年" : period(anchor).label;
  return { start, end, label };
}
export function calendar(anchor: number) {
  const { start, end } = period(anchor);
  const offset = (new Date(start).getDay() + 6) % 7;
  const dates = Array.from({ length: Math.ceil((offset + dayDistance(start, end)) / 7) * 7 },
    (_, index) => plusDays(start, index - offset));
  return Array.from({ length: dates.length / 7 }, (_, i) => dates.slice(i * 7, i * 7 + 7));
}
export function occurrence(plan: Plan, index: number) {
  const { cycle, anchorDate, customDays } = plan;
  if (cycle === "weekly" || cycle === "custom_days") {
    return plusDays(anchorDate, index * (cycle === "weekly" ? 7 : customDays || 30));
  }
  // Always shift from the original day. Jan 31 -> Feb 28 -> Mar 31.
  return plusMonths(anchorDate, index * { monthly: 1, quarterly: 3, semiannual: 6, yearly: 12 }[cycle]);
}
export function nextCharge(plan: Plan, from: number) {
  if (!plan.isActive) return null;
  const first = period(plan.anchorDate).today, start = period(from).today;
  const a = new Date(first), b = new Date(start);
  const elapsed = (b.getFullYear() - a.getFullYear()) * 12 + b.getMonth() - a.getMonth();
  const n = plan.cycle === "weekly" || plan.cycle === "custom_days"
    ? Math.floor(dayDistance(first, start) / (plan.cycle === "weekly" ? 7 : plan.customDays || 30))
    : Math.floor(elapsed / { monthly: 1, quarterly: 3, semiannual: 6, yearly: 12 }[plan.cycle]);
  const date = occurrence(plan, Math.max(0, n));
  const due = date < start ? occurrence(plan, n + 1) : date;
  return !Number.isFinite(due) || (plan.endedAt !== null && due >= period(plan.endedAt).today) ? null : due;
}

// Project actual calendar occurrences. Monthly equivalents alone lose repeat
// charges within the same month and the distinction between 28 and 31 days.
export function chargeForecast(plans: readonly Plan[], now: number) {
  const start = period(now).today, end = plusDays(start, 30);
  const days = Array.from({ length: 30 }, (_, i) => ({ date: plusDays(start, i), amount: 0, items: [] as Plan[] }));
  let total = 0, peak = 0, count = 0;
  for (const plan of plans) {
    let due = nextCharge(plan, start);
    while (due !== null && due < end) {
      const day = days[dayDistance(start, due)];
      if (!day) break;
      day.amount += plan.amountCents;
      day.items.push(plan);
      peak = Math.max(peak, day.amount);
      total += plan.amountCents;
      count++;
      const next = nextCharge(plan, plusDays(due, 1));
      if (next !== null && next <= due) break;
      due = next;
    }
  }
  return { days, count, total, peak };
}

export function dailyBudget(anchor: number, now: number, left: number) {
  const { start, end } = period(anchor);
  const days = dayDistance(Math.max(start, period(now).today), end);
  return days > 0 ? { days, cents: Math.floor(Math.max(0, left) / days) } : null;
}

export function monthly(plan: Plan) {
  const amount = plan.amountCents;
  switch (plan.cycle) {
    case "weekly": return Math.round(amount * 52 / 12);
    case "custom_days": return Math.round(amount * 30.4375 / (plan.customDays || 30));
    default: return Math.round(amount / { monthly: 1, quarterly: 3, semiannual: 6, yearly: 12 }[plan.cycle]);
  }
}
