import { Canvas, Path2D } from "nsh";
import type { Tab } from "./ledger";
import { childPaths } from "./childPaths";

// A single 24-point optical grid keeps the line icons consistent in both appearances.
const paths: Record<string, string> = {
  ...childPaths,
  brand: "M12 3a2 2 0 1 1 0 4 2 2 0 1 1 0-4 M11 7 4 18Q12 24 20 18L13 7 M6 15q6 4 12 0 M12 11v11 M3 11h18",
  home: "M5 6.5 16 3.5q2-.5 2 1.8v1.2 M6 6.5h12a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3v-8a3 3 0 0 1 3-3M21 11h-4a2.5 2.5 0 0 0 0 5h4",
  analytics: "M10 3a9 9 0 1 0 11 11H10Z M14 2.8V10h7.2A8.3 8.3 0 0 0 14 2.8Z",
  plans: "M6 3.5h12a2.5 2.5 0 0 1 2.5 2.5v12a2.5 2.5 0 0 1-2.5 2.5H6A2.5 2.5 0 0 1 3.5 18V6A2.5 2.5 0 0 1 6 3.5 M8 2v4 M16 2v4 M4 9h16 M9 14l2 2 4-4",
  settings: "M9.3 4.2 10 2h4l.7 2.2 2.1 1.2 2.4-.5 2 3.4-1.6 1.9v3.6l1.6 1.9-2 3.4-2.4-.5-2.1 1.2L14 22h-4l-.7-2.2-2.1-1.2-2.4.5-2-3.4 1.6-1.9v-3.6L2.8 8.3l2-3.4 2.4.5Z M15.3 12a3.3 3.3 0 1 1-6.6 0 3.3 3.3 0 1 1 6.6 0",
  plus: "M12 4v16 M4 12h16", close: "M6 6l12 12M6 18 18 6",
  backspace: "M2 12l6-8h11q3 0 3 3v10q0 3-3 3H8Z M11 9l6 6m-6 0 6-6",
  back: "M15 5 8 12l7 7", next: "M9 5l7 7-7 7", down: "M5 9l7 7 7-7",
  check: "M4.5 12 10 17.5 20 6.5", minus: "M5 12h14", send: "M12 20V4m-7 7 7-7 7 7",
  search: "M17.5 10.5a7 7 0 1 1-14 0 7 7 0 1 1 14 0 M16 16l5 5",
  agent: "M10 3Q11 12 19 13Q11 14 10 22Q9 14 1.5 13Q9 12 10 3Z M19 2v6M16 5h6",
  calendar: "M7 2v5m10-5v5 M4 10h16 M6 4.5h12q3 0 3 3V18q0 3-3 3H6q-3 0-3-3V7.5q0-3 3-3 M8 14h1M12 14h1M16 14h.3M8 17.5h1M12 17.5h1",
  filter: "M3 7h9m4 0h5 M3 17h4m4 0h10 M16 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0 M11 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0",
  expense: "M5 19 19 5 M7 5h12v12", income: "M19 5 5 19 M5 7v12h12",
  transfer: "M3 8h17l-4-4 M21 16H4l4 4", clock: "M21 12A9 9 0 1 1 3 12a9 9 0 1 1 18 0 M12 7v5l3.5 2",
  category: "M4 4h6v6H4z M14 4h6v6h-6z M4 14h6v6H4z M20 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0",
  payment: "M6 5h12q3 0 3 3v8q0 3-3 3H6q-3 0-3-3V8q0-3 3-3 M3 10h18 M7 15h3",
  alipay: "M21 14V7q0-4-4-4H7Q3 3 3 7v10q0 4 4 4h10q3.5 0 4-3.5 M6.5 8H17 M11.5 5.5V11 M7.5 11H16C14.5 15 11.5 18 8.5 18C5 18 5 14 8.5 14C12 14 17 17 21 17.5",
  cash: "M4 4h16q2 0 2 2v9q0 2-2 2H4q-2 0-2-2V6q0-2 2-2Z M15 10.5a3 3 0 1 1-6 0 3 3 0 1 1 6 0 M5.5 10.5h.1 M18.5 10.5h.1 M5 20.5h14",
  chat: "M10 16.5q-1.1 0-2.2-.3L4 18l.8-3.3Q2 12.9 2 9.8 2 3 10 3q6.6 0 7.8 5 M7 8.5h.2m5.5 0h.2 M16 10q6 0 6 5 0 2.4-2.2 3.9l.6 2.5-3.1-1.5L16 20q-6 0-6-5 0-5 6-5 M14 14.5h.1m3.6 0h.1",
  gift: childPaths.送礼,
  book: "M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1v14 M5 9h3 M5 12h2",
  coins: "M15 7a6 3 0 1 0-12 0 6 3 0 1 0 12 0 M3 7v10q0 3 6 3 M3 12q0 3 5 3 M15 7v2 M22 16a5.5 5.5 0 1 1-11 0 5.5 5.5 0 1 1 11 0 M16.5 14v4m-2-2h4",
  tag: "M3 5q0-2 2-2h7l9 9q1 1 0 2l-7 7q-1 1-2 0l-9-9Z M9 7.5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0",
  theme: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 3v18 M15 8v8M18 10v4",
  automation: "M13.8 2 4 14h7l-1 8 10-12h-7Z",
  backup: "M7 18a5 5 0 0 1-1-9.9A6.5 6.5 0 0 1 18.6 10a4 4 0 0 1-.6 8 M12 21V11m-3 3 3-3 3 3",
  info: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 11v6 M12 7v.5",
  edit: "M4 20l1-5L17 3l4 4L9 19Z M14 6l4 4",
  copy: "M10 8h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2Z M4.5 16A2 2 0 0 1 3 14V5a2 2 0 0 1 2-2h9a2 2 0 0 1 2 1.5",
  quote: "M3 6h7v7q0 5-6 6l-1-2q3.5-1 3.5-4H3Z M14 6h7v7q0 5-6 6l-1-2q3.5-1 3.5-4H14Z",
  stop: "M12 3a9 9 0 1 1 0 18 9 9 0 1 1 0-18 M9 9h6v6H9Z",
  merchant: "M4 12v8h16v-8 M5 4h14l3 6a3.4 3.4 0 0 1-6.6 0 3.4 3.4 0 0 1-6.8 0A3.4 3.4 0 0 1 2 10Z M10 20v-5h4v5",
  food: "M4 3v6q0 3 3 3t3-3V3 M7 3v18 M18 21V3q-5 3-4 11h4",
  transit: "M4 15V6q0-3 8-3t8 3v9q0 3-3 3H7q-3 0-3-3 M4 11h16 M7 15h1M16 15h1M7 18l-2 3M17 18l2 3",
  shopping: "M5 7h14l1.5 13H3.5Z M9 10V6a3 3 0 0 1 6 0v4",
  house: childPaths.家庭支出,
  entertainment: "M5 18V6l14-3v13 M5 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0 M19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0",
  salary: "M5 7h14q2 0 2 2v9q0 2-2 2H5q-2 0-2-2V9q0-2 2-2 M9 7V4h6v3M3 12q9 3 18 0 M12 12v3",
  note: "M5 3h14v18l-3.5-2-3.5 2-3.5-2L5 21Z M9 8h6 M9 12h5",
  history: "M4 11a8 8 0 1 1 1 6 M4 5v6h5 M12 8v5l3 1",
  trash: "M4 6h16M9 6V3h6v3 M6 6l1 15h10l1-15M10 10v7M14 10v7",
  image: "M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2M3 17l5-5 4 4 3-3 6 6M17 9a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0",
  file: "M6 2h8l5 5v15H5V2h1M14 2v6h5 M9 13h6M9 17h5",
  voice: "M3 9h4l5-5v16l-5-5H3z M16 8a6 6 0 0 1 0 8 M19 5a10 10 0 0 1 0 14",
  camera: "M4 7h4l2-3h4l2 3h4q2 0 2 2v9q0 2-2 2H4q-2 0-2-2V9q0-2 2-2 M16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0",
};
export function symbol(name: string, fallback = "note") {
  return ({"餐饮":"food", "交通":"transit", "购物":"shopping", "住房":"house", "生活服务":"merchant",
    "娱乐休闲":"entertainment", "工资":"salary", "兼职":"clock", "储蓄":"home", "投资":"analytics",
    "投资收益":"analytics", "其他收入":"coins", "人情往来":"gift", "学习成长":"book", "还款":"payment"} as Record<string,string>)[name] ?? fallback;
}
export function categorySymbol(name: string) {
  return Object.hasOwn(childPaths, name) ? name : symbol(name, "tag");
}
export function paymentSymbol(name: string) {
  const source = name.trim();
  if (source.startsWith("微信")) return "chat";
  if (source.startsWith("支付宝")) return "alipay";
  if (source.startsWith("现金")) return "cash";
  return "payment";
}
export function Icon(p: { name: string; color: string; size?: number; weight?: number }) {
  return <Canvas testID={"icon-" + p.name}
    style={{ width: p.size ?? 21, height: p.size ?? 21, flexShrink: 0, pointerEvents: "none" }}
    draw={(ctx, size) => {
      ctx.scale(size.width / 24, size.height / 24);
      ctx.lineCap = "round";
      ctx.lineJoin = "round";
      ctx.lineWidth = p.weight ?? 1.7;
      ctx.strokeStyle = p.color;
      ctx.stroke(new Path2D(paths[p.name] ?? paths.note));
    }} />;
}

