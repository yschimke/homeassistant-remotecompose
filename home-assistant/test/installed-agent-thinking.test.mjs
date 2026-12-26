// CI-only, after the other installed tests: a chat with Home Assistant's Anthropic integration goes
// on past its first reply. Claude signs its thinking for the instructions, tools and messages it was
// written under and refuses it back under others, and Terrazzo's instructions say what is on screen,
// so they change from message to message.
//
// The fake Claude here checks signatures as the real one does. Home Assistant reaches it through
// ANTHROPIC_BASE_URL, which its container is started with (home-assistant-plugin.yml), hence the
// fixed port.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import http from 'node:http';
import { restApi, setDashboardAgent } from './ollama-fixture.mjs';

const base = 'http://127.0.0.1:8123';
const client_id = `${base}/`;
const PORT = Number(process.env.FAKE_CLAUDE_PORT || 8129);

const blocks = (content) => (typeof content === 'string' ? [{type:'text', text:content}] : content);
const isThinking = (block) => block.type === 'thinking' || block.type === 'redacted_thinking';
const bare = ({cache_control, citations, ...block}) => block;

/** What a thinking block at [message], [block] of [request] is signed for. */
function signature(request, message, block) {
  const system = blocks(request.system || []).map((b) => b.text).join('\n');
  const tools = (request.tools || []).map(bare).sort((a, b) => a.name.localeCompare(b.name));
  const before = request.messages.slice(0, message + 1).map((m, i) => ({
    role:m.role,
    content:blocks(m.content).slice(0, i === message ? block : undefined).filter((b) => !isThinking(b)).map(bare),
  })).filter((m) => m.content.length);
  return crypto.createHash('sha256').update(JSON.stringify([system, tools, before])).digest('hex');
}

/** The first thinking block of [request] that wasn't written for it, as `messages.1.content.0`. */
function misplaced(request) {
  for (const [i, message] of request.messages.entries())
    for (const [j, block] of blocks(message.content).entries())
      if (isThinking(block) && block.signature !== signature(request, i, j)) return `messages.${i}.content.${j}`;
  return null;
}

/** Serves the Messages API: thinks, calls a tool when asked to look, then answers. */
function fakeClaude() {
  const seen = [];
  const server = http.createServer((req, res) => {
    let body = '';
    req.on('data', (chunk) => { body += chunk; });
    req.on('end', () => {
      const send = (status, value) => {
        res.writeHead(status, {'Content-Type':'application/json'});
        res.end(JSON.stringify(value));
      };
      if (req.url.startsWith('/v1/models')) {
        const model = {type:'model', id:'claude-haiku-5-5', display_name:'Claude Haiku 5.5', created_at:'2026-01-01T00:00:00Z',
          lifecycle:'active', max_tokens:128000, max_input_tokens:1000000, capabilities:null};
        const active = !/deprecated|retired/.test(decodeURIComponent(req.url));
        return send(200, {data:active ? [model] : [], has_more:false, first_id:null, last_id:null});
      }
      if (!req.url.startsWith('/v1/messages')) return send(404, {type:'error', error:{type:'not_found_error', message:req.url}});
      const request = JSON.parse(body);
      const thought = request.messages.flatMap((m) => blocks(m.content)).filter(isThinking).length;
      const wrong = misplaced(request);
      seen.push({system:JSON.stringify(request.system), thought, wrong, limit:request.max_tokens, tools:request.tools?.length ?? 0});
      if (wrong) {
        return send(400, {type:'error', request_id:'req_fake', error:{type:'invalid_request_error',
          message:`${wrong}: Invalid \`signature\` in \`thinking\` block. The block is bound to a different conversation.`}});
      }
      const last = request.messages.at(-1);
      const asked = blocks(last.content);
      const text = asked.map((b) => b.text || '').join(' ');
      if (text.includes('fail')) {
        return send(400, {type:'error', request_id:'req_fake', error:{type:'invalid_request_error', message:'No such thing'}});
      }
      const look = (request.tools || []).find((t) => t.name.endsWith('GetLiveContext'))?.name;
      const reply = text.includes('Look') && look
        ? {type:'tool_use', id:`toolu_${seen.length}`, name:look, input:{}}
        : {type:'text', text:`Reply ${seen.length}`};
      const signed = signature(request, request.messages.length, 0);
      const event = (data) => res.write(`event: ${data.type}\ndata: ${JSON.stringify(data)}\n\n`);
      res.writeHead(200, {'Content-Type':'text/event-stream'});
      event({type:'message_start', message:{id:`msg_${seen.length}`, type:'message', role:'assistant', model:request.model,
        content:[], stop_reason:null, stop_sequence:null, usage:{input_tokens:1, output_tokens:1}}});
      event({type:'content_block_start', index:0, content_block:{type:'thinking', thinking:'', signature:''}});
      event({type:'content_block_delta', index:0, delta:{type:'thinking_delta', thinking:'Hm.'}});
      event({type:'content_block_delta', index:0, delta:{type:'signature_delta', signature:signed}});
      event({type:'content_block_stop', index:0});
      if (reply.type === 'text') {
        event({type:'content_block_start', index:1, content_block:{type:'text', text:''}});
        event({type:'content_block_delta', index:1, delta:{type:'text_delta', text:reply.text}});
      } else {
        event({type:'content_block_start', index:1, content_block:reply});
        event({type:'content_block_delta', index:1, delta:{type:'input_json_delta', partial_json:'{}'}});
      }
      event({type:'content_block_stop', index:1});
      event({type:'message_delta', delta:{stop_reason:reply.type === 'text' ? 'end_turn' : 'tool_use', stop_sequence:null}, usage:{output_tokens:5}});
      event({type:'message_stop'});
      res.end();
    });
  });
  return new Promise((resolve) => server.listen(PORT, '0.0.0.0', () => resolve({server, seen})));
}

