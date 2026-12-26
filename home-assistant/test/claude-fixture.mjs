// A fake Claude for Home Assistant's Anthropic integration, and a signed-in connection to the Home
// Assistant under test. It checks the signatures of its thinking as the real one does. Home Assistant
// reaches it through ANTHROPIC_BASE_URL, which its container is started with
// (home-assistant-plugin.yml), hence the fixed port.
import crypto from 'node:crypto';
import http from 'node:http';

export const base = 'http://127.0.0.1:8123';
const client_id = `${base}/`;
const PORT = Number(process.env.FAKE_CLAUDE_PORT || 8129);

export const blocks = (content) => (typeof content === 'string' ? [{type:'text', text:content}] : content);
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

/**
 * Serves the Messages API: thinks, calls a tool when asked to look, then answers. [script] may answer a
 * request itself: `{text}`, `{tool, input}` (a tool by the end of its name) or `{stop}`, a stop reason.
 */
export function fakeClaude(script = () => null) {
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
        const model = (id, display_name) => ({type:'model', id, display_name, created_at:'2026-01-01T00:00:00Z',
          lifecycle:'active', max_tokens:128000, max_input_tokens:1000000, capabilities:null});
        const active = !/deprecated|retired/.test(decodeURIComponent(req.url));
        return send(200, {data:active ? [model('claude-haiku-5-5', 'Claude Haiku 5.5'), model('claude-opus-5-6', 'Claude Opus 5.6')] : [], has_more:false, first_id:null, last_id:null});
      }
      if (!req.url.startsWith('/v1/messages')) return send(404, {type:'error', error:{type:'not_found_error', message:req.url}});
      const request = JSON.parse(body);
      const thought = request.messages.flatMap((m) => blocks(m.content)).filter(isThinking).length;
      const wrong = misplaced(request);
      seen.push({system:JSON.stringify(request.system), thought, wrong, limit:request.max_tokens, tools:request.tools?.length ?? 0,
        model:request.model, offered:(request.tools ?? []).map((t) => t.name)});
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
      const scripted = script(request, text);
      const tool = scripted?.tool && request.tools.find((t) => t.name.endsWith(scripted.tool))?.name;
      if (scripted?.tool && !tool) {
        return send(400, {type:'error', error:{type:'invalid_request_error', message:`no tool ${scripted.tool}`}});
      }
      const look = (request.tools || []).find((t) => t.name.endsWith('GetLiveContext'))?.name;
      const reply = tool ? {type:'tool_use', id:`toolu_${seen.length}`, name:tool, input:scripted.input ?? {}}
        : scripted ? {type:'text', text:scripted.text ?? 'Half a'}
        : text.includes('Look') && look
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
        event({type:'content_block_start', index:1, content_block:{...reply, input:{}}});
        event({type:'content_block_delta', index:1, delta:{type:'input_json_delta', partial_json:JSON.stringify(reply.input)}});
      }
      event({type:'content_block_stop', index:1});
      event({type:'message_delta', delta:{stop_reason:scripted?.stop ?? (reply.type === 'text' ? 'end_turn' : 'tool_use'), stop_sequence:null}, usage:{output_tokens:5}});
      event({type:'message_stop'});
      res.end();
    });
  });
  return new Promise((resolve) => server.listen(PORT, '0.0.0.0', () => resolve({server, seen})));
}

/** The panel user the first installed test made (or, run alone, makes): an access token. */
export async function signIn(username = 'panel') {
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

export async function connect(accessToken) {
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
