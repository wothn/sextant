import { computed, Image, Keyboard, signal, Text, View } from "nsh";
import { TextView } from "nsh/base";
import { kinds, money, parseCents, timestamp, type Kind } from "./domain";
import { usedMemories } from "./AgentMemory";
import { chooseCategory } from "./EntryEditor";
import { Icon } from "./icons";
import { errorText, type LedgerState } from "./ledger";
import { between, Button, Cell, Circle, Field, Footer, Hint, palette, Panel, row, Title } from "./ui";

export interface Draft {
  id: string; type: Kind; action: string; status: string; amount: number; date: number; category: string | null;
  payment: string | null; description: string; theme?: string; management: boolean; result?: string;
  previous?: { amount: number; category?: string; description: string };
}
export interface Attachment { id: string; name: string; local: boolean; canUseLocal: boolean }
export interface Process {
  id: string; thinking: boolean; elapsed: number;
  steps: { id: string; inputTokens?: number; outputTokens?: number; totalTokens?: number; status: string; tool?: string; summary: string; reasoning?: string; elapsed: number; truncated: boolean }[] | null;
}
export interface Message {
  model?: string; hasMemory?: boolean; freshContext?: boolean; steering?: boolean; process?: Process;
  id: string; role: string; text: string; images: string[]; documents: Attachment[]; drafts: Draft[];
  sources: { title: string; url: string }[]; details: { title: string; count: number; amount: number }[];
  reports: { title: string; format: string; count: number; preview: string }[];
  parts: { text: string; sticker?: string }[];
}
type Props = { s: LedgerState };
export function call(s: LedgerState, op: string, args?: object) {
  return s.native!.agent(op, args).catch(e => { s.error.set(errorText(e)); });
}
export function Picture(p: Props & { id: string; sticker?: boolean; full?: boolean }) {
  const src = signal(""), bad = signal(false);
  const { s, id } = p;
  void s.native!.agent<string>("thumbnail", { id, sticker: !!p.sticker, full: !!p.full })
    .then(src.set).catch(() => bad.set(true));
  const open = () => s.go({ page: "form", title: "图片", render: () => <Picture s={s} id={id} full /> });
  return <View onPress={p.full || p.sticker ? undefined : open} style={{ borderRadius: 17, overflow: "hidden",
    backgroundColor: p.sticker ? "transparent" : palette().inset, justifyContent: "center", alignItems: "center",
    width: p.full ? "100%" : p.sticker ? 108 : 76, height: p.full ? 480 : p.sticker ? 108 : 76 }}>
    <If when={src() && !bad()} else={<Hint text={bad() ? p.sticker ? id : "无法显示" : "…"} />}>
      <Image src={src()} accessibilityLabel={p.sticker ? id : "图片"} onError={() => bad.set(true)}
        style={{ width: "100%", height: "100%", objectFit: p.sticker || p.full ? "contain" : "cover" }} />
    </If>
  </View>;
}
function copyText(s: LedgerState, text: string, success = "已复制") {
  void s.native!.system("copyText", { text }).then(() => s.toast(success)).catch(e => s.toast(errorText(e)));
}
export function Markdown(p: Props & { text: string; streaming?: boolean }) {
  return <TextView markdown={p.text} options={{ streaming: !!p.streaming }} selectable links="report" tableScrollbar codeBlockScrollbar
    renderImage={img => <Hint text={img.alt || "外部图片"} />}
    onLinkPress={e => copyText(p.s, e.url, "已复制链接")}
    styles={{ root: { color: palette().ink, fontSize: 16, lineHeight: 25 },
      heading: { fontWeight: "700", color: palette().ink }, link: { color: palette().ink, fontWeight: "600" },
      codeBlock: { backgroundColor: palette().inset, borderRadius: 15, padding: 12 },
      code: { color: palette().ink, backgroundColor: palette().inset }, paragraph: { color: palette().ink } }} />;
}

