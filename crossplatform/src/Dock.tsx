import { cleanup, computed, createAnimatedValue, effect, lifecycle, linkedSignal, reduceMotion, signal, Text, View,
  type GestureResponderEvent, type PanEvent } from "nsh";
import { Haptics } from "nsh/mobile";
import type { LedgerState, Tab } from "./ledger";
import { Icon } from "./icons";
import { center, duration, glass, isDark, palette, press, row, sideNavigation, usableWidth } from "./ui";

export const tabs: Record<Tab, string> = { home: "概览", analytics: "分析", plans: "计划", settings: "设置" };
const keys = Object.keys(tabs) as Tab[];
const height = 54;
const last = keys.length - 1;
const clamp = (n: number, max: number) => Math.max(0, Math.min(max, n));

function GlassTabs(props: { s: LedgerState }) {
  const s = props.s;
  const width = signal(0);
  const step = () => sideNavigation() ? height : width() / keys.length;
  const selected = () => keys.indexOf(s.tab());
  // A preview belongs to just one page, orientation and foreground session.
  const track = computed(() => ({ index: selected(), size: step(), vertical: sideNavigation(), state: lifecycle() }));
  const preview = linkedSignal<number | null>(() => { track(); return null; });
  const active = () => preview() ?? selected();
  const lifted = () => preview() !== null;

  // Native pan drives the lens between slots. Only the nearest label changes in JS.
  const base = createAnimatedValue(0), travel = createAnimatedValue(0);
  const distance = base.add(travel);
  const offset = computed(() => {
    const bound = Math.max(1, last * step());
    return distance.interpolate({ inputRange: [0, bound], outputRange: [0, bound] });
  });
  // The glass stretches briefly between two centres, then returns to its original width.
  const stretch = computed(() => {
    const stops = Array.from({ length: last * 2 + 1 }, (_, i) => i * Math.max(1, step()) / 2);
    return offset().interpolate({ inputRange: stops, outputRange: stops.map((_, i) => i % 2 ? 1.12 : 1) });
  });
  let finger: { id: number; slot: number; start: number; local: number; moving: boolean } | undefined;
  let hold: ReturnType<typeof setTimeout> | undefined;
  function align(animate: boolean) {
    clearTimeout(hold);
    finger = undefined;
    travel.set(0);
    const target = selected() * step();
    if (!animate || reduceMotion()) base.set(target);
    else void base.spring(target, { stiffness: 520, damping: 37, mass: 0.85 });
  }
  function settle() {
    preview.set(null);
    align(true);
  }
  let previous: ReturnType<typeof track> | undefined;
  effect(() => {
    const next = track();
    align(!!previous && previous.index !== next.index && previous.size === next.size &&
      previous.vertical === next.vertical && next.state === "active");
    previous = next;
  });
  cleanup(() => clearTimeout(hold));

  function down(slot: number, e: GestureResponderEvent) {
    if (!step() || e.touches.length > 1) { settle(); return; }
    clearTimeout(hold);
    const local = sideNavigation() ? e.locationY : e.locationX;
    finger = { id: e.identifier, slot, start: sideNavigation() ? e.pageY : e.pageX,
      local: clamp(local, step()), moving: false };
    hold = setTimeout(() => {
      if (!finger || finger.moving) return;
      preview.set(slot);
      if (reduceMotion()) base.set(slot * step());
      else void base.spring(slot * step(), { stiffness: 580, damping: 39 });
    }, 95);
  }
  function at(slot: number, delta: number) {
    const inside = finger?.slot === slot ? finger.local : step() / 2;
    return clamp(Math.floor(slot + (inside + delta) / step()), last);
  }
  function start(slot: number, e: PanEvent) {
    clearTimeout(hold);
    if (!finger || finger.slot !== slot || !step()) return;
    finger.moving = true;
    base.set((slot - 0.5) * step() + finger.local);
    preview.set(at(slot, sideNavigation() ? e.translation.y : e.translation.x));
  }
  function move(e: GestureResponderEvent) {
    if (!finger?.moving || e.identifier !== finger.id) return;
    const next = at(finger.slot, (sideNavigation() ? e.pageY : e.pageX) - finger.start);
    if (next !== preview()) {
      preview.set(next);
      if (!reduceMotion()) Haptics.selection();
    }
  }
  function end(slot: number, e: PanEvent) {
    const delta = sideNavigation() ? e.translation.y : e.translation.x;
    const across = sideNavigation() ? e.translation.x : e.translation.y;
    if (!finger?.moving || !step()) { settle(); return; }
    const next = at(slot, delta);
    base.set(clamp((slot - 0.5) * step() + finger.local + delta, last * step()));
    if (e.cancelled || Math.abs(across) > 64) settle();
    else select(next);
  }
  function select(slot: number) {
    if (slot === selected() || s.busy()) settle();
    else s.page(keys[slot]);
  }
  return <View role="tablist" testID="dock" style={{ ...glass(), flex: sideNavigation() ? undefined : 1,
    width: sideNavigation() ? 66 : undefined, borderRadius: 40, padding: 5 }}>
    <View onLayout={e => width.set(e.bounds.size.width)}
      style={{ ...row, gap: 0, width: "100%", flexDirection: sideNavigation() ? "column" : "row",
        height: sideNavigation() ? height * keys.length : height }}>
      <If when={step() > 0}>
        <View testID="dock-indicator" style={{ position: "absolute", left: 0, top: 0, pointerEvents: "none",
          width: sideNavigation() ? "100%" : step(), height,
          transform: sideNavigation() ?
            [{ translateY: offset() }, { scaleY: lifted() && !reduceMotion() ? stretch() : 1 }] :
            [{ translateX: offset() }, { scaleX: lifted() && !reduceMotion() ? stretch() : 1 }] }}>
          <View testID="dock-glass" style={{ ...glass(), flex: 1, borderRadius: 34,
            glassEffect: lifted() ? "clear" : "regular",
            glassTintColor: isDark() ? "#11131796" : lifted() ? "#91A0B637" : "#10131A12",
            backgroundColor: lifted() ? (isDark() ? "#B5C0D61C" : "#FFFFFF46") : palette().inset,
            backgroundImage: lifted() ? "linear-gradient(138deg, #FFFFFF4D 0%, #FFFFFF03 41%, #FFFFFF05 64%, #FFFFFF34 100%)" : undefined,
            borderColor: lifted() ? "#FFFFFFCB" : palette().line,
            boxShadow: lifted() ? "0 5px 16px #00000028, inset 0 1px 2px #FFFFFFC4, inset 0 -1px 2px #FFFFFF84" :
              "0 1px 3px #00000009, inset 0 1px 1px #FFFFFF38",
            transform: lifted() && !reduceMotion() ? "scale(1.14, 1.16)" : "scale(1)",
            transitionProperty: "transform, background-color, border-color", transitionDuration: duration(),
            transitionTimingFunction: "cubic-bezier(0.22, 0.9, 0.28, 1.12)" }} />
        </View>
      </If>
      <Each of={keys}>{(tab, index) => (
        <View role="tab" testID={"tab-" + tab()} accessibilityLabel={tabs[tab()]}
          accessibilityState={{ selected: selected() === index(), pressed: lifted() && active() === index() }}
          pan={sideNavigation() ? { y: travel } : { x: travel }}
          onTouchStart={e => down(index(), e)} onTouchMove={move}
          onTouchEnd={() => { if (!finger?.moving) settle(); }} onTouchCancel={settle}
          onPanStart={e => start(index(), e)} onPanEnd={e => end(index(), e)}
          onPress={() => select(index())}
          style={{ ...center, flex: 1, height, borderRadius: 32, width: sideNavigation() ? "100%" : undefined }}>
          <View style={{ ...center, gap: 3, pointerEvents: "none",
            transform: active() === index() && lifted() && !reduceMotion() ? "scale(1.09)" : "scale(1)",
            transitionProperty: "transform", transitionDuration: duration() }}>
            <Icon name={tab()} size={21} color={active() === index() ? palette().ink : palette().muted}
              weight={active() === index() ? 2.15 : 1.7} />
            <Text style={{ color: active() === index() ? palette().ink : palette().muted,
              fontWeight: active() === index() ? "700" : "500", fontSize: 11 }}>{tabs[tab()]}</Text>
          </View>
        </View>
      )}</Each>
    </View>
  </View>;
}

