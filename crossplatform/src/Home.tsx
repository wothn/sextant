import { Canvas, computed, createAnimatedValue, Easing, effect, fontScale, reduceMotion, signal, Text, View, type AnimatedValue } from "nsh";
import { groupDate, plusMonths, clockText, shortDate } from "./dates";
import { kinds, money, period } from "./domain";
import { groupDays, inRange, sum } from "./insights";
import type { LedgerState } from "./ledger";
import { emptyFilter, type Entry } from "./model";
import { Icon, categorySymbol } from "./icons";
import { OverviewAmount } from "./OverviewAmount";
import { between, Button, center, Empty, GlassButtonGroup, Hint, iconButtonSize, Line, numeric, pageTop, palette, Panel, press, row, Title } from "./ui";

type Props = { s: LedgerState };
function entryAmount(entry: Entry) {
  const sign = entry.type === "expense" ? "−" : entry.type === "income" ? "+" : "";
  const [whole, cents] = money(entry.amountCents).slice(1).split(".");
  return sign + whole.replace(/\B(?=(\d{3})+$)/g, ",") + "." + cents;
}

export function MonthPicker(p: Props & { scroll?: AnimatedValue }) {
  const step = (offset: number) => p.s.selectMonth(plusMonths(p.s.anchor(), offset));
  // As soon as the two capsules touch, tuck the arrows under the fixed
  // actions. Measure the gap again when the month hint wraps or type grows.
  const separation = signal(0);
  const tuck = computed(() => {
    if (!p.scroll || !separation()) return {};
    const pull = reduceMotion() ? 0 : iconButtonSize / 2;
    const progress = p.scroll.interpolate({
      inputRange: [Math.max(0, separation() - iconButtonSize), separation() - pull], outputRange: [0, 1],
    });
    return { opacity: progress.mul(-1).add(1), transform: [{ translateY: progress.mul(-pull) }] };
  });
  return <View style={between} onLayout={p.scroll ? ({ bounds }) => {
    separation.set(bounds.origin.y + (bounds.size.height - iconButtonSize) / 2 - pageTop);
  } : undefined}>
    <View role="button" accessibilityLabel="回到本月" onPress={() => p.s.selectMonth(Date.now())}
      style={{ ...row, flex: 1, flexWrap: "wrap", rowGap: 0, minHeight: iconButtonSize, alignContent: "center" }}>
      <Text adjustsFontSizeToFit minimumFontScale={0.8} style={{ color: palette().ink, fontSize: 20, fontWeight: "650",
        flexShrink: 1, numberOfLines: 1 }}>{period(p.s.anchor()).label}</Text>
      <If when={period(p.s.now()).start !== period(p.s.anchor()).start}><Hint text="回到本月" /></If>
    </View>
    <View style={tuck()}>
      <GlassButtonGroup id="month-actions" buttons={[
        { label: "上个月", icon: "back", press: () => step(-1) },
        { label: "下个月", icon: "next", press: () => step(1) },
      ]} />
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
      // Batch the 120 tick marks into two paths, one per stroke style.
      for (const major of [false, true]) {
        c.beginPath();
        for (let i = 0; i < 120; i++) {
          if ((i % 5 === 0) !== major) continue;
          const rad = (i + 1) * pi / 60, x = Math.cos(rad), y = Math.sin(rad);
          const end = major ? 106 : 97;
          c.moveTo(92 * x, 92 * y); c.lineTo(end * x, end * y);
        }
        c.lineWidth = major ? 1.3 : 0.8; c.strokeStyle = major ? "#FFFFFF65" : "#FFFFFF35"; c.stroke();
      }
      const angle = pi * (1.15 - 0.95 * Math.min(1, Math.max(0, p.ratio)));
      c.lineWidth = 0.8;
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
  const shift = createAnimatedValue(0);
  let lastMonth = s.month().start;
  effect(() => {
    const month = s.month().start;
    const direction = Math.sign(month - lastMonth);
    lastMonth = month;
    if (reduceMotion()) shift.set(0);
    else if (direction) {
      shift.set(direction);
      void shift.timing(0, { duration: 280, easing: Easing.out(Easing.cubic) });
    }
  });
  const reveal = { opacity: shift.interpolate({ inputRange: [-1, 0, 1], outputRange: [0.35, 1, 0.35] }),
    transform: [{ translateX: shift.mul(6) }] };
  const metrics = { expense: "支出", income: "收入", net: "结余" };
  const columns = () => current() ? ["expense", "income", "net"] as const : ["income", "net"] as const;
  const metricsWidth = signal(0);
  const stacked = computed(() => {
    const room = (metricsWidth() + 8) / columns().length - 8;
    // Leave room for a four-character label and the fitted amount, including
    // the sign. Switch to rows before large text loses the cents.
    return columns().some(key => {
      const length = money(s.summary()[key]).length;
      return length > 9 || (room > 0 && room < Math.max(4 * 13, length * 7) * fontScale());
    });
  });
  const ratio = () => s.total() ? s.summary().expense / s.total()!.amountCents : 0;
  return <View style={{ borderRadius: 30, borderCurve: "continuous", overflow: "hidden", backgroundColor: "#161719",
    backgroundImage: "linear-gradient(125deg, #333537 0%, #151618 58%, #08090A 100%)", padding: 22, gap: 19,
    borderWidth: 0.8, borderColor: "#FFFFFF26", boxShadow: "0 10px 24px #07090D24" }}>
    <Dial ratio={ratio()} />
    <View style={{ gap: 4 }}>
      <Text style={{ color: "#E0E1E4", fontSize: 15, fontWeight: "500" }}>{current() ? "今日支出" : "当月支出"}</Text>
      <OverviewAmount cents={primary()} />
    </View>
    <View onLayout={e => metricsWidth.set(e.bounds.size.width)} style={{ flexDirection: stacked() ? "column" : "row", gap: 8 }}>
      <Each of={columns()}>{key => (
        <View style={stacked() ? { ...between, flexWrap: "wrap", rowGap: 3 } : { flex: 1, gap: 5 }}>
          <Text style={{ color: "#C4C6CA", fontSize: 13 }}>
            {(current() ? "本月" : "当月") + metrics[key()]}
          </Text>
          <Text testID={"monthly-" + key()} adjustsFontSizeToFit minimumFontScale={0.65}
            style={{ ...numeric, ...reveal, color: "#FAFAFA", fontSize: 17, flexShrink: 1, numberOfLines: 1 }}>
            {money(s.summary()[key()])}
          </Text>
        </View>
      )}</Each>
    </View>
    <View style={{ height: 1, backgroundColor: "#FFFFFF24" }} />
    <View role="button" accessibilityLabel={s.total() ? "调整预算" : "设置预算"} pressedStyle={press()}
      onPress={() => s.go({ page: "budget", category: "" })} style={{ gap: 10 }}>
      <View style={{ ...row, gap: 4 }}>
        <View style={{ ...between, flex: 1, flexWrap: "wrap", rowGap: 4 }}>
          <Text style={{ color: "#F3F3F4", fontSize: 13, fontWeight: "500" }}>{s.total() ?
            (s.total()!.left < 0 ? "超出预算 " + money(-s.total()!.left) : "预算剩余 " + money(s.total()!.left)) : "设置预算"}</Text>
          <Text style={{ color: "#D6D6D9", fontSize: 12 }}>{s.total() ? "已用 " + Math.round(ratio() * 100) + "%" : "规划这个月的开销"}</Text>
        </View>
        <Icon name="next" color="#DFE0E2" size={14} />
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
  const details = computed(() => {
    const entry = e(), catalog = p.s.cat();
    const transfer = entry.type === "transfer";
    const category = transfer ? undefined : catalog.categories.get(entry.categoryId ?? "");
    const note = entry.description.trim() || entry.merchantName?.trim();
    const title = transfer ? kinds.transfer : category?.name || note || "未分类";
    const parent = category?.parentCategoryId ? catalog.categories.get(category.parentCategoryId)?.name : undefined;
    const group = !transfer && !category ? "未分类" : parent;
    const subtitle = [group !== title && group, p.showDate && shortDate(entry.transactionDate),
      clockText(entry.transactionDate), catalog.payment(entry.paymentMethodId), note !== title && note]
      .filter(Boolean).join(" · ");
    const amount = entryAmount(entry);
    const badge = entry.entryOrigin !== "manual" ? "自动录入" : "";
    const excluded = entry.type === "expense" && !catalog.counts(entry);
    const label = [title, badge, amount + "元", excluded && "不计支出", subtitle].filter(Boolean).join(" ");
    return { title, subtitle, badge, amount, label, icon: category ? categorySymbol(category.name) : entry.type };
  });
  return <View role="button" testID={"entry-" + e().id}
    accessibilityLabel={details().label}
    onPress={() => p.s.go({ page: "entry", entry: e() })} pressedStyle={{ opacity: 0.58 }}
    style={{ ...row, gap: 12, paddingVertical: 14 }}>
    <View style={{ ...center, width: 41, height: 41, backgroundColor: palette().inset, borderRadius: 15, borderCurve: "continuous" }}>
      <Icon name={details().icon} color={palette().ink} size={21} />
    </View>
    <View style={{ flex: 1, gap: 5 }}>
      <View style={{ ...row, gap: 5 }}>
        <View style={{ ...row, flex: 1, flexWrap: "wrap", gap: 5 }}>
          <Text style={{ color: palette().ink, fontSize: 16, fontWeight: "550", maxWidth: "100%",
            numberOfLines: e().categoryId ? undefined : 1 }}>{details().title}</Text>
          <If when={details().badge}>
            <View style={{ backgroundColor: palette().inset, borderRadius: 10, paddingHorizontal: 6, paddingVertical: 3 }}>
              <Text style={{ color: palette().muted, fontSize: 11 }}>{details().badge}</Text>
            </View>
          </If>
        </View>
        <Text style={{ ...numeric, fontSize: details().amount.length > 11 ? 14 : 17, flexShrink: 0,
          color: e().type === "transfer" ? palette().muted : palette().ink }}>{details().amount}</Text>
      </View>
      <Text style={{ color: palette().muted, fontSize: 13, numberOfLines: 1 }}>{details().subtitle}</Text>
    </View>
  </View>;
}
export function EntryList(p: Props & { entries: Entry[]; empty?: string; flat?: boolean }) {
  const limit = signal(40);
  const groups = computed(() => {
    if (!p.flat) return groupDays(p.entries, p.s.cat(), limit());
    return p.entries.length ? [{ day: -1, income: 0, expense: 0, entries: p.entries.slice(0, limit()) }] : [];
  });
  return <View style={{ gap: 16 }}>
    <If when={!p.entries.length}>
      <Panel padding={10}>
        <Empty text={p.empty ?? "没有符合条件的记录"} detail={p.empty ? "点中间的「＋」记下第一笔" : undefined} />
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
export function Home(props: Props & { scroll?: AnimatedValue }) {
  const s = props.s;
  return <>
    <MonthPicker s={s} scroll={props.scroll} />
    <Overview s={s} />
    <Title text={s.filtering() ? "筛选结果" : "收支明细"} sub={s.filtering() ? `${s.rows().length} 笔` : undefined}>
      <If when={s.filtering()}><Button label="清除" small plain press={() => s.filter.set(emptyFilter())} /></If>
      <Button label="筛选" icon="filter" small press={() => s.go({ page: "filter" })} />
    </Title>
    <If when={s.undo()}><Button label={s.undo()!.label} small press={s.undoLast} /></If>
    <EntryList s={s} entries={s.rows()} empty={s.filtering() ? undefined : "还没有记录"} />
  </>;
}
