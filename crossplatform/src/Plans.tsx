import { computed, signal, Text, View } from "nsh";
import { chargeForecast, dailyBudget, dayDistance, dayText, groupDate, monthly, nextCharge, parseTime, shortDate } from "./dates";
import { money, parseCents, period } from "./domain";
import { CalendarField, choose, chooseCategory, Links } from "./EntryEditor";
import { MonthPicker } from "./Home";
import { cycles, type Plan } from "./model";
import type { LedgerState } from "./ledger";
import { between, Button, Cell, Empty, Field, Footer, Hint, Line, Meter, numeric, palette, Panel, press, row, Segment, Title } from "./ui";
type Props = { s: LedgerState };

function chargeLabel(plan: Plan, date: number | null, now: number) {
  if (plan.endedAt !== null && period(plan.endedAt).today <= period(now).today) return "已停止";
  if (!plan.isActive) return "已暂停";
  if (date === null) return "无后续扣费";
  const distance = dayDistance(now, date);
  const when = distance === 0 ? "今天" : distance === 1 ? "明天" : distance <= 3 ? distance + " 天后" : shortDate(date);
  return (distance <= 3 ? "即将扣费 · " : "下次 ") + when;
}

function Forecast(props: Props) {
  const s = props.s;
  const forecast = computed(() => chargeForecast(s.book().recurringExpenses, s.now()));
  function details() {
    s.go({ page: "form", title: "30 天扣费安排", render: () => <>
      <Title text={money(forecast().total)} sub={`预计 ${forecast().count} 笔 · 不计入实际支出`} />
      <Each of={forecast().days.filter(day => day.items.length)} key={day => day.date}>{day => (
        <Panel gap={4}>
          <View style={between}>
            <Hint text={groupDate(day().date, s.now())} />
            <Hint text={money(day().amount)} />
          </View>
          <Each of={day().items} key={item => item.id}>{item => (
            <Cell label={item().name} icon="clock" value={money(item().amountCents)} detail={cycleText(item())}
              press={() => s.go({ page: "plan", plan: item() })} />
          )}</Each>
        </Panel>
      )}</Each>
      <If when={!forecast().count}><Empty text="未来 30 天暂无扣费" icon="clock" /></If>
    </> });
  }
  return <View role="button" accessibilityLabel="查看扣费安排" onPress={details} pressedStyle={press()} style={{ gap: 9 }}>
    <View style={between}>
      <Hint text="未来 30 天待扣费" />
      <Text style={{ ...numeric, color: palette().ink, fontSize: 17 }}>{money(forecast().total)}</Text>
    </View>
    <View style={{ ...row, gap: 3, height: 48, alignItems: "flex-end" }}>
      <Each of={forecast().days} key={day => day.date}>{day => (
        <View style={{ flex: 1, height: 4 + 44 * day().amount / Math.max(1, forecast().peak),
          borderRadius: 5, backgroundColor: day().amount ? palette().ink : palette().line }} />
      )}</Each>
    </View>
    <View style={between}>
      <Hint text="今天" />
      <Hint text={forecast().count ? `${forecast().count} 笔 · 查看安排 ›` : "暂无扣费安排"} />
      <Hint text={shortDate(forecast().days[29].date)} />
    </View>
  </View>;
}

