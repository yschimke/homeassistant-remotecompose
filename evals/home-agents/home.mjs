// A throwaway Home Assistant for one trial: a container with demo devices, signed in as its owner.
// Never point this at a real home: the agents under test switch what they find.
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import fs from 'node:fs/promises';
import path from 'node:path';

const run = promisify(execFile);
export const IMAGE = process.env.HA_IMAGE || 'ghcr.io/home-assistant/home-assistant:stable';
// How the container reaches the recorder on this machine: the Docker bridge's gateway.
export const HOST_FROM_CONTAINER = process.env.HA_TEST_HOST || '172.17.0.1';
const USERNAME = 'eval';
const PASSWORD = 'throwaway-home-only';
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export async function until(what, check, { tries = 120, every = 500 } = {}) {
  let last;
  for (let i = 0; i < tries; i++) {
    try {
      const value = await check();
      if (value) return value;
    } catch (failure) {
      last = failure;
    }
    await sleep(every);
  }
  throw new Error(`Gave up waiting for ${what}${last ? `: ${last.message}` : ''}`);
}

export class Home {
  constructor(name, port, dir) {
    Object.assign(this, { name, port, dir, base: `http://127.0.0.1:${port}`, token: null, next: 1, pending: new Map() });
  }

  async start({ anthropicBaseUrl, variables = {} } = {}) {
    const env = Object.entries({ ...(anthropicBaseUrl ? { ANTHROPIC_BASE_URL: anthropicBaseUrl } : {}), ...variables })
      .flatMap(([name, value]) => ['-e', `${name}=${value}`]);
    await run('docker', ['run', '-d', '--name', this.name, '-p', `127.0.0.1:${this.port}:8123`, ...env,
      '-v', `${this.dir}:/config`, IMAGE]);
    await until('Home Assistant to answer', async () => (await fetch(`${this.base}/manifest.json`)).ok);
  }

  async stop() {
    this.socket?.close();
    await run('docker', ['stop', '-t', '20', this.name]).catch(() => {});
    await run('docker', ['rm', '-f', this.name]).catch(() => {});
    // The container wrote its files as root, which only root could copy or delete.
    const [user, group] = [process.getuid(), process.getgid()];
    if (user !== 0) await run('docker', ['run', '--rm', '--entrypoint', 'chown', '-v', `${this.dir}:/config`, IMAGE, '-R', `${user}:${group}`, '/config']);
  }

  async logs() {
    const { stdout, stderr } = await run('docker', ['logs', this.name], { maxBuffer: 1 << 26 });
    return stdout + stderr;
  }

  /** Onboards a new home (the first start of the template) and signs in. */
  async onboard() {
    const client_id = `${this.base}/`;
    const post = async (url, body, headers = {}) => (await fetch(`${this.base}${url}`, {
      method: 'POST', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify(body) })).json();
    await until('onboarding', async () => (await fetch(`${this.base}/api/onboarding`)).ok);
    const { auth_code } = await post('/api/onboarding/users',
      { client_id, name: 'Sam', username: USERNAME, password: PASSWORD, language: 'en' });
    const { access_token } = await (await fetch(`${this.base}/auth/token`, {
      method: 'POST', body: new URLSearchParams({ client_id, code: auth_code, grant_type: 'authorization_code' }) })).json();
    const headers = { Authorization: `Bearer ${access_token}` };
    for (const step of ['core_config', 'analytics']) await fetch(`${this.base}/api/onboarding/${step}`, { method: 'POST', headers });
    await post('/api/onboarding/integration', { client_id, redirect_uri: client_id }, headers);
    await this.connect(access_token);
    this.token = await this.ws({ type: 'auth/long_lived_access_token', client_name: 'eval', lifespan: 30 });
    return this.token;
  }

  async connect(token) {
    this.token = token;
    const socket = new WebSocket(`${this.base.replace('http', 'ws')}/api/websocket`);
    this.socket = socket;
    await new Promise((resolve, reject) => {
      socket.onmessage = (event) => {
        const messages = [JSON.parse(event.data)].flat();
        for (const message of messages) {
          if (message.type === 'auth_required') socket.send(JSON.stringify({ type: 'auth', access_token: token }));
          else if (message.type === 'auth_ok') resolve();
          else if (message.type === 'auth_invalid') reject(new Error('Home Assistant refused the token'));
          else if (message.type === 'result') this.pending.get(message.id)?.(message);
        }
      };
      socket.onerror = () => reject(new Error('No websocket'));
    });
  }

  /** A websocket command's result; throws what Home Assistant refused it with. */
  ws(command, timeout = 60_000) {
    const id = this.next++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`${command.type} timed out`));
      }, timeout);
      this.pending.set(id, (message) => {
        clearTimeout(timer);
        this.pending.delete(id);
        if (message.success) resolve(message.result);
        else reject(new Error(`${command.type}: ${message.error.message}`));
      });
      this.socket.send(JSON.stringify({ ...command, id }));
    });
  }

  async rest(url, body, method = body === undefined ? 'GET' : 'POST') {
    const response = await fetch(`${this.base}${url}`, {
      method, headers: { Authorization: `Bearer ${this.token}`, 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body) });
    const text = await response.text();
    if (!response.ok) throw new Error(`${method} ${url}: ${response.status} ${text.slice(0, 300)}`);
    return text ? JSON.parse(text) : null;
  }

  call(domain, service, data = {}) {
    return this.ws({ type: 'call_service', domain, service, service_data: data });
  }

  async states() {
    return new Map((await this.ws({ type: 'get_states' })).map((state) => [state.entity_id, state]));
  }

  async state(entityId) {
    return (await this.states()).get(entityId);
  }

  /** Puts an entity in a room, on its device when the device is what has a name. */
  async setRoom(entityId, area_id) {
    const { device_id } = await this.ws({ type: 'config/entity_registry/get', entity_id: entityId });
    if (device_id) await this.ws({ type: 'config/device_registry/update', device_id, area_id });
    else await this.ws({ type: 'config/entity_registry/update', entity_id: entityId, area_id });
  }

  saved(urlPath) {
    return this.ws({ type: 'lovelace/config', url_path: urlPath, force: true });
  }

  dashboards() {
    return this.ws({ type: 'lovelace/dashboards/list' });
  }

  /** Every edit session in the home with its drafts: those on [paths], and new dashboards'. */
  async sessions(paths) {
    const listed = [];
    for (const path of paths) {
      listed.push(...(await this.ws({ type: 'terrazzo/edit/list', url_path: path, include_closed: true })).sessions);
    }
    listed.push(...(await this.ws({ type: 'terrazzo/edit/list', new_dashboards: true })).sessions);
    const ids = [...new Set(listed.map((session) => session.session_id))];
    return Promise.all(ids.map(async (session_id) => (await this.ws({ type: 'terrazzo/edit/get', session_id })).session));
  }
}

/** Copies a stopped home. */
export async function copyDir(from, to) {
  await fs.mkdir(path.dirname(to), { recursive: true });
  await run('cp', ['-a', from, to]);
}
