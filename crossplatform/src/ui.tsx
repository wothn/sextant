import { colorScheme, platform, reduceMotion, safeArea, Scroll, signal, Text, View, windowSize, type AnimatedValue, type JSX, type Signal, type ViewStyle, type KeyboardType } from "nsh";
import { Input } from "nsh/base";
import { Icon } from "./icons";
import type { LedgerState, Option } from "./ledger";

const light = {
  page: "#F2F3F5", ink: "#101113", muted: "#606267", subtle: "#73767D", dim: "#92959C",
  solid: "#FFFFFF", panel: "#FFFFFFDC", inset: "#0000000B", line: "#00000012", rim: "#FFFFFFF0",
  shadow: "#1012180D", glass: "#FFFFFFAC", tint: "#FFFFFF65", wash: "#FFFFFF88", inverse: "#FFFFFF",
  negative: "#AC3037", dangerBg: "#AE20200D",
};
const dark = {
  page: "#08090A", ink: "#F9F9FA", muted: "#B6B8BC", subtle: "#A1A4AA", dim: "#8F9199",
  solid: "#1B1C1E", panel: "#202124E6", inset: "#FFFFFF10", line: "#FFFFFF18", rim: "#FFFFFF23",
  shadow: "#00000030", glass: "#191A1BD4", tint: "#17171977", wash: "#22232688", inverse: "#0B0C0D",
  negative: "#FF9999", dangerBg: "#FF999912",
};
export const isDark = () => colorScheme() === "dark";
export const palette = () => isDark() ? dark : light;
export const duration = () => reduceMotion() ? 0 : 190;
export const usableWidth = () => windowSize().width - safeArea().left - safeArea().right;
export function sideNavigation() {
  const w = usableWidth(), h = windowSize().height - safeArea().top - safeArea().bottom;
  return w >= 640 && h >= 310 && (w > h || w >= 880);
}
export const row = { flexDirection: "row", alignItems: "center", gap: 10 } as const;
export const pageFrame = { width: "100%", maxWidth: 660, alignSelf: "center", paddingHorizontal: 18 } as const;
export const pageTop = 8;
export const iconButtonSize = 44;
export const headerHeight = 62;
export const scrollEdge = 24;
export const between = { ...row, justifyContent: "space-between" } as const;
export const center = { justifyContent: "center", alignItems: "center" } as const;
export const numeric = { fontVariant: "tabular-nums", fontWeight: "600" } as const;
export const press = () => reduceMotion() ? { opacity: 0.7 } : { opacity: 0.8, transform: "scale(0.96)" };
// NSH falls back to a plain blur on older systems. Keep the stronger fill
// there so text remains legible over a message of the opposite color.
const osVersion = parseInt(platform.version, 10);
const nativeGlass = platform.os === "android" ? osVersion >= 33 :
  (platform.os === "ios" || platform.os === "macos") && osVersion >= 26;
export const glass = (interactive = false): ViewStyle => ({
  glassEffect: interactive && !reduceMotion() ? "regular interactive" : "regular",
  glassTintColor: palette().tint, backdropFilter: "blur(22px)",
  backgroundColor: nativeGlass ? (isDark() ? "#191A1B94" : "#FFFFFF55") : palette().glass,
  borderWidth: 0.8, borderColor: palette().rim,
  boxShadow: `0 6px 22px ${palette().shadow}, inset 0 1px 0 ${palette().rim}`,
  borderCurve: "continuous",
});
export function controlGlass(interactive = false): ViewStyle {
  const base = glass(interactive);
  if (!nativeGlass) return base;
  return { ...base, glassTintColor: isDark() ? palette().tint : "#FFFFFF24",
    backgroundColor: isDark() ? "#191A1B25" : "#FFFFFF20",
    borderColor: isDark() ? "#FFFFFF32" : "#FFFFFFC0",
    boxShadow: isDark() ? "0 4px 14px #00000038, inset 0 1px 1px #FFFFFF18"
      : "0 4px 14px #20253512, inset 0 1px 1px #FFFFFFA0" };
}