export function Plans(props: Props) {
  const s = props.s;
  const categories = computed(() => s.plans().filter(r => r.categoryId));
  const schedule = computed(() => s.book().recurringExpenses.map(item => ({ item, date: nextCharge(item, s.now()) }))
    .sort((a,b) => (a.date ?? Infinity) - (b.date ?? Infinity) || a.item.anchorDate - b.item.anchorDate));
  const equivalent = computed(() => schedule().reduce((n, {item}) =>
    item.isActive && (item.endedAt === null || period(item.endedAt).today > period(s.now()).today) ? n + monthly(item) : n, 0));
  const daily = computed(() => s.total() ? dailyBudget(s.anchor(), s.now(), s.total()!.left) : null);
  return <>
    <Segment options={{ budget: "预算", recurring: "周期支出" }} selected={s.planTab()} change={s.planTab.set} />
    <If when={s.planTab() === "budget"} else={<>
      <Panel>
        <Hint text="每月折合支出" />
        <Text style={{ ...numeric, fontSize: 32, color: palette().ink }}>{money(equivalent())}</Text>
        <If when={schedule().length} else={<Hint text="按扣费频率折算。实际付款后，可从计划中记一笔。" />}>
          <Line /><Forecast s={s} />
        </If>
        <Button label="新增周期支出" primary icon="plus" press={() => s.go({ page: "plan" })} />
      </Panel>
      <If when={!schedule().length}><Empty text="还没有周期支出" detail="可安排房租、会员或定期缴费。" icon="clock" /></If>
      <Each of={schedule()} key={p => p.item.id}>{p => (
        <Panel gap={8}>
          <Cell label={p().item.name} icon="clock" value={money(p().item.amountCents)}
            detail={cycleText(p().item)} press={() => s.go({ page: "plan", plan: p().item })} />
          <Line />
          <View style={between}>
            <Hint text={chargeLabel(p().item, p().date, s.now())} />
            <View style={{ ...row, gap: 6 }}>
              <Button label={p().item.isActive ? "暂停" : "恢复"} small
                press={() => s.write({ op: "active", collection: "plan", id: p().item.id, active: !p().item.isActive })} />
              <Button label="记一笔" small primary press={() => s.go({ page: "entry", plan: p().item })} />
            </View>
          </View>
        </Panel>
      )}</Each>
    </>}>
      <MonthPicker s={s} />
      <Panel>
        <View style={between}>
          <Hint text="月度总预算" />
          <Button label={s.total() ? "调整预算" : "设置预算"} small primary press={() => s.go({ page: "budget", category: "" })} />
        </View>
        <Text style={{ ...numeric, fontSize: 32, color: palette().ink }}>{s.total() ? money(s.total()!.amountCents) : "未设置"}</Text>
        <Meter ratio={s.total() ? s.summary().expense / s.total()!.amountCents : 0} height={9} />
        <View style={between}>
          <Hint text={"已用 " + money(s.summary().expense)} />
          <If when={s.total()}><Hint text={(s.total()!.left < 0 ? "超出 " : "剩余 ") + money(Math.abs(s.total()!.left))}
            danger={s.total()!.left < 0} /></If>
        </View>
        <If when={daily()}>
          <Line />
          <View style={between}>
            <Hint text={(s.month().start === period(s.now()).start ? "含今天剩余 " : "全月 ") + daily()!.days + " 天"} />
            <Text style={{ ...numeric, fontSize: 15, color: palette().ink }}>日均可用 {money(daily()!.cents)}</Text>
          </View>
        </If>
      </Panel>
      <Title text="分类预算">
        <Button label="新增预算" small icon="plus" press={() => s.go({ page: "budget" })} />
      </Title>
      <If when={!categories().length}><Empty text="还没有分类预算" detail="为餐饮、交通等分类分别设置额度。" icon="plans" /></If>
      <Each of={categories()} key={b => b.categoryId}>{b => (
        <Panel gap={8}>
          <Cell label={s.cat().category(b().categoryId)} value={money(b().amountCents)}
            press={() => s.go({ page: "budget", category: b().categoryId })} />
          <Meter ratio={b().spent / b().amountCents} />
          <View style={between}>
            <Button small label={"已用 " + money(b().spent)} press={() => s.detail(s.cat().category(b().categoryId), b().rows)} />
            <Hint text={(b().left < 0 ? "超出 " : "剩余 ") + money(Math.abs(b().left))} danger={b().left < 0} />
          </View>
        </Panel>
      )}</Each>
    </If>
  </>;
}

