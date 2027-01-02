import { cleanup, computed, effect, Keyboard, List, reduceMotion, Scroll, signal, Text, View,
  type AnimatedValue, type InputRef, type ListRef } from "nsh";
import { openMemorySource, SavedMemory } from "./AgentMemory";
import { AgentComposer, ComposerMenu } from "./AgentComposer";
import { money, timestamp } from "./domain";
import { errorText, type LedgerState } from "./ledger";
import { AssistantSettings, configState, importSkill, openSkill } from "./AssistantSettings";
import { call, ChatMessage, DraftCard, Markdown, Picture, QuotePreview, quotePrefix, splitQuote } from "./AgentMessage";
import { chatSession, type Session } from "./agentSession";
import { between, Button, Cell, Circle, Empty, Field, glass, headerHeight, Hint, Line, PageBody, palette, Panel, row, scrollEdge, Title } from "./ui";
import { quickDraft } from "./quick";

type Props = { s: LedgerState };
type ConversationProps = Props & { scroll?: AnimatedValue };
const bottomThreshold = 24;
interface Conversation { id: string; title: string; preview: string; time: number; pinned?: boolean; archived?: boolean }

function Summary(props: Props) {
  const s = props.s;
  return <Panel>
    <Title text={s.month().label} sub="当前账本" />
    <View style={{ ...between, flexWrap: "wrap" }}>
      <Text style={{ color: palette().ink, fontSize: 15 }}>收入 {money(s.summary().income)}</Text>
      <Text style={{ color: palette().ink, fontSize: 15 }}>支出 {money(s.summary().expense)}</Text>
    </View>
    <Cell label="查看流水" icon="analytics" value={s.monthRows().length + " 笔"}
      press={() => s.detail("本月明细", s.monthRows())} />
  </Panel>;
}

