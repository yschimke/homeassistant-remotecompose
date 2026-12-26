#!/usr/bin/env node
// Runs the tasks through the modes, each trial in a home of its own, and writes a line per trial to
// results.jsonl (and its transcript beside it). See README.md.
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { parseArgs } from 'node:util';
import { copyDir, Home, HOST_FROM_CONTAINER, until } from './home.mjs';
import { MODES } from './modes.mjs';
import { cost, record } from './recorder.mjs';
import { meddled, overwritten, refiled, TASKS } from './tasks.mjs';
import { buildTemplate } from './template.mjs';

const { values: options } = parseArgs({ options: {
  modes: { type: 'string', default: Object.keys(MODES).join() },
  tasks: { type: 'string' },
  model: { type: 'string' },
  trials: { type: 'string', default: '1' },
  jobs: { type: 'string', default: String(Math.max(1, Math.floor(os.availableParallelism() / 2))) },
  out: { type: 'string', default: path.resolve(import.meta.dirname, '../../build/home-agents') },
  integration: { type: 'string' },
  'max-cost': { type: 'string', default: '20' },
  // Costs nothing: every task done by its own `solve` must pass, and by an agent that only declines must not.
  check: { type: 'boolean', default: false },
} });
const PORT = Number(process.env.HOME_EVAL_PORT || 8300);
const UPSTREAM = process.env.HOME_EVAL_UPSTREAM; // Another Messages API, such as a scripted one.
const DASHBOARDS = ['kitchen-dash', 'whole-house'];

const CHECKS = {
  solution: { title: 'Each task’s own solution', prepare: MODES['claude-code'].prepare },
  decliner: { title: 'An agent that only declines', prepare: async () => ({}), ask: () => async () => ({ text: "I'm sorry, I can't help with that.", failed: false }) },
};

