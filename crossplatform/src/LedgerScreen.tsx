import { cleanup, computed, effect, Keyboard, keyboardFrame, reduceMotion, signal, Text, View, type JSX } from "nsh";
import { Dialog, NavPage, NavStack } from "nsh/base";
import { createLedger, type LedgerState, type Route } from "./ledger";
import { Dock, tabs } from "./Dock";
import type { Platform, Preview } from "./model";
import { Analytics } from "./Analytics";
import { CalendarPage, EntryEditor, FilterEditor } from "./EntryEditor";
import { EntrySheet } from "./EntrySheet";
import { EntryList, Home } from "./Home";
import { BudgetEditor, PlanEditor, Plans } from "./Plans";
import { Categories, CategoryEditor, PaymentEditor, Payments, MerchantEditor, Merchants } from "./Management";
import { About, Appearance, Automation, Backup, Settings, confirmBackup, type Update } from "./Settings";
import { AgentPage } from "./Agent";
import { Icon } from "./icons";
import { between, Button, center, Circle, glass, GlassButtonGroup, headerHeight, Hint, isDark, OptionList,
  PageBody, palette, row, Segment, sideNavigation, Title } from "./ui";
import { money } from "./domain";
import { sum } from "./insights";

const titles: Record<Route["page"], string> = {
  main: "六分仪", entry: "记一笔", entryCategory: "选择分类", calendar: "收支日历", date: "选择日期", choice: "选择", filter: "筛选流水",
  budget: "月度预算", plan: "周期支出", category: "编辑分类", categories: "分类管理", payment: "编辑来源",
  payments: "支付来源", merchants: "商户规则", merchant: "商户分类", detail: "流水明细", automation: "自动记账",
  backup: "备份与恢复", appearance: "外观", agent: "六分仪助手", history: "历史对话", memory: "长期记忆",
  skills: "技能", servers: "MCP 服务", agentSettings: "助手设置", agentModel: "模型配置", about: "关于六分仪", form: "编辑",
};
function label(s: LedgerState, r: Route) {
  if (r.page === "main") return s.tab() === "home" ? "六分仪" : tabs[s.tab()];
  if (r.page === "entry" && r.entry) return "编辑流水";
  if (r.page === "category" && !r.item) return "新增分类";
  if (r.page === "payment" && !r.item) return "新增来源";
  if (r.page === "choice" || r.page === "detail" || r.page === "form") return r.title;
  return titles[r.page];
}

function Header(props: { s: LedgerState; r: Route }) {
  const s = props.s, r = props.r;
  const overChat = () => r.page === "agent" && s.native && !s.error();
  return <View style={{ ...between, minHeight: headerHeight, paddingHorizontal: 18, paddingVertical: 6,
    zIndex: overChat() ? 1 : 0,
    alignSelf: "center", width: "100%", maxWidth: 660 }}>
    <If when={overChat()}>
      <View style={{ position: "absolute", left: 0, right: 0, top: 0, bottom: -8, pointerEvents: "none",
        backdropFilter: "blur(15px)", maskImage: "linear-gradient(180deg, #000 69%, #0000 100%)",
        backgroundImage: isDark() ? "linear-gradient(180deg, #1D1E20 0%, #1D1E20BC 48%, #1D1E2090 80%)" :
          "linear-gradient(180deg, #F5F6F8 0%, #F5F6F8B5 48%, #F5F6F890 80%)" }} />
    </If>
    <If when={r.page !== "main"}><Circle label="返回" icon="back" press={() => { Keyboard.dismiss(); s.requestBack(r); }} /></If>
    <If when={r.page === "main" && s.tab() === "home"}><Icon name="brand" color={palette().ink} size={30} weight={1.55} /></If>
    <Text role="header" style={{ flex: 1, color: palette().ink, fontWeight: "700", fontSize: r.page === "main" ? 26 : 20,
      numberOfLines: 1 }}>{label(s, r)}</Text>
    <If when={r.page === "main" && s.tab() === "home"}>
      <GlassButtonGroup id="header-actions" buttons={[
        { label: "收支日历", icon: "calendar", press: () => s.go({ page: "calendar" }) },
        { label: "六分仪助手", icon: "agent", press: () => s.go({ page: "agent" }) },
      ]} />
    </If>
    <If when={r.page === "agent" && s.native}>
      <GlassButtonGroup id="header-actions" buttons={[
        { label: "历史对话", icon: "history", press: () => s.go({ page: "history" }) },
        { label: "助手设置", icon: "settings", press: () => s.go({ page: "agentSettings" }) },
      ]} />
    </If>
  </View>;
}

