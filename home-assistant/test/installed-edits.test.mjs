// CI-only, after installed-mcp.test.mjs: dashboard edit sessions inside a real HA container. A
// person starts a session over the WebSocket, an agent (the MCP server's non-admin user) drafts,
// and only an administrator applies, while the dashboard still holds the session's starting config:
// in the app, or by asking their agent to (apply_draft).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
const root = fileURLToPath(new URL('../../', import.meta.url));
const { chromium, request } = await import(`${root}embed/node_modules/playwright/index.mjs`);
const base = 'http://127.0.0.1:8123';
const client_id = `${base}/`;

/** Tokens for [username], onboarding the instance first when nothing has yet. */
async function signIn(api, username, password, name) {
  const onboarding = await (await api.get('/api/onboarding')).json();
  if (onboarding.some((step) => step.step === 'user' && !step.done)) {
    const user = await api.post('/api/onboarding/users', {data:{client_id, name, username, password, language:'en'}});
    const {auth_code} = await user.json();
    const tokens = await (await api.post('/auth/token', {form:{client_id, code:auth_code, grant_type:'authorization_code'}})).json();
    const headers = {Authorization:`Bearer ${tokens.access_token}`};
    for (const step of ['core_config', 'analytics']) await api.post(`/api/onboarding/${step}`, {headers, data:{}});
    await api.post('/api/onboarding/integration', {headers, data:{client_id, redirect_uri:client_id}});
    return tokens;
  }
  const flow = await (await api.post('/auth/login_flow', {data:{client_id, handler:['homeassistant', null], redirect_uri:client_id}})).json();
  const login = await (await api.post(`/auth/login_flow/${flow.flow_id}`, {data:{client_id, username, password}})).json();
  assert.equal(login.type, 'create_entry', `${username} signs in`);
  return (await api.post('/auth/token', {form:{client_id, code:login.result, grant_type:'authorization_code'}})).json();
}

/** A page signed in as [tokens]' user, whose `ws` runs one WebSocket command as them. */
async function signedInPage(browser, tokens) {
  const page = await browser.newPage();
  await page.addInitScript(({tokens, base}) => localStorage.setItem('hassTokens', JSON.stringify({
    ...tokens, hassUrl:base, clientId:`${base}/`, expires:Date.now() + tokens.expires_in * 1000,
  })), {tokens, base});
  await page.goto(base);
  await page.waitForFunction(() => document.querySelector('home-assistant')?.hass?.connection);
  /** The command's result, or `{error: {code, message}}` when Home Assistant refuses it. */
  const ws = (message) => page.evaluate(async (message) => {
    try {
      return await document.querySelector('home-assistant').hass.callWS(message);
    } catch (error) {
      return {error:{code:error.code, message:error.message}};
    }
  }, message);
  return {page, ws};
}

async function setMcpUser(api, headers, userId) {
  const [entry] = await (await api.get('/api/config/config_entries/entry?domain=terrazzo', {headers})).json();
  const form = await (await api.post('/api/config/config_entries/options/flow', {headers, data:{handler:entry.entry_id}})).json();
  const saved = await api.post(`/api/config/config_entries/options/flow/${form.flow_id}`,
    {headers, data:{dashboard:'wall-panel', mcp_user:userId, mcp_access:'full'}});
  assert.equal((await saved.json()).type, 'create_entry');
}

const BASELINE = {title:'Edit fixture', views:[{title:'Home', type:'sections', sections:[
  {type:'grid', cards:[{type:'heading', heading:'Lights'}, {type:'tile', entity:'light.wall_light'}]}]}]};
const DRAFT = {title:'Edit fixture', views:[{title:'Home', type:'sections', sections:[
  {type:'grid', cards:[
    {type:'heading', heading:'Lights'},
    {type:'tile', entity:'light.wall_light', grid_options:{columns:6}},
    {type:'tile', entity:'input_boolean.wall_light', grid_options:{columns:6}}]}]}]};