/** The panel user the first installed test made (or, run alone, makes): an access token. */
async function signIn(username = 'panel') {
  const password = 'fixture-only-password';
  const post = async (path, body, headers = {}) => (await fetch(`${base}${path}`, {
    method:'POST', headers:{'Content-Type':'application/json', ...headers}, body:JSON.stringify(body)})).json();
  const token = async (code) => (await (await fetch(`${base}/auth/token`, {
    method:'POST', body:new URLSearchParams({client_id, code, grant_type:'authorization_code'})})).json()).access_token;
  // Gone once Home Assistant has restarted after onboarding.
  const steps = await fetch(`${base}/api/onboarding`);
  const onboarding = steps.ok ? await steps.json() : [];
  if (onboarding.some((step) => step.step === 'user' && !step.done)) {
    const {auth_code} = await post('/api/onboarding/users', {client_id, name:'Test panel user', username, password, language:'en'});
    const access = await token(auth_code);
    const headers = {Authorization:`Bearer ${access}`};
    for (const step of ['core_config', 'analytics']) await fetch(`${base}/api/onboarding/${step}`, {method:'POST', headers});
    await post('/api/onboarding/integration', {client_id, redirect_uri:client_id}, headers);
    return access;
  }
  const flow = await post('/auth/login_flow', {client_id, handler:['homeassistant', null], redirect_uri:client_id});
  return token((await post(`/auth/login_flow/${flow.flow_id}`, {client_id, username, password})).result);
}

async function connect(accessToken) {
  const socket = new WebSocket(`${base.replace('http', 'ws')}/api/websocket`);
  let next = 1;
  const pending = new Map();
  await new Promise((resolve, reject) => {
    socket.onmessage = (event) => {
      const message = JSON.parse(event.data);
      if (message.type === 'auth_required') socket.send(JSON.stringify({type:'auth', access_token:accessToken}));
      else if (message.type === 'auth_ok') resolve();
      else if (message.type === 'auth_invalid') reject(new Error('auth_invalid'));
      else if (message.type === 'result') pending.get(message.id)?.(message);
    };
    socket.onerror = reject;
  });
  return {
    call: (command) => new Promise((resolve) => {
      const id = next++;
      pending.set(id, (m) => resolve(m.success ? m.result : {error:m.error}));
      socket.send(JSON.stringify({...command, id}));
    }),
    close: () => socket.close(),
  };
}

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
