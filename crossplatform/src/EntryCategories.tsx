import { computed, createAnimatedValue, fontScale, Keyboard, LayoutAnimation, linkedSignal, reduceMotion, Scroll, signal, Text, View,
  type AnimatedNode, type ScrollRef, type Signal } from "nsh";
import { Input } from "nsh/base";
import type { Kind } from "./domain";
import { categorySymbol, Icon, symbol } from "./icons";
import type { LedgerState } from "./ledger";
import type { Category } from "./model";
import { center, Circle, controlGlass, duration, Empty, iconButtonSize, isDark, palette, press, row, scrollEdge } from "./ui";

type Group = { root: Category; children: Category[] };

// Rank shortcuts by actual use, but leave the complete directory in book order.
export function entryCategories(s: LedgerState, f: { kind: () => Kind | ""; cat: Signal<string>; filter?: boolean }) {
  const clearLabel = f.filter ? "全部分类" : "不选分类";
  const groups = computed(() => {
    const kind = f.kind();
    const roots: Category[] = [];
    const byParent = new Map<string, Category[]>();
    for (const c of s.book().categories) {
      if (!c.isActive || (kind && c.type !== kind)) continue;
      if (!c.parentCategoryId) { roots.push(c); continue; }
      const siblings = byParent.get(c.parentCategoryId) ?? [];
      siblings.push(c);
      byParent.set(c.parentCategoryId, siblings);
    }
    return roots.map(root => ({ root, children: byParent.get(root.id) ?? [] }));
  });
  const selected = computed(() => {
    const id = s.cat().root(f.cat())?.id;
    return groups().find(g => g.root.id === id);
  });
  const frequent = computed(() => {
    const kind = f.kind();
    const count = new Map<string, number>();
    for (const e of s.book().transactions.slice(0, 60)) {
      if (kind && e.type !== kind) continue;
      const id = s.cat().root(e.categoryId)?.id;
      if (id) count.set(id, (count.get(id) ?? 0) + 1);
    }
    return groups().slice().sort((a, b) => (count.get(b.root.id) ?? 0) - (count.get(a.root.id) ?? 0));
  });
  // Remember the browsing position in this form while another pane covers it.
  // Changing the transaction type starts an independent list.
  const position = linkedSignal(() => ({ kind: f.kind(), first: 0 }));
  function pick(id: string) {
    f.cat.set(id);
    // The editor stays mounted behind the picker. Lay out both strips again
    // so an offscreen selection is revealed just as it is on the add sheet.
    position.set({ ...position() });
  }
  return { groups, selected, frequent, value: f.cat, position, pick, clearLabel };
}
export type Directory = ReturnType<typeof entryCategories>;

function CategoryTile(p: { label: string; icon: string; selected: boolean; size: number; width: number;
  more?: boolean; captionOpacity?: AnimatedNode; choose: () => void }) {
  return <View role="button" testID={p.more ? "分类" : undefined} accessibilityLabel={p.more ? "全部分类" : p.label}
    accessibilityState={p.more ? undefined : { selected: p.selected }} onPress={p.choose} pressedStyle={press()}
    style={{ ...center, width: p.width, height: "100%", flexShrink: 0, gap: p.size < 40 ? 3 : 6 }}>
    <View style={{ ...center, width: p.size, height: p.size, borderRadius: p.size / 2,
      backgroundColor: p.selected ? palette().ink : p.more ? palette().inset : isDark() ? "#FFFFFF14" : "#FFFFFFE8",
      boxShadow: p.more ? undefined : `0 2px 6px ${palette().shadow}, inset 0 1px 1px ${palette().rim}`,
      transform: p.selected ? "scale(1.06)" : "scale(1)", transitionProperty: "transform", transitionDuration: duration() }}>
      <Icon name={p.icon} size={Math.round(p.size * 0.52)} weight={1.85}
        color={p.selected ? palette().inverse : p.more ? palette().muted : palette().ink} />
    </View>
    <Text adjustsFontSizeToFit minimumFontScale={0.85} style={{ maxWidth: "96%", numberOfLines: 1, opacity: p.captionOpacity ?? 1,
      fontSize: p.size < 40 ? 12 : 13.5, fontWeight: p.selected ? "650" : "500",
      color: p.selected ? palette().ink : palette().muted }}>{p.label}</Text>
  </View>;
}