// Filled silhouettes keep their weight through the curved edge of the lens.
// The cut-outs show the material under the icon in either appearance.
const dockPaths: Record<Tab, string> = {
  home: "M3 6.4Q3 4.8 5.4 4.3L16.2 2Q18.2 1.6 18.2 3.7V5H6Q5 5 5 6H18Q21.8 6 21.8 9.6V17.6Q21.8 21 18.2 21H6Q2.3 21 2.3 17.5V7.6Q2.3 6.8 3 6.4Z M20 11H16.5a2.5 2.5 0 0 0 0 5H20Z M17.3 13.5a.9.9 0 1 0-1.8 0 .9.9 0 1 0 1.8 0Z",
  analytics: "M10.6 2.2A9.8 9.8 0 1 0 21.8 13.4H12Q10.6 13.4 10.6 12Z M13 1.5V10Q13 11 14 11H22.5A10.2 10.2 0 0 0 13 1.5Z",
  plans: "M2 7Q2 3.5 5.5 3.5H6.6V2.6a1.2 1.2 0 1 1 2.4 0V3.5H15V2.6a1.2 1.2 0 1 1 2.4 0V3.5H18.5Q22 3.5 22 7V18Q22 21.5 18.5 21.5H5.5Q2 21.5 2 18Z M4.2 7V8.6H19.8V7Z M7 14.8l3.8 3.8 6.6-6.5-1.5-1.5-5.1 5-2.3-2.3Z",
  settings: "M10.2 1.5H13.8L14.7 4 16.9 5.2 19.5 4.8 21.6 8.3 20 10.4V13.6L21.6 15.7 19.5 19.2 16.9 18.8 14.7 20 13.8 22.5H10.2L9.3 20 7.1 18.8 4.5 19.2 2.4 15.7 4 13.6V10.4L2.4 8.3 4.5 4.8 7.1 5.2 9.3 4Z M16.1 12a4.1 4.1 0 1 0-8.2 0 4.1 4.1 0 1 0 8.2 0Z",
};
export function DockIcon(p: { tab: Tab; color: string; selected: boolean }) {
  return <Canvas style={{ width: 25, height: 25, flexShrink: 0, pointerEvents: "none" }}
    draw={(ctx, size) => {
      ctx.scale(size.width / 24, size.height / 24);
      if (p.selected) {
        ctx.fillStyle = p.color;
        ctx.fill(new Path2D(dockPaths[p.tab]), "evenodd");
      } else {
        ctx.lineWidth = 1.8;
        ctx.lineJoin = "round";
        ctx.lineCap = "round";
        ctx.strokeStyle = p.color;
        ctx.stroke(new Path2D(paths[p.tab]));
      }
    }} />;
}
