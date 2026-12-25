import { cleanup, computed, effect, Keyboard, reduceMotion, Scroll, signal, Text, View, type ScrollRef } from "nsh";
import { Input } from "nsh/base";
import { money, timestamp } from "./domain";
import { errorText, type LedgerState } from "./ledger";
import { AssistantSettings, configState, importSkill, openSkill, type Skill } from "./AssistantSettings";
import { call, ChatMessage, DraftCard, Markdown, Picture, type Attachment, type Draft, type Message } from "./AgentMessage";
import { between, Button, Cell, Circle, Empty, Field, glass, Hint, Line, PageBody, palette, Panel, row, Title } from "./ui";
import { quickDraft } from "./quick";

type Props = { s: LedgerState };
interface Session {
  id?: string; ready: boolean; running: boolean; runId?: string; status: string; activity: string; temporary: boolean;
  messages: Message[]; drafts: Draft[]; lastUser?: string; images: string[]; documents: Attachment[]; input: string;
  total: number; stream: string; speaking?: string; error?: string; problem?: string; importing: boolean; submitting: boolean;
  steps: { title: string; status: string; summary: string; elapsed: number }[];
  approval?: { id: string; title: string; text: string };
  proposal?: Skill & { run: string }; suggestions: { name: string; url: string }[];
}
interface Conversation { id: string; title: string; preview: string; time: number }

