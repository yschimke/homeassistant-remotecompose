// CI-only, after installed-mcp.test.mjs: connecting an AI app from Terrazzo's Reconfigure
// (config_flow.py, app_connection.py). What each path shows is used as the app would use it, against
// the installed MCP server.
import { test } from 'node:test';
import assert from 'node:assert/strict';
const base = 'http://127.0.0.1:8123';
const client_id = `${base}/`;
const flows = '/api/config/config_entries/flow';

const call = async (path, {token, json, form} = {}) => {
  const response = await fetch(base + path, {
    method: json || form ? 'POST' : 'GET',
    headers: {...(token && {Authorization:`Bearer ${token}`}), ...(json && {'Content-Type':'application/json'})},
    body: json ? JSON.stringify(json) : form && new URLSearchParams(form),
  });
  return response.json();
};

async function signIn(username, password) {
  const flow = await call('/auth/login_flow', {json:{client_id, handler:['homeassistant', null], redirect_uri:client_id}});
  const login = await call(`/auth/login_flow/${flow.flow_id}`, {json:{client_id, username, password}});
  assert.equal(login.type, 'create_entry', `${username} signs in`);
  return (await call('/auth/token', {form:{client_id, code:login.result, grant_type:'authorization_code'}})).access_token;
}

/** One websocket command as [token]'s user. */
const command = (token, message) => new Promise((resolve, reject) => {
  const socket = new WebSocket(`${base.replace('http', 'ws')}/api/websocket`);
  socket.onerror = reject;
  socket.onmessage = ({data}) => {
    const answer = JSON.parse(data);
    if (answer.type === 'auth_required') socket.send(JSON.stringify({type:'auth', access_token:token}));
    if (answer.type === 'auth_ok') socket.send(JSON.stringify({id:1, ...message}));
    if (answer.type === 'result') { socket.close(); answer.success ? resolve(answer.result) : reject(new Error(data)); }
  };
});

/** The MCP server's tools for [token], or the status it is refused with. */
async function tools(token) {
  const response = await fetch(`${base}/api/terrazzo/mcp`, {
    method:'POST',
    headers:{Authorization:`Bearer ${token}`, 'Content-Type':'application/json', Accept:'application/json, text/event-stream'},
    body:JSON.stringify({jsonrpc:'2.0', id:1, method:'tools/list', params:{}}),
  });
  if (!response.ok) return response.status;
  const text = await response.text();
  return JSON.parse(text.slice(text.indexOf('{'))).result.tools.map((tool) => tool.name);
}

test('Reconfigure connects an AI app with a user of its own', {timeout:120_000}, async () => {
  const owner = await signIn('panel', 'fixture-only-password');
  const entry = (await call('/api/config/config_entries/entry', {token:owner})).find((e) => e.domain === 'terrazzo');
  const reconfigure = async (...answers) => {
    let step = await call(flows, {token:owner, json:{handler:'terrazzo', entry_id:entry.entry_id}});
    for (const json of answers) step = await call(`${flows}/${step.flow_id}`, {token:owner, json});
    return step;
  };
  const users = async () => (await command(owner, {type:'config/auth/list'})).map((user) => user.name);
  const before = await users();

  // Looking makes nothing.
  const asked = await reconfigure({next_step_id:'connect'}, {next_step_id:'connect_cli'});
  assert.equal(asked.step_id, 'connect_cli', JSON.stringify(asked));
  assert.deepEqual(await users(), before);

  // A command line tool: a token that works at once, for drafts only.
  const cli = await reconfigure({next_step_id:'connect'}, {next_step_id:'connect_cli'}, {mcp_access:'drafts'});
  assert.equal(cli.step_id, 'connect_cli_done', JSON.stringify(cli));
  const {token, command:line, codex, url} = cli.description_placeholders;
  assert.ok(line.startsWith(`claude mcp add --transport http terrazzo ${url} `), line);
  assert.equal(codex, `codex mcp add terrazzo --url ${url} --bearer-token-env-var TERRAZZO_TOKEN`);
  const drafts = await tools(token);
  assert.ok(drafts.includes('submit_draft') && !drafts.includes('turn_on'), String(drafts));
  const [made] = (await command(owner, {type:'config/auth/list'})).filter((user) => !before.includes(user.name));
  assert.deepEqual(made.group_ids, ['system-users'], 'not an administrator');
  assert.equal(await tools(owner), 403, 'nobody else is served');

  // An app that signs in needs an address on the internet.
  await command(owner, {type:'config/core/update', external_url:null});
  const refused = await reconfigure({next_step_id:'connect'}, {next_step_id:'connect_app'});
  assert.equal(refused.reason, 'no_public_url', JSON.stringify(refused));
  await command(owner, {type:'config/core/update', external_url:'https://ha.example.org'});
  try {
    const app = await reconfigure({next_step_id:'connect'}, {next_step_id:'connect_app'}, {mcp_access:'full'});
    assert.equal(app.step_id, 'connect_app_done', JSON.stringify(app));
    const {username, password} = app.description_placeholders;
    assert.equal(app.description_placeholders.url, 'https://ha.example.org/api/terrazzo/mcp');
    const first = await signIn(username, password);
    assert.ok((await tools(first)).includes('turn_on'));

    // Another app gets a new password; the ones connected already stay so, and it is the same user.
    const again = await reconfigure({next_step_id:'connect'}, {next_step_id:'connect_app'}, {mcp_access:'full'});
    assert.equal(again.description_placeholders.username, username);
    assert.notEqual(again.description_placeholders.password, password);
    assert.ok(Array.isArray(await tools(await signIn(username, again.description_placeholders.password))));
    assert.ok(Array.isArray(await tools(first)));
    assert.ok(Array.isArray(await tools(token)));
    assert.equal((await users()).length, before.length + 1);
  } finally {
    await command(owner, {type:'config/core/update', external_url:null});
  }
});