export function Panel(p: { children?: JSX.Element; padding?: number; gap?: number; style?: ViewStyle }) {
  return <View style={{ padding: p.padding ?? 18, gap: p.gap ?? 14, borderRadius: 25, borderCurve: "continuous",
    backgroundColor: palette().panel, borderWidth: 0.8, borderColor: palette().rim,
    boxShadow: `0 4px 18px ${palette().shadow}`, ...p.style }}>{p.children}</View>;
}
export function Title(p: { text: string; sub?: string; children?: JSX.Element }) {
  return <View style={{ ...between, paddingHorizontal: 3 }}>
    <View style={{ flex: 1, gap: 4 }}>
      <Text role="header" style={{ color: palette().ink, fontSize: 19, fontWeight: "700" }}>{p.text}</Text>
      <If when={p.sub}><Hint text={p.sub!} /></If>
    </View>
    {p.children}
  </View>;
}
export function Hint(p: { text: string; danger?: boolean }) {
  return <Text style={{ color: p.danger ? palette().negative : palette().muted, fontSize: 13, lineHeight: 20 }}>{p.text}</Text>;
}
export function Line() { return <View style={{ height: 0.7, backgroundColor: palette().line }} />; }
export function OptionList(p: { options: Option[]; selected: string; choose: (value: string) => void }) {
  const search = signal("");
  const options = () => p.options.filter(o => (o.label + (o.detail ?? "")).includes(search().trim()));
  return <>
    <If when={p.options.length > 9}><Field label="搜索选项" hint="搜索" value={search} hideLabel /></If>
    <Panel gap={0} style={{ paddingVertical: 5 }}>
      <Each of={options()} key={o => o.id}>{(o, index) => (
        <View>
          <If when={index() && o().icon}><Line /></If>
          <Cell label={o().label} icon={o().icon} detail={o().detail} selected={o().id === p.selected}
            press={() => p.choose(o().id)} />
        </View>
      )}</Each>
      <If when={!options().length}><Empty text="没有匹配项" icon="search" /></If>
    </Panel>
  </>;
}
export function Meter(p: { ratio: number; height?: number }) {
  const fraction = () => Math.max(0, Math.min(p.ratio, 1));
  return <View role="progressbar" accessibilityValue={{ min: 0, max: 100, now: Math.round(fraction() * 100) }}
    style={{ height: p.height ?? 6, backgroundColor: palette().inset, borderRadius: 8, overflow: "hidden" }}>
    <View style={{ backgroundColor: p.ratio > 1 ? palette().negative : palette().ink, height: "100%",
      width: "100%", borderRadius: 8, transformOrigin: "left center", transform: `scaleX(${fraction()})`,
      transitionProperty: "transform", transitionDuration: duration() }} />
  </View>;
}

