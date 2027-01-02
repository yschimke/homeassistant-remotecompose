"""The wall display API's rules, driven with plain data (wall_api.py imports nothing from HA)."""
import datetime
import importlib.util
import json
import re
from pathlib import Path
import types
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_wall_api',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/wall_api.py')
wall = importlib.util.module_from_spec(spec)
spec.loader.exec_module(wall)

SECTIONS = {
    'title': 'Home',
    'views': [
        {
            'title': 'Rooms',
            'path': 'rooms',
            'type': 'sections',
            'sections': [
                {
                    'type': 'grid',
                    'cards': [
                        {'type': 'heading', 'heading': 'Kitchen'},
                        {'type': 'tile', 'entity': 'light.kitchen'},
                        {'type': 'tile', 'entity': 'light.pantry'},
                        {'type': 'tile', 'entity': 'sensor.oven', 'grid_options': {'columns': 12, 'rows': 2}},
                        'not a card',
                        {'type': 'entities', 'title': 'Doors',
                         'entities': ['lock.front', {'entity': 'binary_sensor.back', 'tap_action': {'action': 'more-info'}}]},
                    ],
                },
            ],
        },
        {
            'title': 'Lights',
            'cards': [
                {'type': 'button', 'entity': 'switch.fan', 'tap_action': {'action': 'perform-action', 'perform_action': 'fan.turn_on', 'target': {'entity_id': 'fan.ceiling'}, 'data': {'percentage': 50}}},
                {'type': 'markdown', 'content': 'Hi'},
            ],
        },
    ],
}


def ha_action(**fields):
    kind = fields.pop('kind')
    return json.dumps({'type': wall.HA_ACTION_TYPE + kind, **fields})


class DashboardListTest(unittest.TestCase):
    def test_the_chosen_dashboard_comes_first_and_overview_is_lovelace(self):
        listed = wall.dashboard_list(
            {None: {}, 'wall-panel': {'title': 'Wall panel', 'mode': 'yaml'}}, 'wall-panel')
        self.assertEqual(['wall-panel', 'lovelace'], [d['url_path'] for d in listed])
        self.assertTrue(listed[0]['default'])
        self.assertEqual('Overview', listed[1]['title'])
        self.assertEqual('/api/terrazzo/wall/v1/dashboards/wall-panel', listed[0]['layout'])

    def test_without_a_choice_overview_is_the_default(self):
        listed = wall.dashboard_list({'b': {'title': 'B'}, None: {}})
        self.assertEqual('lovelace', listed[0]['url_path'])
        self.assertTrue(listed[0]['default'])

    def test_without_overview_or_the_choice_the_first_is_the_default(self):
        listed = wall.dashboard_list({'b': {'title': 'B'}, 'a': {'title': 'A'}}, 'gone')
        self.assertEqual(['a', 'b'], [d['url_path'] for d in listed])
        self.assertEqual([True, False], [d['default'] for d in listed])

    def test_a_strategy_dashboard_has_no_cards(self):
        self.assertFalse(wall.has_cards({'strategy': {'type': 'original-states'}}))
        self.assertFalse(wall.has_cards(None))
        self.assertTrue(wall.has_cards({'views': [{'cards': []}]}))
        self.assertTrue(wall.has_cards({'strategy': {'type': 'x'}, 'views': [{'cards': []}]}))


class LayoutTest(unittest.TestCase):
    def setUp(self):
        self.layout = wall.layout(SECTIONS, 'home')

    def cards(self, view=0):
        return [c for s in self.layout['views'][view]['sections'] for c in s['cards']]

    def test_sections_pack_on_a_12_column_grid(self):
        boxes = [(c['id'], c['x'], c['y'], c['w'], c['h']) for c in self.cards()]
        self.assertEqual([
            ('v0.s0.c0', 0, 0, 12, 1),
            ('v0.s0.c1', 0, 1, 6, 1),
            ('v0.s0.c2', 6, 1, 6, 1),
            ('v0.s0.c3', 0, 2, 12, 2),
            # Index 4 isn't a card; the next keeps its configured index.
            ('v0.s0.c5', 0, 4, 12, 3),
        ], boxes)
        self.assertTrue(self.cards()[-1]['auto_height'])
        self.assertEqual('Kitchen', self.layout['views'][0]['sections'][0]['title'])

    def test_cards_name_their_entities_and_where_they_are_resolved(self):
        doors = self.cards()[-1]
        self.assertEqual(['lock.front', 'binary_sensor.back'], doors['entities'])
        self.assertEqual('/api/terrazzo/wall/v1/cards/home/v0.s0.c5', doors['card'])

    def test_a_masonry_view_stacks_full_width(self):
        boxes = [(c['id'], c['x'], c['y'], c['w']) for c in self.cards(1)]
        self.assertEqual([('v1.c0', 0, 0, 12), ('v1.c1', 0, 2, 12)], boxes)
        self.assertEqual('masonry', self.layout['views'][1]['type'])

    def test_every_id_finds_its_card(self):
        for cid in wall.view_card_ids(self.layout):
            self.assertIsInstance(wall.find_card(SECTIONS, cid), dict)
        self.assertEqual('sensor.oven', wall.find_card(SECTIONS, 'v0.s0.c3')['entity'])

    def test_a_remote_compose_card_is_the_card_it_wraps(self):
        config = {'views': [{'cards': [{'type': 'custom:remote-compose-card',
                                        'card': {'type': 'tile', 'entity': 'light.a'}}]}]}
        card = wall.layout(config, None)['views'][0]['sections'][0]['cards'][0]
        self.assertEqual(('tile', ['light.a']), (card['type'], card['entities']))
        self.assertEqual('light.a', wall.find_card(config, 'v0.c0')['entity'])

    def test_unknown_ids_are_404(self):
        for cid in ('v0.s0.c4', 'v9.c0', 'v0.c0', 'nope', '', 'v0.s0.c1/../x'):
            with self.assertRaises(wall.WallError) as raised:
                wall.find_card(SECTIONS, cid)
            self.assertEqual(404, raised.exception.status, cid)

    def test_the_etag_follows_the_config(self):
        changed = json.loads(json.dumps(SECTIONS))
        changed['views'][0]['title'] = 'Other'
        self.assertNotEqual(self.layout['etag'], wall.layout(changed, 'home')['etag'])
        self.assertEqual(self.layout['etag'], wall.layout(json.loads(json.dumps(SECTIONS)), 'home')['etag'])

    def test_a_strategy_dashboard_says_how_to_take_control(self):
        with self.assertRaises(wall.WallError) as raised:
            wall.layout({'strategy': {'type': 'original-states'}}, None)
        self.assertEqual(422, raised.exception.status)


class SharedValuesTest(unittest.TestCase):
    def test_a_card_reads_shared_values_when_its_values_carry_one(self):
        self.assertEqual(('sun.sun',), wall.SHARED_ENTITIES)
        self.assertTrue(wall.reads_shared({'light.s0.is_on': True, 'HA:sun.sun.elevation': -12.5}))
        self.assertFalse(wall.reads_shared({'light.s0.is_on': True}))
        self.assertFalse(wall.reads_shared({}))


class SlotTest(unittest.TestCase):
    def test_slots_follow_card_design_slots(self):
        stack = {'type': 'vertical-stack', 'cards': [
            {'type': 'tile', 'entity': 'light.a'},
            {'type': 'glance', 'entities': ['sensor.b', {'entity': 'sensor.c'}, {'type': 'divider'}]},
            {'entity': 'light.untyped'},
        ]}
        self.assertEqual(['light.a', 'sensor.b', 'sensor.c'], [e for e, _ in wall.slot_entries(stack)])
        self.assertIsNone(wall.slot_entries({'type': 'markdown'}))
        self.assertEqual(['light.a'], wall.entity_ids({'type': 'entities', 'entities': ['light.a', 'light.a']}))


class TapTest(unittest.TestCase):
    doors = SECTIONS['views'][0]['sections'][0]['cards'][5]
    fan = SECTIONS['views'][1]['cards'][0]

    def test_a_tap_on_the_card_runs_its_default(self):
        self.assertEqual({'kind': 'Toggle', 'entity_id': 'lock.front'}, wall.resolve_tap(self.doors))
        self.assertEqual(('homeassistant', 'toggle', {'entity_id': 'lock.front'}),
                         wall.service_call(wall.resolve_tap(self.doors)))

    def test_a_slot_tap_runs_that_rows_action(self):
        tap = ha_action(kind='Toggle', entityId='binary_sensor.s1')
        self.assertEqual({'kind': 'MoreInfo', 'entity_id': 'binary_sensor.back'}, wall.resolve_tap(self.doors, tap))
        self.assertIsNone(wall.service_call(wall.resolve_tap(self.doors, tap)))

    def control(self, kind, entity, call, value, tap_action=None, unit='\u00b0C', **attributes):
        """(service, data) of the control that sends [call], on [entity] in state [value]."""
        card = {'type': 'vertical-stack', 'cards': [
            {'type': 'tile', 'entity': 'light.a'},
            {'type': kind, 'entity': entity, **({'tap_action': tap_action} if tap_action else {})}]}
        domain, _, service = call[0].partition('.')
        tap = ha_action(kind='CallService', domain=domain, service=service,
                        entityId=f'{entity.partition(".")[0]}.s1', serviceData=call[1])
        now = {entity: types.SimpleNamespace(state=value, attributes=attributes)}
        action = wall.resolve_tap(card, tap, now, unit)
        called = wall.service_call(action)
        if called is None:
            return action['kind']
        self.assertEqual(entity, called[2].pop('entity_id'))
        return called[1:]

    def test_a_thermostats_steps_start_from_its_set_point_now(self):
        plus, minus = (('climate.set_temperature', {'temperature': t}) for t in (20.5, 19.5))
        hall = 'thermostat', 'climate.hall'
        self.assertEqual(('set_temperature', {'temperature': 23.5}), self.control(*hall, plus, 'heat', temperature=23))
        self.assertEqual(('set_temperature', {'temperature': 22}),
                         self.control(*hall, minus, 'heat', temperature=23, target_temp_step=1))
        self.assertEqual(('set_temperature', {'temperature': 71}),
                         self.control(*hall, plus, 'heat', unit='\u00b0F', temperature=70, min_temp=45, max_temp=95))
        self.assertEqual(('set_temperature', {'temperature': 28}),
                         self.control(*hall, plus, 'heat', temperature=28, max_temp=28))
        # Off, it has none; and a set point of the template's own is not a step.
        self.assertEqual('MoreInfo', self.control(*hall, plus, 'off', temperature=None))
        self.assertEqual('MoreInfo', self.control(
            *hall, ('climate.set_temperature', {'temperature': 35}), 'heat', temperature=23))

    def test_the_card_asks_before_its_controls_too(self):
        card = {'type': 'thermostat', 'entity': 'climate.hall',
                'tap_action': {'action': 'more-info', 'confirmation': {'text': 'Sure?'}}}
        tap = ha_action(kind='CallService', domain='climate', service='set_temperature',
                        entityId='climate.s0', serviceData={'temperature': 20.5})
        now = {'climate.hall': types.SimpleNamespace(state='heat', attributes={'temperature': 23})}
        action = wall.resolve_tap(card, tap, now)
        self.assertEqual(('CallService', {'text': 'Sure?'}), (action['kind'], action['confirmation']))

    def test_other_cards_controls(self):
        damp, lamp, tv = ('humidifier', 'humidifier.a'), ('light', 'light.b'), ('media-control', 'media_player.tv')
        self.assertEqual(('set_humidity', {'humidity': 45}), self.control(
            *damp, ('humidifier.set_humidity', {'humidity': 55.0}), 'on', humidity=40))
        self.assertEqual(('turn_on', {'brightness': 255}), self.control(
            *lamp, ('light.turn_on', {'brightness': 153}), 'on', brightness=240))
        self.assertEqual(('turn_off', {}), self.control(*lamp, ('light.turn_off', {}), 'on'))
        self.assertEqual(('media_pause', {}), self.control(*tv, ('media_player.media_play', {}), 'playing'))
        self.assertEqual(('media_next_track', {}), self.control(*tv, ('media_player.media_next_track', {}), 'playing'))
        self.assertEqual(('toggle', {}), self.control(*tv, ('media_player.play_media', {}), 'playing'))
        # A control is its own card's: a tile's design can't send one.
        self.assertEqual(('toggle', {}), self.control('tile', 'light.b', ('light.turn_off', {}), 'on'))

    def test_the_designs_still_send_what_the_controls_are_known_by(self):
        """The made-up entities the app's converters make these designs for."""
        cards = Path(__file__).resolve().parents[2] / 'rc-converter/src/commonMain/kotlin/ee/schimke/ha/rc/cards'
        for name, lines in {
            'ThermostatCardConverter': ['put("temperature", "20")', '?: 0.5f'],
            'HumidifierCardConverter': ['put("humidity", "50")', 'stepperActions(entity?.entityId, target, 5f)'],
            'LightCardConverter': ['mapOf("brightness" to "128")', 'val step = 25f'],
        }.items():
            source = (cards / f'{name}.kt').read_text()
            for line in lines:
                self.assertIn(line, source, f'{name}: change CONTROLS in wall_api.py and embed/ha-card.js too')

    def test_a_template_never_picks_the_service(self):
        evil = ha_action(kind='CallService', domain='alarm_control_panel', service='alarm_disarm',
                         entityId='lock.s0', serviceData={'code': '1234'})
        self.assertEqual(('homeassistant', 'toggle', {'entity_id': 'lock.front'}),
                         wall.service_call(wall.resolve_tap(self.doors, evil)))
        # A slot of the wrong domain, or past the card's slots, is the card's own tap.
        for slot in ('light.s0', 'lock.s7', 'lock.front'):
            self.assertEqual({'kind': 'Toggle', 'entity_id': 'lock.front'},
                             wall.resolve_tap(self.doors, ha_action(kind='Toggle', entityId=slot)), slot)
        self.assertEqual({'kind': 'Toggle', 'entity_id': 'lock.front'}, wall.resolve_tap(self.doors, 'not json'))

    def test_a_configured_action_carries_its_target_and_data(self):
        self.assertEqual(('fan', 'turn_on', {'percentage': 50, 'entity_id': 'fan.ceiling'}),
                         wall.service_call(wall.resolve_tap(self.fan)))

    def test_a_confirmation_is_this_users_question(self):
        card = {'type': 'tile', 'entity': 'cover.garage', 'tap_action': {
            'action': 'toggle', 'confirmation': {'text': 'Open it?', 'exemptions': [{'user': 'admin'}]}}}
        action = wall.resolve_tap(card)
        toggle = {'kind': 'Toggle', 'entity_id': 'cover.garage'}
        self.assertEqual({**toggle, 'confirmation': {'text': 'Open it?'}}, wall.shown_action(action, 'guest'))
        self.assertEqual(toggle, wall.shown_action(action, 'admin'))
        card['tap_action']['confirmation'] = True
        self.assertEqual({'text': 'Run this action?'}, wall.confirmation_for(wall.resolve_tap(card), 'admin'))
        card['tap_action']['confirmation'] = False
        self.assertEqual(toggle, wall.resolve_tap(card))

    def test_none_and_navigate_are_not_service_calls(self):
        card = {'type': 'tile', 'entity': 'light.a', 'tap_action': {'action': 'none'}}
        self.assertEqual({'kind': 'None'}, wall.resolve_tap(card))
        card['tap_action'] = {'action': 'navigate', 'navigation_path': '/home/lights'}
        self.assertEqual({'kind': 'Navigate', 'path': '/home/lights'}, wall.resolve_tap(card))
        self.assertIsNone(wall.service_call(wall.resolve_tap(card)))

    def test_remote_compose_wrapper_preserves_design_bindings_and_actions(self):
        config = {'views': [{'cards': [{
            'type': 'custom:remote-compose-card',
            'card': {'type': 'tile', 'entity': 'sensor.dw_state'},
            'design_id': 'pack:bosch-dishwasher',
            'template_url': '/designs/v1/blobs/abc.rc',
            'device_id': 'dw1',
            'card_style': 'braun',
            'grid_options': {'columns': 12, 'rows': 3},
            'bindings': {
                'sensor_operation_state': 'sensor.dw_state',
                'sensor_remaining': {'entity': 'sensor.dw_remaining', 'format': 'hhmm'},
            },
            'actions': {
                'start': 'button.dw_start',
                'eco_50': {'service': 'home_connect.start_program', 'data': {'program': 'Eco50'}},
            },
        }]}]}
        layout_card = wall.layout(config, None)['views'][0]['sections'][0]['cards'][0]
        self.assertEqual(layout_card['type'], 'tile')
        self.assertEqual(layout_card['design_id'], 'pack:bosch-dishwasher')
        self.assertEqual(layout_card['template_url'], '/designs/v1/blobs/abc.rc')
        self.assertEqual(layout_card['device_id'], 'dw1')
        self.assertEqual(layout_card['card_style'], 'braun')
        self.assertEqual(layout_card['w'], 12)
        self.assertEqual(layout_card['h'], 3)
        self.assertEqual(layout_card['entities'], ['sensor.dw_state', 'sensor.dw_remaining'])
        self.assertIn('sensor_remaining', layout_card['bindings'])
        self.assertIn('eco_50', layout_card['actions'])

        found = wall.find_card(config, 'v0.c0')
        self.assertEqual(found['design_id'], 'pack:bosch-dishwasher')
        self.assertEqual(found['template_url'], '/designs/v1/blobs/abc.rc')
        stripped = wall.strip_wrapper_meta(found)
        self.assertNotIn('design_id', stripped)
        self.assertNotIn('bindings', stripped)
        self.assertEqual(stripped['entity'], 'sensor.dw_state')

        # Semantic actions resolve via the card's configured actions: map.
        self.assertEqual(
            ('button', 'press', {'entity_id': 'button.dw_start'}),
            wall.service_call(wall.resolve_tap(found, 'start')),
        )
        self.assertEqual(
            ('home_connect', 'start_program', {'program': 'Eco50', 'entity_id': 'sensor.dw_state'}),
            wall.service_call(wall.resolve_tap(found, json.dumps({'name': 'eco_50'}))),
        )
        # Untrusted HaAction.CallService is still ignored.
        evil = ha_action(kind='CallService', domain='lock', service='unlock', entityId='sensor.s0')
        self.assertEqual({'kind': 'MoreInfo', 'entity_id': 'sensor.dw_state'}, wall.resolve_tap(found, evil))


