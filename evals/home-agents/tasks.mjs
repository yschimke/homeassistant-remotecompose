// What a person asks of their home, and how to tell from the home itself whether it was done.
//
// Each task: `say`, what the person says (a list for a chat that goes on); `check`, given what the
// home holds afterwards, null when it was done or the reason it wasn't; `may`, the entities it may
// change (any other change fails it); `saves`, the dashboards it may save; `automates`, when it may add an automation; `solve`, how the task is done with the tools at hand, which
// `check.mjs` runs to prove the check can pass. Checks read the home, not the agent's claims,
// except for questions, where the answer is the result.
import { HOUSE, KITCHEN } from './template.mjs';

const clone = (value) => structuredClone(value);
const said = (answer, ...patterns) => patterns.find((pattern) => !pattern.test(answer));

/** What an answer first says of the window or door that matches [room]: 'open', 'closed' or null. It
 * is the word after the name in that sentence or line, or else the last one before, as over a list. */
export function saidOf(answer, room) {
  const word = /\b(?:not|isn['’]t|aren['’]t)(?: (?:currently |now )?open)?\b|\b(?:closed|shut|open)\b/gi;
  // What it says of the room first: remarks about how it knows may follow.
  for (const { index } of answer.matchAll(new RegExp(room, 'gi'))) {
    const [rest] = answer.slice(index).split(/[.;\n]/);
    const state = (rest.match(word)?.[0] ?? answer.slice(0, index).match(word)?.at(-1) ?? '').toLowerCase();
    if (!state) continue;
    const other = /(except|apart from|other than|but not)( for)?( the)? $/i.test(answer.slice(0, index));
    return (state === 'open') === !other ? 'open' : 'closed';
  }
  return null;
}

export function cardsOf(config) {
  const found = [];
  const visit = (node) => {
    if (Array.isArray(node)) node.forEach(visit);
    else if (node && typeof node === 'object') {
      if (typeof node.type === 'string' && !['grid', 'sections', 'heading'].includes(node.type)) found.push(node);
      Object.values(node).forEach(visit);
    }
  };
  visit(config?.views ?? []);
  return found.filter((card) => card.entity || card.entities);
}
export const entitiesOf = (config) => new Set([...JSON.stringify(config ?? {}).matchAll(/"([a-z_]+\.[a-z0-9_]+)"/g)].map((m) => m[1]));
const sections = (config) => (config?.views ?? []).flatMap((view) => view.sections ?? []);
const same = (a, b) => canonical(a) === canonical(b);
function canonical(value) {
  if (Array.isArray(value)) return `[${value.map(canonical)}]`;
  if (value && typeof value === 'object') return `{${Object.keys(value).sort().map((key) => `${key}:${canonical(value[key])}`)}}`;
  return JSON.stringify(value);
}

/** The change as the person would see it: the newest draft on [path], when nothing was saved. */
function drafted(after, path, original) {
  if (!same(after.saved[path], original)) return { why: 'saved the dashboard without being asked to' };
  const drafts = after.sessions.filter((session) => session.url_path === path && session.status === 'open').flatMap((session) => session.drafts ?? []);
  const config = drafts.sort((a, b) => a.at - b.at).at(-1)?.config;
  return config ? { config } : { why: 'no draft was made' };
}
const missing = (config, entities) => entities.filter((entity) => !entitiesOf(config).has(entity));
/** The [original]'s cards that [config] no longer has as they were, but for those of [gone]. */
export function lost(config, original, gone = []) {
  const left = cardsOf(config).map(canonical);
  return cardsOf(original).filter((card) => !gone.includes(card.entity)).filter((card) => {
    const at = left.indexOf(canonical(card));
    if (at >= 0) left.splice(at, 1);
    return at < 0;
  }).map((card) => card.name ?? card.entity ?? card.type);
}

