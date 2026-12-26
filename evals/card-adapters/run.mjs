#!/usr/bin/env node
// Has a real AI write adapters of custom cards in a throwaway Home Assistant, as "Ask your AI" does,
// and keeps what it wrote. See README.md.
import fs from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { Home, HOST_FROM_CONTAINER, until } from '../home-agents/home.mjs';
import { cost, record } from '../home-agents/recorder.mjs';
import { startAddon } from './addon.mjs';
import { CARDS, install } from './cards.mjs';

const repo = path.resolve(import.meta.dirname, '../..');
const { values: options } = parseArgs({ options: {
  cards: { type: 'string', default: Object.keys(CARDS).join() },
  models: { type: 'string', default: 'claude-haiku-5-5' },
  'max-cost': { type: 'string', default: '1' },
  out: { type: 'string', default: path.join(repo, 'build/card-adapters') },
  app: { type: 'string', default: path.join(repo, 'design-server/build/install/design-server') },
  // Costs nothing: a scripted stand-in for the AI hands in an adapter that is known to work.
  check: { type: 'boolean', default: false },
} });
const PORT = Number(process.env.CARD_EVAL_PORT || 8500);
const HOME_MODEL = 'claude-haiku-5-5'; // What Home Assistant 2026.12 gives a new Claude.

/** Adds Claude as Home Assistant's own form does, with [model] for its AI Task. */
async function addClaude(home, model) {
  const flow = '/api/config/config_entries/flow';
  const step = await home.rest(flow, { handler: 'anthropic' });
  const added = await home.rest(`${flow}/${step.flow_id}`, { api_key: 'sk-ant-recorder-adds-it' });
  if (added.type !== 'create_entry') throw new Error(JSON.stringify(added).slice(0, 600));
  const task = async () => [...(await home.states()).values()]
    .find(({ entity_id, state }) => entity_id.startsWith('ai_task.') && state !== 'unavailable');
  await until("Claude's AI Task", task);
  if (model === HOME_MODEL) return;
  const [entry] = await home.ws({ type: 'config_entries/get', domain: 'anthropic' });
  const subentry = (await home.ws({ type: 'config_entries/subentries/list', entry_id: entry.entry_id }))
    .find(({ subentry_type }) => subentry_type === 'ai_task_data');
  const base = '/api/config/config_entries/subentries/flow';
  let form = await home.rest(base, { handler: [entry.entry_id, 'ai_task_data'], subentry_id: subentry.subentry_id });
  const suggested = Object.fromEntries(form.data_schema.map((field) => [field.name, field.description?.suggested_value ?? field.default])
    .filter(([, value]) => value !== undefined));
  form = await home.rest(`${base}/${form.flow_id}`, { ...suggested, recommended: false, chat_model: model });
  while (form.type === 'form' && !Object.keys(form.errors ?? {}).length) form = await home.rest(`${base}/${form.flow_id}`, {});
  if (form.reason !== 'reconfigure_successful') throw new Error(JSON.stringify(form).slice(0, 600));
  // The change reloads Claude a moment later.
  await new Promise((resolve) => setTimeout(resolve, 3000));
  await until("Claude's AI Task again", task);
}

/** An AI that looks once at each read, hands [adapter] in and finishes. */
async function scripted({ card, reads = {}, byHand }) {
  const adapter = byHand ? JSON.parse(await fs.readFile(byHand, 'utf8')) : {
    title: { get: 'card.title' }, bounds: [[0, 0], [100, 16]],
    draw: [{ label: { at: [0, 8], align: 'start', text: 'Works' } }] };
  const { v, card: type, ...rest } = adapter;
  const calls = [
    ['search_source', { text: card.type.replace('custom:', '') }],
    ...Object.entries(reads).map(([name, command]) => ['get_data_shape', { name, command }]),
    ['edit_adapter', { edits: JSON.stringify(Object.entries(rest).map(([key, value]) => ({ path: key, value }))) }],
    ['finish', { summary: 'A check' }],
  ];
  const server = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    if (req.url.startsWith('/v1/models')) {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      const model = { type: 'model', id: decodeURIComponent(req.url.split(/[/?]/)[3] || HOME_MODEL), display_name: 'Scripted',
        created_at: '2026-01-01T00:00:00Z', lifecycle: 'active', max_tokens: 128000, max_input_tokens: 1000000, capabilities: null };
      return res.end(JSON.stringify(/^\/v1\/models\/./.test(req.url) ? model
        : { data: [model], has_more: false, first_id: null, last_id: null }));
    }
    const request = JSON.parse(Buffer.concat(chunks));
    const [name, input] = calls.shift() ?? [];
    const block = name ? { type: 'tool_use', id: `toolu_${calls.length}`, name: request.tools.find((tool) => tool.name.endsWith(name)).name, input: {} }
      : { type: 'text', text: '' };
    const delta = name ? { type: 'input_json_delta', partial_json: JSON.stringify(input) } : { type: 'text_delta', text: 'Done' };
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    for (const event of [
      { type: 'message_start', message: { id: `msg_${calls.length}`, type: 'message', role: 'assistant', model: request.model, content: [],
        stop_reason: null, stop_sequence: null, usage: { input_tokens: 1, output_tokens: 1 } } },
      { type: 'content_block_start', index: 0, content_block: block },
      { type: 'content_block_delta', index: 0, delta },
      { type: 'content_block_stop', index: 0 },
      { type: 'message_delta', delta: { stop_reason: name ? 'tool_use' : 'end_turn', stop_sequence: null }, usage: { output_tokens: 1 } },
      { type: 'message_stop' }]) res.write(`event: ${event.type}\ndata: ${JSON.stringify(event)}\n\n`);
    res.end();
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  return server;
}

