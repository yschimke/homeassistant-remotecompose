// The home every trial starts from: built once, then copied. Its rooms, dashboards and past.
import fs from 'node:fs/promises';
import path from 'node:path';
import { Home, until } from './home.mjs';

const here = import.meta.dirname;
const repo = path.resolve(here, '../..');

const tile = (entity, name) => ({ type: 'tile', entity, ...(name ? { name } : {}) });
const section = (heading, cards) => ({ type: 'grid', cards: [{ type: 'heading', heading }, ...cards] });

export const KITCHEN = {
  views: [{ title: 'Kitchen', path: 'kitchen', type: 'sections', sections: [
    section('Kitchen', [
      tile('light.kitchen_lights'), tile('cover.kitchen_window'), tile('light.old_kettle_lamp', 'Kettle lamp'),
      tile('climate.heatpump'), tile('lock.kitchen_door'), tile('media_player.kitchen'),
      tile('humidifier.dehumidifier', 'Dehumidifier')]),
  ] }],
};

/** As long as a real home's main dashboard (about 9 KB): sending it back whole is work. */
export const HOUSE = {
  views: [{ title: 'House', path: 'house', type: 'sections', sections: [
    section('Lights', [
      tile('light.bed_light', 'Bed'), tile('light.ceiling_lights', 'Ceiling'), tile('light.kitchen_lights', 'Kitchen'),
      tile('light.office_rgbw_lights', 'Office lights'), tile('light.living_room_rgbww_lights', 'Living room'),
      tile('light.entrance_color_white_lights', 'Entrance'), tile('light.porch_light', 'Porch'),
      tile('switch.decorative_lights', 'Decorations')]),
    section('Windows and doors', [
      'cover.kitchen_window', 'cover.hall_window', 'cover.living_room_window', 'cover.garage_door', 'cover.pergola_roof',
      'cover.bedroom_curtains', 'cover.front_gate', 'cover.office_blind', 'lock.front_door', 'lock.kitchen_door',
      'binary_sensor.back_door'].map((entity) => ({ ...tile(entity), vertical: false,
        features: entity.startsWith('cover.') ? [{ type: 'cover-open-close' }] : [] }))),
    section('Climate', [
      { type: 'thermostat', entity: 'climate.heatpump', name: 'Heat pump', features: [{ type: 'climate-hvac-modes' }] },
      { type: 'thermostat', entity: 'climate.ecobee', name: 'Ecobee', features: [{ type: 'climate-hvac-modes' }] },
      tile('sensor.outside_temperature'), tile('sensor.outside_humidity'), tile('sensor.greenhouse_temperature'),
      { type: 'history-graph', title: 'Outside today', hours_to_show: 24,
        entities: [{ entity: 'sensor.outside_temperature' }, { entity: 'sensor.greenhouse_temperature', name: 'Greenhouse' }] }]),
    section('Air', [
      { type: 'gauge', entity: 'sensor.carbon_dioxide', name: 'CO₂', min: 0, max: 2000,
        severity: { green: 0, yellow: 800, red: 1400 } },
      { type: 'gauge', entity: 'sensor.carbon_monoxide', name: 'CO', min: 0, max: 100,
        severity: { green: 0, yellow: 30, red: 70 } },
      ...['fan.living_room_fan', 'fan.ceiling_fan', 'fan.percentage_full_fan'].map((entity) => (
        { ...tile(entity), features: [{ type: 'fan-speed' }] }))]),
    section('Media', ['living_room', 'bedroom', 'kitchen', 'lounge_room', 'walkman'].map((room) => (
      { type: 'media-control', entity: `media_player.${room}` }))),
    section('Garden', ['front_garden', 'back_garden', 'orchard', 'trees'].map((name) => ({ ...tile(`valve.${name}`),
      tap_action: { action: 'more-info' }, icon: 'mdi:sprinkler-variant', color: 'green' }))),
    section('Cleaning', ['0_ground', '1_first', '2_second', '3_third', '4_fourth'].map((floor) => ({
      ...tile(`vacuum.demo_vacuum_${floor}_floor`, `${floor.split('_')[1]} floor vacuum`),
      features: [{ type: 'vacuum-commands', commands: ['start_pause', 'return_home'] }] }))),
    section('Energy', [tile('sensor.power_consumption', 'Now'),
      { type: 'statistics-graph', title: 'This week', entities: ['sensor.total_energy_kwh'], days_to_show: 7,
        stat_types: ['change'], chart_type: 'bar', period: 'day' }]),
  ] }, { title: 'Rooms', path: 'rooms', icon: 'mdi:floor-plan', type: 'sections', sections: [
    ['Kitchen', 'light.kitchen_lights', 'cover.kitchen_window', 'media_player.kitchen'],
    ['Living room', 'light.living_room_rgbww_lights', 'cover.living_room_window', 'media_player.living_room', 'fan.living_room_fan'],
    ['Office', 'light.office_rgbw_lights', 'cover.office_blind', 'switch.ac'],
    ['Bedroom', 'light.bed_light', 'cover.bedroom_curtains', 'media_player.bedroom', 'climate.ecobee'],
    ['Hall', 'light.entrance_color_white_lights', 'cover.hall_window', 'lock.front_door'],
    ['Outside', 'light.porch_light', 'cover.front_gate', 'cover.garage_door', 'sensor.outside_temperature'],
  ].map(([room, ...entities]) => section(room, entities.map((entity) => ({ ...tile(entity), vertical: false,
    grid_options: { columns: 6, rows: 1 }, tap_action: { action: 'more-info' }, icon_tap_action: { action: 'none' } })))) }],
};