export function Dock(props: { s: LedgerState }) {
  const s = props.s;
  return <View style={{ position: "absolute", ...center, pointerEvents: "box-none",
    left: sideNavigation() ? Math.max(12, (usableWidth() - 790) / 2) : 0,
    bottom: sideNavigation() ? 0 : 14, top: sideNavigation() ? 0 : undefined, width: sideNavigation() ? 66 : "100%" }}>
    <View style={{ ...row, gap: 12, width: "100%", maxWidth: 500,
      flexDirection: sideNavigation() ? "column" : "row", paddingHorizontal: sideNavigation() ? 0 : 18 }}>
      <GlassTabs s={s} />
      <View role="button" accessibilityLabel="记一笔" testID="记一笔" onPress={() => s.go({ page: "entry" })}
        pressedStyle={press()} style={{ ...center, width: 64, height: 64, borderRadius: 34,
          backgroundColor: palette().ink, borderWidth: 1.2, borderColor: isDark() ? "#FFFFFFB0" : "#444547",
          boxShadow: "0 7px 16px #0000002E, inset 0 1px 1px #FFFFFF4D", transitionProperty: "transform", transitionDuration: duration() }}>
        <Icon name="plus" color={palette().inverse} size={30} weight={1.9} />
      </View>
    </View>
  </View>;
}
