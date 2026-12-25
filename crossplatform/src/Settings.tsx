import { appInfo, cleanup, Clipboard, effect, lifecycle, Picker, signal, Text, View } from "nsh";
import { dayText, clockText } from "./dates";
import { timestamp } from "./domain";
import { errorText, type LedgerState } from "./ledger";
import type { Preview, Theme } from "./model";
import { Button, Cell, Empty, Hint, Line, Meter, palette, Panel, row, Title } from "./ui";

type Props = { s: LedgerState };
const appearances = { system: "跟随系统", light: "浅色", dark: "深色" };
export function Settings(props: Props) {
  const s = props.s;
  return <>
    <Panel gap={0} style={{ paddingVertical: 6 }}>
      <Cell label="外观" icon="theme" value={appearances[s.theme() === "dynamic" ? "system" : s.theme() as keyof typeof appearances]}
        press={() => s.go({ page: "appearance" })} />
      <Line /><Cell label="分类管理" icon="category" press={() => s.go({ page: "categories" })} />
      <Line /><Cell label="支付来源" icon="payment" press={() => s.go({ page: "payments" })} />
      <Line /><Cell label="商户规则" icon="merchant" press={() => s.go({ page: "merchants" })} />
    </Panel>
    <Panel gap={0} style={{ paddingVertical: 6 }}>
      <If when={s.native}>
        <Cell label="自动记账" icon="automation" detail="微信、支付宝与识别记录" press={() => s.go({ page: "automation" })} />
        <Line />
        <Cell label="助手设置" icon="agent" press={() => s.go({ page: "agentSettings" })} />
        <Line />
      </If>
      <Cell label="备份与恢复" icon="backup" value={s.book().transactions.length + " 笔"} press={() => s.go({ page: "backup" })} />
      <Line /><Cell label="关于六分仪" icon="info" value={s.native?.version ?? appInfo().version ?? ""} press={() => s.go({ page: "about" })} />
    </Panel>
    <Hint text={s.native ? "账本保存在本机。长按桌面空白处，可添加六分仪小组件。" : "账本保存在本机，可通过备份在设备之间转移。"} />
  </>;
}
export function Appearance(props: Props) {
  const s = props.s;
  return <>
    <Title text="黑白主题" sub="导航与操作控件使用半透明玻璃，正文保持高对比度。" />
    <Panel gap={0}>
      <Each of={Object.keys(appearances) as (keyof typeof appearances)[]}>{key => (
        <Cell label={appearances[key()]} selected={(s.theme() === "dynamic" ? "system" : s.theme()) === key()}
          press={() => s.write({ op: "theme", theme: key() })} />
      )}</Each>
    </Panel>
  </>;
}
function previewMessage(preview: Preview) {
  return `${dayText(preview.exportedAt)} 的备份包含 ${preview.transactionCount} 笔流水、${preview.categoryCount} 个分类、${preview.paymentMethodCount} 个来源和 ${preview.recurringExpenseCount} 项周期支出。恢复将覆盖当前账本和预算。`;
}
export function confirmBackup(s: LedgerState, preview: Preview) {
  s.confirm({ title: "用备份替换当前账本？",
    message: previewMessage(preview) + (s.native ? "自动记账设置将重置，识别记录和诊断日志也会清除。" : ""),
    submit: "覆盖并恢复",
    cancel: () => { if (s.native) void s.native.system("dismissBackup"); else s.storage.discard?.(); },
    confirm: () => s.run(async () => {
      if (s.native) await s.native.system("restoreBackup");
      else await s.storage.restore!();
    }, () => {
      s.undo.set(null);
      if (!s.native) {
        s.selectMonth(Date.now()); s.page("home"); void s.refresh(); s.toast("已恢复账本");
      }
    }),
  });
}
export function Backup(props: Props) {
  const s = props.s;
  function exportBook() {
    void s.run(async () => {
      if (s.native) { await s.native.system("export"); return; }
      const text = await s.storage.export!();
      if (s.platform.saveFile) { if (await s.platform.saveFile(text)) s.toast("备份已保存"); }
      else {
        if (await Clipboard.writeText(text) === "failed") throw new Error("复制失败");
        s.toast("已复制备份，请粘贴保存到安全位置");
      }
    });
  }
  async function inspect() {
    let preview: Preview | undefined;
    await s.run(async () => {
      if (s.native) { await s.native.system("import"); return; }
      const files = await Picker.pickFiles({ maxSize: 25 * 1024 * 1024 });
      if (!files.length) return;
      const file = files[0].file;
      if (!file) throw new Error("备份文件过大");
      preview = await s.storage.inspect!(await file.text());
    }, () => { if (preview) confirmBackup(s, preview); });
  }
  return <>
    <Panel>
      <Title text="本机账本" sub={`${s.book().transactions.length} 笔流水  ·  ${s.book().recurringExpenses.length} 项周期支出`} />
      <Hint text="备份包含流水、分类、支付来源、预算、周期支出、商户规则与部分偏好。助手密钥、对话与自动记账授权不会导出。" />
      <Hint text="备份文件是明文，请妥善保管。" />
      <If when={s.platform.saveFile}><Hint text="桌面版备份可以保存到用户目录下的 Downloads 文件夹。" /></If>
      <If when={!s.native && !s.platform.saveFile}><Hint text="剪贴板中的内容可能被其他应用读取或同步。保存后请清空剪贴板。" /></If>
      <Button label={s.native || s.platform.saveFile ? "导出备份" : "复制备份到剪贴板"} primary icon="backup" press={exportBook} />
    </Panel>
    <Panel>
      <Title text="从文件恢复" />
      <Hint text="先核对日期与记录数量，确认后会覆盖本机账本。建议先导出当前账本。" />
      <If when={s.native}><Hint text="恢复还会重置自动记账设置，清除自动记账事件和诊断日志。" /></If>
      <Button label="选择备份文件" icon="file" press={inspect} />
    </Panel>
    <If when={s.native}>
      <Panel>
        <Title text="从 Sextant Next 迁入" />
        <Hint text="先在独立版的「备份与恢复」里复制备份。点下方按钮才会读取剪贴板，确认恢复后请清空剪贴板。" />
        <Button label="预览剪贴板备份" icon="backup" press={() => s.run(() => s.native!.system<void>("previewClipboardBackup"))} />
      </Panel>
    </If>
  </>;
}

