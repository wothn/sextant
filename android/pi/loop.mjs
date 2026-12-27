import { runAgentLoop } from "@earendil-works/pi-agent-core";
import { createAssistantMessageEventStream } from "@earendil-works/pi-ai";

globalThis.performance ??= { now: () => Date.now() };
// Pi clones tool arguments before validation. Only JSON values cross this bridge.
globalThis.structuredClone ??= value => JSON.parse(JSON.stringify(value));

// Kotlin keeps credentials, images, provider extensions and the durable transcript.
// Pi owns turn scheduling, argument validation and sequential tool execution.
const host = async event => JSON.parse(await sextantHost(JSON.stringify(event)));

globalThis.runSextant = async function (input) {
  const tools = input.tools.map(tool => ({
    ...tool, label: tool.name,
    async execute(id, args) {
      const output = await host({ op: "execute", id, name: tool.name, args });
      return { content: [{ type: "text", text: output }], details: null };
    },
  }));
  const model = { id: input.model, api: "openai-completions", provider: "deepseek" };
  const config = {
    model, toolExecution: "sequential", convertToLlm: messages => messages,
    async getSteeringMessages() {
      const messages = await host({ op: "steering" });
      return messages.map(message => ({ ...message, timestamp: Date.now() }));
    },
  };
  const stream = async () => {
    const reply = await host({ op: "model" });
    const content = [];
    if (reply.content) content.push({ type: "text", text: reply.content });
    for (const call of reply.tool_calls ?? []) {
      const toolCall = { type: "toolCall", id: call.id, name: call.function.name };
      try {
        toolCall.arguments = JSON.parse(call.function.arguments, (_, value) => {
          if (Number.isInteger(value) && !Number.isSafeInteger(value)) throw Error("Integer out of range");
          return value;
        });
      } catch {
        toolCall.argumentsError = "工具参数需要有效 JSON，整数不能超出安全范围";
      }
      content.push(toolCall);
    }
    const stopReason = reply.tool_calls?.length ? "toolUse" : "stop";
    const message = { api: model.api, provider: model.provider, model: model.id,
      role: "assistant", content, stopReason, timestamp: Date.now() };
    const events = createAssistantMessageEventStream();
    events.push({ type: "done", reason: stopReason, message });
    events.end();
    return events;
  };
  const emit = async event => {
    if (event.type !== "message_end" || event.message.role !== "toolResult") return;
    const m = event.message;
    await host({ op: "result", id: m.toolCallId, name: m.toolName, error: m.isError,
      text: m.content.map(part => part.text).join("") });
  };
  await runAgentLoop([], { messages: [], tools }, config, emit, undefined, stream);
  return "done";
};
