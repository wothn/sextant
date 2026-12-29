import { cleanup, computed, Keyboard, signal, Text, View } from "nsh";
import { choose } from "./EntryEditor";
import { clockText, dayText, parseTime, plusDays } from "./dates";
import { errorText, type LedgerState } from "./ledger";
import type { Session } from "./agentSession";
import { Button, Cell, Empty, Field, Footer, Hint, Line, palette, Panel, row, Segment, Title } from "./ui";

const modes = { OFF: "关闭", MANUAL: "手动", SMART: "智能" };
const progress: Record<string, string> = { ACTIVE: "进行中", DEFERRED: "暂缓", COMPLETED: "已完成", CANCELLED: "已取消" };
const kinds = ["个人", "偏好", "计划", "交流", "经历"].map(label => ({ id: label, label }));
const date = (time: number) => dayText(time) + " " + clockText(time);
export interface MemoryRef { id: string; version: number }
interface Memory extends MemoryRef {
  text: string; time: number; automatic: boolean; kind: string; paused: boolean; hasSource: boolean;
  sentAt?: number; eventDate?: string; status: string; archived: boolean; expiresAt?: number; standing?: boolean;
}
interface Memories { mode: keyof typeof modes; generation: number; entries: Memory[] }
interface Source { id: string; message: string; title: string; text: string; start: number; end: number; time?: number }
interface Usage { via: string; entry?: Memory }
const ref = (m: MemoryRef) => ({ id: m.id, version: m.version });

function action(s: LedgerState, op: string, args: object, done: () => void) {
  Keyboard.dismiss();
  void s.run(() => s.native!.agent(op, args), done);
}

export function openMemorySource(s: LedgerState, target: MemoryRef) {
  let source: Source | null = null;
  void s.run(async () => { source = await s.native!.agent<Source | null>("memorySource", ref(target)); }, () => {
    if (!source) { s.toast("来源不可用，原消息可能已修改"); return; }
    const original = source;
    async function locate() {
      const show = () => action(s, "open", { id: original.id, focus: original.message }, () => {
        const routes = s.nav.routes();
        const chat = routes.findIndex(route => route.page === "agent");
        if (chat >= 0) s.nav.pop(routes.length - chat - 1);
        else s.nav.setRoutes([routes[0], { page: "agent" }]);
      });
      try {
        const current = await s.native!.agent<Session>("state", { limit: 10 });
        if (current.running) { s.toast("请等待当前回复结束后再切换对话"); return; }
        const draft = current.id !== original.id && (current.input || current.images.length || current.documents.length);
        if (draft || s.nav.routes().some(s.dirty)) s.confirm({
          title: "返回原对话？", message: "未保存的修改或未发送的内容可能丢失。", submit: "继续", confirm: show });
        else show();
      } catch (e) { s.error.set(errorText(e)); }
    }
    s.go({ page: "form", title: "记忆来源", render: () => <>
      <Title text={original.title} sub={original.time ? date(original.time) : "发送时间未知"} />
      <Panel>
        <View selectable style={{ gap: 6 }}>
          <If when={original.start > 0}><Hint text={original.text.slice(0, original.start)} /></If>
          <Text style={{ color: palette().ink, fontSize: 17, lineHeight: 26 }}>{original.text.slice(original.start, original.end)}</Text>
          <If when={original.end < original.text.length}><Hint text={original.text.slice(original.end)} /></If>
        </View>
      </Panel>
      <Button label="回到这条消息" primary press={locate} />
    </> });
  });
}