// Leave the next icon partly visible only when there is more to browse.
function stripLayout(width: number, count: number) {
  const more = Math.max(50, Math.min(68, Math.round(width * 0.18)));
  const viewport = Math.max(1, width - more - 1);
  const overflow = count * 56 > viewport;
  const slots = Math.max(2, Math.floor(viewport / 64));
  const step = overflow ? Math.max(1, Math.floor(viewport / (slots + 0.42))) : viewport / Math.max(1, count);
  return { more, viewport, overflow, step, end: Math.max(0, count * step - viewport) };
}

export function QuickCategories(p: { directory: Directory; open: () => void; dense: boolean; compact: boolean }) {
  const d = p.directory;
  const width = signal(0);
  const layout = computed(() => stripLayout(width(), d.frequent().length));
  const diameter = () => p.dense ? 32 : p.compact ? 38 : 46;
  return <View testID="entry-categories" onLayout={e => width.set(e.bounds.size.width)} style={{ gap: p.dense ? 2 : 7 }}>
    <Each of={[d.position()]}>{position => <>
      <View style={{ ...row, gap: 0, height: p.dense ? 52 : p.compact ? 60 : 74 }}>
        <If when={width()}>
          <RootStrip directory={d} layout={layout()} size={diameter()} position={position()} />
        </If>
        <View style={{ width: 1, height: "57%", backgroundColor: palette().line }} />
        <CategoryTile label="全部" icon="category" size={diameter()} width={layout().more} selected={false} more choose={p.open} />
      </View>
      <Each of={d.selected()?.children.length ? [d.selected()!] : []} key={g => g.root.id}>{g =>
        <ChildStrip group={g()} directory={d} width={width()} dense={p.dense} />
      }</Each>
    </>}</Each>
  </View>;
}

// Bind the offset to one Scroll's lifetime. A new kind must not inherit the
// previous native scroll value while its first row is already back at zero.
function RootStrip(p: { directory: Directory; layout: ReturnType<typeof stripLayout>; size: number; position: { first: number } }) {
  const d = p.directory;
  let scroll: ScrollRef | undefined;
  const offset = createAnimatedValue(0);
  // The next icon peeks through the native fade. A cut-off label would look
  // like truncated text, so reveal it only as its tile enters the viewport.
  function caption(index: number) {
    const { step, viewport, overflow } = p.layout;
    if (!overflow || viewport < step * 2) return undefined;
    const x = index * step;
    return offset.interpolate({
      inputRange: [x - viewport + step / 2, x - viewport + step, x, x + step / 2],
      outputRange: [0, 1, 1, 0],
    });
  }
  function reveal(index: number, animated: boolean) {
    const { viewport, step, end } = p.layout;
    const saved = p.position;
    let x = Math.min(end, Math.max(0, Math.round(saved.first) * step));
    if (index >= 0) {
      if (index * step < x) x = index * step;
      if ((index + 1) * step > x + viewport) x = Math.min(end, (index + 1 - Math.floor(viewport / step)) * step);
    }
    if (!animated || Math.abs(saved.first * step - x) > 1) {
      scroll?.scrollTo({ x, animated: animated && !reduceMotion() });
    }
  }
  function choose(g: Group, index: number) {
    reveal(index, true);
    const next = d.value() === g.root.id ? "" : g.root.id;
    if (!reduceMotion() && !!d.selected()?.children.length !== !!(next && g.children.length)) {
      LayoutAnimation.configureNext({
        duration: 245,
        update: { type: "bezier", bezier: [0.22, 0.9, 0.3, 1] },
        create: { type: "easeOut", property: "opacity", delay: 75, duration: 155 },
        delete: { type: "easeOut", property: "opacity", duration: 100 },
      });
    }
    d.value.set(next);
  }
  return <Scroll ref={r => { scroll = r; }} testID="entry-roots" horizontal scrollbar={false}
    keyboardShouldPersistTaps="handled" scrollable={p.layout.overflow} bounces={false}
    scrollValue={offset} fadingEdgeLength={p.layout.overflow ? { start: 19, end: 25 } : 0}
    snapToInterval={p.layout.overflow ? p.layout.step : 0} decelerationRate="fast"
    onScroll={e => { p.position.first = e.offset.x / p.layout.step; }}
    onLayout={() => reveal(d.frequent().findIndex(g => g.root.id === d.selected()?.root.id), false)}
    style={{ width: p.layout.viewport, height: "100%" }}>
    <View style={{ ...row, height: "100%", gap: 0 }}>
      <Each of={d.frequent()} key={g => g.root.id}>{(g, i) =>
        <CategoryTile label={g().root.name} icon={symbol(g().root.name, "tag")} size={p.size} width={p.layout.step}
          selected={g().root.id === d.selected()?.root.id} captionOpacity={caption(i())} choose={() => choose(g(), i())} />
      }</Each>
    </View>
  </Scroll>;
}