// Keep the existing format for saved drafts, history and model context. The
// editor only ever receives the follow-up, never the quoted lines.
export function splitQuote(value: string, hasAttachments = false) {
  if (!value.startsWith("> ")) return { quote: "", text: value };
  // A message sent with just a quote and an attachment has its trailing blank lines trimmed.
  const separator = value.indexOf("\n\n");
  const end = hasAttachments && separator < 0 ? value.length : separator;
  if (end > 2) {
    const lines = value.slice(0, end).split("\n");
    if (lines.every(line => line.startsWith("> "))) {
      return { quote: lines.map(line => line.slice(2)).join("\n"), text: value.slice(end + 2) };
    }
  }
  return { quote: "", text: value };
}
export function quotePrefix(quote: string) {
  return quote ? quote.split("\n").map(line => "> " + line).join("\n") + "\n\n" : "";
}
export function QuotePreview(p: Props & { text: string; update?: (text: string) => boolean; compact?: boolean }) {
  const preview = computed(() => TextView.plainText(TextView.parse(p.text)).replace(/\s+/g, " ").trim() || p.text);
  const color = () => p.update ? palette().ink : palette().inverse;
  function open() {
    const { s, text, update } = p;
    Keyboard.dismiss();
    s.go({ page: "form", title: "引用内容", render: () => {
      if (!update) return <Markdown s={s} text={text} />;
      const editing = signal(false), excerpt = signal(text);
      s.watchDraft(excerpt);
      return <If when={editing()} else={<>
        <View style={between}><Hint text="六分仪助手" />
          <Circle plain icon="edit" label="编辑引用" press={() => editing.set(true)} />
        </View>
        <Markdown s={s} text={text} />
      </>}>
        <Field value={excerpt} label="引文" limit={6000} multiline />
        <Footer s={s} label="保存引用" save={() => { if (update(excerpt())) s.back(); }} />
      </If>;
    } });
  }
  return <View testID={p.update ? "quote-preview" : "quoted-message"}
    style={{ ...row, gap: 2, borderRadius: 15, paddingLeft: 11, paddingRight: p.update ? 0 : 10,
      backgroundColor: p.update ? palette().inset : palette().inverse + "1A" }}>
    <View role="button" accessibilityLabel="查看引用" onPress={open} pressedStyle={{ opacity: 0.6 }}
      style={{ flex: 1, paddingVertical: 9, minHeight: 44, justifyContent: "center" }}>
      <View style={{ gap: 2, borderLeftWidth: 2, borderLeftColor: color() + "80", paddingLeft: 9 }}>
        <If when={!p.compact}><Text style={{ fontSize: 12, fontWeight: "600", color: color() }}>六分仪助手</Text></If>
        <Text style={{ fontSize: 13, lineHeight: 18, color: color(), opacity: 0.76, numberOfLines: p.compact ? 1 : 2 }}>{preview()}</Text>
      </View>
    </View>
    <If when={p.update}><Circle plain icon="close" label="取消引用" press={() => p.update?.("")} /></If>
  </View>;
}

