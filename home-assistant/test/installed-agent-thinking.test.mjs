// CI-only, after the other installed tests: a chat with Home Assistant's Anthropic integration goes
// on past its first reply. Claude signs its thinking for the instructions, tools and messages it was
// written under and refuses it back under others, and Terrazzo's instructions say what is on screen,
// so they change from message to message.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { base, connect, fakeClaude, signIn } from './claude-fixture.mjs';
import { restApi, setDashboardAgent } from './ollama-fixture.mjs';

test("a chat with Claude goes on when what is on screen changes, and an error reads as words", {timeout:180_000}, async () => {
  const access = await signIn();
  const headers = {Authorization:`Bearer ${access}`};
  const call = restApi(base, headers);
  const ws = await connect(access);
  const claude = await fakeClaude();
  let entryId;
  try {
    const form = await call('/api/config/config_entries/flow', {handler:'anthropic'});
    const created = await call(`/api/config/config_entries/flow/${form.flow_id}`, {api_key:'fake'});
    assert.equal(created.type, 'create_entry', JSON.stringify(created));
    entryId = created.result.entry_id;
    const options = await call('/api/config/config_entries/subentries/flow', {handler:[entryId, 'conversation']});
    const agent = await call(`/api/config/config_entries/subentries/flow/${options.flow_id}`,
      {name:'Thinking agent', recommended:true, llm_hass_api:['assist', 'terrazzo_dashboards']});
    assert.equal(agent.type, 'create_entry', JSON.stringify(agent));
    let agentId;
    for (let i = 0; !agentId; i++) {
      assert.ok(i < 40, 'the agent appears');
      await new Promise((resolve) => setTimeout(resolve, 500));
      agentId = (await ws.call({type:'conversation/agent/list'})).agents
        .find((a) => a.name === 'Thinking agent' || a.id.endsWith('thinking_agent'))?.id;
    }
    await setDashboardAgent(call, agentId);
    for (let i = 0; (await ws.call({type:'terrazzo/agent/info'})).agent_id !== agentId; i++) {
      assert.ok(i < 40, 'Terrazzo chooses the agent');
      await new Promise((resolve) => setTimeout(resolve, 500));
    }

    const chat = (fixed) => {
      let conversation_id = null;
      return async (text, over = {}) => {
        const reply = await ws.call({type:'terrazzo/assist', text, conversation_id, ...fixed, ...over});
        conversation_id = reply.conversation_id ?? conversation_id;
        return reply;
      };
    };
    const answers = async (asking) => {
      const reply = await asking;
      assert.equal(reply.error, false, JSON.stringify(reply));
      assert.match(reply.speech, /^Reply \d+$/);
    };
    const hall = {url_path:'wall-panel', view:'Hall', entities:['light.wall_light']};

    // The dashboard chat: a tool's round, another view, the controls locked and unlocked.
    const dashboard = chat(hall);
    await answers(dashboard('Look around'));
    await answers(dashboard('And now?', {view:'Garden', entities:[]}));
    await answers(dashboard('Locked', {controls_locked:true}));
    await answers(dashboard('Look again', {controls_locked:true}));
    await answers(dashboard('Unlocked'));
    // The home chat, over a dashboard and away from it.
    const home = chat({home:true});
    await answers(home('Hello'));
    await answers(home('These?', hall));
    await answers(home('Look', {spoken:true}));
    const [first, second] = claude.seen.map((r) => r.system);
    assert.equal(first, second, 'one turn keeps its instructions');
    assert.notEqual(first, claude.seen[2].system, 'the instructions follow the screen');

    // Instructions that didn't change keep their thinking, so Claude's own cache holds.
    const still = chat({home:true});
    await answers(still('One'));
    await answers(still('Two'));
    assert.equal(claude.seen.at(-1).thought, 1);

    // A refusal is told in words, and the chat goes on after it.
    const failed = await still('Please fail');
    assert.equal(failed.error, true);
    assert.match(failed.speech, /error 400/);
    assert.doesNotMatch(failed.speech, /[{}]|req_fake/);
    await answers(still('Three'));
    assert.deepEqual(claude.seen.filter((r) => r.wrong), []);
  } finally {
    await setDashboardAgent(call);
    ws.close();
    if (entryId) await fetch(`${base}/api/config/config_entries/entry/${entryId}`, {method:'DELETE', headers});
    claude.server.close();
    claude.server.closeAllConnections();
  }
});

