import { computed, signal, View } from "nsh";
import { Button, Cell, Empty, Field, Footer, Hint, Line, Panel, row, Segment, Title } from "./ui";
import { choose, chooseCategory } from "./EntryEditor";
import { paymentSymbol, symbol } from "./icons";
import type { LedgerState } from "./ledger";
import type { Category, Item, Rule } from "./model";

type Props = { s: LedgerState };

export function Categories(props: Props) {
  const s = props.s;
  const mode = signal<"expense" | "income" | "inactive">("expense");
  const query = signal("");
  const items = computed(() => s.book().categories.filter(c => (mode() === "inactive" ? !c.isActive : c.isActive && c.type === mode()) &&
    (!c.parentCategoryId || !!query() || mode() === "inactive") && s.cat().category(c.id).includes(query().trim())));
  return <>
    <Segment options={{ expense: "支出", income: "收入", inactive: "已停用" }} selected={mode()} change={mode.set} />
    <View style={row}>
      <View style={{ flex: 1 }}><Field label="查找分类" hideLabel value={query} /></View>
      <Button label="新增分类" primary icon="plus" press={() => s.go({ page: "category", income: mode() === "income" })} />
    </View>
    <If when={!items().length}><Empty text="没有符合条件的分类" icon="category" /></If>
    <Panel gap={0} style={{ paddingVertical: 6 }}>
      <Each of={items()} key={item => item.id}>{(item, i) => (
        <View>
          <If when={i() > 0}><Line /></If>
          <Cell label={s.cat().category(item().id)} icon={symbol(item().name, "category")} detail={item().type === "expense" &&
            !item().includeInSpending ? "不计入支出" : undefined}
            value={!item().isActive ? "恢复" : item().parentCategoryId ? "" :
              s.book().categories.filter(c => c.isActive && c.parentCategoryId === item().id).length + " 项"}
            press={() => item().isActive ? s.go({ page: "category", item: item() }) :
              s.write({ op: "active", collection: "category", id: item().id, active: true }, () => s.toast("分类已恢复"))} />
        </View>
      )}</Each>
    </Panel>
  </>;
}