export function DraftCard(p: Props & { draft: Draft; running: boolean }) {
  const { s } = p, d = () => p.draft;
  const isEntry = () => !d().management && !d().theme;
  const label = () => d().theme ? "更换主题" : d().management ? "管理变更" :
    d().action === "delete" ? "删除流水" : d().action === "update" ? "修改流水" : "新增" + kinds[d().type];
  function adjust() {
    const item = d();
    s.go({ page: "form", title: "调整草稿", render: () => {
      const amount = signal(money(item.amount).slice(1)), note = signal(item.description), cat = signal(item.category ?? "");
      s.watchDraft(() => [amount(), note(), cat()]);
      const save = () => {
        const cents = parseCents(amount());
        if (!cents) { s.toast("请输入有效金额"); return; }
        void s.run(() => s.native!.agent("adjust", { id: item.id, amount: cents,
          description: note(), category: cat() || null }), s.back);
      };
      return <>
        <Panel>
          <Field value={amount} amount label="金额（元）" limit={12} />
          <Field value={note} label="备注" limit={1000} />
          <If when={item.type !== "transfer"}><Cell label="分类" value={s.cat().category(cat())}
            press={() => chooseCategory(s, cat, item.type)} /></If>
        </Panel>
        <Footer s={s} save={save} label="更新草稿" />
      </>;
    } });
  }
  function decide(approve: boolean) {
    const id = d().id;
    const commit = () => { void call(s, "decide", { id, approve }); };
    if (approve && d().action === "delete") s.confirm({ title: "确认删除流水？", message: d().description + " " + money(d().amount),
      submit: "确认删除", confirm: commit });
    else commit();
  }
  return <Panel>
    <Title text={label()} sub={isEntry() ? [timestamp(d().date), s.cat().category(d().category), s.cat().payment(d().payment)].filter(Boolean).join(" · ") : undefined} />
    <If when={isEntry()}><Text style={{ fontSize: 26, fontWeight: "600", color: palette().ink }}>{money(d().amount)}</Text></If>
    <If when={d().previous && d().action === "update"}>
      <Hint text={"原记录 · " + money(d().previous?.amount ?? 0) + " " + (d().previous?.description ?? "")} />
    </If>
    <If when={d().description}><Text style={{ fontSize: 15, lineHeight: 22, color: palette().ink }}>{d().description}</Text></If>
    <If when={d().result}><Hint text={d().result ?? ""} /></If>
    <If when={!p.running && d().status === "candidate"}>
      <Button label="选择这笔" press={() => call(s, "choose", { id: d().id })} />
    </If>
    <If when={!p.running && d().status === "pending"}>
      <View style={{ ...row, flexWrap: "wrap" }}>
        <Button label="拒绝" small press={() => decide(false)} />
        <If when={isEntry() && d().action !== "delete"}><Button label="调整" small press={adjust} /></If>
        <Button label={d().action === "create" ? "确认入账" : "确认变更"} grow small primary press={() => decide(true)} />
      </View>
    </If>
    <If when={!p.running && d().status === "applied" && !d().management}>
      <Button label="撤销变更" small press={() => call(s, "undo", { id: d().id })} />
    </If>
  </Panel>;
}
type Expand = (runId: string, expanded: boolean) => void;
const toolNames: Record<string, string> = {
  inspect_ledger_schema: "查看账本结构", query_ledger: "查询账本", run_local_analysis: "本机分析",
  prepare_transaction_change: "准备记账变更", show_ledger_details: "整理账本明细", list_workspace: "查看本轮文件",
  list_management: "查看管理项目", prepare_management_change: "准备管理草稿", set_preference: "准备主题变更",
  search_public_web: "联网搜索", fetch_public_page: "读取公开网页", create_calendar_event: "创建日程", set_clock_alarm: "设置闹钟",
  recall: "查找记忆", remember: "保存记忆", update_memory: "更新记忆", forget: "删除记忆",
  find_skills: "搜索技能", read_skill: "读取技能", draft_skill: "起草技能", preview_skill_install: "预览技能",
  list_mcp_tools: "查看远程工具", call_mcp_tool: "调用远程工具",
};
function elapsed(ms: number) {
  return ms > 0 ? " · " + (ms < 100 ? "<0.1" : (ms / 1000).toFixed(1)) + " 秒" : "";
}
function AgentProcess(p: { process: Process; model?: string; activity?: string; expand: Expand }) {
  const expanded = () => !!p.process.steps;
  const label = () => p.activity || (p.process.thinking ? "思考过程" : "处理过程");
  return <View style={{ gap: 4 }}>
    <View testID={"process-" + p.process.id} role="button" accessibilityLabel={label()}
      accessibilityState={{ expanded: expanded() }} pressedStyle={{ opacity: 0.6 }}
      onPress={() => p.expand(p.process.id, !expanded())} style={{ ...row, minHeight: 44, gap: 6 }}>
      <If when={p.model}><Text style={{ flex: 1, color: palette().muted, fontSize: 13, numberOfLines: 1 }}>{p.model}</Text></If>
      <Text style={{ color: palette().muted, fontSize: 14, fontWeight: "500", flexShrink: 1 }}>
        {label() + (p.activity ? "" : elapsed(p.process.elapsed))}
      </Text>
      <Icon name={expanded() ? "down" : "next"} size={16} color={palette().muted} />
    </View>
    <If when={expanded()}>
      <View selectable style={{ marginLeft: 5, paddingLeft: 13, borderLeftWidth: 2,
        borderLeftColor: palette().line, gap: 8, marginBottom: 6 }}>
        <Each of={p.process.steps ?? []} key={step => step.id}>{step => (
          <View style={{ gap: 3 }}>
            <If when={step().reasoning}>
              <Text style={{ fontSize: 14, lineHeight: 22, color: palette().muted }}>{step().reasoning}</Text>
            </If>
            <If when={step().tool}><Hint text={(toolNames[step().tool!] ?? step().tool) + elapsed(step().elapsed)} /></If>
            <If when={!step().tool}>
              <Hint text={step().inputTokens != null || step().outputTokens != null ?
                "输入 " + (step().inputTokens ?? "未知") + " · 输出 " + (step().outputTokens ?? "未知") + " Token" :
                step().totalTokens != null ? "共 " + step().totalTokens + " Token" : "用量未知"} />
            </If>
            <If when={step().summary}><Hint text={step().summary} danger={step().status === "failed"} /></If>
            <If when={step().truncated}><Hint text="展示内容已截断" /></If>
          </View>
        )}</Each>
      </View>
    </If>
  </View>;
}
export function ChatMessage(p: Props & { message: Message; source?: boolean; speaking: boolean; editable: boolean;
  edit: (body: ReturnType<typeof splitQuote>) => void;
  activity?: string; expand: Expand;
  running: boolean; canQuote: boolean; quote: () => void }) {
  const { s } = p;
  const m = () => p.message;
  const user = () => m().role === "user";
  const body = computed(() => splitQuote(user() ? m().text : "", !!(m().images.length || m().documents.length)));
  function openDetail(index: number) {
    const title = m().details[index].title;
    let ids: string[] = [];
    void s.run(async () => { ids = await s.native!.agent<string[]>("detail", { id: m().id, index }); },
      () => s.go({ page: "detail", title, ids }));
  }
  function copy() {
    copyText(s, m().text);
  }
  return <View testID={"message-" + m().id} style={{ gap: 9 }}>
    <If when={m().steering}><View style={{ alignSelf: "flex-end" }}><Hint text="追加指令" /></View></If>
    <If when={!user() && m().model && !m().process}><Hint text={m().model ?? ""} /></If>
    <If when={m().images.length}>
      <View style={{ ...row, flexWrap: "wrap", justifyContent: "flex-end" }}>
        <Each of={m().images} key={id => id}>{id => <Picture s={s} id={id()} />}</Each>
      </View>
    </If>
    <Each of={m().documents} key={doc => doc.id}>{doc => (
      <Hint text={doc().name + (doc().local ? " · 本机分析" : " · 云端解析")} />
    )}</Each>
    <If when={m().freshContext}><Hint text="记忆有变更，从这里开始续聊。之前的消息只在本机显示。" /></If>
    <If when={p.source}><Hint text="这条消息是记忆来源" /></If>
    <If when={user() && !!m().text}>
      <View style={{ alignSelf: "flex-end", maxWidth: "90%", width: body().quote ? "90%" : undefined,
        paddingHorizontal: 17, paddingVertical: 12, gap: 8,
        backgroundColor: palette().ink, borderRadius: 22, borderBottomRightRadius: 7 }}>
        <If when={body().quote}><QuotePreview s={s} text={body().quote} /></If>
        <If when={body().text}>
          <View selectable><Text style={{ fontSize: 16, lineHeight: 24, color: palette().inverse }}>{body().text}</Text></View>
        </If>
      </View>
    </If>
    <If when={!user()}>
      <If when={m().process}><AgentProcess process={m().process!} model={m().model} expand={p.expand} /></If>
      <If when={m().parts.length} else={<Markdown s={s} text={m().text} />}>
        <View selectable style={{ gap: 9 }}>
          {/* Snapshots and recycled rows can replace parts. Picture loads its sticker ID only on mount. */}
          <Each of={m().parts} key={(part, index) => part.sticker ?? index}>{part => (
            <If when={part().sticker} else={<View style={{ backgroundColor: palette().panel, paddingVertical: 12,
              paddingHorizontal: 16, borderRadius: 22, borderBottomLeftRadius: 7, alignSelf: "flex-start" }}>
              <Text style={{ fontSize: 16, color: palette().ink, lineHeight: 24 }}>{part().text}</Text>
            </View>}>
              <Picture s={s} id={part().sticker!} sticker />
            </If>
          )}</Each>
        </View>
      </If>
    </If>
    <If when={m().hasMemory}>
      <View style={row}><Button label="本次带入的记忆" icon="history" small plain press={() => usedMemories(s, m().id)} /></View>
    </If>
    <Each of={m().details} key="index">{(detail, i) => (
      <Panel padding={12}><Cell icon="note" label={detail().title} value={money(detail().amount)}
        detail={detail().count + " 笔"} press={() => openDetail(i())} /></Panel>
    )}</Each>
    <Each of={m().reports} key="index">{(report, i) => (
      <Panel>
        <Title text={report().title || "账本报告"} sub={report().format + " · " + report().count + " 行"} />
        <If when={report().preview}><Hint text={report().preview} /></If>
        <View style={row}>
          <Button label="存到文件" grow primary press={() => call(s, "report", { id: m().id, index: i(), attach: false })} />
          <Button label="作为附件" grow press={() => call(s, "report", { id: m().id, index: i(), attach: true })} />
        </View>
      </Panel>
    )}</Each>
    <If when={m().sources.length}>
      <Panel gap={0}><Each of={m().sources} key={source => source.url}>{(source, i) => (
        <Cell label={source().title} detail={source().url} press={() => call(s, "source", { id: m().id, index: i() })} />
      )}</Each></Panel>
    </If>
    <Each of={m().drafts} key={draft => draft.id}>{d => <DraftCard draft={d()} s={s} running={p.running} />}</Each>
    <If when={m().text || p.editable}>
      <View style={{ ...row, justifyContent: user() ? "flex-end" : "flex-start", gap: 0, opacity: 0.7 }}>
        <If when={m().text}><Circle plain icon="copy" label="复制" press={copy} /></If>
        <If when={p.editable}><Circle plain icon="edit" label="编辑重发" press={() => p.edit(body())} /></If>
        <If when={!user() && m().text}>
          <If when={p.canQuote}><Circle plain icon="quote" label="引用" press={p.quote} /></If>
          <Circle plain icon={p.speaking ? "stop" : "voice"} label={p.speaking ? "停止朗读" : "朗读"}
            press={() => call(s, "speech", { id: m().id })} />
        </If>
      </View>
    </If>
    <If when={user() && m().process}>
      <AgentProcess process={m().process!} activity={p.activity} expand={p.expand} />
    </If>
  </View>;
}
