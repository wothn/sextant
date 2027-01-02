import { Animated, cleanup, computed, createAnimatedValue, Easing, effect, lifecycle, reduceMotion, safeArea, ShaderEffect, shadersAvailable, signal, Text, untracked, View, windowSize,
  type CompositeAnimation, type GestureResponderEvent, type PanEvent } from "nsh";
import { Haptics } from "nsh/mobile";
import type { LedgerState, Tab } from "./ledger";
import { DockIcon, Icon } from "./icons";
import { dockLens, dragLens } from "./dockLens";
import { center, controlGlass, isDark, palette, press, row, sideNavigation, usableWidth } from "./ui";

export const tabs: Record<Tab, string> = { home: "概览", analytics: "分析", plans: "计划", settings: "设置" };
const keys = ["home", "analytics", "add", "plans", "settings"] as const;
const pages = keys.filter(key => key !== "add");
const height = 60;
const maxBarWidth = 500;
const padding = 5;
const inset = 14;
const addHeight = 42;
const railLeft = () => Math.max(12, (usableWidth() - 790) / 2);
// Offset from the bottom centre of the window to the top centre of the +
// button, in the coordinate system of a closed bottom sheet.
export function addOrigin() {
  const halfBar = height / 2 + padding;
  return sideNavigation() ? {
    x: safeArea().left + railLeft() + halfBar - windowSize().width / 2,
    y: (safeArea().top - safeArea().bottom - windowSize().height - addHeight) / 2,
  } : { x: 0, y: -safeArea().bottom - inset - halfBar - addHeight / 2 };
}
const last = keys.length - 1;
const clamp = (n: number, max: number) => Math.max(0, Math.min(max, n));
const overrun = 80;
const cancelDistance = 64;
const followSpring = { stiffness: 560, damping: 34, mass: 0.75 };

