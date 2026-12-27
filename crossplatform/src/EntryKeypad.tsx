import { Text, View } from "nsh";
import { Icon } from "./icons";
import { center, isDark, numeric, palette, press, row } from "./ui";

const digits = [["1", "2", "3"], ["4", "5", "6"], ["7", "8", "9"], ["00", "0", "."]];
const gap = 8;

// Keep the actual string while typing, including a trailing dot or a zero
// after it. Only the shared save path turns the finished amount into cents.
export function enterAmount(current: string, key: string) {
  if (key === "clear") return "";
  if (key === "delete") return current.slice(0, -1);
  let value = current.replace("。", ".");
  if (key === ".") return value.includes(".") ? current : (value || "0") + ".";
  for (const digit of key) {
    const next = value === "0" ? digit : value + digit;
    if (/^\d{1,9}(?:\.\d{0,2})?$/.test(next)) value = next;
  }
  return value;
}

export function EntryKeypad(p: { height: number; disabled: boolean; input: (key: string) => void; save: () => void }) {
  const keyHeight = () => (p.height - gap * 3) / 4;
  function key(value: string, label: string, icon?: string) {
    const action = value === "save";
    const utility = value === "clear" || value === "delete";
    return <View role="button" testID={"key-" + value} accessibilityLabel={label}
      accessibilityState={{ disabled: p.disabled }} pressedStyle={press()}
      onPress={() => { if (!p.disabled) action ? p.save() : p.input(value); }}
      style={{ ...center, gap: 6, flex: 1, borderRadius: action ? 30 : 22,
        backgroundColor: action ? palette().ink : utility ? palette().inset : isDark() ? "#313234" : "#FFFFFF" }}>
      <If when={icon}><Icon name={icon!} size={action ? 24 : 22} weight={action ? 2.4 : 1.8}
        color={action ? palette().inverse : palette().ink} /></If>
      <If when={!icon || action}><Text style={{ ...numeric, color: action ? palette().inverse : palette().ink,
        fontSize: action || utility ? 16 : 25, fontWeight: action ? "650" : "500" }}>{label}</Text></If>
    </View>;
  }
  return <View testID="entry-keypad" style={{ ...row, gap, height: p.height, alignItems: "stretch" }}>
    <View style={{ flex: 3, gap }}>
      <Each of={digits}>{group => (
        <View style={{ ...row, gap, flex: 1, alignItems: "stretch" }}>
          <Each of={group()}>{digit => key(digit(), digit())}</Each>
        </View>
      )}</Each>
    </View>
    <View style={{ flex: 1, gap }}>
      <View style={{ height: keyHeight() }}>{key("delete", "退格", "backspace")}</View>
      <View style={{ height: keyHeight() }}>{key("clear", "清空")}</View>
      {key("save", "保存", "check")}
    </View>
  </View>;
}
