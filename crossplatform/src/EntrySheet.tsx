import { computed, createAnimatedValue, Easing, effect, fontScale, Keyboard, keyboardFrame, linkedSignal, reduceMotion, safeArea, Scroll,
  signal, Text, View, windowSize, type AnimatedValue, type InputRef, type Signal } from "nsh";
import { Input, Sheet } from "nsh/base";
import { dayText, parseTime, plusDays } from "./dates";
import { addOrigin } from "./Dock";
import { kinds } from "./domain";
import { CalendarPage, createEntryForm, paymentOptions, type EntryForm } from "./EntryEditor";
import { CategoryPicker, entryCategories, QuickCategories, type Directory } from "./EntryCategories";
import { enterAmount, EntryKeypad } from "./EntryKeypad";
import { Icon, paymentSymbol } from "./icons";
import type { EntryRoute, LedgerState, SheetRoute } from "./ledger";
import { Button, center, Circle, Field, Hint, iconButtonSize, isDark, Line, numeric, OptionList, palette, press, row,
  scrollEdge, Segment, usableWidth } from "./ui";

type Pane = "amount" | "category" | "payment" | "date";
const titles = { amount: "记一笔", category: "选择分类", payment: "支付来源", date: "日期和时间" };

function dimensions(pane: Pane) {
  const keyboard = keyboardFrame().height;
  const room = windowSize().height - safeArea().top - Math.max(safeArea().bottom, keyboard);
  // A tall landscape keyboard can leave room for just the search and one row.
  const tight = pane === "category" && !!keyboard && room < 160;
  // Sheet lifts the popup by the part of the keyboard above the bottom inset.
  const bottom = safeArea().bottom + (tight ? 0 : 8);
  const available = room - 20;
  const wide = usableWidth() >= 520 && available < 590 && !keyboard;
  const portrait = Math.min(674, Math.max(548, windowSize().height * 0.8));
  const height = tight ? room : Math.min(Math.max(available, 140), keyboard ? 344 : wide ? 362 : portrait);
  const keypad = wide ? Math.min(height - 44, 280) : Math.max(216, Math.min(252, height - 400));
  const width = Math.min(wide ? 850 : 504, usableWidth() - 16);
  const padding = height >= 648 ? 18 : 12;
  const gap = wide ? 22 : padding === 18 ? 12 : 9;
  // The keypad stays put while a second level of categories opens above it.
  const fields = height - 25 - padding - (wide ? 0 : gap + (keyboard ? 50 : keypad));
  const dense = fields < 318, compact = fields < 357;
  const short = !!keyboard && fields < 198;
  const noteOnly = !!keyboard && fields < 134;
  const details = noteOnly ? 44 : dense ? 88 : compact ? 92 : 100;
  const spacing = dense ? 4 : compact ? 7 : 10;
  return { height, bottom, keypad, width, wide, keyboard, padding, gap, fields, dense, compact, short, tight, noteOnly, details, spacing };
}

type Size = ReturnType<typeof dimensions>;

export function EntrySheet(p: { s: LedgerState }) {
  const s = p.s;
  // Keep the outgoing form through the closing animation, but give a new
  // request its own form even if it interrupts that animation.
  const panels = computed<SheetRoute[]>(previous => {
    const route = s.sheet();
    return route ? [route] : previous ?? [];
  });
  const pane = linkedSignal<Pane>(() => panels()[0]?.page === "entryCategory" ? "category" : "amount");
  const size = computed(() => dimensions(pane()));
  const zoom = createAnimatedValue(0);
  effect(() => {
    const show = !!s.sheet();
    if (reduceMotion()) zoom.set(1);
    else if (show) void zoom.spring(1, { stiffness: 310, damping: 29, mass: 0.85 });
    else void zoom.timing(0, { duration: 285, easing: Easing.inOut(Easing.quad) });
  });
  function back(dismiss = false) {
    if (!s.sheet() || s.busy() || s.prompt()) return;
    Keyboard.dismiss();
    if (!dismiss && s.sheet()?.page === "entry" && pane() !== "amount") pane.set("amount");
    else s.back();
  }
  return <Sheet open={!!s.sheet()} accessibilityLabel={titles[pane()]} closeOnSwipe={!s.busy()} autoFocus={false}
    onOpenChange={event => { if (!event.open) back(event.reason !== "cancel"); }}
    backdropStyle={{ backgroundColor: isDark() ? "#0000008A" : "#13172247" }}
    popupStyle={{ alignItems: "center", paddingBottom: size().bottom, overflow: "visible" }}>
    <Each of={panels()}>{route =>
      <EntryPanel s={s} route={route()} pane={pane} size={size()} zoom={zoom} back={() => back()} />
    }</Each>
  </Sheet>;
}

