import { computed, fontScale, Keyboard, signal, Text, View, type Signal } from "nsh";
import { clockText, dayText, parseTime, plusDays, plusMonths, calendar, weekdays, shortDate } from "./dates";
import { calendarAmount, kinds, money, parseCents, period, type Kind } from "./domain";
import { checkFilter, groupDays, inRange } from "./insights";
import { emptyFilter, type Entry } from "./model";
import type { EntryRoute, LedgerState, Option } from "./ledger";
import { entryCategories, QuickCategories, type Directory } from "./EntryCategories";
import { EntryList, MonthPicker } from "./Home";
import { paymentSymbol, symbol } from "./icons";
import { between, Button, Cell, center, Circle, Field, Footer, GlassButtonGroup, Hint, iconButtonSize, Line, numeric,
  palette, Panel, press, row, Segment, Title, usableWidth } from "./ui";

type Props = { s: LedgerState };
export function choose(s: LedgerState, title: string, selected: Signal<string>, options: Option[]) {
  Keyboard.dismiss();
  s.go({ page: "choice", title, selected: selected(), options, choose: selected.set });
}
export function chooseCategory(s: LedgerState, selected: Signal<string>, kind: Kind | "", budget = false, required = false) {
  choose(s, "选择分类", selected, categoryOptions(s, kind, budget, required));
}
export function categoryOptions(s: LedgerState, kind: Kind | "", budget = false, required = false) {
  const cats = s.book().categories.filter(c => c.isActive && (!kind || c.type === kind) && (!budget || c.includeInSpending));
  const options: Option[] = required ? [] : [{ id: "", label: budget ? "总预算" : kind ? "不选分类" : "全部分类" }];
  for (const c of cats.filter(c => !c.parentCategoryId)) {
    options.push({ id: c.id, label: c.name, icon: symbol(c.name, "category"),
      detail: !c.includeInSpending && c.type === "expense" ? "不计入支出" : undefined });
    for (const child of cats.filter(sub => sub.parentCategoryId === c.id)) {
      options.push({ id: child.id, label: child.name, detail: c.name });
    }
  }
  return options;
}
export function paymentOptions(s: LedgerState, filter = false): Option[] {
  return [
    { id: "", label: filter ? "全部来源" : "未设置" },
    ...s.book().paymentMethods.filter(i => filter || i.isActive).map(i => ({ id: i.id, label: i.name, icon: paymentSymbol(i.name) })),
  ];
}
function categorySheet(s: LedgerState, directory: Directory) {
  return () => {
    Keyboard.dismiss();
    s.go({ page: "entryCategory", directory });
  };
}