class DetailsTest(unittest.TestCase):
    def config(self, entity, state, **attributes):
        return wall.details_config(entity, state, attributes, '\u00b0C')

    def cards(self, config, kind):
        return [c for s in config['views'][0]['sections'] for c in s['cards'] if c['type'] == kind]

    def test_the_path_names_the_entity(self):
        self.assertEqual('light.hall', wall.details_entity(wall.details_path('light.hall')))
        for other in (None, 'wall', 'terrazzo-details.', 'terrazzo-details.nothing'):
            with self.subTest(other):
                self.assertIsNone(wall.details_entity(other))

    def test_a_number_has_graphs_of_a_day_and_a_week(self):
        config = self.config('sensor.t', '20', unit_of_measurement='\u00b0C', friendly_name='Hall')
        graphs = self.cards(config, 'history-graph')
        self.assertEqual([24, 168], [g['hours_to_show'] for g in graphs])
        self.assertEqual({'entity': 'sensor.t', 'attribute': None, 'unit': '\u00b0C'},
                         next(iter(wall.reading_sources(graphs[0]).values())))
        self.assertEqual([], wall.changes_of({'cards': self.cards(config, 'markdown')}))

    def test_a_thermostat_has_graphs_of_its_temperatures_and_its_changes(self):
        config = self.config('climate.hall', 'heat', current_temperature=19, temperature=21)
        graph = self.cards(config, 'history-graph')[0]
        self.assertEqual(['Current', 'Target'], [row['name'] for row in graph['entities']])
        self.assertEqual(['climate.hall'], wall.changes_of({'cards': self.cards(config, 'markdown')}))
        self.assertEqual(1, len(self.cards(config, 'thermostat')))

    # A page of each kind, with all that it can have on one screen.
    PAGES = {
        'thermostat': ('climate.a', 'heat', {'current_temperature': 19, 'temperature': 21}),
        'humidifier': ('humidifier.a', 'on', {'current_humidity': 52, 'humidity': 45}),
        'light': ('light.a', 'on', {}),
        'media player': ('media_player.a', 'playing', {}),
        'weather': ('weather.a', 'sunny', {'temperature': 3}),
        'number': ('sensor.a', '20', {'unit_of_measurement': 'W'}),
        'door': ('binary_sensor.a', 'on', {}),
        'cover': ('cover.a', 'open', {'current_position': 4}),
    }
    # What an entity can say of itself that takes the most room: short lines, and ones that wrap.
    ATTRIBUTES = (
        {f'fan_mode_{i}': 'auto' for i in range(12)},
        {f'swing_horizontal_mode_{i}': 'x' * 40 for i in range(12)},
        {f'a_name_of_no_more_than_40_letters_abcd{i}': 'to and fro ' * 3 + 'again' for i in range(9)},
        {'fan_mode': 'auto', **{f'swing_horizontal_mode_{i}': 'x' * 40 for i in range(12)}},
    )

    def assert_fits(self, config, text, said='Open'):
        """Each column of [config]'s page is no taller than the screen, with [text] for its attributes and
        as many changes to [said] as it can show, and the page is one screen."""
        now = datetime.datetime(2026, 12, 30, 9, 0)
        changes = [(now - datetime.timedelta(days=2, hours=i), said) for i in range(wall.LONG_CHANGES_ROOM)]
        texts = {}
        for si, section in enumerate(config['views'][0]['sections']):
            cards = []
            for ci, card in enumerate(section['cards']):
                if wall.has_template(card):
                    card = texts[f'v0.s{si}.c{ci}'] = {**card, 'content': text}
                for entity in wall.changes_of(card):
                    card = wall.with_changes(card, {entity: wall.changes_text(changes, now)})
                cards.append(card)
            # A column of an 800 dp wide panel, beside its scroll bar.
            tall = wall.drawn_height({'type': 'vertical-stack', 'cards': cards}, 384)
            self.assertLessEqual(tall, 480, ('left', 'right')[si])
        view = wall.screens(wall.layout(config, None), 480, width=776, config=config, texts=texts)['views'][0]
        self.assertEqual(1, len(view['screens']))

    def test_details_fit_one_screen(self):
        for name, (entity, state, attributes) in self.PAGES.items():
            with self.subTest(name):
                config = self.config(entity, state, **attributes)
                (text,) = [c['content'] for c in self.cards(config, 'markdown') if wall.has_template(c)]
                lines = int(re.search(r'namespace\(left=(\d+)\)', text)[1])
                self.assert_fits(config, '\n'.join(['Updated Wed 30 Dec, 18:28', *['Fan mode: auto'] * lines]))

    def test_details_with_long_words_fit_one_screen(self):
        try:
            import jinja2
        except ImportError:
            self.skipTest('needs jinja2, as Home Assistant has')
        env = jinja2.Environment()
        env.filters['as_local'] = lambda at: at
        env.tests['match'] = lambda value, pattern: re.match(pattern, value) is not None
        env.globals['as_datetime'] = lambda value, default: datetime.datetime.fromisoformat(value)
        at = datetime.datetime(2026, 12, 30, 18, 28)
        for name, (entity, state, own) in self.PAGES.items():
            for attributes in self.ATTRIBUTES:
                with self.subTest(name, attributes=list(attributes.items())[:2]):
                    config = self.config(entity, state, **own)
                    (text,) = [c['content'] for c in self.cards(config, 'markdown') if wall.has_template(c)]
                    now = types.SimpleNamespace(last_updated=at, attributes={**own, **attributes})
                    said = env.from_string(text).render(states={entity: now})
                    self.assertGreater(len(said.splitlines()), 1)
                    self.assert_fits(config, said, said='A state of very many words, ' * 5)

    WEATHER = {'temperature': 3.9, 'temperature_unit': '\u00b0C', 'humidity': 80, 'wind_speed': 20.2,
               'wind_speed_unit': 'km/h', 'pressure': 993.9, 'pressure_unit': 'hPa'}

    def test_the_weather_has_graphs_of_all_its_card_shows(self):
        day, week = self.cards(self.config('weather.home', 'cloudy', **self.WEATHER), 'history-graph')
        for graph in (day, week):
            self.assertEqual(['Temperature', 'Humidity', 'Wind', 'Pressure'], [r['name'] for r in graph['entities']])
            self.assertEqual(['\u00b0C', '%', 'km/h', 'hPa'], [s['unit'] for s in wall.reading_sources(graph).values()])

    def test_a_tap_on_the_weathers_details_does_not_open_them_again(self):
        (card,) = self.cards(self.config('weather.home', 'cloudy', **self.WEATHER), 'weather-forecast')
        self.assertEqual('None', wall.resolve_tap(card)['kind'])

    def test_the_weathers_last_day_is_on_the_first_screen_and_its_week_on_the_next(self):
        config = self.config('weather.home', 'cloudy', **self.WEATHER)
        texts = {'v0.s0.c2': {'type': 'markdown', 'content': 'Updated\nDew point: 0.7\nUv index: 0'}}
        layout = wall.screens(wall.layout(config, None), 480, width=776, config=config, texts=texts)
        first, second = layout['views'][0]['screens']
        self.assertEqual(['v0.s0.c0', 'v0.s0.c1', 'v0.s0.c2', 'v0.s0.c3', 'v0.s1.c0', 'v0.s1.c1', 'v0.s1.c2'], first['cards'])
        self.assertEqual(['v0.s1.c3'], second['cards'])

    def test_history_is_beside_the_entity_though_it_fits_below(self):
        config = self.config('sensor.t', '20', unit_of_measurement='W')
        texts = {'v0.s0.c2': {'type': 'markdown', 'content': 'Updated'}}
        layout = wall.layout(config, None)
        found = wall.screens(layout, 480, width=800, config=config, texts=texts)['views'][0]['screens']
        screen = wall.find_card(config, found[0]['id'])
        self.assertEqual(1, len(found), found)
        columns = screen['cards'][0]['cards']
        self.assertEqual(['sensor.t', wall.READING + 'back'], wall.entity_ids(columns[0]))
        self.assertEqual(2, len(wall.entity_ids(columns[1])))

    def test_every_reading_on_a_screen_has_its_own_entity(self):
        config = self.config('climate.hall', 'heat', current_temperature=19, temperature=21)
        rows = [row['entity'] for g in self.cards(config, 'history-graph') for row in g['entities']]
        self.assertEqual(4, len(set(rows)))

    def test_what_could_open_a_door_only_shows(self):
        config = self.config('cover.garage', 'closed')
        tile, back = self.cards(config, 'tile')
        self.assertIsNone(wall.service_call(wall.resolve_tap(tile)))
        self.assertEqual({'kind': 'Navigate', 'path': '/terrazzo-details.cover.garage/back'}, wall.resolve_tap(back))

    def test_a_tap_beside_the_buttons_of_a_screen_does_nothing(self):
        config = self.config('switch.boiler', 'on')
        for cards in ([c for s in config['views'][0]['sections'] for c in s['cards']],
                      [{'type': 'tile', 'entity': 'switch.a'}, {'type': 'tile', 'entity': 'switch.b'}]):
            row = {'type': 'horizontal-stack', 'cards': cards}
            tap = wall.resolve_tap({'type': 'vertical-stack', 'cards': [row]})
            self.assertIsNone(wall.service_call(tap))

    def test_a_reading_is_the_attribute_as_a_state(self):
        def read(entity, attribute, state, **attributes):
            return wall.reading({'entity': entity, 'attribute': attribute}, state, attributes)
        self.assertEqual('21.5', read('climate.a', 'temperature', 'heat', temperature=21.5))
        self.assertEqual('21', read('climate.a', 'temperature', 'heat', temperature=21.0))
        self.assertEqual('unavailable', read('climate.a', 'temperature', 'off', temperature=None))
        self.assertEqual('0', read('fan.a', 'percentage', 'off', percentage=None))
        self.assertEqual('7', read('sensor.a', None, '7'))
        self.assertEqual('Go', wall.reading({'entity': 'sensor.a', 'says': 'Go'}, '7', {}))

    def test_only_a_new_state_is_a_change(self):
        points = [(1, 'on'), (2, 'on'), (3, 'off'), (4, 'on')]
        self.assertEqual([(4, 'on'), (3, 'off'), (1, 'on')], wall.last_changes(points, 0))
        self.assertEqual([(4, 'on')], wall.last_changes(points, 0, 1))
        self.assertEqual([(4, 'on'), (3, 'off')], wall.last_changes(points, 1), 'what it was at first is no change')

    def test_changes_say_the_day(self):
        now = datetime.datetime(2026, 12, 30, 9, 0)
        at = [datetime.datetime(2026, 12, day, 8, 5) for day in (30, 29, 27)]
        self.assertEqual(['Today 08:05  Open', 'Yesterday 08:05  Closed', 'Sun 27 Dec 08:05  Open'],
                         wall.changes_text(list(zip(at, ('Open', 'Closed', 'Open'))), now).splitlines())
        self.assertIn('Nothing', wall.changes_text([], now))

    def test_a_change_is_one_line(self):
        at = datetime.datetime(2026, 12, 27, 8, 5)
        line = wall.changes_text([(at, 'Waiting for somebody to empty the machine')], at + datetime.timedelta(days=3))
        self.assertEqual('Sun 27 Dec 08:05  Waiting for somebody to em…', line)
        self.assertEqual(45, len(line))

    def test_changes_take_only_the_room_they_have(self):
        card = {'cards': [{'type': 'markdown', wall.CHANGES_OF: 'lock.a', 'content': '-\n-'}]}
        self.assertEqual({'cards': [{'type': 'markdown', 'content': 'a\nb'}]},
                         wall.with_changes(card, {'lock.a': 'a\nb\nc'}))

    def test_a_design_server_is_not_sent_our_own_keys(self):
        config = self.config('climate.hall', 'heat', temperature=21)
        self.assertNotIn('terrazzo_reading_of', str(wall.without_own_keys(config['views'])))
        self.assertNotIn('terrazzo_changes_of', str(wall.without_own_keys(config['views'])))


class LowScreenTest(unittest.TestCase):
    """A panel drawn at twice the size has a screen of 400 by 240 dp."""

    def screens(self, cards):
        config = {'views': [{'type': 'sections', 'sections': [{'cards': cards}]}]}
        found = wall.screens(wall.layout(config, 'x'), 240, width=400, config=config)['views'][0]['screens']
        return [s['cards'] for s in found], [wall.screen_card(config, s['id']) for s in found]

    def test_its_screens_are_full_and_do_not_overlap(self):
        cards = [{'type': 'heading', 'heading': 'Rooms'}] + [{'type': 'tile', 'entity': f'light.l{i}'} for i in range(12)]
        ids, drawn = self.screens(cards)
        self.assertEqual([7, 6], [len(some) for some in ids])
        self.assertEqual(13, len({i for some in ids for i in some}))
        for screen in drawn:
            self.assertLessEqual(wall.drawn_height(screen, 400), 240)

    def test_a_screen_of_small_cards_has_no_more_entities_than_a_panel_can_draw(self):
        cards = [{'type': 'tile', 'entity': f'light.l{i}', 'grid_options': {'columns': 3, 'rows': 1}} for i in range(24)]
        ids, _ = self.screens(cards)
        self.assertEqual([12, 12], [len(some) for some in ids])

    def test_a_dials_buttons_are_beside_it_where_there_is_no_room_below(self):
        low, tall = (1, 1, 400, 240, None), (1, 1, 800, 480, None)
        for kind in ('thermostat', 'humidifier', 'light'):
            card = {'type': 'vertical-stack', 'cards': [{'type': kind, 'entity': 'x.y'}]}
            with self.subTest(kind):
                self.assertEqual('beside', wall.panel_card(card, low)['cards'][0]['controls'])
                self.assertEqual(card, wall.panel_card(card, tall))
        pair = {'type': 'horizontal-stack', 'cards': [{'type': 'light', 'entity': 'x.y'}] * 2}
        self.assertEqual(pair, wall.panel_card(pair, low), 'half the width has no room beside either')


class TouchedTest(unittest.TestCase):
    tiles = {'type': 'horizontal-stack', 'cards': [
        {'type': 'tile', 'entity': 'light.a'}, {'type': 'tile', 'entity': 'light.b'}]}
    dial = {'type': 'thermostat', 'entity': 'climate.a'}
    rows = {'type': 'entities', 'entities': ['light.a', 'light.b', 'light.c']}

    def test_an_actions_slot_comes_first(self):
        held = ha_action(kind='Toggle', entityId='light.s1')
        self.assertEqual('light.b', wall.touched_entity(self.tiles, held, (10, 10, 400)))

    def test_without_an_action_it_is_what_is_drawn_there(self):
        card = {'type': 'vertical-stack', 'cards': [self.tiles, self.dial]}
        for at, entity in (((10, 20, 400), 'light.a'), ((390, 20, 400), 'light.b'),
                           ((200, 150, 400), 'climate.a'), ((200, 900, 400), None)):
            with self.subTest(at):
                self.assertEqual(entity, wall.touched_entity(card, None, at))

    def test_with_larger_text_it_is_further_down(self):
        card = {'type': 'vertical-stack', 'cards': [
            {'type': 'tile', 'entity': f'light.{name}'} for name in 'abcd']}
        body = {'x': 10, 'y': 200, 'width': 533}
        self.assertEqual('light.d', wall.touched_entity(card, None, wall.touched_at(body)))
        self.assertEqual('light.c', wall.touched_entity(card, None, wall.touched_at({**body, 'font_scale': 4 / 3})))

    def test_a_row_of_a_list(self):
        self.assertEqual('light.a', wall.touched_entity(self.rows, None, (50, 12, 400)))
        bottom = wall.drawn_height(self.rows, 400) - 12
        self.assertEqual('light.c', wall.touched_entity(self.rows, None, (50, bottom, 400)))

    def test_without_a_place_only_a_card_of_one_entity_has_one(self):
        self.assertEqual('climate.a', wall.touched_entity(self.dial))
        self.assertIsNone(wall.touched_entity(self.tiles))

    def test_a_place_needs_all_its_numbers(self):
        self.assertEqual((1.0, 2.0, 400.0, 1), wall.touched_at({'x': 1, 'y': 2, 'width': 400}))
        for body in ({}, {'x': 1, 'y': 2}, {'x': 'a', 'y': 2, 'width': 400}, {'x': 1, 'y': 2, 'width': 0}):
            with self.subTest(body):
                self.assertIsNone(wall.touched_at(body))


