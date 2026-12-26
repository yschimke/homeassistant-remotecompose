// The ways of asking: which agent answers, and with which of Home Assistant's AI tools.
import { execFile } from 'node:child_process';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { until } from './home.mjs';

const DEFAULT_MODEL = 'claude-haiku-5-5'; // What Home Assistant 2026.12 gives a new Claude agent.

async function flow(home, base, start, ...answers) {
  let step = await home.rest(base, start);
  for (const answer of answers) {
    if (step.type !== 'form') break;
    step = await home.rest(`${base}/${step.flow_id}`, answer);
  }
  if (!['create_entry', 'abort'].includes(step.type) || (step.type === 'abort' && !/success/.test(step.reason))) {
    throw new Error(`${base}: ${JSON.stringify(step).slice(0, 600)}`);
  }
  return step;
}

/** Adds Claude as Home Assistant's own form does, and returns its conversation agent's id. */
async function addClaude(home) {
  await flow(home, '/api/config/config_entries/flow', { handler: 'anthropic' }, { api_key: 'sk-ant-recorder-adds-it' });
  return until("Claude's agent", async () => (await home.ws({ type: 'config/entity_registry/list' }))
    .find((entry) => entry.platform === 'anthropic' && entry.entity_id.startsWith('conversation.'))?.entity_id);
}

/** Changes the agent's model, AI tools or both in its options, leaving everything else as it was. */
async function configure(home, { model, apis }) {
  const [entry] = await home.ws({ type: 'config_entries/get', domain: 'anthropic' });
  const [agent] = (await home.ws({ type: 'config_entries/subentries/list', entry_id: entry.entry_id }))
    .filter((subentry) => subentry.subentry_type === 'conversation');
  const base = '/api/config/config_entries/subentries/flow';
  const form = await home.rest(base, { handler: [entry.entry_id, 'conversation'], subentry_id: agent.subentry_id });
  const suggested = Object.fromEntries(form.data_schema.map((field) => [field.name, field.description?.suggested_value ?? field.default])
    .filter(([, value]) => value !== undefined));
  let step = await home.rest(`${base}/${form.flow_id}`, { ...suggested, ...(apis ? { llm_hass_api: apis } : {}),
    recommended: !model, ...(model ? { chat_model: model } : {}) });
  while (step.type === 'form') {
    if (Object.keys(step.errors ?? {}).length) throw new Error(JSON.stringify(step).slice(0, 600));
    step = await home.rest(`${base}/${step.flow_id}`, {});
  }
  if (step.reason !== 'reconfigure_successful') throw new Error(JSON.stringify(step).slice(0, 600));
}

/** What Terrazzo's setup turns on for an agent with its tools; longer answers only where this Terrazzo offers them. */
async function choose(home, agent_id, control, stronger) {
  const { agents } = await home.ws({ type: 'terrazzo/agent/options' });
  const longer = agents.find((agent) => agent.agent_id === agent_id)?.short_answers;
  await home.ws({ type: 'terrazzo/agent/choose', agent_id, control, ...(longer ? { longer_answers: true } : {}),
    ...(stronger ? { stronger: true } : {}) });
  if (stronger) {
    await until('the bigger model', async () => (await home.ws({ type: 'terrazzo/agent/options' })).agents.some((agent) => agent.uses_stronger));
  }
}

const converse = (agent_id) => async (home, say, talk) => {
  const answer = await home.ws({ type: 'conversation/process', text: say, agent_id, language: 'en',
    ...(talk.conversation_id ? { conversation_id: talk.conversation_id } : {}) }, 300_000);
  talk.conversation_id = answer.conversation_id;
  const { response_type, speech } = answer.response;
  return { text: speech?.plain?.speech ?? '', failed: response_type === 'error' };
};

/** The Terrazzo phone app's Home chat, with no dashboard open. */
async function appChat(home, say, talk) {
  const answer = await home.ws({ type: 'terrazzo/assist', home: true, text: say, history: talk.history ?? [],
    conversation_id: talk.conversation_id ?? null, session_id: talk.session_id ?? null }, 300_000);
  Object.assign(talk, { conversation_id: answer.conversation_id, session_id: answer.session_id,
    history: [...(talk.history ?? []), { person: true, text: say }, { person: false, text: answer.speech }] });
  return { text: answer.speech, failed: answer.error };
}