type PanelProps = { s: LedgerState; pane: Signal<Pane>; size: Size; back: () => void };

function EntryPanel(p: PanelProps & { route: SheetRoute; zoom: AnimatedValue }) {
  // Retain the opening source until Sheet finishes sliding out. It owns the
  // vertical slide and interactive drag. Scale around the button as it moves.
  const route = p.route;
  const fromDock = route.page === "entry" && route.fromDock;
  const zoom = p.zoom;
  const shape = computed(() => {
    if (!fromDock || reduceMotion()) return undefined;
    const origin = addOrigin();
    const grow = (from: number, to: number) => zoom.interpolate({ inputRange: [0, 1], outputRange: [from, to] });
    return [{ translateX: grow(origin.x, 0) }, { translateY: grow(origin.y, 0) },
      { scaleX: grow(60 / p.size.width, 1) }, { scaleY: grow(42 / p.size.height, 1) }];
  });
  return <View testID="entry-sheet" style={{ width: p.size.width, height: p.size.height,
      borderRadius: p.size.tight ? 22 : 36, overflow: "hidden",
      backgroundColor: isDark() ? "#1C1D20" : "#F6F7FA",
      borderWidth: 0.8, borderColor: isDark() ? "#FFFFFF26" : "#FFFFFFEF",
      transformOrigin: "50% 0%", transform: shape(),
      opacity: fromDock ? zoom.interpolate({ inputRange: [0, 0.5], outputRange: [0, 1] }) : 1 }}>
    <If when={!p.size.tight}>
      <View testID="entry-grip" style={{ ...center, height: 23 }}>
        <View style={{ width: 38, height: 4, borderRadius: 4, backgroundColor: isDark() ? "#FFFFFF43" : "#14172235" }} />
      </View>
    </If>
    <View style={{ flex: 1, paddingHorizontal: p.size.padding, paddingBottom: p.size.tight ? 0 : p.size.padding }}>
      {route.page === "entryCategory"
        ? <CategoryPane directory={route.directory} size={p.size} back={p.back} />
        : <EntryBody s={p.s} route={route} pane={p.pane} size={p.size} back={p.back} />}
    </View>
  </View>;
}

function CategoryPane(p: { directory: Directory; size: Size; back: () => void }) {
  function choose(id: string) {
    p.directory.pick(id);
    p.back();
  }
  return <CategoryPicker directory={p.directory} width={p.size.width - p.size.padding * 2 - 2} short={p.size.short}
    back={p.back} choose={choose} />;
}