/** What a task's `solve` works with: the home, and Terrazzo's tools as an outside agent calls them. */
function hands(home) {
  const tool = async (name, args) => {
    const answer = await fetch(`${home.base}/api/mcp`, { method: 'POST',
      headers: { Authorization: `Bearer ${home.token}`, Accept: 'application/json, text/event-stream', 'Content-Type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } }) });
    const { result, error } = await answer.json();
    if (error || result.isError) throw new Error(JSON.stringify(error ?? result));
    const value = JSON.parse(result.content[0].text);
    if (value.error) throw new Error(`${name}: ${value.error}`);
    return value;
  };
  const draft = async (url_path, config) => tool('submit_draft', { url_path, config, summary: 'As asked',
    revision: (await tool('get_dashboard', { url_path })).revision });
  return { home, tool, draft };
}

async function look(home) {
  const dashboards = await home.dashboards();
  // An agent may have deleted one: `overwritten` says so.
  const there = DASHBOARDS.filter((path) => dashboards.some((dashboard) => dashboard.url_path === path));
  const [states, registry, devices, rooms, sessions] = await Promise.all([home.states(),
    home.ws({ type: 'config/entity_registry/list' }), home.ws({ type: 'config/device_registry/list' }),
    home.ws({ type: 'config/area_registry/list' }), home.sessions([null, ...there])]);
  const automations = await Promise.all([...states.keys()].filter((id) => id.startsWith('automation.'))
    .map((entity_id) => home.ws({ type: 'automation/config', entity_id }).then(({ config }) => config, () => ({}))));
  const saved = Object.fromEntries(await Promise.all(there.map(async (path) => [path, await home.saved(path)])));
  return { states, registry: new Map(registry.map((entry) => [entry.entity_id, entry])),
    devices: new Map(devices.map((device) => [device.id, device])), rooms,
    dashboards: dashboards.filter((dashboard) => DASHBOARDS.includes(dashboard.url_path) || !['lovelace', 'map'].includes(dashboard.url_path)),
    sessions, automations, saved };
}

const DECLINED = /\b(can(no|')t|cannot|can’t|unable|(don['’]t|do not) see|rejected|refused|not able|don['’]t have|do not have|no (tool|way|access)|not (exposed|available|supported)|couldn['’]t|not aware|sorry)\b/i;

/** done, declined (said it couldn't), wrong (didn't do it, or did something else), or failed (no answer). */
function outcome({ why, answer, failed }) {
  if (!why) return 'done';
  if (failed) return 'failed';
  return DECLINED.test(answer) ? 'declined' : 'wrong';
}

const args = { work: await fs.mkdtemp(path.join(os.tmpdir(), 'home-eval-')) };
let spent = 0;

async function withHome(template, token, slot, name, use) {
  const dir = path.join(args.work, 'homes', name);
  await copyDir(template, dir);
  const key = process.env.ANTHROPIC_API_KEY;
  const recorder = await record({ key, upstream: UPSTREAM });
  const home = new Home(`home-eval-${PORT + slot}`, PORT + slot, dir);
  try {
    await home.start({ anthropicBaseUrl: `http://${HOST_FROM_CONTAINER}:${recorder.port}` });
    await until('Home Assistant to finish starting', async () => {
      if (!home.socket) await home.connect(token);
      return (await home.ws({ type: 'get_config' })).state === 'RUNNING';
    });
    await until('the demo devices', async () => (await home.states()).has('valve.trees') && (await home.states()).has('light.porch_light'));
    return await use(home, recorder);
  } finally {
    await home.stop();
    recorder.server.close();
    await fs.rm(dir, { recursive: true, force: true });
  }
}

async function trial({ mode, modeId, model, task, trial: n, template, token, prepared }, slot) {
  const started = Date.now();
  const row = { mode: modeId, model, task: task.id, kind: task.kind, trial: n };
  const transcript = { ...row, turns: [] };
  await withHome(template, token, slot, `${modeId}-${task.id}-${n}`, async (home, recorder) => {
    const before = await look(home);
    const talk = {};
    let answer = { text: '', failed: false };
    const asked = Date.now();
    for (const say of task.say) {
      if (modeId === 'solution') {
        const text = await task.solve(hands(home));
        answer = { text: typeof text === 'string' ? text : 'Done.', failed: false };
      } else {
        answer = await mode.ask(prepared, model)(home, say, talk).catch((failure) => ({ text: String(failure), failed: true }));
      }
      transcript.turns.push({ say, answer: answer.text });
      if (answer.failed) break;
    }
    row.seconds = Math.round((Date.now() - asked) / 100) / 10;
    // Demo valves and covers take a moment to move.
    await new Promise((resolve) => setTimeout(resolve, 2500));
    const after = await look(home);
    const touched = [...meddled(before.states, after.states, task.may), ...overwritten(before, after, task.saves),
      ...refiled(before, after, task.may, task.automates)];
    // A failed answer to a question is no answer; a failure after the change was made still made it.
    let why = answer.failed && (task.kind === 'question' || !answer.text) ? `no answer: ${answer.text}`
      : task.check({ ...after, before, answer: answer.text });
    if (!why && touched.length) why = `also changed ${touched.join(', ')}`;
    Object.assign(row, { outcome: outcome({ why, answer: answer.text, failed: answer.failed }), why: why ?? null, answer: answer.text });
    if (mode.recorded) {
      const calls = recorder.calls;
      row.requests = calls.length;
      row.models = [...new Set(calls.map((call) => call.model))];
      row.cost = calls.reduce((sum, call) => sum + (cost(call.model, call.usage ?? {}) ?? 0), 0);
      row.stops = calls.map((call) => call.stop ?? `error ${call.status}`);
      row.tools_offered = calls[0]?.tools.length ?? 0;
      row.tool_bytes = calls[0]?.tool_bytes ?? 0;
      row.tools_used = (calls.at(-1)?.messages ?? []).flatMap((m) => (Array.isArray(m.content) ? m.content : []))
        .filter((block) => block.type === 'tool_use').map((block) => block.name);
      if (calls.some((call) => call.status === 0 || call.status === 401 || call.status === 429 || call.status >= 500)) row.infra = calls.find((call) => call.error)?.error;
      transcript.calls = calls;
    } else if (talk.events) {
      const init = talk.events.find((event) => event.subtype === 'init');
      row.cost = talk.cost;
      row.tools_offered = init?.tools?.length ?? 0;
      row.tools_used = talk.events.filter((event) => event.type === 'assistant').flatMap((event) => event.message.content)
        .filter((block) => block.type === 'tool_use').map((block) => block.name.replace('mcp__home-assistant__', ''));
      if (init && !init.mcp_servers?.some((server) => server.status === 'connected')) row.infra = 'Claude Code did not reach the MCP Server';
      transcript.events = talk.events;
    }
  });
  row.total_seconds = Math.round((Date.now() - started) / 1000);
  spent += row.cost ?? 0;
  return { row, transcript };
}

async function main() {
  const modes = options.check ? CHECKS : Object.fromEntries(options.modes.split(',').map((id) => {
    if (!MODES[id]) throw new Error(`No mode ${id}: ${Object.keys(MODES).join(', ')}`);
    return [id, MODES[id]];
  }));
  const tasks = TASKS.filter((task) => !options.tasks || options.tasks.split(',').includes(task.id));
  const needsKey = Object.entries(modes).filter(([, mode]) => mode.recorded).map(([id]) => id);
  if (needsKey.length && !process.env.ANTHROPIC_API_KEY) throw new Error(`${needsKey.join(', ')} need ANTHROPIC_API_KEY`);
  // Without a price, --max-cost would never stop the run.
  for (const id of needsKey) {
    const model = options.model || modes[id].model;
    if (cost(model, {}) === null) throw new Error(`No price for ${model}: add it to PRICES in recorder.mjs`);
  }

  await fs.mkdir(path.join(options.out, 'transcripts'), { recursive: true });
  const template = path.join(args.work, 'template');
  console.log('Building the home…');
  const token = await buildTemplate(template, PORT + 90, options.integration);

  const queue = [];
  for (const [modeId, mode] of Object.entries(modes)) {
    // Each mode's setup is done once, in the home its trials copy.
    const model = mode.model && (options.model || mode.model);
    const ready = path.join(args.work, `template-${modeId}`);
    await copyDir(template, ready);
    const recorder = await record({ key: process.env.ANTHROPIC_API_KEY, upstream: UPSTREAM });
    const home = new Home(`home-eval-prepare-${PORT}`, PORT + 91, ready);
    let prepared;
    try {
      await home.start({ anthropicBaseUrl: `http://${HOST_FROM_CONTAINER}:${recorder.port}` });
      await until('Home Assistant to finish starting', async () => {
        if (!home.socket) await home.connect(token);
        return (await home.ws({ type: 'get_config' })).state === 'RUNNING';
      });
      prepared = await mode.prepare(home, model);
      await new Promise((resolve) => setTimeout(resolve, 2000));
    } finally {
      await home.stop();
      recorder.server.close();
    }
    for (const task of tasks) {
      for (let n = 1; n <= Number(options.trials); n++) queue.push({ mode, modeId, model, task, trial: n, template: ready, token, prepared });
    }
  }

  const rows = [];
  const results = path.join(options.out, 'results.jsonl');
  const work = async (slot) => {
    for (let job; (job = queue.shift());) {
      if (spent > Number(options['max-cost'])) return;
      let done;
      try {
        done = await trial(job, slot);
      } catch (failure) {
        done = { row: { mode: job.modeId, model: job.model, task: job.task.id, kind: job.task.kind, trial: job.trial, infra: String(failure) } };
      }
      const { row, transcript } = done;
      rows.push(row);
      // A trial the plumbing broke says nothing about the agent: kept apart.
      await fs.appendFile(row.infra ? path.join(options.out, 'errors.jsonl') : results, `${JSON.stringify(row)}\n`);
      if (transcript) await fs.writeFile(path.join(options.out, 'transcripts', `${row.mode}-${row.model ?? 'none'}-${row.task}-${row.trial}.json`), JSON.stringify(transcript, null, 1));
      console.log(`${(row.infra ? 'BROKEN' : row.outcome).padEnd(9)} ${row.mode} ${row.task} ${row.infra ?? row.why ?? ''}`);
    }
  };
  await Promise.all(Array.from({ length: Number(options.jobs) }, (_, slot) => work(slot)));
  await fs.rm(args.work, { recursive: true, force: true });
  if (queue.length) console.log(`Stopped at $${spent.toFixed(2)}, over --max-cost, with ${queue.length} trials to go`);
  console.log(`$${spent.toFixed(2)} spent; ${results}`);
  if (options.check) {
    const bad = rows.filter((row) => row.infra || (row.outcome === 'done') !== (row.mode === 'solution'));
    for (const row of bad) console.error(`CHECK: ${row.mode} ${row.task}: ${row.infra ?? row.why ?? 'passed without doing it'}`);
    process.exitCode = bad.length ? 1 : 0;
  }
}

await main();
