// Picking a card's design through the design server's resolver. Run: node --test embed/test/*.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { anonymousRequest, resolveDesign, servesDesign } from '../ha-card.js';

const SHA = 'a'.repeat(64);
const card = { type: 'gauge', entity: 'sensor.temp', name: 'Temperature' };

function fakeFetch(status, body, seen = []) {
  return async (url, init) => {
    seen.push({ url: String(url), init });
    return {
      ok: status >= 200 && status < 300,
      status,
      json: async () => body,
      text: async () => (typeof body === 'string' ? body : JSON.stringify(body)),
    };
  };
}

test('the resolver picks the design', async () => {
  const seen = [];
  const resolved = await resolveDesign(
    'https://ha.coo.ee/api/cards/resolve',
    card,
    { cardStyle: 'lcd', dark: true },
    fakeFetch(200, { sha256: SHA, exact: false, bindings: { 'card.range': '0 – 100' } }, seen),
  );
  // Only the design: the example's values are not this card's.
  assert.deepEqual(resolved, { sha256: SHA, exact: false });
  assert.equal(seen.length, 1);
  assert.equal(seen[0].init.method, 'POST');
  // A simple request, so a page on any origin needs no preflight.
  assert.equal(seen[0].init.headers['Content-Type'], 'text/plain');
  assert.deepEqual(JSON.parse(seen[0].init.body),
    { card: { type: 'gauge', entity: 'sensor.s0', name: 'text' }, cardStyle: 'lcd', dark: true });
});

test('the request says what the card looks like and not whose it is', () => {
  const states = {
    'sensor.anna_bedroom': { state: '21.4', attributes: { device_class: 'temperature', unit_of_measurement: '°C', friendly_name: 'Anna' } },
    'light.anna_lamp': { state: 'on', attributes: { icon: 'mdi:lamp', brightness: 12, entity_picture: '/api/x?token=y' } },
  };
  const tile = { type: 'tile', entity: 'sensor.anna_bedroom', name: 'Anna', icon: 'mdi:bed', vertical: true, tap_action: { action: 'navigate', navigation_path: '/anna' } };
  assert.deepEqual(anonymousRequest(tile, states), {
    card: { type: 'tile', entity: 'sensor.s0', name: 'text', icon: 'mdi:bed', vertical: true },
    states: { 'sensor.s0': { entity_id: 'sensor.s0', state: '0', attributes: { device_class: 'temperature', unit_of_measurement: '°C' } } },
  });
  const list = { type: 'entities', title: 'Anna', entities: ['light.anna_lamp', { entity: 'sensor.anna_bedroom', name: 'Room' }] };
  const asked = anonymousRequest(list, states);
  assert.deepEqual(asked.card.entities, ['light.s0', { entity: 'sensor.s1', name: 'text' }]);
  assert.deepEqual(asked.states['light.s0'], { entity_id: 'light.s0', state: 'off', attributes: { icon: 'mdi:lamp' } });
  assert.ok(!/anna|21\.4|token/i.test(JSON.stringify(asked)));
  // The card's exact design needs every entity's state: none is sent when one is missing.
  assert.equal('states' in anonymousRequest(list, { 'light.anna_lamp': states['light.anna_lamp'] }), false);
});

test('the answer is cached; a failure is not', async () => {
  const seen = [];
  const ok = fakeFetch(200, { sha256: SHA, bindings: {} }, seen);
  await resolveDesign('https://cache.test/r', card, {}, ok);
  await resolveDesign('https://cache.test/r', card, {}, ok);
  assert.equal(seen.length, 1);
  await resolveDesign('https://cache.test/r', card, { cardStyle: 'lcd' }, ok);
  assert.equal(seen.length, 2, 'another style is another question');

  const failed = [];
  const fail = fakeFetch(500, 'down', failed);
  await assert.rejects(resolveDesign('https://fail.test/r', card, {}, fail));
  await assert.rejects(resolveDesign('https://fail.test/r', card, {}, fail));
  assert.equal(failed.length, 2, 'a failure is asked again');
});

test('no design for the card is an error saying why', async () => {
  await assert.rejects(
    resolveDesign('https://x/api/cards/resolve', card, {}, fakeFetch(404, 'no library design draws this card in classic')),
    /no design for this card: no library design draws this card in classic \(404\)/,
  );
  await assert.rejects(
    resolveDesign('https://y/api/cards/resolve', card, {}, fakeFetch(200, { sha256: 'nope' })),
    /the resolver returned no design/,
  );
});

test('a chosen design goes to the resolver by id, and is its own cache entry', async () => {
  const seen = [];
  const ok = fakeFetch(200, { sha256: SHA, bindings: {} }, seen);
  const printer = { type: 'tile', entity: 'light.printer_chamber' };
  await resolveDesign('https://chosen.test/r', printer, {}, ok);
  await resolveDesign('https://chosen.test/r', printer, { designId: 'user:printer' }, ok);
  await resolveDesign('https://chosen.test/r', printer, { designId: 'user:printer' }, ok);
  assert.equal(seen.length, 2);
  const asked = { type: 'tile', entity: 'light.s0' };
  assert.deepEqual(JSON.parse(seen[0].init.body), { card: asked, cardStyle: 'classic', dark: false });
  assert.deepEqual(JSON.parse(seen[1].init.body), { card: asked, cardStyle: 'classic', dark: false, designId: 'user:printer' });
});

test('an answer that is not the chosen design says so', async () => {
  const ask = (designId, variant) => resolveDesign(`https://chosen.test/${variant}`, card,
    { designId }, fakeFetch(200, { sha256: SHA, key: { variant } }));
  assert.equal((await ask('user:door', 'default')).substituted, true);
  assert.equal((await ask('user:door', 'mine-7ac3e8ce1ed2')).substituted, undefined);
  assert.equal((await ask('pack:garage', 'pack-other')).substituted, true);
  assert.equal((await ask('pack:garage', 'pack-garage')).substituted, undefined);
  // The library's own design, whose key leaves its variant out.
  assert.equal((await ask('user:door', undefined)).substituted, true);
  // A server that doesn't name the key, and the library's own designs, are taken at their word.
  assert.ok(servesDesign('user:door', undefined));
  assert.ok(servesDesign('library:tile', 'default'));
});