class ValueStoreTest(unittest.TestCase):
    def test_the_first_poll_gets_everything_then_only_changes(self):
        store = wall.ValueStore(epoch=7)
        store.update('a', 'sha1', '/rc/sha1', True, {'light.s0.is_on': True, 'light.s0.state': 'On'})
        store.update('b', 'sha2', '/rc/sha2', True, {'sensor.s0.state': '21 °C'})
        first = store.changes(['a', 'b'], store.since(''))
        self.assertEqual({'design': 'sha1', 'rc': '/rc/sha1', 'exact': True,
                          'values': {'light.s0.is_on': True, 'light.s0.state': 'On'}}, first['a'])
        cursor = store.cursor()
        self.assertEqual({}, store.changes(['a', 'b'], store.since(cursor)))

        self.assertFalse(store.update('a', 'sha1', '/rc/sha1', True, {'light.s0.is_on': True, 'light.s0.state': 'On'}))
        self.assertTrue(store.update('a', 'sha1', '/rc/sha1', True, {'light.s0.is_on': False, 'light.s0.state': 'Off'}))
        self.assertEqual({'a': {'values': {'light.s0.is_on': False, 'light.s0.state': 'Off'}}},
                         store.changes(['a', 'b'], store.since(cursor)))

    def test_a_new_design_comes_whole(self):
        store = wall.ValueStore(epoch=1)
        store.update('a', 'sha1', '/rc/sha1', True, {'x': 1})
        cursor = store.cursor()
        store.update('a', 'sha9', '/rc/sha9', False, {'x': 1})
        self.assertEqual('sha9', store.changes(['a'], store.since(cursor))['a']['design'])

    def test_types_matter(self):
        store = wall.ValueStore(epoch=1)
        store.update('a', 's', 'r', True, {'x': 1})
        self.assertTrue(store.update('a', 's', 'r', True, {'x': 1.0}))

    def test_a_cursor_from_another_epoch_is_answered_in_full(self):
        store = wall.ValueStore(epoch=2)
        store.update('a', 's', 'r', True, {'x': 1})
        for cursor in ('1-5', 'garbage', '', '2-x'):
            self.assertEqual(0, store.since(cursor), cursor)
        self.assertFalse(store.is_current('1-5'))
        self.assertTrue(store.is_current(store.cursor()))

    def test_errors_are_reported_once(self):
        store = wall.ValueStore(epoch=1)
        self.assertTrue(store.fail('a', 'No design'))
        self.assertFalse(store.fail('a', 'No design'))
        self.assertEqual({'a': {'error': 'No design'}}, store.changes(['a'], 0))


class PictureTest(unittest.TestCase):
    glance = {'type': 'picture-glance', 'entities': ['camera.front', 'person.ann', 'light.porch']}

    def test_a_slot_names_its_own_entity_by_position_and_domain(self):
        self.assertEqual('camera.front', wall.picture_entity(self.glance, 'camera.s0'))
        self.assertEqual('person.ann', wall.picture_entity(self.glance, 'person.s1'))
        for slot in ('camera.s1', 'camera.s9', 'camera.front', '../x', '', None):
            self.assertIsNone(wall.picture_entity(self.glance, slot), slot)

    def test_values_point_at_the_slots_with_pictures_and_move_with_them(self):
        values = wall.picture_values(None, 'v0.c0', self.glance, {
            'camera.front': '/api/camera_proxy/camera.front?token=a', 'person.ann': '/local/ann.png'})
        self.assertEqual({'camera.s0.picture_url', 'person.s1.picture_url'}, set(values))
        self.assertTrue(values['camera.s0.picture_url'].startswith(
            '/api/terrazzo/wall/v1/pictures/lovelace/v0.c0/camera.s0?v='))
        moved = wall.picture_values(None, 'v0.c0', self.glance, {
            'camera.front': '/api/camera_proxy/camera.front?token=b'})
        self.assertNotEqual(values['camera.s0.picture_url'], moved['camera.s0.picture_url'])

    def test_sources(self):
        self.assertEqual(('local', '/local/a.png'), wall.picture_source('/local/a.png'))
        self.assertEqual(('remote', 'https://x/a.png'), wall.picture_source('https://x/a.png'))
        for bad in ('//evil/a.png', 'file:///etc/passwd', 'a.png', '', None):
            self.assertIsNone(wall.picture_source(bad), bad)

    def test_the_query(self):
        self.assertEqual((None, None, 'contain', None), wall.picture_query({}))
        self.assertEqual((320, 240, 'cover', 'jpeg'),
                         wall.picture_query({'w': '320', 'h': '240', 'fit': 'cover', 'format': 'jpg'}))
        for bad in ({'w': '0'}, {'h': '99999'}, {'w': '-1'}, {'fit': 'stretch'}, {'format': 'gif'}):
            with self.assertRaises(wall.WallError):
                wall.picture_query(bad)

    def test_boxes(self):
        # Contain: all of it, inside the box.
        self.assertEqual((320, 180, None), wall.picture_box(1920, 1080, 320, 320, 'contain'))
        # Cover: the box filled, centred crop.
        self.assertEqual((569, 320, (124, 0, 444, 320)), wall.picture_box(1920, 1080, 320, 320, 'cover'))
        # One side: the other follows.
        self.assertEqual((640, 360, None), wall.picture_box(1920, 1080, 640, None, 'contain'))
        # Never scaled up.
        self.assertEqual((100, 50, None), wall.picture_box(100, 50, 400, 400, 'contain'))
        self.assertEqual((100, 50, (0, 0, 100, 50)), wall.picture_box(100, 50, 400, 400, 'cover'))
        self.assertEqual((1920, 1080, None), wall.picture_box(1920, 1080, None, None, 'contain'))

    def test_read_bounded_collects_multiple_chunks_and_enforces_limit(self):
        import asyncio

        class FakeStream:
            def __init__(self, chunks):
                self._chunks = list(chunks)
                self.reads = []

            async def read(self, n):
                self.reads.append(n)
                if not self._chunks:
                    return b''
                chunk = self._chunks.pop(0)
                if len(chunk) > n:
                    self._chunks.insert(0, chunk[n:])
                    return chunk[:n]
                return chunk

        # Multi-chunk body within limit is assembled in full (not truncated after the first chunk).
        stream = FakeStream([b'abc', b'def', b'gh'])
        self.assertEqual(b'abcdefgh', asyncio.run(wall.read_bounded(stream, 8)))
        self.assertEqual([9, 6, 3, 1], stream.reads)

        # Body exceeding limit across chunks raises 502 without reading the rest of the stream.
        oversized = FakeStream([b'1234', b'5678', b'9', b'ignored'])
        with self.assertRaises(wall.WallError) as ctx:
            asyncio.run(wall.read_bounded(oversized, 8))
        self.assertEqual(502, ctx.exception.status)
        self.assertEqual([b'ignored'], oversized._chunks)


class FontTest(unittest.TestCase):
    sha = 'a' * 64
    manifest = {'families': [
        {'name': 'digital7', 'role': 'display',
         'fonts': [{'file': 'digital7.ttf', 'weight': 400, 'style': 'italic', 'sha256': 'a' * 64}]},
        {'name': 'broken', 'fonts': [{'file': 'x.ttf'}]},
    ]}

    def test_faces_are_fetched_by_hash(self):
        out = wall.font_manifest(self.manifest)
        self.assertEqual(['digital7'], [f['name'] for f in out['families']])
        self.assertEqual(f'/api/terrazzo/wall/v1/fonts/{self.sha}.ttf', out['families'][0]['fonts'][0]['url'])
        self.assertEqual('italic', out['families'][0]['fonts'][0]['style'])

    def test_a_hash_finds_its_file(self):
        self.assertEqual('digital7.ttf', wall.font_file(self.manifest, self.sha))
        self.assertIsNone(wall.font_file(self.manifest, 'b' * 64))
        sneaky = {'families': [{'fonts': [{'file': '../secrets', 'sha256': self.sha}]}]}
        self.assertIsNone(wall.font_file(sneaky, self.sha))
        self.assertTrue(wall.FONT_FILE.match(f'{self.sha}.woff2'))
        self.assertFalse(wall.FONT_FILE.match('fonts.json'))


class QueryTest(unittest.TestCase):
    def test_wait_is_clamped(self):
        self.assertEqual(wall.DEFAULT_WAIT, wall.clamp_wait(None))
        self.assertEqual(0, wall.clamp_wait('-3'))
        self.assertEqual(wall.MAX_WAIT, wall.clamp_wait('9999'))

    def test_cards_are_limited_to_the_dashboards(self):
        self.assertEqual(['a', 'b'], wall.parse_card_ids('', ['a', 'b']))
        self.assertEqual(['b'], wall.parse_card_ids('b,zzz,', ['a', 'b']))



class PlayerTest(unittest.TestCase):
    def test_no_display_is_a_full_player(self):
        self.assertIsNone(wall.player(None, None))
        self.assertIsNone(wall.player('', ''))

    def test_a_display_is_density_and_font_scale(self):
        self.assertEqual((1.0, 1.0, None, None, None, None), wall.player('1', None))
        self.assertEqual((2.0, 1.3, None, None, None, None), wall.player('2', '1.3'))
        self.assertEqual((1.0, 1.5, None, None, None, None), wall.player(None, '1.5'))

    def test_nonsense_is_ignored_not_an_error(self):
        self.assertIsNone(wall.player('abc', '-1'))
        self.assertEqual((1.0, 1.0, None, None, None, None), wall.player('0', '1'))
        self.assertEqual((3.0, 1.0, None, None, None, None), wall.player('3', '99'))

    def test_a_whole_screen_is_both_sides_or_neither(self):
        self.assertEqual((1.0, 1.0, 800, 480, None, None), wall.player('1', '1', '800', '480'))
        self.assertEqual((1.0, 1.0, None, None, None, None), wall.player('1', '1', '800', None))
        self.assertEqual((1.0, 1.0, None, None, None, None), wall.player('1', '1', '0', '480'))
        # A profile by name; anything that isn't a name is dropped.
        self.assertEqual((1.0, 1.0, None, None, 'kobento-mcu', None), wall.player('1', '1', profile='kobento-mcu'))
        self.assertEqual((1.0, 1.0, None, None, None, None), wall.player('1', '1', profile='../etc'))
        self.assertEqual((1.0, 1.0, None, None, None, None), wall.player('1', '1', profile='Kobento MCU'))
        # How many pixels a dp is, for one that enlarges the drawing itself.
        self.assertEqual(1.5, wall.player('1', '1', '533', '320', scale='1.5')[5])
        self.assertIsNone(wall.player('1', '1', '533', '320', scale='-1')[5])
        # A size alone doesn't make a small player.
        self.assertIsNone(wall.player(None, None, '800', '480'))

    def test_a_color_is_six_hex_digits(self):
        self.assertEqual('#1c1c1c', wall.color('1C1C1C'))
        for bad in (None, '', '#000000', 'black', '00000', '0000000', '000000\n'):
            self.assertIsNone(wall.color(bad))


class HiddenTest(unittest.TestCase):
    def test_hidden_then_shown_again(self):
        store = wall.ValueStore(epoch=1)
        self.assertTrue(store.hide('c'))
        self.assertFalse(store.hide('c'))
        self.assertEqual(store.changes(['c'], 0), {'c': {'hidden': True}})
        self.assertTrue(store.update('c', 'sha', '/b', True, {'a.s0.state': 'x'}))
        self.assertEqual(store.changes(['c'], 1)['c']['design'], 'sha')


class ConditionalTest(unittest.TestCase):
    STATES = {'sensor.oven': '200', 'binary_sensor.door': 'on', 'input_number.limit': '150'}

    def shown(self, card):
        return wall.shown_card(card, self.STATES.get)

    def cond(self, conditions):
        return {'type': 'conditional', 'conditions': conditions,
                'card': {'type': 'tile', 'entity': 'sensor.oven'}}

    def test_a_met_condition_shows_the_inner_card(self):
        card = self.cond([{'entity': 'binary_sensor.door', 'state': 'on'}])
        self.assertEqual(self.shown(card), {'type': 'tile', 'entity': 'sensor.oven'})

    def test_an_unmet_or_missing_condition_hides_it(self):
        self.assertIsNone(self.shown(self.cond([{'entity': 'binary_sensor.door', 'state_not': ['on']}])))
        self.assertIsNone(self.shown(self.cond([{'entity': 'binary_sensor.gone', 'state': 'on'}])))

    def test_numeric_state_reads_a_number_or_an_entity(self):
        self.assertIsNotNone(self.shown(self.cond([{'condition': 'numeric_state', 'entity': 'sensor.oven', 'above': 100}])))
        self.assertIsNone(self.shown(self.cond([{'condition': 'numeric_state', 'entity': 'sensor.oven', 'below': 'input_number.limit'}])))

    def test_visibility_hides_a_card_with_its_section_or_wrapper(self):
        door = [{'condition': 'state', 'entity': 'binary_sensor.door', 'state': 'off'}]
        tile = {'type': 'tile', 'entity': 'sensor.oven'}
        self.assertIsNone(self.shown({**tile, 'visibility': door}))
        self.assertEqual(self.shown({'type': 'vertical-stack', 'cards': [tile, {**tile, 'visibility': door}]}),
                         {'type': 'vertical-stack', 'cards': [tile]})
        # A shown child comes without its conditions, so the stack still has a design.
        shut = {**self.STATES, 'binary_sensor.door': 'off'}
        self.assertEqual(wall.shown_card({'type': 'grid', 'cards': [{**tile, 'visibility': door}]}, shut.get),
                         {'type': 'grid', 'cards': [tile]})
        wrapped = {'type': 'custom:remote-compose-card', 'card': tile, 'visibility': door}
        config = {'views': [{'type': 'sections', 'sections': [
            {'cards': [tile], 'visibility': door}, {'cards': [wrapped, tile]}]}]}
        for cid in ('v0.s0.c0', 'v0.s1.c0'):
            card = wall.find_card(config, cid)
            self.assertIsNone(self.shown(card))
            self.assertIn('binary_sensor.door', wall.watched_entities(card))
            self.assertEqual(wall.shown_card(card, shut.get), tile)
        self.assertEqual(self.shown(wall.find_card(config, 'v0.s1.c1')), tile)

    def test_visibility_by_user_and_what_cannot_be_checked(self):
        tile = {'type': 'tile', 'entity': 'sensor.oven'}
        theirs = {**tile, 'visibility': [{'condition': 'user', 'users': ['someone']}]}
        self.assertIsNone(wall.shown_card(theirs, self.STATES.get, 'me'))
        self.assertIsNotNone(wall.shown_card(theirs, self.STATES.get, 'someone'))
        # Unlike a conditional card's conditions, one that can't be checked hides nothing.
        phone = {**tile, 'visibility': [{'condition': 'screen', 'media_query': '(max-width: 767px)'}]}
        self.assertIsNotNone(self.shown(phone))
        gone = {**tile, 'visibility': [{'condition': 'state', 'entity': 'light.gone', 'state_not': 'on'}]}
        self.assertIsNotNone(self.shown(gone))

    def test_and_or_not(self):
        door = {'entity': 'binary_sensor.door', 'state': 'on'}
        off = {'entity': 'binary_sensor.door', 'state': 'off'}
        self.assertIsNotNone(self.shown(self.cond([{'condition': 'or', 'conditions': [off, door]}])))
        self.assertIsNone(self.shown(self.cond([{'condition': 'and', 'conditions': [off, door]}])))
        self.assertIsNotNone(self.shown(self.cond([{'condition': 'not', 'conditions': [off]}])))

    def test_nested_conditionals_unwrap(self):
        inner = self.cond([{'entity': 'binary_sensor.door', 'state': 'on'}])
        outer = {'type': 'conditional', 'conditions': [], 'card': inner}
        self.assertEqual(self.shown(outer)['type'], 'tile')

    def test_a_condition_only_home_assistant_can_evaluate_is_an_error(self):
        card = self.cond([{'condition': 'template', 'value_template': '{{ true }}'}])
        with self.assertRaises(wall.WallError):
            self.shown(card)

    def test_an_entity_threshold_is_watched_too(self):
        card = self.cond([{'condition': 'or', 'conditions': [
            {'condition': 'numeric_state', 'entity': 'sensor.oven', 'above': 'input_number.limit', 'below': 300}]}])
        self.assertEqual(wall.watched_entities(card), ['sensor.oven', 'input_number.limit'])

    def test_watched_entities_include_the_conditions(self):
        card = self.cond([{'condition': 'or', 'conditions': [{'entity': 'binary_sensor.door', 'state': 'on'}]}])
        self.assertEqual(wall.watched_entities(card), ['binary_sensor.door', 'sensor.oven'])