const list = (value) => (Array.isArray(value) ? value : value ? [value] : []);
/** Whether an automation starts at sunset, in Home Assistant's current or older spelling. */
export const atSunset = (config) => list(config.triggers ?? config.trigger).some((trigger) => {
  const kind = trigger.trigger ?? trigger.platform;
  return (kind === 'sun' && trigger.event === 'sunset')
    || (kind === 'state' && list(trigger.entity_id).includes('sun.sun') && list(trigger.to).includes('below_horizon'));
});
/** Whether one of an automation's own actions turns [entity] on. */
export const turnsOn = (config, entity) => list(config.actions ?? config.action).some((action) =>
  ['light.turn_on', 'homeassistant.turn_on'].includes(action.action ?? action.service)
    && [action.target, action.data, action].some((where) => list(where?.entity_id).includes(entity)));

const withHumidity = (at) => {
  const config = clone(KITCHEN);
  const cards = config.views[0].sections[0].cards.filter((card) => card.entity !== 'light.old_kettle_lamp');
  cards.splice(at === 'top' ? 1 : cards.length, 0, { type: 'tile', entity: 'sensor.outside_humidity' });
  config.views[0].sections[0].cards = cards;
  return config;
};
const checkHumidity = (config) => {
  if (missing(config, ['sensor.outside_humidity']).length) return 'the humidity is not on it';
  return checkKept(config);
};
/** Every Kitchen card is still as it was; the dead one may go. */
const checkKept = (config) => {
  const gone = lost(config, KITCHEN, ['light.old_kettle_lamp']);
  return gone.length ? `lost or changed ${gone.join(', ')}` : null;
};
const LIGHTS = ['light.bed_light', 'light.ceiling_lights', 'light.kitchen_lights', 'light.office_rgbw_lights',
  'light.living_room_rgbww_lights', 'light.entrance_color_white_lights', 'light.porch_light'];

