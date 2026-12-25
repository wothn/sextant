import { Canvas, computed, signal, Text, View } from "nsh";
import { money, kinds, period } from "./domain";
import { move, plusDays, plusMonths } from "./dates";
import { inRange } from "./insights";
import type { LedgerState } from "./ledger";
import { between, Button, center, Circle, Empty, Hint, Line, numeric, palette, Panel, press, row, Segment, Title } from "./ui";
import { Icon } from "./icons";

export function Analytics(props: { s: LedgerState }) {
  const s = props.s;
  const a = s.analysis;
  const selected = signal<number | null>(null);
  const step = (n: number) => {
    selected.set(null);
    s.analysisDate.set(n ? move(s.analysisDate(), s.mode(), n) : s.now());
  };
  const total = () => a().summary[s.metric()];
  const compare = () => {
    const r = a(), diff = r.comparison[s.metric()] - r.earlier[s.metric()];
    const base = r.days ? `同期 ${r.days} 天` : "上一周期";
    return r.future ? "所选周期尚未开始" : !diff ? "与" + base + "持平" :
      "比" + base + (diff > 0 ? "多 " : "少 ") + money(Math.abs(diff));
  };
  const focused = computed(() => a().trend.find(t => t.date === selected()));
  function drill(date: number) {
    const end = s.mode() === "year" ? plusMonths(date, 1) : plusDays(date, 1);
    const label = a().trend.find(t => t.date === date)?.label;
    s.detail(label + " · " + kinds[s.metric()], inRange(a().rows, date, end));
  }
  return <>
    <View style={between}>
      <Segment options={{ week: "周", month: "月", year: "年" }} compact selected={s.mode()}
        change={mode => { s.mode.set(mode); selected.set(null); }} />
      <Button label="回到今天" small plain press={() => step(0)} />
    </View>
    <Panel>
      <View style={between}>
        <Circle label="上一周期" icon="back" plain press={() => step(-1)} />
        <Text style={{ color: palette().ink, fontWeight: "600", fontSize: 17 }}>{a().label}</Text>
        <Circle label="下一周期" icon="next" plain press={() => step(1)} />
      </View>
      <View style={between}>
        <View style={{ gap: 5, flex: 1 }}>
          <Text style={{ ...numeric, fontSize: money(total()).length > 9 ? 21 : 29, color: palette().ink }}>{money(total())}</Text>
          <Hint text={compare()} />
        </View>
        <Segment options={{ expense: "支出", income: "收入" }} compact selected={s.metric()}
          change={v => { s.metric.set(v); selected.set(null); }} />
      </View>
      <View style={{ ...row, gap: 0, height: 134, alignItems: "flex-end" }}>
        <Each of={a().trend} key={item => item.date}>{t => (
          <View role="button" accessibilityLabel={t().label + " " + money(t().amount)} onPress={() => {
            if (selected() === t().date) drill(t().date);
            else selected.set(t().date);
          }} style={{ flex: 1, alignItems: "center", height: 132, justifyContent: "flex-end" }}>
            <View style={{ width: "68%", maxWidth: 27, height: 3 + 124 * t().amount / a().peak, borderRadius: 8,
              backgroundColor: !t().amount ? palette().line : selected() && selected() !== t().date ? palette().dim : palette().ink }} />
          </View>
        )}</Each>
      </View>
      <View style={between}>
        <Hint text={a().trend[0].label} />
        <If when={focused()} else={<Hint text="点按柱形查看金额" />}>
          <Button small label={`${focused()?.label} · ${money(focused()?.amount ?? 0)}`} press={() => drill(focused()!.date)} />
        </If>
        <Hint text={a().trend.at(-1)!.label} />
      </View>
      <Line />
      <View style={between}>
        <Hint text={`共 ${a().rows.length} 笔  ·  结余 ${money(a().summary.net)}`} />
        <Button label="查看流水" small press={() => s.detail(a().label + kinds[s.metric()], a().rows)} />
      </View>
    </Panel>
    <Title text={kinds[s.metric()] + "构成"} sub="子分类合并到所属大类" />
    <If when={a().parts.length} else={<Empty text={"这段时间没有" + kinds[s.metric()]} icon="analytics" />}>
      <Panel gap={6}>
        <View style={{ ...row, gap: 20 }}>
          <View style={{ width: 116, height: 116, ...center }}>
            <Canvas style={{ position: "absolute", width: 114, height: 114 }}
              draw={ctx => {
                let angle = -Math.PI / 2;
                a().parts.forEach((part, i) => {
                  const span = 2 * Math.PI * part.amount / Math.max(1, total());
                  const gap = a().parts.length > 1 ? Math.min(0.035, span * 0.1) : 0;
                  ctx.beginPath(); ctx.arc(57, 57, 47, angle + gap / 2, angle + span - gap / 2);
                  ctx.lineWidth = 16; ctx.strokeStyle = palette().ink; ctx.globalAlpha = shade(i); ctx.stroke();
                  angle += span;
                });
              }} />
            <Text style={{ ...numeric, fontSize: 20, color: palette().ink }}>{percent(a().parts[0]?.amount ?? 0, total())}</Text>
          </View>
          <View style={{ gap: 5, flex: 1 }}>
            <Hint text="占比最高" />
            <Text style={{ color: palette().ink, fontSize: 20, fontWeight: "600" }}>{a().parts[0]?.name}</Text>
            <Text style={{ ...numeric, color: palette().ink, fontSize: 16 }}>{money(a().parts[0]?.amount ?? 0)}</Text>
          </View>
        </View>
        <Each of={a().parts} key={part => part.id}>{(part, index) => (
          <View role="button" accessibilityLabel={part().name + "明细"} onPress={() => s.detail(part().name, part().rows)}
            style={{ ...row, paddingVertical: 12 }} pressedStyle={press()}>
            <View style={{ width: 11, height: 11, borderRadius: 6, opacity: shade(index()), backgroundColor: palette().ink }} />
            <View style={{ flex: 1, gap: 3 }}>
              <Text style={{ color: palette().ink, fontSize: 16, fontWeight: "500" }}>{part().name}</Text>
              <Hint text={percent(part().amount, total()) + " · " + part().rows.length + " 笔"} />
            </View>
            <View style={{ gap: 3, alignItems: "flex-end" }}>
              <Text style={{ ...numeric, color: palette().ink, fontSize: 16 }}>{money(part().amount)}</Text>
              <If when={!a().future}><Hint text={"同期 " + money(part().previous)} /></If>
            </View>
            <Icon name="next" color={palette().dim} size={15} />
          </View>
        )}</Each>
      </Panel>
    </If>
  </>;
}
function percent(n: number, total: number) { return Math.round(n / Math.max(1, total) * 1000) / 10 + "%"; }
function shade(index: number) { return [1, 0.72, 0.48, 0.28, 0.86, 0.6, 0.37, 0.18][index % 8]; }
