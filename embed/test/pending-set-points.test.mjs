// The set points a card shows before Home Assistant reports them, as the app's PendingSetPointsTest.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HaCardElement, PendingSetPoints } from '../ha-card.js';

const ID = 'climate.hall';
const at = (temperature) => ({ [ID]: { state: 'heat', attributes: { temperature, hvac_action: 'idle' } } });
const call = (temperature, more = {}, target = { entity_id: ID }) => ({
  domain: 'climate', service: 'set_temperature', service_data: { temperature, ...more }, target,
});
const settled = () => new Promise((resolve) => setImmediate(resolve));

function thermostat(temperature) {
  const given = [];
  const setPoints = new PendingSetPoints(() => {}, (entityId) => given.push(entityId));
  const home = {
    setPoints, given, sent: [], states: at(temperature),
    report(value) { home.states = at(value); setPoints.observe(home.states); },
    shown: () => setPoints.applyTo(home.states)[ID].attributes.temperature,
    /** Asks for [value]; `answer()` or `refuse()` is Home Assistant's reply to the oldest call. */
    ask(value) {
      return setPoints.submit(call(value), () => new Promise((resolve, reject) => {
        home.sent.push(value);
        home.answer = async () => { resolve(); await settled(); };
        home.refuse = async () => { reject(new Error('rate limited')); await settled(); };
      }));
    },
  };
  setPoints.observe(home.states);
  return home;
}

test('a set point shows on the tap, and until Home Assistant reports it', async () => {
  const home = thermostat(22);
  home.ask(22.5);
  assert.equal(home.shown(), 22.5);
  assert.equal(home.states[ID].attributes.temperature, 22, "Home Assistant's own state is untouched");
  await home.answer();
  home.report(22);
  assert.equal(home.shown(), 22.5, 'an unrelated update still has the old target');
  home.report(22.5);
  home.report(19);
  assert.equal(home.shown(), 19, 'once reported, a change made elsewhere shows');
});

test('quick taps add up, and only the newest waits its turn', async () => {
  const home = thermostat(22);
  home.ask(22.5);
  home.ask(23);
  home.ask(23.5);
  assert.equal(home.shown(), 23.5);
  assert.deepEqual(home.sent, [22.5]);
  await home.answer();
  assert.deepEqual(home.sent, [22.5, 23.5]);
  home.report(22.5);
  assert.equal(home.shown(), 23.5, 'the report of an earlier tap moves nothing back');
  await home.answer();
  home.report(23.5);
  home.report(20);
  assert.equal(home.shown(), 20);
});

test('a refused set point goes back, and says why', async () => {
  const home = thermostat(22);
  const asked = home.ask(22.5);
  home.ask(23);
  const failed = assert.rejects(asked, /rate limited/);
  await home.refuse();
  await failed;
  assert.equal(home.shown(), 22);
  assert.deepEqual(home.sent, [22.5], 'nothing that waited behind it is sent');
});

test('one never reported is given up after a while', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const home = thermostat(22);
  home.ask(22.5);
  await home.answer();
  t.mock.timers.tick(29_999);
  assert.equal(home.shown(), 22.5);
  t.mock.timers.tick(1);
  assert.equal(home.shown(), 22);
  assert.deepEqual(home.given, [ID]);
});

test('one that left the device where it was is let go without a complaint', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const home = thermostat(22);
  home.ask(22.5);
  await home.answer();
  home.ask(22);
  await home.answer();
  t.mock.timers.tick(30_000);
  assert.deepEqual(home.given, []);
  home.report(21);
  assert.equal(home.shown(), 21);
});

test('a set point that is already there is not held, so a change made elsewhere shows', () => {
  const home = thermostat(35);
  assert.equal(home.ask(35), null, 'the caller just sends it');
  home.report(22);
  assert.equal(home.shown(), 22);
});

/** An embedded card with one call on its way and another waiting behind it. */
function embedded() {
  const card = Object.create(HaCardElement.prototype);
  const sent = [];
  Object.assign(card, { isConnected: true, render() {}, start() {}, setStatus() {}, hasAttribute: () => false });
  card.forgetSetPoints();
  card.states = at(22);
  const ask = (value) => card.sendCall(call(value), () => new Promise((resolve) => { sent.push(value); card.answer = resolve; }));
  const asked = ask(22.5);
  ask(23);
  return { card, sent, asked };
}

test('an embedded card pointed at another Home Assistant sends and shows nothing it was asked before', async () => {
  const { card, sent, asked } = embedded();
  card.attributeChangedCallback('theme', 'light', 'dark');
  assert.equal(card.states[ID].attributes.temperature, 23, 'another attribute leaves it');
  card.attributeChangedCallback('hass', 'https://one.test', 'https://two.test');
  card.answer();
  await asked;
  assert.deepEqual(sent, [22.5]);
  assert.equal(card.states[ID].attributes.temperature, 22);
});

test('nor does one whose viewer signed out', async () => {
  const { card, sent, asked } = embedded();
  card.getAttribute = () => 'https://signed-out.test';
  const { localStorage, sessionStorage, location } = globalThis;
  const empty = { getItem: () => null, setItem() {}, removeItem() {} };
  Object.assign(globalThis, { localStorage: empty, sessionStorage: empty, location: new URL('https://page.test/') });
  try {
    await card.connectHass({ type: 'thermostat', entity: ID }, () => true);
  } finally {
    Object.assign(globalThis, { localStorage, sessionStorage, location });
  }
  card.answer();
  await asked;
  assert.deepEqual(sent, [22.5]);
  assert.equal(card.states[ID].attributes.temperature, 22);
});

test('a device may round a set point, but one step short is not there', async () => {
  const home = thermostat(22);
  home.ask(22.5);
  await home.answer();
  home.report(22.4);
  assert.equal(home.shown(), 22.4);
  const other = thermostat(22);
  other.ask(22.5);
  other.ask(23);
  await other.answer();
  await other.answer();
  other.report(22.5);
  assert.equal(other.shown(), 23);
});

test('back where it started, the value between is not shown on its way', async () => {
  const home = thermostat(22);
  home.ask(22.5);
  await home.answer();
  home.ask(22);
  await home.answer();
  home.report(22.5);
  assert.equal(home.shown(), 22);
  home.report(22);
  home.report(21);
  assert.equal(home.shown(), 21);
});

test('only a lone set point on one entity is held', () => {
  const setPoints = new PendingSetPoints();
  const never = () => assert.fail('sent');
  for (const other of [
    call(22.5, { hvac_mode: 'heat' }),
    call('22.5'),
    call(22.5, {}, { entity_id: [ID, 'climate.den'] }),
    call(22.5, {}, { area_id: 'hall' }),
    { domain: 'light', service: 'turn_on', service_data: { brightness: 9 }, target: { entity_id: 'light.a' } },
    { domain: 'homeassistant', service: 'restart', service_data: {} },
  ]) assert.equal(setPoints.submit(other, never), null);
});
