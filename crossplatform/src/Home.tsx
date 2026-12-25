import { Canvas, computed, signal, Text, View } from "nsh";
import { groupDate, plusMonths, clockText, shortDate } from "./dates";
import { kinds, money, period } from "./domain";
import { groupDays, inRange, sum } from "./insights";
import type { LedgerState } from "./ledger";
import { emptyFilter, type Entry } from "./model";
import { Icon, symbol } from "./icons";
import { between, Button, center, Circle, Empty, Hint, Line, numeric, palette, Panel, press, row, Title } from "./ui";

type Props = { s: LedgerState };
export const signed = (entry: Entry) =>
  (entry.type === "expense" ? "−" : entry.type === "income" ? "+" : "") + money(entry.amountCents);

export function MonthPicker(p: Props) {
  const step = (offset: number) => p.s.selectMonth(plusMonths(p.s.anchor(), offset));
  return <View style={between}>
    <View role="button" accessibilityLabel="回到本月" onPress={() => p.s.selectMonth(Date.now())} style={row}>
      <Text style={{ color: palette().ink, fontSize: 20, fontWeight: "650" }}>{period(p.s.anchor()).label}</Text>
      <If when={period(p.s.now()).start !== period(p.s.anchor()).start}><Hint text="回到本月" /></If>
    </View>
    <View style={{ ...row, gap: 0 }}>
      <Circle label="上个月" icon="back" press={() => step(-1)} plain size={40} />
      <Circle label="下个月" icon="next" press={() => step(1)} plain size={40} />
    </View>
  </View>;
}