function edit(s: LedgerState, item?: Memory, after?: () => void) {
  const done = () => { s.back(); after?.(); };
  const target = item ? ref(item) : {};
  s.go({ page: "form", title: item ? "编辑记忆" : "添加记忆", render: () => {
    const value = signal(item?.text ?? ""), kind = signal(item?.kind ?? "个人");
    const status = signal(item?.status ?? "ACTIVE"), archived = signal(!!item?.archived);
    const expiry = signal(item?.expiresAt ?? null), event = signal(item?.eventDate ?? null);
    s.watchDraft(() => [value(), kind(), status(), archived(), expiry(), event()]);
    function save() {
      action(s, "editMemory", { ...target, text: value(), kind: kind(), status: status(), archived: archived(),
        expiresAt: expiry(), eventDate: event() }, done);
    }
    const expired = () => expiry() != null && expiry()! <= s.now();
    return <>
      <Panel>
        <Field label="内容" value={value} limit={160} multiline hint="一句话写下一件事" />
        <Cell label="类别" value={kind()} press={() => choose(s, "记忆类别", kind, kinds)} />
        <If when={kind() === "计划"}>
          <Line />
          <Cell label="计划进度" value={progress[status()]} detail="暂缓、完成或取消后，仅在回顾、修改或遗忘时查找。"
            press={() => choose(s, "计划进度", status, Object.keys(progress).map(id => ({ id, label: progress[id] })))} />
        </If>
      </Panel>
      <Panel gap={0}>
        <If when={item}>
          <Cell label={item?.hasSource ? "查看原聊天" : "来源不可用"} icon="history"
            detail={(item?.sentAt ? "说于 " + date(item.sentAt) + "\n" : "") + "更新于 " + date(item!.time)}
            press={item?.hasSource ? () => openMemorySource(s, item!) : undefined} />
          <Line />
        </If>
        <Cell label="事件日期" value={event() ?? "未指定"} press={() => s.go({ page: "date",
          initial: parseTime(event() ?? "") ?? Date.now(), choose: day => event.set(dayText(day)) })} />
        <If when={event()}><Button small plain label="移除事件日期" press={() => event.set(null)} /></If>
        <Line />
        <Cell label="使用至" value={expiry() ? dayText(expiry()! - 1) : "长期有效"}
          detail={expired() ? "已到期，不再带入对话。" : "到期后仍可在这里查看和编辑。"}
          press={() => s.go({ page: "date", initial: expiry() ? expiry()! - 1 : plusDays(Date.now(), 30),
            choose: day => expiry.set(plusDays(day, 1)) })} />
        <If when={expiry()}><Button small plain label="改为长期有效" press={() => expiry.set(null)} /></If>
        <Line />
        <Cell label="归档" toggle={archived()} detail="只在你明确回顾、修改或要求遗忘时查找。"
          press={() => archived.update(v => !v)} />
      </Panel>
      <If when={item?.standing}>
        <Hint text="这是你确认过的交流约定。启用记忆后，除临时对话外，每次聊天都会带入。" />
      </If>
      <If when={item?.hasSource && item?.text !== value().trim()}><Hint text="修改原文后，这条记忆将改为手动记录，解除与原聊天的关联。" /></If>
      <Footer s={s} save={save} />
      <If when={item}>
        <Button label={item?.paused ? "恢复使用这条记忆" : "暂停使用这条记忆"} press={() => {
          const pause = () => action(s, "pauseMemory", target, done);
          if (s.dirty(s.top())) s.confirm({ title: "放弃本次修改？", message: "只更改使用权限，计划进度保持原样。", submit: "继续", confirm: pause });
          else pause();
        }} />
        <Button label="删除记忆" danger press={() => s.confirm({ title: "删除这条记忆？",
          message: item!.text + "\n\n删除后，六分仪不会再从长期记忆中使用它。原聊天仍会保留。", submit: "删除",
          confirm: () => action(s, "removeMemory", target, done) })} />
      </If>
    </>;
  } });
}

export function SavedMemory(p: { s: LedgerState; target: MemoryRef }) {
  const { s } = p;
  function view() {
    let memory: Memory;
    void s.run(async () => { memory = await s.native!.agent<Memory>("readMemory", ref(p.target)); }, () => edit(s, memory));
  }
  return <View style={{ ...row, gap: 4 }}>
    <Hint text="记住了" /><Button small plain label="查看" press={view} />
    <Button small plain label="撤销" press={() => action(s, "removeMemory", ref(p.target), () => s.toast("已撤销保存，原聊天仍会保留"))} />
  </View>;
}

export function usedMemories(s: LedgerState, id: string) {
  s.go({ page: "form", title: "本次带入的记忆", render: () => {
    const items = signal<Usage[]>([]);
    const load = () => { void s.native!.agent<Usage[]>("memoryUses", { id }).then(items.set).catch(e => s.error.set(errorText(e))); };
    load();
    cleanup(s.native!.on("memoriesChanged", load));
    return <>
      <Hint text="这里只展示本轮提供给模型的记录。已删除、停用或修改的内容不会再次显示。" />
      <Panel gap={0}>
        <Each of={items()} key="index">{(u, i) => <View>
          <If when={i() > 0}><Line /></If>
          <Cell label={u().entry?.text ?? "此版本已不可用"} detail={u().via === "background" ? "自动带入" : "主动查询"}
            press={u().entry ? () => edit(s, u().entry!, load) : undefined} />
        </View>}</Each>
      </Panel>
    </>;
  } });
}