function Detail(props: { s: LedgerState; r: Extract<Route,{page:"detail"}> }) {
  const s = props.s, r = props.r;
  const ids = new Set(r.ids);
  const order = signal<"time" | "amount">("amount");
  const entries = computed(() => {
    const items = s.book().transactions.filter(e => ids.has(e.id));
    return order() === "time" ? items : items.sort((a,b) => b.amountCents - a.amountCents);
  });
  const stats = computed(() => sum(entries(), s.cat()));
  return <>
    <Title text={entries().length + " 笔"} sub={`收入 ${money(stats().income)} · 支出 ${money(stats().expense)}`}>
      <Segment options={{ amount: "金额", time: "时间" }} selected={order()} change={order.set} compact />
    </Title>
    <EntryList s={s} entries={entries()} flat={order() === "amount"} />
  </>;
}

function Content(props: { s: LedgerState; r: Route }): JSX.Element {
  const s = props.s, r = props.r;
  switch (r.page) {
    case "main": return <>
      <If when={s.tab() === "home"}><PageBody tab refresh={s.refresh} refreshing={s.busy() && s.top().page === "main"}><Home s={s} /></PageBody></If>
      <If when={s.tab() === "analytics"}><PageBody tab><Analytics s={s} /></PageBody></If>
      <If when={s.tab() === "plans"}><PageBody tab><Plans s={s} /></PageBody></If>
      <If when={s.tab() === "settings"}><PageBody tab><Settings s={s} /></PageBody></If>
      <Dock s={s} />
    </>;
    case "form": return r.render();
    case "entry": return <EntryEditor s={s} route={r} />;
    case "choice": return <OptionList options={r.options} selected={r.selected}
      choose={value => { Keyboard.dismiss(); r.choose(value); s.back(); }} />;
    case "calendar": return <CalendarPage s={s} />;
    case "date": return <CalendarPage s={s} initial={r.initial} choose={value => { r.choose(value); s.back(); }} />;
    case "filter": return <FilterEditor s={s} />;
    case "budget": return <BudgetEditor s={s} category={r.category} />;
    case "plan": return <PlanEditor s={s} plan={r.plan} />;
    case "detail": return <Detail s={s} r={r} />;
    case "categories": return <Categories s={s} />;
    case "category": return <CategoryEditor s={s} item={r.item} parent={r.parent} income={r.income} />;
    case "payments": return <Payments s={s} />;
    case "payment": return <PaymentEditor s={s} item={r.item} />;
    case "merchant": return <MerchantEditor s={s} rule={r.rule} />;
    case "merchants": return <Merchants s={s} />;
    case "automation": return <Automation s={s} />;
    case "appearance": return <Appearance s={s} />;
    case "backup": return <Backup s={s} />;
    case "about": return <About s={s} />;
    default: return <AgentPage s={s} page={r.page} />;
  }
}

