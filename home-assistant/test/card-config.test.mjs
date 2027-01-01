import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, copyFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { resolveTap } from '../../embed/ha-card.js';

// Exercise HA's public setConfig contract without loading the browser/player.
const elements = new Map();
globalThis.customElements = { get: (name) => elements.get(name), define: (name, value) => elements.set(name, value) };
globalThis.window = {};
globalThis.document = { baseURI: 'https://ha.test/lovelace/home' };
// No test reaches the network: the default index request fails at once unless a test stubs it.
const fetched = [];
globalThis.fetch = async (url) => { fetched.push(String(url)); return { ok: false }; };
// Reproduce the packaged layout: the integration bundles the shared embed beside its adapter.
const directory = mkdtempSync(join(tmpdir(), 'ha-card-config-'));
let RemoteComposeCard, card;
try {
  copyFileSync(new URL('../../embed/ha-card.js', import.meta.url), join(directory, 'ha-card.js'));
  copyFileSync(new URL('../../custom_components/terrazzo/frontend/remote-compose-card.js', import.meta.url), join(directory, 'remote-compose-card.js'));
  card = await import(pathToFileURL(join(directory, 'remote-compose-card.js')));
  ({ RemoteComposeCard } = card);
} finally {
  rmSync(directory, { recursive: true, force: true });
}

function host() {
  const card = Object.create(RemoteComposeCard.prototype);
  card.attributes = new Map();
  card.setAttribute = (name, value) => card.attributes.set(name, value);
  card.removeAttribute = (name) => card.attributes.delete(name);
  card.setStates = (states) => { card.states = states; };
  return card;
}

const config = { card: { type: 'tile', entity: 'light.kitchen', tap_action: { action: 'toggle' } } };

test('HA configuration forwards a direct URL and clears it when selecting a library design', () => {
  const card = host();
  card.setConfig({ ...config, template_url: '/local/cards/tile.rc' });
  assert.equal(card.attributes.get('template-url'), '/local/cards/tile.rc');
  assert.ok(card.attributes.has('require-host-bindings'));
  assert.deepEqual(JSON.parse(card.attributes.get('card')), config.card);
  const states = { 'light.kitchen': { state: 'on', attributes: {} } };
  card.hass = { states, themes: { darkMode: true } };
  assert.equal(card.states, states);
  assert.equal(card.attributes.get('theme'), 'dark');
  card.setConfig({ ...config, design: 'a'.repeat(64) });
  assert.equal(card.attributes.has('template-url'), false);
  assert.equal(card.attributes.get('design'), 'a'.repeat(64));
  card.setConfig({ ...config, template_url: 'https://templates.test/tile.rc' });
  assert.equal(card.attributes.has('design'), false);
});

test('invalid URL settings fail before changing an existing HA card', () => {
  const card = host();
  card.setConfig(config);
  const previous = card.config;
  for (const template_url of ['', '   ', 42, {}, 'javascript:alert(1)', 'data:text/plain,test', 'https://user:password@templates.test/tile.rc']) {
    assert.throws(() => card.setConfig({ ...config, template_url }), /template_url/);
    assert.equal(card.config, previous);
  }
  assert.throws(() => card.setConfig({ ...config, template_url: '/local/tile.rc', design: 'a'.repeat(64) }), /not both/);
});

test('a watchface card plays a published face without host bindings, square by default', () => {
  const card = host();
  card.setConfig(config);
  assert.ok(card.attributes.has('require-host-bindings'));
  card.setConfig({ card: { type: 'watchface', face: 'aurora' } });
  assert.equal(card.attributes.has('require-host-bindings'), false);
  assert.equal(card.attributes.get('height'), '450');
  card.setConfig({ card: { type: 'watchface', face: 'aurora', size: 300 } });
  assert.equal(card.attributes.get('height'), '300');
  card.setConfig({ card: { type: 'watchface', face: 'aurora' }, height: 200 });
  assert.equal(card.attributes.get('height'), '200');
  for (const face of [undefined, '', '  ', 7]) {
    assert.throws(() => card.setConfig({ card: { type: 'watchface', face } }), /face/);
  }
  for (const size of [0, 63, 1025, 1.5, '300']) {
    assert.throws(() => card.setConfig({ card: { type: 'watchface', face: 'aurora', size } }), /size/);
  }
});