export type Action = () => void;
export function Button(p: { label: string; press: Action; primary?: boolean; small?: boolean; icon?: string;
  danger?: boolean; grow?: boolean; disabled?: boolean; id?: string; plain?: boolean }) {
  const fg = () => p.danger ? palette().negative : p.primary ? palette().inverse : palette().ink;
  return <View testID={p.id} role="button" accessibilityLabel={p.label} accessibilityState={{ disabled: !!p.disabled }}
    onPress={() => { if (!p.disabled) p.press(); }} pressedStyle={press()}
    style={{ ...row, ...center, gap: 6, minHeight: p.small ? 38 : 50, borderRadius: 30,
      paddingHorizontal: p.small ? 12 : 18, opacity: p.disabled ? 0.45 : 1,
      flexGrow: p.grow ? 1 : 0, flexShrink: 1,
      transitionProperty: "transform, background-color", transitionDuration: duration(),
      backgroundColor: p.plain ? "transparent" : p.primary ? palette().ink : p.danger ? palette().dangerBg : palette().inset }}>
    <If when={p.icon}><Icon name={p.icon!} color={fg()} size={p.small ? 16 : 19} /></If>
    <Text style={{ color: fg(), fontWeight: "600", fontSize: p.small ? 13 : 16 }}>{p.label}</Text>
  </View>;
}
type IconAction = { icon: string; label: string; press: Action };
export function Circle(p: IconAction & { plain?: boolean; primary?: boolean; size?: number }) {
  return <View role="button" accessibilityLabel={p.label} testID={p.label} pressedStyle={press()} onPress={p.press}
    style={{ ...center, ...(p.primary ? { backgroundColor: palette().ink } : p.plain ? {} : controlGlass(true)),
      borderRadius: 40, flexShrink: 0, width: p.size ?? iconButtonSize, height: p.size ?? iconButtonSize }}>
    <Icon name={p.icon} size={p.icon === "plus" ? 27 : 21} color={p.primary ? palette().inverse : palette().ink} />
  </View>;
}
export function GlassButtonGroup(p: { id: string; buttons: IconAction[] }) {
  return <View testID={p.id} style={{ ...controlGlass(), ...row, gap: 0, flexShrink: 0, height: iconButtonSize,
    paddingHorizontal: 2, borderRadius: iconButtonSize / 2 }}>
    <Each of={p.buttons} key={button => button.label}>{button => (
      <Circle plain icon={button().icon} label={button().label} press={button().press} />
    )}</Each>
  </View>;
}
// One moving surface keeps its position through rapid retargets and window resizes.
function SelectionTrack(p: { count: number; index: number; compact?: boolean; children: JSX.Element }) {
  const width = signal(0);
  const unit = () => width() / Math.max(1, p.count);
  return <View onLayout={e => width.set(e.bounds.size.width)}
    style={{ ...row, gap: 0, width: p.compact ? undefined : "100%" }}>
    <If when={!p.compact && unit() > 0 && p.index >= 0}>
      <View style={{ position: "absolute", top: 0, left: 0, pointerEvents: "none",
        width: unit(), height: "100%",
        backgroundColor: palette().solid, borderRadius: 32, borderCurve: "continuous",
        boxShadow: `0 2px 7px ${palette().shadow}, inset 0 1px 1px #FFFFFF2E`,
        transform: `translateX(${unit() * p.index}px)`, transitionProperty: "transform",
        transitionDuration: reduceMotion() ? 0 : 300, transitionTimingFunction: "cubic-bezier(0.22, 0.94, 0.31, 1.06)" }} />
    </If>
    {p.children}
  </View>;
}
export function Segment<T extends string>(p: { options: Record<T, string>; selected: T; change: (value: T) => void; compact?: boolean }) {
  return <View style={{ borderRadius: 30, padding: 4, backgroundColor: palette().inset }}>
    <SelectionTrack compact={p.compact} count={Object.keys(p.options).length} index={Object.keys(p.options).indexOf(p.selected)}>
    <Each of={Object.keys(p.options) as T[]}>{key => (
      <View role="button" accessibilityLabel={p.options[key()]} accessibilityState={{ selected: p.selected === key() }}
        pressedStyle={press()} onPress={() => p.change(key())}
        style={{ ...center, borderRadius: 24, flex: p.compact ? undefined : 1, paddingHorizontal: p.compact ? 14 : 5,
          minHeight: p.compact ? 34 : 40, backgroundColor: p.compact && p.selected === key() ? palette().solid : "transparent",
          boxShadow: p.compact && p.selected === key() ? `0 2px 7px ${palette().shadow}` : "none",
          transitionProperty: "background-color", transitionDuration: duration() }}>
        <Text style={{ color: p.selected === key() ? palette().ink : palette().muted,
          fontWeight: p.selected === key() ? "600" : "500", fontSize: 14 }}>{p.options[key()]}</Text>
      </View>
    )}</Each>
    </SelectionTrack>
  </View>;
}
export function Cell(p: { label: string; value?: string; icon?: string; detail?: string; press?: Action;
  selected?: boolean; toggle?: boolean; danger?: boolean; children?: JSX.Element; id?: string }) {
  return <View testID={p.id} role={p.toggle !== undefined ? "switch" : p.press ? "button" : undefined}
    accessibilityLabel={p.label} accessibilityState={{ checked: p.toggle, selected: p.selected }}
    pressedStyle={p.press ? { opacity: 0.58 } : undefined} onPress={p.press}
    style={{ ...row, minHeight: 54, paddingVertical: 10, paddingHorizontal: 3 }}>
    <If when={p.icon}><View style={{ ...center, width: 34, height: 34, backgroundColor: palette().inset, borderRadius: 12 }}>
      <Icon name={p.icon!} color={palette().ink} size={19} />
    </View></If>
    <View style={{ gap: 3, flex: 1 }}>
      <Text style={{ color: p.danger ? palette().negative : palette().ink, fontSize: 15, fontWeight: "500" }}>{p.label}</Text>
      <If when={p.detail}><Hint text={p.detail!} /></If>
    </View>
    <If when={p.value}><Text style={{ maxWidth: "55%", color: palette().muted, fontSize: 14, textAlign: "right", numberOfLines: 2 }}>{p.value}</Text></If>
    {p.children}
    <If when={p.toggle !== undefined}>
      <View style={{ width: 45, height: 27, borderRadius: 16, padding: 3, backgroundColor: p.toggle ? palette().ink : palette().dim,
        transitionProperty: "background-color", transitionDuration: duration() }}>
        <View style={{ width: 21, height: 21, borderRadius: 11, backgroundColor: p.toggle ? palette().inverse : "#FFFFFF",
          transform: p.toggle ? "translateX(18px)" : "translateX(0px)", transitionProperty: "transform", transitionDuration: duration() }} />
      </View>
    </If>
    <If when={p.toggle === undefined && (p.selected || (p.press && p.selected === undefined))}>
      <Icon name={p.selected ? "check" : "next"} color={p.selected ? palette().ink : palette().dim} size={17} />
    </If>
  </View>;
}
export function Field(p: { label: string; value: Signal<string>; hint?: string; id?: string; amount?: boolean;
  limit?: number; masked?: boolean; multiline?: boolean; keyboard?: KeyboardType; hideLabel?: boolean; submit?: Action }) {
  return <View style={{ gap: 8, flexShrink: 1 }}>
    <If when={!p.hideLabel}><Hint text={p.label} /></If>
    <Input testID={p.id ?? p.label} accessibilityLabel={p.label} value={p.value()} onChange={e => p.value.set(e.value)}
      placeholder={p.hint ?? p.label} maxLength={p.limit ?? 200} keyboardType={p.keyboard ?? (p.amount ? "decimal-pad" : "default")}
      masked={p.masked} autoCapitalize="none" autoCorrect={false} multiline={p.multiline} onSubmit={p.submit}
      style={{ backgroundColor: palette().inset, color: palette().ink, placeholderColor: palette().subtle, padding: 14,
        minHeight: p.multiline ? 96 : 48, borderRadius: 16, fontSize: p.amount ? 30 : 16,
        fontWeight: p.amount ? "600" : "400" }} />
  </View>;
}
export function Empty(p: { text: string; detail?: string; icon?: string; children?: JSX.Element }) {
  return <View style={{ ...center, gap: 9, paddingVertical: 26, paddingHorizontal: 16 }}>
    <View style={{ ...center, width: 54, height: 54, backgroundColor: palette().inset, borderRadius: 19, marginBottom: 4 }}>
      <Icon name={p.icon ?? "note"} color={palette().muted} size={27} weight={1.45} />
    </View>
    <Text style={{ fontSize: 16, color: palette().ink, fontWeight: "600" }}>{p.text}</Text>
    <If when={p.detail}><Hint text={p.detail!} /></If>
    {p.children}
  </View>;
}
export function Footer(p: { s: LedgerState; save: Action; label?: string }) {
  return <View style={row}>
    <Button label="取消" press={() => p.s.requestBack()} disabled={p.s.busy()} />
    <Button label={p.label ?? "保存"} press={p.save} disabled={p.s.busy()} primary grow />
  </View>;
}
export function PageBody(p: { children?: JSX.Element; tab?: boolean; id?: string; overlap?: number;
  scroll?: AnimatedValue; refresh?: Action; refreshing?: boolean }) {
  const top = () => p.overlap ?? 0;
  const aboveDock = () => p.tab && !sideNavigation();
  return <Scroll style={{ flex: 1, marginTop: -top() }} keyboardDismissMode="on-drag" keyboardShouldPersistTaps="handled"
    scrollbarInset={{ top: top(), bottom: aboveDock() ? 90 : 0 }}
    scrollValue={p.scroll} fadingEdgeLength={{ start: scrollEdge, end: aboveDock() ? 36 : 12 }}
    testID={p.id ?? (p.tab ? "tab-body" : "page-body")} onRefresh={p.refresh} refreshing={p.refreshing}>
    <View style={{ ...pageFrame, gap: 16, paddingTop: top() + pageTop,
      paddingBottom: aboveDock() ? 122 : 36 }}>{p.children}</View>
  </Scroll>;
}