/** Claude Code with nothing but Home Assistant's MCP Server: its own file and shell tools are off. */
const claudeCode = (model) => async (home, say, talk) => {
  talk.dir ??= await fs.mkdtemp(path.join(os.tmpdir(), 'home-eval-claude-'));
  const config = { mcpServers: { 'home-assistant': { type: 'http', url: `${home.base}/api/mcp`,
    headers: { Authorization: `Bearer ${home.token}` } } } };
  await fs.writeFile(path.join(talk.dir, 'mcp.json'), JSON.stringify(config));
  const args = ['-p', say, '--output-format', 'stream-json', '--verbose', '--model', model, '--tools', '',
    '--mcp-config', path.join(talk.dir, 'mcp.json'), '--strict-mcp-config', '--allowedTools', 'mcp__home-assistant',
    '--max-turns', '40', ...(talk.session ? ['--resume', talk.session] : [])];
  const { ANTHROPIC_API_KEY, CLAUDE_CODE_OAUTH_TOKEN, HOME_EVAL_UPSTREAM, PATH } = process.env;
  const env = { PATH, HOME: talk.dir, CLAUDE_CONFIG_DIR: path.join(talk.dir, 'config'), DISABLE_AUTOUPDATER: '1',
    ...(HOME_EVAL_UPSTREAM ? { ANTHROPIC_BASE_URL: HOME_EVAL_UPSTREAM } : {}),
    ...(ANTHROPIC_API_KEY ? { ANTHROPIC_API_KEY } : { CLAUDE_CODE_OAUTH_TOKEN }) };
  const output = await new Promise((resolve) => {
    const child = execFile('claude', args, { cwd: talk.dir, env, maxBuffer: 1 << 28, timeout: 300_000 },
      (failure, stdout, stderr) => resolve(stdout || JSON.stringify({ type: 'result', is_error: true, result: `${failure} ${stderr}` })));
    child.stdin.end();
  });
  const events = output.split('\n').filter(Boolean).map((line) => JSON.parse(line));
  const result = events.findLast((event) => event.type === 'result') ?? { is_error: true, result: 'no result' };
  talk.session = result.session_id;
  (talk.events ??= []).push(...events);
  talk.cost = (talk.cost ?? 0) + (result.total_cost_usd ?? 0);
  return { text: result.result ?? result.subtype ?? '', failed: result.is_error };
};

const TERRAZZO = 'terrazzo_dashboards';
const inHome = (title, { apis, app = false, stronger = false } = {}) => ({
  title,
  model: DEFAULT_MODEL,
  recorded: true,
  async prepare(home, model) {
    const agent = await addClaude(home);
    if (apis || model !== DEFAULT_MODEL) await configure(home, { apis, model: model === DEFAULT_MODEL ? null : model });
    if (app || apis?.includes(TERRAZZO)) await choose(home, agent, app, stronger);
    return { agent };
  },
  ask: ({ agent }) => (app ? appChat : converse(agent)),
});

export const MODES = {
  assist: { title: "Home Assistant's own agent, no AI", model: null, prepare: async () => ({}), // Its errors are its answers: "I am not aware of any device called …".
    ask: () => async (...asked) => ({ ...await converse('conversation.home_assistant')(...asked), failed: false }) },
  claude: inHome('Claude added to Home Assistant, as it comes'),
  'claude-terrazzo': inHome('Claude in Home Assistant, with Terrazzo’s tools ticked', { apis: ['assist', TERRAZZO] }),
  'claude-all': inHome('Claude in Home Assistant, with every AI tool ticked', { apis: ['assist', 'homeassistant', TERRAZZO] }),
  app: inHome('Claude in the Terrazzo app’s Home chat, set up from the app', { app: true }),
  'app-upgrade': inHome('The same, passing harder requests to a bigger model', { app: true, stronger: true }),
  'app-upgrade-all': inHome('The same, with every AI tool ticked', { apis: ['assist', 'homeassistant', TERRAZZO], app: true, stronger: true }),
  'claude-code': {
    title: 'Claude Code with Home Assistant’s MCP Server', model: 'claude-opus-5-6',
    async prepare(home) {
      await flow(home, '/api/config/config_entries/flow', { handler: 'mcp_server' }, {});
      return {};
    },
    ask: (_, model) => claudeCode(model),
  },
};
