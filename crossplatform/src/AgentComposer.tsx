import { cleanup, computed, effect, fontScale, Keyboard, keyboardFrame, reduceMotion, signal, untracked,
  Scroll, Text, View, windowSize, type InputRef, type JSX } from "nsh";
import { Input, Popover } from "nsh/base";
import { BackHandler } from "nsh/mobile";
import { Icon } from "./icons";
import { center, Circle, isDark, palette, press, row, usableWidth } from "./ui";

type MenuItem = { label: string; icon?: string; selected?: boolean };

export function ComposerMenu(p: {
  label: string; caption?: string; title?: string; open: boolean; change: (open: boolean) => void;
  items: MenuItem[]; choose: (item: MenuItem) => void;
}) {
  const limit = () => Math.max(56, Math.min(320, windowSize().height - keyboardFrame().height - 160));
  return <Popover open={p.open} onOpenChange={e => p.change(e.open)} placement="top" align="start" offset={6} margin={12}
    style={p.caption ? { flex: 1, height: 44 } : { width: 44, height: 44 }}
    trigger={<View testID={p.label} role="button" accessibilityLabel={p.label} accessibilityState={{ expanded: p.open }}
      pressedStyle={press()} onPress={() => p.change(!p.open)}
      style={{ ...row, height: 44, width: "100%", paddingHorizontal: p.caption ? 2 : 6, gap: 4,
        justifyContent: p.caption ? "flex-start" : "center" }}>
      <If when={p.caption} else={<Icon name="plus" size={27} color={palette().ink} />}>
        <Text adjustsFontSizeToFit minimumFontScale={0.85}
          style={{ flexShrink: 1, fontSize: 14, color: palette().ink, fontWeight: "600",
            numberOfLines: 1, textOverflow: "ellipsis-middle" }}>{p.caption}</Text>
        <View testID="model-chevron" style={{ ...center, flexShrink: 0, pointerEvents: "none",
          transform: p.open ? "rotate(180deg)" : "rotate(0deg)", transitionProperty: "transform",
          transitionDuration: reduceMotion() ? 0 : 150 }}>
          <Icon name="down" size={16} weight={2} color={palette().ink} />
        </View>
      </If>
    </View>}
    popupStyle={{ width: Math.min(usableWidth() - 24, p.caption ? 276 : 188), padding: 6, borderRadius: 18,
      backgroundColor: palette().solid, boxShadow: `0 6px 24px #0000001C, 0 0 0 1px ${palette().line}`,
      transitionProperty: "opacity, transform", transitionDuration: reduceMotion() ? 0 : 140 }}
    popupStartingStyle={{ opacity: 0, transform: "scale(0.96)" }}>
    <Scroll style={{ maxHeight: limit() }} keyboardShouldPersistTaps="always">
      <If when={p.title}>
        <Text style={{ fontSize: 14, color: palette().subtle, paddingHorizontal: 12, paddingVertical: 8 }}>{p.title}</Text>
      </If>
      <Each of={p.items} key={item => item.label}>{item => (
        <View testID={item().label} role="button" accessibilityLabel={item().label}
          accessibilityState={{ selected: item().selected }} onPress={() => { p.change(false); p.choose(item()); }}
          hoverStyle={{ backgroundColor: palette().inset }} pressedStyle={{ backgroundColor: palette().inset }}
          style={{ ...row, minHeight: 46, paddingHorizontal: 12, paddingVertical: 9, borderRadius: 12 }}>
          <If when={item().icon}><Icon name={item().icon!} size={19} color={palette().ink} /></If>
          <Text style={{ flex: 1, fontSize: 16, color: palette().ink }}>{item().label}</Text>
          <If when={item().selected}><Icon name="check" size={18} color={palette().ink} /></If>
        </View>
      )}</Each>
    </Scroll>
  </Popover>;
}