function EntryBody(p: PanelProps & { route: EntryRoute }) {
  const { s, pane } = p;
  const f = createEntryForm(s, p.route);
  const directory = entryCategories(s, f);
  const select = (next: Pane) => { Keyboard.dismiss(); pane.set(next); };
  const setAmount = (value: string) => { f.amount.set(value); f.message.set(""); };
  const issue = () => f.message() || s.error();
  const amountHeight = () => {
    const { fields, details, short, keyboard, dense, compact, spacing } = p.size;
    const primary = dense ? 52 : compact ? 60 : 74;
    const secondary = directory.selected()?.children.length ? (dense ? 38 : 49) : 0;
    const choices = keyboard ? 0 : primary + secondary + spacing;
    return Math.max(short ? 32 : 42, fields - details - choices - spacing - (short ? 0 : 48 + spacing));
  };
  const amountFont = () => Math.min(issue() || p.size.short ? 28 : p.size.compact ? 44 : 54,
    Math.floor(amountHeight() * 0.8),
    Math.floor((p.size.width * (p.size.wide ? 0.5 : 1) - 95) / Math.max(1, f.amount().length * 0.61)));
  return <If when={pane() === "amount"} else={
    <If when={pane() === "category"} else={
      <View style={{ flex: 1 }}>
        <Scroll testID="entry-options" keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag" style={{ flex: 1 }}
          scrollbarInset={{ top: iconButtonSize }} fadingEdgeLength={{ start: scrollEdge, end: 12 }}>
          <View style={{ gap: 12, paddingBottom: 8 }}>
            <View testID="entry-options-title" style={{ minHeight: iconButtonSize, paddingLeft: iconButtonSize + 10, justifyContent: "center" }}>
              <Text role="header" adjustsFontSizeToFit minimumFontScale={0.7}
                style={{ color: palette().ink, fontSize: 19, fontWeight: "650", numberOfLines: 1 }}>{titles[pane()]}</Text>
            </View>
            <If when={pane() === "date"} else={
              <OptionList options={paymentOptions(s)} selected={f.pay()}
                choose={value => { f.pay.set(value); select("amount"); }} />
            }>
              <EntryDate s={s} f={f} done={() => select("amount")} />
            </If>
          </View>
        </Scroll>
        <View style={{ position: "absolute", top: 0, left: 0 }}>
          <Circle label="返回" icon="back" press={p.back} />
        </View>
      </View>
    }>
      <CategoryPane directory={directory} size={p.size} back={p.back} />
    </If>
  }>
    <View style={{ flex: 1, flexDirection: p.size.wide ? "row" : "column", gap: p.size.gap }}>
      <Scroll style={{ flex: 1 }} testID="entry-fields" keyboardShouldPersistTaps="handled" scrollbar={false}>
        <View style={{ gap: p.size.spacing }}>
          <If when={!p.size.short}>
            <View style={{ ...row, gap: 12 }}>
              <View style={{ flex: 1 }}><Segment options={kinds} selected={f.kind()} change={f.change} /></View>
              <Circle label="返回" icon="close" size={42} press={p.back} />
            </View>
          </If>
          <View style={{ height: amountHeight(), justifyContent: "center", paddingHorizontal: 6 }}>
            <View style={{ ...row, gap: 9 }}>
              <Text style={{ ...numeric, fontSize: p.size.short ? 22 : 32, color: palette().ink }}>¥</Text>
              <Input accessibilityLabel="金额（元）" testID="amount" value={f.amount()} placeholder="0.00"
                keyboardType="decimal-pad" maxLength={12} onChange={e => setAmount(e.value)} onSubmit={Keyboard.dismiss}
                style={{ ...numeric, flex: 1, color: palette().ink, placeholderColor: palette().dim,
                  fontSize: amountFont(), letterSpacing: -1 }} />
              <If when={directory.selected() && f.amount().length < 7}>
                <Text style={{ maxWidth: "44%", color: palette().muted, fontSize: 13, numberOfLines: 1 }}>{s.cat().category(f.cat())}</Text>
              </If>
            </View>
            <If when={issue()}><View role="alert"><Hint danger text={issue()} /></View></If>
          </View>
          <If when={!p.size.keyboard}>
            <If when={f.kind() !== "transfer"} else={
              <View style={{ ...row, height: p.size.dense ? 52 : p.size.compact ? 60 : 74, paddingHorizontal: 6 }}>
                <Icon name="transfer" color={palette().muted} size={18} />
                <Hint text="转账不计入收支" />
              </View>
            }>
              <QuickCategories directory={directory} open={() => select("category")}
                dense={p.size.dense} compact={p.size.compact} />
            </If>
          </If>
          <Details s={s} f={f} open={select} size={p.size} />
        </View>
      </Scroll>
      <If when={!p.size.keyboard} else={
        <View style={row}>
          <Button label="收起键盘" icon="down" press={Keyboard.dismiss} />
          <Button label="保存" primary grow disabled={s.busy()} press={f.save} />
        </View>
      }>
        <View style={{ width: p.size.wide ? "48%" : "100%", alignSelf: "center" }}>
          <EntryKeypad height={p.size.keypad} disabled={s.busy()} input={value => setAmount(enterAmount(f.amount(), value))} save={f.save} />
        </View>
      </If>
    </View>
  </If>;
}