// The card picker (`window.customCards`, `getStubConfig`, `getConfigForm`, `getEntitySuggestion`).
const printerHass = {
  states: { 'light.printer_chamber': { state: 'on', attributes: {} }, 'light.kitchen': { state: 'off', attributes: {} } },
  entities: {
    'light.printer_chamber': { entity_id: 'light.printer_chamber', device_id: 'd1', platform: 'bambu_lab', translation_key: 'chamber_light' },
    'light.kitchen': { entity_id: 'light.kitchen', device_id: 'd2', platform: 'hue' },
    'sensor.no_device': { entity_id: 'sensor.no_device', platform: 'template' },
  },
  devices: {
    d1: { id: 'd1', manufacturer: 'Bambu Lab', model: 'X1 Carbon' },
    d2: { id: 'd2', manufacturer: 'Signify', model: 'LCT015' },
  },
};
const printerIndex = {
  serial: 3,
  designs: [
    { designId: 'user:chamber', cardType: 'tile', device: { integration: 'bambu_lab', model: 'x1*', translationKey: 'chamber_light' }, title: 'Chamber light' },
    { designId: 'user:printer', cardType: 'tile', device: { integration: 'bambu_lab' }, title: 'Bambu printer', domain: 'light' },
    { designId: 'user:printer', cardType: 'tile', device: { manufacturer: 'bambu lab' }, title: 'Bambu printer', domain: 'light' },
    { designId: 'user:printer-graph', cardType: 'history-graph', device: { integration: 'bambu_lab' } },
    { designId: 'user:p1', cardType: 'tile', device: { integration: 'bambu_lab', model: 'P1*' } },
    { designId: 'user:untitled', cardType: 'gauge', device: { manufacturer: 'Bambu Lab' } },
    { designId: 'user:nozzle', cardType: 'tile', device: { integration: 'bambu_lab' }, domain: 'sensor', title: 'Nozzle' },
  ],
};