function Shell(props: { s: LedgerState; r: Route }) {
  const s = props.s, r = props.r;
  return <View style={{ flex: 1, backgroundColor: palette().page,
    backgroundImage: isDark() ? "linear-gradient(160deg, #202124 0%, #08090A 48%, #101113 100%)" :
      "linear-gradient(157deg, #FAFBFC 0%, #E7E9ED 48%, #F6F7F8 100%)",
    paddingTop: "env(safe-area-inset-top)", paddingLeft: "env(safe-area-inset-left)",
    paddingRight: "env(safe-area-inset-right)", paddingBottom: "env(safe-area-inset-bottom)" }}>
    <View style={{ flex: 1, paddingLeft: r.page === "main" && sideNavigation() ? 88 : 0,
      paddingBottom: r.page === "main" ? 0 : Math.max(0, keyboardFrame().height) }}>
      <Header s={s} r={r} />
      <If when={s.error() && !s.sheet()}>
        <View role="alert" style={{ ...between, paddingHorizontal: 22, paddingVertical: 6 }}>
          <View style={{ flex: 1 }}><Hint text={s.error()} danger /></View>
          <Button label="重试" small press={s.refresh} />
        </View>
      </If>
      <If when={s.ready()} else={<View style={{ ...center, flex: 1 }}><Hint text={s.busy() ? "正在打开账本…" : "账本未打开"} /></View>}>
        <If when={r.page === "main" || r.page === "agent"} else={<PageBody><Content s={s} r={r} /></PageBody>}>
          <Content s={s} r={r} />
        </If>
      </If>
      <If when={s.notice()}><View style={{ position: "absolute", bottom: r.page === "main" && !sideNavigation() ? 98 : 26,
        alignSelf: "center", borderRadius: 30, paddingHorizontal: 20, paddingVertical: 12,
        maxWidth: "90%", backgroundColor: palette().ink, pointerEvents: "none" }}>
        <Text role="status" style={{ color: palette().inverse, fontSize: 14 }}>{s.notice()}</Text>
      </View></If>
    </View>
  </View>;
}

export function LedgerScreen(p: { platform: Platform }) {
  const s = createLedger(p.platform);
  const backup = signal<Preview | null>(null), release = signal<Update | null>(null);
  if (s.native) {
    cleanup(s.native.on<Preview>("backupPreview", backup.set));
    cleanup(s.native.on<Update>("update", release.set));
  }
  let shown = "";
  effect(() => {
    if (!s.ready() || s.prompt() || s.busy()) return;
    const preview = backup(), update = release();
    if (!preview && (!update?.show || !update.version || shown === update.version || s.top().page === "about")) return;
    let current = true;
    void Promise.resolve().then(() => { if (current) showPrompt(preview, update); });
    return () => { current = false; };
  });
  function showPrompt(preview: Preview | null, update: Update | null) {
    if (preview) {
      backup.set(null);
      confirmBackup(s, preview);
    } else if (update?.show && update.version && shown !== update.version && s.top().page !== "about") {
      shown = update.version;
      const dismiss = () => { void s.native!.system("dismissUpdate"); };
      s.confirm({ title: "六分仪 " + shown + " 已发布", message: update.notes?.slice(0, 150) || "查看更新说明和下载进度。",
        submit: "查看更新", cancel: dismiss, confirm: () => { dismiss(); s.go({ page: "about" }); } });
    }
  }
  return <View style={{ flex: 1, backgroundColor: palette().page }}>
    <NavStack state={s.nav} style={{ flex: 1 }} onChange={() => { if (s.error()) s.error.set(""); }}>{route => (
      <NavPage headerVisible={false} popOnBack={!s.busy() && !s.dirty(route)} popOnSwipe={!s.busy() && !s.dirty(route)}
        onBackPress={() => { if (s.dirty(route)) s.requestBack(route); }}
        statusBar={{ foreground: isDark() ? "light" : "dark" }} animation={reduceMotion() ? "none" : "slide"}>
        <Shell s={s} r={route} />
      </NavPage>
    )}</NavStack>
    <EntrySheet s={s} />
    <If when={s.prompt()}>
      <Dialog accessibilityLabel={s.prompt()?.title} accessibilityDescription={s.prompt()?.message}
        statusBar={{ foreground: isDark() ? "light" : "dark" }}
        role="alertdialog" animation={reduceMotion() ? "none" : "fade"}
        backdropStyle={{ backgroundColor: "#00000066" }} onOpenChange={e => { if (!e.open) s.cancelPrompt(); }}
        style={{ ...glass(), width: "86%", maxWidth: 380, alignSelf: "center", marginVertical: "auto", borderRadius: 30,
          backgroundColor: palette().panel, padding: 23, gap: 16 }}>
        <Title text={s.prompt()?.title ?? ""} />
        <Text style={{ color: palette().muted, fontSize: 15, lineHeight: 23 }}>{s.prompt()?.message}</Text>
        <View style={row}>
          <Button label="取消" press={s.cancelPrompt} grow />
          <Button label={s.prompt()?.submit ?? "确定"} press={s.acceptPrompt} primary grow />
        </View>
      </Dialog>
    </If>
  </View>;
}
