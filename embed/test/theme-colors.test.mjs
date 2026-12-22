// The theme variables a design's named colours are worth. Run: node --test embed/test/*.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { stateColorVariables, themeColorVariables } from '../ha-card.js';

const entity = (state, attributes = {}) => ({ state, attributes });

test('an entity is coloured by the variables Home Assistant tries, most specific first', () => {
  assert.deepEqual(stateColorVariables('cover.garage', entity('opening', { device_class: 'garage' }), true), [
    '--state-cover-garage-opening-color', '--state-cover-opening-color', '--state-cover-active-color', '--state-active-color',
  ]);
  assert.deepEqual(stateColorVariables('switch.pump', entity('off'), false), [
    '--state-switch-off-color', '--state-switch-inactive-color', '--state-inactive-color',
  ]);
});

test('the state an entity is not in has its usual colour', () => {
  assert.equal(stateColorVariables('switch.pump', entity('off'), true)[0], '--state-switch-on-color');
  assert.equal(stateColorVariables('person.a', entity('home'), false)[0], '--state-person-not_home-color');
  assert.equal(stateColorVariables('light.gone', null, true)[0], '--state-light-on-color');
});

test('a locked door is on here and inactive in Home Assistant', () => {
  assert.deepEqual(stateColorVariables('lock.front', entity('locked'), true), [
    '--state-lock-locked-color', '--state-lock-inactive-color', '--state-inactive-color',
  ]);
  assert.equal(stateColorVariables('lock.front', entity('locked'), false)[1], '--state-lock-active-color');
});

test('a sensor has the icon colour, and a battery its level', () => {
  assert.deepEqual(stateColorVariables('sensor.t', entity('21', { device_class: 'temperature' }), true), ['--state-icon-color']);
  const battery = (level) => stateColorVariables('sensor.b', entity(level, { device_class: 'battery' }), true)[0];
  assert.equal(battery('70'), '--state-sensor-battery-high-color');
  assert.equal(battery('21'), '--state-sensor-battery-medium-color');
  assert.equal(battery('20'), '--state-sensor-battery-low-color');
  assert.equal(battery('unknown'), '--state-icon-color');
});

test('a design colour is a role, a theme variable or a slot of the card', () => {
  const card = { type: 'tile', entity: 'light.kitchen' };
  const states = { 'light.kitchen': entity('on') };
  assert.deepEqual(themeColorVariables('WearM3.surfaceContainerHigh', card, states), ['--ha-card-background', '--card-background-color']);
  assert.deepEqual(themeColorVariables('HaTheme.ha-card-border-color', card, states), ['--ha-card-border-color', '--divider-color']);
  assert.equal(themeColorVariables('light.s0.active_color', card, states)[0], '--state-light-on-color');
  for (const name of ['light.s1.active_color', 'lock.s0.active_color', 'accent', 'constructor']) {
    assert.deepEqual(themeColorVariables(name, card, states), [], name);
  }
});

test('a tile\'s own color is its on colour', () => {
  const variables = (color, field) => themeColorVariables(`light.s0.${field}_color`, { type: 'tile', entity: 'light.kitchen', color }, {});
  assert.deepEqual(variables('deep_purple', 'active'), ['--deep-purple-color']);
  assert.deepEqual(variables('deep-purple', 'inactive'), ['--state-inactive-color']);
  assert.deepEqual(variables('#ff0000', 'active'), []);
  assert.equal(variables('state', 'active')[0], '--state-light-on-color');
});