interface AutoState {
  settings: Record<string, boolean>;
  authorized: boolean;
  connected: boolean;
  pageAuthorized: boolean;
  results: boolean;
  captured?: number;
  events: { id: string; status: string; time: number; label?: string; reason?: string; entryId?: string; source: string; channel: string }[];
  count: number;
  diagnostics: { at: number; channel: string; reason: string }[];
  diagnosticError?: string;
}
const status: Record<string,string> = { Posted: "已入账", Duplicate: "已去重", Captured: "已捕获", Failed: "未入账", Undone: "已撤销" };
const issues: Record<string, string> = {
  amount_missing: "通知里没有明确金额", amount_ambiguous: "检测到多个金额", direction_missing: "无法确定收支方向",
  payment_match_ambiguous: "有相近的同额交易，请核对后手动补记", automation_disabled: "对应来源已关闭",
};
export function Automation(props: Props) {
  const s = props.s;
  const data = signal<AutoState | null>(null);
  const n = s.native!;
  let revision = 0;
  async function load() {
    const id = ++revision;
    try {
      const result = await n.system<AutoState>("automation");
      if (id === revision) data.set(result);
    } catch (e) { s.error.set(errorText(e)); }
  }
  cleanup(n.on("automationChanged", () => { void load(); }));
  cleanup(n.on("changed", () => { void load(); }));
  cleanup(() => { revision++; });
  effect(() => { if (lifecycle() === "active") void load(); });
  const enabled = (key: string) => !!data()?.settings[key];
  const act = (op: string, payload?: object) => s.run(() => n.system(op, payload), load);
  function toggle(key: string) {
    const value = !enabled(key);
    const apply = () => act("setAutomation", { key, value });
    if (value && key === "diagnosticContentEnabled") {
      s.confirm({ title: "记录支付内容？", message: "诊断会将支付通知正文和页面文字加密保存在本机。导出日志可能包含私密信息。",
        submit: "开始记录", confirm: apply });
    } else void apply();
  }
  return <If when={data()} else={<Hint text="读取识别状态…" />}>
    <Panel gap={2} style={{ paddingVertical: 8 }}>
      <Cell label="自动记账" icon="automation" toggle={enabled("enabled")} press={() => toggle("enabled")}
        detail={enabled("enabled") ? (data()?.connected || (data()?.pageAuthorized && enabled("paymentPageEnabled"))) &&
          (enabled("wechatEnabled") || enabled("alipayEnabled")) ? "运行中" : "请检查支付应用和系统授权" : "已关闭"} />
      <Line />
      <Cell label="微信" toggle={enabled("wechatEnabled")} press={() => toggle("wechatEnabled")} />
      <Cell label="支付宝" toggle={enabled("alipayEnabled")} press={() => toggle("alipayEnabled")} />
      <Cell label="支付页面识别" toggle={enabled("paymentPageEnabled")} press={() => toggle("paymentPageEnabled")} />
      <Cell label="入账结果通知" toggle={enabled("resultNotificationsEnabled")} press={() => toggle("resultNotificationsEnabled")} />
    </Panel>
    <Title text="系统授权" />
    <Panel gap={2}>
      <Cell label="支付通知" value={data()?.connected ? "监听中" : data()?.authorized ? "未连接" : "未授权"}
        detail="读取支付应用的收付款通知" press={() => act("listener")} />
      <Cell label="支付页面" value={data()?.pageAuthorized ? "已授权" : "未授权"} detail="通过无障碍服务读取支付信息"
        press={() => act("accessibility")} />
      <Cell label="显示通知" value={data()?.results ? "已授权" : "未授权"} press={() => act("notifications")} />
      <Button label="重新连接监听" small press={() => act("rebind")} />
      <If when={data()?.captured}><Hint text={"最近捕获 " + timestamp(data()!.captured!)} /></If>
    </Panel>
    <Title text="最近识别" />
    <Panel gap={0}>
      <If when={!data()?.events.length}><Empty text="还没有识别记录" icon="automation" /></If>
      <Each of={data()?.events ?? []} key={e => e.id}>{entry => (
        <Cell label={entry().label || (entry().source + " · " + entry().channel)}
          detail={[timestamp(entry().time), issues[entry().reason ?? ""]].filter(Boolean).join(" · ")}
          value={status[entry().status]} press={!entry().entryId ? undefined : () => {
            const e = s.book().transactions.find(item => item.id === entry().entryId);
            if (e) s.go({ page: "entry", entry: e }); else s.toast("找不到对应流水");
          }}>
          <If when={entry().status === "Failed"}>
            <Button label="重试" small disabled={s.busy()} press={() => act("retryEvent", { id: entry().id })} />
          </If>
        </Cell>
      )}</Each>
    </Panel>
    <Title text="诊断日志" sub={`本机保存 ${data()?.count ?? 0} 条`} />
    <Panel gap={4}>
      <Cell label="记录诊断日志" toggle={enabled("diagnosticsEnabled")} press={() => toggle("diagnosticsEnabled")} />
      <If when={enabled("diagnosticsEnabled")}>
        <Cell label="记录支付内容" toggle={enabled("diagnosticContentEnabled")} press={() => toggle("diagnosticContentEnabled")} />
      </If>
      <If when={data()?.diagnosticError}><Hint danger text={data()!.diagnosticError!} /></If>
      <Each of={data()?.diagnostics ?? []}>{d => <Hint text={`${clockText(d().at)}  ${d().channel} · ${d().reason}`} />}</Each>
      <View style={row}>
        <Button label="导出日志" grow press={() => act("exportLog")} />
        <Button label="清空日志" danger press={() => s.confirm({ title: "清空诊断日志？", message: "流水不会删除。", submit: "清空",
          confirm: () => act("clearLog") })} />
      </View>
    </Panel>
  </If>;
}

