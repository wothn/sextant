import { batch, cleanup, effect, lifecycle, signal, untracked, type Signal } from "nsh";
import type { Attachment, Draft, Message, Process } from "./AgentMessage";
import type { MemoryRef } from "./AgentMemory";
import type { Skill } from "./AssistantSettings";
import type { NativeServices } from "./model";

interface SessionInfo {
  activeModel?: string; awaitingDraft?: boolean;
  queue?: { id: string; text: string; model: string; steer: boolean; active: boolean }[];
  id?: string; ready: boolean; running: boolean; runId?: string; status: string; activity: string; temporary: boolean;
  drafts: Draft[]; lastUser?: string; images: string[]; documents: Attachment[]; input: string;
  total: number; speaking?: string; error?: string; problem?: string; importing: boolean; submitting: boolean;
  focusMessage?: string; savedMemories?: MemoryRef[];
  approval?: { id: string; title: string; text: string; approve?: string; decline?: string; source?: MemoryRef };
  proposal?: Skill & { run: string }; suggestions: { name: string; url: string }[];
}
export interface Session extends SessionInfo { messages: Message[]; stream: string; revision?: number }
type Step = NonNullable<Process["steps"]>[number];
interface Delta {
  id?: string; revision: number; fields?: Partial<SessionInfo>;
  append?: string; stream?: string;
  order?: string[]; messages?: Message[];
  process?: { messageId: string; id: string; thinking: boolean; elapsed: number; steps: (Step & { append?: string })[] };
}

interface Row { id: string; message: Signal<Message> }
function makeRow(message: Message): Row { return { id: message.id, message: signal(message) }; }

function updateProcess(row: Row | undefined, patch: NonNullable<Delta["process"]>) {
  const { id, thinking, elapsed } = patch;
  const prior = row?.message().process;
  if (!row || !prior || prior.id !== id) return false;
  const steps = prior.steps?.slice() ?? null;
  for (const { append, ...step } of patch.steps) {
    if (!steps) return false;
    const position = steps.findIndex(item => item.id === step.id);
    if (append !== undefined) {
      const text = steps[position]?.reasoning;
      if (text == null) return false;
      step.reasoning = text + append;
    }
    if (position < 0) steps.push(step);
    else steps[position] = step;
  }
  row.message.update(m => ({ ...m, process: { id, thinking, elapsed, steps } }));
  return true;
}

// Keep the growing answer independent of the list and composer. Commit the final
// message, its process and the removal of the preview in one render.
export function chatSession(native: NativeServices, onInfo: (next: SessionInfo, old: SessionInfo | null) => void,
  onError: (error: unknown) => void) {
  const state = signal<SessionInfo | null>(null), rows = signal<Row[]>([]), stream = signal("");
  let byId = new Map<string, Row>();
  let limit = 40, expanded: Record<string, boolean> = {};
  let revision = 0, alive = true, loading = false, pending = false;
  const queued: Delta[] = [];

  function replace(next: Row[]) {
    byId = new Map(next.map(row => [row.id, row]));
    rows.set(next);
  }
  function updateRows(delta: Delta) {
    if (delta.process) return updateProcess(byId.get(delta.process.messageId), delta.process);
    if (delta.order) {
      const available = new Map(byId);
      for (const m of delta.messages ?? []) available.set(m.id, makeRow(m));
      if (delta.order.some(id => !available.has(id))) return false;
      replace(delta.order.map(id => available.get(id)!));
    } else if (delta.messages) {
      if (delta.messages.some(m => !byId.has(m.id))) return false;
      for (const m of delta.messages) byId.get(m.id)!.message.set(m);
    }
    return true;
  }
  function setInfo(next: SessionInfo) {
    const old = state();
    if (old?.id !== next.id) { limit = 40; expanded = {}; }
    onInfo(next, old);
    state.set(next);
  }
  function apply(delta: Delta) {
    if (delta.revision <= revision) return;
    const current = state();
    if (!current || current.id !== delta.id || !revision || delta.revision !== revision + 1) { void load(); return; }
    batch(() => {
      if (!updateRows(delta)) { void load(); return; }
      revision = delta.revision;
      if (delta.fields) setInfo({ ...current, ...delta.fields });
      if (delta.stream !== undefined) stream.set(delta.stream);
      else if (delta.append) stream.update(text => text + delta.append);
    });
  }
  async function load() {
    if (!alive) return;
    if (loading) { pending = true; return; }
    loading = true;
    try {
      const snapshot = await native.agent<Session>("state", { watch: true, id: state()?.id, limit, expanded });
      if (!alive) return;
      const { messages: rows, stream: text, revision: version, ...info } = snapshot;
      batch(() => {
        revision = version ?? 0;
        setInfo(info);
        if (info.focusMessage) limit = Math.max(limit, rows.length);
        replace(rows.map(makeRow));
        stream.set(text ?? "");
        // Events can arrive while a page or expanded process crosses the bridge.
        // Ignore those already included in the snapshot and replay newer ones.
        for (const delta of queued) apply(delta);
      });
    } catch (e) { if (alive) onError(e); }
    finally {
      queued.length = 0;
      loading = false;
      if (pending && alive) { pending = false; void load(); }
    }
  }
  const off = native.on("agentChanged", load);
  const offDelta = native.on<Delta>("agentDelta", delta => {
    if (loading) queued.push(delta);
    else apply(delta);
  });
  // A task can finish in the background without a later delta to expose a gap.
  let background = false;
  effect(() => {
    const status = lifecycle();
    if (status === "background") background = true;
    if (status !== "active" || !background) return;
    background = false;
    untracked(() => {
      const current = state();
      if (current?.running || current?.submitting || current?.importing) void load();
    });
  });
  cleanup(() => { alive = false; off(); offDelta(); });
  return { state, rows, stream, load,
    earlier() { limit += 40; void load(); },
    expand(id: string, open: boolean) { expanded[id] = open; void load(); },
  };
}