test("Reconfigure gives Claude longer answers and, only when asked, the administrators' tools", {timeout:180_000}, async () => {
  const access = await signIn();
  const headers = {Authorization:`Bearer ${access}`};
  const call = restApi(base, headers);
  const ws = await connect(access);
  const claude = await fakeClaude();
  let entryId;
  try {
    const form = await call('/api/config/config_entries/flow', {handler:'anthropic'});
    const created = await call(`/api/config/config_entries/flow/${form.flow_id}`, {api_key:'fake'});
    entryId = created.result.entry_id;
    const agent = async () => (await ws.call({type:'terrazzo/agent/options'})).agents.find((a) => a.integration === 'anthropic');
    for (let i = 0; !(await agent()); i++) {
      assert.ok(i < 40, 'the agent appears');
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    const {agent_id, short_answers} = await agent();
    assert.equal(short_answers, true, 'as Home Assistant adds it');
    const says = async (text) => {
      // Home Assistant reloads the agent after a change.
      for (let i = 0; ; i++) {
        const {response} = await ws.call({type:'conversation/process', text, agent_id, language:'en'});
        if (response?.response_type === 'action_done') return claude.seen.at(-1);
        assert.ok(i < 40, JSON.stringify(response));
        await new Promise((resolve) => setTimeout(resolve, 500));
      }
    };
    const before = await says('Hello');
    assert.equal(before.limit, 3000);

    const terrazzo = (await call('/api/config/config_entries/entry')).find((e) => e.domain === 'terrazzo');
    const assistants = async (answers) => {
      const menu = await call('/api/config/config_entries/flow', {handler:'terrazzo', entry_id:terrazzo.entry_id});
      const step = await call(`/api/config/config_entries/flow/${menu.flow_id}`, {next_step_id:'assistants'});
      const fields = Object.fromEntries(step.data_schema.map((field) => [field.name, field.default]));
      if (answers) await call(`/api/config/config_entries/flow/${menu.flow_id}`, answers);
      else await fetch(`${base}/api/config/config_entries/flow/${menu.flow_id}`, {method:'DELETE', headers});
      return fields;
    };
    const fresh = await assistants({assistants:[agent_id], longer_answers:true, home_tools:[]});
    assert.equal(fresh.longer_answers, true, 'offered, and on');
    assert.deepEqual(fresh.home_tools, [], 'offered, and off');
    for (let i = 0; (await agent())?.short_answers !== false; i++) {
      assert.ok(i < 40, 'the limit is raised');
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    const after = await says('Hello');
    assert.equal(after.limit, 16000);
    assert.ok(after.tools > before.tools, "with Terrazzo's tools");

    // Nothing left to raise, so it isn't asked again.
    const again = await assistants({assistants:[agent_id], home_tools:[agent_id]});
    assert.ok(!('longer_answers' in again), JSON.stringify(again));
    for (let i = 0; (await says('Hello')).tools <= after.tools; i++) {
      assert.ok(i < 40, "Home Assistant's own tools come on");
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    assert.equal(claude.seen.at(-1).limit, 16000, 'the limit stays');
    assert.deepEqual((await assistants()).home_tools, [agent_id]);

    // What the setup says of them: the agent no longer answers anyone else.
    const asked = claude.seen.length;
    const {user} = await ws.call({type:'config/auth/create', name:'Guest', group_ids:['system-users']});
    await ws.call({type:'config/auth_provider/homeassistant/create', user_id:user.id, username:'guest', password:'fixture-only-password'});
    const guest = await connect(await signIn('guest'));
    const refused = await guest.call({type:'conversation/process', text:'Hello', agent_id, language:'en'});
    guest.close();
    await ws.call({type:'config/auth/delete', user_id:user.id});
    assert.notEqual(refused.response?.response_type, 'action_done', JSON.stringify(refused));
    assert.equal(claude.seen.length, asked);
  } finally {
    await setDashboardAgent(call);
    ws.close();
    if (entryId) await fetch(`${base}/api/config/config_entries/entry/${entryId}`, {method:'DELETE', headers});
    claude.server.close();
    claude.server.closeAllConnections();
  }
});