/** What the agent did, as a person can read it: its words, its tool calls and what they answered. */
function transcript(calls) {
  // Each request repeats its conversation so far, and one no longer than the last starts another.
  const asked = calls.map((call) => call.messages).filter(Boolean);
  const parts = asked.filter((messages, i) => !(asked[i + 1]?.length > messages.length));
  return parts.map((messages, i) => `# Part ${i + 1}\n\n${readable(messages)}`).join('\n\n');
}

function readable(messages) {
  return messages.flatMap(({ role, content }) => (typeof content === 'string' ? [{ type: 'text', text: content }] : content)
    .map((block) => {
      if (block.type === 'text') return `## ${role}\n${block.text}`;
      if (block.type === 'tool_use') return `## calls ${block.name}\n${JSON.stringify(block.input)}`;
      if (block.type === 'tool_result') return `## answer\n${JSON.stringify(block.content).slice(0, 3000)}`;
      return '';
    })).filter(Boolean).join('\n\n');
}

async function trial(name, model, spent) {
  const card = CARDS[name];
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'card-eval-'));
  const config = path.join(dir, 'home');
  const stand = options.check ? await scripted(card) : null;
  const recorder = await record({ key: process.env.ANTHROPIC_API_KEY ?? 'none',
    ...(stand ? { upstream: `http://127.0.0.1:${stand.address().port}` } : {}) });
  const home = new Home(`card-eval-${PORT}`, PORT, config);
  const total = () => recorder.calls.reduce((sum, call) => sum + (cost(call.model, call.usage ?? {}) ?? 0), 0);
  let addon;
  try {
    await fs.mkdir(path.join(config, 'custom_components'), { recursive: true });
    await fs.writeFile(path.join(config, 'configuration.yaml'),
      // With a Supervisor named, Home Assistant would answer on port 80.
      'http:\n  server_port: 8123\nfrontend:\nconfig:\nwebsocket_api:\ndemo:\nlovelace:\nterrazzo:\nlogger:\n  default: warning\n');
    await fs.cp(path.join(repo, 'custom_components/terrazzo'), path.join(config, 'custom_components/terrazzo'),
      { recursive: true, filter: (file) => !file.includes('__pycache__') });
    await install(card, config, path.join(repo, 'build/card-adapters-cache'));
    addon = await startAddon({ app: options.app, dir: path.join(dir, 'addon'), port: PORT + 1, supervisorPort: PORT + 2 });
    await home.start({ anthropicBaseUrl: `http://${HOST_FROM_CONTAINER}:${recorder.port}`,
      variables: { SUPERVISOR: `${HOST_FROM_CONTAINER}:${PORT + 2}`, SUPERVISOR_TOKEN: 'eval' } });
    await home.onboard();
    await until('the demo devices', async () => (await home.states()).has('sensor.carbon_dioxide')
      && (await home.ws({ type: 'get_config' })).state === 'RUNNING');
    await card.setup?.(home);
    await addClaude(home, model);
    const began = Date.now();
    let status = await home.ws({ type: 'terrazzo/custom_cards/write', card: card.card });
    let over = false;
    while (status.state === 'writing') {
      await new Promise((resolve) => setTimeout(resolve, 1000));
      status = await home.ws({ type: 'terrazzo/custom_cards/writing', card_type: card.card.type });
      over = spent + total() > Number(options['max-cost']);
      if (over) break;
    }
    await recorder.finish();
    const kept = await until('the adapter to be stored', async () => JSON.parse(
      await fs.readFile(path.join(config, '.storage/terrazzo.card_adapters'), 'utf8')).data[card.card.type], { tries: status.state === 'done' ? 20 : 1 })
      .catch(() => null);
    const result = { card: name, model, ...status, ...(over ? { state: 'stopped', error: 'It reached the most it may cost' } : {}),
      seconds: Math.round((Date.now() - began) / 1000), requests: recorder.calls.length, dollars: total(),
      stops: recorder.calls.map((call) => call.stop ?? call.error ?? call.status), adapter: kept?.text ?? null };
    const out = path.join(options.out, `${name}-${model}`);
    await fs.mkdir(out, { recursive: true });
    await fs.writeFile(path.join(out, 'result.json'), JSON.stringify(result, null, 1));
    if (kept) await fs.writeFile(path.join(out, 'adapter.json'), kept.text);
    await fs.writeFile(path.join(out, 'transcript.md'), transcript(recorder.calls));
    return result;
  } catch (failure) {
    console.error((await home.logs().catch(() => '')).slice(-4000));
    throw failure;
  } finally {
    await home.stop();
    addon?.stop();
    recorder.server.close();
    recorder.server.closeAllConnections();
    stand?.close();
    stand?.closeAllConnections();
    await fs.rm(dir, { recursive: true, force: true });
  }
}

if (!options.check && !process.env.ANTHROPIC_API_KEY) throw new Error('Set ANTHROPIC_API_KEY, or use --check');
const models = options.models.split(',');
for (const model of models) if (cost(model, {}) === null) throw new Error(`No price for ${model}: add it to PRICES in recorder.mjs`);
let spent = 0;
let failed = false;
for (const model of models) {
  for (const name of options.cards.split(',')) {
    if (spent >= Number(options['max-cost'])) {
      console.log(`${name} with ${model}: not started, $${spent.toFixed(2)} is spent`);
      continue;
    }
    const { adapter, ...result } = await trial(name, model, spent);
    spent += result.dollars;
    failed ||= result.state !== 'done';
    console.log(JSON.stringify(result));
    if (adapter && !options.check) console.log(adapter);
  }
}
console.log(`$${spent.toFixed(3)} in all`);
// A model that can't draw a card is a result; the scripted one must.
if (options.check && failed) process.exitCode = 1;
