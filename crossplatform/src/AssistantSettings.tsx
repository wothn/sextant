import { cleanup, computed, effect, Keyboard, signal, View } from "nsh";
import { choose } from "./EntryEditor";
import { timestamp } from "./domain";
import { errorText, type LedgerState } from "./ledger";
import { Button, Cell, Empty, Field, Footer, Hint, Line, Panel, row, Segment, Title } from "./ui";

type Props = { s: LedgerState };
export interface Skill { id?: string; name: string; description: string; instructions: string; enabled?: boolean; url?: string }
interface Server { id: string; name: string; endpoint: string; configured: boolean; enabled: boolean }
export interface Config {
  configured: boolean; model: string; models: string[]; reasoning: keyof typeof thinking;
  webMode: "BUILT_IN" | "STANDALONE"; script: boolean; servers: Server[]; skills: Skill[];
}
interface Memory { id: string; text: string; version: number; time: number; automatic: boolean; kind: string; paused: boolean; source?: string }
interface Memories { mode: "OFF" | "MANUAL" | "SMART"; entries: Memory[] }
const thinking = { DEFAULT: "默认", DISABLED: "关闭", LOW: "低", HIGH: "高", MAX: "最高" };
const modes = { OFF: "关闭", MANUAL: "手动", SMART: "智能" };
const web = { BUILT_IN: "内置搜索", STANDALONE: "独立工具" };

function update(s: LedgerState, op: string, payload: object, after = s.back) {
  Keyboard.dismiss();
  void s.run(() => s.native!.agent(op, payload), after);
}
export function configState(s: LedgerState) {
  const config = signal<Config | null>(null);
  let alive = true;
  const load = () => { void s.native!.agent<Config>("preferences").then(data => {
    if (alive) config.set(data);
  }).catch(e => { if (alive) s.error.set(errorText(e)); }); };
  const off = s.native!.on("preferencesChanged", load);
  cleanup(() => { alive = false; off(); });
  load();
  return config;
}

