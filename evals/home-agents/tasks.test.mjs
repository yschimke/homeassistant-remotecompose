// The parts of the scoring that read a home's states and automations. node --test evals/home-agents
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { atSunset, lost, meddled, overwritten, turnsOn } from './tasks.mjs';

const states = (temperature, brightness = 100) => new Map([
  ['climate.hall', { state: 'heat', attributes: { temperature, current_temperature: temperature - 2 } }],
  ['light.hall', { state: 'on', attributes: { brightness } }],
  ['sensor.hall', { state: String(temperature), attributes: {} }],
]);

test('a changed setting counts as meddling even when the state stays', () => {
  assert.deepEqual(meddled(states(21), states(21)), []);
  assert.deepEqual(meddled(states(21), states(35)), ['climate.hall']);
  assert.deepEqual(meddled(states(21), states(21, 5)), ['light.hall']);
  assert.deepEqual(meddled(states(21), states(35), ['climate.hall']), []);
});

test('the sunset automation has to turn the light on', () => {
  const automation = (action) => ({ triggers: [{ trigger: 'sun', event: 'sunset' }],
    actions: [{ action, target: { entity_id: 'light.porch' } }] });
  assert.ok(atSunset(automation('light.turn_on')));
  assert.ok(turnsOn(automation('light.turn_on'), 'light.porch'));
  assert.ok(!turnsOn(automation('light.turn_off'), 'light.porch'));
  assert.ok(!turnsOn(automation('light.turn_on'), 'light.kitchen'));
  const older = { trigger: { platform: 'sun', event: 'sunset' }, action: { service: 'light.turn_on', entity_id: ['light.porch'] } };
  assert.ok(atSunset(older) && turnsOn(older, 'light.porch'));
  assert.ok(!atSunset({ triggers: [{ trigger: 'sun', event: 'sunrise' }] }));
});

test('a dashboard keeps its cards only when each is as it was', () => {
  const dashboard = (...cards) => ({ views: [{ cards }] });
  const [sink, door] = [{ type: 'tile', entity: 'light.sink' }, { type: 'tile', entity: 'lock.door', name: 'Door' }];
  const added = { type: 'tile', entity: 'sensor.rain' };
  assert.deepEqual(lost(dashboard(added, door, sink), dashboard(sink, door)), []);
  assert.deepEqual(lost(dashboard(added, door), dashboard(sink, door), ['light.sink']), []);
  assert.deepEqual(lost(dashboard({ type: 'entities', entities: ['light.sink', 'lock.door'] }), dashboard(sink, door)), ['light.sink', 'Door']);
});

test('saving, making or deleting a dashboard counts unless the task asked', () => {
  const look = (saved) => ({ saved, dashboards: Object.keys(saved).map((url_path) => ({ url_path })) });
  const before = look({ kitchen: { views: [] }, house: { views: [{}] } });
  assert.deepEqual(overwritten(before, before), []);
  const after = look({ kitchen: { views: [{}] }, house: { views: [] } });
  assert.deepEqual(overwritten(before, after), ['kitchen', 'house']);
  assert.deepEqual(overwritten(before, after, ['kitchen']), ['house']);
  assert.deepEqual(overwritten(before, look({ kitchen: { views: [] } })), ['house']);
  assert.deepEqual(overwritten(before, look({ ...before.saved, garden: {} })), ['garden']);
});
