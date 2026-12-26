// CI-only, with the other installed tests: how Terrazzo's chat gets past an agent's limits. The fake
// Claude runs into each one, and Home Assistant's own Anthropic integration reports it.
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { restApi, setDashboardAgent } from './ollama-fixture.mjs';
import { base, blocks, connect, fakeClaude, signIn } from './claude-fixture.mjs';

const HAIKU = 'claude-haiku-5-5';
const OPUS = 'claude-opus-5-6';
const look = { tool: 'home_overview' };
/** The rounds of tool calls since the person, or Terrazzo, last wrote. */
const rounds = ({ messages }) => {
  const asked = messages.findLastIndex((m) => m.role === 'user' && blocks(m.content).some((b) => b.type === 'text'));
  return messages.slice(asked).filter((m) => m.role === 'assistant' && blocks(m.content).some((b) => b.type === 'tool_use')).length;
};

let script = () => null;
let ws, headers, call, claude, entryId, agentId;

const wait = async (what, look) => {
  for (let i = 0; ; i++) {
    const found = await look();
    if (found) return found;
    assert.ok(i < 60, what);
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
};
const info = () => ws.call({ type: 'terrazzo/agent/info' });
const ask = (text, over = {}) => ws.call({ type: 'terrazzo/assist', home: true, text, ...over });
/** Asks in a new chat with [plays] as Claude: the reply, and the requests it took. */
const play = async (text, plays) => {
  script = plays;
  const from = claude.seen.length;
  const reply = await ask(text);
  return { ...reply, seen: claude.seen.slice(from) };
};

before(async () => {
  const access = await signIn();
  headers = { Authorization: `Bearer ${access}` };
  call = restApi(base, headers);
  ws = await connect(access);
  claude = await fakeClaude((request, text) => script(request, text));
  const form = await call('/api/config/config_entries/flow', { handler: 'anthropic' });
  entryId = (await call(`/api/config/config_entries/flow/${form.flow_id}`, { api_key: 'fake' })).result.entry_id;
  const agent = await wait('the agent appears', async () =>
    (await ws.call({ type: 'terrazzo/agent/options' })).agents.find((a) => a.integration === 'anthropic'));
  assert.equal(agent.stronger, 'Claude Opus 5.6');
  assert.equal(agent.uses_stronger, false);
  agentId = agent.agent_id;
  await ws.call({ type: 'terrazzo/agent/choose', agent_id: agentId, control: true });
  await wait('Terrazzo chooses it', async () => (await info()).agent_id === agentId);
});

after(async () => {
  await setDashboardAgent(call);
  ws.close();
  if (entryId) await fetch(`${base}/api/config/config_entries/entry/${entryId}`, { method: 'DELETE', headers });
  claude.server.close();
  claude.server.closeAllConnections();
});

test('a short limit is flagged ahead, explained when it bites, and raised with one tap', async () => {
  assert.equal((await info()).advice.fix, 'longer_answers');
  const cut = await play('Draft a big dashboard', (_, text) => (text.includes('ended without a reply')
    ? { text: 'Nothing was changed yet. Allow longer answers and ask again.' } : { stop: 'max_tokens' }));
  assert.equal(cut.error, true);
  assert.equal(cut.speech, 'My reply hit its length limit before it was finished.\n\nNothing was changed yet. Allow longer answers and ask again.');
  assert.equal(cut.advice.fix, 'longer_answers');
  assert.equal(cut.seen.length, 2);

  const fixed = await ws.call({ type: 'terrazzo/agent/fix', fix: 'longer_answers' });
  assert.equal(fixed.agent_id, agentId, JSON.stringify(fixed));
  assert.equal(fixed.advice.fix, 'stronger_model', 'the next thing to flag');
  const after = await play('Hello', () => null);
  assert.equal(after.error, false, JSON.stringify(after));
  assert.equal(after.seen[0].limit, 16000);
});

test('work for more than ten rounds goes on in parts, whether the agent stops in time or not', async () => {
  // It heeds the note in its tools' results and stops at eight.
  let noted = 0;
  const heeded = await play('A long job', (request) => {
    const said = JSON.stringify(request.messages.at(-1));
    if (said.includes('Round 8 of 10')) { noted++; return { text: 'Eight done, two left.\nCARRY ON' }; }
    return said.includes('Carry on from where') || rounds(request) < 8 && !JSON.stringify(request.messages).includes('Carry on from where')
      ? look : { text: 'All ten are done.' };
  });
  assert.equal(noted, 1);
  assert.equal(heeded.error, false, JSON.stringify(heeded));
  assert.equal(heeded.speech, 'All ten are done.');

  // It never stops by itself: Home Assistant cuts it off at ten, and the next part finishes.
  const cut = await play('A longer job', (request) => (JSON.stringify(request.messages.at(-1)).includes('Carry on from where')
    || rounds(request) < 3 && JSON.stringify(request.messages).includes('Carry on from where') ? look
    : JSON.stringify(request.messages).includes('Carry on from where') ? { text: 'Done after all.' } : look));
  assert.equal(cut.error, false, JSON.stringify(cut));
  assert.equal(cut.speech, 'Done after all.');
  assert.equal(cut.seen.length, 14);

  // It never ends: three parts, then its own explanation, for which it gets no more tools.
  const never = await play('An endless job', (request, text) => (text.includes('ended without a reply')
    ? { text: 'I read the rooms. Ask for one room at a time.' } : look));
  assert.equal(never.error, true);
  assert.match(never.speech, /^This took more steps than Home Assistant allows.*\n\nI read the rooms\./);
  assert.equal(never.advice.fix, 'stronger_model');
  assert.equal(never.seen.length, 31);
  assert.deepEqual(claude.seen.filter((r) => r.wrong), []);
});

test('what no tool can do ends with the next option', async () => {
  const reply = await play('Make an automation', (request) => (rounds(request) ? { text: "I can't make automations. The Automations page can." }
    : { tool: 'explain_limit', input: { need: 'automations' } }));
  assert.equal(reply.error, false);
  assert.equal(reply.advice.path, '/config/automation/dashboard');
  assert.deepEqual(reply.steps, []);
});

test('it can say what happened and what does it, from its own tools', async () => {
  const post = (url, body) => fetch(`${base}/api/${url}`,
    { method: 'POST', headers: { ...headers, 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  // Automations listen only once Home Assistant has started.
  await wait('Home Assistant has started', async () => (await ws.call({ type: 'get_config' })).state === 'RUNNING');
  await post('services/input_boolean/turn_off', { entity_id: 'input_boolean.wall_light' });
  await post('events/terrazzo_help_test', {}); // Runs configuration.yaml's "Light the wall".
  await new Promise((resolve) => setTimeout(resolve, 7000)); // The recorder writes every 5 s.
  const results = [];
  await play('Why is the wall light on?', (request) => {
    results.push(...blocks(request.messages.at(-1).content).filter((b) => b.type === 'tool_result').map((b) => JSON.stringify(b.content)));
    return [{ tool: 'get_history', input: { entity_id: 'input_boolean.wall_light' } },
      { tool: 'get_automations', input: { entity_id: 'input_boolean.wall_light' } }][rounds(request)] ?? { text: 'The automation did it.' };
  });
  assert.match(results[0], /because[^]*automation Light the wall \(automation\.light_the_wall\)/, results[0]);
  assert.match(results[1], /Light the wall[^]*terrazzo_help_test/, results[1]);
  assert.ok(!results[1].includes('very-secret'), results[1]);
});

test("it finds the automations for a device's room, floor and label", async () => {
  const floor = await ws.call({ type: 'config/floor_registry/create', name: 'Help floor' });
  const label = await ws.call({ type: 'config/label_registry/create', name: 'Help label' });
  const room = await ws.call({ type: 'config/area_registry/create', name: 'Help room', floor_id: floor.floor_id, labels: [label.label_id] });
  assert.deepEqual([floor.floor_id, label.label_id, room.area_id], ['help_floor', 'help_label', 'help_room'], 'as in configuration.yaml');
  // The room is the device's: its entity has none of its own.
  const entry = await ws.call({ type: 'config/entity_registry/get', entity_id: agentId });
  assert.equal(entry.area_id, null);
  await ws.call({ type: 'config/device_registry/update', device_id: entry.device_id, area_id: room.area_id });
  let result;
  await play('What runs in the help room?', (request) => {
    if (!rounds(request)) return { tool: 'get_automations', input: { entity_id: agentId } };
    result = JSON.stringify(blocks(request.messages.at(-1).content).filter((b) => b.type === 'tool_result'));
    return { text: 'Three of them.' };
  });
  for (const name of ['Clear the help room', 'Clear the help floor', 'Clear the help label']) assert.ok(result.includes(name), result);
  assert.ok(!result.includes('Light the wall'), result);
});

test('harder requests go to the bigger model, in the same chat', async () => {
  assert.ok(!claude.seen.at(-1).offered.some((name) => name.endsWith('hand_over')), 'nothing to pass them to yet');
  const fixed = await ws.call({ type: 'terrazzo/agent/fix', fix: 'stronger_model' });
  assert.equal(fixed.agent_id, agentId, JSON.stringify(fixed));
  assert.equal(fixed.advice, null);
  const { agents } = await ws.call({ type: 'terrazzo/agent/options' });
  assert.deepEqual(agents.filter((a) => a.integration === 'anthropic').map((a) => a.uses_stronger), [true], 'only the one to choose is listed');

  const easy = await play('Hello', () => null);
  assert.deepEqual(easy.seen.map((r) => r.model), [HAIKU]);

  let asked;
  const hard = await play('Plan my whole home', (request, text) => {
    if (request.model === OPUS) { asked ??= text; return rounds(request) ? { text: 'Here is the plan.' } : look; }
    return rounds(request) ? { text: 'OK' } : { tool: 'hand_over', input: { reason: 'Many rooms.' } };
  });
  assert.equal(hard.speech, 'Here is the plan.');
  assert.deepEqual(hard.seen.map((r) => r.model), [HAIKU, HAIKU, OPUS, OPUS]);
  assert.match(asked, /Plan my whole home[^]*Many rooms\./);
  assert.ok(!hard.seen.at(-1).offered.some((name) => name.endsWith('hand_over')), 'it has nobody to pass it to');
  assert.equal(hard.seen.at(-1).limit, 16000);
  // Back to the small model, which reads the chat without the other's thinking.
  script = () => null;
  const next = await ask('Thanks', { conversation_id: hard.conversation_id });
  assert.equal(next.error, false, JSON.stringify(next));
  assert.equal(claude.seen.at(-1).model, HAIKU);

  // It fails without passing it on: that goes to the bigger model too.
  const failed = await play('Draft a big dashboard', (request) => (request.model === HAIKU ? { stop: 'max_tokens' } : { text: 'Drafted.' }));
  assert.equal(failed.error, false, JSON.stringify(failed));
  assert.equal(failed.speech, 'Drafted.');
  assert.deepEqual(claude.seen.filter((r) => r.wrong), []);
});

test('an agent set up with its bigger model in one go gives it the same tools', async () => {
  const subentries = () => ws.call({ type: 'config_entries/subentries/list', entry_id: entryId });
  for (const { subentry_id, title } of await subentries()) {
    if (/harder requests/.test(title)) await ws.call({ type: 'config_entries/subentries/delete', entry_id: entryId, subentry_id });
  }
  const flows = '/api/config/config_entries/subentries/flow';
  await wait('the new agent is made', async () => { // Deleting one restarts the integration, which ends a form.
    const form = await call(flows, { handler: [entryId, 'conversation'] });
    return form.flow_id && (await call(`${flows}/${form.flow_id}`, { name: 'Plain Claude', recommended: true })).type === 'create_entry';
  });
  await wait('someone has an agent of their own on the bigger model', async () => {
    const form = await call(flows, { handler: [entryId, 'conversation'] });
    if (!form.flow_id) return false;
    await call(`${flows}/${form.flow_id}`, { name: 'My Opus', recommended: false, chat_model: OPUS });
    return (await call(`${flows}/${form.flow_id}`, { max_tokens: 2000 })).type === 'create_entry';
  });
  const plain = await wait('the new agent appears', async () =>
    (await ws.call({ type: 'terrazzo/agent/options' })).agents.find((a) => a.name === 'Plain Claude'));

  await ws.call({ type: 'terrazzo/agent/choose', agent_id: plain.agent_id, control: true, longer_answers: true, stronger: true });
  await wait('its bigger model is ready', async () => {
    const now = await info();
    return now.agent_id === plain.agent_id && (await ws.call({ type: 'terrazzo/agent/options' })).agents
      .some((a) => a.agent_id === plain.agent_id && a.uses_stronger);
  });
  const { seen } = await play('Plan my whole home', (request) => (request.model === OPUS ? { text: 'Done.' }
    : { tool: 'hand_over', input: { reason: 'Many rooms.' } }));
  const [small, big] = [HAIKU, OPUS].map((model) => seen.find((r) => r.model === model).offered.filter((name) => !name.endsWith('hand_over')).sort());
  assert.ok(small.some((name) => name.endsWith('submit_draft')), String(small));
  assert.deepEqual(big, small);
  assert.equal(seen.find((r) => r.model === OPUS).limit, 16000);
  assert.deepEqual((await subentries()).map((s) => s.title).filter((title) => /Opus/.test(title)).sort(),
    ['Claude Opus 5.6 (harder requests)', 'My Opus'], 'their own agent is left alone');

  // Terrazzo's own form keeps the bigger model with its agent, and drops it with another.
  const helped = async () => (await ws.call({ type: 'terrazzo/agent/options' })).agents.some((a) => a.uses_stronger);
  await setDashboardAgent(call, plain.agent_id);
  assert.equal(await helped(), true);
  await setDashboardAgent(call, agentId);
  assert.equal((await info()).agent_id, agentId);
  assert.equal(await helped(), false);
});
