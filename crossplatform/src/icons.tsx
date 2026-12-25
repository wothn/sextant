import { Canvas, Path2D } from "nsh";

// A single 24-point optical grid keeps the line icons consistent in both appearances.
const paths: Record<string, string> = {
  brand: "M12 3a2 2 0 1 1 0 4 2 2 0 1 1 0-4 M11 7 4 18Q12 24 20 18L13 7 M6 15q6 4 12 0 M12 11v11 M3 11h18",
  home: "M5 6.5 16 3.5q2-.5 2 1.8v1.2 M6 6.5h12a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3v-8a3 3 0 0 1 3-3M21 11h-4a2.5 2.5 0 0 0 0 5h4",
  analytics: "M10 3a9 9 0 1 0 11 11H10Z M14 2.8V10h7.2A8.3 8.3 0 0 0 14 2.8Z",
  plans: "M6 3.5h12a2.5 2.5 0 0 1 2.5 2.5v12a2.5 2.5 0 0 1-2.5 2.5H6A2.5 2.5 0 0 1 3.5 18V6A2.5 2.5 0 0 1 6 3.5 M8 2v4 M16 2v4 M4 9h16 M9 14l2 2 4-4",
  settings: "M9.3 4.2 10 2h4l.7 2.2 2.1 1.2 2.4-.5 2 3.4-1.6 1.9v3.6l1.6 1.9-2 3.4-2.4-.5-2.1 1.2L14 22h-4l-.7-2.2-2.1-1.2-2.4.5-2-3.4 1.6-1.9v-3.6L2.8 8.3l2-3.4 2.4.5Z M15.3 12a3.3 3.3 0 1 1-6.6 0 3.3 3.3 0 1 1 6.6 0",
  plus: "M12 4v16 M4 12h16", close: "M6 6l12 12M6 18 18 6",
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
  theme: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 3v18 M15 8v8M18 10v4",
  automation: "M13.8 2 4 14h7l-1 8 10-12h-7Z",
  backup: "M7 18a5 5 0 0 1-1-9.9A6.5 6.5 0 0 1 18.6 10a4 4 0 0 1-.6 8 M12 21V11m-3 3 3-3 3 3",
  info: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 11v6 M12 7v.5",
  edit: "M4 20l1-5L17 3l4 4L9 19Z M14 6l4 4",
  merchant: "M4 12v8h16v-8 M5 4h14l3 6a3.4 3.4 0 0 1-6.6 0 3.4 3.4 0 0 1-6.8 0A3.4 3.4 0 0 1 2 10Z M10 20v-5h4v5",
  food: "M4 3v6q0 3 3 3t3-3V3 M7 3v18 M18 21V3q-5 3-4 11h4",
  transit: "M4 15V6q0-3 8-3t8 3v9q0 3-3 3H7q-3 0-3-3 M4 11h16 M7 15h1M16 15h1M7 18l-2 3M17 18l2 3",
  shopping: "M5 7h14l1.5 13H3.5Z M9 10V6a3 3 0 0 1 6 0v4",
  house: "M2.5 11 12 3l9.5 8 M5 10v10h5v-6h4v6h5V10",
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
    "娱乐休闲":"entertainment", "工资":"salary", "兼职":"salary", "储蓄":"home", "投资":"analytics",
    "投资收益":"analytics", "人情往来":"agent", "学习成长":"file", "还款":"payment"} as Record<string,string>)[name] ?? fallback;
}
export function Icon(p: { name: string; color: string; size?: number; weight?: number }) {
  return <Canvas style={{ width: p.size ?? 21, height: p.size ?? 21, flexShrink: 0, pointerEvents: "none" }}
    draw={(ctx, size) => {
      ctx.scale(size.width / 24, size.height / 24);
      ctx.lineCap = "round";
      ctx.lineJoin = "round";
      ctx.lineWidth = p.weight ?? 1.7;
      ctx.strokeStyle = p.color;
      ctx.stroke(new Path2D(paths[p.name] ?? paths.note));
    }} />;
}