test('the picker lists the card with a live preview, its documentation and suggestions', () => {
  const entry = globalThis.window.customCards.find((c) => c.type === 'remote-compose-card');
  assert.equal(entry.preview, true);
  assert.match(entry.documentationURL, /^https:\/\/github\.com\/yschimke\/homeassistant-remotecompose\//);
  assert.equal(entry.getEntitySuggestion, card.getEntitySuggestion);
});

test('device facts come from the registries Home Assistant already holds', () => {
  assert.deepEqual(card.deviceInfo(printerHass, 'light.printer_chamber'), {
    integration: 'bambu_lab', manufacturer: 'Bambu Lab', model: 'X1 Carbon', translationKey: 'chamber_light', deviceClass: null,
  });
  assert.deepEqual(card.deviceInfo(printerHass, 'sensor.no_device'), {
    integration: 'template', manufacturer: null, model: null, translationKey: null, deviceClass: null,
  });
  assert.equal(card.deviceInfo(printerHass, 'light.unknown'), null);
  assert.equal(card.deviceInfo({ states: {} }, 'light.kitchen'), null);
});

test('device matching follows DeviceMatch: every set field, without case, a model glob', () => {
  const device = card.deviceInfo(printerHass, 'light.printer_chamber');
  assert.ok(card.deviceMatches({ integration: 'BAMBU_LAB' }, device));
  assert.ok(card.deviceMatches({ model: 'x1*' }, device));
  assert.ok(card.deviceMatches({ model: '*carbon' }, device));
  assert.ok(!card.deviceMatches({ model: 'x1' }, device), 'a model without a wildcard is whole');
  assert.ok(!card.deviceMatches({ model: 'X1 (Carbon' }, device), 'regex characters are literal');
  assert.ok(!card.deviceMatches({ integration: 'bambu_lab', manufacturer: 'Prusa' }, device));
  assert.ok(!card.deviceMatches({}, device), 'an empty match matches nothing');
  assert.ok(!card.deviceMatches({ manufacturer: 'Bambu Lab' }, card.deviceInfo(printerHass, 'sensor.no_device')));
});

test('an entity is offered the designs made for its device, most specific first', () => {
  const suggestions = card.entitySuggestions(printerHass, 'light.printer_chamber', printerIndex);
  assert.deepEqual(suggestions, [
    { config: { type: 'custom:remote-compose-card', card: { type: 'tile', entity: 'light.printer_chamber' }, design_id: 'user:chamber' }, label: 'Chamber light' },
    { config: { type: 'custom:remote-compose-card', card: { type: 'tile', entity: 'light.printer_chamber' }, design_id: 'user:printer' }, label: 'Bambu printer' },
    { config: { type: 'custom:remote-compose-card', card: { type: 'gauge', entity: 'light.printer_chamber' }, design_id: 'user:untitled' }, label: 'Made for this device (gauge)' },
  ]);
  // Each suggestion is a config the card accepts as it is.
  for (const { config } of suggestions) host().setConfig(config);
});

test('a thermostat card takes a thermostat design, and a whole domain\'s pack is never suggested', () => {
  // A device pack for every climate entity is chosen by id (design_id), as find_designs offers it.
  host().setConfig({
    type: 'custom:remote-compose-card',
    card: { type: 'thermostat', entity: 'climate.upstairs' },
    design_id: 'pack:thermostat-controls-skeuomorphic',
  });
  const hass = { states: { 'climate.upstairs': { state: 'heat', attributes: {} } }, entities: {}, devices: {} };
  const index = { designs: [
    { designId: 'pack:thermostat-controls-skeuomorphic', cardType: 'thermostat', domain: 'climate', title: 'Thermostat · Wall unit' },
  ] };
  assert.deepEqual(card.entitySuggestions(hass, 'climate.upstairs', index), []);
  // Without a design it would fall back to the library's thermostat, which needs converter
  // bindings this host doesn't push: Home Assistant's own is drawn, and the editor never offers it.
  assert.ok(!RemoteComposeCard.drawable({ card: { type: 'thermostat', entity: 'climate.upstairs' } }));
  assert.ok(!card.BOUND_CARD_TYPES.includes('thermostat'));
});

test('a model design is listed before a brand design that sets more fields', () => {
  const index = { designs: [
    { designId: 'user:brand', cardType: 'tile', device: { integration: 'bambu_lab', manufacturer: 'Bambu Lab' } },
    { designId: 'user:model', cardType: 'tile', device: { model: 'X1*' } },
    { designId: 'user:role', cardType: 'tile', device: { translationKey: 'chamber_light' } },
  ] };
  const ids = card.entitySuggestions(printerHass, 'light.printer_chamber', index).map((s) => s.config.design_id);
  assert.deepEqual(ids, ['user:model', 'user:brand', 'user:role']);
  assert.ok(card.deviceRank({ integration: 'a', translationKey: 'b' }) > card.deviceRank({ integration: 'a' }));
  assert.equal(card.deviceRank({ model: ' ' }), 0);
});

test('a design for a class (every garage door) is offered on any entity of that class, after device designs', () => {
  const hass = {
    states: {
      'cover.garage': { state: 'closed', attributes: { device_class: 'garage' } },
      'cover.gate': { state: 'closed', attributes: { device_class: 'gate' } },
    },
    entities: {
      'cover.garage': { platform: 'ratgdo', device_id: 'd1' },
      'cover.gate': { platform: 'ratgdo', device_id: 'd1' },
    },
    devices: { d1: { manufacturer: 'Chamberlain', model: 'Security+ 2.0' } },
  };
  const index = { designs: [
    { designId: 'pack:garage-door-controls-skeuomorphic', cardType: 'tile', device: { deviceClass: 'garage' }, domain: 'cover', title: 'Garage door · Wall console' },
    { designId: 'user:ratgdo', cardType: 'tile', device: { integration: 'ratgdo' }, domain: 'cover', title: 'ratgdo' },
  ] };
  assert.equal(card.deviceInfo(hass, 'cover.garage').deviceClass, 'garage');
  const unregistered = { ...hass, entities: {} };
  assert.deepEqual(card.deviceInfo(unregistered, 'cover.garage'),
    { integration: null, manufacturer: null, model: null, translationKey: null, deviceClass: 'garage' });
  assert.deepEqual(card.entitySuggestions(unregistered, 'cover.garage', index).map((s) => s.config.design_id),
    ['pack:garage-door-controls-skeuomorphic']);
  assert.deepEqual(card.entitySuggestions(hass, 'cover.garage', index).map((s) => s.config.design_id),
    ['user:ratgdo', 'pack:garage-door-controls-skeuomorphic']);
  assert.deepEqual(card.entitySuggestions(hass, 'cover.gate', index).map((s) => s.config.design_id), ['user:ratgdo']);
  assert.ok(card.deviceRank({ translationKey: 'door' }) > card.deviceRank({ deviceClass: 'garage' }));
  assert.ok(card.deviceRank({ deviceClass: 'garage' }) > 0);
});

test('an entity with nothing made for its device gets no suggestions', () => {
  assert.deepEqual(card.entitySuggestions(printerHass, 'light.kitchen', printerIndex), []);
  assert.deepEqual(card.entitySuggestions(printerHass, 'sensor.no_device', printerIndex), []);
  assert.deepEqual(card.entitySuggestions(printerHass, 'light.printer_chamber', null), []);
  assert.deepEqual(card.entitySuggestions(printerHass, 'light.printer_chamber', { designs: 'nope' }), []);
  assert.equal(card.getEntitySuggestion(printerHass, 'light.kitchen'), null);
});

test('the device index is fetched once, without credentials, and a failure leaves no suggestions', async () => {
  const seen = [];
  const fetcher = async (url, init) => { seen.push({ url, init }); return { ok: true, json: async () => printerIndex }; };
  const library = 'https://designs.test/designs/v1/';
  assert.deepEqual(await card.loadSuggestionIndex(library, fetcher), printerIndex);
  await card.loadSuggestionIndex(library, fetcher);
  assert.equal(seen.length, 1);
  assert.equal(seen[0].url, 'https://designs.test/designs/v1/suggestions.json');
  assert.deepEqual(seen[0].init, { credentials: 'omit', referrerPolicy: 'no-referrer' });
  const failing = async () => { throw new Error('offline'); };
  assert.equal(await card.loadSuggestionIndex('https://down.test/designs/v1/', failing), null);
  let calls = 0;
  const counting = async () => { calls += 1; throw new Error('offline'); };
  await card.loadSuggestionIndex('https://down.test/designs/v1/', counting);
  assert.equal(calls, 1, 'a failed index is asked for again');
});

test('a new card starts as a tile of an unused entity a tile shows well', () => {
  const stub = RemoteComposeCard.getStubConfig(printerHass, ['sensor.no_device', 'light.kitchen'], []);
  assert.deepEqual(stub, { card: { type: 'tile', entity: 'light.kitchen' } });
  assert.equal(card.stubEntity({ states: {} }, [], ['switch.fan']), 'switch.fan');
  assert.equal(card.stubEntity({ states: { 'sensor.t': {} } }), 'sensor.t');
  assert.equal(card.stubEntity(undefined), 'sun.sun');
  host().setConfig(stub);
});

test('the visual editor edits the HA card and its style, and leaves other cards to YAML', () => {
  const form = RemoteComposeCard.getConfigForm();
  assert.equal(form.schema[0].name, 'card');
  assert.deepEqual(form.schema[0].schema.map((f) => f.name), ['type', 'entity', 'name']);
  assert.ok(form.schema[1].selector.select.options.some((o) => o.value === 'lcd'));
  form.assertConfig({ card: { type: 'gauge', entity: 'sensor.t' }, design_id: 'library:gauge' });
  assert.throws(() => form.assertConfig({ card: { type: 'watchface', face: 'aurora' } }), /YAML/);
  assert.throws(() => form.assertConfig({ ...config, template_url: '/local/a.rc' }), /YAML/);
});

test('a card set to a design sends its id to the resolver, and only on its own', () => {
  const element = host();
  element.setConfig({ ...config, design_id: 'user:chamber' });
  assert.equal(element.attributes.get('design-id'), 'user:chamber');
  element.setConfig(config);
  assert.equal(element.attributes.has('design-id'), false);
  for (const design_id of ['', ' ', 7, 'a\nb', 'x'.repeat(257)]) {
    assert.throws(() => element.setConfig({ ...config, design_id }), /design_id/);
  }
  assert.throws(() => element.setConfig({ ...config, design_id: 'library:tile', design: 'a'.repeat(64) }), /not more than one/);
  assert.throws(() => element.setConfig({ ...config, design_id: 'library:tile', template_url: '/local/a.rc' }), /not more than one/);
});

test('a design made for another domain of the same device is not offered', () => {
  const hass = structuredClone(printerHass);
  hass.entities['sensor.printer_nozzle'] = { entity_id: 'sensor.printer_nozzle', device_id: 'd1', platform: 'bambu_lab' };
  const ids = card.entitySuggestions(hass, 'sensor.printer_nozzle', printerIndex).map((s) => s.config.design_id);
  assert.deepEqual(ids, ['user:untitled', 'user:nozzle']);
  assert.ok(!card.entitySuggestions(printerHass, 'light.printer_chamber', printerIndex)
    .some((s) => s.config.design_id === 'user:nozzle'));
});

test('an administrator page fetches the index ahead of the picker; no other page does', async () => {
  const root = (user) => ({ querySelector: (tag) => (tag === 'home-assistant' ? { hass: { user } } : null) });
  // Let any earlier test's failed request settle and be forgotten.
  await new Promise((resolve) => setTimeout(resolve, 0));
  fetched.length = 0;
  card.preloadForEditors(root({ is_admin: false }));
  card.preloadForEditors(root(undefined));
  card.preloadForEditors({ querySelector: () => { throw new Error('no DOM'); } });
  assert.equal(fetched.length, 0);
  card.preloadForEditors(root({ is_admin: true }));
  assert.deepEqual(fetched, ['https://ha.coo.ee/designs/v1/suggestions.json']);
});

test('Home Assistant\'s own unit system reaches a design\'s recipe, so a °F thermostat reads °F', () => {
  const card = host();
  card.setConfig({ card: { type: 'tile', entity: 'climate.den' } });
  assert.deepEqual(card.hostValues, {});
  card.hass = { states: {}, themes: {}, config: { unit_system: { temperature: '°F' } } };
  assert.deepEqual(card.hostValues, { temperature_unit: '°F' });
  card.setConfig({ card: { type: 'tile', entity: 'climate.den' }, card_style: 'braun' });
  assert.deepEqual(card.hostValues, { temperature_unit: '°F' });
});

test('an entity action runs on the card\'s own entity, never on the tap action\'s target', async () => {
  const card = host();
  card.hasAttribute = (name) => card.attributes.has(name);
  const calls = [];
  card.setConfig({
    card: { type: 'tile', entity: 'cover.my_garage', tap_action: { action: 'toggle', target: { entity_id: 'cover.other' } } },
  });
  card.hass = { states: {}, themes: {}, user: { id: 'u' }, callService: async (...args) => calls.push(args) };
  await card.tap({
    kind: 'CallService', domain: 'cover', service: 'close_cover', entityId: 'cover.my_garage', serviceData: {}, entityAction: true,
  });
  await card.tap({ kind: 'Toggle', entityId: 'cover.my_garage' });
  assert.deepEqual(calls, [
    ['cover', 'close_cover', {}, { entity_id: 'cover.my_garage' }],
    // The card's own tap keeps its configured target.
    ['homeassistant', 'toggle', {}, { entity_id: 'cover.other' }],
  ]);
});

test("a thermostat's + stays on its own entity, and asks what its tap asks", async () => {
  const card = host();
  card.hasAttribute = (name) => card.attributes.has(name);
  const calls = [];
  const asked = [];
  const before = globalThis.window;
  globalThis.window = { ...before, confirm: (text) => { asked.push(text); return true; } };
  try {
    const states = { 'climate.hall': { state: 'heat', attributes: { temperature: 23 } } };
    const hall = {
      type: 'thermostat', entity: 'climate.hall',
      tap_action: {
        action: 'perform-action', perform_action: 'climate.turn_off', target: { entity_id: 'climate.bedroom' },
        confirmation: { text: 'Sure?' },
      },
    };
    const plus = (slot) => JSON.stringify({
      type: 'ee.schimke.ha.rc.components.HaAction.CallService', domain: 'climate', service: 'set_temperature',
      entityId: slot, serviceData: { temperature: 20.5 },
    });
    card.hass = { states, themes: {}, user: { id: 'u' }, callService: async (...args) => calls.push(args) };
    for (const [config, slot] of [
      [hall, 'climate.s0'],
      [{ type: 'vertical-stack', cards: [{ type: 'tile', entity: 'light.a' }, hall] }, 'climate.s1'],
    ]) {
      card.setConfig({ card: config });
      await card.tap(resolveTap(card.config.card, plus(slot), states));
    }
    const step = ['climate', 'set_temperature', { temperature: 23.5 }, { entity_id: 'climate.hall' }];
    assert.deepEqual(calls, [step, step]);
    assert.deepEqual(asked, ['Sure?', 'Sure?']);
  } finally {
    globalThis.window = before;
  }
});

test("a set point still waiting its turn is never sent from the next person's account", async () => {
  const card = host();
  card.hasAttribute = (name) => card.attributes.has(name);
  Object.assign(card, { render() {}, stop() {}, start() {}, inputDrafts: new Map() });
  card.forgetSetPoints();
  const states = { 'climate.hall': { state: 'heat', attributes: { temperature: 22 } } };
  const calls = [];
  let answer;
  const person = (id) => ({
    states, themes: {}, user: { id },
    callService: (domain, service, data) => { calls.push([id, data.temperature]); return new Promise((resolve) => { answer = resolve; }); },
  });
  const to = (temperature) => ({
    kind: 'CallService', domain: 'climate', service: 'set_temperature', entityId: 'climate.hall', serviceData: { temperature }, entityAction: true,
  });
  card.setConfig({ card: { type: 'thermostat', entity: 'climate.hall' } });
  card.hass = person('first');
  const tapped = card.tap(to(22.5));
  await card.tap(to(23));
  card.hass = person('second');
  answer();
  await tapped;
  assert.deepEqual(calls, [['first', 22.5]]);
  assert.equal(card.states['climate.hall'].attributes.temperature, 22);
});

test("a row's own confirmation is asked, and the card's for everything else", async () => {
  const card = host();
  card.hasAttribute = (name) => card.attributes.has(name);
  const calls = [];
  const asked = [];
  const before = globalThis.window;
  globalThis.window = { ...before, confirm: (text) => { asked.push(text); return false; } };
  try {
    const row = { entity: 'cover.garage', tap_action: { action: 'toggle', confirmation: { text: 'Open it?' } } };
    card.setConfig({ card: { type: 'entities', entities: ['light.hall', row] } });
    card.hass = { states: {}, themes: {}, user: { id: 'u' }, callService: async (...args) => calls.push(args) };
    const slot = (entityId) => JSON.stringify({ type: 'ee.schimke.ha.rc.components.HaAction.Toggle', entityId });
    await card.tap(resolveTap(card.config.card, slot('cover.s1')));
    assert.deepEqual(asked, ['Open it?']);
    assert.deepEqual(calls, []);
    await card.tap(resolveTap(card.config.card, slot('light.s0')));
    assert.equal(asked.length, 1);
    assert.equal(calls.length, 1);
    row.tap_action.confirmation.exemptions = [{ user: 'u' }];
    card.setConfig({ card: { type: 'entities', entities: ['light.hall', row] } });
    await card.tap(resolveTap(card.config.card, slot('cover.s1')));
    assert.equal(calls.length, 2);
  } finally {
    globalThis.window = before;
  }
});

test('bindings, actions, device_id, and hass.entities are validated and forwarded to ha-card', () => {
  const el = host();
  const bindings = {
    sensor_operation_state: 'sensor.dw_state',
    sensor_remaining_program_time: { entity: 'sensor.dw_remaining', format: 'hhmm', fallback: '--:--' },
  };
  const actions = {
    start: 'button.dw_start',
    eco_50: { service: 'home_connect.start_program', data: { program: 'Eco50' } },
  };
  el.setConfig({
    card: { type: 'tile', entity: 'sensor.dw_state' },
    design_id: 'pack:bosch-dishwasher',
    device_id: 'dev_dw1',
    bindings,
    actions,
  });
  assert.equal(el.attributes.get('device-id'), 'dev_dw1');
  assert.deepEqual(JSON.parse(el.attributes.get('bindings')), bindings);
  assert.deepEqual(JSON.parse(el.attributes.get('actions')), actions);

  const entities = { 'sensor.dw_state': { entity_id: 'sensor.dw_state', device_id: 'dev_dw1' } };
  el.hass = { states: {}, entities, themes: {} };
  assert.equal(el.entityRegistry, entities);

  // Explicit unmapping values ("", null, false, "none") are allowed in actions to hide buttons.
  const disabledActions = { start: 'button.dw_start', cancel: '', rinse: null, boost: false, mute: 'none' };
  el.setConfig({
    card: { type: 'tile', entity: 'sensor.dw_state' },
    design_id: 'pack:bosch-dishwasher',
    actions: disabledActions,
  });
  assert.deepEqual(JSON.parse(el.attributes.get('actions')), disabledActions);

  // Invalid values fail before changing existing config.
  const previous = el.config;
  for (const bad of ['', '   ', 42]) {
    assert.throws(() => el.setConfig({ ...config, device_id: bad }), /device_id/);
    assert.equal(el.config, previous);
  }
  for (const bad of ['nope', [], { a: '' }, { a: 123 }]) {
    assert.throws(() => el.setConfig({ ...config, bindings: bad }), /bindings/);
    assert.equal(el.config, previous);
  }
  for (const bad of ['nope', [], { a: 123 }, { a: true }]) {
    assert.throws(() => el.setConfig({ ...config, actions: bad }), /actions/);
    assert.equal(el.config, previous);
  }

  // Cards with custom bindings or actions are edited in YAML.
  const form = RemoteComposeCard.getConfigForm();
  assert.throws(() => form.assertConfig({ card: { type: 'tile', entity: 'sensor.dw_state' }, bindings }), /YAML/);
  assert.throws(() => form.assertConfig({ card: { type: 'tile', entity: 'sensor.dw_state' }, actions }), /YAML/);
});

// Private designs (`user:`), read through Home Assistant, and Home Assistant's own card as the fallback.
const SHA = (n) => String(n).repeat(64);
const garageKey = (theme, more = {}) => ({
  cardType: 'tile', surface: 'mobile-app', rcApiLevel: 8, variant: 'mine-1',
  shape: 'device_class=garage;domain=cover;state_icon=garage', theme, ...more,
});
const garage = { type: 'tile', entity: 'cover.garage' };
const garageHass = (state = 'closed') => ({
  states: { 'cover.garage': { state, attributes: { device_class: 'garage' } }, 'cover.blind': { state, attributes: { device_class: 'blind' } } },
  entities: {}, devices: {}, themes: {}, user: { id: 'u', is_admin: true },
});

test('a person\'s own design is taken in the card\'s style and mode, else in the default palette', () => {
  const entries = [
    { designId: 'user:door', sha256: SHA(1), key: garageKey('baked:TerrazzoKiosk:light') },
    { designId: 'user:door', sha256: SHA(2), key: garageKey('baked:Material3:dark') },
    { designId: 'user:door', sha256: SHA(3), key: garageKey('baked:Material3:light') },
    { designId: 'user:other', sha256: SHA(4), key: garageKey('style:home-assistant:light') },
    { designId: 'user:door', sha256: SHA(5), key: garageKey('baked:Material3:light', { surface: 'wear-widget', container: 'small' }) },
  ];
  const pick = (choice, of = garage, hass = garageHass(), list = entries) =>
    card.ownDesignEntry(list, 'user:door', of, hass, choice)?.sha256;
  const light = { cardStyle: 'home-assistant', dark: false };
  assert.equal(pick(light), SHA(3));
  assert.equal(pick({ ...light, dark: true }), SHA(2));
  // It was published while the door was closed, and draws an open one too.
  assert.equal(pick(light, garage, garageHass('open')), SHA(3));
  const styled = { designId: 'user:door', sha256: SHA(6), key: garageKey('style:home-assistant:light') };
  assert.equal(pick(light, garage, garageHass(), [...entries, styled]), SHA(6));
  // Not a blind, not a light, and not a revoked design.
  assert.equal(pick(light, { type: 'tile', entity: 'cover.blind' }), undefined);
  assert.equal(pick(light, { type: 'tile', entity: 'light.kitchen' }), undefined);
  assert.equal(pick(light, garage, garageHass(), entries.map((e) => ({ ...e, revoked: true }))), undefined);
  // Any single-entity card without designs of its own is drawn by a tile's; a gauge has its own.
  assert.equal(pick(light, { ...garage, type: 'custom:door-card' }), SHA(3));
  assert.equal(pick(light, { ...garage, type: 'gauge' }), undefined);
});

/** A Home Assistant that serves [lists] (base path → designs) and every blob as [bytes]. */
function homeServer(bytes, lists, { addon = false, user = 'u' } = {}) {
  const asked = [];
  return {
    ...garageHass(), user: { id: user, is_admin: true }, asked,
    callWS: async () => ({ available: addon }),
    fetchWithAuth: async (path) => {
      asked.push(path);
      if (path.includes('/blobs/')) return { ok: true, arrayBuffer: async () => bytes };
      const designs = lists[path.replace('manifest.json', '')];
      return Array.isArray(designs) ? { ok: true, json: async () => ({ designs }) }
        : { ok: false, status: 409, json: async () => ({ code: 'not_linked', message: designs }) };
    },
  };
}

test('a private design comes through Home Assistant with the person\'s session, checked against its hash', async () => {
  const bytes = new TextEncoder().encode('a document').buffer;
  const sha256 = [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].map((b) => b.toString(16).padStart(2, '0')).join('');
  const listed = [{ designId: 'user:door', sha256, key: garageKey('baked:Material3:light') }];
  const choice = { cardStyle: 'home-assistant', dark: false };
  const account = '/api/terrazzo/account-designs/';
  const addon = '/api/terrazzo/designs/designs/v1/';

  const linked = homeServer(bytes, { [account]: listed }, { user: 'linked' });
  assert.equal(await card.loadHomeDesign(linked, 'user:door', garage, choice), bytes);
  assert.deepEqual(linked.asked, [`${account}manifest.json`, `${account}blobs/${sha256}.rc`]);
  await card.loadHomeDesign(linked, 'user:door', garage, choice);
  assert.equal(linked.asked.filter((path) => path.endsWith('manifest.json')).length, 1, 'one list for a page of cards');

  // The add-on's designs come first, as in the app, and the account's are still asked for.
  const both = homeServer(bytes, { [addon]: [], [account]: listed }, { addon: true, user: 'both' });
  assert.equal(await card.loadHomeDesign(both, 'user:door', garage, choice), bytes);
  assert.equal(both.asked[0], `${addon}manifest.json`);

  const problems = [];
  const unlinked = homeServer(bytes, { [account]: 'Sign in on your phone' }, { user: 'unlinked' });
  assert.equal(await card.loadHomeDesign(unlinked, 'user:door', garage, choice, problems), null);
  assert.deepEqual(problems, ['Sign in on your phone']);

  const tampered = homeServer(new ArrayBuffer(4), { [account]: listed }, { user: 'tampered' });
  assert.equal(await card.loadHomeDesign(tampered, 'user:door', garage, choice, problems), null);
  assert.match(problems.at(-1), /do not match/);
});

/** A card element without a browser: its attributes, status and what would be in its shadow root. */
function element(config, hass) {
  const el = host();
  el.generation = 0;
  el.hasAttribute = (name) => el.attributes.has(name);
  el.getAttribute = (name) => el.attributes.get(name) ?? null;
  el.dataset = {};
  el.statusLine = { textContent: '' };
  el.canvas = { parentElement: { style: {} }, style: {} };
  el.shadow = [];
  Object.defineProperty(el, 'shadowRoot', { value: { insertBefore: (child) => el.shadow.push(child) } });
  el.stop = () => { el.generation++; };
  el.dispatchEvent = () => true;
  el.setConfig(config);
  if (hass) el.hass = hass;
  return el;
}

/** Home Assistant's card helpers, recording each card made. */
function cardHelpers(made) {
  globalThis.window.loadCardHelpers = async () => ({
    createCardElement: (config) => {
      const own = {
        config, listeners: {}, addEventListener: (type, run) => { own.listeners[type] = run; },
        remove: () => { own.removed = true; }, getGridOptions: () => ({ columns: 6, rows: 1 }),
      };
      made.push(own);
      return own;
    },
  });
}

test('a card no design can draw is Home Assistant\'s own, live, not an error', async () => {
  const made = [];
  cardHelpers(made);
  const hass = garageHass();
  const el = element({ card: { type: 'weather-forecast', entity: 'weather.home' } }, hass);
  await el.start();
  assert.deepEqual(made.map((own) => own.config), [{ type: 'weather-forecast', entity: 'weather.home' }]);
  assert.deepEqual(el.shadow, made);
  assert.equal(el.dataset.status, 'home-assistant');
  assert.equal(el.statusLine.textContent, '', 'nothing was chosen, so there is nothing to explain');
  assert.equal(made[0].hass, hass);
  const next = garageHass('open');
  el.hass = next;
  assert.equal(made[0].hass, next);
  assert.deepEqual(el.getGridOptions(), { columns: 6, rows: 1 });
  // Its code arrived late: Home Assistant asks for the card to be made again.
  made[0].listeners['ll-rebuild']({ stopPropagation() {} });
  await new Promise((resolve) => setTimeout(resolve));
  assert.ok(made[0].removed);
  assert.equal(made.length, 2);
});

test('a chosen design that is missing leaves Home Assistant\'s card, and tells an administrator why', async () => {
  const made = [];
  cardHelpers(made);
  const asked = [];
  const answer = globalThis.fetch;
  // The library doesn't have it, and draws the card with its own tile instead.
  globalThis.fetch = async (url, init) => {
    asked.push(JSON.parse(init.body).cardStyle);
    return { ok: true, json: async () => ({ sha256: SHA(9), key: { variant: 'default' } }) };
  };
  try {
    const config = { card: garage, design_id: 'user:door' };
    const unlinked = (is_admin, user) => {
      const hass = homeServer(null, { '/api/terrazzo/account-designs/': 'Sign in on your phone' }, { user });
      hass.user.is_admin = is_admin;
      return hass;
    };
    const el = element(config, unlinked(true, 'admin'));
    await el.start();
    await new Promise((resolve) => setTimeout(resolve));
    assert.deepEqual(asked, ['home-assistant', 'classic'], 'published in the app\'s palettes alone, it is still drawn');
    assert.deepEqual(made.map((own) => own.config), [garage]);
    const note = "This is Home Assistant's own card. Your chosen design couldn't be shown: Sign in on your phone";
    assert.equal(el.statusLine.textContent, note);
    assert.deepEqual(el.getGridOptions(), { columns: 6, rows: 'auto' }, 'room for the note below the card');
    // A height someone set leaves no room, so the note is the card's tooltip.
    const fixed = element({ ...config, grid_options: { rows: 1 } }, unlinked(true, 'fixed'));
    await fixed.start();
    await new Promise((resolve) => setTimeout(resolve));
    assert.equal(fixed.statusLine.textContent, '');
    assert.equal(made.at(-1).title, note);
    made.pop();
    asked.length = 0;
    const other = element(config, unlinked(false, 'someone'));
    await other.start();
    await new Promise((resolve) => setTimeout(resolve));
    assert.equal(other.statusLine.textContent, '');
    // Before Home Assistant has said who is asking, nothing is drawn and nothing fails.
    const early = element(config);
    await early.start();
    assert.equal(made.length, 2);
    assert.equal(early.awaitsHass, true);
  } finally {
    globalThis.fetch = answer;
  }
});

test('a card that names no style matches Home Assistant\'s own cards', () => {
  const el = host();
  el.setConfig(config);
  assert.equal(el.attributes.get('card-style'), 'home-assistant');
  el.setConfig({ ...config, card_style: 'classic' });
  assert.equal(el.attributes.get('card-style'), 'classic');
});

test('only the Home Assistant style follows the theme, and re-reads it when the theme changes', () => {
  const card = host();
  card.getAttribute = (name) => card.attributes.get(name) ?? null;
  card.isConnected = true;
  const pushed = [];
  card.setThemeColors = (read) => { card.themeColor = read; pushed.push(read === null ? null : read('--primary-color')); };
  globalThis.requestAnimationFrame = () => 1;
  globalThis.cancelAnimationFrame = () => {};
  globalThis.getComputedStyle = () => ({ getPropertyValue: () => '' });
  try {
    const themes = { darkMode: false };
    card.setConfig({ ...config, card_style: 'home-assistant' });
    assert.equal(pushed.length, 1);
    card.hass = { states: {}, themes };
    assert.equal(pushed.length, 2);
    card.hass = { states: {}, themes };
    assert.equal(pushed.length, 2, 'a state change alone reads nothing');
    card.hass = { states: {}, themes, selectedTheme: { theme: 'Sand' } };
    assert.equal(pushed.length, 3);
    card.setConfig({ ...config, card_style: 'braun' });
    assert.equal(pushed.at(-1), null, 'its own colours again');
  } finally {
    delete globalThis.requestAnimationFrame;
    delete globalThis.cancelAnimationFrame;
    delete globalThis.getComputedStyle;
  }
});
