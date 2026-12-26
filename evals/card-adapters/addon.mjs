// The Card Designs add-on beside a throwaway home: the design server itself, and a stand-in for the
// Supervisor that the integration finds it through.
import http from 'node:http';
import { spawn } from 'node:child_process';
import fs from 'node:fs/promises';
import path from 'node:path';
import { until } from '../home-agents/home.mjs';

const ADDON = { slug: 'local_card_designs', state: 'started', version: 'eval', ingress_entry: '/api/hassio_ingress/eval' };

/** Starts the design server installed at [app] (`:design-server:installDist`) and its Supervisor. */
export async function startAddon({ app, dir, port, supervisorPort }) {
  await fs.mkdir(path.join(dir, 'library'), { recursive: true });
  await fs.writeFile(path.join(dir, 'library/manifest.json'), JSON.stringify(
    { schema: 1, serial: 1, generatedAtEpochMs: 1000, expiresAtEpochMs: 4102444800000, designs: [] }));
  const child = spawn(path.join(app, 'bin/design-server'), [path.join(dir, 'library')], { stdio: ['ignore', 'pipe', 'pipe'],
    env: { ...process.env, PORT: String(port), HOST: '127.0.0.1', TRUSTED_USER_HEADER: 'X-Remote-User-Name',
      USER_DESIGNS_DIR: path.join(dir, 'designs') } });
  const said = [];
  for (const stream of [child.stdout, child.stderr]) stream.on('data', (chunk) => said.push(chunk));
  const base = `http://127.0.0.1:${port}`;
  try {
    await until('the design server', async () => {
      if (child.exitCode !== null) throw new Error('it stopped');
      return (await fetch(`${base}/api/custom-cards/adapters`, { headers: { 'X-Remote-User-Name': 'eval' } })).ok;
    });
  } catch (failure) {
    child.kill();
    throw new Error(`${failure.message}\n${Buffer.concat(said).toString().slice(-2000)}`);
  }
  const supervisor = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const answer = (status, value) => {
      res.writeHead(status, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify(value));
    };
    const ok = (data) => answer(200, { result: 'ok', data });
    if (req.url === '/addons') return ok({ addons: [ADDON] });
    if (req.url === `/addons/${ADDON.slug}/info`) return ok(ADDON);
    if (req.url === '/ingress/session') return ok({ session: 's'.repeat(128) });
    if (!req.url.startsWith('/ingress/eval/')) return answer(404, { result: 'error', message: 'not here' });
    try {
      const through = await fetch(base + req.url.slice('/ingress/eval'.length), { method: req.method,
        headers: { 'X-Remote-User-Name': 'eval', 'Content-Type': 'application/json' },
        body: req.method === 'GET' ? undefined : Buffer.concat(chunks) });
      res.writeHead(through.status, { 'Content-Type': through.headers.get('content-type') ?? 'text/plain' });
      res.end(Buffer.from(await through.arrayBuffer()));
    } catch (failure) {
      answer(502, { result: 'error', message: String(failure) });
    }
  });
  await new Promise((resolve) => supervisor.listen(supervisorPort, '0.0.0.0', resolve));
  return { stop() { child.kill(); supervisor.close(); } };
}