export function Links(p: Props & { kind: Kind | ""; cat: Signal<string>; pay: Signal<string>; filter?: boolean; openCategory?: () => void }) {
  const payment = () => p.s.cat().payment(p.pay());
  return <>
    <If when={p.kind !== "transfer"}>
      <Cell label="分类" icon="category" value={p.s.cat().category(p.cat(), p.filter ? "全部分类" : "不选分类")}
        press={p.openCategory ?? (() => chooseCategory(p.s, p.cat, p.kind))} />
      <Line />
    </If>
    <Cell label="支付来源" icon={paymentSymbol(payment())} value={payment() || (p.filter ? "全部来源" : "未设置")}
      press={() => choose(p.s, "支付来源", p.pay, paymentOptions(p.s, p.filter))} />
  </>;
}
// New entries are disposable until saved. Protect edits to existing records.
export function createEntryForm(s: LedgerState, route: EntryRoute) {
  const { entry, day, plan, draft } = route;
  const now = Date.now();
  const date = entry?.transactionDate ?? day ?? now;
  const kind = signal<Kind>(entry?.type ?? draft?.type ?? "expense");
  const amount = signal(entry || plan || draft ? money((entry ?? plan ?? draft)!.amountCents).slice(1) : "");
  const note = signal(entry?.description ?? plan?.name ?? draft?.description ?? "");
  const when = signal(dayText(date)), time = signal(clockText(entry?.transactionDate ?? now));
  const cat = signal(entry?.categoryId ?? plan?.categoryId ?? draft?.categoryId ?? "");
  const last = s.setting("last_payment_method_id");
  const sources = s.book().paymentMethods.filter(m => m.isActive);
  const wechat = sources.find(m => m.name.trim() === "微信") ?? sources.find(m => m.name.trim() === "微信支付");
  const pay = signal(entry ? entry.paymentMethodId ?? "" : plan?.paymentMethodId ??
    wechat?.id ?? sources.find(m => m.id === last)?.id ?? "");
  const remember = signal(false);
  if (entry) s.watchDraft(() => [amount(), kind(), note(), when(), time(), cat(), pay(), remember()]);
  const eligible = () => !!entry?.merchantName && entry.automationKind === "purchase" && kind() === "expense" && !!cat();
  const message = signal("");
  function change(value: Kind) {
    if (kind() !== value) { kind.set(value); cat.set(""); remember.set(false); }
  }
  function save() {
    if (s.busy() || s.top() !== route) return;
    const cents = parseCents(amount());
    if (!cents) { message.set("请输入有效金额，最多两位小数"); return; }
    const date = parseTime(when(), time());
    if (date === null) { message.set("请检查日期和时间，格式为 2026-01-31 和 12:30"); return; }
    const t = Date.now();
    const stamp = entry && dayText(entry.transactionDate) === when() && clockText(entry.transactionDate) === time()
      ? entry.transactionDate : date;
    const next: Entry = { id: entry?.id ?? crypto.randomUUID(), amountCents: cents, type: kind(),
      categoryId: kind() === "transfer" ? null : cat() || null, paymentMethodId: pay() || null,
      transactionDate: stamp, createdAt: entry?.createdAt ?? t, updatedAt: entry?.updatedAt ?? t,
      description: note().trim(), entryOrigin: entry?.entryOrigin ?? "manual",
      merchantName: entry?.merchantName ?? null, automationKind: entry?.automationKind ?? null,
      isUserEdited: entry?.isUserEdited ?? false };
    message.set("");
    Keyboard.dismiss();
    void s.write({ op: entry ? "edit" : "add", entry: next, remember: eligible() && remember() }, () => {
      if (!entry || period(stamp).start !== period(entry.transactionDate).start) s.selectMonth(stamp);
      route.onSaved?.();
      s.back();
      if (entry || draft || s.tab() !== "home") s.toast(entry ? "已更新流水" : "已记账");
    });
  }
  return { kind, amount, note, when, time, cat, pay, remember, eligible, message, now, change, save };
}
export type EntryForm = ReturnType<typeof createEntryForm>;

export function EntryEditor(props: Props & { route: EntryRoute }) {
  const s = props.s, entry = props.route.entry;
  const form = createEntryForm(s, props.route);
  const { kind, amount, note, when, time, cat, pay, remember, eligible, message, now, change, save } = form;
  const directory = entryCategories(s, form);
  const openCategory = categorySheet(s, directory);
  function remove() {
    if (!entry) return;
    s.confirm({ title: "删除这笔流水？", message: shortDate(entry.transactionDate) + " · " +
      (entry.description || kinds[entry.type]) + " " + money(entry.amountCents), submit: "确认删除",
      confirm: () => s.write({ op: "delete", id: entry.id, expected: entry.updatedAt }, s.back) });
  }
  return <>
    <Segment options={kinds} selected={kind()} change={change} />
    <Panel>
      <Field label="金额（元）" hint="0.00" id="amount" amount limit={12} value={amount} />
      <Field label="备注" id="note" hint="备注（选填）" limit={Math.max(120, entry?.description.length ?? 0)} value={note} hideLabel />
      <If when={kind() !== "transfer"}>
        <QuickCategories directory={directory} open={openCategory} dense={false} compact />
      </If>
    </Panel>
    <Panel gap={0} style={{ paddingVertical: 4 }}>
      <Links s={s} kind={kind()} cat={cat} pay={pay} openCategory={openCategory} />
      <If when={eligible()}>
        <Line /><Cell label="记住商户分类" detail={entry?.merchantName ?? ""} toggle={remember()} press={() => remember.set(!remember())} />
      </If>
      <If when={!!entry && entry.entryOrigin !== "manual"}>
        <Line /><Cell label="记账方式" value={entry?.entryOrigin === "notification" ? "支付通知" : "支付页面"} />
      </If>
    </Panel>
    <Panel gap={10}>
      <View style={row}>
        <View style={{ flex: 1.55 }}><Field label="日期" id="date" hint="年-月-日" value={when} limit={10} /></View>
        <View style={{ flex: 1 }}><Field label="时间" id="time" hint="时:分" value={time} limit={5} /></View>
      </View>
      <View style={between}>
        <Button label="昨天" small press={() => when.set(dayText(plusDays(now, -1)))} />
        <Button label="今天" small press={() => when.set(dayText(now))} />
        <Button label="选择日期" small icon="calendar" press={() => {
          Keyboard.dismiss(); s.go({ page: "date", initial: parseTime(when()) ?? now, choose: value => when.set(dayText(value)) });
        }} />
      </View>
    </Panel>
    <If when={message()}><Hint danger text={message()} /></If>
    <Footer s={s} save={save} />
    <If when={entry}><Button label="删除流水" danger icon="trash" press={remove} /></If>
  </>;
}