function GlassTabs(props: { s: LedgerState }) {
  const s = props.s;
  const width = signal(0);
  const step = () => sideNavigation() ? 54 : width() / keys.length;
  const selected = () => keys.indexOf(s.tab());
  // A preview belongs to just one page, orientation and foreground session.
  const track = computed(() => ({ index: selected(), size: step(), vertical: sideNavigation(),
    state: lifecycle(), reduced: reduceMotion() }));
  const preview = signal<number | null>(null);
  const dragFrom = signal<number | null>(null);
  const material = signal<"rest" | "drag" | "tap">("rest");
  // Keep one compositor for the full tap, including both resting frames.
  const useLens = () => !reduceMotion() && shadersAvailable();

  // Measure from the first tab's centre. Split the add button between the two
  // neighbouring tabs, keeping a centre tie on the side we came from.
  const ranges = computed(() => {
    const size = Math.max(1, step());
    const middle = keys.indexOf("add");
    const split = middle * size + ((dragFrom() ?? selected()) < middle ? 1 : -1);
    const edges = [-size, size * 0.5, split, size * 3.5, size * 5];
    return pages.map((tab, i) => ({ tab, slot: keys.indexOf(tab), low: edges[i], high: edges[i + 1] }));
  });
  function target(position: number) {
    return ranges().find(range => position < range.high)?.slot ?? last;
  }

  // Native pan drives both the lens and the highlighted glyphs on the same frame.
  const base = createAnimatedValue(0), travel = createAnimatedValue(0), elevation = createAnimatedValue(0);
  const engaged = createAnimatedValue(1);
  const lift = elevation.mul(engaged);
  // Let the glass follow a small pull off-axis. Only the material moves, so
  // dragging diagonally never shifts the buttons or their hit targets.
  const pull = createAnimatedValue(0);
  const sway = lift.mul(pull.interpolate({ inputRange: [-60, -18, 0, 18, 60], outputRange: [-5, -3, 0, 3, 5] }));
  const distance = base.add(travel);
  const offset = computed(() => {
    const bound = Math.max(1, last * step());
    const rest = selected() * step();
    const position = distance.sub(rest).mul(engaged).add(rest);
    if (reduceMotion()) return position.interpolate({ inputRange: [0, bound], outputRange: [0, bound] });
    // Resist a pull past either end without changing which page will open.
    return position.interpolate({
      inputRange: [-overrun, -20, 0, bound, bound + 20, bound + overrun],
      outputRange: [-6, -3, 0, bound, bound + 3, bound + 6],
    });
  });
  const progress = computed(() => offset().div(Math.max(1, last * step())));
  // The trailing spring stretches the contour along the drag axis. Keep
  // its face flat and ease the stretch at either end to fit the screen.
  const tail = createAnimatedValue(0);
  const stretch = lift.mul(distance.sub(tail).interpolate({
    inputRange: [-48, -4, 4, 48], outputRange: [1, 0, 0, 1],
  }));
  const across = lift.mul(8 / height).add((height - 2) / height).sub(stretch.mul(0.06));
  const along = computed(() => {
    const bound = Math.max(40, last * step());
    const room = offset().interpolate({
      inputRange: [-6, 0, 16, bound - 16, bound, bound + 6], outputRange: [0, 0.6, 1, 1, 0.6, 0],
    });
    const extra = lift.mul(20).add(room.mul(lift.add(stretch)).mul(12));
    return extra.div(Math.max(1, step())).add(0.96);
  });
  // Both rendering paths use the same dimensions, including during a reversal.
  const halfSpan = computed(() => along().mul(step() / 2));
  const halfDepth = across.mul(height / 2);
  let animation: CompositeAnimation | undefined;
  function interrupt() {
    const running = animation;
    animation = undefined;
    running?.stop();
  }
  function play(next: CompositeAnimation) {
    animation = next;
    void next.start().then(({ finished }) => {
      if (!finished || animation !== next) return;
      animation = undefined;
      engaged.set(1);
      material.set("rest");
    });
  }
  function raise(slot: number) {
    if (preview() === null) {
      interrupt();
      engaged.set(1);
      material.set("drag");
      if (!reduceMotion()) void elevation.spring(1, { stiffness: 650, damping: 32, mass: 0.75 });
    }
    preview.set(slot);
  }
  // Timing starts at the current native values, even on a fast reversal. The
  // contour stays visible across the opaque add button, then lands once.
  function glide(target: number, slots: number) {
    const ms = 300 + 42 * (slots - 1);
    const rise = 100, fall = 140;
    engaged.set(1);
    material.set("tap");
    play(Animated.parallel([
      Animated.timing(base, { toValue: target, duration: ms, easing: Easing.bezier(0.32, 0.08, 0.40, 1) }),
      Animated.timing(tail, { toValue: target, duration: ms, easing: Easing.bezier(0.45, 0.04, 0.48, 1) }),
      Animated.sequence([
        Animated.timing(elevation, { toValue: 0.94, duration: rise, easing: Easing.out(Easing.quad) }),
        Animated.delay(ms - rise - fall),
        Animated.timing(elevation, { toValue: 0, duration: fall, easing: Easing.inOut(Easing.quad) }),
      ]),
    ]));
  }
  let finger: { id: number; slot: number; start: number; cross: number; origin: number;
    position: number; trailing: number; velocity: number } | undefined;
  let hold: ReturnType<typeof setTimeout> | undefined;
  function align(animate: boolean, slots = 0) {
    clearTimeout(hold);
    const drag = dragFrom() !== null ? finger : undefined;
    finger = undefined;
    dragFrom.set(null);
    const wasRaised = drag !== undefined || preview() !== null;
    preview.set(null);
    interrupt();
    const target = selected() * step();
    // Transfer the entire pull (including the resisted part) to the landing
    // spring before clearing the native pan, even on a system cancellation.
    if (drag) base.set(clamp(drag.position + overrun, last * step() + 2 * overrun) - overrun);
    travel.set(0);
    if (!animate || reduceMotion()) {
      base.set(target);
      tail.set(target);
      pull.set(0);
      elevation.set(0);
      engaged.set(1);
      material.set("rest");
    } else if (slots && !wasRaised) {
      pull.set(0);
      glide(target, slots);
    } else {
      const delta = drag ? target - drag.position : 0;
      const velocity = drag && delta * drag.velocity > 0 ?
        Math.sign(delta) * Math.min(Math.abs(delta) * 16, Math.abs(drag.velocity), 520) : 0;
      play(Animated.parallel([
        Animated.spring(base, { toValue: target, stiffness: 470, damping: 31, mass: 0.85, velocity }),
        Animated.spring(tail, { toValue: target, ...followSpring }),
        Animated.spring(pull, { toValue: 0, stiffness: 400, damping: 33, mass: 0.85 }),
        Animated.spring(elevation, { toValue: 0, stiffness: 470, damping: 34, mass: 0.8 }),
      ]));
    }
  }
  const settle = () => align(true);
  let previous: ReturnType<typeof track> | undefined;
  effect(() => {
    const next = track();
    const slots = previous && previous.size === next.size && previous.vertical === next.vertical &&
      previous.state === "active" && next.state === "active" ? Math.abs(next.index - previous.index) : 0;
    untracked(() => align(slots > 0, slots));
    previous = next;
  });
  cleanup(() => { clearTimeout(hold); interrupt(); });

  function down(slot: number, e: GestureResponderEvent) {
    if (!step() || e.touches.length > 1) { settle(); return; }
    clearTimeout(hold);
    pull.set(0);
    const local = sideNavigation() ? e.locationY : e.locationX;
    const origin = (slot - 0.5) * step() + clamp(local, step());
    finger = { id: e.identifier, slot, start: sideNavigation() ? e.pageY : e.pageX, cross: sideNavigation() ? e.pageX : e.pageY,
      origin, position: origin, trailing: slot * step(), velocity: 0 };
    const pressIn = () => {
      if (!finger || dragFrom() !== null) return;
      raise(slot);
      if (reduceMotion()) base.set(slot * step());
      else {
        void base.spring(slot * step(), { stiffness: 660, damping: 39, mass: 0.75 });
        void tail.spring(slot * step(), followSpring);
      }
    };
    if (slot === selected()) pressIn();
    else hold = setTimeout(pressIn, 145);
  }
  function up() {
    if (!finger || dragFrom() !== null) return;
    clearTimeout(hold);
    finger = undefined;
    // A tap is committed by onPress. Never start a spring to the old page
    // between touch-up and press. Undo a held preview only if no press follows.
    if (preview() !== null) hold = setTimeout(settle, 0);
  }
  function displacement(e: PanEvent) {
    const axis = sideNavigation() ? "y" : "x";
    return e.value?.[axis] ?? e.translation[axis];
  }
  function start(slot: number, e: PanEvent) {
    clearTimeout(hold);
    if (!finger || finger.slot !== slot || !step()) return;
    dragFrom.set(slot);
    finger.position = finger.origin + displacement(e);
    finger.trailing = finger.position;
    const attached = preview() === slot;
    raise(target(finger.position));
    updatePreview(finger.position, sideNavigation() ? e.translation.x : e.translation.y);
    if (reduceMotion() || !attached) base.set(finger.origin);
    else void base.spring(finger.origin, { stiffness: 950, damping: 44, mass: 0.7 });
    if (!reduceMotion()) void tail.spring(finger.position, followSpring);
  }
  // Pulling well clear of the bar withdraws the preview immediately. Keep
  // tracking the same pointer so returning to the bar resumes the gesture.
  function updatePreview(position: number, drift: number) {
    const next = Math.abs(drift) > cancelDistance ? null : target(position);
    if (next === preview()) return;
    if (next === null || preview() === null) {
      const active = next === null ? 0 : 1;
      if (reduceMotion()) engaged.set(active);
      else void engaged.spring(active, followSpring);
    }
    preview.set(next);
    if (next !== null && !reduceMotion()) Haptics.selection();
  }
  function move(e: GestureResponderEvent) {
    if (!finger || dragFrom() === null || e.identifier !== finger.id) return;
    finger.position = finger.origin + (sideNavigation() ? e.pageY : e.pageX) - finger.start;
    if (!reduceMotion() && Math.abs(finger.position - finger.trailing) > 4) {
      finger.trailing = finger.position;
      void tail.spring(finger.position, followSpring);
    }
    updatePreview(finger.position, (sideNavigation() ? e.pageX : e.pageY) - finger.cross);
  }
  function end(slot: number, e: PanEvent) {
    const drift = sideNavigation() ? e.translation.x : e.translation.y;
    if (!finger || dragFrom() !== slot || !step()) { settle(); return; }
    finger.position = finger.origin + displacement(e);
    if (e.cancelled || Math.abs(drift) > cancelDistance) settle();
    else {
      finger.velocity = sideNavigation() ? e.velocity.y : e.velocity.x;
      select(target(finger.position));
    }
  }
  function select(slot: number) {
    const key = keys[slot];
    if (key === "add" || slot === selected() || s.busy()) {
      if (dragFrom() !== null || preview() !== null) settle();
    } else s.page(key);
  }
  function label(tab: Tab) {
    const slot = keys.indexOf(tab);
    const highlighted = () => (preview() ?? selected()) === slot;
    const muted = () => isDark() ? "#B8BBC2" : "#60646C";
    // A JS touch callback may arrive after the lens has crossed another tab.
    // Switch the two drawings at the very same boundaries used on release.
    const ink = computed(() => {
      const { low, high } = ranges().find(range => range.tab === tab)!;
      return offset().interpolate({ inputRange: [low - 0.5, low + 0.5, high - 0.5, high + 0.5],
        outputRange: [0, 1, 1, 0] });
    });
    const glyph = (filled: () => boolean) => {
      const color = () => filled() ? palette().ink : muted();
      return <View style={{ ...center, gap: 2, pointerEvents: "none" }}>
        <DockIcon tab={tab} color={color()} selected={filled()} />
        <Text maxFontSizeMultiplier={1.5} style={{ color: color(), fontWeight: filled() ? "700" : "500", fontSize: 12,
          numberOfLines: 1 }}>{tabs[tab]}</Text>
      </View>;
    };
    return <View role="tab" testID={"tab-" + tab} accessibilityLabel={tabs[tab]}
      accessibilityState={{ selected: selected() === slot, pressed: preview() === slot }}
      pan={sideNavigation() ? { x: pull, y: travel } : { x: travel, y: pull }}
      onTouchStart={e => down(slot, e)} onTouchMove={move}
      onTouchEnd={up} onTouchCancel={settle}
      onPanStart={e => start(slot, e)} onPanEnd={e => end(slot, e)}
      onPress={() => select(slot)}
      style={{ ...center, flex: 1, height, width: sideNavigation() ? "100%" : undefined }}>
      <If when={material() === "drag"} else={glyph(highlighted)}>
        <View accessibilityElementsHidden style={{ pointerEvents: "none", opacity: ink().mul(-1).add(1) }}>{glyph(() => false)}</View>
        <View accessibilityElementsHidden style={{ ...center, pointerEvents: "none", position: "absolute", top: 0, bottom: 0,
          left: 0, right: 0, opacity: ink() }}>{glyph(() => true)}</View>
      </If>
    </View>;
  }
  return <View role="tablist" testID="dock" style={{
    ...controlGlass(), width: "100%", padding, borderRadius: 40, borderWidth: 0,
    boxShadow: isDark() ? "0 6px 20px #0000004D, inset 0 1px 1px #FFFFFF30" :
      "0 6px 22px #20253518, inset 0 1px 1px #FFFFFFE6" }}>
    <View onLayout={e => width.set(e.bounds.size.width)} style={{ width: "100%",
      height: sideNavigation() ? step() * keys.length : height }}>
      <If when={step() > 0 && !useLens()}>
        <View testID="dock-indicator" style={{ position: "absolute", left: 0, top: 0, pointerEvents: "none",
          width: sideNavigation() ? height : step(), height: sideNavigation() ? step() : height,
          transform: sideNavigation() ?
            [{ translateY: offset() }, { translateX: sway }, { scaleY: along() }, { scaleX: across }] :
            [{ translateX: offset() }, { translateY: sway }, { scaleX: along() }, { scaleY: across }] }}>
          <View testID="dock-glass" style={{ flex: 1, borderRadius: 50,
            backgroundColor: preview() !== null ? (isDark() ? "#FFFFFF47" : "#151A2333") :
              isDark() ? "#FFFFFF2A" : "#151A2319" }}>
            <View style={{ flex: 1, opacity: lift, borderRadius: 50, borderWidth: 1, borderColor: "#FFFFFF9C",
              boxShadow: isDark() ? "0 4px 10px #00000040" : "0 4px 10px #11192625" }} />
          </View>
        </View>
      </If>
      <ShaderEffect testID={"dock-" + material()} source={useLens() ? (material() === "drag" ? dragLens : dockLens) : undefined}
        progress={progress()} maxSampleOffset={32}
        uniforms={{ lift, sway, halfSpan: halfSpan(), halfDepth, vertical: sideNavigation() ? 1 : 0,
          dark: isDark() ? 1 : 0 }}
        style={{ ...row, gap: 0, width: "100%", height: "100%", flexDirection: sideNavigation() ? "column" : "row" }}>
        {label("home")}
        {label("analytics")}
        <View role="button" accessibilityLabel="记一笔" testID="记一笔" onPress={() => s.go({ page: "entry", fromDock: true })}
          pressedStyle={press()} style={{ ...center, flex: 1, height, width: sideNavigation() ? "100%" : undefined }}>
          <View style={{ ...center, pointerEvents: "none", width: "80%", maxWidth: 60, height: addHeight, borderRadius: 25,
            backgroundColor: palette().ink, backgroundImage: isDark() ?
              "linear-gradient(145deg, #FFFFFF 0%, #EBEEF2 100%)" : "linear-gradient(145deg, #34363C 0%, #0E0F11 68%)",
            boxShadow: "0 2px 5px #00000018, inset 0 1px 1px #FFFFFF3B" }}>
            <Icon name="plus" color={palette().inverse} size={27} weight={3.1} />
          </View>
        </View>
        {label("plans")}
        {label("settings")}
      </ShaderEffect>
    </View>
  </View>;
}

export function Dock(props: { s: LedgerState }) {
  // Android can keep a blank shader texture after its bounds change. The
  // rail has a fixed size, but the bottom bar also resizes in split screen.
  const surface = () => sideNavigation() ? "rail" : "bar-" + Math.min(maxBarWidth, usableWidth());
  return <View style={{ position: "absolute", ...center, pointerEvents: "box-none",
    left: sideNavigation() ? railLeft() : 0,
    bottom: sideNavigation() ? 0 : inset, top: sideNavigation() ? 0 : undefined, width: sideNavigation() ? height + 2 * padding : "100%" }}>
    <View style={{ width: "100%", maxWidth: maxBarWidth, paddingHorizontal: sideNavigation() ? 0 : 14 }}>
      <Each of={[surface()]} key={size => size}>
        {() => <GlassTabs s={props.s} />}
      </Each>
    </View>
  </View>;
}