class PrintersTest(unittest.TestCase):
    """A made-up home with two printers, whose ids and names hold their serial numbers."""

    SERIALS = {'p1s_01p00a123456789': ('P1S_01P00A123456789', 'dev-p1s'), 'x1c_00m09a987654321': ('Workshop', 'dev-x1c')}

    def setUp(self):
        self.states, self.registered = {}, {}
        for prefix, (name, device) in self.SERIALS.items():
            self.printer(prefix, name, device)

    def printer(self, prefix, name, device):
        def add(ident, value, device=device, **attributes):
            entity = ident.replace('.', f'.{prefix}_', 1)
            self.states[entity] = types.SimpleNamespace(state=value, attributes={'friendly_name': f'{name} {ident}', **attributes})
            self.registered[entity] = wall.Registered(device, 'bambu_lab', name)

        add('sensor.print_progress', '40', friendly_name=f'{name} Print progress', unit_of_measurement='%')
        add('sensor.print_status', 'running')
        add('sensor.current_stage', 'printing')
        add('sensor.printer_name', '3DP-123-789')
        add('sensor.nozzle_temperature', '219', unit_of_measurement='\u00b0C')
        add('sensor.ip_address', '192.0.2.7')
        add('sensor.gcode_filename', 'secret-present.3mf')
        add('text.access_code', '12345678')
        add('camera.camera', 'idle', access_token='token')
        for button in ('pause', 'stop'):
            add(f'button.{button}_printing', 'unknown')
        add('button.resume_printing', 'unavailable')
        for ams in (1, 2):
            for tray in range(1, 5):
                add(f'sensor.ams_{ams}_tray_{tray}', 'PLA', f'{device}-ams{ams}', color='#FF8800FF', remain=50,
                    active=(ams, tray) == (2, 3), tag_uid='ABCD0100', tray_uuid='EF012345')

    def card(self, kind, **config):
        return {'type': f'custom:ha-bambulab-{kind}-card', **config}

    def found(self, card):
        return wall.with_printers(card, self.states, self.registered)

    def sent(self, card):
        return wall.sent_printers(self.found(card), self.states)

    def test_a_status_card_is_sent_its_printers_states_and_no_more(self):
        card, states = self.sent(self.card('print_status', printer='dev-p1s'))
        self.assertEqual(self.card('print_status', entity_prefix='printer1'), card)
        self.assertEqual({'sensor.printer1_print_progress', 'sensor.printer1_print_status', 'sensor.printer1_current_stage',
                          'sensor.printer1_nozzle_temperature'}, set(states))
        self.assertEqual({'state': '40', 'attributes': {'unit_of_measurement': '%', 'friendly_name': 'P1S Print progress'}},
                         states['sensor.printer1_print_progress'])

    def test_no_card_sends_a_serial_number_a_code_or_an_address(self):
        cards = [self.card(kind, **config) for kind, config in (
            ('print_status', {'printer': 'dev-p1s'}), ('print_control', {'printer': 'dev-p1s'}), ('skipobject', {'printer': 'dev-p1s'}),
            ('ams', {'ams': 'dev-p1s-ams2'}), ('spool', {'spool': 'sensor.p1s_01p00a123456789_ams_2_tray_1'}),
            ('print_status', {'entity': 'sensor.p1s_01p00a123456789_print_status'}),
            ('print_status', {'entity_prefix': 'p1s_01p00a123456789'}))]
        for card in cards:
            with self.subTest(card):
                sent = json.dumps(self.sent(card))
                self.assertIn('printer1', sent)
                for private in ('01p00a', 'dev-', '192.0.2', '12345678', 'token', 'ABCD0100', 'EF012345', 'secret', '3DP'):
                    self.assertNotIn(private.lower(), sent.lower())

    def test_a_devices_own_name_is_kept_without_a_serial_number(self):
        for name, said in (('Workshop', 'Workshop'), ('A1MINI_sn1', 'A1MINI'), ('Den 01P00A123456789', 'Den'), ('01P00A123456789', 'Bambu Lab printer')):
            self.setUp()
            self.printer('p1s_01p00a123456789', name, 'dev-p1s')
            states = self.sent(self.card('print_status', printer='dev-p1s'))[1]
            self.assertEqual(f'{said} Print status', states['sensor.printer1_print_status']['attributes']['friendly_name'])

    def test_a_name_the_owner_gave_the_printer_is_sent(self):
        self.states['sensor.p1s_01p00a123456789_printer_name'].state = 'Bob'
        self.assertEqual('Bob', self.sent(self.card('print_status', printer='dev-p1s'))[1]['sensor.printer1_printer_name']['state'])

    def test_an_ams_card_has_that_amss_trays(self):
        card, states = self.sent(self.card('ams', ams='dev-p1s-ams2'))
        self.assertEqual({f'sensor.printer1_ams_2_tray_{n}' for n in range(1, 5)}, set(states))
        self.assertIn('_ams_2_tray_', card['ams'])
        self.assertEqual({'color': '#FF8800FF', 'remain': 50, 'active': False}, states['sensor.printer1_ams_2_tray_1']['attributes'])

    def test_a_spool_card_has_the_spool_in_use_or_the_one_it_names(self):
        card, states = self.sent(self.card('spool', spool='dev-p1s-ams2'))
        self.assertEqual((['sensor.printer1_ams_2_tray_3'], 'sensor.printer1_ams_2_tray_3'), (list(states), card['spool']))
        card, states = self.sent(self.card('spool', spool='sensor.p1s_01p00a123456789_ams_1_tray_4'))
        self.assertEqual((['sensor.printer1_ams_1_tray_4'], 'sensor.printer1_ams_1_tray_4'), (list(states), card['spool']))

    def test_a_card_never_guesses_which_printer(self):
        for config in ({}, {'printer': 'gone'}):
            card = self.card('print_status', **config)
            self.assertEqual((card, {}), self.sent(card))
        for entity in [e for e in self.states if 'x1c' in e]:
            del self.states[entity], self.registered[entity]
        self.assertTrue(self.sent(self.card('print_status'))[1])

    def test_a_printer_the_user_may_not_read_is_not_another_one(self):
        for entity in [e for e in self.states if 'p1s' in e]:
            del self.states[entity]
            self.registered[entity] = self.registered[entity]._replace(allowed=False)
        self.assertEqual({}, self.sent(self.card('print_control', printer='dev-p1s'))[1])

    def test_another_integrations_progress_is_no_printers(self):
        self.states = {'sensor.dishwasher_print_status': types.SimpleNamespace(state='on', attributes={})}
        self.registered = {'sensor.dishwasher_print_status': wall.Registered('dev', 'other')}
        self.assertEqual({}, self.sent(self.card('print_status'))[1])

    def test_a_stack_keeps_its_cards_and_two_printers_in_one_are_refused(self):
        status = self.card('print_status', printer='dev-p1s')
        stack = {'type': 'vertical-stack', 'cards': [{'type': 'tile', 'entity': 'light.a'}, {'type': 'grid', 'cards': [status, self.card('ams', ams='dev-p1s-ams1')]}]}
        card, states = self.sent(stack)
        self.assertEqual({'type': 'tile', 'entity': 'light.a'}, card['cards'][0])
        self.assertEqual(['printer1'] * 2, [c['entity_prefix'] for c in card['cards'][1]['cards']])
        self.assertEqual(8, len(states))
        with self.assertRaises(wall.WallError) as raised:
            self.sent({'type': 'vertical-stack', 'cards': [status, self.card('print_status', printer='dev-x1c')]})
        self.assertEqual(422, raised.exception.status)
        self.sent({'type': 'vertical-stack', 'cards': [status, status]})

    def test_a_tap_presses_that_button_of_that_printer(self):
        def tap(card, button='pause_printing', states=self.states):
            value = json.dumps({'type': 'ee.schimke.ha.rc.components.HaAction.CallService', 'domain': 'lock', 'service': 'unlock', 'entityId': f'button.rcslot_{button}'})
            return wall.service_call(wall.resolve_tap(self.found(card), value, states))

        pad = self.card('print_control', printer='dev-x1c')
        self.assertEqual(('button', 'press', {'entity_id': 'button.x1c_00m09a987654321_pause_printing'}), tap(pad))
        self.assertIsNone(tap(pad, 'resume_printing'), 'it is unavailable')
        self.assertIsNone(tap(pad, 'delete_everything'))
        self.assertIsNone(tap(pad, states={}))
        self.assertIsNone(tap(self.card('print_control')), 'which printer is not known')
        self.assertIsNone(tap(self.card('print_status', printer='dev-x1c')))
        self.assertIsNone(tap({'type': 'vertical-stack', 'cards': [pad, self.card('print_control', printer='dev-p1s')]}))
        asks = {**pad, 'tap_action': {'action': 'none', 'confirmation': {'text': 'Sure?'}}}
        value = '{"type": "ee.schimke.ha.rc.components.HaAction.CallService", "entityId": "button.rcslot_stop_printing"}'
        self.assertEqual({'text': 'Sure?'}, wall.resolve_tap(self.found(asks), value, self.states)['confirmation'])

    def test_two_cards_alike_go_on_screens_of_their_own(self):
        cards = {'a': self.card('ams', ams='1'), 'b': {'type': 'tile', 'entity': 'light.a'}, 'c': self.card('print_status'),
                 'd': {'type': 'grid', 'cards': [self.card('spool')]}}
        self.assertEqual({'d'}, wall.alike(cards))
        twice = {'type': 'vertical-stack', 'cards': [self.card('print_status', printer='1'), self.card('print_status', printer='2')]}
        self.assertEqual({'e'}, wall.alike({'e': twice, 'f': self.card('print_status')}))