// Etched degree scale and index arm. The highlighted arc follows budget use.
function Dial(p: { ratio: number }) {
  return <Canvas style={{ position: "absolute", right: -73, top: -62, width: 250, height: 250, pointerEvents: "none" }}
    draw={c => {
      c.translate(125, 125);
      const pi = Math.PI;
      const sheen = c.createLinearGradient(-116, 0, 32, 83);
      sheen.addColorStop(0, "#FFFFFF00"); sheen.addColorStop(0.42, "#FFFFFF35"); sheen.addColorStop(1, "#FFFFFF05");
      for (const r of [46, 60, 89, 108, 115]) {
        c.beginPath(); c.arc(0, 0, r, 0, 2 * pi); c.strokeStyle = sheen; c.lineWidth = 0.9; c.stroke();
      }
      for (let i = 0; i < 120; i++) {
        c.rotate(pi / 60);
        c.beginPath(); c.moveTo(92, 0); c.lineTo(i % 5 === 0 ? 106 : 97, 0);
        c.lineWidth = i % 5 === 0 ? 1.3 : 0.8; c.strokeStyle = i % 5 === 0 ? "#FFFFFF65" : "#FFFFFF35"; c.stroke();
      }
      const angle = pi * (1.15 - 0.95 * Math.min(1, Math.max(0, p.ratio)));
      c.strokeStyle = "#FFFFFF80"; c.beginPath(); c.arc(0, 0, 89, angle, pi * 1.15); c.stroke();
      c.rotate(angle);
      c.beginPath(); c.moveTo(89, 0); c.lineTo(0, -6); c.lineTo(-38, 0); c.lineTo(0, 6); c.closePath();
      c.fillStyle = "#FFFFFF2C"; c.fill(); c.strokeStyle = "#FFFFFF42"; c.stroke();
      c.beginPath(); c.arc(0, 0, 3.5, 0, pi * 2); c.fillStyle = "#FFFFFF9C"; c.fill();
    }} />;
}
function Overview(props: Props) {
  const s = props.s;
  const today = computed(() => period(s.now()));
  const current = () => today().start === s.month().start;
  const primary = computed(() => current()
    ? sum(inRange(s.monthRows(), today().today, today().tomorrow), s.cat()).expense
    : s.summary().expense);
  const metrics = { expense: "支出", income: "收入", net: "结余" };
  const columns = () => current() ? ["expense", "income", "net"] as const : ["income", "net"] as const;
  const stacked = () => columns().some(key => money(s.summary()[key]).length > 9);
  const ratio = () => s.total() ? s.summary().expense / s.total()!.amountCents : 0;
  return <View style={{ borderRadius: 30, borderCurve: "continuous", overflow: "hidden", backgroundColor: "#161719",
    backgroundImage: "linear-gradient(125deg, #333537 0%, #151618 58%, #08090A 100%)", padding: 22, gap: 19,
    borderWidth: 0.8, borderColor: "#FFFFFF26", boxShadow: "0 10px 24px #07090D24" }}>
    <Dial ratio={ratio()} />
    <View style={{ gap: 4 }}>
      <Text style={{ color: "#E0E1E4", fontSize: 15, fontWeight: "500" }}>{current() ? "今日支出" : "当月支出"}</Text>
      <Text testID="overview-amount" adjustsFontSizeToFit minimumFontScale={0.4}
        style={{ ...numeric, color: "#FFFFFF", fontSize: 46, letterSpacing: -1.2, numberOfLines: 1 }}>{money(primary())}</Text>
    </View>
    <View style={{ flexDirection: stacked() ? "column" : "row", gap: 8 }}>
      <Each of={columns()}>{key => (
        <View style={stacked() ? between : { flex: 1, gap: 5 }}>
          <Text style={{ color: "#C4C6CA", fontSize: 13 }}>
            {(current() ? "本月" : "当月") + metrics[key()]}
          </Text>
          <Text testID={"monthly-" + key()} adjustsFontSizeToFit minimumFontScale={0.65}
            style={{ ...numeric, color: "#FAFAFA", fontSize: 17, flexShrink: 1, numberOfLines: 1 }}>
            {money(s.summary()[key()])}
          </Text>
        </View>
      )}</Each>
    </View>
    <View style={{ height: 1, backgroundColor: "#FFFFFF24" }} />
    <View role="button" accessibilityLabel={s.total() ? "调整预算" : "设置预算"} pressedStyle={press()}
      onPress={() => s.go({ page: "budget", category: "" })} style={{ gap: 10 }}>
      <View style={between}>
        <Text style={{ color: "#F3F3F4", fontSize: 13, fontWeight: "500" }}>{s.total() ?
          (s.total()!.left < 0 ? "超出预算 " + money(-s.total()!.left) : "预算剩余 " + money(s.total()!.left)) : "设置预算"}</Text>
        <View style={{ ...row, gap: 4 }}>
          <Text style={{ color: "#D6D6D9", fontSize: 12 }}>{s.total() ? "已用 " + Math.round(ratio() * 100) + "%" : "规划这个月的开销"}</Text>
          <Icon name="next" color="#DFE0E2" size={14} />
        </View>
      </View>
      <If when={s.total()}>
        <View style={{ height: 4, borderRadius: 4, backgroundColor: "#FFFFFF33" }}>
          <View style={{ width: `${Math.min(1, ratio()) * 100}%`, backgroundColor: "#FFFFFF", height: 4, borderRadius: 4 }} />
        </View>
      </If>
    </View>
  </View>;
}
export function EntryRow(p: Props & { entry: Entry; showDate?: boolean }) {
  const e = () => p.entry;
  const category = () => p.s.cat().category(e().categoryId, e().type === "transfer" ? "转账" : "未分类");
  const icon = () => symbol(p.s.cat().root(e().categoryId)?.name ?? "", e().type);
  const label = () => e().description || e().merchantName || category();
  const meta = () => [p.showDate ? shortDate(e().transactionDate) : clockText(e().transactionDate), label() !== category() ? category() : "",
    p.s.cat().payment(e().paymentMethodId), e().type === "expense" && !p.s.cat().counts(e()) ? "不计支出" : ""].filter(Boolean).join(" · ");
  return <View role="button" testID={"entry-" + e().id} accessibilityLabel={label() + " " + signed(e())}
    onPress={() => p.s.go({ page: "entry", entry: e() })} pressedStyle={{ opacity: 0.58 }}
    style={{ ...row, gap: 12, paddingVertical: 14 }}>
    <View style={{ ...center, width: 41, height: 41, backgroundColor: palette().inset, borderRadius: 15, borderCurve: "continuous" }}>
      <Icon name={icon()} color={palette().ink} size={21} />
    </View>
    <View style={{ flex: 1, gap: 5 }}>
      <Text style={{ color: palette().ink, fontSize: 16, fontWeight: "550", numberOfLines: 1 }}>{label()}</Text>
      <Text style={{ color: palette().muted, fontSize: 12, numberOfLines: 2 }}>{meta()}</Text>
    </View>
    <View style={{ gap: 3, alignItems: "flex-end" }}>
      <Text style={{ ...numeric, fontSize: signed(e()).length > 11 ? 14 : 17,
        color: e().type === "transfer" ? palette().muted : palette().ink }}>{signed(e())}</Text>
      <If when={e().type === "transfer" || e().entryOrigin !== "manual"}>
        <Text style={{ fontSize: 11, color: palette().muted }}>{e().type === "transfer" ? kinds.transfer : "自动记账"}</Text>
      </If>
    </View>
  </View>;
}
export function EntryList(p: Props & { entries: Entry[]; empty?: string; flat?: boolean }) {
  const limit = signal(40);
  const byDay = computed(() => groupDays(p.entries, p.s.cat()));
  const groups = computed(() => {
    if (p.flat) return p.entries.length ? [{ day: -1, income: 0, expense: 0, entries: p.entries.slice(0, limit()) }] : [];
    const visible = [];
    let remaining = limit();
    for (const group of byDay()) {
      if (remaining <= 0) break;
      visible.push({ ...group, entries: group.entries.slice(0, remaining) });
      remaining -= group.entries.length;
    }
    return visible;
  });
  return <View style={{ gap: 16 }}>
    <If when={!p.entries.length}>
      <Panel padding={10}>
        <Empty text={p.empty ?? "没有符合条件的记录"} detail={p.empty ? "点右下角的 ＋ 记下第一笔" : undefined} />
      </Panel>
    </If>
    <Each of={groups()} key={item => item.day}>{group => (
      <View style={{ gap: 10 }}>
        <If when={!p.flat}>
          <View style={{ ...between, paddingHorizontal: 4 }}>
            <Text style={{ color: palette().muted, fontWeight: "600", fontSize: 13 }}>{groupDate(group().day, p.s.now())}</Text>
            <Text style={{ color: palette().muted, fontSize: 12 }}>{[group().income ? "收 " + money(group().income) : "",
              group().expense ? "支 " + money(group().expense) : ""].filter(Boolean).join("   ")}</Text>
          </View>
        </If>
        <Panel padding={0} gap={0} style={{ paddingHorizontal: 16 }}>
          <Each of={group().entries} key={e => e.id}>{(e, i) => (
            <View><If when={i() > 0}><Line /></If><EntryRow s={p.s} entry={e()} showDate={p.flat} /></View>
          )}</Each>
        </Panel>
      </View>
    )}</Each>
    <If when={limit() < p.entries.length}>
      <Button label={`再看 ${Math.min(40, p.entries.length - limit())} 笔`} press={() => limit.update(n => n + 40)} />
    </If>
  </View>;
}
export function Home(props: Props) {
  const s = props.s;
  const filtering = () => Object.values(s.filter()).some(Boolean);
  const stats = () => sum(s.rows(), s.cat());
  return <>
    <MonthPicker s={s} />
    <Overview s={s} />
    <Title text={filtering() ? "筛选结果" : "收支明细"} sub={filtering() ? `${s.rows().length} 笔 · 支 ${money(stats().expense)} · 收 ${money(stats().income)}` : undefined}>
      <If when={filtering()}><Button label="清除" small plain press={() => s.filter.set(emptyFilter())} /></If>
      <Button label="筛选" icon="filter" small press={() => s.go({ page: "filter" })} />
    </Title>
    <If when={s.undo()}><Button label={s.undo()!.label} small press={s.undoLast} /></If>
    <EntryList s={s} entries={s.rows()} empty={filtering() ? undefined : "这个月还没有记录"} />
  </>;
}