export interface Update {
  version?: string; notes?: string; message?: string; progress: number; checking: boolean;
  downloading: boolean; ready: boolean; supported: boolean; show: boolean;
}
export function About(props: Props) {
  const s = props.s;
  const update = signal<Update | null>(null);
  const n = s.native;
  if (n) cleanup(n.on<Update>("update", update.set));
  if (n) void n.system<Update>("version").then(update.set).catch(() => {});
  return <>
    <Panel>
      <Title text="六分仪" sub={"Sextant  " + (s.native?.version ?? appInfo().version ?? "")} />
      <Hint text="记录日常收支，管理预算、订阅和周期计划。" />
      <If when={update()?.supported}>
        <If when={update()?.version}><Title text={"新版本 " + update()?.version} />
          <Text style={{ color: palette().ink, fontSize: 15, lineHeight: 23 }}>{update()?.notes}</Text>
          <If when={update()?.downloading}><Meter ratio={update()?.progress ?? 0} /></If>
          <Button label={update()?.ready ? "安装更新" : update()?.downloading ? "下载中…" : "下载更新"} primary
            disabled={update()?.downloading} press={() => s.run(() => n!.system(update()?.ready ? "install" : "download"))} />
        </If>
        <If when={update()?.message}><Hint text={update()?.message ?? ""} /></If>
        <Button label={update()?.checking ? "正在检查…" : "检查更新"} disabled={update()?.checking}
          press={() => s.run(() => n!.system("check"))} />
      </If>
      <If when={n}><Button label="查看项目" press={() => s.run(() => n!.system("project"))} /></If>
    </Panel>
  </>;
}
