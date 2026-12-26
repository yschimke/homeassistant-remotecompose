// CI-only, after installed-mcp.test.mjs: the dashboard tools registered as a Home Assistant LLM API
// (llm_api.py), played through Home Assistant's own MCP Server integration, which serves an LLM API
// as its tools: what any conversation agent the person sets up to use "Terrazzo dashboards" gets.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
const root = fileURLToPath(new URL('../../', import.meta.url));
const { request } = await import(`${root}embed/node_modules/playwright/index.mjs`);
const base = 'http://127.0.0.1:8123';
const client_id = `${base}/`;

/** Tokens for the panel user, whom installed.test.mjs onboarded. */
async function signIn(api, username, password) {
  const flow = await (await api.post('/auth/login_flow', {data:{client_id, handler:['homeassistant', null], redirect_uri:client_id}})).json();
  const login = await (await api.post(`/auth/login_flow/${flow.flow_id}`, {data:{client_id, username, password}})).json();
  assert.equal(login.type, 'create_entry', `${username} signs in`);
  return (await api.post('/auth/token', {form:{client_id, code:login.result, grant_type:'authorization_code'}})).json();
}

test('the dashboard tools are an LLM API a conversation agent or the MCP Server can use', {timeout:180_000}, async () => {
  const api = await request.newContext({baseURL:base});
  const owner = await signIn(api, 'panel', 'fixture-only-password');
  const headers = {Authorization:`Bearer ${owner.access_token}`};

  // Home Assistant's MCP Server serves the LLM APIs its entry chooses. Since 2026.11 a new entry
  // serves every registered API and the choice is the entry's options; before, its setup form.
  const form = await (await api.post('/api/config/config_entries/flow', {headers, data:{handler:'mcp_server'}})).json();
  assert.equal(form.type, 'form', JSON.stringify(form));
  const offersApi = (schema) => {
    const field = (schema ?? []).find((item) => item.name === 'llm_hass_api');
    if (!field) return false;
    const option = field.selector.select.options.find((o) => o.value === 'terrazzo_dashboards');
    assert.ok(option, `offered: ${field.selector.select.options.map((o) => o.value).join(', ')}`);
    assert.equal(option.label, 'Terrazzo dashboards');
    return true;
  };
  const chooseAtSetup = offersApi(form.data_schema);
  const created = await (await api.post(`/api/config/config_entries/flow/${form.flow_id}`,
    {headers, data:chooseAtSetup ? {llm_hass_api:['terrazzo_dashboards']} : {}})).json();
  assert.equal(created.type, 'create_entry', JSON.stringify(created));
  if (!chooseAtSetup) {
    // Only ours, so the tool list below is exactly the dashboard tools.
    const options = await (await api.post('/api/config/config_entries/options/flow',
      {headers, data:{handler:created.result.entry_id}})).json();
    assert.equal(options.type, 'form', JSON.stringify(options));
    assert.ok(offersApi(options.data_schema), `options: ${JSON.stringify(options.data_schema)}`);
    const chosen = await (await api.post(`/api/config/config_entries/options/flow/${options.flow_id}`, {headers,
      data:{all_llm_apis:false, llm_hass_api:['terrazzo_dashboards'], require_admin:true, read_only:false}})).json();
    assert.equal(chosen.type, 'create_entry', JSON.stringify(chosen));
  }

  const rpc = async (method, params) => {
    let response;
    // The entry sets up (and may install the MCP SDK) after the flow returns.
    for (let i = 0; ; i++) {
      response = await api.post('/api/mcp', {
        headers:{...headers, Accept:'application/json, text/event-stream', 'Content-Type':'application/json'},
        data:{jsonrpc:'2.0', id:1, method, params},
      });
      if (response.status() !== 404 || i >= 60) break;
      await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    assert.equal(response.status(), 200, `${method}: ${await response.text()}`);
    return (await response.json()).result;
  };
  const tool = async (name, args = {}) => {
    const result = await rpc('tools/call', {name, arguments:args});
    assert.notEqual(result.isError, true, `${name}: ${result.content?.[0]?.text}`);
    return JSON.parse(result.content[0].text);
  };

  const tools = (await rpc('tools/list', {})).tools;
  const names = tools.map((t) => t.name).sort();
  assert.deepEqual(names, ['apply_draft', 'find_designs', 'find_entities', 'get_automations', 'get_card_guide', 'get_dashboard',
    'get_draft_render', 'get_edit_session', 'get_entity_state', 'get_history', 'get_preview_data', 'home_overview',
    'list_dashboards', 'list_edit_sessions', 'publish_design', 'send_message', 'start_edit_session', 'submit_draft']);
  const designs = tools.find((t) => t.name === 'find_designs');
  assert.equal(designs.inputSchema.properties.entity_id.type, 'string', 'arguments are plain values');

  // Run as the token's own user, with what that user may read.
  const found = (await tool('find_entities', {query:'wall light'})).entities.map((e) => e.entity_id);
  assert.ok(found.includes('input_boolean.wall_light'), found.join());
  assert.ok((await tool('get_card_guide')).remote_compose.some((rule) => rule.includes('find_designs')));
  assert.ok(Array.isArray((await tool('home_overview')).areas));
  assert.ok((await tool('list_dashboards')).dashboards.length > 0);
  // A refusal reaches the model as text, not a failed call.
  assert.ok((await tool('get_entity_state', {entity_id:'light.does_not_exist'})).error);
  // This Home Assistant has no Supervisor, so no Card Designs add-on: publish_design says so and
  // asks nothing; a hosted design is refused before any add-on is looked for.
  const noAddon = await tool('publish_design', {design:'user:door', entity_id:'input_boolean.wall_light'});
  assert.match(noAddon.error ?? '', /Card Designs add-on/, JSON.stringify(noAddon));
  const hosted = await tool('publish_design', {design:'https://ui.coo.ee/door', entity_id:'input_boolean.wall_light'});
  assert.match(hosted.error ?? '', /hosted designs can't be published/, JSON.stringify(hosted));

  // Drafting a new dashboard: the session reserves its path and takes a draft, but nothing is
  // created or saved until a person applies it, so the other tests' dashboards are untouched.
  const session = await tool('start_edit_session', {new_dashboard_title:'LLM API test', request:'A switch'});
  assert.ok(session.session_id, JSON.stringify(session));
  const config = {views:[{type:'sections', sections:[{type:'grid', cards:[
    {type:'heading', heading:'Switches'}, {type:'tile', entity:'input_boolean.wall_light'},
    {type:'history-graph', entities:['input_boolean.wall_light']}]}]}]};
  const draft = await tool('submit_draft', {session_id:session.session_id, config, summary:'One switch'});
  assert.ok(draft.draft_id, JSON.stringify(draft));
  // A small change to that draft, without writing it out again.
  const edited = await tool('submit_draft', {session_id:session.session_id, summary:'Named it',
    edits:[{op:'add', path:'/views/0/sections/0/cards/1/name', value:'Wall'}]});
  assert.deepEqual(edited.changed, ['added "Wall" at /views/0/sections/0/cards/1/name'], JSON.stringify(edited));
  config.views[0].sections[0].cards[1].name = 'Wall';
  // The draft's render crosses the MCP Server as JSON text: never image bytes, which it can't encode.
  const render = await tool('get_draft_render', {session_id:session.session_id});
  assert.ok(!('_png' in render), JSON.stringify(render).slice(0, 200));
  // The design server may be out of reach here; a picture it did draw opens by its link.
  assert.equal((render.image_links ?? []).length, render.images ?? 0, JSON.stringify(render).slice(0, 300));
  for (const link of render.image_links ?? []) {
    const image = await fetch(link.replace(/^https?:\/\/[^/]+/, base));
    assert.deepEqual([image.status, image.headers.get('content-type')], [200, 'image/png'], link);
  }
  // The draft with this home's own values: behind a link that needs no sign-in, or in the answer.
  const linked = await tool('get_preview_data', {session_id:session.session_id});
  assert.deepEqual(linked.of, {draft_id:edited.draft_id});
  const opened = await fetch(linked.link.replace(/^https?:\/\/[^/]+/, base));
  assert.equal(opened.status, 200, linked.link);
  assert.equal(opened.headers.get('cache-control'), 'no-store');
  const data = await opened.json();
  assert.deepEqual(data.dashboard, config);
  const light = data.entities.find((e) => e.entity_id === 'input_boolean.wall_light');
  assert.ok(['on', 'off'].includes(light.state), JSON.stringify(light));
  const [since, was] = data.history['input_boolean.wall_light'][0];
  assert.ok(Date.parse(since) && ['on', 'off'].includes(was), JSON.stringify(data.history));
  assert.equal((await fetch(`${base}/api/terrazzo/preview-data/guess`)).status, 404);
  // A saved dashboard in the answer itself, with a picture's address withheld.
  const saved = await tool('get_preview_data', {url_path:'wall-pictures', entities:'sensor.wall_picture', inline:true});
  assert.ok(!saved.link && saved.data.dashboard.views, JSON.stringify(saved).slice(0, 200));
  const picture = saved.data.entities.find((e) => e.entity_id === 'sensor.wall_picture');
  assert.ok(picture.has_picture && !('entity_picture' in picture.attributes), JSON.stringify(picture));
  assert.ok((await tool('send_message', {session_id:session.session_id, text:'Drafted one switch.'})));
  const dashboards = (await tool('list_dashboards')).dashboards.map((d) => d.url_path);
  assert.ok(!dashboards.includes(session.url_path), 'not created until applied');
  // A draft naming an entity the home doesn't have is refused, with the reason for the model.
  const refused = await tool('submit_draft', {session_id:session.session_id, summary:'Bad',
    config:{views:[{cards:[{type:'tile', entity:'light.made_up'}]}]}});
  assert.ok(refused.error, JSON.stringify(refused));
});