function ChildStrip(p: { group: Group; directory: Directory; width: number; dense: boolean }) {
  const selected = p.directory.value;
  let scroll: ScrollRef | undefined;
  const height = () => p.dense ? 36 : 42;
  const tight = () => p.group.children.length > 4 || p.width < 310;
  return <Scroll ref={r => { scroll = r; }} testID="entry-subcategories" horizontal scrollbar={false}
    keyboardShouldPersistTaps="handled" style={{ height: height(), flexShrink: 0 }}>
    <View style={{ ...row, minWidth: p.width, gap: tight() ? 5 : 6 }}>
      <Each of={p.group.children} key={c => c.id}>{c =>
        <View role="button" accessibilityLabel={c().name} accessibilityState={{ selected: selected() === c().id }}
          onPress={() => selected.set(selected() === c().id ? p.group.root.id : c().id)}
          onLayout={e => {
            if (selected() === c().id && p.width > 0) scroll?.scrollTo({ x: Math.max(0,
              e.bounds.origin.x - (p.width - e.bounds.size.width) / 2), animated: false });
          }}
          pressedStyle={press()} style={{ ...center, height: height(), minWidth: 48, maxWidth: p.width || undefined,
            flexGrow: 1, flexShrink: 0 }}>
          <View style={{ ...center, alignSelf: "stretch", paddingHorizontal: tight() ? 6 : 12, height: height() - 6, borderRadius: 20,
            backgroundColor: selected() === c().id ? palette().ink : palette().inset }}>
            <Text style={{ fontSize: tight() ? 13 : 13.5, fontWeight: "500", numberOfLines: 1,
              color: selected() === c().id ? palette().inverse : palette().ink }}>{c().name}</Text>
          </View>
        </View>
      }</Each>
    </View>
  </Scroll>;
}

