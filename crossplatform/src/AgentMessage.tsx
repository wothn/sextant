import { Image, signal, Text, View } from "nsh";
import { TextView } from "nsh/base";
import { kinds, money, parseCents, timestamp, type Kind } from "./domain";
import { chooseCategory } from "./EntryEditor";
import { errorText, type LedgerState } from "./ledger";
import { Button, Cell, Field, Footer, Hint, Line, palette, Panel, row, Title } from "./ui";

export interface Draft {
  id: string; type: Kind; action: string; status: string; amount: number; date: number; category: string | null;
  payment: string | null; description: string; theme?: string; management: boolean; result?: string;
  previous?: { amount: number; category?: string; description: string };
}
export interface Attachment { id: string; name: string; local: boolean; canUseLocal: boolean }
export interface Message {
  model?: string; steering?: boolean;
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
export function Markdown(p: Props & { text: string }) {
  return <TextView markdown={p.text} selectable links="report" tableScrollbar codeBlockScrollbar
    renderImage={img => <Hint text={img.alt || "外部图片"} />}
    onLinkPress={e => copyText(p.s, e.url, "已复制链接")}
    styles={{ root: { color: palette().ink, fontSize: 16, lineHeight: 25 },
      heading: { fontWeight: "700", color: palette().ink }, link: { color: palette().ink, fontWeight: "600" },
      codeBlock: { backgroundColor: palette().inset, borderRadius: 15, padding: 12 },
      code: { color: palette().ink, backgroundColor: palette().inset }, paragraph: { color: palette().ink } }} />;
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
export function ChatMessage(p: Props & { message: Message; speaking: boolean; editable: boolean; edit: () => void;
  running: boolean; canQuote: boolean; quote: () => void }) {
  const { s } = p;
  const m = () => p.message;
  const user = () => m().role === "user";
  function openDetail(index: number) {
    const title = m().details[index].title;
    let ids: string[] = [];
    void s.run(async () => { ids = await s.native!.agent<string[]>("detail", { id: m().id, index }); },
      () => s.go({ page: "detail", title, ids }));
  }
  function copy() {
    copyText(s, m().text);
  }
  return <View style={{ gap: 9 }}>
    <If when={m().steering}><View style={{ alignSelf: "flex-end" }}><Hint text="追加指令" /></View></If>
    <If when={!user() && m().model}><Hint text={m().model ?? ""} /></If>
    <If when={m().images.length}>
      <View style={{ ...row, flexWrap: "wrap", justifyContent: "flex-end" }}>
        <Each of={m().images} key={id => id}>{id => <Picture s={s} id={id()} />}</Each>
      </View>
    </If>
    <Each of={m().documents}>{doc => <Hint text={doc().name + (doc().local ? " · 本机分析" : " · 云端解析")} />}</Each>
    <If when={user() && !!m().text}>
      <View style={{ alignSelf: "flex-end", maxWidth: "90%", paddingHorizontal: 17, paddingVertical: 12,
        backgroundColor: palette().ink, borderRadius: 22, borderBottomRightRadius: 7 }}>
        <Text style={{ fontSize: 16, lineHeight: 24, color: palette().inverse }}>{m().text}</Text>
      </View>
    </If>
    <If when={!user()}>
      <If when={m().parts.length} else={<Markdown s={s} text={m().text} />}>
        <Each of={m().parts}>{part => (
          <If when={part().sticker} else={<View style={{ backgroundColor: palette().panel, paddingVertical: 12,
            paddingHorizontal: 16, borderRadius: 22, borderBottomLeftRadius: 7, alignSelf: "flex-start" }}>
            <Text style={{ fontSize: 16, color: palette().ink, lineHeight: 24 }}>{part().text}</Text>
          </View>}>
            <Picture s={s} id={part().sticker!} sticker />
          </If>
        )}</Each>
      </If>
    </If>
    <Each of={m().details}>{(detail, i) => (
      <Panel padding={12}><Cell icon="note" label={detail().title} value={money(detail().amount)}
        detail={detail().count + " 笔"} press={() => openDetail(i())} /></Panel>
    )}</Each>
    <Each of={m().reports}>{(report, i) => (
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
      <Panel gap={0}><Each of={m().sources}>{(source, i) => (
        <Cell label={source().title} detail={source().url} press={() => call(s, "source", { id: m().id, index: i() })} />
      )}</Each></Panel>
    </If>
    <Each of={m().drafts} key={draft => draft.id}>{d => <DraftCard draft={d()} s={s} running={p.running} />}</Each>
    <View style={{ ...row, justifyContent: user() ? "flex-end" : "flex-start", gap: 3 }}>
      <If when={m().text}><Button plain small label="复制" press={copy} /></If>
      <If when={p.editable}><Button plain small label="编辑重发" press={p.edit} /></If>
      <If when={!user() && m().text}>
        <If when={p.canQuote}><Button plain small label="引用" press={p.quote} /></If>
        <Button plain small label={p.speaking ? "停止朗读" : "朗读"} press={() => call(s, "speech", { id: m().id })} />
      </If>
    </View>
  </View>;
}