export const ROOMS = { Kitchen: ['light.kitchen_lights', 'cover.kitchen_window'], 'Living room': ['light.living_room_rgbww_lights',
  'cover.living_room_window', 'fan.living_room_fan'], Office: ['light.office_rgbw_lights', 'cover.office_blind'],
Bedroom: ['light.bed_light', 'cover.bedroom_curtains'], Garden: ['valve.front_garden', 'valve.back_garden', 'valve.orchard',
  'valve.trees', 'binary_sensor.movement_backyard'] };

/** Builds the home in [dir] and returns its long-lived token. */
export async function buildTemplate(dir, port, integration = path.join(repo, 'custom_components/terrazzo')) {
  await fs.mkdir(path.join(dir, 'custom_components'), { recursive: true });
  await fs.cp(path.join(here, 'config'), dir, { recursive: true });
  await fs.cp(integration, path.join(dir, 'custom_components/terrazzo'), { recursive: true,
    filter: (file) => !file.includes('__pycache__') });
  const home = new Home(`home-eval-template-${port}`, port, dir);
  try {
    await home.start();
    const token = await home.onboard();
    await until('the demo devices', async () => {
      const states = await home.states();
      return states.has('valve.trees') && states.has('light.porch_light') && states.has('vacuum.demo_vacuum_4_fourth_floor')
        && states.has('binary_sensor.back_door') && states.get('automation.welcome_home')?.state === 'on'
        && (await home.ws({ type: 'get_config' })).state === 'RUNNING';
    });
    // Home Assistant's onboarding already made a few rooms.
    const rooms = await home.ws({ type: 'config/area_registry/list' });
    for (const [name, entities] of Object.entries(ROOMS)) {
      const { area_id } = rooms.find((room) => room.name.toLowerCase() === name.toLowerCase())
        ?? await home.ws({ type: 'config/area_registry/create', name });
      for (const entity_id of entities) await home.setRoom(entity_id, area_id);
    }
    for (const [url_path, title, config] of [['kitchen-dash', 'Kitchen', KITCHEN], ['whole-house', 'Whole house', HOUSE]]) {
      await home.ws({ type: 'lovelace/dashboards/create', url_path, title, mode: 'storage', show_in_sidebar: true });
      await home.ws({ type: 'lovelace/config/save', url_path, config });
    }
    // The past: the greenhouse got hot and cooled again, and the back door's automation lit the porch.
    for (const value of [14.2, 22.5, 31.4, 26.1, 18.3]) {
      await home.call('input_number', 'set_value', { entity_id: 'input_number.greenhouse_probe', value });
      await new Promise((resolve) => setTimeout(resolve, 1500));
    }
    // Home Assistant's history tool reads statistics, which it works out only every five minutes and
    // each hour: give the greenhouse the day it would have by now.
    const hour = Math.floor(Date.now() / 3_600_000) * 3_600_000;
    await home.ws({ type: 'recorder/import_statistics',
      metadata: { statistic_id: 'sensor.greenhouse_temperature', source: 'recorder', name: null, unit_of_measurement: '°C',
        unit_class: 'temperature', mean_type: 1, has_sum: false },
      stats: Array.from({ length: 30 }, (_, back) => {
        const max = Math.round(10 * (31.4 - Math.min(17.2, 2.1 * Math.abs(back - 6)))) / 10;
        return { start: new Date(hour - (back + 1) * 3_600_000).toISOString(), mean: max - 0.6, min: max - 1.2, max };
      }) });
    await home.call('input_boolean', 'turn_on', { entity_id: 'input_boolean.back_door_contact' });
    await until('the porch light', async () => (await home.state('light.porch_light')).state === 'on');
    await home.call('input_boolean', 'turn_off', { entity_id: 'input_boolean.back_door_contact' });
    await new Promise((resolve) => setTimeout(resolve, 7000)); // The recorder writes every 5 s.
    return token;
  } finally {
    await home.stop();
  }
}