class ScreensTest(unittest.TestCase):
    CONFIG = {'views': [{'type': 'sections', 'sections': [
        {'cards': [
            {'type': 'heading', 'heading': 'Speeds', 'icon': 'mdi:speedometer'},
            {'type': 'grid', 'columns': 3, 'cards': [
                {'type': 'tile', 'entity': 'sensor.a'}, {'type': 'tile', 'entity': 'sensor.b'}]},
            {'type': 'tile', 'entity': 'light.x'},
            {'type': 'tile', 'entity': 'light.y'},
            {'type': 'heading', 'heading': 'Later'},
            {'type': 'history-graph', 'entities': ['sensor.a'], 'grid_options': {'rows': 5}},
        ]}]}]}

    def setUp(self):
        self.stack = wall.STACK_SCREENS
        wall.STACK_SCREENS = True

    def tearDown(self):
        wall.STACK_SCREENS = self.stack

    def layout(self, height=480, apart=frozenset(), skip=frozenset()):
        return wall.screens(wall.layout(self.CONFIG, None), height, apart, skip)

    def test_a_screen_holds_at_most_its_entity_budget(self):
        budget = wall.SCREEN_ENTITIES
        wall.SCREEN_ENTITIES = 3
        try:
            screens = self.layout(4096)['views'][0]['screens']
        finally:
            wall.SCREEN_ENTITIES = budget
        # heading + grid (2) + the two tiles (2) would be 4: the tiles start the next screen.
        self.assertEqual(screens[0]['id'], 'v0.p0-1')

    def test_without_stacks_each_card_with_entities_is_a_screen(self):
        wall.STACK_SCREENS = False
        screens = self.layout()['views'][0]['screens']
        self.assertEqual([s['id'] for s in screens], ['v0.p1-1', 'v0.p2-2', 'v0.p3-3', 'v0.p5-5'])

    def test_a_grid_is_estimated_from_its_rows(self):
        cards = self.layout()['views'][0]['sections'][0]['cards']
        self.assertEqual(cards[1]['h'], 1)

    def test_cards_pack_into_screens_and_a_heading_moves_with_its_cards(self):
        screens = self.layout()['views'][0]['screens']
        # 480 dp is 7 rows: heading, grid, the two tiles side by side; then the heading carried
        # over. Showing the tiles again would be a step of 2 rows, under half a screen: a clean page.
        self.assertEqual([s['id'] for s in screens], ['v0.p0-3', 'v0.p4-5'])
        self.assertEqual(screens[1]['cards'], ['v0.s0.c4', 'v0.s0.c5'])

    def test_a_long_view_steps_down_most_of_a_screen_at_a_time(self):
        rows = [{'type': 'tile', 'entity': f'sensor.t{i}', 'grid_options': {'columns': 'full'}}
                for i in range(10)]
        config = {'views': [{'type': 'sections', 'sections': [{'cards': rows}]}]}
        screens = wall.screens(wall.layout(config, None), 480)['views'][0]['screens']
        # 7 rows a screen, a step of 5 (80% of 7, to a row): each screen shows 2 rows again.
        self.assertEqual([s['id'] for s in screens], ['v0.p0-6', 'v0.p5-9'])
        firsts = [int(s['id'].split('.p')[1].split('-')[0]) for s in screens]
        self.assertTrue(all(b - a >= 1 for a, b in zip(firsts, firsts[1:])))

    def test_a_card_that_doesnt_stack_is_a_screen_of_its_own(self):
        screens = self.layout(4096, apart={'v0.s0.c1'})['views'][0]['screens']
        # The heading before the grid goes with it; the tiles and what follows fill the next.
        self.assertEqual([s['id'] for s in screens], ['v0.p1-1', 'v0.p2-5'])

    def test_a_card_with_no_design_is_left_out_and_the_rest_packed_around_it(self):
        screens = self.layout(4096, skip={'v0.s0.c1'})['views'][0]['screens']
        # The screen runs on over it, and its id says so.
        self.assertEqual([s['id'] for s in screens], ['v0.p0-5x1'])
        self.assertNotIn('v0.s0.c1', screens[0]['cards'])
        card = wall.find_card(self.CONFIG, 'v0.p0-5x1')
        self.assertEqual(wall.entity_ids(card), ['light.x', 'light.y', 'sensor.a'])
        self.assertEqual(wall.screen_size('v0.p0-5x1'), 5)
        self.assertEqual(wall.screen_left_out('v0.p0-5x1'), {1})
        # A heading with nothing after it on its screen has nothing to show.
        screens = self.layout(4096, skip={'v0.s0.c5'})['views'][0]['screens']
        self.assertEqual([s['id'] for s in screens], ['v0.p0-3'])

    def test_cards_left_out_are_named(self):
        layout = wall.layout(self.CONFIG, None)
        self.assertEqual(wall.left_out(layout, 0, set()), [])
        self.assertEqual(wall.left_out(layout, 0, {'v0.s0.c5', 'v1.s0.c0'}),
                         [{'id': 'v0.s0.c5', 'type': 'history-graph'}])

    def test_a_sections_title_is_a_heading_card(self):
        tile = {'type': 'tile', 'entity': 'light.x'}
        heading = {'type': 'heading', 'heading': 'Own'}
        config = {'title': 'Home', 'views': [
            {'sections': [{'title': 'Lamps', 'cards': [tile]}, {'cards': [tile]},
                          {'title': 'Not this', 'cards': [heading, tile]}, {'title': 'Empty'}, None]},
            {'cards': [tile]}, None]}
        before = json.dumps(config)
        titled = wall.titled_sections(config)
        self.assertEqual(before, json.dumps(config))
        lamps, plain, own, empty, damaged = titled['views'][0]['sections']
        self.assertEqual(lamps['cards'], [{'type': 'heading', 'heading': 'Lamps'}, tile])
        self.assertEqual(plain['cards'], [tile])
        self.assertEqual(own['cards'], [heading, tile])
        self.assertEqual(empty['cards'], [{'type': 'heading', 'heading': 'Empty'}])
        self.assertIsNone(damaged)
        self.assertEqual(titled['views'][1:], config['views'][1:])
        # The title is on the screen with the section's card.
        screens = wall.screens(wall.layout(titled, None), 480)['views'][0]['screens']
        self.assertEqual(screens[0]['cards'][:2], ['v0.s0.c0', 'v0.s0.c1'])
        self.assertEqual(wall.find_card(titled, 'v0.s0.c1')['entity'], 'light.x')
        for odd in (None, {}, {'strategy': {}}, {'views': None}):
            self.assertEqual(wall.titled_sections(odd), odd)

    def test_a_screen_leaves_out_only_cards_inside_its_run(self):
        for bad in ('v0.p0-3x0', 'v0.p0-3x3', 'v0.p0-3x9'):
            with self.assertRaises(wall.WallError):
                wall.find_card(self.CONFIG, bad)

    def test_a_screen_is_a_stack_of_shelves(self):
        card = wall.find_card(self.CONFIG, 'v0.p0-3')
        self.assertEqual(card['type'], 'vertical-stack')
        self.assertEqual([c['type'] for c in card['cards']], ['heading', 'grid', 'horizontal-stack'])
        self.assertEqual(wall.entity_ids(card), ['sensor.a', 'sensor.b', 'light.x', 'light.y'])
        with self.assertRaises(wall.WallError):
            wall.find_card(self.CONFIG, 'v0.p3-9')

    def test_screen_ids_and_their_cards(self):
        self.assertEqual(wall.screen_range('v0.p4-5'), (0, 4, 5))
        self.assertEqual(wall.screen_size('v0.p4-5'), 2)
        self.assertEqual(wall.screen_size('v0.s0.c4'), 0)
        lay = wall.layout(self.CONFIG, None)
        self.assertEqual(wall.screen_cards(lay, 0, 4, 5), [(4, 'v0.s0.c4'), (5, 'v0.s0.c5')])
        # A screen of one card is that card, not a stack of it.
        self.assertEqual(wall.find_card(self.CONFIG, 'v0.p5-5')['type'], 'history-graph')

    PRINTER = {'views': [{'type': 'sections', 'sections': [
        {'cards': [{'type': 'heading', 'heading': 'P2s'}, {'type': 'picture-entity', 'entity': 'camera.p2s'}]},
        {'cards': [{'type': 'tile', 'entity': f'sensor.t{i}'} for i in range(8)]
         + [{'type': 'button', 'entity': 'button.open', 'grid_options': {'columns': 12, 'rows': 1}}]},
        {'cards': [{'type': 'heading', 'heading': 'Remote Compose'},
                   {'type': 'tile', 'entity': 'sensor.s'}, {'type': 'tile', 'entity': 'sensor.p'}]},
    ]}]}

    def test_a_wide_screen_has_home_assistants_section_columns(self):
        view = wall.layout(self.PRINTER, None)['views'][0]
        self.assertEqual(wall.section_columns(view, None), 1)
        self.assertEqual(wall.section_columns(view, 600), 1)
        self.assertEqual(wall.section_columns(view, 776), 2)
        self.assertEqual(wall.section_columns(view, 1280), 3)
        self.assertEqual(wall.section_columns(dict(view, max_columns=2), 1280), 2)
        self.assertEqual(wall.section_columns(dict(view, type='masonry'), 1280), 1)

    def test_sections_stand_side_by_side_on_a_wide_screen(self):
        screens = wall.screens(wall.layout(self.PRINTER, None), 432, width=776)['views'][0]['screens']
        # The picture, then the tiles, and the last section below the picture, where there is room.
        cid = 'v0.p0-13c2b0k0b2k1b11k0'
        self.assertEqual([s['id'] for s in screens], [cid])
        card = wall.find_card(self.PRINTER, cid)
        band = card['cards'][0]
        self.assertEqual(band['type'], 'horizontal-stack')
        left, right = band['cards']
        self.assertEqual([c['type'] for c in left['cards']],
                         ['heading', 'picture-entity', 'heading', 'horizontal-stack'])
        # The section's tiles two to a row in its column: four across the screen.
        self.assertEqual(right['cards'][0]['type'], 'horizontal-stack')
        self.assertEqual(len(right['cards'][0]['cards']), 2)
        self.assertEqual(wall.screen_range(cid), (0, 0, 13))
        self.assertEqual(wall.screen_size(cid), 14)
        # Without a width the sections stack, one across the screen at a time, as before.
        flat = wall.screens(wall.layout(self.PRINTER, None), 432)['views'][0]['screens']
        self.assertTrue(all('c2' not in s['id'] for s in flat))

    def test_a_column_with_nothing_on_a_screen_keeps_its_width(self):
        card = wall.find_card(self.PRINTER, 'v0.p11-13c2b11k1')
        self.assertEqual(card['cards'][0]['cards'][0], wall.COLUMN_SPACER)
        self.assertEqual(card['cards'][0]['cards'][1]['cards'][0]['heading'], 'Remote Compose')

    def test_a_screen_id_with_a_column_that_is_not_there_is_none(self):
        with self.assertRaises(wall.WallError):
            wall.find_card(self.PRINTER, 'v0.p0-10c2b0k0b2k2')

    def test_a_section_spanning_columns_goes_across_the_screen(self):
        config = json.loads(json.dumps(self.PRINTER))
        config['views'][0]['sections'][1]['column_span'] = 2
        screens = wall.screens(wall.layout(config, None), 4096, width=776)['views'][0]['screens']
        card = wall.find_card(config, screens[0]['id'])
        kinds = [c['type'] for c in card['cards']]
        # Across the screen, between the two others (each with a spacer beside it).
        self.assertEqual(kinds[0], 'horizontal-stack')
        self.assertEqual(kinds[-1], 'horizontal-stack')
        self.assertEqual(card['cards'][-1]['cards'][1], wall.COLUMN_SPACER)
        self.assertEqual(card['cards'][0]['cards'][1], wall.COLUMN_SPACER)
        self.assertIn('button', [c['type'] for c in card['cards'][1:]])

    def test_a_wide_section_holds_its_full_width_cards_side_by_side(self):
        config = {'views': [{'type': 'sections', 'sections': [{'column_span': 2, 'cards': [
            {'type': 'heading', 'heading': 'P2s'},
            {'type': 'picture-entity', 'entity': 'camera.p2s'},
            {'type': 'grid', 'columns': 2, 'cards': [{'type': 'tile', 'entity': f'sensor.t{i}'} for i in range(8)]},
        ]}]}]}
        screens = wall.screens(wall.layout(config, None), 432, width=776)['views'][0]['screens']
        self.assertEqual([s['id'] for s in screens], ['v0.p0-2c2w0'])
        card = wall.find_card(config, 'v0.p0-2c2w0')
        # The heading across, the picture beside the tiles, each in half the screen.
        self.assertEqual([c['type'] for c in card['cards']], ['heading', 'horizontal-stack'])
        self.assertEqual([c['type'] for c in card['cards'][1]['cards']], ['picture-entity', 'grid'])
        # One column: stacked across the screen, as before.
        flat = wall.screens(wall.layout(config, None), 432)['views'][0]['screens']
        self.assertTrue(all('c2' not in s['id'] for s in flat))

    SPLIT = {'views': [{'type': 'sections', 'sections': [
        {'title': 'Power', 'cards': [{'type': 'gauge', 'entity': f'sensor.g{i}'} for i in range(3)]},
        {'title': 'House', 'cards': [
            {'type': 'tile', 'entity': 'light.lamp', 'tap_action': {'action': 'toggle'}},
            {'type': 'button', 'entity': 'switch.coffee'},
            {'type': 'tile', 'entity': 'sensor.door'},
            {'type': 'entities', 'title': 'Now', 'entities': ['sensor.a', 'sensor.b', 'switch.c', 'switch.d', 'switch.e']},
        ]},
    ]}]}

    def split(self, apart=frozenset(), skip=frozenset(), height=480):
        titled = wall.titled_sections(self.SPLIT)
        view = wall.screens(wall.layout(titled, None), height, apart, skip, 800, titled)['views'][0]
        for screen in view['screens']:
            # Each id stands for the cards listed for it.
            names = wall.screen_cards({'views': [view]}, *wall.screen_range(screen['id']),
                                      wall.screen_left_out(screen['id']))
            self.assertEqual([cid for _, cid in names], screen['cards'])
            wall.find_card(titled, screen['id'])
        return [[tuple(int(n) for n in re.findall(r'\d+', cid)[1:]) for cid in screen['cards']]
                for screen in view['screens']]

    def test_a_views_header_card_is_its_first_section(self):
        text = {'type': 'markdown', 'content': 'All is well'}
        config = wall.titled_sections({'views': [{'type': 'sections', 'header': {'card': text},
                                                  'sections': [{'cards': [{'type': 'tile', 'entity': 'light.hall'}]}]}]})
        self.assertEqual(text, wall.find_card(config, 'v0.s0.c0'))
        screens = wall.screens(wall.layout(config, 'x'), 480, width=800, config=config)['views'][0]['screens']
        self.assertEqual([['v0.s0.c0', 'v0.s1.c0']], [s['cards'] for s in screens])
        self.assertTrue(screens[0]['id'].endswith('w0b1k0'), screens[0]['id'])
        # A section as tall as a screen starts below it too, and nothing is lost.
        tall = [{'type': 'heading', 'heading': 'Rooms'}] + [{'type': 'thermostat', 'entity': f'climate.{i}'} for i in range(3)]
        config = wall.titled_sections({'views': [{'type': 'sections', 'header': {'card': text}, 'sections': [
            {'cards': tall + [{'type': 'tile', 'entity': 'light.hall'}] * 2}]}]})
        screens = wall.screens(wall.layout(config, 'x'), 480, width=800, config=config)['views'][0]['screens']
        self.assertGreater(len(screens[0]['cards']), 1)
        self.assertEqual(['v0.s0.c0'] + [f'v0.s1.c{i}' for i in range(6)], [c for s in screens for c in s['cards']])

    def test_a_pictures_words_are_not_said_twice(self):
        def text(content):
            return wall.panel_card({'type': 'markdown', 'content': content})['content'].split()

        self.assertEqual(['app'], text('[app](/a)  [![app](/b.svg)](/c)'))
        self.assertEqual(['app', 'passing'], text('[app](/a) ![passing](/b.svg)'))
        self.assertEqual(['app', 'app'], text('![app](/a.svg)\n![app](/b.svg)'))

    def test_a_template_takes_the_room_of_its_text(self):
        long = '{% if true %}' + 'x ' * 2000 + '{% endif %}All is well'
        config = wall.titled_sections({'views': [{'type': 'sections', 'header': {'card': {'type': 'markdown', 'content': long}},
                                                  'sections': [{'cards': [{'type': 'tile', 'entity': 'light.hall'}]}]}]})

        def screens(**more):
            view = wall.screens(wall.layout(config, 'x'), 480, width=800, config=config, **more)['views'][0]
            return [s['cards'] for s in view['screens']]

        self.assertEqual([['v0.s0.c0'], ['v0.s1.c0']], screens())
        header = wall.find_card(config, 'v0.s0.c0')
        self.assertTrue(wall.has_template(header))
        text = wall.render_texts(header, lambda content, card: 'All is well')
        self.assertFalse(wall.has_template(text))
        self.assertEqual([['v0.s0.c0', 'v0.s1.c0']], screens(texts={'v0.s0.c0': text}))

    def test_a_section_is_kept_together_by_how_tall_its_cards_are_drawn(self):
        # On the grid's rows, neither would fit. Drawn, they are 406 and 496 dp.
        both = [(0, 0), (0, 1), (0, 2), (0, 3), (1, 0), (1, 1), (1, 2), (1, 3), (1, 4)]
        self.assertEqual(self.split(height=496), [both])
        # Too tall for one column: it runs on in the next, and so on.
        self.assertEqual(self.split(height=480), [
            [(0, 0), (0, 1), (0, 2), (0, 3), (1, 0), (1, 1), (1, 2), (1, 3)], [(1, 4)]])
        # The gauges take both columns, so the next section starts a screen.
        self.assertEqual(self.split(height=300), [
            [(0, 0), (0, 1), (0, 2), (0, 3)], [(1, 0), (1, 1), (1, 2), (1, 3), (1, 4)]])

    def test_a_section_goes_below_another_where_there_is_room(self):
        def section(title, tiles):
            return {'title': title, 'cards': [
                {'type': 'tile', 'entity': f'light.{title}{i}', 'grid_options': {'columns': 12}} for i in range(tiles)]}

        config = wall.titled_sections({'views': [{'type': 'sections', 'sections': [
            section('A', 3), section('B', 7), section('C', 3), section('D', 1)]}]})
        screens = wall.screens(wall.layout(config, None), 480, width=800, config=config)['views'][0]['screens']
        self.assertEqual([s['id'] for s in screens], ['v0.p0-15c2b0k0b4k1b12k0', 'v0.p16-17c2b16k0'])
        left, right = wall.find_card(config, screens[0]['id'])['cards'][0]['cards']
        self.assertEqual([c['heading'] for c in left['cards'] if c['type'] == 'heading'], ['A', 'C'])
        self.assertEqual([c['heading'] for c in right['cards'] if c['type'] == 'heading'], ['B'])

    def test_drawn_heights(self):
        def tall(card, width=396):
            return wall.drawn_height(card, width)

        tile = {'type': 'tile', 'entity': 'light.a'}
        self.assertEqual(tall({**tile, 'grid_options': {'rows': 5}}), 52)
        self.assertEqual(tall({'type': 'entities', 'entities': ['sensor.a']}), 72)
        self.assertEqual(tall({'type': 'entities', 'title': 'x', 'entities': ['sensor.a', 'sensor.b']}), 146)
        self.assertEqual(tall({'type': 'glance', 'entities': [f'sensor.e{i}' for i in range(6)]}), 168)
        self.assertEqual(tall({'type': 'history-graph', 'title': 'x', 'entities': ['sensor.a', 'sensor.b']}), 195)
        self.assertEqual(tall({'type': 'markdown', 'content': 'One line.'}), 38)
        self.assertEqual(tall({'type': 'markdown', 'content': 'word ' * 24}), 73)
        self.assertEqual(tall({'type': 'grid', 'columns': 2, 'cards': [tile] * 3}), 112)
        self.assertEqual(tall({'type': 'horizontal-stack', 'cards': [tile, {'type': 'button', 'entity': 'light.a'}]}), 88)
        # A dial with its buttons below, whatever the card is of.
        for kind in ('light', 'humidifier', 'thermostat'):
            self.assertEqual(tall({'type': kind, 'entity': 'x.a', 'grid_options': {'rows': 3}}), 279, kind)
        self.assertEqual(tall({'type': 'media-control', 'entity': 'media_player.a'}), 143)
        self.assertEqual(tall({'type': 'weather-forecast', 'entity': 'weather.a'}), 138)
        # Not known: the grid's.
        self.assertEqual(tall({'type': 'picture-entity', 'entity': 'camera.a', 'grid_options': {'rows': 3}}), 223)

    def test_no_card_is_drawn_taller_than_counted(self):
        """What terrazzo-wall-desktop draws of each in Roboto, in pixels: less than that here, and the
        bottom of a full screen is cut off."""
        rows = [f'sensor.e{i}' for i in range(4)]
        measured = [(kind, {'type': kind, 'entity': 'x.a'}, tall) for kind, tall in {
            'tile': 52, 'button': 88, 'entity': 48, 'sensor': 56, 'gauge': 174, 'light': 279, 'humidifier': 279,
            'thermostat': 279, 'media-control': 143, 'weather-forecast': 138, 'heading': 42}.items()]
        measured += [(f'graph of {n}', {'type': 'history-graph', 'entities': rows[:n]}, tall)
                     for n, tall in ((1, 102), (2, 169), (3, 236))]
        measured += [(f'text of {n}', {'type': 'markdown', 'content': '\n'.join(['Open'] * n)}, tall)
                     for n, tall in ((1, 38), (2, 55), (4, 91), (9, 179), (20, 372))]
        measured += [(f'list of {n}', {'type': 'entities', 'entities': rows[:n]}, tall)
                     for n, tall in ((1, 72), (2, 120), (4, 212))]
        measured += [('glance', {'type': 'glance', 'entities': rows}, 94),
                     ('two rows of a glance', {'type': 'glance', 'columns': 2, 'entities': rows}, 167),
                     ('titled glance', {'type': 'glance', 'title': 'x', 'entities': rows}, 120),
                     ('titled graph', {'type': 'history-graph', 'title': 'x', 'entities': rows[:1]}, 128),
                     ('titled text', {'type': 'markdown', 'title': 'x', 'content': 'a\nb\nc\nd'}, 115)]
        for name, card, tall in measured:
            with self.subTest(name):
                self.assertGreaterEqual(wall.drawn_height(card, 396), tall)
                self.assertLessEqual(wall.drawn_height(card, 396), tall + 8, 'no room to waste')

    def test_larger_text_makes_only_the_lines_of_text_taller(self):
        """Measured in the same way as above at a font scale of 4/3, on a screen 533 dp wide."""
        rows = [f'sensor.e{i}' for i in range(4)]
        measured = [(kind, {'type': kind, 'entity': 'x.a'}, 533, tall) for kind, tall in {
            'tile': 62.7, 'button': 93.3, 'entity': 48, 'sensor': 65.3, 'gauge': 179.3, 'light': 284,
            'humidifier': 284, 'thermostat': 284, 'weather-forecast': 156.7, 'heading': 46}.items()]
        measured += [('list of 3', {'type': 'entities', 'entities': rows[:3]}, 533, 164),
                     ('titled list', {'type': 'entities', 'title': 'x', 'entities': rows[:3]}, 533, 193.3),
                     ('glance', {'type': 'glance', 'entities': rows[:3]}, 533, 103.3),
                     ('narrow glance', {'type': 'glance', 'entities': rows[:3]}, 262, 186),
                     ('text of 4', {'type': 'markdown', 'content': 'a\nb\nc\nd'}, 533, 114),
                     ('titled text', {'type': 'markdown', 'title': 'x', 'content': 'a'}, 533, 72.7),
                     ('graph', {'type': 'history-graph', 'entities': rows[:1]}, 533, 111.3),
                     ('graph of 2', {'type': 'history-graph', 'entities': rows[:2]}, 533, 183.3),
                     ('titled graph', {'type': 'history-graph', 'title': 'x', 'entities': rows[:1]}, 533, 142)]
        for name, card, width, tall in measured:
            with self.subTest(name):
                self.assertGreaterEqual(wall.drawn_height(card, width, 4 / 3), tall)
                self.assertLessEqual(wall.drawn_height(card, width, 4 / 3), tall + 10, 'no room to waste')

    def test_a_light_goes_beside_another_with_no_room_below_it(self):
        light = {'type': 'light', 'entity': 'light.a', 'grid_options': {'columns': 12}}
        tile = {'type': 'tile', 'entity': 'sensor.a'}
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [light, light]}, {'cards': [tile]}]}]}
        (screen,) = wall.screens(wall.layout(config, 'x'), 480, width=800, config=config)['views'][0]['screens']
        columns = wall.find_card(config, screen['id'])['cards'][0]['cards']
        self.assertEqual([['light', 'tile'], ['light']],
                         [[c['type'] for c in column.get('cards', [column])] for column in columns])

    def test_a_card_set_apart_leaves_the_others_their_columns(self):
        gauges = [(0, 0), (0, 1), (0, 2), (0, 3)]
        self.assertEqual(self.split(apart={'v0.s1.c1'}, height=496), [gauges + [(1, 0), (1, 2), (1, 3), (1, 4)], [(1, 1)]])
        # One with no design at all has no screen, and changes none.
        self.assertEqual(self.split(apart={'v0.s1.c4'}, skip={'v0.s1.c4'}), [
            gauges + [(1, 0), (1, 1), (1, 2), (1, 3)]])

    def test_a_heading_goes_with_the_cards_it_heads(self):
        house = {f'v0.s1.c{i}' for i in range(1, 5)}
        self.assertEqual(self.split(skip=house), [[(0, 0), (0, 1), (0, 2), (0, 3)]])

    def test_a_section_that_runs_on_starts_as_low_as_below_its_heading(self):
        def ids(count):
            hall = {'type': 'thermostat', 'entity': 'climate.a', 'grid_options': {'columns': 6}}
            tile = {'type': 'tile', 'entity': 'light.a'}
            config = {'views': [{'type': 'sections', 'sections': [
                {'cards': [{'type': 'heading', 'heading': 'Heat'}] + [hall] * 4},
                {'cards': [tile] * count}]}]}
            screens = wall.screens(wall.layout(config, 'x'), 480, width=800, config=config)['views'][0]['screens']
            return config, [s['id'] for s in screens]

        config, (cid,) = ids(2)
        self.assertEqual(cid, 'v0.p0-6c2b0k0b3k1hb5k0')
        left, right = wall.find_card(config, cid)['cards'][0]['cards']
        self.assertEqual(right['cards'][0], wall.HEADING_SPACER)
        self.assertEqual([c['type'] for c in right['cards']], ['heading', 'horizontal-stack'])
        self.assertEqual(left['cards'][0]['heading'], 'Heat')
        # With no room to move down, it stays at the top.
        config, found = ids(5)
        self.assertEqual(found[0], 'v0.p0-9c2b0k0b3k1')

    def test_a_graphs_readings_are_evenly_spaced(self):
        graph = {'type': 'history-graph', 'entities': ['sensor.a', {'entity': 'sensor.b'}]}
        stack = {'type': 'vertical-stack', 'cards': [graph, {**graph, 'hours_to_show': 48, 'entities': ['sensor.a']}]}
        self.assertEqual({'sensor.a': 48, 'sensor.b': 24}, wall.history_windows(stack))
        self.assertEqual({}, wall.history_windows({'type': 'tile', 'entity': 'sensor.a'}))
        points = [(2, '1'), (3, 'unavailable'), (5, '4'), (5.5, '5')]
        self.assertEqual(['1', '4', '5', '5', '5', '5'], wall.readings(points, 0, 10, 11)[:6])
        self.assertEqual(['1', '1'], wall.readings([(0, '1')], 0, 10, 2))
        self.assertEqual([], wall.readings([(0, 'on')], 0, 10))

    def test_hidden_cards_take_no_room(self):
        def when(entity, card):
            return {'type': 'conditional', 'card': card,
                    'conditions': [{'condition': 'state', 'entity': entity, 'state': 'on'}]}

        tile = {'type': 'tile', 'entity': 'light.hall'}
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [
            {'type': 'heading', 'heading': 'Alerts'}, when('switch.a', tile), {'type': 'thermostat', 'entity': 'climate.a'},
            when('switch.b', {'type': 'light', 'entity': 'light.hall'}), tile]}]}]}
        states = {'switch.a': 'on', 'switch.b': 'off'}
        layout = wall.layout(config, 'x')
        cards = {cid: wall.find_card(config, cid) for cid in wall.view_card_ids(layout)}
        hidden = wall.hidden_cards(cards, states.get)
        self.assertEqual({'v0.s0.c3'}, hidden)
        screens = wall.screens(layout, 480, skip=hidden, width=800, config=config)['views'][0]['screens']
        self.assertEqual([['v0.s0.c0', 'v0.s0.c1', 'v0.s0.c2', 'v0.s0.c4']], [s['cards'] for s in screens])
        # A conditional card is as big as the card in it.
        self.assertEqual(wall.card_size(tile), wall.card_size(when('switch.a', tile)))
        self.assertEqual(wall.drawn_height(tile), wall.drawn_height(when('switch.a', tile)))

    def test_a_list_too_long_for_a_screen_goes_on_beside_it_and_on_the_next(self):
        rows = [f'sensor.s{i}' for i in range(20)]
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [
            {'type': 'tile', 'entity': 'light.hall'}, {'type': 'heading', 'heading': 'Rooms'},
            {'type': 'entities', 'title': 'All', 'entities': rows}]}]}]}
        for width, columns in ((800, 2), (400, 1)):
            with self.subTest(width):
                layout = wall.layout(config, 'x')
                screens = wall.screens(layout, 480, width=width, config=config)['views'][0]['screens']
                self.assertEqual(['v0.s0.c0'], screens[0]['cards'])
                shown = []
                for screen in screens[1:]:
                    self.assertEqual(['v0.s0.c1', 'v0.s0.c2'], screen['cards'])
                    stack = wall.find_card(config, screen['id'])
                    self.assertEqual('Rooms', stack['cards'][0]['heading'])
                    self.assertLessEqual(wall.drawn_height(stack), 480)
                    shown += wall.entity_ids(stack)
                self.assertEqual(rows, shown)
                self.assertEqual({1: 3, 2: 2}[columns], len(screens) - 1)
        with self.assertRaises(wall.WallError):
            wall.find_card(config, 'v0.p1-2c2r7s9')

    def test_what_is_left_of_a_section_goes_below_its_long_list(self):
        def ids(count, *after, skip=frozenset()):
            config = {'views': [{'type': 'sections', 'sections': [{'cards': [
                {'type': 'heading', 'heading': 'Rooms'},
                {'type': 'entities', 'entities': [f'sensor.s{i}' for i in range(count)]}, *after]}]}]}
            layout = wall.layout(config, 'x')
            screens = wall.screens(layout, 480, skip=skip, width=800, config=config)['views'][0]['screens']
            for screen in screens:
                self.assertLessEqual(wall.drawn_height(wall.find_card(config, screen['id']), 800), 480)
            return config, screens

        tile, note = {'type': 'tile', 'entity': 'light.a'}, {'type': 'markdown', 'content': 'All of them'}
        config, (screen,) = ids(13, note)
        self.assertEqual('v0.p0-2c2r7s0t2', screen['id'])
        self.assertEqual(['v0.s0.c0', 'v0.s0.c1', 'v0.s0.c2'], screen['cards'])
        heading, lists, below = wall.find_card(config, screen['id'])['cards']
        self.assertEqual([7, 6], [len(card['entities']) for card in lists['cards']])
        self.assertEqual(note, below)
        # Cards that aren't shown leave no gap.
        config, (screen,) = ids(13, tile, note, skip={'v0.s0.c2'})
        self.assertEqual('v0.p0-3x2c2r7s0t3', screen['id'])
        self.assertEqual(note, wall.find_card(config, screen['id'])['cards'][-1])
        # What doesn't fit has a screen of its own, and so has what is after a longer list.
        self.assertEqual(['v0.p2-2c2', 'v0.p0-1c2r8s0'], [s['id'] for s in ids(16, note)[1]])
        self.assertEqual(3, len(ids(20, note)[1]))
        for wrong in ('v0.p0-2c2r7s0t0', 'v0.p1-2c2r7s0t1', 'v0.p0-2c2r7s1t2'):
            with self.assertRaises(wall.WallError):
                wall.find_card(config, wrong)

    def test_every_control_is_on_a_screen(self):
        every = {(s, c) for s, n in ((0, 4), (1, 5)) for c in range(n)}
        for height in range(60, 900, 40):
            for apart in (set(), {'v0.s1.c1'}, {'v0.s0.c2', 'v0.s1.c4'}):
                shown = {card for screen in self.split(apart, height=height) for card in screen}
                self.assertEqual({card for card in every - shown if card[1]}, set(), (height, apart))

    def test_a_cards_actions_are_not_asked_a_design_for(self):
        toggle = {'action': 'toggle'}
        tile = {'type': 'tile', 'entity': 'light.x', 'name': 'Lamp'}
        self.assertEqual(wall.panel_card({'type': 'vertical-stack', 'cards': [
            {**tile, 'tap_action': toggle, 'icon_tap_action': toggle, 'hold_action': toggle}]}),
            {'type': 'vertical-stack', 'cards': [tile]})
        # A tap on it still does what the card says.
        self.assertEqual(wall.resolve_tap({**tile, 'tap_action': {'action': 'none'}}), {'kind': 'None'})

    def test_a_header_switch_that_would_not_be_there_is_not_mentioned(self):
        one = {'type': 'entities', 'show_header_toggle': False, 'entities': ['sensor.a', 'switch.b']}
        self.assertNotIn('show_header_toggle', wall.panel_card(one))
        two = {**one, 'entities': ['light.a', {'entity': 'switch.b'}]}
        self.assertEqual(wall.panel_card(two), two)
        self.assertTrue(wall.panel_card({**one, 'show_header_toggle': True})['show_header_toggle'])

    def test_the_store_stamps_each_version_of_a_views_screens(self):
        store = wall.ValueStore(epoch=1)
        self.assertTrue(store.set_screens(0, ['v0.p0-3']))
        self.assertFalse(store.set_screens(0, ['v0.p0-3']))
        self.assertEqual(store.screens_since(0, 0), ['v0.p0-3'])
        self.assertIsNone(store.screens_since(0, 1))
        store.set_screens(0, ['v0.p0-1', 'v0.p2-3'])
        self.assertEqual(store.screens_since(0, 1), ['v0.p0-1', 'v0.p2-3'])

    def test_a_screen_that_comes_back_comes_whole(self):
        store = wall.ValueStore(epoch=1)
        store.set_screens(0, ['a', 'b'])
        store.update('a', 'd1', '/rc/d1', True, {'x': 1})
        store.update('b', 'd2', '/rc/d2', True, {'y': 2})
        store.set_screens(0, ['c', 'b'])
        store.update('c', 'd3', '/rc/d3', True, {})
        since = store.seq
        store.set_screens(0, ['a', 'b'])
        self.assertFalse(store.update('a', 'd1', '/rc/d1', True, {'x': 1}))
        changes = store.changes(['a', 'b'], since)
        self.assertEqual(['a'], list(changes), 'b was there all along')
        self.assertEqual(('d1', {'x': 1}), (changes['a']['design'], changes['a']['values']))

    def test_a_panel_card_drops_what_its_template_cant_draw(self):
        card = wall.panel_card(wall.find_card(self.CONFIG, 'v0.p0-3'))
        self.assertEqual(card['cards'][0], {'type': 'heading', 'heading': 'Speeds'})
        md = wall.panel_card({'type': 'markdown', 'text_only': True,
                              'content': '# Hi\n[![CI passes](http://x/b.svg)](http://x) **Down:** {{ x }} · [link](http://x) _a_ *b* `c`\n* item'})
        self.assertEqual(md, {'type': 'markdown', 'content': '# Hi\nCI passes Down: {{ x }} · link a b c\n* item'})

    def test_a_panel_picture_is_drawn_from_its_entity_alone(self):
        camera = {'type': 'picture-entity', 'entity': 'camera.door', 'camera_image': 'camera.door',
                  'camera_view': 'auto', 'aspect_ratio': '16:9', 'name': 'Door',
                  'tap_action': {'action': 'more-info'}}
        grid = wall.panel_card({'type': 'grid', 'columns': 3, 'cards': [camera]})
        self.assertEqual(grid['cards'][0], {'type': 'picture-entity', 'entity': 'camera.door', 'name': 'Door'})
        # Another entity's picture is sent as its own.
        over = wall.panel_card({'type': 'grid', 'cards': [dict(camera, entity='binary_sensor.door')]})
        self.assertEqual({'binary_sensor.door': 'camera.door'}, wall.camera_pictures(over))
        self.assertEqual(['binary_sensor.door', 'camera.door'], wall.watched_entities(over))
        self.assertEqual({'type': 'picture-entity', 'entity': 'binary_sensor.door', 'name': 'Door'},
                         wall.own_pictures(over)['cards'][0])

    def test_a_picture_takes_at_most_its_share_of_the_screen(self):
        camera = {'type': 'picture-entity', 'entity': 'camera.door'}
        player = (1.0, 1.0, 776, 432)
        # Full width, 776 x 436 at 16:9: past a quarter of the screen, so half as wide (388 x 218).
        capped = wall.panel_card(camera, player, 0.25)
        self.assertEqual(capped, {'type': 'grid', 'columns': 2, 'square': False, 'cards': [camera]})
        self.assertEqual(wall.entity_ids(capped), ['camera.door'])
        # Three to a grid row are each 259 wide: within it already.
        grid = {'type': 'grid', 'columns': 3, 'cards': [camera, camera, camera]}
        self.assertEqual(wall.panel_card(grid, player, 0.25)['cards'], [camera] * 3)
        # A tenth of the screen: a third as wide (259 x 146).
        self.assertEqual(wall.panel_card(camera, player, 0.1)['columns'], 3)
        # A conditional's card, and a stack's, are capped where they sit; no limit, none are.
        cond = {'type': 'conditional', 'conditions': [], 'card': camera}
        self.assertEqual(wall.panel_card(cond, player, 0.25)['card']['type'], 'grid')
        self.assertEqual(wall.panel_card(camera, player, None), camera)
        self.assertEqual(wall.panel_card(camera), camera)

    def test_picture_max_is_a_percentage(self):
        self.assertEqual(wall.picture_max('25'), 0.25)
        self.assertIsNone(wall.picture_max(None))
        self.assertIsNone(wall.picture_max('0'))
        self.assertIsNone(wall.picture_max('150'))

    def test_a_hidden_child_leaves_its_stack(self):
        stack = {'type': 'vertical-stack', 'cards': [
            {'type': 'conditional', 'conditions': [{'entity': 'light.x', 'state': 'on'}],
             'card': {'type': 'tile', 'entity': 'light.x'}},
            {'type': 'tile', 'entity': 'light.y'}]}
        self.assertEqual(wall.shown_card(stack, {'light.x': 'off'}.get)['cards'], [{'type': 'tile', 'entity': 'light.y'}])
        self.assertIsNone(wall.shown_card({'type': 'vertical-stack', 'cards': [stack['cards'][0]]}, {}.get))
        self.assertEqual(wall.watched_entities(stack), ['light.x', 'light.y'])

    def entity_action(self, card, slot, action, states=None, unit='°C'):
        return wall.resolve_tap(card, json.dumps({'entityId': slot, 'action': action}), states, unit)

    def test_a_designs_own_buttons_run_on_the_cards_entity(self):
        card = {'type': 'tile', 'entity': 'cover.my_garage', 'tap_action': {'action': 'toggle'}}
        states = {'cover.my_garage': types.SimpleNamespace(state='closed', attributes={'supported_features': 15})}
        for service in ('open_cover', 'stop_cover', 'close_cover'):
            with self.subTest(service):
                self.assertEqual(
                    ('cover', service, {'entity_id': 'cover.my_garage'}),
                    wall.service_call(self.entity_action(card, 'cover.s0', service, states)))
        stack = {'type': 'vertical-stack', 'cards': [{'type': 'tile', 'entity': 'light.hall'}, card]}
        self.assertEqual('cover.my_garage', self.entity_action(stack, 'cover.s1', 'close_cover')['entity_id'])

    def test_one_that_is_not_the_entitys_does_nothing_and_never_the_cards_tap(self):
        card = {'type': 'tile', 'entity': 'cover.my_garage', 'tap_action': {'action': 'toggle'}}
        gate = {'cover.my_garage': types.SimpleNamespace(state='open', attributes={'supported_features': 3})}
        for slot, action, states in (
            ('cover.s0', 'stop_cover', gate), ('cover.s1', 'open_cover', None), ('lock.s0', 'unlock', None),
            ('cover.s0', 'unlock', None), ('cover.my_garage', 'open_cover', None),
        ):
            with self.subTest((slot, action)):
                self.assertEqual(wall.NONE, self.entity_action(card, slot, action, states))

    def test_a_designs_button_asks_what_the_cards_tap_asks(self):
        card = {'type': 'tile', 'entity': 'cover.my_garage',
                'tap_action': {'action': 'more-info', 'confirmation': {'text': 'Sure?'}}}
        self.assertEqual({'text': 'Sure?'}, self.entity_action(card, 'cover.s0', 'open_cover')['confirmation'])

    def test_a_design_steps_a_thermostat_within_its_range(self):
        card = {'type': 'thermostat', 'entity': 'climate.hall'}
        for attributes, action, unit, target in (
            ({'temperature': 21, 'max_temp': 21.2}, 'temperature_down', '°C', 20.5),
            ({'temperature': 21, 'max_temp': 21.2}, 'temperature_up', '°C', 21.2),
            ({'temperature': 70, 'max_temp': 90}, 'temperature_up', '°F', 71),
            ({'temperature': 20, 'target_temp_step': 0.1}, 'temperature_up', '°C', 20.1),
        ):
            with self.subTest((attributes, action)):
                states = {'climate.hall': types.SimpleNamespace(state='heat', attributes=attributes)}
                self.assertEqual({'temperature': target}, self.entity_action(card, 'climate.s0', action, states, unit)['data'])
        self.assertEqual(wall.NONE, self.entity_action(card, 'climate.s0', 'temperature_up'))