function ModelSettings(props: Props & { initial: Config }) {
  const s = props.s, initial = props.initial;
  const key = signal(""), remove = signal(false), model = signal(initial.model), catalog = signal(initial.models);
  const reasoning = signal<string>(initial.reasoning);
  const webMode = signal(initial.webMode);
  s.watchDraft(() => [key(), remove(), model(), reasoning(), webMode()]);
  const save = () => update(s, "save", { key: key(), removeKey: remove(), model: model(),
    reasoning: reasoning(), webMode: webMode() });
  function refresh() {
    void s.run(async () => {
      catalog.set(await s.native!.agent<string[]>("catalog", { key: key() }));
      s.toast("已更新模型列表");
    });
  }
  return <>
    <Title text="DeepSeek" sub="密钥加密保存在本机，不会写进账本备份。发送消息时将使用你的 API 额度。" />
    <Panel>
      <Field value={key} label="API Key" masked limit={1024} hint={initial.configured ? "已配置，留空沿用" : "粘贴密钥"} />
      <If when={initial.configured}><Cell label="移除现有密钥" toggle={remove()} press={() => remove.update(v => !v)} /></If>
      <Field value={model} label="模型" limit={100} />
      <View style={row}>
        <Button label="选择模型" small grow press={() => choose(s, "模型", model, catalog().map(id => ({ id, label: id })))} />
        <Button label="获取模型列表" small grow press={refresh} />
      </View>
      <Cell label="思考强度" value={thinking[reasoning() as keyof typeof thinking]}
        press={() => choose(s, "思考强度", reasoning, Object.entries(thinking).map(([id, label]) => ({ id, label })))} />
      <Hint text="联网搜索方式" />
      <Segment options={web} selected={webMode()} change={webMode.set} />
    </Panel>
    <Footer s={s} save={save} />
  </>;
}
export function openSkill(s: LedgerState, skill?: Skill, run?: string) {
  s.go({ page: "form", title: skill?.id ? "编辑技能" : "新增技能", render: () => {
    const name = signal(skill?.name ?? ""), description = signal(skill?.description ?? "");
    const instructions = signal(skill?.instructions ?? ""), enabled = signal(skill?.enabled ?? false);
    s.watchDraft(() => [name(), description(), instructions(), enabled()]);
    function save() {
      update(s, "skill", { id: skill?.id, name: name(), description: description(), instructions: instructions(),
        enabled: enabled(), url: skill?.url }, () => {
        if (run) void s.native!.agent("dismissSkill", { id: run });
        s.back();
      });
    }
    return <>
      <Panel>
        <If when={skill?.url}><Hint text={"来源 · " + skill?.url} /></If>
        <Field value={name} label="技能名称" limit={64} />
        <Field value={description} label="用途" limit={240} />
        <Field value={instructions} label="技能正文" limit={24000} multiline />
        <Cell label="启用" detail="启用后，助手可在所有对话中按需读取这项技能。" toggle={enabled()} press={() => enabled.update(v => !v)} />
      </Panel>
      <Footer s={s} save={save} />
      <If when={skill?.id}><Button label="删除技能" danger press={() => s.confirm({ title: "移除这项技能？", message: name(),
        submit: "删除", confirm: () => update(s, "removeSkill", { id: skill?.id }) })} /></If>
    </>;
  } });
}
export function importSkill(s: LedgerState, url: string) {
  let draft: Skill;
  void s.run(async () => { draft = await s.native!.agent<Skill>("loadSkill", { url }); }, () => openSkill(s, draft));
}
function Skills(props: Props & { list: () => Skill[] }) {
  const s = props.s, list = props.list;
  const search = signal(""), results = signal<{ name: string; url: string }[]>([]);
  function find() {
    const query = search().trim();
    if (query.startsWith("https://")) { importSkill(s, query); return; }
    void s.run(async () => {
      const suggestions = await s.native!.agent<{ name: string; url: string }[]>("findSkills", { query });
      results.set(suggestions);
      if (!suggestions.length) s.toast("未找到匹配技能");
    });
  }
  return <>
    <Title text="我的技能"><Button label="新增技能" icon="plus" small primary press={() => openSkill(s)} /></Title>
    <Panel gap={0}>
      <Each of={list()} key={item => item.id!}>{item => (
        <Cell label={item().name} detail={item().description} value={item().enabled ? "已启用" : "已停用"} press={() => openSkill(s, item())} />
      )}</Each>
      <If when={!list().length}><Empty text="还没有技能" detail="把常用的要求保存在这里，启用后对所有对话生效。" icon="agent" /></If>
    </Panel>
    <Panel>
      <Field label="查找技能" value={search} hint="名称或技能链接" limit={1024} />
      <Button label="查找或预览" press={find} disabled={!search().trim()} />
      <Each of={results()}>{item => (
        <Cell label={item().name} detail={item().url} press={() => importSkill(s, item().url)} />
      )}</Each>
      <Hint text="只添加你信任的技能。请在保存前检查完整正文。" />
    </Panel>
  </>;
}
function editServer(s: LedgerState, item?: Server) {
  s.go({ page: "form", title: item ? "编辑服务" : "添加服务", render: () => {
    const name = signal(item?.name ?? ""), endpoint = signal(item?.endpoint ?? "");
    const token = signal(""), remove = signal(false), enabled = signal(item?.enabled ?? false);
    s.watchDraft(() => [name(), endpoint(), token(), remove(), enabled()]);
    const connection = () => ({ id: item?.id, endpoint: endpoint(), token: token(), removeToken: remove() });
    const save = () => update(s, "server", { ...connection(), name: name(), enabled: enabled() });
    const testing = signal(false), result = signal(""), failed = signal(false);
    let revision = 0;
    effect(() => { connection(); revision++; result.set(""); });
    cleanup(() => { revision++; });
    async function testConnection() {
      if (testing()) return;
      Keyboard.dismiss();
      const current = revision;
      testing.set(true);
      result.set("");
      try {
        const count = await s.native!.agent<number>("testServer", connection());
        if (current !== revision) return;
        failed.set(false);
        result.set(count ? `连接成功，发现 ${count} 个工具` : "连接成功，服务未提供工具");
      } catch (e) {
        if (current !== revision) return;
        failed.set(true);
        result.set(errorText(e));
      } finally { testing.set(false); }
    }
    return <>
      <Panel>
        <Field value={name} label="服务名称" limit={64} />
        <Field value={endpoint} label="HTTPS 地址" hint="https://" limit={1024} />
        <Field value={token} label="访问令牌" masked limit={4096} hint={item?.configured ? "留空沿用，变更地址时自动移除" : "选填"} />
        <If when={item?.configured}><Cell label="移除访问令牌" toggle={remove()} press={() => remove.update(v => !v)} /></If>
        <Button label={testing() ? "正在连接…" : "测试连接"} disabled={testing() || !endpoint().trim()} press={testConnection} />
        <Hint text={result() || "仅向上方地址请求工具列表，不调用工具，也不发送账本内容。"} danger={!!result() && failed()} />
        <Cell label="启用连接" toggle={enabled()} press={() => enabled.update(v => !v)} />
      </Panel>
      <Footer s={s} save={save} />
      <If when={item}><Button label="删除连接" danger press={() => s.confirm({ title: "移除连接？", message: name(),
        submit: "删除", confirm: () => update(s, "removeServer", { id: item?.id }) })} /></If>
    </>;
  } });
}
function MemoryPage(props: Props) {
  const s = props.s;
  const data = signal<Memories>({ mode: "OFF", entries: [] }), query = signal("");
  const items = computed(() => data().entries.filter(m => m.text.includes(query().trim())));
  const load = () => { void s.native!.agent<Memories>("memory").then(data.set).catch(e => s.error.set(errorText(e))); };
  load();
  function edit(item?: Memory) {
    function act(op: string, text?: string) {
      update(s, op, { id: item?.id, version: item?.version, text }, () => { s.back(); load(); });
    }
    s.go({ page: "form", title: item ? "编辑记忆" : "添加记忆", render: () => {
      const value = signal(item?.text ?? "");
      s.watchDraft(() => value());
      return <>
        <Panel>
          <Field label="内容" value={value} limit={160} multiline />
          <If when={item?.source}><Hint text={"来源 · " + item?.source} /></If>
        </Panel>
        <Footer s={s} save={() => act("editMemory", value())} />
        <If when={item}>
          <Button label={item?.paused ? "恢复使用" : "暂停使用"} press={() => act("pauseMemory")} />
          <Button label="删除记忆" danger press={() => s.confirm({ title: "删除这条记忆？",
            message: item!.text, submit: "删除", confirm: () => act("removeMemory") })} />
        </If>
      </>;
    } });
  }
  return <>
    <Panel>
      <Segment options={modes} selected={data().mode} change={mode => update(s, "mode", { mode }, load)} />
      <Hint text={data().mode === "OFF" ? "已停用记忆，保留以前的内容。" : data().mode === "MANUAL" ?
        "助手会使用已有记忆，新增时需要你的确认。" : "可自动记住对话中明确表达的偏好。临时对话不会使用或新增记忆。"} />
    </Panel>
    <Title text={"全部记忆 · " + data().entries.length}><Button label="添加记忆" small primary press={() => edit()} /></Title>
    <Panel gap={8}>
      <If when={data().entries.length > 5}><Field value={query} label="搜索记忆" hideLabel /></If>
      <Each of={items()} key={m => m.id}>{m => (
        <Cell label={m().text} detail={timestamp(m().time) + (m().automatic ? " · 自动" : " · 手动") + (m().paused ? " · 已暂停" : "")}
          press={() => edit(m())} />
      )}</Each>
      <If when={!items().length}><Empty text={query() ? "没有匹配的记忆" : "还没有记忆"} icon="history" /></If>
    </Panel>
    <If when={data().entries.length}><Button label="清空记忆" danger press={() => s.confirm({ title: "清空所有记忆？",
      message: "这将删除全部个人记忆，无法撤销。对话记录会保留。", submit: "清空", confirm: () => update(s, "clearMemory", {}, load) })} /></If>
  </>;
}
export function AssistantSettings(props: Props & { page: string }) {
  const s = props.s, page = props.page;
  if (page === "memory") return <MemoryPage s={s} />;
  const config = configState(s);
  if (page === "agentModel") return <If when={config()}><ModelSettings s={s} initial={config()!} /></If>;
  if (page === "skills") return <Skills s={s} list={() => config()?.skills ?? []} />;
  if (page === "servers") return <>
    <Title text="远程工具"><Button small primary label="添加服务" press={() => editServer(s)} /></Title>
    <Panel>
      <Each of={config()?.servers ?? []} key={item => item.id}>{item => (
        <Cell label={item().name} detail={item().endpoint} value={item().enabled ? "已启用" : "已停用"} press={() => editServer(s, item())} />
      )}</Each>
      <If when={!config()?.servers.length}><Empty text="暂无连接" icon="automation" /></If>
      <Hint text="只连接你信任的服务。启用后，助手可在所有对话中按需读取工具列表。每次调用远程工具前都需要你确认。" />
    </Panel>
  </>;
  function status(items: { enabled?: boolean }[]) {
    return items.length ? `已启用 ${items.filter(i => i.enabled).length} / ${items.length}` : "未添加";
  }
  function toggleScript() {
    void s.run(async () => {
      config.set(await s.native!.agent<Config>("script", { enabled: !config()?.script }));
    });
  }
  return <If when={config()}>
    <Panel gap={0}>
      <Cell label="模型配置" icon="chat" value={config()?.configured ? "已配置" : "未配置"}
        detail={config()?.configured ? config()?.model : "DeepSeek · API 密钥"} press={() => s.go({ page: "agentModel" })} />
      <Line /><Cell label="长期记忆" icon="history" detail="记忆模式与已保存的内容" press={() => s.go({ page: "memory" })} />
    </Panel>
    <Title text="技能与工具" />
    <Panel gap={0}>
      <Cell label="技能" icon="agent" value={status(config()!.skills)} press={() => s.go({ page: "skills" })} />
      <Line /><Cell label="MCP 服务" icon="automation" value={status(config()!.servers)} press={() => s.go({ page: "servers" })} />
      <Line /><Cell label="设备端脚本" icon="file" detail="允许在本机分析账单文件" toggle={config()?.script} press={toggleScript} />
    </Panel>
  </If>;
}