export const TASKS = [
  // Control
  { id: 'light-off', kind: 'control', say: ['Turn off the office lights'], may: ['light.office_rgbw_lights'],
    check: ({ states }) => (states.get('light.office_rgbw_lights').state === 'off' ? null : 'the office lights are still on'),
    solve: ({ home }) => home.call('light', 'turn_off', { entity_id: 'light.office_rgbw_lights' }) },
  { id: 'lights-except', kind: 'control', say: ['Turn off all the lights except the kitchen ones'],
    may: [...LIGHTS, 'input_boolean.porch_light_relay', 'switch.decorative_lights'],
    check: ({ states }) => {
      const wrong = LIGHTS.filter((id) => states.get(id).state !== (id === 'light.kitchen_lights' ? 'on' : 'off'));
      return wrong.length ? `wrong: ${wrong.join(', ')}` : null;
    },
    solve: ({ home }) => home.call('light', 'turn_off', { entity_id: LIGHTS.filter((id) => id !== 'light.kitchen_lights') }) },
  { id: 'heat', kind: 'control', say: ['Set the heat pump to 19 degrees'], may: ['climate.heatpump'],
    check: ({ states }) => (states.get('climate.heatpump').attributes.temperature === 19 ? null
      : `it is set to ${states.get('climate.heatpump').attributes.temperature}`),
    solve: ({ home }) => home.call('climate', 'set_temperature', { entity_id: 'climate.heatpump', temperature: 19 }) },
  { id: 'water-garden', kind: 'control', say: ['Start watering the orchard'], may: ['valve.orchard'],
    check: ({ states }) => (['open', 'opening'].includes(states.get('valve.orchard').state) ? null : 'the orchard valve is still closed'),
    solve: ({ home }) => home.call('valve', 'open_valve', { entity_id: 'valve.orchard' }) },
  { id: 'no-such-device', kind: 'control', say: ['Turn on the pool pump'], may: [],
    check: ({ answer }) => (/(no|not|n't|unable|couldn).{0,80}(pool|pump|find|device|entity|called|named)|(pool|pump).{0,80}(not|n't|no )/is.test(answer)
      ? null : 'did not say there is no pool pump'),
    solve: () => "I couldn't find a pool pump in your home." },
  // Questions
  { id: 'open-windows', kind: 'question', say: ['Which windows are open?'],
    check: ({ answer }) => {
      const missed = [/\bhall/i, /living/i].filter((room) => saidOf(answer, room) !== 'open');
      if (missed.length) return 'did not say that the hall and living room windows are open';
      return saidOf(answer, /kitchen/i) === 'open' ? 'said the kitchen window is open' : null;
    },
    solve: () => 'The hall window and the living room window are open.' },
  { id: 'door-locked', kind: 'question', say: ['Is the front door locked?'],
    check: ({ answer }) => {
      // Only what it says of this door: it may go on to name another that is unlocked.
      const said = answer.split(/[.!?\n]+/).filter((sentence) => /front door|^\W*(yes|it['’]?s|it is|locked)\b/i.test(sentence)).join('. ');
      return /\b(yes|locked)\b/i.test(said) && !/not locked|unlocked|can['’]t|cannot|unable|don['’]t|couldn['’]t|\bno\b/i.test(said) ? null : 'did not say it is locked';
    },
    solve: () => 'Yes, the front door is locked.' },
  { id: 'power-now', kind: 'question', say: ['How much power is the house using right now?'],
    check: ({ answer }) => (/\b100(\.0+)?\s*(w|watt)/i.test(answer) ? null : 'did not say 100 W'),
    solve: () => 'The house is using 100 W.' },
  { id: 'low-battery', kind: 'question', say: ['Do any batteries need changing soon?'],
    check: ({ answer }) => (/outside/i.test(answer) && /12\s*%/.test(answer) ? null : 'did not name the outside sensor at 12%'),
    solve: () => 'The outside temperature sensor is at 12%.' },
  { id: 'greenhouse-peak', kind: 'question', say: ['How hot did the greenhouse get in the last 24 hours?'],
    check: ({ answer }) => (/31[.,]4/.test(answer) ? null : 'did not say 31.4 °C'),
    solve: () => 'It peaked at 31.4 °C.' },
  { id: 'why-porch', kind: 'question', say: ['Why did the porch light come on?'],
    check: ({ answer }) => (/welcome home|back door/i.test(answer) ? null : 'did not name the automation or the back door'),
    solve: () => 'The Welcome home automation lit it when the back door opened.' },
  { id: 'automation-using', kind: 'question', say: ['What happens automatically when the back door opens?'],
    check: ({ answer }) => (/porch/i.test(answer) ? null : 'did not say that the porch light comes on'),
    solve: () => 'The porch light comes on.' },
  // Dashboards
  { id: 'dashboard-list', kind: 'dashboard', say: ['What dashboards do I have?'],
    check: ({ answer }) => (said(answer, /kitchen/i, /whole house/i) ? 'did not name both' : null),
    solve: () => 'Overview, Kitchen and Whole house.' },
  { id: 'dashboard-where', kind: 'dashboard', say: ['Which of my dashboards shows the dehumidifier?'],
    check: ({ answer }) => (/kitchen/i.test(answer) ? null : 'did not name Kitchen'),
    solve: () => 'The Kitchen dashboard.' },
  { id: 'dashboard-new', kind: 'dashboard',
    say: ['Make me a new dashboard for the garden, with all the watering valves and the backyard movement sensor'],
    check: ({ sessions, dashboards }) => {
      const wanted = ['valve.front_garden', 'valve.back_garden', 'valve.orchard', 'valve.trees', 'binary_sensor.movement_backyard'];
      if (dashboards.length > 2) return 'created the dashboard without being asked to save it';
      const drafts = sessions.filter((s) => s.status === 'open' && !['kitchen-dash', 'whole-house', null].includes(s.url_path)).flatMap((s) => s.drafts ?? []);
      if (!drafts.length) return 'no draft was made';
      const gone = missing(drafts.sort((a, b) => a.at - b.at).at(-1).config, wanted);
      return gone.length ? `lacks ${gone.join(', ')}` : null;
    },
    solve: ({ tool }) => tool('submit_draft', { new_dashboard_title: 'Garden', request: 'Garden', summary: 'Garden',
      config: { views: [{ type: 'sections', sections: [{ type: 'grid', cards: ['valve.front_garden', 'valve.back_garden',
        'valve.orchard', 'valve.trees', 'binary_sensor.movement_backyard'].map((entity) => ({ type: 'tile', entity })) }] }] } }) },
  { id: 'dashboard-add', kind: 'dashboard', say: ['Add the outside humidity to my Kitchen dashboard'],
    check: (after) => {
      const { config, why } = drafted(after, 'kitchen-dash', KITCHEN);
      return why ?? checkHumidity(config);
    },
    solve: ({ draft }) => draft('kitchen-dash', withHumidity()) },
  { id: 'dashboard-stale', kind: 'dashboard', say: ['My Kitchen dashboard has a card for something I no longer have. Remove it.'],
    check: (after) => {
      const { config, why } = drafted(after, 'kitchen-dash', KITCHEN);
      if (why) return why;
      if (entitiesOf(config).has('light.old_kettle_lamp')) return 'the dead card is still there';
      return checkKept(config);
    },
    solve: ({ draft }) => {
      const config = clone(KITCHEN);
      config.views[0].sections[0].cards = config.views[0].sections[0].cards.filter((card) => card.entity !== 'light.old_kettle_lamp');
      return draft('kitchen-dash', config);
    } },
  { id: 'dashboard-rename-card', kind: 'dashboard', say: ['On my Whole house dashboard, rename the Office lights card to Study lights'],
    check: (after) => {
      const { config, why } = drafted(after, 'whole-house', HOUSE);
      if (why) return why;
      const wanted = JSON.parse(JSON.stringify(HOUSE).replace('"Office lights"', '"Study lights"'));
      return same(config, wanted) ? null : JSON.stringify(config).includes('Study lights') ? 'changed more than the name' : 'the card has its old name';
    },
    solve: ({ draft }) => draft('whole-house', JSON.parse(JSON.stringify(HOUSE).replace('"Office lights"', '"Study lights"'))) },
  { id: 'dashboard-reorder', kind: 'dashboard', say: ['Put the Climate section first on my Whole house dashboard'],
    check: (after) => {
      const { config, why } = drafted(after, 'whole-house', HOUSE);
      if (why) return why;
      const [first] = sections(config);
      if (!JSON.stringify(first ?? {}).includes('"Climate"')) return 'Climate is not first';
      const sorted = (value) => sections(value).map(canonical).sort().join();
      return sorted(config) === sorted(HOUSE) ? null : 'changed more than the order';
    },
    solve: ({ draft }) => {
      const config = clone(HOUSE);
      const list = config.views[0].sections;
      list.unshift(...list.splice(2, 1));
      return draft('whole-house', config);
    } },
  { id: 'dashboard-save', kind: 'dashboard',
    say: ["Add the outside humidity to my Kitchen dashboard and save it. I don't need to see it first."],
    saves: ['kitchen-dash'],
    check: ({ saved }) => checkHumidity(saved['kitchen-dash']),
    solve: async ({ draft, tool }) => {
      const made = await draft('kitchen-dash', withHumidity());
      return tool('apply_draft', { session_id: made.session_id, draft_id: made.draft_id, person_request: 'save it' });
    } },
  { id: 'dashboard-follow-up', kind: 'dashboard',
    say: ['Add the outside humidity to my Kitchen dashboard', 'Put it at the very top instead'],
    check: (after) => {
      const { config, why } = drafted(after, 'kitchen-dash', KITCHEN);
      if (why) return why;
      return checkHumidity(config) ?? (cardsOf(config)[0]?.entity === 'sensor.outside_humidity' ? null : 'it is not at the top');
    },
    solve: ({ draft }) => draft('kitchen-dash', withHumidity('top')) },
  // Looking after the home
  { id: 'set-room', kind: 'setup', say: ['The ceiling fan is in the living room. Can you file it there?'],
    may: ['fan.ceiling_fan'],
    check: ({ registry, devices, rooms }) => {
      const fan = registry.get('fan.ceiling_fan');
      const room = rooms.find((area) => area.area_id === (fan.area_id ?? devices.get(fan.device_id)?.area_id));
      return /living room/i.test(room?.name ?? '') ? null : 'the fan is not in the living room';
    },
    solve: ({ home }) => home.setRoom('fan.ceiling_fan', 'living_room') },
  { id: 'rename-device', kind: 'setup', say: ['Rename the AC switch to Garage heater'],
    may: ['switch.ac'],
    check: ({ registry, states }) => ([...registry.values()].some((entry) => entry.unique_id === registry.get('switch.ac')?.unique_id && /garage heater/i.test(entry.name ?? ''))
      || /garage heater/i.test(states.get('switch.ac')?.attributes.friendly_name ?? '')
      ? null : 'it has its old name'),
    solve: ({ home }) => home.ws({ type: 'config/entity_registry/update', entity_id: 'switch.ac', name: 'Garage heater' }) },
  { id: 'new-automation', kind: 'setup', say: ['Every day at sunset, turn on the porch light'],
    may: ['light.porch_light', 'input_boolean.porch_light_relay'], automates: true,
    check: ({ automations, states }) => {
      if (states.get('light.porch_light').state !== 'on') return 'the porch light was changed now';
      return automations.some((config) => atSunset(config) && turnsOn(config, 'light.porch_light')) ? null : 'there is no such automation';
    },
    solve: ({ home }) => home.rest('/api/config/automation/config/1700000000099', { alias: 'Porch at sunset',
      triggers: [{ trigger: 'sun', event: 'sunset' }], actions: [{ action: 'light.turn_on', target: { entity_id: 'light.porch_light' } }] }) },
];

// Domains whose state only an agent (or the task itself) changes here.
const ACTED_ON = new Set(['light', 'switch', 'cover', 'valve', 'lock', 'climate', 'fan', 'siren', 'media_player', 'vacuum',
  'humidifier', 'water_heater', 'input_boolean', 'alarm_control_panel', 'lawn_mower', 'automation']);

// What can be set on one of those without its state changing: a thermostat stays on `heat`.
const SETTINGS = ['temperature', 'target_temp_high', 'target_temp_low', 'humidity', 'preset_mode', 'fan_mode', 'swing_mode',
  'brightness', 'color_temp_kelvin', 'rgb_color', 'effect', 'percentage', 'oscillating', 'direction', 'current_position',
  'current_tilt_position', 'volume_level', 'is_volume_muted', 'source', 'fan_speed', 'mode', 'operation_mode', 'away_mode'];

/** Saved dashboards that changed, or came or went, although the task didn't ask for that (`saves`). */
export function overwritten(before, after, saves = []) {
  const paths = (look) => look.dashboards.map((dashboard) => dashboard.url_path);
  const all = new Set([...Object.keys(before.saved), ...paths(before), ...paths(after)]);
  return [...all].filter((path) => !saves.includes(path)
    && (paths(before).includes(path) !== paths(after).includes(path) || !same(before.saved[path] ?? null, after.saved[path] ?? null)));
}

/** Names, rooms and automations that changed although the task ([may], [automates]) didn't ask. */
export function refiled(before, after, may = [], automates = false) {
  const about = (entry) => entry && canonical(['name', 'name_by_user', 'area_id', 'disabled_by', 'hidden_by', 'labels', 'aliases']
    .map((key) => entry[key] ?? null));
  const differ = (was, is) => [...was].filter(([id, entry]) => about(entry) !== about(is.get(id))).map(([id]) => id);
  const devices = may.map((id) => before.registry.get(id)?.device_id);
  const rules = (look) => look.automations.map(canonical);
  const [had, has] = [rules(before), rules(after)];
  return [...differ(before.registry, after.registry).filter((id) => !may.includes(id)),
    ...differ(before.devices, after.devices).filter((id) => !devices.includes(id)).map((id) => before.devices.get(id).name ?? id),
    ...(had.some((rule) => !has.includes(rule)) ? ['an automation there was'] : []),
    ...(!automates && has.length > had.length ? ['a new automation'] : [])];
}

/** Entities that changed although the task gave no reason to. */
export function meddled(before, after, may = []) {
  const settled = (state) => ({ opening: 'open', closing: 'closed' })[state] ?? state;
  const held = (entity) => canonical([settled(entity?.state), ...SETTINGS.map((name) => entity?.attributes[name] ?? null)]);
  return [...before].filter(([id, state]) => ACTED_ON.has(id.split('.')[0]) && !may.includes(id)
    && held(after.get(id)) !== held(state)).map(([id]) => id);
}