export function BudgetEditor(props: Props & { category?: string }) {
  const s = props.s, category = props.category;
  const cat = signal(category ?? "");
  const original = s.plans().find(r => r.categoryId === category);
  const scope = signal<"future" | "once">(original?.onlyThisMonth ? "once" : "future");
  const amount = signal(original ? money(original.amountCents).slice(1) : "");
  s.watchDraft(() => [cat(), amount(), scope()]);
  const message = signal("");
  const month = period(s.anchor());
  function save() {
    const cents = parseCents(amount());
    if (category === undefined && !cat()) { message.set("请选择预算分类"); return; }
    if (cents === null) { message.set("请输入有效金额，最多两位小数"); return; }
    const commit = () => s.write({ op: "budget", rule: { categoryId: cat(), startMonth: month.start,
      amountCents: cents, onlyThisMonth: scope() === "once" } }, s.back);
    if (!cents) s.confirm({ title: "停用预算？", message: "所选范围的预算将停用，已有流水会保留。", submit: "停用", confirm: commit });
    else commit();
  }
  return <>
    <Panel>
      <Hint text={month.label} />
      <If when={category !== ""}>
        <Cell label="预算分类" value={s.cat().category(cat(), "请选择")}
          press={category === undefined ? () => chooseCategory(s, cat, "expense", true, true) : undefined} />
      </If>
      <Field label="金额（元）" value={amount} hint="0.00" amount id="amount" limit={12} />
      <Segment options={{ future: "本月及以后", once: "仅本月" }} selected={scope()} change={scope.set} />
      <Hint text="输入 0 可停用所选范围的预算。仅本月的额度不会影响后续月份。" />
      <If when={message()}><Hint text={message()} danger /></If>
    </Panel>
    <Footer s={s} save={save} />
  </>;
}
export function cycleText(plan: Plan) {
  return plan.cycle === "custom_days" ? `每 ${plan.customDays} 天` : cycles[plan.cycle];
}
export function PlanEditor(props: Props & { plan?: Plan }) {
  const s = props.s, plan = props.plan;
  const name = signal(plan?.name ?? ""), amount = signal(plan ? money(plan.amountCents).slice(1) : "");
  const start = signal(dayText(plan?.anchorDate ?? Date.now())), stop = signal(plan?.endedAt ? dayText(plan.endedAt) : "");
  const cycle = signal<string>(plan?.cycle ?? "monthly"), days = signal(String(plan?.customDays ?? 30));
  const cat = signal(plan?.categoryId ?? ""), pay = signal(plan?.paymentMethodId ?? "");
  const note = signal(plan?.note ?? ""), active = signal(plan?.isActive ?? true), message = signal("");
  s.watchDraft(() => [name(), amount(), start(), stop(), cycle(), days(), cat(), pay(), note(), active()]);
  function save() {
    const cents = parseCents(amount()), anchor = parseTime(start()), end = parseTime(stop());
    const custom = cycle() === "custom_days" ? Number(days()) : null;
    if (!name().trim()) return message.set("请填写名称");
    if (!cents) return message.set("请填写有效金额");
    if (custom !== null && (!/^\d{1,5}$/.test(days()) || custom < 1)) return message.set("间隔天数应为正整数");
    if (anchor === null || anchor <= 0 || (stop() && (end === null || end <= anchor))) return message.set("请检查扣费日期，停止日应晚于首次扣费");
    void s.write({ op: "plan", create: !plan, item: {
      id: plan?.id ?? crypto.randomUUID(), name: name().trim(), amountCents: cents, cycle: cycle() as Plan["cycle"],
      customDays: custom, categoryId: cat() || null, paymentMethodId: pay() || null, anchorDate: anchor,
      endedAt: end, isActive: active(), note: note().trim(), createdAt: plan?.createdAt ?? Date.now(), updatedAt: Date.now(),
    } }, s.back);
  }
  return <>
    <Panel>
      <Field label="名称" hint="如房租、影音会员" value={name} id="plan-name" />
      <Field label="每次扣费（元）" hint="0.00" value={amount} amount id="amount" />
      <Cell label="扣费周期" value={cycles[cycle() as Plan["cycle"]]} icon="clock" press={() =>
        choose(s, "扣费周期", cycle, Object.entries(cycles).map(([id,label]) => ({ id, label })))} />
      <If when={cycle() === "custom_days"}><Field label="间隔天数" value={days} keyboard="number-pad" limit={5} /></If>
      <CalendarField s={s} label="首次扣费日" value={start} />
      <CalendarField s={s} label="停止日（当天起不再扣费）" value={stop} hint="不填则持续" fallback={parseTime(start()) ?? s.now()} />
    </Panel>
    <Panel gap={3}>
      <Links s={s} kind="expense" cat={cat} pay={pay} />
      <Line /><Cell label="启用计划" toggle={active()} press={() => active.set(!active())} />
      <Field label="备注" hint="备注（选填）" value={note} hideLabel />
    </Panel>
    <If when={message()}><Hint text={message()} danger /></If>
    <Footer s={s} save={save} />
    <If when={plan}><Button label="删除计划" danger press={() => s.confirm({ title: "删除计划？", message: "只删除这项计划，已经记下的流水会保留。",
      submit: "确认删除", confirm: () => s.write({ op: "remove", collection: "plan", id: plan!.id }, s.back) })} /></If>
  </>;
}