export function MemoryPage(props: { s: LedgerState }) {
  const { s } = props;
  const data = signal<Memories>({ mode: "OFF", generation: 0, entries: [] }), query = signal("");
  const order = signal<"edit" | "event">("edit");
  const load = () => { void s.native!.agent<Memories>("memory").then(next => {
    if (next.generation >= data().generation) data.set(next);
  }).catch(e => s.error.set(errorText(e))); };
  load();
  cleanup(s.native!.on("memoriesChanged", load));
  cleanup(s.native!.on<{ id: string; count: number }>("memoryImport", file => {
    const decide = (approve: boolean) => action(s, "importMemories", { id: file.id, approve }, load);
    s.confirm({ title: "导入 " + file.count + " 条新记忆？", message: "不覆盖已有记录。导入的记忆会暂停使用，你可以检查后逐条恢复。",
      submit: "导入", confirm: () => decide(true), cancel: () => decide(false) });
  }));
  const hasDates = computed(() => data().entries.some(m => m.eventDate));
  const byEvent = () => hasDates() && order() === "event";
  const info = (m: Memory) => [m.kind === "计划" ? "计划" + progress[m.status] : m.kind, m.paused && "已暂停使用",
    m.archived && "已归档", m.expiresAt && m.expiresAt <= s.now() && "已到期", m.standing && "交流约定",
    m.automatic ? "自动" : "手动", byEvent() ? m.eventDate ?? "事件日期未知" : dayText(m.time)]
    .filter(Boolean).join(" · ");
  const items = computed(() => {
    const term = query().trim().toLowerCase();
    const list = data().entries.filter(m => (m.text + info(m) + (m.eventDate ?? "")).toLowerCase().includes(term));
    return list.sort((a, b) => (byEvent() ? (b.eventDate ?? "").localeCompare(a.eventDate ?? "") : 0) || b.time - a.time);
  });
  function clear() {
    const snapshot = data();
    s.confirm({ title: "清空所有记忆？",
      message: "这将删除全部 " + snapshot.entries.length + " 条个人记忆，无法撤销。原聊天仍会保留。", submit: "清空",
      confirm: () => action(s, "clearMemory", { generation: snapshot.generation }, load) });
  }
  function switchMode(mode: Memories["mode"]) {
    if (mode === data().mode) return;
    const change = () => action(s, "mode", { mode }, load);
    if (data().mode === "OFF") s.confirm({ title: "开启" + modes[mode] + "记忆？",
      message: "记忆加密保存在本机。选中的记忆会发送给 DeepSeek，主动查询会消耗用量。带入记忆时将停用内置联网搜索。删除本机记录无法撤回已发送的内容。临时对话不读写长期记忆。",
      submit: "开启", confirm: change });
    else change();
  }
  return <>
    <Panel>
      <Segment options={modes} selected={data().mode} change={switchMode} />
      <Hint text={data().mode === "OFF" ? "已关闭。原有记录保留在本机，聊天时不会读写。" : data().mode === "MANUAL" ?
        "可以跨对话回忆。只有你明确要求并确认，助手才会保存或修改记忆。" : "自动记住你明确说过的偏好和计划。修改或删除前会先请你确认。"} />
    </Panel>
    <Title text={"全部记忆 · " + data().entries.length}><Button label="添加记忆" small primary press={() => edit(s, undefined, load)} /></Title>
    <Panel gap={8}>
      <If when={data().entries.length || query()}><Field value={query} label="搜索记忆" hint="搜索内容、类别或状态" hideLabel /></If>
      <If when={hasDates()}><Segment options={{ edit: "最近更新", event: "事件日期" }} selected={order()} change={order.set} /></If>
      <Each of={items()} key={m => m.id}>{(m, i) => <View>
        <If when={i() > 0}><Line /></If>
        <Cell label={m().text} detail={info(m())} press={() => edit(s, m(), load)} />
      </View>}</Each>
      <If when={!items().length}><Empty text={query() ? "没有匹配的记忆" : "还没有记忆"} icon="history"
        detail={query() ? "" : "可以先添加一条称呼、偏好或想做的事。"} /></If>
    </Panel>
    <View style={row}>
      <Button label="导入记忆" grow press={() => action(s, "chooseMemories", {}, () => {})} />
      <If when={data().entries.length}>
        <Button label="导出记忆" grow press={() => s.confirm({ title: "导出个人记忆？",
          message: "将保存为明文文件，包含暂停和归档的记录。请妥善保管。不会导出原聊天、账单和密钥。",
          submit: "选择位置", confirm: () => action(s, "exportMemories", {}, () => {}) })} />
      </If>
    </View>
    <If when={data().entries.length}><Button label="清空记忆" danger press={clear} /></If>
  </>;
}
