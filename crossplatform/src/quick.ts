import { parseCents, type Kind } from "./domain";
import type { Category, Rule } from "./model";
import type { QuickDraft } from "./ledger";

const aliases = new Map<string, string>([
  ["早餐", "日常用餐"], ["早饭", "日常用餐"], ["午餐", "日常用餐"], ["午饭", "日常用餐"],
  ["晚饭", "日常用餐"], ["晚餐", "日常用餐"], ["外卖", "日常用餐"], ["夜宵", "日常用餐"],
  ["咖啡", "奶茶咖啡"], ["奶茶", "奶茶咖啡"], ["水果", "零食水果"], ["零食", "零食水果"],
  ["地铁", "公交地铁"], ["公交", "公交地铁"], ["加油", "油费充电"], ["停车", "停车过路"],
  ["高铁", "火车机票"], ["机票", "火车机票"], ["话费", "通讯网络"], ["水费", "水电燃气"],
  ["电费", "水电燃气"], ["电影", "电影演出"], ["健身", "运动健身"], ["奖金", "奖金补贴"],
]);

function suggestedCategory(description: string, type: Kind, categories: Category[], rules: Rule[]) {
  if (type === "transfer") return null;
  const active = categories.filter(c => c.isActive && c.type === type &&
    (!c.parentCategoryId || categories.some(parent => parent.id === c.parentCategoryId && parent.isActive)));
  if (type === "expense" && rules.length) {
    const key = description.replace(/\s/g, "").replace(/（/g, "(").replace(/）/g, ")").toLowerCase();
    const rule = rules.find(r => r.merchantKey === key);
    if (rule && active.some(c => c.id === rule.categoryId)) return rule.categoryId;
  }
  const exact = active.filter(c => c.name === description);
  const matches = exact.length ? exact : active.filter(c => c.name === aliases.get(description));
  return matches.length === 1 ? matches[0].id : null;
}

// Local command mode never writes directly. Ambiguous numbers, multiple
// amounts, malformed decimals and negatives must be resolved by the user.
export function quickDraft(input: string, categories: Category[], rules: Rule[] = []): QuickDraft | null {
  const text = input.trim().replace(/[０-９]/g, c => String(c.charCodeAt(0) - 65296)).replace(/．/g, ".");
  const match = /^(收入|支出|转账)?\s*([^\d+－\-−.。]*?)\s*[¥￥]?\s*(\d{1,9}(?:[.。]\d{1,2})?)\s*(?:元|块钱|块)?\s*([^\d.。]*)$/.exec(text);
  if (!match || (match[2] && match[4])) return null;
  const amountCents = parseCents(match[3]);
  const description = (match[2] || match[4]).trim();
  if (!amountCents || !description || description.length > 120) return null;
  const type: Kind = match[1] === "收入" ? "income" : match[1] === "转账" ? "transfer" : "expense";
  return { description, type, amountCents, categoryId: suggestedCategory(description, type, categories, rules) };
}