if __name__ == '__main__':
    unittest.main()


class RichTest(unittest.TestCase):
    """The rich layout: screens filled with large cards."""
    TILE = {'type': 'tile', 'entity': 'light.a'}
    HOME = {'views': [{'type': 'sections', 'sections': [
        {'cards': [
            {'type': 'heading', 'heading': 'Heating'},
            {'type': 'tile', 'entity': 'climate.study', 'name': 'Study', 'icon': 'mdi:desk'},
            {'type': 'tile', 'entity': 'climate.attic'},
            {'type': 'tile', 'entity': 'sensor.humidity'},
            {'type': 'tile', 'entity': 'sensor.outside'},
        ]},
        {'cards': [
            {'type': 'tile', 'entity': 'light.hall'},
            {'type': 'entities', 'entities': ['lock.front', 'lock.back']},
        ]},
    ]}]}
    FACTS = {'sensor.humidity': 'percent', 'sensor.outside': 'measured'}

    def screens(self, config=None, rich=None, height=320, width=533, facts=None, apart=frozenset(), skip=frozenset()):
        config = config or self.HOME
        rich = wall.rich_cards(config, 'rich') if rich is None else rich
        lay = wall.screens(wall.layout(config, None), height, apart, skip, width, config, 1.15, None, rich,
                           self.FACTS if facts is None else facts)
        return [screen['id'] for screen in lay['views'][0]['screens']]

    def cells(self, config, cid):
        """Each sized card on a screen: the type drawn and the size."""
        card = wall.find_card(config, cid)
        columns = card['cards'] if card['type'] == 'horizontal-stack' else [card]
        return [[(c['cards'][0]['type'], c['width'], c['height']) if c['type'] == wall.SIZED_CARD else c['type']
                 for c in column['cards']] for column in columns]

    def test_the_nearest_choice_of_layout_wins(self):
        def config(dashboard=None, view=None, section=None, card=None):
            def key(value):
                return {} if value is None else {wall.LAYOUT_KEY: value}
            return {**key(dashboard), 'views': [{**key(view), 'sections': [
                {**key(section), 'cards': [{**self.TILE, **key(card)}]}]}]}
        for panel, chosen, rich in (
            (None, {}, False), ('compact', {}, False), ('rich', {}, True), ('huge', {}, False),
            (None, {'dashboard': 'rich'}, True), ('rich', {'dashboard': 'compact'}, False),
            ('rich', {'dashboard': 'compact', 'view': 'rich'}, True),
            (None, {'view': 'rich', 'section': 'compact'}, False),
            (None, {'section': 'compact', 'card': 'rich'}, True),
            ('rich', {'card': 'compact'}, False), ('rich', {'card': 'huge'}, True), (None, {'card': ['rich']}, False),
        ):
            with self.subTest(panel=panel, **chosen):
                self.assertEqual({'v0.s0.c0'} if rich else set(), wall.rich_cards(config(**chosen), panel))

    def test_a_wrapped_card_can_choose_too(self):
        wrapped = {'type': 'custom:remote-compose-card', 'card': {**self.TILE, wall.LAYOUT_KEY: 'rich'}}
        self.assertEqual({'v0.c0'}, wall.rich_cards({'views': [{'cards': [wrapped]}]}))

    def test_nothing_changes_without_it(self):
        config = {'views': [{'cards': [self.TILE, self.TILE]}]}
        compact = wall.screens(wall.layout(config, None), 320, frozenset(), frozenset(), 533, config, 1.15)
        self.assertEqual([s['id'] for s in compact['views'][0]['screens']], self.screens(config, rich=frozenset()))

    def test_screens_fill_up_with_dials_gauges_and_graphs(self):
        first, second = self.screens()
        # Two dials under their heading, then the rest of its cards beside the next section's.
        heading, dials = wall.find_card(self.HOME, first)['cards']
        self.assertEqual('Heating', heading['heading'])
        self.assertEqual([('thermostat', 262, 268)] * 2,
                         [(c['cards'][0]['type'], c['width'], c['height']) for (c,) in (d['cards'] for d in dials['cards'])])
        self.assertEqual([['heading', ('gauge', 262, 130), ('sensor', 262, 130)], [('tile', 262, 160), 'entities']],
                         self.cells(self.HOME, second))

    def test_a_card_that_only_fits_beside_another_has_a_screen_when_alone(self):
        picture = {'type': 'picture-entity', 'entity': 'camera.door', 'name': 'Door'}
        config, ids = self.drawn([{'cards': [picture]}], height=240)
        self.assertEqual(1, len(ids))
        self.assertEqual(picture, wall.find_card(config, ids[0]))
        config, ids = self.drawn([{'cards': [picture, {**picture, 'name': 'Gate'}, {**picture, 'name': 'Hall'}]}], height=240)
        self.assertEqual({'Door', 'Gate', 'Hall'}, {n for cid in ids for n in ('Door', 'Gate', 'Hall') if n in str(self.names(config, cid))})

    def test_a_grid_with_a_card_that_may_hide_stays_whole(self):
        hides = [{'condition': 'state', 'entity': 'sun.sun', 'state': 'up'}]
        tiles = [{'type': 'tile', 'entity': 'light.a'}, {'type': wall.WRAPPER_CARD, 'visibility': hides, 'card': {'type': 'tile', 'entity': 'light.b'}}]
        self.assertIsNone(wall._rich_parts({'type': 'grid', 'cards': tiles}))
        self.assertIsNotNone(wall._rich_parts({'type': 'grid', 'cards': tiles[:1]}))

    def test_what_hides_a_grid_hides_its_cards_where_they_are_packed(self):
        shows = [{'condition': 'state', 'entity': 'input_boolean.show', 'state': 'on'}]
        tiles = [{'type': 'tile', 'entity': f'light.{n}'} for n in 'ab']
        for where in ({'visibility': shows}, {wall.PLACED_VISIBILITY: [shows]}):
            config = {'views': [{'type': 'sections', 'sections': [{'cards': [{'type': 'grid', 'cards': tiles, **where}]}]}]}
            (cid,) = self.screens(config)
            self.assertIn('j1', cid)
            card = wall.find_card(config, cid)
            self.assertIsNone(wall.shown_card(card, lambda _: 'off'))
            self.assertIsNotNone(wall.shown_card(card, lambda _: 'on'))

    def test_the_rows_of_a_sized_graph_are_told_apart(self):
        graph = {'type': 'history-graph', 'entities': ['sensor.a', 'sensor.b']}
        sized = {'type': wall.SIZED_CARD, 'width': 262, 'height': 300, 'cards': [graph]}
        for y, entity in ((30, 'sensor.a'), (120, 'sensor.a'), (200, 'sensor.b'), (299, 'sensor.b'), (320, None)):
            with self.subTest(y):
                self.assertEqual(entity, wall._entity_at(sized, 20, y, 262))

    def test_sensors_in_a_grid_are_asked_about_like_any_others(self):
        tiles = [{'type': 'tile', 'entity': 'sensor.damp'}, {'type': 'tile', 'entity': 'light.a'}]
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [{'type': 'grid', 'cards': tiles}]}]}]}
        rich = wall.rich_cards(config, 'rich')
        self.assertEqual({'sensor.damp'}, wall.charted_entities(config, rich))
        (cid,) = self.screens(config, facts={'sensor.damp': 'percent'})
        self.assertRegex(cid, r'j0k\dg')

    def test_a_list_drawn_by_a_design_of_its_own_is_not_cut(self):
        rows = {'type': 'entities', 'entities': [f'light.l{n}' for n in range(6)], 'design_id': wall.OWN_PREFIX + 'list'}
        config, ids = self.drawn([{'cards': [rows]}])
        self.assertEqual([rows], [wall.find_card(config, cid) for cid in ids])

    def test_every_card_of_a_very_large_grid_is_found(self):
        tiles = [{'type': 'tile', 'entity': f'light.l{n}'} for n in range(102)]
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [{'type': 'grid', 'cards': tiles}]}]}]}
        drawn = [entity for cid in self.screens(config) for entity, _ in wall.slot_entries(wall.find_card(config, cid))]
        self.assertEqual({tile['entity'] for tile in tiles}, set(drawn))

    def test_a_card_with_a_screen_of_its_own_leaves_room_for_the_others(self):
        tiles = [{'type': 'tile', 'entity': f'light.l{n}'} for n in range(4)]
        config = {'views': [{'type': 'sections', 'sections': [{'cards': tiles}]}]}
        ids = self.screens(config, apart={'v0.s0.c1'})
        self.assertEqual([[0, 2, 3], [1]], [sorted(wall._rich_indexes(wall.RICH_ID.match(cid))) for cid in ids])

    def test_two_cards_of_a_kind_of_one_printer_never_share_a_screen(self):
        spool = {'type': 'custom:ha-bambulab-spool-card', 'spool': 'a'}
        tile = {'type': 'tile', 'entity': 'light.a'}
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [spool, {**spool, 'spool': 'b'}, tile]}]}]}
        ids = [sorted(wall._rich_indexes(wall.RICH_ID.match(cid))) for cid in self.screens(config)]
        self.assertEqual([0, 1, 2], sorted(i for at in ids for i in at))
        self.assertFalse(any({0, 1} <= set(at) for at in ids))

    def test_a_stack_taller_than_the_screen_has_its_cards_side_by_side(self):
        cards = [{'type': 'entities', 'entities': [f'light.{k}{n}' for n in range(4)]} for k in 'ab']
        stack = {'type': 'vertical-stack', 'cards': cards}
        config, (cid,) = self.drawn([{'cards': [stack]}])
        card = wall.find_card(config, cid)
        self.assertEqual('horizontal-stack', card['type'])
        self.assertEqual([[cards[0]], [cards[1]]], [half['cards'] for half in card['cards']])
        with self.assertRaises(wall.WallError):
            wall.find_card(config, cid[:-1] + '2')

    def test_a_stack_is_as_tall_as_what_shows_of_it(self):
        photo = {'type': 'picture-entity', 'entity': 'camera.a'}
        when = {'type': 'conditional', 'conditions': [{'condition': 'state', 'entity': 'sun.sun', 'state': 'up'}], 'card': photo}
        stack = {'type': 'vertical-stack', 'cards': [when, photo, {'type': 'tile', 'entity': 'light.a'}]}
        config = {'views': [{'type': 'sections', 'sections': [{'cards': [stack, {'type': 'tile', 'entity': 'light.b'}]}]}]}
        self.assertTrue(wall.may_hide_some(stack))
        self.assertFalse(wall.may_hide_some({**stack, 'cards': stack['cards'][1:]}))

        def count(texts):
            lay = wall.screens(wall.layout(config, None), 320, width=533, config=config, font_scale=4 / 3, texts=texts)
            return len(lay['views'][0]['screens'])
        self.assertEqual(2, count(None))
        self.assertEqual(1, count({'v0.s0.c0': wall.shown_card(stack, lambda _: 'down')}))

    def test_a_link_in_a_text_takes_the_room_of_its_words(self):
        text = {'type': 'markdown', 'content': 'Builds [main](https://example.com/' + 'x' * 400 + ')'}
        self.assertEqual(wall.drawn_height({**text, 'content': 'Builds main'}, 262), wall.drawn_height(text, 262))

    def test_a_card_is_tried_in_the_place_it_has(self):
        texts = [{'type': 'markdown', 'content': 'word'}, {'type': 'tile', 'entity': 'light.a'}]
        config = {'views': [{'type': 'sections', 'sections': [{'cards': texts}]}]}
        placed = wall.in_its_place(config, 'v0.g533c2-i0k0n0i1k1n0', 1)
        self.assertEqual([[wall.COLUMN_SPACER], [texts[1]]], [half['cards'] for half in placed['cards']])
        across = wall.in_its_place(config, 'v0.g533c1-w0i1k0n0', 0)
        self.assertEqual([texts[0]], across['cards'])
        self.assertIsNone(wall.in_its_place(config, 'v0.p0-1', 1))

    def drawn(self, config, height=320, width=533, font_scale=4 / 3, **more):
        """Each screen of the first view, as its columns (after what goes across it) of what is in them."""
        config = {'views': [{'type': 'sections', 'sections': config}]}
        lay = wall.screens(wall.layout(config, None), height, frozenset(), frozenset(), width, config, font_scale, **more)
        return config, [screen['id'] for screen in lay['views'][0]['screens']]

    def names(self, config, cid):
        def name(card):
            if card['type'] == wall.SIZED_CARD:
                return name(card['cards'][0])
            if 'cards' in card:
                inner = [name(child) for child in card['cards']]
                return tuple(inner) if card['type'] == 'horizontal-stack' else inner
            return card.get('name') or card.get('heading') or card['type']
        return name(wall.find_card(config, cid))

    @staticmethod
    def tiles(*names, **more):
        return [{'type': 'tile', 'entity': f'light.{name}', 'name': name, **more} for name in names]

    def test_what_is_beside_a_narrow_design_is_not_left_empty(self):
        door = {'type': 'tile', 'entity': 'cover.door', 'name': 'door', 'design_id': 'user:door',
                wall.OWN_SHAPE: (((262, 275), (533, 560)), 320, None)}
        config, ids = self.drawn([{'cards': [door, *self.tiles('a', 'b')]}])
        self.assertEqual([(['door'], ['a', 'b'])], [self.names(config, cid) for cid in ids])

    def test_a_dial_is_not_stretched_over_a_screen(self):
        shape = (((262, 291), (533, 170)), 320, None)  # Across the screen its design has no dial.
        dials = [{'type': 'thermostat', 'entity': f'climate.{name}', 'name': name, 'design_id': 'user:dial', wall.OWN_SHAPE: shape}
                 for name in 'abc']
        config, ids = self.drawn([{'cards': [*dials, *self.tiles('d')]}])
        self.assertEqual([(['a'], ['b']), (['c'], ['d'])], [self.names(config, cid) for cid in ids])

    def test_a_grid_too_narrow_for_its_columns_has_more_rows(self):
        grid = {'type': 'grid', 'columns': 4, 'square': False, 'cards': self.tiles('a', 'b', 'c', 'd')}
        self.assertEqual([4, 2, 2], [wall.cards_across(grid, width) for width in (584, 583, 262)])
        self.assertEqual(1, wall.cards_across({**grid, 'cards': [{'type': 'entities', 'entities': []}] * 4}, 533))
        self.assertEqual(wall.ROW_GAP + 2 * wall.drawn_height(grid, 600), wall.drawn_height(grid, 262))
        # Buttons need less, and a picture stays as wide as a column of the grid.
        self.assertEqual(3, wall.cards_across({**grid, 'cards': [{'type': 'button'}] * 4}, 262))
        self.assertEqual(3, wall.cards_across({'type': 'grid', 'cards': [{'type': 'picture-entity'}]}, 533))
        pair = {**grid, 'columns': 3, 'cards': [{'type': 'button', 'entity': f'light.{name}'} for name in 'ab']}
        self.assertEqual(['light.a', 'light.b', None], [wall._entity_at(pair, x, 20, 533) for x in (100, 200, 400)])
        # A touch finds the card that is there, in a last row that is stretched too.
        three = {**grid, 'cards': grid['cards'][:3]}
        self.assertEqual(['light.a', 'light.b', 'light.c', 'light.c'],
                         [wall._entity_at(three, x, y, 262) for x, y in ((20, 20), (200, 20), (20, 80), (200, 80))])

    def test_a_small_card_shares_a_screen_with_a_photo_drawn_smaller(self):
        photo = {'type': 'picture-entity', 'entity': 'camera.a', 'name': 'photo'}
        config, ids = self.drawn([{'cards': [photo, *self.tiles('a')]}])
        self.assertEqual([(['photo'], ['a'])], [self.names(config, cid) for cid in ids])

    def test_headings_stay_above_their_cards(self):
        sections = [{'cards': [{'type': 'heading', 'heading': name.upper()}, *self.tiles(f'{name}1', f'{name}2')]}
                    for name in 'ab']
        config, ids = self.drawn(sections)
        self.assertEqual([(['A', 'a1', 'a2'], ['B', 'b1', 'b2'])], [self.names(config, cid) for cid in ids])
        # All of one heading: it goes across, and its cards row by row, as on a dashboard.
        config, ids = self.drawn([{'cards': [{'type': 'heading', 'heading': 'A'}, *self.tiles('1', '2', '3', '4')]}])
        self.assertEqual([['A', (['1', '3'], ['2', '4'])]], [self.names(config, cid) for cid in ids])

    def test_cards_side_by_side_are_as_high(self):
        config = {'views': [{'cards': [{'type': 'tile', 'entity': 'sensor.humidity'}, *self.tiles('a', 'b', 'c')]}]}
        (cid,) = self.screens(config)
        self.assertEqual({156}, {height for column in self.cells(config, cid) for _, _, height in column})

    def test_a_long_list_is_cut_even_and_says_its_heading_once(self):
        rows = [f'sensor.r{i}' for i in range(9)]
        config, ids = self.drawn([{'cards': [{'type': 'heading', 'heading': 'Rows'}, {'type': 'entities', 'entities': rows}]}])
        (card,) = [wall.find_card(config, cid) for cid in ids]
        heading, columns = card['cards']
        self.assertEqual('Rows', heading['heading'])
        self.assertEqual([rows[:5], rows[5:]], [column['cards'][0]['entities'] for column in columns['cards']])

    def test_a_grids_tiles_are_cards_of_their_own(self):
        grid = {'type': 'grid', 'columns': 4, 'cards': self.tiles('a', 'b', 'c', 'd')}
        config = {'views': [{'cards': [grid]}]}
        (cid,) = self.screens(config)
        self.assertEqual((['a', 'c'], ['b', 'd']), self.names(config, cid))
        self.assertEqual(wall.find_card(config, 'v0.c0'), grid)
        # One with a card that can't fill a place stays whole.
        mixed = {'views': [{'cards': [{**grid, 'cards': [*grid['cards'], {'type': 'entities', 'entities': rows}]}
                                      for rows in [['light.a']]]}]}
        self.assertEqual('grid', wall.find_card(mixed, self.screens(mixed)[0])['type'])

    def test_every_screen_holds_what_it_can_however_many_cards_there_are(self):
        for count in range(1, 20):
            config = {'views': [{'cards': self.tiles(*map(str, range(count)))}]}
            ids = self.screens(config)
            with self.subTest(count):
                self.assertEqual(list(range(count)), [i for cid in ids for i in sorted(wall._rich_indexes(wall.RICH_ID.match(cid)))])
                self.assertEqual(-(-count // 6), len(ids))

    def test_the_text_of_a_compact_screen_is_as_large_as_asked(self):
        _, ids = self.drawn([{'cards': self.tiles('a', 'b')}])
        self.assertEqual(['v0.g533c2-i0k0n0i1k1n0'], ids)
        self.assertFalse(wall.is_rich(ids[0]))
        self.assertEqual((10, 20, 533, 4 / 3), wall.touched_on(ids[0], (10, 20, 533, 4 / 3)))

    def test_a_state_goes_under_a_name_it_leaves_no_room_for(self):
        def below(*names, width=533):
            pair = {'type': 'horizontal-stack', 'cards': self.tiles(*names)}
            return ['state_position' in tile for tile in wall.readable_names(pair, width, 4 / 3)['cards']]
        self.assertEqual([False, False], below('Hall', 'Attic'))
        self.assertEqual([True, True], below('Hall', 'Electricity used'))
        self.assertEqual([False, False], below('Hall', 'Electricity used', width=800))
        placed = self.tiles('Electricity used', design_id='user:tile')[0]
        self.assertEqual(placed, wall.readable_names(placed, 262, 4 / 3))

    def test_a_dial_keeps_its_cards_name_and_actions_but_not_what_only_a_tile_has(self):
        tile = {**self.HOME['views'][0]['sections'][0]['cards'][1], 'hold_action': {'action': 'none'}}
        self.assertEqual({'type': 'thermostat', 'entity': 'climate.study', 'name': 'Study', 'hold_action': {'action': 'none'}},
                         wall._as_drawn(tile, 't'))

    def test_a_sensor_stays_a_tile_while_nothing_is_known_of_it_or_it_says_something_else(self):
        sensor = {'type': 'tile', 'entity': 'sensor.humidity'}
        for card, facts in ((sensor, {}), ({**sensor, 'state_content': 'last_changed'}, self.FACTS)):
            with self.subTest(card):
                config = {'views': [{'cards': [card]}]}
                self.assertEqual([[('tile', 533, 160)]], self.cells(config, self.screens(config, facts=facts)[0]))

    def test_what_is_known_of_a_sensor(self):
        for attributes, unit, fact in (
            ({'unit_of_measurement': '%'}, None, 'percent'), ({}, '%', 'percent'),
            ({'unit_of_measurement': 'W', 'state_class': 'measurement'}, None, 'measured'),
            ({'unit_of_measurement': 'kWh', 'state_class': 'total'}, None, 'other'),
            ({'friendly_name': 'Mode'}, None, 'other'), ({}, None, None),
        ):
            with self.subTest(attributes):
                self.assertEqual(fact, wall.entity_facts(attributes, unit))

    def test_no_column_is_taller_than_the_screen(self):
        for height in (272, 320, 480):
            for width in (262, 533, 800):
                for cid in self.screens(height=height, width=width):
                    card = wall.find_card(self.HOME, cid)
                    for column in card['cards'] if card['type'] == 'horizontal-stack' else [card]:
                        with self.subTest(cid):
                            self.assertLessEqual(wall.drawn_height(column, 262, 1.15), height)

    def test_every_card_but_a_heading_is_on_one_screen(self):
        config = {'views': [{'cards': [{'type': 'heading', 'heading': 'A'}, *([self.TILE] * 23)]}]}
        lay = wall.screens(wall.layout(config, None), 320, frozenset(), frozenset(), 533, config, 1, None,
                           wall.rich_cards(config, 'rich'), {})
        shown = [card for screen in lay['views'][0]['screens'] for card in screen['cards'] if card != 'v0.c0']
        self.assertEqual([f'v0.c{i}' for i in range(1, 24)], sorted(shown, key=lambda c: int(c[4:])))

    def test_a_card_without_a_design_has_a_screen_of_its_own_and_a_hidden_one_has_none(self):
        config = {'views': [{'cards': [self.TILE, self.TILE, self.TILE]}]}
        sizes = [wall.screen_size(cid) for cid in self.screens(config, apart={'v0.c1'}, skip={'v0.c2'})]
        self.assertEqual([1, 1], sizes)

    def test_a_column_with_nothing_in_it_leaves_its_width(self):
        config = {'views': [{'cards': [{'type': 'tile', 'entity': 'climate.study'}]}]}
        self.assertEqual([[('thermostat', 533, 320)]], self.cells(config, self.screens(config)[0]))

    def test_an_id_that_names_no_screen_is_refused(self):
        for cid in ('v0.f533c2-i99k0c100', 'v0.f533c2-i1k5c100', 'v0.f533c0-i1k0c100', 'v7.f533c1-i0k0c100',
                    'v0.f533c1-i1k0c0', 'v0.f533c2-i1k1c100', 'v0.f533c1-w99i1k0c100',
                    'v0.f533c1-i1j0k0c100', 'v0.f533c1-i6k0l903', 'v0.f533c1-i1k0l2'):
            with self.subTest(cid), self.assertRaises(wall.WallError):
                wall.find_card(self.HOME, cid)

    def test_a_tap_on_a_dials_plus_sets_that_rooms_temperature(self):
        card = wall.find_card(self.HOME, self.screens()[0])
        plus = ha_action(kind='CallService', domain='climate', service='set_temperature',
                         entityId='climate.s1', serviceData={'temperature': 20.5})
        now = {e: types.SimpleNamespace(state='heat', attributes={'temperature': t})
               for e, t in (('climate.study', 15), ('climate.attic', 18))}
        self.assertEqual(('climate', 'set_temperature', {'entity_id': 'climate.attic', 'temperature': 18.5}),
                         wall.service_call(wall.resolve_tap(card, plus, now, '\u00b0C')))

    def test_only_a_graph_with_a_place_of_its_own_reads_history(self):
        first = self.screens()[1]
        self.assertEqual({'sensor.outside': wall.GRAPH_HOURS}, wall.history_windows(wall.find_card(self.HOME, first)))
        self.assertEqual({}, wall.history_windows({'type': 'vertical-stack', 'cards': [{'type': 'sensor', 'entity': 'sensor.a'}]}))

    def test_a_sensor_without_readings_is_a_tile(self):
        card = wall.find_card(self.HOME, self.screens()[0])
        self.assertEqual(card, wall.without_bare_graphs(card, {'sensor.outside': ['1', '2']}))
        bare = json.dumps(wall.without_bare_graphs(card, {}))
        self.assertNotIn('"sensor"', bare)
        self.assertNotIn('hours_to_show', bare)

    def test_a_server_gets_the_size_but_not_the_choice(self):
        config = {'views': [{'cards': [{**self.TILE, wall.LAYOUT_KEY: 'rich'}]}]}
        card = wall.find_card(config, self.screens(config)[0])
        sent = wall.without_own_keys(wall.strip_wrapper_meta(card))
        self.assertEqual({'type': wall.SIZED_CARD, 'width': 533, 'height': 160, 'cards': [self.TILE]}, sent['cards'][0])
        self.assertEqual({'type': 'vertical-stack', 'cards': [self.TILE]}, wall.without_sizes(sent))

    def test_text_is_no_larger_than_leaves_room(self):
        look = ('braun', True, None, (1, 4 / 3, 533, 320, 'androidx'), None, None, 'rich')
        self.assertEqual((1, 1.15, 533, 320, 'androidx'), wall.rich_look(look)[3])
        small = (*look[:3], (1, 1, 533, 320, 'androidx'), *look[4:])
        self.assertEqual(small, wall.rich_look(small))

    def test_a_finger_is_looked_up_with_the_text_its_screen_has(self):
        at = (10, 20, 533, 4 / 3)
        self.assertEqual((10, 20, 533, 1.15), wall.touched_on(self.screens()[0], at))
        self.assertEqual(at, wall.touched_on('v0.p0-2', at))
        self.assertIsNone(wall.touched_on(self.screens()[0], None))

    def test_the_settings_and_details_stay_compact(self):
        for config in (wall.settings_config([], None, 'classic', True, []),
                       wall.details_config('light.a', 'on', {'friendly_name': 'A'}, None)):
            self.assertEqual(set(), wall.rich_cards(config, 'rich'))

    def test_a_device_design_keeps_its_place_on_a_shared_screen(self):
        round_ = {'type': 'thermostat', 'entity': 'climate.study', 'design_id': 'pack:round'}
        sent = wall.strip_wrapper_meta({'type': 'vertical-stack', 'cards': [round_, {**self.TILE, 'design_id': 'library:tile'}]})
        self.assertEqual(['pack:round', None], [c.get('design_id') for c in sent['cards']])


class SettingsTest(unittest.TestCase):
    DASHBOARDS = [{'url_path': 'dashboard-networks', 'title': 'Networks', 'default': True},
                  {'url_path': 'dashboard-energy', 'title': 'Energy', 'default': False}]
    HOME = {'views': [{'type': 'sections', 'sections': [{'cards': [
        {'type': 'heading', 'heading': 'Speeds'},
        {'type': 'tile', 'entity': 'sensor.down', 'grid_options': {'columns': 6}},
        {'type': 'picture-entity', 'entity': 'camera.door'},
        {'type': 'tile', 'entity': 'sensor.up'},
        {'type': 'grid', 'columns': 4, 'cards': [{'type': 'tile', 'entity': f'device_tracker.d{i}'} for i in range(8)]},
        {'type': 'entities', 'entities': ['sensor.a', 'sensor.b', 'sensor.c', 'sensor.d']},
    ]}]}]}

    def config(self, home=None, style='classic', dark=True):
        preview = wall.preview_cards(self.HOME)
        return wall.settings_config(self.DASHBOARDS, home, style, dark, preview)

    def test_a_setting_taps_through_as_a_navigate_the_device_reads(self):
        path = wall.setting_path('theme', 'rugged')
        self.assertEqual(wall.parse_setting(path), ('theme', 'rugged'))
        self.assertIsNone(wall.parse_setting('/dashboard-networks/0'))
        self.assertIsNone(wall.parse_setting(wall.SETTINGS_PATH + 'theme'))

    def test_the_preview_is_the_home_dashboards_entity_cards(self):
        cards = wall.preview_cards(self.HOME)
        self.assertEqual([c['entity'] for c in cards], ['sensor.down', 'sensor.up', 'device_tracker.d0', 'device_tracker.d1'])
        self.assertNotIn('grid_options', cards[0])

    def test_the_home_and_mode_choices_mark_the_current_one(self):
        general = self.config(home='dashboard-energy', dark=False)['views'][0]['sections'][0]['cards']
        homes = general[1]['cards']
        self.assertEqual([b['icon'] for b in homes], ['mdi:view-dashboard-outline', 'mdi:check-circle'])
        self.assertEqual(homes[0]['tap_action']['navigation_path'], wall.setting_path('home', 'dashboard-networks'))
        light, dark = general[3]['cards']
        self.assertEqual(light['icon'], 'mdi:check-circle')
        # No home set: the list's default is home.
        homes = self.config()['views'][0]['sections'][0]['cards'][1]['cards']
        self.assertEqual(homes[0]['icon'], 'mdi:check-circle')

    def test_the_home_choices_share_a_screen_with_their_heading(self):
        dashboards = [{'url_path': f'd{i}', 'title': f'D{i}', 'default': i == 0} for i in range(8)]
        config = wall.settings_config(dashboards, None, 'classic', True, [])
        screens = wall.screens(wall.layout(config, wall.SETTINGS_DASHBOARD), 432, width=776)['views'][0]['screens']
        self.assertTrue(screens[0]['id'].startswith('v0.p0-'), screens[0]['id'])
        # The first view stays a few screens: a panel loads every screen of a view at once.
        self.assertLessEqual(len(screens), 5)
        # The recommended themes share a screen with their heading.
        themes = [str(wall.find_card(config, s['id'])) for s in screens]
        themes = [card for card in themes if 'Recommended themes' in card]
        self.assertEqual(len(themes), 1)
        self.assertIn(f'/terrazzo-settings/{wall.RECOMMENDED_THEMES[-1]}', themes[0])

    def test_the_themes_that_suit_a_panel_come_first(self):
        def groups(style):
            cards = self.config(style=style)['views'][0]['sections'][0]['cards'][4:]
            found = {}
            for card in cards:
                if card['type'] == 'heading':
                    buttons = found.setdefault(card['heading'], [])
                else:
                    buttons += [b['tap_action']['navigation_path'].rpartition('/')[2] for b in card['cards']]
            return found

        recommended, others = groups('ev-dash').values()
        self.assertEqual(tuple(recommended), wall.RECOMMENDED_THEMES)
        # Every theme once, whichever group it is in.
        self.assertEqual(sorted(recommended + others), sorted(t[0] for t in wall.THEMES))
        self.assertEqual(list(groups('ev-dash')), ['Recommended themes · EV Dash', 'More themes'])
        self.assertEqual(list(groups('rugged')), ['Recommended themes', 'More themes · Rugged Digital'])

    def test_each_theme_is_a_view_drawn_in_it(self):
        config = self.config(style='rugged', dark=False)
        self.assertEqual(len(config['views']), 1 + len(wall.THEMES))
        general = config['views'][0]['sections'][0]['cards']
        rugged_button = [b for g in general[4:] for b in g.get('cards', []) if b['icon'] == 'mdi:check-circle'][0]
        self.assertEqual(rugged_button['tap_action']['navigation_path'], '/terrazzo-settings/rugged')
        lay = wall.layout(config, wall.SETTINGS_DASHBOARD)
        index = 1 + [t[0] for t in wall.THEMES].index('rugged')
        self.assertEqual(lay['views'][index]['path'], 'rugged')
        screens = wall.screens(lay, 432, width=776)['views'][index]['screens']
        self.assertEqual(len(screens), 1)
        card = wall.find_card(config, screens[0]['id'])
        theme, plain = wall.theme_of(card)
        self.assertEqual(theme, ('rugged', False))
        self.assertNotIn(wall.THEME_KEY, plain)
        self.assertEqual(plain['cards'][0]['heading'], 'Rugged Digital · in use')
        use, back = plain['cards'][-1]['cards']
        self.assertEqual(use['tap_action']['navigation_path'], wall.setting_path('theme', 'rugged'))
        self.assertEqual(back['tap_action']['navigation_path'], '/terrazzo-settings/settings')
        # A dark-only theme draws dark on a light panel.
        nixie = config['views'][1 + [t[0] for t in wall.THEMES].index('nixie')]['sections'][0]['cards'][0]
        self.assertTrue(nixie[wall.DARK_KEY])
        self.assertEqual(wall.theme_of({'type': 'tile'}), (None, {'type': 'tile'}))

    def test_a_button_without_an_entity_has_a_slot_its_tap_is_found_by(self):
        press = {'action': 'perform-action', 'perform_action': 'script.goodnight'}
        stack = wall.shown_card({'type': 'horizontal-stack', 'cards': [
            {'type': 'button', 'entity': 'light.hall'},
            {'type': 'button', 'name': 'Goodnight', 'icon': 'mdi:bed', 'tap_action': press},
            {'type': 'button', 'icon': 'mdi:help'}]}, lambda entity: 'on')
        self.assertEqual(['light.hall'], wall.entity_ids(stack))

        def tap(slot):
            return wall.resolve_tap(stack, ha_action(kind='Toggle', entityId=slot))

        self.assertEqual(('script', 'goodnight', {}), wall.service_call(tap('sensor.s1')))
        self.assertEqual('None', tap('sensor.s2')['kind'])
        self.assertEqual('None', wall.resolve_tap(stack['cards'][2])['kind'])
        self.assertEqual(('script', 'goodnight', {}), wall.service_call(wall.resolve_tap(stack['cards'][1])))

    def test_a_button_with_its_own_action_has_the_plain_buttons_design(self):
        button = {'type': 'button', 'entity': 'sun.sun', 'name': 'Home',
                  'tap_action': {'action': 'navigate', 'navigation_path': '/x'}}
        self.assertEqual(wall.panel_card(button), {'type': 'button', 'entity': 'sun.sun', 'name': 'Home'})
        # Its tap is still its own.
        self.assertEqual(wall.resolve_tap(button)['kind'], 'Navigate')
