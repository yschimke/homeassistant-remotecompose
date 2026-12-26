// The cards the agent writes adapters for, as their authors release them, and one use of each.
import { createHash } from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import fs from 'node:fs/promises';
import path from 'node:path';

const run = promisify(execFile);
const here = import.meta.dirname;

const github = (repo, tag, file, sha256) => ({ url: `https://github.com/${repo}/releases/download/${tag}/${file}`, sha256 });

export const CARDS = {
  // Its rooms and devices are in its integration. An adapter written by hand is in the repository.
  'house-plan': {
    source: github('Matysh/houseplan-card', 'v2.2.1', 'houseplan.zip',
      '461d5b26ea502768d3397e26c5d587640e146acce333241f6548796f8e119cca'),
    into: 'custom_components/houseplan',
    integration: 'houseplan',
    setup: setUpPlan,
    card: { type: 'custom:houseplan-space-card', space: 'ground' },
    reads: { plan: 'houseplan/config/get', placed: 'houseplan/layout/get' },
    byHand: path.resolve(here, '../../card-designs/src/jvmMain/resources/card-adapters/houseplan-space-card.json'),
  },
  'battery-state': {
    source: github('maxwroc/battery-state-card', 'v4.4.0', 'battery-state-card.js',
      '7a1c8aa2ca4da8a8eb6dd2556500f2e0bc99772207167439032a106a7a4ebc34'),
    into: 'www/community/battery-state-card',
    card: { type: 'custom:battery-state-card', title: 'Batteries',
      entities: ['sensor.outside_humidity', { entity: 'sensor.carbon_monoxide', name: 'Porch' }] },
  },
  bar: {
    source: github('custom-cards/bar-card', '3.2.0', 'bar-card.js',
      '88dfbadb9a9f042aaa91bfc81e74fb919166aee4a615c643ea790346f04ffc9a'),
    into: 'www/community/bar-card',
    card: { type: 'custom:bar-card', title: 'Air', entities: [
      { entity: 'sensor.carbon_dioxide', name: 'CO₂', max: 2000, severity: [
        { from: 0, to: 800, color: '#4caf50' }, { from: 800, to: 1400, color: '#ffc107' }, { from: 1400, to: 2000, color: '#f44336' }] },
      { entity: 'sensor.outside_humidity', name: 'Humidity' }] },
  },
};

/** Puts [card]'s release in the home at [dir], refusing one that isn't the release named here. */
export async function install({ source, into }, dir, cache) {
  const file = path.join(cache, `${source.sha256}-${path.basename(source.url)}`);
  let bytes = await fs.readFile(file).catch(() => null);
  if (!bytes) {
    const answer = await fetch(source.url);
    if (!answer.ok) throw new Error(`${source.url}: ${answer.status}`);
    bytes = Buffer.from(await answer.arrayBuffer());
  }
  const sha256 = createHash('sha256').update(bytes).digest('hex');
  if (sha256 !== source.sha256) throw new Error(`${source.url} is ${sha256}`);
  await fs.mkdir(cache, { recursive: true });
  await fs.writeFile(file, bytes);
  const to = path.join(dir, into);
  await fs.mkdir(to, { recursive: true });
  if (file.endsWith('.zip')) await run('unzip', ['-qo', file, '-d', to]);
  else await fs.writeFile(path.join(to, path.basename(source.url)), bytes);
}

/** Sets House Plan up with plan.json: one floor of five rooms, with ten of the demo devices placed. */
async function setUpPlan(home) {
  let step = await home.rest('/api/config/config_entries/flow', { handler: 'houseplan' });
  if (step.type === 'form') step = await home.rest(`/api/config/config_entries/flow/${step.flow_id}`, {});
  if (step.type !== 'create_entry') throw new Error(`House Plan: ${JSON.stringify(step).slice(0, 300)}`);
  const text = await fs.readFile(path.join(here, 'plan.json'), 'utf8');
  const areas = new Map((await home.ws({ type: 'config/area_registry/list' })).map((area) => [area.name, area.area_id]));
  for (const [, name] of text.matchAll(/"room:([^"]+)"/g)) {
    if (!areas.has(name)) areas.set(name, (await home.ws({ type: 'config/area_registry/create', name })).area_id);
  }
  const devices = new Map((await home.ws({ type: 'config/entity_registry/list' })).map((entry) => [entry.entity_id, entry.device_id]));
  const plan = JSON.parse(text
    .replaceAll(/"room:([^"]+)"/g, (_, name) => JSON.stringify(areas.get(name)))
    .replaceAll(/"device-of:([^"]+)"/g, (_, entity) => JSON.stringify(`device:${devices.get(entity)}`)));
  await home.setRoom('sensor.outside_temperature', areas.get('Bedroom'));
  const { rev } = await home.ws({ type: 'houseplan/config/get' });
  await home.ws({ type: 'houseplan/config/set', config: plan.config, expected_rev: rev, coordinate_api: 1 });
  const placed = await home.ws({ type: 'houseplan/layout/get' });
  await home.ws({ type: 'houseplan/layout/set', layout: plan.layout, expected_rev: placed.rev, coordinate_api: 1 });
}