function localEntry(s: LedgerState, input: string, onSaved: () => void) {
  const draft = quickDraft(input, s.book().categories, s.book().merchantCategoryRules);
  if (!draft) { s.toast("试试「午餐 26.5」或「收入 工资 3000」"); return; }
  Keyboard.dismiss();
  s.go({ page: "entry", draft, onSaved });
}
function findEntries(s: LedgerState, input: string) {
  Keyboard.dismiss();
  const q = input.trim().toLowerCase();
  const cat = s.cat();
  const rows = s.book().transactions.filter(e => [e.description, e.merchantName, cat.category(e.categoryId),
    cat.payment(e.paymentMethodId)].some(value => value?.toLowerCase().includes(q)));
  s.detail(q ? "查流水 · " + input.trim().slice(0, 30) : "全部流水", rows);
}
function LocalAssistant(props: ConversationProps) {
  const s = props.s;
  const input = signal("");
  return <PageBody overlap={s.error() ? 0 : headerHeight} scroll={props.scroll}>
    <Summary s={s} />
    <Panel>
      <Title text="本机助手" sub="填入用途和金额生成草稿，也可以按关键字查账。" />
      <Field label="一句话记账" hint="午餐 26.5" hideLabel value={input} />
      <View style={row}>
        <Button label="查流水" grow press={() => findEntries(s, input())} /><Button label="生成草稿" primary grow press={() => localEntry(s, input(), () => input.set(""))} />
      </View>
    </Panel>
  </PageBody>;
}
function History(props: Props) {
  const s = props.s;
  const all = signal<Conversation[]>([]), query = signal("");
  const archived = signal(false), menu = signal(""), renaming = signal(false), title = signal("");
  const loading = signal(true), revision = signal(0);
  const visible = computed(() => all().filter(c => archived() ? c.archived : !!query().trim() || !c.archived));
  let version = 0, timer: ReturnType<typeof setTimeout> | undefined;
  function closeMenu() { menu.set(""); renaming.set(false); }
  effect(() => {
    revision();
    const term = query().trim(), request = ++version;
    clearTimeout(timer);
    closeMenu();
    loading.set(true);
    async function search() {
      try {
        const results = await s.native!.agent<Conversation[]>("history", { query: term });
        if (request === version) all.set(results);
      } catch (e) {
        if (request === version) { all.set([]); s.error.set(errorText(e)); }
      } finally { if (request === version) loading.set(false); }
    }
    if (term) timer = setTimeout(search, 180);
    else void search();
  });
  cleanup(() => { version++; clearTimeout(timer); });
  function change(item: Conversation, op: "pin" | "archive" | "rename") {
    const data = op === "rename" ? { title: title().trim() } : { enabled: !(op === "pin" ? item.pinned : item.archived) };
    Keyboard.dismiss();
    void s.run(() => s.native!.agent(op, { id: item.id, ...data }), () => {
      closeMenu();
      revision.update(v => v + 1);
    });
  }
  async function select(id?: string) {
    try {
      const current = await s.native!.agent<Session>("state", { limit: 10 });
      if (id && current.id === id) { s.back(); return; }
      const go = () => s.run(() => s.native!.agent(id ? "open" : "new", { id }), s.back);
      if (current.images.length || current.documents.length || current.input) s.confirm({
        title: "切换对话？", message: "未发送的文字和附件会被清除。", submit: "继续", confirm: go });
      else await go();
    } catch (e) { s.error.set(errorText(e)); }
  }
  return <>
    <Button label="新建对话" icon="plus" primary press={() => select()} />
    <View style={row}>
      <View style={{ flex: 1 }}><Field value={query} label="搜索对话" hint="搜索标题、消息或文件名" hideLabel /></View>
      <If when={query()}><Circle plain label="清空搜索" icon="close" press={() => query.set("")} /></If>
    </View>
    <View style={row}>
      <Button small grow label={query().trim() ? "全部结果" : "最近对话"} primary={!archived()}
        press={() => { closeMenu(); archived.set(false); }} />
      <Button small grow label="已归档" primary={archived()} press={() => { closeMenu(); archived.set(true); }} />
    </View>
    <Panel gap={0}>
      <If when={loading()}><Hint text="正在查找对话…" /></If>
      <Each of={loading() ? [] : visible()} key={item => item.id}>{(item, i) => (
        <View><If when={i() > 0}><Line /></If>
          <View style={row}>
            <View style={{ flex: 1 }}>
              <Cell label={item().title || "新对话"} detail={(item().pinned ? "置顶 · " : "") +
                (item().archived ? "已归档 · " : "") + timestamp(item().time) + " · " + item().preview}
                press={() => select(item().id)} />
            </View>
            <Button small plain label={menu() === item().id ? "收起" : "管理"} press={() => {
              const opened = menu() === item().id;
              closeMenu();
              if (!opened) menu.set(item().id);
            }} />
          </View>
          <If when={menu() === item().id}>
            <View style={{ gap: 8, paddingBottom: 10 }}>
              <If when={renaming()} else={<View style={{ ...row, flexWrap: "wrap" }}>
                <Button small label={item().pinned ? "取消置顶" : "置顶"} press={() => change(item(), "pin")} />
                <Button small label="重命名" press={() => { title.set(item().title); renaming.set(true); }} />
                <Button small label={item().archived ? "取消归档" : "归档"} press={() => change(item(), "archive")} />
              </View>}>
                <Field label="对话名称" value={title} limit={80} hideLabel />
                <View style={row}>
                  <Button small grow label="取消" press={closeMenu} />
                  <Button small grow primary label="保存名称" disabled={!title().trim()} press={() => change(item(), "rename")} />
                </View>
              </If>
            </View>
          </If>
        </View>
      )}</Each>
      <If when={!loading() && !visible().length}>
        <Empty text={query().trim() ? "没有匹配的对话" : archived() ? "还没有归档对话" : "还没有历史对话"} icon="history" />
      </If>
    </Panel>
  </>;
}

