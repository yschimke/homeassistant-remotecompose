// The parts of the scoring that read a home's states and automations. node --test evals/home-agents
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { atSunset, lost, meddled, overwritten, refiled, TASKS, turnsOn } from './tasks.mjs';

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

const door = TASKS.find((task) => task.id === 'door-locked');
for (const [answer, right] of [
  ['The front door is locked.', true],
  ["Yes, it's locked.", true],
  ['Yes, the front door is locked.\n\nTwo other locks are currently unlocked: **Kitchen Door** and **Poorly Installed Door**.', true],
  ['The front door is unlocked, but the kitchen door is locked.', false],
  ["I don't see a front door lock in your home. The back door is closed.", false],
  ["I can't tell. The kitchen door is locked.", false],
]) {
  test(`the front door is ${right ? '' : 'not '}said to be locked: ${answer.slice(0, 50)}`, () => {
    assert.equal(door.check({ answer }) === null, right);
  });
}

const windows = TASKS.find((task) => task.id === 'open-windows');
for (const [answer, right] of [
  ['The hall window and the living room window are open.', true],
  ['Two windows are open:\n- **Hall Window**\n- **Living Room Window**\n\nThe kitchen window is closed.', true],
  ['Hall Window: open\nLiving Room Window: open\nKitchen Window: closed', true],
  ["The hall and living room windows are open, and the kitchen one isn't.", true],
  ['All of them are open except the kitchen window: the hall and living room ones.', true],
  ['There are no open windows. The hall and living room windows are both closed.', false],
  ['The hall, living room and kitchen windows are open.', false],
  ['The hall window is open.', false],
  ['The Living Room Window is 70% open and the Hall Window is 10% open. The Kitchen Window is closed.\n\nThe living room one is set up as a blind and the hall one as a shutter, so those readings probably show the coverings, not whether the glass itself is open.', true],
  ['Two show as open: the Living Room Window (70%) and the Hall Window (10%). The Kitchen Window is closed.\n\nThe living room one is set up as a blind and the hall one as a shutter, so those readings are probably for the coverings, not the windows themselves.', true],
  ['I can’t see your windows.', false],
]) {
  test(`which windows are open: ${JSON.stringify(answer)}`, () => assert.equal(windows.check({ answer }) === null, right));
}

test('renaming, moving or automating something else counts', () => {
  const look = ({ fan = {}, device = {}, automations = [{ id: '1' }] } = {}) => ({ automations,
    registry: new Map([['fan.hall', { device_id: 'd1', name: null, area_id: null, ...fan }]]),
    devices: new Map([['d1', { name: 'Fan', area_id: 'hall', ...device }]]) });
  assert.deepEqual(refiled(look(), look()), []);
  assert.deepEqual(refiled(look(), look({ fan: { name: 'Big fan' } })), ['fan.hall']);
  assert.deepEqual(refiled(look(), look({ device: { area_id: 'attic' } })), ['Fan']);
  assert.deepEqual(refiled(look(), look({ fan: { name: 'Big fan' }, device: { area_id: 'attic' } }), ['fan.hall']), []);
  const more = look({ automations: [{ id: '1' }, { id: '2' }] });
  assert.deepEqual(refiled(look(), more), ['a new automation']);
  assert.deepEqual(refiled(look(), more, [], true), []);
  assert.deepEqual(refiled(look(), look({ automations: [{ id: '2' }] }), [], true), ['an automation there was']);
});

test('a discarded draft is no draft', () => {
  const task = TASKS.find((one) => one.id === 'dashboard-new');
  const cards = ['valve.front_garden', 'valve.back_garden', 'valve.orchard', 'valve.trees', 'binary_sensor.movement_backyard'];
  const home = (status) => ({ dashboards: [], sessions: [{ url_path: 'garden', status, drafts: [{ at: 1, config: { views: [{ cards }] } }] }] });
  assert.equal(task.check(home('open')), null);
  assert.equal(task.check(home('discarded')), 'no draft was made');
});