export function CalendarField(p: Props & { label: string; value: Signal<string>; hint?: string; fallback?: number }) {
  const open = () => {
    Keyboard.dismiss();
    p.s.go({ page: "date", initial: parseTime(p.value()) ?? p.fallback ?? p.s.now(),
      choose: day => p.value.set(dayText(day)) });
  };
  return <View style={{ gap: 4 }}>
    <View style={between}>
      <View style={{ flex: 1 }}><Hint text={p.label} /></View>
      <Circle label={"选择" + p.label} icon="calendar" size={36} plain press={open} />
    </View>
    <Field label={p.label} value={p.value} hideLabel hint={p.hint ?? "年-月-日"} limit={10} />
  </View>;
}

export function FilterEditor(props: Props) {
  const s = props.s;
  const f = s.filter();
  const query = signal(f.query), type = signal(f.type), cat = signal(f.categoryId), pay = signal(f.paymentId);
  const directory = entryCategories(s, { kind: type, cat, filter: true });
  const openCategory = categorySheet(s, directory);
  const from = signal(f.from), to = signal(f.to), min = signal(f.min), max = signal(f.max);
  const monthOnly = signal(f.monthOnly), message = signal("");
  const customDates = () => !!(from() || to());
  function apply() {
    const next = { query: query().trim(), type: type(), categoryId: cat(), paymentId: pay(), from: from(),
      to: to(), min: min(), max: max(), monthOnly: monthOnly() && !customDates() };
    message.set(checkFilter(next));
    if (message()) return;
    s.filter.set(next); s.back();
  }
  return <>
    <Field label="搜索" id="query" hint="备注、分类、商户或来源" value={query} submit={apply} hideLabel />
    <Segment options={{ "": "全部", ...kinds }} selected={type()} change={v => { type.set(v); cat.set(""); }} />
    <Panel gap={0} style={{ paddingVertical: 5 }}>
      <If when={type() !== "transfer"}>
        <View style={{ paddingVertical: 10 }}>
          <QuickCategories directory={directory} open={openCategory} dense={false} compact />
        </View>
        <Line />
      </If>
      <Links s={s} kind={type()} cat={cat} pay={pay} openCategory={openCategory} filter />
    </Panel>
    <Panel>
      <View style={between}>
        <Hint text="记账日期" />
        <Button small label={customDates() ? "自定义" : monthOnly() ? s.month().label : "全部时间"}
          press={() => { monthOnly.set(!customDates() && !monthOnly()); from.set(""); to.set(""); }} />
      </View>
      <View style={row}>
        <View style={{ flex: 1 }}><CalendarField s={s} label="开始日期" value={from} fallback={s.anchor()} /></View>
        <View style={{ flex: 1 }}><CalendarField s={s} label="结束日期" value={to} fallback={parseTime(from()) ?? s.anchor()} /></View>
      </View>
      <View style={row}>
        <View style={{ flex: 1 }}><Field label="最低金额" hint="不限" keyboard="decimal-pad" value={min} /></View>
        <View style={{ flex: 1 }}><Field label="最高金额" hint="不限" keyboard="decimal-pad" value={max} /></View>
      </View>
    </Panel>
    <View style={row}>
      <Button label="清除筛选" press={() => { s.filter.set(emptyFilter()); s.back(); }} />
      <Button label="应用筛选" primary grow press={apply} />
    </View>
    <If when={message()}><Hint text={message()} danger /></If>
  </>;
}