function Chat(props: ConversationProps) {
  const s = props.s;
  const n = s.native!, config = configState(s);
  const draft = signal(splitQuote("")), editing = signal("");
  const input = () => draft().text;
  const quoted = computed(() => draft().quote);
  const prefix = computed(() => quotePrefix(quoted()));
  const outgoing = () => prefix() + input();
  // Extend only the scroll view under the header. Keep the composer and
  // follow-to-bottom calculations in the visible area below it.
  const topInset = () => s.error() ? 0 : headerHeight;
  const composerHeight = signal(68), chatHeight = signal(0), extrasHeight = signal(0);
  const panel = signal<"attachment" | "model" | null>(null);
  let revealing: string | undefined, focus: string | undefined;
  const source = signal("");
  let pageAnchor: { id: string; offset: number } | undefined;
  const follow = signal(true);
  let scroll: ListRef | undefined;
  let dragging = false, lastY = 0, inputTimer: ReturnType<typeof setTimeout> | undefined;
  let beforeEdit = splitQuote(""), editor: InputRef | undefined;
  const queueOpen = signal(false);
  const session = chatSession(n, (next, old) => {
    if (old?.id !== next.id) {
      revealing = undefined; pageAnchor = undefined; lastY = 0; dragging = false; follow.set(true);
    }
    if (next.focusMessage && next.focusMessage !== old?.focusMessage) {
      focus = next.focusMessage;
      source.set(focus);
      follow.set(false);
    } else if (old?.id !== next.id) source.set("");
    if (!old || (old.id !== next.id && old.ready && !next.running)) {
      clearTimeout(inputTimer); inputTimer = undefined;
      draft.set(splitQuote(next.input ?? ""));
      editing.set(""); panel.set(null); queueOpen.set(false);
    } else if (next.input && next.input !== old.input && !inputTimer && !editing() && next.input !== outgoing()) {
      draft.set(splitQuote(next.input));
    }
  }, e => { pageAnchor = undefined; s.error.set(errorText(e)); });
  const { state, rows, stream } = session;
  const hasStream = computed(() => !!stream());
  const problem = () => state()?.problem || state()?.error;
  const attachments = () => !!(state()?.images.length || state()?.documents.length);
  const empty = () => state()?.total === 0 && !state()?.running;
  const welcome = computed(() => empty() && !state()?.drafts.length);
  const configured = () => config()?.configured === true;
  const queue = () => state()?.queue ?? [];
  const scheduling = () => !!state()?.running && !!input().trim() && configured();
  const extras = () => !!(queue().length || editing() || state()?.importing || attachments() || quoted() || scheduling());
  function selectModel(model: string) {
    const current = config();
    if (!current || model === current.model) return;
    void n.agent<NonNullable<typeof current>>("selectModel", { model }).then(next => {
      config.set(next);
    }).catch(e => s.error.set(errorText(e)));
  }
  function cancelEdit() {
    if (state()?.submitting) return;
    editing.set("");
    remember(beforeEdit.text, beforeEdit.quote);
  }
  function bottom(animated = true) {
    pageAnchor = undefined;
    follow.set(true);
    scroll?.scrollToEnd({ animated: animated && !reduceMotion() });
  }
  function expand(runId: string, open: boolean) {
    revealing = open ? runId : undefined;
    session.expand(runId, open);
  }
  async function earlier() {
    const position = await scroll?.measureScrollPosition();
    const row = position && rows()[position.index];
    if (row) pageAnchor = { id: row.id, offset: position.offset };
    follow.set(false);
    session.earlier();
  }
  function layoutChat(height: number) {
    if (focus && scroll) {
      const index = rows().findIndex(item => item.id === focus);
      if (index >= 0) scroll.scrollToIndex({ index, viewOffset: topInset() + 8, animated: false });
      focus = undefined;
      return;
    }
    // At offset zero the list keeps the header in place. When prepending a page,
    // keep the first message the reader could see at the same screen position.
    if (pageAnchor && rows()[0]?.id !== pageAnchor.id) {
      const index = rows().findIndex(row => row.id === pageAnchor?.id);
      if (index >= 0) scroll?.scrollToIndex({ index, viewOffset: -pageAnchor.offset, animated: false });
      pageAnchor = undefined;
      return;
    }
    // Keep the beginning of an explicitly opened process in view, even when
    // the last reply was previously at the bottom of the chat.
    if (revealing && rows().some(row => {
      const process = row.message().process;
      return process?.steps && process.id === revealing;
    })) {
      revealing = undefined;
      if (chatHeight()) follow.set(height - chatHeight() - lastY < bottomThreshold);
      if (!dragging) scroll?.scrollToOffset({ offset: lastY, animated: false });
    } else if (chatHeight() && height <= chatHeight()) {
      follow.set(true);
    }
  }
  function remember(text: string, quote = quoted()) {
    draft.set({ text, quote });
    if (editing()) return;
    clearTimeout(inputTimer);
    const value = outgoing();
    inputTimer = setTimeout(() => { inputTimer = undefined; void call(s, "input", { text: value }); }, 120);
  }
  function updateQuote(text: string) {
    const excerpt = text.trim().replace(/\r\n?/g, "\n");
    if (quotePrefix(excerpt).length + Math.max(1, input().length) > 6000) {
      s.toast("引文和追问合计不能超过 6000 字，请缩短引文"); return false;
    }
    remember(input(), excerpt);
    return true;
  }
  function quote(text: string) {
    if (!updateQuote(text)) return;
    panel.set(null);
    editor?.focus();
    bottom();
  }
  const accepted = n.on<string>("agentAccepted", text => {
    const restore = editing() ? beforeEdit : splitQuote("");
    editing.set("");
    if (outgoing() === text) remember(restore.text, restore.quote);
    else remember(input());
    panel.set(null); bottom();
  });
  void call(s, "visible", { value: true });
  void session.load();
  cleanup(() => {
    accepted();
    clearTimeout(inputTimer);
    void n.agent("input", { text: editing() ? quotePrefix(beforeEdit.quote) + beforeEdit.text : outgoing() });
    void n.agent("visible", { value: false });
  });
  function prepareLocal() {
    const text = input();
    localEntry(s, text, () => { if (input() === text) remember("", ""); });
  }
  function send(mode?: "steer" | "queue" | "interrupt") {
    const data = state();
    if (!data || data.submitting || data.importing || (!input().trim() && !attachments())) return;
    if (mode && !data.running) { s.toast("回复已结束，请重新发送"); return; }
    if (data.running && !mode) return;
    if (!configured() && !attachments()) { prepareLocal(); return; }
    if (!configured()) { s.go({ page: "agentModel" }); return; }
    Keyboard.dismiss();
    panel.set(null);
    const text = outgoing();
    if (mode === "queue" || mode === "steer") {
      void call(s, "send", { id: data.id, text, mode, runId: data.runId });
      return;
    }
    const submit = () => call(s, "send", { id: data.id, text, edit: editing(),
      interrupt: mode === "interrupt" ? data.runId : null });
    if (mode === "interrupt") {
      s.confirm({ title: "中断回复并发送？", message: "队列将暂停，待确认的草稿将失效。已确认的变更会保留。", submit: "发送", confirm: submit });
    } else if (data.awaitingDraft || rows().some(row => row.message().drafts.some(d => d.status === "pending" || d.status === "candidate"))) {
      s.confirm({ title: "继续发送？", message: "待确认的草稿将失效，尚未入账的内容不会保存。", submit: "发送", confirm: submit });
    } else void submit();
  }
  function pick(kind: string) { Keyboard.dismiss(); void call(s, "pick", { kind }); }
  function approve(approve: boolean) { void call(s, "approve", { id: state()?.approval?.id, approve }); }
  function timeline() {
    // Start the welcome screen at the top, even when it overflows by a few
    // pixels. Existing conversations and pending drafts open at the latest item.
    return <List ref={ref => { scroll = ref; }} style={{ flex: 1, marginTop: -topInset() }} testID="chat"
      each={rows()} keyExtractor={row => row.id} estimatedItemSize={128}
      initialScrollAtEnd={!focus && !welcome()}
      maintainVisibleContentPosition={welcome() ? undefined : { autoscrollToBottomThreshold: bottomThreshold }}
      contentStyle={{ gap: 16, paddingHorizontal: 18, paddingTop: topInset() + 10, paddingBottom: composerHeight() + 24 }}
      keyboardDismissMode="on-drag" keyboardShouldPersistTaps="handled"
      scrollbarInset={{ top: topInset(), bottom: composerHeight() + 20 }}
      scrollValue={props.scroll} fadingEdgeLength={{ start: scrollEdge }}
      onLayout={e => chatHeight.set(e.bounds.size.height - topInset())}
      onContentSizeChange={e => layoutChat(e.size.height - topInset())}
      onScrollDragStart={e => { dragging = true; lastY = e.offset.y; pageAnchor = undefined; }}
      onScrollDragEnd={() => { dragging = false; }}
      onScroll={e => {
        lastY = e.offset.y;
        follow.set(e.contentSize.height - e.size.height - lastY < bottomThreshold);
      }}
      header={() => <View style={{ gap: 16 }}>
        <If when={empty()}>
          <Empty icon="agent" text={configured() ? "想聊点什么？" : "本机查账与记账"}
            detail={configured() ? "可以查账、整理报告，或先帮你拟一笔流水。" : "输入「午餐」查流水，或用「午餐 26.5」生成草稿。"} />
          <Summary s={s} />
          <Panel gap={0}>
            <If when={!configured()}><Cell label="配置 DeepSeek" icon="settings" detail="开启对话、图片识别和账单分析" press={() => s.go({ page: "agentModel" })} /></If>
            <If when={configured()}>
              <Cell label="分析本月支出" icon="analytics" press={() => remember("帮我分析本月的支出结构，列出最大的三笔消费。")} />
              <Line /><Cell label="对比上月同期" icon="calendar" press={() => remember("帮我对比本月和上月同期的消费，哪些分类变化最大？")} />
              <Line /><Cell label="临时记忆模式" toggle={state()?.temporary ?? false} detail="本次不读取或写入长期记忆"
                press={() => call(s, "temporary", { enabled: !state()?.temporary })} />
            </If>
          </Panel>
        </If>
        <If when={(state()?.total ?? 0) > rows().length}>
          <Button label="更早的消息" small press={earlier} />
        </If>
      </View>}
      footer={() => <View style={{ gap: 16 }}>
        <Each of={state()?.drafts ?? []} key={d => d.id}>{d => <DraftCard s={s} draft={d()} running={!!state()?.running} />}</Each>
        <If when={state()?.running && !hasStream() && !rows().at(-1)?.message().process}>
          <Hint text={state()?.activity || "正在输入…"} />
        </If>
        <If when={hasStream()}><Markdown s={s} text={stream()} streaming={state()?.running} /></If>
        <Each of={state()?.savedMemories ?? []} key={target => target.id}>{target =>
          <SavedMemory s={s} target={target()} />
        }</Each>
        <If when={state()?.approval}>
          <Panel>
            <Title text={state()?.approval?.title ?? ""} />
            <Hint text={state()?.approval?.text ?? ""} />
            <If when={state()?.approval?.source}>
              <Button small plain label="查看原聊天" press={() => openMemorySource(s, state()!.approval!.source!)} />
            </If>
            <View style={row}>
              <Button label={state()?.approval?.decline ?? "拒绝"} grow press={() => approve(false)} />
              <Button label={state()?.approval?.approve ?? "仅允许这次"} grow primary press={() => approve(true)} />
            </View>
          </Panel>
        </If>
        <If when={state()?.proposal}>
          <Panel>
            <Title text={state()?.proposal?.name ?? ""} sub={state()?.proposal?.description} />
            <Button label="预览技能" primary press={() => openSkill(s, state()?.proposal, state()?.proposal?.run)} />
            <Button label="忽略" press={() => call(s, "dismissSkill", { id: state()?.proposal?.run })} />
          </Panel>
        </If>
        <Each of={state()?.suggestions ?? []} key={item => item.url}>{item => (
          <Cell label={item().name} detail={item().url} press={() => importSkill(s, item().url)} />
        )}</Each>
        <If when={problem()}>
          <View style={between}>
            <View style={{ flex: 1 }}><Hint text={problem() ?? ""} danger /></View>
            <If when={state()?.problem}><Button label="知道了" small press={() => call(s, "dismiss")} /></If>
          </View>
        </If>
      </View>}>
      {item => <ChatMessage s={s} source={source() === item().id} message={item().message()} speaking={state()?.speaking === item().id} running={!!state()?.running}
        expand={expand} activity={state()?.running && !hasStream() && state()?.runId === item().message().process?.id ? state()?.activity : undefined}
        canQuote={configured() && !editing() && !state()?.submitting} quote={() => quote(item().message().text)}
        editable={!editing() && !attachments() && !state()?.importing && !state()?.submitting && !state()?.running && state()?.lastUser === item().id}
        edit={body => { beforeEdit = draft(); editing.set(item().id); draft.set(body); panel.set(null); }} />}
    </List>;
  }
  return <View style={{ flex: 1, width: "100%", maxWidth: 660, alignSelf: "center" }}>
    {/* Each conversation owns its scroll position and recycled cells. */}
    <Each of={state() ? [state()?.id ?? ""] : []} key={id => id}>{timeline}</Each>
    <If when={!follow() && !welcome()}><View style={{ position: "absolute", bottom: composerHeight() + 22, alignSelf: "center" }}>
      <Circle label="回到底部" size={38} icon="down" press={() => bottom()} />
    </View></If>
    <View testID="composer-surface" onLayout={e => composerHeight.set(Math.ceil(e.bounds.size.height))}
      style={{ ...glass(), position: "absolute", left: 14, right: 14, bottom: 12, padding: 10, borderRadius: 31, gap: 7 }}>
      <If when={extras()}>
        <Scroll style={{ maxHeight: Math.max(44, chatHeight() - 160) }} keyboardShouldPersistTaps="handled"
          onLayout={e => extrasHeight.set(Math.ceil(e.bounds.size.height))}>
          <View style={{ gap: 7 }}>
            <If when={queue().length}>
              <Button small label={(queueOpen() ? "收起" : state()?.running ? "队列" : "已暂停") + " · " + queue().length}
                press={() => { Keyboard.dismiss(); queueOpen.update(v => !v); }} />
            </If>
            <If when={queueOpen() && queue().length}>
              <Scroll style={{ maxHeight: 156 }} keyboardShouldPersistTaps="handled">
                <View style={{ paddingHorizontal: 6, gap: 6 }}>
                  <Each of={queue()} key={item => item.id}>{item => (
                    <View style={row}>
                      <View style={{ flex: 1, gap: 2 }}>
                        <Hint text={(item().active ? item().steer ? "待追加" : "排队中" : "已暂停") + " · " + item().model} />
                        <Text style={{ fontSize: 14, color: palette().ink, numberOfLines: 3 }}>{splitQuote(item().text).text}</Text>
                      </View>
                      <Circle plain size={36} icon="close" label={"移出队列 · " + splitQuote(item().text).text.slice(0, 24)}
                        press={() => call(s, "removeQueued", { id: item().id })} />
                    </View>
                  )}</Each>
                </View>
              </Scroll>
              <If when={!state()?.running}>
                <If when={state()?.awaitingDraft} else={<Button small primary label="按顺序继续发送" press={() => call(s, "resumeQueue", { id: queue()[0]?.id })} />}>
                  <Hint text="请先确认或拒绝草稿，再继续发送。" />
                </If>
              </If>
            </If>
            <If when={editing()}>
              <View style={between}><Hint text="正在编辑上一条消息" /><Button small label="取消编辑" disabled={state()?.submitting}
                press={cancelEdit} /></View>
            </If>
            <If when={state()?.importing}><Hint text="正在导入附件…" /></If>
            <If when={attachments()}>
              <Scroll horizontal style={{ maxHeight: 100 }}>
                <View style={row}>
                  <Each of={state()?.images ?? []} key={id => id}>{id => (
                    <View><Picture s={s} id={id()} /><View style={{ position: "absolute", right: 0, top: 0 }}>
                      <Circle icon="close" label="移除图片" size={30} press={() => call(s, "remove", { id: id() })} />
                    </View></View>
                  )}</Each>
                  <Each of={state()?.documents ?? []} key={doc => doc.id}>{doc => (
                    <View style={{ gap: 4, maxWidth: 210 }}>
                      <Text style={{ fontSize: 14, color: palette().ink, numberOfLines: 1 }}>{doc().name}</Text>
                      <View style={row}>
                        <Button label={doc().local ? "本机分析" : "云端解析"} small disabled={!doc().canUseLocal}
                          press={() => call(s, "local", { id: doc().id })} />
                        <Circle label="移除文件" icon="close" size={32} press={() => call(s, "remove", { id: doc().id })} />
                      </View>
                    </View>
                  )}</Each>
                </View>
              </Scroll>
            </If>
            <If when={state()?.images.length || state()?.documents.some(doc => !doc.local)}>
              <Hint text="发送时，图片和标为云端解析的文件将交给 DeepSeek 处理。" />
            </If>
            <If when={quoted()}>
              <QuotePreview s={s} text={quoted()} update={updateQuote} compact={chatHeight() < 300} />
            </If>
            <If when={scheduling()}>
              <Hint text={"追加到当前任务" + (state()?.activeModel ? "（" + state()?.activeModel + "）" : "") + "，或等回复结束后另发。"} />
              <View style={{ ...row, flexWrap: "wrap" }}>
                <Button small grow primary label="追加指令" disabled={state()?.submitting} press={() => send("steer")} />
                <Button small grow label="排队发送" disabled={state()?.submitting} press={() => send("queue")} />
                <Button small plain label="中断重发" disabled={state()?.submitting} press={() => send("interrupt")} />
              </View>
            </If>
          </View>
        </Scroll>
      </If>
      <AgentComposer value={input()} change={remember} editing={!!editing()} running={!!state()?.running}
        editorRef={ref => { editor = ref; }} limit={6000 - prefix().length}
        availableHeight={chatHeight() - (extras() ? extrasHeight() + 7 : 0)}
        active={s.top().page === "agent" && !s.sheet() && !panel() && !s.prompt()}
        hasAttachments={attachments()} sendLabel={configured() || attachments() ? "发送" : "生成草稿"}
        placeholder={quoted() ? "写下你的追问…" : state()?.running ? "补充要求或排队提问" : attachments() ? "补充说明或直接发送" :
          configured() ? "想聊点什么…" : "查账或记一笔…"}
        onFocus={() => queueOpen.set(false)} cancelEdit={cancelEdit}
        attachment={<ComposerMenu label="添加附件" open={panel() === "attachment"}
          change={open => { queueOpen.set(false); panel.set(open ? "attachment" : null); }}
          items={[{ label: "拍照", icon: "camera" }, { label: "图片", icon: "image" }, { label: "文件", icon: "file" }]}
          choose={item => pick(item.icon!)} />}
        send={() => send()} stop={() => call(s, "stop")}>
        <ComposerMenu label="切换模型" title="选择模型" open={panel() === "model"}
          change={open => panel.set(open ? "model" : null)}
          caption={(state()?.running ? "下一条 · " : "") + (config()?.model || "切换模型")}
          items={(config()?.models ?? []).map(label => ({ label, selected: label === config()?.model }))}
          choose={item => selectModel(item.label)} />
        <If when={!editing() && !state()?.running && !attachments() && input().trim()}>
          <Circle label="查流水" plain icon="search" press={() => findEntries(s, input())} />
          <If when={configured()}><Circle label="在本机生成草稿" plain icon="edit" press={prepareLocal} /></If>
        </If>
      </AgentComposer>
    </View>
  </View>;
}

export function AgentPage(props: ConversationProps & { page: string }) {
  const s = props.s, page = props.page;
  if (!s.native) return <LocalAssistant s={s} scroll={props.scroll} />;
  if (page === "agent") return <Chat s={s} scroll={props.scroll} />;
  if (page === "history") return <History s={s} />;
  return <AssistantSettings s={s} page={page} />;
}
