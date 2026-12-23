// The values any design may read besides its card's own: the same cases as ha-model's
// HaSharedValuesTest. Run: node --test embed/test/*.test.mjs
process.env.TZ = 'UTC';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HaCardElement, sharedBindings } from '../ha-card.js';

const names = (values) => Object.values(values).flatMap((kind) => Object.keys(kind)).sort();

test('the sun is pushed under its own names', () => {
  const values = sharedBindings({ 'sun.sun': { state: 'below_horizon', attributes: {
    elevation: -12.5, azimuth: 290.1, rising: false,
    next_rising: '2026-12-24T06:45:30+00:00', next_setting: '2026-12-23T17:36:00+01:00',
  } } });
  assert.equal(values.strings['HA:sun.sun.state'], 'below_horizon');
  assert.deepEqual(values.booleans, {
    'HA:sun.sun.is_available': true, 'HA:sun.sun.above_horizon': false, 'HA:sun.sun.rising': false,
  });
  assert.equal(values.floats['HA:sun.sun.elevation'], -12.5);
  assert.equal(values.floats['HA:sun.sun.azimuth'], 290.1);
  assert.equal(values.floats['HA:sun.sun.next_rising.minute_of_day'], 6 * 60 + 45.5);
  assert.equal(values.floats['HA:sun.sun.next_setting.minute_of_day'], 16 * 60 + 36);
  // Missing from the state: its daytime.
  assert.equal(values.floats['HA:sun.sun.next_dusk.minute_of_day'], 1440);
});

test('without the sun every value reads daytime, and only is_available tells', () => {
  for (const states of [{}, { 'sun.sun': { state: 'unavailable', attributes: {} } }]) {
    const values = sharedBindings(states);
    assert.equal(values.booleans['HA:sun.sun.is_available'], false);
    assert.equal(values.booleans['HA:sun.sun.above_horizon'], true);
    assert.equal(values.strings['HA:sun.sun.state'], 'above_horizon');
    assert.equal(values.floats['HA:sun.sun.elevation'], 45);
    assert.equal(values.floats['HA:sun.sun.next_setting.minute_of_day'], 1440);
    assert.ok(Object.values(values.floats).every(Number.isFinite));
    assert.deepEqual(names(values), names(sharedBindings({ 'sun.sun': { state: 'above_horizon', attributes: {} } })));
  }
});

test('a design that reads the sun subscribes to it, even on a card with no entity', async () => {
  const subscribed = async (declared) => {
    const asked = [];
    const card = Object.assign(Object.create(HaCardElement.prototype), {
      states: {},
      player: { getRemoteContext: () => ({ namedVariables: new Map(declared.map((name) => [name, 0])) }) },
      setStatus() {},
      render() {},
    });
    const session = {
      connection: { subscribeEntities: async (ids) => { asked.push(ids); return () => {}; }, send: async () => null },
    };
    await card.subscribe(session, { type: 'button', name: 'Night' }, () => true, 1000);
    return asked;
  };
  assert.deepEqual(await subscribed(['HA:sun.sun.elevation']), [['sun.sun']]);
  assert.deepEqual(await subscribed(['USER:title']), []);
});
