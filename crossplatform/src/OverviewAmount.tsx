import { Canvas, cleanup, computed, createAnimatedValue, Easing, effect, fontScale, linkedSignal, reduceMotion, Text, View,
  type AnimatedNode, type CanvasRenderingContext2D, type CanvasSize, type TextLayoutLine } from "nsh";
import { money } from "./domain";
import { numeric } from "./ui";

const fontSize = 46, letterSpacing = -1.2;
const settle = Easing.bezier(0.25, 0.36, 0.32, 1);
type Change = { from: number; to: number; fromWidth?: number; toWidth?: number };

function drawAmount(c: CanvasRenderingContext2D, size: CanvasSize, change: Change, progress: AnimatedNode) {
  const old = money(change.from).slice(1), next = money(change.to).slice(1);
  const length = Math.max(old.length, next.length);
  // Keep cents aligned for a carry. For a much larger jump, anchor the
  // leading digits instead of carrying the old amount across the whole card.
  const align = (text: string) => Math.abs(old.length - next.length) <= 2 ? text.padStart(length) : text.padEnd(length);
  const from = align(old), to = align(next);
  const direction = change.to > change.from ? 1 : -1;
  const em = fontSize * fontScale();
  c.font = `600 ${em}px sans-serif`;
  c.fontVariantNumeric = "tabular-nums";
  c.textBaseline = "middle";
  c.fillStyle = "#FFFFFF";
  const advance = (ch: string) => c.measureText(ch).width + letterSpacing;
  const prefix = advance("¥"), digit = advance("0"), point = advance(".");
  const column = (ch: string) => ch === " " ? 0 : ch === "." ? point : digit;
  const natural = (text: string) => prefix + digit * (text.length - 1) + point - letterSpacing;
  const start = natural(old), end = natural(next);
  const layout = progress.interpolate({ inputRange: [0, 1], outputRange: [0, 1],
    easing: next.length > old.length ? Easing.bezier(0.26, 0.28, 0.24, 1) : Easing.bezier(0.4, 0, 0.25, 1) });
  const blend = (a: number, b: number) => layout.mul(b - a).add(a);
  // Interpolate the fitted width so even the widest intermediate frame fits.
  const fitted = blend(Math.min(start, change.fromWidth ?? size.width), Math.min(end, change.toWidth ?? size.width));
  const scale = fitted.div(blend(start, end));
  c.translate(0, size.height / 2);
  c.scale(scale, scale);
  c.fillText("¥", 0, 0);
  c.translate(prefix, 0);

  function drawDigit(ch: string, distance: AnimatedNode, sign: number, width: AnimatedNode | null) {
    if (ch === " ") return;
    c.save();
    const opacity = distance.interpolate({ inputRange: [0, 0.36, 0.9], outputRange: [1, 0.8, 0] });
    c.globalAlpha = width ? opacity.mul(width) : opacity;
    c.translate(0, distance.mul(sign * em * 0.7));
    c.scale(width ?? 1, distance.mul(-0.42).add(1));
    c.fillText(ch, 0, 0);
    c.restore();
  }
  const changes = Array.from(to).filter((ch, i) => ch !== from[i]).length;
  const stagger = Math.min(0.065, 0.24 / Math.max(1, changes - 1));
  let index = 0;
  for (let i = 0; i < length; i++) {
    if (from[i] === to[i]) {
      c.fillText(to[i], 0, 0);
      c.translate(column(to[i]), 0);
      continue;
    }
    const delay = stagger * index++;
    const roll = progress.interpolate({ inputRange: [delay, 1 - (changes - 1) * stagger + delay],
      outputRange: [0, 1], easing: settle });
    const width = from[i] === " " ? layout : to[i] === " " ? layout.mul(-1).add(1) : null;
    drawDigit(from[i], roll, -direction, width);
    drawDigit(to[i], roll.mul(-1).add(1), direction, width);
    c.translate(blend(column(from[i]), column(to[i])), 0);
  }
}

export function OverviewAmount(p: { cents: number }) {
  const progress = createAnimatedValue(1);
  let measured: { cents: number; width: number } | undefined;
  let playing: Change | null = null;
  const transition = computed<{ target: number; roll: Change | null }>(last => {
    const target = p.cents, from = last?.target ?? target;
    if (reduceMotion() || from === target) return { target, roll: null };
    // A quick tap back reverses the current motion in place.
    if (playing?.from === target || playing?.to === target) return { target, roll: playing };
    return { target, roll: { from, to: target, fromWidth: measured?.cents === from ? measured.width : undefined } };
  });
  const change = linkedSignal(() => transition().roll);
  // The platform may shrink a long amount in discrete font-size steps.
  // Use its actual advance at both ends so handing back to Text doesn't jump.
  function measure(line?: TextLayoutLine) {
    if (!line || line.text !== money(p.cents)) return;
    const width = line.bounds.size.width;
    measured = { cents: p.cents, width };
    if (playing?.to === p.cents && playing.toWidth !== width) {
      playing = { ...playing, toWidth: width };
      change.set(playing);
    }
  }
  effect(() => {
    const { target, roll } = transition();
    if (roll !== playing) progress.set(roll ? 0 : 1);
    playing = roll;
    if (!roll) return;
    const reverse = roll.from === target;
    let active = true;
    void progress.timing(reverse ? 0 : 1, { duration: reverse ? 300 : 420, easing: Easing.linear })
      .then(({ finished }) => {
        if (!active || !finished) return;
        playing = null;
        change.set(null);
      });
    return () => { active = false; };
  });
  cleanup(() => progress.set(1));
  // Leave sizing and accessibility to one real text. Only the two actual
  // amounts are drawn during the transition, with all frames driven natively.
  return <View style={{ overflow: "hidden", minHeight: 54 * fontScale(), justifyContent: "center" }}>
    <Text testID="overview-amount" adjustsFontSizeToFit minimumFontScale={0.4} onTextLayout={e => measure(e.lines[0])}
      style={{ ...numeric, color: change() ? "transparent" : "#FFFFFF", fontSize, letterSpacing, numberOfLines: 1 }}>
      {money(p.cents)}
    </Text>
    <If when={change()}>
      <Canvas testID="overview-roll" accessibilityElementsHidden importantForAccessibility="no-hide-descendants"
        style={{ position: "absolute", top: 0, bottom: 0, left: 0, right: 0, pointerEvents: "none" }}
        draw={(c, size) => { const active = change(); if (active) drawAmount(c, size, active, progress); }} />
    </If>
  </View>;
}