export function CalendarPage(p: Props & { initial?: number; choose?: (time: number) => void }) {
  const s = p.s;
  const date = signal(period(p.initial ?? s.anchor()).today);
  const grid = computed(() => calendar(date()));
  const map = computed(() => new Map(groupDays(inRange(s.book().transactions, period(date()).start,
    period(date()).end), s.cat()).map(group => [group.day, group])));
  const selected = () => map().get(date());
  function pick(value: number) {
    if (p.choose) p.choose(value);
    else { date.set(value); s.selectMonth(value); }
  }
  const move = (n: number) => { date.set(plusMonths(date(), n)); if (!p.choose) s.selectMonth(date()); };
  return <>
    <View style={between}>
      <View role="button" accessibilityLabel="今天" onPress={() => pick(period(s.now()).today)}
        style={{ flex: 1, minHeight: iconButtonSize, justifyContent: "center",
          paddingLeft: usableWidth() < 400 && fontScale() > 1.25 ? 0 : iconButtonSize + 10 }}>
        <Text adjustsFontSizeToFit minimumFontScale={0.6} style={{ fontSize: 20, color: palette().ink,
          fontWeight: "650", numberOfLines: 1 }}>{period(date()).label}</Text>
      </View>
      <GlassButtonGroup id="calendar-actions" buttons={[
        { label: "上月", icon: "back", press: () => move(-1) },
        { label: "下月", icon: "next", press: () => move(1) },
      ]} />
    </View>
    <Panel gap={7} padding={10}>
      <View style={{ ...row, gap: 0, paddingVertical: 7 }}>
        <Each of={weekdays}>{day => <View style={{ flex: 1, ...center }}><Hint text={day()} /></View>}</Each>
      </View>
      <Each of={grid()}>{week => (
        <View style={{ ...row, gap: 0 }}>
          <Each of={week()}>{day => (
            <View role="button" accessibilityLabel={dayText(day())} accessibilityState={{ selected: day() === date() }}
              onPress={() => pick(day())} pressedStyle={press()} style={{ flex: 1, ...center, minHeight: p.choose ? 42 : 53, gap: 5,
                borderRadius: 15, backgroundColor: day() === date() ? palette().ink :
                  day() === period(s.now()).today ? palette().inset : "transparent" }}>
              <Text style={{ ...numeric, fontSize: 15, color: date() === day() ? palette().inverse :
                period(day()).start === period(date()).start ? palette().ink : palette().dim }}>{new Date(day()).getDate()}</Text>
              <If when={!p.choose}>
                <Text style={{ fontSize: 10, numberOfLines: 1, color: date() === day() ? palette().inverse : palette().muted }}>
                  {map().get(day())?.expense ? "−" + calendarAmount(map().get(day())!.expense) :
                    map().get(day())?.income ? "+" + calendarAmount(map().get(day())!.income) : " "}
                </Text>
              </If>
            </View>
          )}</Each>
        </View>
      )}</Each>
    </Panel>
    <If when={!p.choose}>
      <Title text={shortDate(date())} sub={`支出 ${money(selected()?.expense ?? 0)}   收入 ${money(selected()?.income ?? 0)}`}>
        <Button label="补记一笔" small primary icon="plus" press={() => s.go({ page: "entry", day: date() })} />
      </Title>
      <EntryList s={s} flat entries={selected()?.entries ?? []} />
    </If>
  </>;
}