test('Edit sessions: agents draft, administrators apply', {timeout:180_000}, async () => {
  const api = await request.newContext({baseURL:base});
  const browser = await chromium.launch();
  try {
    const ownerTokens = await signIn(api, 'panel', 'fixture-only-password', 'Test panel user');
    const headers = {Authorization:`Bearer ${ownerTokens.access_token}`};
    for (let i = 0; ; i++) {
      const config = await (await api.get('/api/config', {headers})).json();
      const entries = await (await api.get('/api/config/config_entries/entry?domain=terrazzo', {headers})).json();
      if (config.state === 'RUNNING' && entries.length === 1) break;
      assert.ok(i < 120, 'Home Assistant finishes starting');
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    const owner = await signedInPage(browser, ownerTokens);

    // A storage dashboard to edit, and a non-admin user for the agent.
    const created = await owner.ws({type:'lovelace/dashboards/create', url_path:'edit-fixture',
      title:'Edit fixture', mode:'storage', require_admin:false, show_in_sidebar:false});
    assert.ok(!created.error, `dashboard created: ${created.error?.message}`);
    assert.ok(!(await owner.ws({type:'lovelace/config/save', url_path:'edit-fixture', config:BASELINE}))?.error);
    const agentUser = await owner.ws({type:'config/auth/create', name:'Dashboard agent', group_ids:['system-users']});
    await owner.ws({type:'config/auth_provider/homeassistant/create', user_id:agentUser.user.id,
      username:'agent', password:'fixture-agent-password'});
    const agentTokens = await signIn(api, 'agent', 'fixture-agent-password', 'Dashboard agent');
    const agent = await signedInPage(browser, agentTokens);
    await setMcpUser(api, headers, agentUser.user.id);

    // Home Assistant itself refuses a non-admin save: the reason agents only draft.
    const refused = await agent.ws({type:'lovelace/config/save', url_path:'edit-fixture', config:DRAFT});
    assert.equal(refused.error?.code, 'unauthorized', 'a non-admin cannot save a dashboard');

    // The person starts a session; the prompt names the session and the endpoint, nothing else.
    const started = await owner.ws({type:'terrazzo/edit/start', url_path:'edit-fixture', request:'Add the switch'});
    assert.ok(!started.error, `session started: ${started.error?.message}`);
    const sessionId = started.session.session_id;
    assert.deepEqual(started.session.baseline, BASELINE);
    assert.ok(started.prompt.includes(sessionId) && started.prompt.includes('/api/terrazzo/mcp'), started.prompt);
    assert.ok(!started.prompt.includes(ownerTokens.access_token) && !started.prompt.includes('light.wall_light'));
    assert.equal((await owner.ws({type:'terrazzo/edit/get', session_id:sessionId})).prompt, started.prompt,
      'a resumed session hands out the same prompt');
    const listed = await owner.ws({type:'terrazzo/edit/list', url_path:'edit-fixture'});
    assert.deepEqual(listed.sessions.map((s) => s.session_id), [sessionId]);

    // The owner watches the session while the agent works.
    await owner.page.evaluate((sessionId) => {
      window.sessionUpdates = [];
      document.querySelector('home-assistant').hass.connection.subscribeMessage(
        (event) => window.sessionUpdates.push(event.session), {type:'terrazzo/edit/subscribe', session_id:sessionId});
    }, sessionId);

    const mcpAs = (tokens) => async (name, args = {}) => {
      const response = await api.post('/api/terrazzo/mcp', {
        headers:{Authorization:`Bearer ${tokens.access_token}`, Accept:'application/json, text/event-stream'},
        data:{jsonrpc:'2.0', id:1, method:'tools/call', params:{name, arguments:args}},
      });
      assert.equal(response.status(), 200, `${name} answers`);
      return (await response.json()).result;
    };
    const mcp = mcpAs(agentTokens);
    // Discovery follows the same dashboard visibility rule as reading a session.
    const privateDashboard = await owner.ws({type:'lovelace/dashboards/create', url_path:'private-fixture',
      title:'Private fixture', mode:'storage', require_admin:true, show_in_sidebar:false});
    assert.ok(!privateDashboard.error);
    assert.ok(!(await owner.ws({type:'lovelace/config/save', url_path:'private-fixture', config:BASELINE}))?.error);
    const privateSession = await owner.ws({type:'terrazzo/edit/start', url_path:'private-fixture', request:'Private request'});
    assert.ok(!privateSession.error);
    const discovered = (await mcp('list_edit_sessions')).structuredContent.sessions;
    assert.ok(discovered.some((s) => s.session_id === sessionId && s.request === 'Add the switch'));
    assert.ok(!discovered.some((s) => s.session_id === privateSession.session.session_id));
    assert.ok(discovered.every((s) => !('baseline' in s) && !('dashboard' in s)));
    const read = await mcp('get_edit_session', {session_id:sessionId});
    assert.notEqual(read.isError, true, read.content?.[0]?.text);
    assert.deepEqual(read.structuredContent.dashboard, BASELINE);
    assert.equal(read.structuredContent.request, 'Add the switch');
    assert.ok((await mcp('get_card_guide')).structuredContent.native_card_types.includes('tile'));
    const invented = await mcp('submit_draft', {session_id:sessionId,
      config:{views:[{cards:[{type:'tile', entity:'light.not_here'}]}]}});
    assert.equal(invented.isError, true, 'a draft naming a missing entity is refused');
    const submitted = await mcp('submit_draft', {session_id:sessionId, config:DRAFT, summary:'Add the switch'});
    // What the agent hands the person: a link that opens this draft in the app.
    const link = submitted.structuredContent.preview_url;
    assert.ok(link.startsWith(`https://ha.coo.ee/drafts/${sessionId}`), link);
    assert.ok(submitted.structuredContent.browser_url.endsWith(`/terrazzo?draft=${sessionId}`));
    assert.notEqual(submitted.isError, true, submitted.content?.[0]?.text);
    const draftId = submitted.structuredContent.draft_id;
    await owner.page.waitForFunction(() => window.sessionUpdates.some((s) => s.drafts.length === 1));

    // Only an administrator applies; the agent's own WebSocket can't.
    const agentApply = await agent.ws({type:'terrazzo/edit/apply', session_id:sessionId, draft_id:draftId});
    assert.equal(agentApply.error?.code, 'unauthorized');
    const agentToolApply = await mcp('apply_draft', {session_id:sessionId, draft_id:draftId});
    assert.equal(agentToolApply.isError, true, 'a non-admin agent cannot apply_draft');
    assert.match(agentToolApply.content[0].text, /administrator/);

    // A dashboard changed since the session started is never overwritten.
    const elsewhere = structuredClone(BASELINE);
    elsewhere.title = 'Changed elsewhere';
    assert.ok(!(await owner.ws({type:'lovelace/config/save', url_path:'edit-fixture', config:elsewhere}))?.error);
    const conflict = await owner.ws({type:'terrazzo/edit/apply', session_id:sessionId, draft_id:draftId});
    assert.equal(conflict.error?.code, 'conflict');
    assert.equal((await owner.ws({type:'lovelace/config', url_path:'edit-fixture'})).title, 'Changed elsewhere');
    assert.ok(!(await owner.ws({type:'lovelace/config/save', url_path:'edit-fixture', config:BASELINE}))?.error);

    // The agent waits for feedback; a note pinned to a card ends the wait at once.
    assert.notEqual((await mcp('set_status', {session_id:sessionId, status:'Waiting on you'})).isError, true);
    assert.notEqual((await mcp('send_message', {session_id:sessionId, text:'Two columns?'})).isError, true);
    await owner.page.waitForFunction(() => window.sessionUpdates.some((s) => s.messages?.[0]?.text === 'Two columns?'));
    const waitStarted = Date.now();
    const waiting = mcp('await_feedback', {session_id:sessionId, since:0});
    await new Promise((resolve) => setTimeout(resolve, 500));
    assert.ok(!(await owner.ws({type:'terrazzo/edit/note', session_id:sessionId, text:'One column', target:'Lamp (card 1)'}))?.error);
    const feedback = (await waiting).structuredContent;
    assert.ok(Date.now() - waitStarted < 10_000, 'the note ended the wait, not the timeout');
    assert.equal(feedback.feedback[0].text, 'One column');
    assert.equal(feedback.feedback[0].target, 'Lamp (card 1)');
    await owner.page.waitForFunction(() => window.sessionUpdates.some((s) => s.agent?.status === 'Waiting for feedback'));

    // The person asks for a change; the agent reads the note on its next call.
    assert.ok(!(await owner.ws({type:'terrazzo/edit/note', session_id:sessionId, text:'Looks good'}))?.error);
    assert.equal((await mcp('get_edit_session', {session_id:sessionId})).structuredContent.notes.at(-1).text, 'Looks good');
    assert.equal((await mcp('list_edit_sessions')).structuredContent.sessions.find((s) => s.session_id === sessionId).notes.at(-1).text, 'Looks good');

    const applied = await owner.ws({type:'terrazzo/edit/apply', session_id:sessionId, draft_id:draftId});
    assert.ok(!applied.error, `applied: ${applied.error?.message}`);
    assert.equal(applied.session.status, 'applied');
    assert.ok(!(await mcp('list_edit_sessions')).structuredContent.sessions.some((s) => s.session_id === sessionId));
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), DRAFT);
    const again = await mcp('submit_draft', {session_id:sessionId, config:DRAFT});
    assert.equal(again.isError, true, 'an applied session takes no more drafts');

    const undone = await owner.ws({type:'terrazzo/edit/undo', session_id:sessionId});
    assert.ok(!undone.error, `undone: ${undone.error?.message}`);
    assert.equal(undone.session.status, 'open');
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), BASELINE);

    // An administrator's agent applies a draft for them once their app has shown it to them, or
    // before that with the words they asked in.
    const me = await owner.ws({type:'auth/current_user'});
    await setMcpUser(api, headers, me.id);
    const ownerMcp = mcpAs(ownerTokens);
    const unseen = await ownerMcp('apply_draft', {session_id:sessionId, draft_id:draftId});
    assert.equal(unseen.isError, true, 'a draft the person was not shown is not applied');
    assert.match(unseen.content[0].text, /shown/);
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), BASELINE);
    const asked = await ownerMcp('apply_draft', {session_id:sessionId, draft_id:draftId, person_request:'Apply it'});
    assert.notEqual(asked.isError, true, asked.content?.[0]?.text);
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), DRAFT);
    const undoneUnseen = await owner.ws({type:'terrazzo/edit/undo', session_id:sessionId});
    assert.equal(undoneUnseen.session.status, 'open');
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), BASELINE);
    assert.ok(!(await owner.ws({type:'terrazzo/edit/seen', session_id:sessionId, draft_id:draftId}))?.error);
    const seenRead = (await ownerMcp('get_edit_session', {session_id:sessionId})).structuredContent;
    assert.equal(seenRead.drafts.find((d) => d.id === draftId).seen, true);
    const agentApplied = await ownerMcp('apply_draft', {session_id:sessionId, draft_id:draftId});
    assert.notEqual(agentApplied.isError, true, agentApplied.content?.[0]?.text);
    assert.equal(agentApplied.structuredContent.status, 'applied');
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), DRAFT);
    const undoneAgain = await owner.ws({type:'terrazzo/edit/undo', session_id:sessionId});
    assert.equal(undoneAgain.session.status, 'open', 'an agent-applied draft undoes like any other');
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), BASELINE);
    await setMcpUser(api, headers, agentUser.user.id);

    // An agent can start a session itself, and a person can discard it.
    // The harness introduces itself once; the sessions it works on say which one it is.
    const initialized = await api.post('/api/terrazzo/mcp', {
      headers:{Authorization:`Bearer ${agentTokens.access_token}`, Accept:'application/json, text/event-stream'},
      data:{jsonrpc:'2.0', id:1, method:'initialize',
        params:{protocolVersion:'2025-06-18', capabilities:{}, clientInfo:{name:'test-harness', version:'1.2'}}},
    });
    assert.equal(initialized.status(), 200);
    const own = await mcp('start_edit_session', {url_path:'edit-fixture', request:'Tidy up'});
    assert.notEqual(own.isError, true, own.content?.[0]?.text);
    const ownRead = await owner.ws({type:'terrazzo/edit/get', session_id:own.structuredContent.session_id});
    assert.deepEqual(ownRead.session.agent.client,
      {kind:'harness', name:'test-harness', version:'1.2', model:null}, 'a harness is named, its model unknown');
    // Show the agent (docs/architecture/screen-share.md): the agent asks, nothing is shared until
    // the person's tap, and then it gets the screen as MCP image content; Don't share declines.
    const ownId = own.structuredContent.session_id;
    const screen = (await import('node:fs')).readFileSync(`${root}home-assistant/test/wall-test.png`);
    const asking = mcp('request_screenshot', {session_id:ownId, reason:'Check the garage card'});
    let pending;
    for (let i = 0; !pending; i++) {
      assert.ok(i < 40, 'the request reaches the person\'s app');
      await new Promise((resolve) => setTimeout(resolve, 250));
      pending = (await owner.ws({type:'terrazzo/edit/get', session_id:ownId})).session.screen_shares
        .find((s) => s.status === 'pending');
    }
    assert.equal(pending.reason, 'Check the garage card');
    assert.equal(pending.requested, true);
    const notPng = await owner.ws({type:'terrazzo/edit/screenshot', session_id:ownId,
      png:Buffer.from('not a png').toString('base64'), request_id:pending.id});
    assert.ok(notPng.error, 'only a small PNG is taken');
    const shared = await owner.ws({type:'terrazzo/edit/screenshot', session_id:ownId,
      png:screen.toString('base64'), request_id:pending.id});
    assert.equal(shared.screenshot_id, pending.id, shared.error?.message);
    const answered = await asking;
    assert.notEqual(answered.isError, true, answered.content?.[0]?.text);
    assert.equal(answered.content[0].type, 'image');
    assert.equal(answered.content[0].mimeType, 'image/png');
    assert.ok(Buffer.from(answered.content[0].data, 'base64').equals(screen), 'the agent sees the shared screen');
    assert.equal(answered.structuredContent.status, 'shared');
    const refetched = await mcp('get_screenshot', {session_id:ownId, screenshot_id:pending.id});
    assert.equal(refetched.content[0].type, 'image', 'a shared screen can be fetched again');
    const declining = mcp('request_screenshot', {session_id:ownId, reason:'Once more'});
    let second;
    for (let i = 0; !second; i++) {
      assert.ok(i < 40);
      await new Promise((resolve) => setTimeout(resolve, 250));
      second = (await owner.ws({type:'terrazzo/edit/get', session_id:ownId})).session.screen_shares
        .find((s) => s.status === 'pending');
    }
    assert.ok(!(await owner.ws({type:'terrazzo/edit/screenshot_decline', session_id:ownId, request_id:second.id}))?.error);
    const declined = await declining;
    assert.equal(declined.structuredContent.status, 'declined');
    assert.ok(!declined.content.some((c) => c.type === 'image'), 'nothing is captured when declined');
    // Show the agent, unasked: a note an agent waiting in await_feedback hears of.
    const unasked = await owner.ws({type:'terrazzo/edit/screenshot', session_id:ownId, png:screen.toString('base64')});
    const heard = (await mcp('await_feedback', {session_id:ownId, since:0})).structuredContent;
    assert.equal(heard.feedback.at(-1).screenshot_id, unasked.screenshot_id);
    assert.equal((await mcp('get_screenshot', {session_id:ownId, screenshot_id:unasked.screenshot_id})).content[0].type, 'image');

    const relayedInvalid = await agent.ws({type:'terrazzo/edit/submit', session_id:own.structuredContent.session_id,
      config:{views:[{cards:[{type:'tile', entity:'light.not_here'}]}]}});
    assert.ok(relayedInvalid.error, 'relayed drafts still validate entity permissions');
    const relayed = await agent.ws({type:'terrazzo/edit/submit', session_id:own.structuredContent.session_id,
      config:DRAFT, summary:'Relayed draft', relay_id:'cloud:1'});
    assert.equal(relayed.session.drafts[0].summary, 'Relayed draft');
    const retryRelay = await agent.ws({type:'terrazzo/edit/submit', session_id:own.structuredContent.session_id,
      config:DRAFT, summary:'Relayed draft', relay_id:'cloud:1'});
    assert.equal(retryRelay.session.drafts.length, 1, 'a retry does not duplicate a draft');
    assert.deepEqual(await owner.ws({type:'lovelace/config', url_path:'edit-fixture'}), BASELINE,
      'relaying a draft does not apply it');
    const discarded = await owner.ws({type:'terrazzo/edit/discard', session_id:own.structuredContent.session_id});
    assert.equal(discarded.session.status, 'discarded');
    // The list tells sessions apart without their configs, and a finished one can be closed off it.
    const recent = await owner.ws({type:'terrazzo/edit/list', url_path:'edit-fixture', include_closed:true});
    const listedDiscarded = recent.sessions.find(s => s.session_id === own.structuredContent.session_id);
    assert.equal(listedDiscarded.where.whole, true);
    assert.ok(listedDiscarded.preview, 'the latest draft is previewed');
    await owner.ws({type:'terrazzo/edit/close', session_id:own.structuredContent.session_id});
    const afterClose = await owner.ws({type:'terrazzo/edit/list', url_path:'edit-fixture', include_closed:true});
    assert.ok(!afterClose.sessions.some(s => s.session_id === own.structuredContent.session_id),
      'a closed session leaves the recent list');

    await setMcpUser(api, headers, 'off');
  } finally { await browser.close(); await api.dispose(); }
});