// Keep the native editor (including its selection and composing text) mounted.
// Only its side insets and the space reserved for the bottom actions change.
function expansion(focused: () => boolean, editing: () => boolean, blur: () => void) {
  const progress = signal(0);
  let peak = 0, frame: number | undefined;
  let settle: ReturnType<typeof setTimeout> | undefined;
  function animate(target: number) {
    cancelAnimationFrame(frame);
    const from = untracked(progress);
    if (reduceMotion() || from === target) { progress.set(target); return; }
    let start: number | undefined;
    function step(now: number) {
      start ??= now;
      const t = Math.min(1, (now - start) / 240);
      progress.set(from + (target - from) * (1 - (1 - t) ** 3));
      if (t < 1) frame = requestAnimationFrame(step);
    }
    frame = requestAnimationFrame(step);
  }
  let open = false, closing = false;
  effect(() => {
    const height = keyboardFrame().height;
    const active = focused(), edit = editing();
    clearTimeout(settle);
    if (edit || !active && height >= peak) peak = 0;
    else if (active && height > peak) peak = height;
    if (peak && height < peak) {
      // The page already moves with the IME. Follow its closing frames without
      // starting another 240ms animation after it has disappeared.
      cancelAnimationFrame(frame);
      closing = true;
      progress.set(height / peak);
      if (!height) {
        open = closing = false;
        peak = 0;
        if (active) blur();
      } else {
        // A keyboard can also resize in place, e.g. when hiding suggestions.
        settle = setTimeout(() => {
          peak = active ? height : 0;
          open = active;
          closing = false;
          animate(active ? 1 : 0);
        }, 100);
      }
      return;
    }
    const next = edit || active;
    if (closing || open !== next) {
      closing = false;
      open = next;
      animate(next ? 1 : 0);
    }
  });
  cleanup(() => { cancelAnimationFrame(frame); clearTimeout(settle); });
  return progress;
}

export function AgentComposer(p: {
  value: string; placeholder: string; editing: boolean; running: boolean; hasAttachments: boolean;
  editorRef: (ref: InputRef) => void; limit: number; availableHeight: number;
  sendLabel: string; change: (text: string) => void; attachment: JSX.Element; send: () => void; stop: () => void;
  onFocus: () => void; cancelEdit: () => void; active: boolean; children?: JSX.Element;
}) {
  let editor: InputRef | undefined;
  const focused = signal(false), content = signal(0);
  const collapse = () => { focused.set(false); editor?.blur(); };
  const progress = expansion(focused, () => p.editing, collapse);
  effect(() => { if (p.editing) editor?.focus(); });
  effect(() => {
    if (!p.active || (!focused() && !p.editing)) return;
    return BackHandler.on("press", () => {
      if (focused()) { Keyboard.dismiss(); collapse(); }
      else p.cancelEdit();
      return true;
    });
  });
  const left = () => !p.running && !p.editing;
  const line = () => Math.ceil(22 * fontScale());
  const height = computed(() => {
    const single = Math.max(46, line() + 22);
    // Keep the toolbar, outer insets and at least one chat row above the IME.
    const lines = Math.max(0, Math.min(4, Math.floor((p.availableHeight - 140 - single) / line())));
    return Math.min(single + lines * line() * progress(), Math.max(single, Math.ceil(content()) + 22));
  });
  const inset = () => Math.round(49 * (1 - progress()));
  const submit = () => {
    if (!p.value.trim() && !p.hasAttachments) editor?.focus();
    else p.send();
  };
  return <View testID="composer-layout" style={{ height: height() + Math.round(48 * progress()) }}>
    <Input ref={ref => { editor = ref; p.editorRef(ref); }} testID="composer" value={p.value} onChange={e => p.change(e.value)}
      multiline={focused() || p.editing || progress() > 0} maxLength={p.limit} placeholder={p.placeholder} accessibilityLabel="消息"
      onFocus={() => { focused.set(true); p.onFocus(); }} onBlur={() => focused.set(false)}
      onContentSizeChange={e => content.set(e.size.height)}
      style={{ height: height(), marginLeft: left() ? inset() : 0, marginRight: inset(), paddingVertical: 11,
        paddingHorizontal: 7, lineHeight: 22, fontSize: 16, color: palette().ink,
        placeholderColor: isDark() ? "#C4C6CA" : "#494B50" }} />
    <View style={{ ...row, position: "absolute", left: 0, right: 0, bottom: 0, height: 46, gap: 3, pointerEvents: "box-none" }}>
      <If when={left()}>{p.attachment}</If>
      <View style={{ ...row, flex: 1, gap: 2, pointerEvents: "box-none" }}>
        <If when={progress() >= 0.95}>{p.children}</If>
      </View>
      <If when={p.running} else={<Circle label={p.sendLabel} icon="send" primary press={submit} />}>
        <Circle label="停止任务" icon="close" press={p.stop} />
      </If>
    </View>
  </View>;
}