type PickerProps = { directory: Directory; choose: (id: string) => void; width: number; short: boolean; back: () => void };
export function CategoryPicker(p: PickerProps) {
  const d = p.directory;
  const top = () => iconButtonSize + (p.short ? 2 : 12);
  const narrow = () => p.width < 320;
  const placeholder = () => fontScale() > 1.4 && narrow() ? "搜索" :
    p.width < 360 || fontScale() > 1.4 ? "搜索分类" : "搜索大类或子类";
  const rail = () => narrow() ? 96 : 116;
  const gap = () => narrow() ? 8 : 14;
  const cardWidth = (searching: boolean) => {
    const available = p.width - (searching ? 0 : rail() + gap());
    const columns = Math.max(searching ? 3 : 2, Math.min(5, Math.floor((available + 8) / 109)));
    return Math.floor((available + 8) / columns) - 8;
  };
  const focus = signal(d.selected()?.root.id ?? "");
  const group = computed(() => d.groups().find(g => g.root.id === focus()) ?? d.groups()[0]);
  const search = signal("");
  const query = () => search().trim().toLowerCase();
  const matches = computed(() => d.groups().map(g => ({
    root: g.root,
    children: g.children.filter(c => (g.root.name + c.name).toLowerCase().includes(query())),
  })).filter(g => g.children.length || g.root.name.toLowerCase().includes(query())));
  const selected = (id: string) => id === d.value();
  let groupsScroll: ScrollRef | undefined;
  function empty(text: string, icon: string) {
    return <If when={p.short} else={<Empty text={text} icon={icon} />}>
      <View style={{ ...center, minHeight: iconButtonSize }}>
        <Text style={{ fontSize: 14, color: palette().muted }}>{text}</Text>
      </View>
    </If>;
  }
  function options(g: Group, searching = false) {
    return <View style={{ gap: 8, paddingBottom: 16 }}>
      <View role="button" testID={"pick-root-" + g.root.id} accessibilityLabel={g.root.name}
        accessibilityState={{ selected: selected(g.root.id) }} pressedStyle={press()} onPress={() => p.choose(g.root.id)}
        style={{ ...row, gap: 6, minHeight: 44, paddingHorizontal: 3 }}>
        <Text style={{ flex: 1, color: palette().ink, fontSize: narrow() ? 16 : 18, fontWeight: "650" }}>{g.root.name}</Text>
        <View style={{ ...row, gap: 3, paddingHorizontal: 10, height: 32, borderRadius: 17,
          backgroundColor: selected(g.root.id) ? palette().ink : palette().inset }}>
          <If when={selected(g.root.id)}><Icon name="check" size={13} color={palette().inverse} /></If>
          <Text maxFontSizeMultiplier={1.5} style={{ fontSize: 13, fontWeight: "550", color: selected(g.root.id) ? palette().inverse : palette().ink }}>
            {g.children.length ? "只选大类" : "选择"}
          </Text>
        </View>
      </View>
      <If when={!g.root.includeInSpending && g.root.type === "expense"}>
        <Text style={{ color: palette().muted, fontSize: 12, paddingLeft: 3 }}>不计入支出</Text>
      </If>
      <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 8 }}>
        <Each of={g.children} key={c => c.id}>{c =>
          <View role="button" testID={"pick-child-" + c().id} accessibilityLabel={c().name}
            accessibilityState={{ selected: selected(c().id) }} onPress={() => p.choose(c().id)} pressedStyle={press()}
            style={{ ...center, gap: 8, width: cardWidth(searching), minHeight: searching ? 70 : 88,
              paddingVertical: 11, paddingHorizontal: 6, borderRadius: 20, borderCurve: "continuous",
              backgroundColor: selected(c().id) ? palette().ink : isDark() ? "#FFFFFF14" : "#FFFFFFD9",
              boxShadow: `inset 0 1px 1px ${palette().rim}` }}>
            <Icon name={categorySymbol(c().name)} color={selected(c().id) ? palette().inverse : palette().ink}
              size={searching ? 21 : 25} weight={1.65} />
            <Text style={{ color: selected(c().id) ? palette().inverse : palette().ink, textAlign: "center",
              fontSize: narrow() ? 13 : 14, fontWeight: "500" }}>{c().name}</Text>
            <If when={selected(c().id)}>
              <View style={{ position: "absolute", top: 10, right: 10 }}>
                <Icon name="check" size={13} color={palette().inverse} />
              </View>
            </If>
          </View>
        }</Each>
      </View>
    </View>;
  }
  return <View style={{ flex: 1 }}>
    <View testID="category-actions" style={{ ...row, gap: 8, position: "absolute", top: 0, left: 0, right: 0,
      zIndex: 1, pointerEvents: "box-none" }}>
      <Circle label="返回" icon="back" press={p.back} />
      <View style={{ ...controlGlass(), ...row, gap: 6, flex: 1, height: iconButtonSize, paddingHorizontal: 10,
        borderRadius: iconButtonSize / 2 }}>
        <Icon name="search" size={19} color={palette().muted} />
        <Input accessibilityLabel="搜索选项" testID="搜索选项" value={search()} placeholder={placeholder()}
          autoCorrect={false} onChange={e => search.set(e.value)} onSubmit={Keyboard.dismiss} returnKeyType="search"
          style={{ flex: 1, height: iconButtonSize, color: palette().ink, placeholderColor: palette().muted, fontSize: 15 }} />
        <If when={search()}>
          <View role="button" accessibilityLabel="清空搜索" onPress={() => search.set("")} style={{ ...center, width: 32, height: iconButtonSize }}>
            <Icon name="close" size={17} color={palette().muted} />
          </View>
        </If>
      </View>
      <View role="button" accessibilityLabel={d.clearLabel} pressedStyle={press()} onPress={() => p.choose("")}
        style={{ ...controlGlass(true), ...center, height: iconButtonSize, paddingHorizontal: 10, borderRadius: iconButtonSize / 2 }}>
        <Text maxFontSizeMultiplier={1.3} style={{ fontSize: 13, fontWeight: "550", color: palette().ink, numberOfLines: 1 }}>
          {d.clearLabel}
        </Text>
      </View>
    </View>
    <If when={query()} else={
      <If when={group()} else={<View style={{ paddingTop: top() }}>{empty("还没有可用分类", "category")}</View>}>
        <View style={{ flexDirection: "row", flex: 1, gap: gap() }}>
          <Scroll testID="category-groups" ref={r => { groupsScroll = r; }} scrollbar={false} keyboardShouldPersistTaps="handled"
            style={{ width: rail() }} contentStyle={{ paddingTop: top(), flexGrow: 1 }}
            fadingEdgeLength={{ start: scrollEdge, end: 12 }}>
            <View style={{ flexGrow: 1, gap: 2, paddingHorizontal: 5, paddingVertical: p.short ? 2 : 5,
              backgroundColor: palette().inset, borderRadius: 22 }}>
              <Each of={d.groups()} key={g => g.root.id}>{g => (
                <View role="button" testID={"group-" + g().root.id} accessibilityLabel={g().root.name + "大类"}
                  accessibilityState={{ selected: group()?.root.id === g().root.id }} pressedStyle={press()}
                  onLayout={e => {
                    if (focus() === g().root.id) groupsScroll?.scrollTo({ y: Math.max(0, e.bounds.origin.y - 46), animated: false });
                  }}
                  onPress={() => g().children.length ? focus.set(g().root.id) : p.choose(g().root.id)}
                  style={{ ...row, gap: 7, paddingHorizontal: narrow() ? 7 : 11, paddingVertical: 8, minHeight: 44,
                    borderRadius: 18, backgroundColor: group()?.root.id === g().root.id ? palette().ink : "transparent" }}>
                  <Icon name={symbol(g().root.name, "tag")} size={18}
                    color={group()?.root.id === g().root.id ? palette().inverse : palette().ink} />
                  <Text adjustsFontSizeToFit minimumFontScale={0.85} maxFontSizeMultiplier={1.5}
                    style={{ flex: 1, fontSize: 14, fontWeight: "550", numberOfLines: 2,
                    color: group()?.root.id === g().root.id ? palette().inverse : palette().ink }}>{g().root.name}</Text>
                </View>
              )}</Each>
            </View>
          </Scroll>
          <Each of={[group()]}>{g => (
            <Scroll testID="category-children" keyboardShouldPersistTaps="handled" style={{ flex: 1 }}
              contentStyle={{ paddingTop: top() }} scrollbarInset={{ top: top() }} fadingEdgeLength={{ start: scrollEdge, end: 12 }}>
              {options(g())}
            </Scroll>
          )}</Each>
        </View>
      </If>
    }>
      <Scroll testID="category-search-results" keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag" style={{ flex: 1 }}
        contentStyle={{ paddingTop: top() }} scrollbarInset={{ top: top() }} fadingEdgeLength={{ start: scrollEdge, end: 12 }}>
        <Each of={matches()}>{g => (
          <If when={p.short} else={options(g(), true)}>
            <View style={{ ...row, flexWrap: "wrap", alignItems: "flex-start", gap: 6, paddingBottom: 6 }}>
              <Each of={[g().root, ...g().children]}>{c =>
                <View role="button" accessibilityLabel={c().name} testID={(c().parentCategoryId ? "pick-child-" : "pick-root-") + c().id}
                  pressedStyle={press()} onPress={() => p.choose(c().id)}
                  style={{ ...center, backgroundColor: c().parentCategoryId ? palette().inset : "transparent",
                    width: "31%", borderRadius: 16, minHeight: iconButtonSize, padding: 6 }}>
                  <Text style={{ fontSize: 13, color: palette().ink, numberOfLines: 2 }}>{c().name}</Text>
                </View>
              }</Each>
            </View>
          </If>
        )}</Each>
        <If when={!matches().length}>{empty("没有匹配的分类", "search")}</If>
      </Scroll>
    </If>
  </View>;
}