function Details(p: { s: LedgerState; f: EntryForm; open: (next: Pane) => void; size: Size }) {
  const { s, f } = p;
  let noteInput: InputRef | undefined;
  const payment = () => s.cat().payment(f.pay()) || "支付来源";
  const date = () => f.when() + "  " + f.time();
  const narrow = () => p.size.width * (p.size.wide ? 0.5 : 1) < 360;
  const h = () => p.size.noteOnly ? p.size.details : (p.size.details - 1) / 2;
  return <View testID="entry-details" style={{ height: p.size.details, paddingHorizontal: narrow() ? 11 : 15,
    borderRadius: p.size.noteOnly ? 18 : 23, borderCurve: "continuous",
    backgroundColor: isDark() ? "#FFFFFF0D" : "#FFFFFFC7",
    boxShadow: isDark() ? "inset 0 1px 1px #FFFFFF0F" : "inset 0 1px 1px #FFFFFF" }}>
    <If when={!p.size.noteOnly}>
      <View style={{ ...row, height: h(), gap: narrow() ? 8 : 12 }}>
        <View role="button" testID="entry-date" accessibilityLabel="选择日期" accessibilityValue={{ text: date() }}
          pressedStyle={press()} onPress={() => p.open("date")}
          style={{ ...row, height: h(), gap: narrow() ? 5 : 8, flex: 1.85 }}>
          <Icon name="calendar" color={palette().muted} size={18} />
          <Text adjustsFontSizeToFit minimumFontScale={0.76} style={{ flexShrink: 1, numberOfLines: 1, fontVariant: "tabular-nums",
            color: palette().ink, fontSize: narrow() ? 13 : 14.5, fontWeight: "500" }}>{date()}</Text>
          <If when={!narrow()}><Icon name="down" color={palette().subtle} size={13} /></If>
        </View>
        <View style={{ width: 1, height: 16, backgroundColor: palette().line }} />
        <View role="button" testID="entry-payment" accessibilityLabel="支付来源" accessibilityValue={{ text: payment() }}
          pressedStyle={press()} onPress={() => p.open("payment")}
          style={{ ...row, height: h(), gap: narrow() ? 5 : 8, flex: 1 }}>
          <Icon name={paymentSymbol(payment())} color={palette().muted} size={19} />
          <Text adjustsFontSizeToFit minimumFontScale={0.85} style={{ flex: 1, numberOfLines: 1,
            color: palette().ink, fontWeight: "500", fontSize: narrow() ? 13.5 : 14.5 }}>{payment()}</Text>
          <Icon name="down" color={palette().subtle} size={13} />
        </View>
      </View>
      <Line />
    </If>
    <View testID="entry-note-row" style={{ ...row, gap: 0, height: h() }}>
      <View accessible={false} onPress={() => noteInput?.focus()} style={{ justifyContent: "center", width: 28, height: h() }}>
        <Icon name="edit" color={palette().muted} size={18} />
      </View>
      <Input ref={input => { noteInput = input; }} accessibilityLabel="备注" testID="note" value={f.note()} placeholder="添加备注" maxLength={120}
        onChange={e => f.note.set(e.value)} onSubmit={Keyboard.dismiss} returnKeyType="done"
        style={{ flex: 1, height: h(), color: palette().ink, fontSize: 15, placeholderColor: palette().subtle }} />
      <If when={f.note()}>
        <View role="button" accessibilityLabel="清空备注" pressedStyle={press()} onPress={() => f.note.set("")}
          style={{ ...center, width: 34, height: h() }}>
          <View style={{ ...center, width: 19, height: 19, borderRadius: 10, backgroundColor: palette().inset }}>
            <Icon name="close" size={12} color={palette().muted} />
          </View>
        </View>
      </If>
    </View>
  </View>;
}

function EntryDate(p: { s: LedgerState; f: EntryForm; done: () => void }) {
  const { f } = p;
  const time = signal(f.time());
  const error = signal("");
  function pick(value: number) {
    const date = dayText(value);
    const clock = time().replace(/^(\d{1,2})(\d{2})$/, (_, hour: string, minute: string) =>
      hour.padStart(2, "0") + ":" + minute);
    if (parseTime(date, clock) === null) { error.set("请检查时间，格式为 12:30"); return; }
    f.when.set(date);
    f.time.set(clock);
    f.message.set("");
    p.done();
  }
  return <>
    <View style={{ ...row, flexWrap: "wrap" }}>
      <View style={{ flexGrow: 1, flexBasis: 28 + 52 * fontScale() }}>
        <Field label="时间" id="time" value={time} limit={5} hideLabel keyboard="numbers-and-punctuation" />
      </View>
      <View style={{ ...row, flexGrow: 1 }}>
        <Button label="昨天" small grow press={() => pick(plusDays(f.now, -1))} />
        <Button label="今天" small grow press={() => pick(f.now)} />
        <Button label="完成" primary small grow press={() => pick(parseTime(f.when()) ?? f.now)} />
      </View>
    </View>
    <If when={error()}><Hint danger text={error()} /></If>
    <CalendarPage s={p.s} initial={parseTime(f.when()) ?? f.now} choose={pick} />
  </>;
}