function Summary(props: Props) {
  const s = props.s;
  return <Panel>
    <Title text={s.month().label} sub="当前账本" />
    <View style={between}>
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
function LocalAssistant(props: Props) {
  const s = props.s;
  const input = signal("");
  function find() {
    const q = input().toLowerCase().trim();
    const rows = s.book().transactions.filter(e => [e.description, e.merchantName, s.cat().category(e.categoryId),
      s.cat().payment(e.paymentMethodId)].join(" ").toLowerCase().includes(q));
    s.detail(q || "全部流水", rows);
  }
  return <PageBody>
    <Summary s={s} />
    <Panel>
      <Title text="本机助手" sub="填入用途和金额生成草稿，也可以按关键字查账。" />
      <Field label="一句话记账" hint="午餐 26.5" hideLabel value={input} />
      <View style={row}>
        <Button label="查流水" grow press={find} /><Button label="生成草稿" primary grow press={() => localEntry(s, input(), () => input.set(""))} />
      </View>
    </Panel>
  </PageBody>;
}
function History(props: Props) {
  const s = props.s;
  const all = signal<Conversation[]>([]), query = signal("");
  const visible = computed(() => all().filter(c => (c.title + c.preview).includes(query().trim())));
  void s.native!.agent<Conversation[]>("history").then(all.set).catch(e => s.error.set(errorText(e)));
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
    <If when={all().length > 5}><Field value={query} label="搜索对话" hideLabel /></If>
    <Panel gap={0}>
      <Each of={visible()} key={item => item.id}>{(item, i) => (
        <View><If when={i() > 0}><Line /></If>
          <Cell label={item().title || "新对话"} detail={timestamp(item().time) + " · " + item().preview.slice(0, 70)}
            press={() => select(item().id)} /></View>
      )}</Each>
      <If when={!visible().length}><Empty text={query() ? "没有匹配的对话" : "还没有历史对话"} icon="history" /></If>
    </Panel>
  </>;
}

function Chat(props: Props) {
  const s = props.s;
  const n = s.native!, config = configState(s);
  const state = signal<Session | null>(null), input = signal(""), expanded = signal(false), editing = signal("");
  const showSteps = signal(false), skills = signal<string[]>([]), servers = signal<string[]>([]);
  const follow = signal(true);
  let scroll: ScrollRef | undefined, alive = true, loading = false, pending = false, limit = 40;
  let dragging = false, lastY = 0, inputTimer: ReturnType<typeof setTimeout> | undefined;
  const problem = () => state()?.problem || state()?.error;
  const attachments = () => !!(state()?.images.length || state()?.documents.length);
  const empty = () => state()?.total === 0 && !state()?.running;
  const configured = () => config()?.configured === true;
  function bottom(animated = true) {
    follow.set(true);
    scroll?.scrollToEnd({ animated: animated && !reduceMotion() });
  }
  async function load() {
    if (!alive) return;
    if (loading) { pending = true; return; }
    loading = true;
    try {
      const next = await n.agent<Session>("state", { limit });
      if (!alive) return;
      const old = state();
      if (!old || (old.id !== next.id && old.ready && !next.running)) {
        input.set(next.input ?? "");
        editing.set(""); expanded.set(false); skills.set([]); servers.set([]); follow.set(true);
      } else if (next.input && next.input !== old.input && !inputTimer && !editing()) input.set(next.input);
      state.set(next);
    } catch (e) { if (alive) s.error.set(errorText(e)); }
    finally { loading = false; if (pending && alive) { pending = false; void load(); } }
  }
  function remember(text: string) {
    input.set(text);
    clearTimeout(inputTimer);
    inputTimer = setTimeout(() => { inputTimer = undefined; void call(s, "input", { text }); }, 120);
  }
  const off = n.on("agentChanged", load);
  const accepted = n.on<string>("agentAccepted", text => {
    if (input() === text) remember("");
    editing.set(""); expanded.set(false); skills.set([]); servers.set([]); bottom();
  });
  void call(s, "visible", { value: true });
  void load();
  cleanup(() => {
    alive = false; off(); accepted();
    clearTimeout(inputTimer);
    void n.agent("input", { text: input() });
    void n.agent("visible", { value: false });
  });
  function prepareLocal() {
    const text = input();
    localEntry(s, text, () => { if (input() === text) remember(""); });
  }
  function send(interrupt = false) {
    const data = state();
    if (!data || data.submitting || data.importing || (!input().trim() && !attachments())) return;
    if (!configured() && !attachments()) { prepareLocal(); return; }
    if (!configured()) { s.go({ page: "agentSettings" }); return; }
    if (data.running && !interrupt) {
      s.confirm({ title: "中断回复并发送？", message: "已确认的变更会保留。", submit: "发送", confirm: () => send(true) });
      return;
    }
    Keyboard.dismiss();
    expanded.set(false);
    const submit = () => call(s, "send", { id: data.id, text: input(), edit: editing(), skills: skills(), servers: servers(),
      interrupt: interrupt ? data.runId : null });
    if (data.messages.some(m => m.drafts.some(d => d.status === "pending" || d.status === "candidate"))) {
      s.confirm({ title: "继续发送？", message: "待确认的草稿将失效，尚未入账的内容不会保存。", submit: "发送", confirm: submit });
    } else void submit();
  }
  function toggle(which: "skills" | "servers", id: string) {
    const selected = which === "skills" ? skills : servers;
    selected.update(items => items.includes(id) ? items.filter(i => i !== id) : [...items, id]);
  }
  function pick(kind: string) { expanded.set(false); void call(s, "pick", { kind }); }
  function approve(approve: boolean) { void call(s, "approve", { id: state()?.approval?.id, approve }); }
  return <View style={{ flex: 1, gap: 6, width: "100%", maxWidth: 660, alignSelf: "center" }}>
    <Scroll ref={ref => { scroll = ref; }} style={{ flex: 1 }} testID="chat" keyboardDismissMode="on-drag" keyboardShouldPersistTaps="handled"
      onScrollDragStart={e => { dragging = true; lastY = e.offset.y; }}
      onScrollDragEnd={() => { dragging = false; }}
      onScroll={e => {
        if (e.contentSize.height - e.size.height - e.offset.y < 24) follow.set(true);
        else if (dragging && e.offset.y < lastY) follow.set(false);
        lastY = e.offset.y;
      }}>
      <View style={{ gap: 16, paddingHorizontal: 18, paddingVertical: 10 }}
        onLayout={() => { if (follow() && !dragging) bottom(false); }}>
        <If when={empty()}>
          <Empty icon="agent" text={configured() ? "想聊点什么？" : "一句话记账"}
            detail={configured() ? "可以查账、整理报告，或先帮你拟一笔流水。" : "输入「午餐 26.5」即可在本地生成草稿。"} />
          <Summary s={s} />
          <Panel gap={0}>
            <If when={!configured()}><Cell label="配置 DeepSeek" icon="settings" detail="开启对话、图片识别和账单分析" press={() => s.go({ page: "agentSettings" })} /></If>
            <If when={configured()}>
              <Cell label="分析本月支出" icon="analytics" press={() => remember("帮我分析本月的支出结构，列出最大的三笔消费。")} />
              <Line /><Cell label="临时记忆模式" toggle={state()?.temporary ?? false} detail="本次不读取或写入长期记忆"
                press={() => call(s, "temporary", { enabled: !state()?.temporary })} />
            </If>
          </Panel>
        </If>
        <If when={(state()?.total ?? 0) > (state()?.messages.length ?? 0)}>
          <Button label="更早的消息" small press={() => { limit += 40; follow.set(false); void load(); }} />
        </If>
        <Each of={state()?.messages ?? []} key={m => m.id}>{m => (
          <ChatMessage s={s} message={m()} speaking={state()?.speaking === m().id} running={!!state()?.running}
            editable={!state()?.running && state()?.lastUser === m().id}
            edit={() => { editing.set(m().id); input.set(m().text); expanded.set(false); }} />
        )}</Each>
        <Each of={state()?.drafts ?? []} key={d => d.id}>{d => <DraftCard s={s} draft={d()} running={!!state()?.running} />}</Each>
        <If when={state()?.steps.length}>
          <Cell label={state()?.activity || "处理过程"} value={showSteps() ? "收起" : "展开"} press={() => showSteps.update(x => !x)} />
          <If when={showSteps()}><Each of={state()?.steps ?? []}>{step => (
            <Hint text={step().title + (step().elapsed ? " · " + (step().elapsed / 1000).toFixed(1) + " 秒" : "") +
              (step().summary ? "\n" + step().summary : "")} />
          )}</Each></If>
        </If>
        <If when={state()?.running && !state()?.stream}><Hint text={state()?.activity || "正在输入…"} /></If>
        <If when={state()?.stream}><Markdown s={s} text={state()?.stream ?? ""} /></If>
        <If when={state()?.approval}>
          <Panel>
            <Title text={state()?.approval?.title ?? ""} />
            <Hint text={state()?.approval?.text ?? ""} />
            <View style={row}>
              <Button label="拒绝" grow press={() => approve(false)} /><Button label="仅允许这次" grow primary press={() => approve(true)} />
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
        <Each of={state()?.suggestions ?? []}>{item => (
          <Cell label={item().name} detail={item().url} press={() => importSkill(s, item().url)} />
        )}</Each>
        <If when={problem()}>
          <View style={between}>
            <View style={{ flex: 1 }}><Hint text={problem() ?? ""} danger /></View>
            <If when={state()?.problem}><Button label="知道了" small press={() => call(s, "dismiss")} /></If>
          </View>
        </If>
      </View>
    </Scroll>
    <If when={!follow()}><View style={{ alignSelf: "center" }}><Button label="回到底部" small icon="down" press={() => bottom()} /></View></If>
    <View style={{ ...glass(), padding: 10, borderRadius: 30, marginHorizontal: 14, marginBottom: 12, gap: 7 }}>
      <If when={editing()}>
        <View style={between}><Hint text="正在编辑上一条消息" /><Button small label="取消编辑" press={() => { editing.set(""); input.set(state()?.input ?? ""); }} /></View>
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
      <If when={skills().length || servers().length}><Hint text={`已选 ${skills().length} 个技能 · ${servers().length} 项远程服务`} /></If>
      <View style={{ ...row, gap: 5 }}>
        <If when={!editing() && !state()?.running}><Circle icon={expanded() ? "close" : "plus"} label="添加附件或工具" plain
          press={() => { Keyboard.dismiss(); expanded.update(v => !v); }} /></If>
        <Input testID="composer" value={input()} onChange={e => remember(e.value)} multiline maxLength={6000}
          placeholder={configured() ? "发消息给六分仪" : "午餐 26.5"} accessibilityLabel="消息"
          onFocus={() => expanded.set(false)}
          style={{ flex: 1, minHeight: 46, maxHeight: 125, paddingVertical: 11, paddingHorizontal: 6,
            color: palette().ink, placeholderColor: palette().subtle, fontSize: 16 }} />
        <If when={state()?.running}><Circle label="停止任务" icon="close" press={() => call(s, "stop")} /></If>
        <If when={!state()?.running || input().trim()}>
          <Circle label={configured() || attachments() ? "发送" : "生成草稿"} icon="send" primary press={() => send()} />
        </If>
      </View>
      <If when={expanded()}>
        <Scroll style={{ maxHeight: 238 }} keyboardShouldPersistTaps="handled">
          <View style={{ gap: 8, padding: 6 }}>
            <View style={row}>
              <Button label="拍照" small grow press={() => pick("camera")} />
              <Button label="图片" small grow press={() => pick("image")} />
              <Button label="文件" small grow press={() => pick("file")} />
            </View>
            <Hint text="发送时，图片和标为云端解析的文件将交给 DeepSeek 处理。" />
            <If when={!attachments() && input().trim()}><Button label="在本机生成草稿" small press={prepareLocal} /></If>
            <Each of={config()?.skills.filter(i => i.enabled) ?? []}>{item => (
              <Cell label={item().name} detail={item().description} toggle={skills().includes(item().id!)}
                press={() => toggle("skills", item().id!)} />
            )}</Each>
            <Each of={config()?.servers.filter(i => i.enabled) ?? []}>{item => (
              <Cell label={item().name} detail={item().endpoint} toggle={servers().includes(item().id)}
                press={() => toggle("servers", item().id)} />
            )}</Each>
            <Cell label="管理技能与连接" icon="settings" press={() => s.go({ page: "agentSettings" })} />
          </View>
        </Scroll>
      </If>
    </View>
  </View>;
}

export function AgentPage(props: Props & { page: string }) {
  const s = props.s, page = props.page;
  if (!s.native) return <LocalAssistant s={s} />;
  if (page === "agent") return <Chat s={s} />;
  if (page === "history") return <History s={s} />;
  return <AssistantSettings s={s} page={page} />;
}