export function CategoryEditor(props: Props & { item?: Category; parent?: Category; income?: boolean }) {
  const s = props.s, item = props.item, parent = props.parent, income = props.income;
  const name = signal(item?.name ?? ""), type = signal(item?.type ?? parent?.type ?? (income ? "income" : "expense"));
  const count = signal(item?.includeInSpending ?? parent?.includeInSpending ?? true);
  const root = signal(item?.parentCategoryId ?? parent?.id ?? "");
  s.watchDraft(() => [name(), type(), count(), root()]);
  const children = computed(() => item ? s.book().categories.filter(c => c.parentCategoryId === item.id) : []);
  const message = signal("");
  function save() {
    if (!name().trim()) return message.set("请填写分类名称");
    if (s.book().categories.some(c => c.name === name().trim() && c.id !== item?.id && c.type === type() &&
      c.parentCategoryId === (root() || null))) return message.set("同一级已有这个分类");
    void s.write({ op: "category", create: !item, item: { id: item?.id ?? crypto.randomUUID(), name: name().trim(),
      type: type(), parentCategoryId: root() || null, includeInSpending: type() !== "expense" || count(),
      createdAt: item?.createdAt ?? Date.now(), color: item?.color ?? parent?.color ?? -12237499,
      isActive: true, isBuiltIn: !!item?.isBuiltIn } }, s.back);
  }
  return <>
    <Panel>
      <If when={!item && !parent}>
        <Segment options={{ expense: "支出", income: "收入" }} selected={type()} change={v => { type.set(v); root.set(""); }} />
      </If>
      <Field label="分类名称" id="category-name" value={name} limit={40} />
      <If when={!children().length}>
        <Cell label="上级分类" value={s.cat().category(root(), "无")}
          press={() => choose(s, "上级分类", root, [{ id: "", label: "无" },
            ...s.book().categories.filter(c => c.isActive && c.type === type() && !c.parentCategoryId && c.id !== item?.id)
              .map(c => ({ id: c.id, label: c.name }))])} />
      </If>
      <If when={type() === "expense"}>
        <Cell label="计入支出" detail="关闭后，流水仍会保留。" toggle={count()} press={() => count.set(!count())} />
      </If>
      <If when={message()}><Hint text={message()} danger /></If>
    </Panel>
    <Footer s={s} save={save} />
    <If when={item && !root()}>
      <Title text="子分类">
        <Button label="添加子分类" small icon="plus" press={() => s.go({ page: "category", parent: item })} />
      </Title>
      <If when={children().length}>
        <Panel gap={0} style={{ paddingVertical: 6 }}>
          <Each of={children()} key={c => c.id}>{c => (
            <Cell label={c().name} value={c().isActive ? "" : "恢复"}
              press={() => c().isActive ? s.go({ page: "category", item: c() }) :
                s.write({ op: "active", collection: "category", id: c().id, active: true })} />
          )}</Each>
        </Panel>
      </If>
    </If>
    <If when={item}><Button label="停用分类" danger press={() => s.confirm({ title: "停用分类？",
      message: "这个分类和它的子分类将从记账列表隐藏，可在已停用列表恢复。", submit: "停用",
      confirm: () => s.write({ op: "active", collection: "category", id: item!.id, active: false }, s.back) })} /></If>
  </>;
}
export function Payments(props: Props) {
  const s = props.s;
  const methods = computed(() => s.book().paymentMethods.map(p => ({
    ...p, count: s.book().transactions.filter(e => e.paymentMethodId === p.id).length })));
  return <>
    <Panel gap={0} style={{ paddingVertical: 6 }}>
      <Each of={methods()} key={p => p.id}>{(m, i) => (
        <View>
          <If when={i() > 0}><Line /></If>
          <Cell icon={paymentSymbol(m().name)} label={m().name} detail={m().count + " 笔流水"} value={m().isActive ? "" : "已停用"}
            press={() => s.go({ page: "payment", item: s.book().paymentMethods.find(p => p.id === m().id) })} />
        </View>
      )}</Each>
    </Panel>
    <Button label="新增来源" primary icon="plus" press={() => s.go({ page: "payment" })} />
  </>;
}
export function PaymentEditor(props: Props & { item?: Item }) {
  const s = props.s, item = props.item;
  const name = signal(item?.name ?? ""), message = signal("");
  s.watchDraft(() => name());
  const used = () => s.book().transactions.some(e => e.paymentMethodId === item?.id) ||
    s.book().recurringExpenses.some(p => p.paymentMethodId === item?.id);
  function save() {
    if (!name().trim()) return message.set("请填写来源名称");
    void s.write({ op: "payment", create: !item, item: {
      id: item?.id ?? crypto.randomUUID(), name: name().trim(), color: item?.color ?? -12237499,
      isBuiltIn: item?.isBuiltIn ?? false, isActive: item?.isActive ?? true, createdAt: item?.createdAt ?? Date.now(),
    } }, s.back);
  }
  return <>
    <Panel>
      <Field label="来源名称" value={name} id="payment-name" limit={40} />
      <If when={message()}><Hint danger text={message()} /></If>
      <If when={item?.isBuiltIn || used()}><Hint text="内置或已使用的来源可以停用，历史流水会保留。" /></If>
    </Panel>
    <Footer s={s} save={save} />
    <If when={item}>
      <Button label={item?.isActive ? "停用来源" : "启用来源"} press={() => s.write({ op: "active", collection: "payment",
        id: item!.id, active: !item!.isActive }, s.back)} />
      <If when={!item?.isBuiltIn && !used()}>
        <Button label="删除来源" danger press={() => s.confirm({ title: "删除来源？", message: item!.name, submit: "确认删除",
          confirm: () => s.write({ op: "remove", collection: "payment", id: item!.id }, s.back) })} />
      </If>
    </If>
  </>;
}
export function Merchants(props: Props) {
  const s = props.s;
  return <If when={s.book().merchantCategoryRules.length}
    else={<Empty text="还没有商户规则" icon="merchant" detail="编辑识别到商户的消费，选好分类后开启「记住商户分类」。" />}>
    <Panel gap={0}>
      <Each of={s.book().merchantCategoryRules} key={r => r.merchantKey}>{r => (
        <Cell label={r().merchantName} value={s.cat().category(r().categoryId)}
          press={() => s.go({ page: "merchant", rule: r() })} />
      )}</Each>
    </Panel>
  </If>;
}
export function MerchantEditor(props: Props & { rule: Rule }) {
  const s = props.s, rule = props.rule;
  const cat = signal(rule.categoryId);
  s.watchDraft(() => cat());
  return <>
    <Panel gap={0}>
      <Cell label="商户" value={rule.merchantName} />
      <Cell label="分类" value={s.cat().category(cat())} press={() => chooseCategory(s, cat, "expense", false, true)} />
    </Panel>
    <Footer s={s} save={() => s.write({ op: "merchant", id: rule.merchantKey, categoryId: cat() }, s.back)} />
    <Button danger label="删除规则" press={() => s.confirm({ title: "删除规则？", message: "历史账目不会改变。", submit: "确认删除",
      confirm: () => s.write({ op: "remove", collection: "merchant", id: rule.merchantKey }, s.back) })} />
  </>;
}
