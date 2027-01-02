"""Where a wall display's designs come from, and what that server is sent (wall.py), against stand-ins
for Home Assistant and aiohttp that keep every call made."""
import asyncio
import importlib.util
import json
import os
import re
from pathlib import Path
import sys
import types
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'
SHA = 'a' * 64
TOKEN = 'Bearer the-panels-own-token'


class Stub(types.ModuleType):
    """A module any name can be imported from."""

    def __getattr__(self, name):
        if name.startswith('__'):
            raise AttributeError(name)
        return mock.MagicMock(name=name)


class HomeAssistantView:
    pass


class Response:
    def __init__(self, status=200, body=None, headers=None, data=None):
        self.status, self.body, self.headers, self.data = status, body, headers or {}, data


class Template:
    """Home Assistant's template, for `{{ states('<entity>') }}` and `{{ now() }}` alone."""

    def __init__(self, text, hass):
        self.text, self.hass = text, hass

    def async_render_to_info(self, variables):
        read = set()

        def value(match):
            if match.group(1) is None:
                return variables['user']
            read.add(match.group(1))
            return self.hass.states[match.group(1)].state

        if 'broken' in self.text:
            raise wall.TemplateError('broken')
        timed = '{{ now() }}' in self.text
        text = self.text.replace('{{ now() }}', '12:00')
        text = re.sub(r"\{\{ (?:states\('([^']+)'\)|user) \}\}", value, text)
        return types.SimpleNamespace(result=lambda: text, filter=lambda entity: entity in read,
                                     has_time=timed, all_states=False)


def load():
    """wall.py and the modules it names, with Home Assistant and aiohttp stood in for."""
    names = ['voluptuous', 'aiohttp']
    for name in ('', '.auth', '.auth.permissions', '.auth.permissions.const', '.components',
                 '.components.http', '.const', '.core', '.exceptions', '.helpers',
                 '.helpers.aiohttp_client', '.helpers.dispatcher', '.helpers.event',
                 '.helpers.storage', '.helpers.template', '.util'):
        names.append('homeassistant' + name)
    stubs = {name: Stub(name) for name in names}
    for stub in stubs.values():
        stub.__path__ = []
    errors = {name: type(name, (Exception,), {}) for name in
              ('HomeAssistantError', 'ServiceNotFound', 'TemplateError', 'Unauthorized')}
    vars(stubs['homeassistant.exceptions']).update(errors)
    stubs['homeassistant.components.http'].HomeAssistantView = HomeAssistantView
    stubs['homeassistant.helpers.template'].Template = Template
    stubs['homeassistant.core'].callback = lambda function: function
    stubs['aiohttp'].ClientError = type('ClientError', (Exception,), {})
    stubs['aiohttp'].web = types.SimpleNamespace(
        Response=Response,
        json_response=lambda data, status=200: Response(status, data=data))
    package = '_terrazzo_wall_pkg'
    stubs[package] = types.ModuleType(package)
    stubs[package].__path__ = [str(ROOT)]
    # Only the add-on's lookup matters here; edits.py is how dashboards are read.
    finder = types.ModuleType(f'{package}.design_server')
    finder.NotKnown = type('NotKnown', (Exception,), {})
    edits = types.ModuleType(f'{package}.edits')
    stubs[finder.__name__], stubs[edits.__name__] = finder, edits
    stubs[package].design_server, stubs[package].edits = finder, edits
    with mock.patch.dict(sys.modules, stubs):
        spec = importlib.util.spec_from_file_location(f'{package}.wall', ROOT / 'wall.py')
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
    return module


wall = load()


class Session:
    """aiohttp's session: keeps each call, and answers a resolve with [values]."""

    def __init__(self, values=None):
        self.calls = []
        self.values = values or {}

    def _call(self, url, json=None, headers=None, **_):
        self.calls.append(types.SimpleNamespace(url=url, json=json, headers=headers))
        return self

    get = post = _call

    async def __aenter__(self):
        return types.SimpleNamespace(status=200, headers={}, json=self._json, read=self._read)

    async def __aexit__(self, *_):
        return False

    async def _json(self, content_type=None):
        return {'sha256': SHA, 'exact': True, 'bindings': self.values}

    async def _read(self):
        return b'{"fonts": []}'


class Dashboard:
    def __init__(self, config):
        self.config = config

    async def async_load(self, _force):
        return self.config


def state(entity, value, **attributes):
    return types.SimpleNamespace(entity_id=entity, state=value, attributes=attributes)


DISARM = {'action': 'perform-action', 'perform_action': 'alarm_control_panel.alarm_disarm',
          'target': {'entity_id': 'alarm_control_panel.house'}, 'data': {'code': '4711'}}
CARD = {'type': 'entities', 'visibility': [{'condition': 'user', 'users': ['panel-user']}],
        'entities': [{'entity': 'camera.drive', 'tap_action': DISARM}, 'person.pat', 'light.kitchen']}
STATES = [
    state('camera.drive', 'idle', friendly_name='Drive', access_token='cam-token',
          entity_picture='/api/camera_proxy/camera.drive?token=cam-token'),
    state('person.pat', 'home', friendly_name='Pat', latitude=51.501, longitude=-0.142,
          gps_accuracy=12, user_id='pat-user', source='device_tracker.pats_phone'),
    state('light.kitchen', 'on', friendly_name='Kitchen', brightness=128),
    state('sun.sun', 'above_horizon', elevation=12.34, azimuth=201.98, rising=False,
          next_setting='2026-12-29T15:57:41+00:00'),
]


class PanelTest(unittest.TestCase):
    """A panel that asks a Home Assistant for its dashboard, `wall`."""

    def setUp(self):
        self.addon = None
        self.options = {'hosted_designs': True}
        self.session = Session()
        wall.async_get_clientsession = lambda hass, **_: self.session

        async def async_find(hass, fresh=False, strict=False):
            self.assertTrue(strict, 'a Supervisor that does not answer must not read as no add-on')
            if isinstance(self.addon, Exception):
                raise self.addon
            return self.addon

        wall.design_server.async_find = async_find
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard({'views': [{'cards': [CARD]}]}), {})}
        states = {s.entity_id: s for s in STATES}
        self.hass = types.SimpleNamespace(
            data={}, states=states, bus=mock.MagicMock(),
            config=types.SimpleNamespace(time_zone='Europe/London'),
            config_entries=types.SimpleNamespace(
                async_entries=lambda domain: [types.SimpleNamespace(options=self.options)]))
        user = types.SimpleNamespace(
            id='panel-user', name='Panel', permissions=types.SimpleNamespace(check_entity=lambda *_: True))

        class Request(dict):
            headers = {'Authorization': TOKEN}
            query = {}
            query_string = 'family=roboto&size=20&chars=abc'

        self.request = Request(hass_user=user)
        environ = {k: v for k, v in os.environ.items() if k != wall.ENV_DESIGN_SERVER}
        patch = mock.patch.dict(os.environ, environ, clear=True)
        patch.start()
        self.addCleanup(patch.stop)

    def find(self):
        return asyncio.run(wall._design_server(self.hass, self.request))

    def refused(self):
        with self.assertRaises(wall.wall_api.WallError) as raised:
            self.find()
        self.assertEqual(503, raised.exception.status)
        return raised.exception.message

    def every_route(self):
        """Each route that asks a design server, once."""
        async def run():
            for view, args in ((wall.WallCardView, ('wall', 'v0.c0')), (wall.WallBlobView, (SHA,)),
                               (wall.WallFontsView, ()), (wall.WallGlyphsView, ())):
                answer = await view(self.hass).get(self.request, *args)
                self.assertEqual(200, answer.status, (view.__name__, answer.data))
            self.request.query = {'wait': '0'}
            values = await wall.WallValuesView(self.hass).get(self.request, 'wall')
            self.assertEqual(SHA, values.data['cards']['v0.c0']['design'], values.data)
        asyncio.run(run())
        self.assertEqual(5, len(self.session.calls))

    def hold(self, body, card_id='v0.c0'):
        async def read():
            return body
        self.request.body_exists = True
        self.request.json = read
        self.hass.services = mock.MagicMock()
        answer = asyncio.run(wall.WallDetailsView(self.hass).post(self.request, 'wall', card_id))
        self.assertEqual([], self.hass.services.mock_calls)
        self.assertEqual(200, answer.status, answer.data)
        return answer.data['dashboard']


class WallDesignServerTest(PanelTest):
    def test_a_finger_held_on_a_row_answers_its_details_and_runs_nothing(self):
        held = '{"type": "ee.schimke.ha.rc.components.HaAction.CallService", "entityId": "camera.s0"}'
        self.assertEqual('terrazzo-details.camera.drive', self.hold({'action': held}))
        self.assertIsNone(self.hold({}))

    def test_an_entity_the_user_may_not_read_has_no_details(self):
        self.request['hass_user'].permissions.check_entity = lambda entity, _: entity != 'person.pat'
        self.assertIsNone(self.hold({'action': '{"type": "HaAction.MoreInfo", "entityId": "person.s1"}'}))
        with self.assertRaises(wall.wall_api.WallError) as raised:
            asyncio.run(wall._dashboard(self.hass, self.request['hass_user'], 'terrazzo-details.person.pat'))
        self.assertEqual(404, raised.exception.status)

    def test_the_environments_server_comes_first(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        os.environ[wall.ENV_DESIGN_SERVER] = 'http://designs.lan:8080/'
        self.assertEqual(('http://designs.lan:8080', {'Authorization': TOKEN}, False), self.find())

    def test_then_the_add_on(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.assertEqual(('http://abc-card-designs:8099', {'Authorization': TOKEN}, False), self.find())

    def test_then_ha_coo_ee(self):
        self.assertEqual(('https://ha.coo.ee', {}, True), self.find())

    def test_a_stopped_add_on_keeps_cards_at_home(self):
        self.addon = {'state': 'stopped', 'hostname': 'abc-card-designs'}
        self.assertIn("isn't running", self.refused())

    def test_so_does_a_supervisor_that_does_not_answer(self):
        self.addon = wall.design_server.NotKnown('timeout')
        self.refused()

    def test_nothing_is_sent_until_the_option_is_turned_on(self):
        for options in ({}, {'hosted_designs': False}):
            with self.subTest(options):
                self.options = options
                self.assertIn('install the Terrazzo Card Designs add-on', self.refused())

    def test_the_option_leaves_the_homes_own_server_alone(self):
        self.options = {'hosted_designs': False}
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.assertFalse(self.find().hosted)

    def test_no_route_sends_ha_coo_ee_the_panels_token(self):
        self.every_route()
        for call in self.session.calls:
            self.assertTrue(call.url.startswith('https://ha.coo.ee/'), call.url)
            self.assertNotIn(TOKEN, json.dumps([call.headers, call.json]))
            self.assertNotIn('Authorization', call.headers)

    def test_nor_when_the_environment_names_it(self):
        for url in ('https://ha.coo.ee', 'https://HA.coo.ee:443/', 'http://ha.coo.ee./x'):
            with self.subTest(url):
                os.environ[wall.ENV_DESIGN_SERVER] = url
                found = self.find()
                self.assertEqual({}, found.headers)
                self.assertTrue(found.hosted)

    def test_the_homes_own_server_gets_it_on_every_route(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.every_route()
        for call in self.session.calls:
            self.assertEqual(TOKEN, call.headers['Authorization'], call.url)
        resolve = next(c for c in self.session.calls if c.url.endswith('/api/cards/resolve'))
        self.assertEqual(51.501, resolve.json['states']['person.pat']['attributes']['latitude'])

    def poll(self, **query):
        self.request.query = {'wait': '0', **query}
        return asyncio.run(wall.WallValuesView(self.hass).get(self.request, 'wall')).data

    def test_a_new_design_server_draws_every_card_again(self):
        first = self.poll()
        self.assertEqual({}, self.poll(since=first['cursor'])['cards'])
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        moved = self.poll(since=first['cursor'])
        self.assertTrue(moved['reset'])
        self.assertIn('v0.c0', moved['cards'])
        self.assertEqual(['https://ha.coo.ee/api/cards/resolve', 'http://abc-card-designs:8099/api/cards/resolve'],
                         [call.url for call in self.session.calls])

    def test_so_does_one_found_within_the_same_millisecond(self):
        with mock.patch.object(wall.time, 'time', return_value=1.0):
            first = self.poll()
            self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
            self.assertTrue(self.poll(since=first['cursor'])['reset'])

    def test_a_poll_that_waits_through_the_change_starts_over(self):
        async def run():
            view = wall.WallValuesView(self.hass)
            self.request.query = {'wait': '0'}
            first = (await view.get(self.request, 'wall')).data
            self.request.query = {'wait': '5', 'since': first['cursor']}
            waiting = asyncio.create_task(view.get(self.request, 'wall'))
            await asyncio.sleep(0.01)
            self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
            wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'light.kitchen'}))
            return (await waiting).data
        self.assertTrue(asyncio.run(run())['reset'])
        self.assertEqual(1, len(self.session.calls))

    def printers(self, *cards):
        """A dashboard of [cards], and one made-up printer that can come and go: (come, go)."""
        config = {'views': [{'cards': list(cards)}]}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard(config), {})}

        class States(dict):
            def async_all(self, _domains):
                return list(self.values())

        self.hass.states = States(self.hass.states)
        entries = {}
        helpers = types.ModuleType('homeassistant.helpers')
        helpers.device_registry = types.SimpleNamespace(async_get=lambda hass: types.SimpleNamespace(
            async_get=lambda device: types.SimpleNamespace(name_by_user=None, name='P1S_01P00A123456789')))
        helpers.entity_registry = types.SimpleNamespace(async_get=lambda hass: types.SimpleNamespace(entities=entries))
        patch = mock.patch.dict(sys.modules, {'homeassistant': types.ModuleType('homeassistant'), 'homeassistant.helpers': helpers})
        patch.start()
        self.addCleanup(patch.stop)

        def come():
            for name, value in (('print_progress', '40'), ('print_status', 'running'), ('access_code', '12345678')):
                entity = f'sensor.p1s_01p00a123456789_{name}'
                self.hass.states[entity] = state(entity, value)
                entries[entity] = types.SimpleNamespace(entity_id=entity, device_id='dev', platform='bambu_lab')

        def go():
            for entity in list(entries):
                del entries[entity], self.hass.states[entity]
        return come, go

    PRINTER = {'type': 'custom:ha-bambulab-print_status-card', 'printer': 'dev'}

    def test_a_printers_card_is_resolved_with_its_states_and_again_when_one_changes(self):
        self.printers(self.PRINTER)[0]()
        first = self.poll()
        sent = self.session.calls[-1].json
        self.assertEqual({'type': self.PRINTER['type'], 'entity_prefix': 'printer1'}, sent['card'])
        self.assertEqual({'sensor.printer1_print_progress', 'sensor.printer1_print_status'}, set(sent['states']))
        self.assertNotIn('01p00a', json.dumps(sent).lower())
        self.poll(since=first['cursor'])
        self.assertEqual(1, len(self.session.calls))
        for name, times in (('access_code', 1), ('print_progress', 2)):
            wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': f'sensor.p1s_01p00a123456789_{name}'}))
            self.poll(since=first['cursor'])
            self.assertEqual(times, len(self.session.calls), name)

    def left_out(self, **query):
        return [card['id'] for card in self.poll(screens='0', density='1', width='800', height='480', **query).get('left_out', [])]

    def without_design(self):
        """The server has no design for a printer's card without its printer."""
        class Refusing(Session):
            async def __aenter__(session):
                found = await Session.__aenter__(session)
                sent = json.dumps(session.calls[-1].json)
                if 'bambulab' in sent and 'printer1_' not in sent:
                    found.status = 404
                return found
        self.session = Refusing()

    def test_a_left_out_card_comes_back_with_its_printer(self):
        come, _ = self.printers(self.PRINTER, {'type': 'tile', 'entity': 'light.kitchen'})
        self.without_design()
        self.assertEqual(['v0.c0'], self.left_out())
        asked = len(self.session.calls)
        self.left_out()
        self.assertEqual(asked, len(self.session.calls), 'not on every poll')
        come()
        wall._wall(self.hass)._devices_changed(None)
        self.assertEqual([], self.left_out())
        self.assertIn('printer1_print_progress', json.dumps(self.session.calls[-1].json))

    def test_and_is_asked_for_again_after_a_while(self):
        come, _ = self.printers(self.PRINTER, {'type': 'tile', 'entity': 'light.kitchen'})
        self.without_design()
        self.assertEqual(['v0.c0'], self.left_out())
        come()
        self.assertEqual(['v0.c0'], self.left_out())
        with mock.patch.object(wall, 'SKIPPED_FOR', 0):
            self.assertEqual([], self.left_out())

    def test_a_card_that_is_alone_on_its_screen_comes_back_whole(self):
        come, _ = self.printers(self.PRINTER)
        self.without_design()
        screen = dict(screens='0', density='1', width='800', height='480')
        self.assertEqual([], self.poll(**screen)['screens'])
        come()
        with mock.patch.object(wall, 'SKIPPED_FOR', 0):
            answer = self.poll(**screen)
        self.assertEqual(['v0.p0-0c1'], answer['screens'])
        self.assertIn('design', answer['cards']['v0.p0-0c1'])

    def test_screens_are_whole_again_when_a_conditional_card_has_gone(self):
        """A panel showed a garage door as unavailable for an hour after it was back."""
        warning = {'type': 'conditional', 'conditions': [{'entity': 'sensor.link', 'state': 'off'}],
                   'card': {'type': 'tile', 'entity': 'sensor.link'}}
        cards = [warning, {'type': 'tile', 'entity': 'light.kitchen'}]
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard({'views': [{'cards': cards}]}), {})}
        screen = dict(screens='0', density='1', width='800', height='480')
        answers = []
        for link in ('on', 'off', 'on'):
            self.hass.states['sensor.link'] = state('sensor.link', link)
            wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'sensor.link'}))
            since = {'since': answers[-1]['cursor']} if answers else {}
            answers.append(self.poll(**screen, **since))
        first, warned, last = answers
        self.assertEqual(first['screens'], last['screens'])
        self.assertNotEqual(first['screens'], warned['screens'])
        for sid in last['screens']:
            self.assertIn('design', last['cards'][sid])

    def test_two_printers_cards_are_on_screens_of_their_own(self):
        come, _ = self.printers(self.PRINTER, self.PRINTER, {'type': 'tile', 'entity': 'light.kitchen'})
        come()
        self.left_out()
        for call in self.session.calls:
            self.assertLessEqual(json.dumps(call.json['card']).count('bambulab'), 1)

    def thermostat(self, call):
        """The hall's thermostat set to 22 as the dashboard, and [call] for its service."""
        card = {'type': 'thermostat', 'entity': 'climate.hall'}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard({'views': [{'cards': [card]}]}), {})}
        self.hass.states['climate.hall'] = state('climate.hall', 'heat', temperature=22)
        self.hass.config.units = types.SimpleNamespace(temperature_unit='°C')
        self.hass.services = types.SimpleNamespace(async_call=call, has_service=lambda *_: True)
        plus = {'type': 'ee.schimke.ha.rc.components.HaAction.CallService', 'domain': 'climate',
                'service': 'set_temperature', 'entityId': 'climate.s0', 'serviceData': {'temperature': 20.5}}

        async def body():
            return {'action': json.dumps(plus)}
        self.request.body_exists, self.request.json = True, body
        pause = mock.patch.object(wall.wall_pending, 'SEND_AFTER', 0.01)
        pause.start()
        self.addCleanup(pause.stop)

    def press(self):
        return wall.WallActionView(self.hass).post(self.request, 'wall', 'v0.c0')

    def test_a_thermostats_plus_sets_the_next_temperature(self):
        calls = []

        async def call(domain, service, data, **_):
            calls.append((domain, service, data))
        self.thermostat(call)

        async def run():
            answer = await self.press()
            await asyncio.sleep(0.03)
            return answer
        answer = asyncio.run(run())
        self.assertEqual('climate.set_temperature', answer.data['ran'], answer.data)
        self.assertEqual(
            [('climate', 'set_temperature', {'temperature': 22.5, 'entity_id': 'climate.hall'})], calls)

    def test_a_slow_thermostats_new_target_is_shown_at_once_and_quick_taps_add_up(self):
        calls = []

        async def run():
            async def call(domain, service, data, **_):
                calls.append(data['temperature'])
            self.thermostat(call)
            view = wall.WallValuesView(self.hass)
            self.request.query = {'wait': '0'}
            since = (await view.get(self.request, 'wall')).data['cursor']
            self.request.query = {'wait': '5', 'since': since}
            waiting = asyncio.create_task(view.get(self.request, 'wall'))
            await asyncio.sleep(0.01)
            self.session.calls.clear()
            self.session.values = {'climate.s0.target': 'new'}
            for _ in range(3):
                self.assertEqual(200, (await self.press()).status)
                await asyncio.sleep(0)
            # The poll the panel holds wakes, and its card is drawn with the last target.
            self.assertIn('v0.c0', (await waiting).data['cards'])
            sent = self.session.calls[-1].json['states']['climate.hall']['attributes']['temperature']
            self.assertEqual(23.5, sent)
            await asyncio.sleep(0.03)
        asyncio.run(run())
        self.assertEqual([23.5], calls)

    def test_who_may_not_set_a_thermostat_sees_no_new_target(self):
        async def call(*_, **__):
            self.fail('not to be called')
        self.thermostat(call)
        self.request['hass_user'].permissions.check_entity = lambda _, policy: policy is not wall.POLICY_CONTROL
        self.assertEqual(403, asyncio.run(self.press()).status)
        self.assertEqual({}, wall._wall(self.hass).pending._asked)

    def test_a_poll_dropped_while_it_resolves_leaves_the_change_to_the_next(self):
        """A panel drops the poll it holds when it is tapped, and Home Assistant cancels it."""
        async def run():
            view = wall.WallValuesView(self.hass)
            self.request.query = {'wait': '0'}
            since = (await view.get(self.request, 'wall')).data['cursor']
            begun, answers = asyncio.Event(), asyncio.Event()
            read = self.session._json

            async def slow(content_type=None):
                begun.set()
                await answers.wait()
                return await read()
            self.session._json = slow
            self.session.values = {'light.s0.state': 'Off'}
            wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'light.kitchen'}))
            self.request.query = {'wait': '5', 'since': since}
            dropped = asyncio.create_task(view.get(self.request, 'wall'))
            await begun.wait()
            # Another panel on the same dashboard waits for that resolve.
            other = asyncio.create_task(view.get(self.request, 'wall'))
            await asyncio.sleep(0.01)
            dropped.cancel()
            answers.set()
            return (await asyncio.wait_for(other, 2)).data
        answer = asyncio.run(run())
        self.assertEqual({'light.s0.state': 'Off'}, answer['cards']['v0.c0']['values'])

    def resolved(self):
        look = wall._look({})
        asyncio.run(wall._resolve(self.hass, self.request['hass_user'], self.find(), CARD, look))
        return [call.json for call in self.session.calls]

    def test_what_ha_coo_ee_is_sent(self):
        self.assertEqual([{
            'card': {'type': 'entities', 'entities': [
                {'entity': 'camera.drive', 'tap_action': {'action': 'perform-action'}},
                'person.pat', 'light.kitchen']},
            'states': {
                'camera.drive': {'state': 'idle', 'attributes': {
                    'friendly_name': 'Drive', 'entity_picture': 'withheld'}},
                'person.pat': {'state': 'home', 'attributes': {'friendly_name': 'Pat'}},
                'light.kitchen': {'state': 'on', 'attributes': {
                    'friendly_name': 'Kitchen', 'brightness': 128}},
            },
            'cardStyle': 'classic',
            'dark': False,
            'timeZone': 'Europe/London',
        }], self.resolved())

    def test_no_address_or_secret_in_a_card_or_attribute_is_sent(self):
        hosted = wall.wall_api.hosted_card
        for address in ('https://home.example/api/image_proxy/image.drive?token=t', '/local/map.png',
                        '//home.example/x', 'media-source://camera/x', 'rtsp://user:pw@10.0.0.4/live'):
            with self.subTest(address):
                self.assertEqual({'type': 'picture', 'image': 'withheld'},
                                 hosted({'type': 'picture', 'image': address}))
                self.assertEqual(
                    {'image': 'withheld'},
                    hosted({'image': address, 'api_key': 'k'}))
                sent = wall.wall_api.hosted_states(
                    {'update.x': {'state': 'on', 'attributes': {'list': [{'url': address, 'access_token': 't'}]}}})
                self.assertEqual({'list': [{'url': 'withheld'}]}, sent['update.x']['attributes'])
        self.assertEqual(
            'Door ![now](https://home.example/api/p?withheld) and/or n/a?',
            hosted('Door ![now](https://home.example/api/p?token=t&x=1) and/or n/a?'))
        for text in ('mdi:lamp', '21 km/h', 'Kitchen', '50%', 'What now?'):
            self.assertEqual(text, hosted(text))

    def test_the_sun_is_sent_roughly_and_only_for_a_design_that_reads_it(self):
        self.session.values = {'HA:sun.sun.elevation': 45.0}
        first, second = self.resolved()
        self.assertNotIn('sun.sun', first['states'])
        self.assertEqual({'state': 'above_horizon', 'attributes': {
            'elevation': 12, 'azimuth': 202, 'rising': False,
            'next_setting': '2026-12-29T15:50:00+00:00'}}, second['states']['sun.sun'])

    def texts(self, content):
        text = {'type': 'markdown', 'content': content}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard({'views': [{'cards': [text]}]}), {})}

    def test_home_assistant_renders_a_texts_template(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.texts("Pat is **{{ states('person.pat') }}**, says {{ user }}")
        first = self.poll()
        self.assertEqual('Pat is **home**, says Panel', self.session.calls[-1].json['card']['content'])
        # What the template read changes the card, and nothing else does.
        hub = wall._wall(self.hass)
        hub._state_changed(types.SimpleNamespace(data={'entity_id': 'light.kitchen'}))
        self.poll(since=first['cursor'])
        self.assertEqual(1, len(self.session.calls))
        self.hass.states['person.pat'] = state('person.pat', 'away')
        hub._state_changed(types.SimpleNamespace(data={'entity_id': 'person.pat'}))
        self.poll(since=first['cursor'])
        self.assertEqual('Pat is **away**, says Panel', self.session.calls[-1].json['card']['content'])

    def test_a_text_with_the_time_is_rendered_again_each_minute(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.texts('It is {{ now() }}')
        with mock.patch.object(wall.time, 'monotonic', return_value=1000):
            self.poll()
            self.poll()
            self.assertEqual(1, len(self.session.calls))
        with mock.patch.object(wall.time, 'monotonic', return_value=1061):
            self.poll()
        self.assertEqual(2, len(self.session.calls))

    def test_a_broken_template_says_so(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.texts('{{ broken }}')
        self.poll()
        self.assertEqual("This text's template has an error.", self.session.calls[-1].json['card']['content'])

    def test_a_graph_gets_its_history(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.hass.states['sensor.a'] = state('sensor.a', '23')
        reads = []

        async def recorded(hass, windows, sources=None):
            reads.append(windows)
            return {entity: ['20', '21', '22'] for entity in windows}
        graph = {'type': 'history-graph', 'hours_to_show': 48, 'entities': ['sensor.a', 'sensor.none']}
        config = {'views': [{'cards': [graph]}]}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard(config), {})}

        async def run():
            view = wall.WallValuesView(self.hass)
            self.request.query = {'wait': '0'}
            await view.get(self.request, 'wall')
            wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'sensor.a'}))
            await view.get(self.request, 'wall')
        with mock.patch.object(wall, '_recorded', recorded):
            asyncio.run(run())
            self.assertEqual([{'sensor.a': 48}, {}], reads, 'read once, and not for each change')
            sent = [call.json['history'] for call in self.session.calls]
            self.assertEqual([{'sensor.a': ['20', '21', '23']}] * 2, sent)
            with mock.patch.object(wall, 'HISTORY_FRESH_FOR', -1):
                asyncio.run(wall.WallValuesView(self.hass).get(self.request, 'wall'))
            self.assertEqual({'sensor.a': 48}, reads[-1], 'and again when it is old')

    def test_a_card_that_shows_again_is_packed_in(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        tile = {'type': 'tile', 'entity': 'light.kitchen'}
        shown = {'type': 'conditional', 'card': {'type': 'tile', 'entity': 'person.pat'},
                 'conditions': [{'condition': 'state', 'entity': 'person.pat', 'state': 'away'}]}
        config = {'views': [{'cards': [tile, shown, tile]}]}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard(config), {})}
        size = {'screens': '0', 'density': '1', 'font_scale': '1', 'width': '400', 'height': '480'}

        async def run():
            view = wall.WallValuesView(self.hass)
            self.request.query = {'wait': '0', **size}
            first = (await view.get(self.request, 'wall')).data
            self.request.query = {'wait': '5', 'since': first['cursor'], **size}
            waiting = asyncio.create_task(view.get(self.request, 'wall'))
            await asyncio.sleep(0.01)
            self.hass.states['person.pat'] = state('person.pat', 'away')
            wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'person.pat'}))
            return first, (await waiting).data
        first, then = asyncio.run(run())
        self.assertEqual(['v0.p0-2x1c1b0k0'], first['screens'])
        self.assertEqual([], first['left_out'], 'a hidden card is not one without a design')
        self.assertEqual(['v0.p0-2c1b0k0'], then['screens'])
        self.assertIn('v0.p0-2c1b0k0', then['cards'])

    def test_another_entitys_picture_is_sent_as_the_cards_own(self):
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        card = {'type': 'picture-entity', 'entity': 'light.kitchen', 'camera_image': 'camera.drive'}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard({'views': [{'cards': [card]}]}), {})}
        values = self.poll()['cards']['v0.c0']['values']
        sent = self.session.calls[-1].json
        self.assertEqual({'type': 'picture-entity', 'entity': 'light.kitchen'}, sent['card'])
        self.assertIn('camera.drive', sent['states']['light.kitchen']['attributes']['entity_picture'])
        self.assertIn('light.s0.picture_url', values)
        self.assertNotIn('entity_picture', self.hass.states['light.kitchen'].attributes)

    def test_ha_coo_ee_gets_the_shape_of_a_text_not_its_words(self):
        self.texts("## Who\n1. Pat: {{ states('person.pat') }}\n- 21.5 °C")
        self.session.values = {'card.md.0': 'zq0q', 'card.md.1': 'zq1q: zq2q', 'card.md.2': 'zq3q.zq4q °zq5q'}
        values = self.poll()['cards']['v0.c0']['values']
        self.assertEqual('## zq0q\n1. zq1q: zq2q\n- zq3q.zq4q °zq5q', self.session.calls[-1].json['card']['content'])
        self.assertEqual({'card.md.0': 'Who', 'card.md.1': 'Pat: home', 'card.md.2': '21.5 °C'}, values)


class RichLayoutTest(PanelTest):
    """A panel that asks for the rich layout."""
    DIAL = {'type': 'thermostat', 'entity': 'climate.study', 'name': 'Study'}

    def setUp(self):
        super().setUp()
        self.addon = {'state': 'started', 'hostname': 'abc-card-designs'}
        self.hass.states['climate.study'] = state('climate.study', 'heat', temperature=20, current_temperature=19)
        self.hass.states['sensor.power'] = state('sensor.power', '5', unit_of_measurement='W', state_class='measurement')
        registry = types.SimpleNamespace(async_get=lambda entity: None)
        helpers = types.ModuleType('homeassistant.helpers')
        helpers.entity_registry = types.SimpleNamespace(async_get=lambda hass: registry)
        patch = mock.patch.dict(sys.modules, {
            'homeassistant': types.ModuleType('homeassistant'), 'homeassistant.helpers': helpers})
        patch.start()
        self.addCleanup(patch.stop)
        self.show({'type': 'tile', 'entity': 'climate.study', 'name': 'Study'}, {'type': 'tile', 'entity': 'light.kitchen'})

    def show(self, *cards, **dashboard):
        config = {**dashboard, 'views': [{'cards': list(cards)}]}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard(config), {})}

    def poll(self, **look):
        self.request.query = {'wait': '0', 'screens': '0', 'density': '1', 'font_scale': '1.3333334',
                              'width': '533', 'height': '320', 'layout': 'rich', **look}
        with mock.patch.object(wall, '_recorded', self.recorded):
            return asyncio.run(wall.WallValuesView(self.hass).get(self.request, 'wall')).data

    async def recorded(self, hass, windows, sources=None):
        return {entity: ['4', '5'] for entity in windows}

    def sized(self):
        """The cards with a size in the last request."""
        def find(card):
            if card['type'] == wall.wall_api.SIZED_CARD:
                return [card]
            return [found for child in card.get('cards', []) for found in find(child)]
        return find(self.session.calls[-1].json['card'])

    def test_a_climate_tile_is_sent_as_a_dial_of_its_places_size(self):
        answer = self.poll()
        dial, tile = self.sized()
        self.assertEqual({'type': wall.wall_api.SIZED_CARD, 'width': 262, 'height': 320, 'cards': [self.DIAL]}, dial)
        self.assertEqual('tile', tile['cards'][0]['type'])
        self.assertEqual(1, len(answer['screens']))
        self.assertEqual(1.15, self.session.calls[-1].json['player']['display']['fontScale'])

    def test_the_design_server_is_told_how_many_pixels_a_dp_is(self):
        self.poll()
        self.assertNotIn('scale', self.session.calls[-1].json['player']['display'])
        self.poll(scale='1.5')
        self.assertEqual(1.5, self.session.calls[-1].json['player']['display']['scale'])

    def test_a_dashboard_that_says_compact_stays_so(self):
        self.show({'type': 'tile', 'entity': 'climate.study'}, terrazzo_layout='compact')
        self.poll()
        self.assertEqual([], self.sized())
        self.assertNotIn('terrazzo_layout', json.dumps(self.session.calls[-1].json))

    def test_one_that_says_rich_is_so_on_any_panel(self):
        self.show({'type': 'tile', 'entity': 'climate.study'}, terrazzo_layout='rich')
        self.poll(layout='')
        self.assertEqual(1, len(self.sized()))

    def test_a_measured_sensor_gets_its_graph_and_readings(self):
        self.show({'type': 'tile', 'entity': 'sensor.power'})
        self.poll()
        self.assertEqual('sensor', self.sized()[0]['cards'][0]['type'])
        self.assertEqual({'sensor.power': ['4', '5']}, self.session.calls[-1].json['history'])

    def test_one_with_no_readings_stays_a_tile(self):
        self.show({'type': 'tile', 'entity': 'sensor.power'})
        with mock.patch.object(self, 'recorded', mock.AsyncMock(return_value={})):
            self.poll()
        self.assertEqual('tile', self.sized()[0]['cards'][0]['type'])

    def test_a_sensor_that_is_known_later_is_packed_again(self):
        self.show({'type': 'tile', 'entity': 'sensor.late'})
        self.poll()
        self.assertEqual('tile', self.sized()[0]['cards'][0]['type'])
        self.hass.states['sensor.late'] = state('sensor.late', '40', unit_of_measurement='%')
        wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'sensor.late'}))
        self.poll()
        self.assertEqual('gauge', self.sized()[0]['cards'][0]['type'])

    def test_so_is_one_that_had_only_its_name_at_first(self):
        self.show({'type': 'tile', 'entity': 'sensor.late'})
        self.hass.states['sensor.late'] = state('sensor.late', 'unavailable', friendly_name='Late')
        self.poll()
        self.assertEqual('tile', self.sized()[0]['cards'][0]['type'])
        self.hass.states['sensor.late'] = state('sensor.late', '40', friendly_name='Late', unit_of_measurement='%')
        wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'sensor.late'}))
        self.poll()
        self.assertEqual('gauge', self.sized()[0]['cards'][0]['type'])

    def test_a_finger_is_looked_up_where_the_cards_were_drawn(self):
        for name in 'abcd':
            self.hass.states[f'light.{name}'] = state(f'light.{name}', 'on', friendly_name=name)
        self.show(*({'type': 'tile', 'entity': f'light.{name}'} for name in 'abcd'))
        ask, held = wall._ask_resolve, {'x': 20, 'y': 90, 'width': 533, 'font_scale': 4 / 3}

        async def older(*sent):
            return (404, None) if wall.wall_api.has_sizes(sent[-1]) else await ask(*sent)
        screen = self.poll()['screens'][0]
        self.assertEqual('terrazzo-details.light.a', self.hold(held, screen))
        self.hass.data.clear()
        with mock.patch.object(wall, '_ask_resolve', older):
            self.assertEqual([screen], self.poll()['screens'])
        self.assertEqual('terrazzo-details.light.c', self.hold(held, screen))

    def test_a_server_from_before_sizes_gets_the_cards_as_they_come(self):
        ask = wall._ask_resolve

        async def older(*sent):
            return (404, None) if wall.wall_api.has_sizes(sent[-1]) else await ask(*sent)
        with mock.patch.object(wall, '_ask_resolve', older):
            answer = self.poll()
        self.assertEqual(1, len(answer['screens']))
        self.assertEqual([], answer['left_out'])
        self.assertEqual([self.DIAL, {'type': 'tile', 'entity': 'light.kitchen'}],
                         [stack['cards'][0] for stack in self.session.calls[-1].json['card']['cards']])

    def test_a_card_without_a_design_leaves_the_others_their_screen(self):
        self.show({'type': 'tile', 'entity': 'climate.study'}, {'type': 'custom:odd'}, {'type': 'tile', 'entity': 'light.kitchen'})
        ask = wall._ask_resolve

        async def picky(*sent):
            return (404, None) if 'custom:odd' in json.dumps(sent[-1]) else await ask(*sent)
        with mock.patch.object(wall, '_ask_resolve', picky):
            answer = self.poll()
        self.assertEqual(1, len(answer['left_out']), answer)
        self.assertEqual(['thermostat', 'tile'], sorted(c['cards'][0]['type'] for c in self.sized()))


GARAGE = {'type': 'custom:remote-compose-card', 'design_id': 'user:door', 'card': {
    'type': 'tile', 'entity': 'cover.garage', 'tap_action': {'action': 'more-info'}}}
ENTRY = {'designId': 'user:door', 'sha256': 'd' * 64, 'bytes': 3, 'slots': 1}


class Account:
    """The linked design account: [entries], or the failure reading them gives."""

    def __init__(self, entries, blob=b'doc'):
        self.link, self.entries, self.blob = {'token': 'the-accounts-token'}, entries, blob
        self.asked = []

    async def async_entries(self):
        self.asked.append('list')
        if isinstance(self.entries, Exception):
            raise self.entries
        return self.entries

    async def async_blob(self, sha):
        self.asked.append(sha)
        return self.blob


class OwnDesignsTest(PanelTest):
    """A card set to a design of the linked account, on a panel's shared screen."""

    def setUp(self):
        super().setUp()
        self.answers = []
        self.heights = {'user:door': 400}
        self.config = {'views': [{'cards': [{'type': 'tile', 'entity': 'light.kitchen'}, GARAGE]}]}
        wall.edits.visible_dashboards = lambda hass, user: {'wall': (Dashboard(self.config), {})}
        self.hass.states['cover.garage'] = state('cover.garage', 'closed', supported_features=3)
        self.account = Account([ENTRY, {**ENTRY, 'designId': 'user:other'}])
        self.hass.data[wall.DOMAIN] = {'design_account': self.account}
        self.session = self
        self.calls, self.headers = [], []

    def post(self, url, json=None, headers=None, **_):
        self.calls.append(json)
        self.headers.append(headers)
        status, body = self.answer(json)

        class Answer:
            async def __aenter__(_):
                async def read(content_type=None):
                    return body
                return types.SimpleNamespace(status=status, json=read)

            async def __aexit__(*_):
                return False
        return Answer()

    def answer(self, sent):
        if self.answers:
            return self.answers.pop(0)
        match = {'sha256': SHA, 'exact': True, 'bindings': {}}
        if 'ownDesigns' not in sent:
            return 200, match
        # A height is one that goes with the width, unless the test says it for each.
        heights = {design: tall if isinstance(tall, dict) else {str(533 // n): tall // n for n in (1, 2, 4, 8)}
                   for design, tall in self.heights.items()}
        return 200, {**match, 'ownHeights': heights}

    def poll(self, since='', **look):
        self.request.query = {'wait': '0', 'since': since, 'screens': '0', 'density': '1.5', 'width': '533', 'height': '320', **look}
        return asyncio.run(wall.WallValuesView(self.hass).get(self.request, 'wall')).data

    def leaves(self, card):
        """The cards that stand in [card]'s stacks, a grid's own not among them."""
        if 'stack' not in card['type']:
            return [card]
        return [leaf for child in card['cards'] for leaf in self.leaves(child)]

    def test_the_server_is_told_which_designs_the_cards_are_set_to(self):
        self.poll()
        sent = self.calls[0]
        self.assertEqual([ENTRY], sent['ownDesigns'])
        self.assertEqual([None, 'user:door'], [c.get('design_id') for c in self.leaves(sent['card'])])

    def test_so_it_is_for_a_player_that_gives_no_size(self):
        self.request.query = {'wait': '0'}
        asyncio.run(wall.WallValuesView(self.hass).get(self.request, 'wall'))
        sent = next(call for call in self.calls if 'ownDesigns' in call)
        self.assertEqual([ENTRY], sent['ownDesigns'])
        self.assertNotIn('player', sent)
        self.assertEqual('user:door', sent['designId'])

    def test_and_never_the_accounts_token(self):
        self.poll()
        self.assertNotIn('the-accounts-token', json.dumps([self.calls, self.headers]))

    def test_one_shown_on_a_condition_shares_the_screen_too(self):
        shown = {'condition': 'state', 'entity': 'cover.garage', 'state': 'closed'}
        self.config = {'views': [{'cards': [
            {'type': 'tile', 'entity': 'light.kitchen'},
            {'type': 'conditional', 'conditions': [shown], 'card': GARAGE}]}]}
        self.assertEqual(1, len(self.poll()['screens']))
        self.assertEqual([ENTRY], self.calls[0]['ownDesigns'])
        self.assertIn('user:door', json.dumps(self.calls[0]['card']))

    def test_another_linked_account_draws_every_card_again(self):
        self.account.link = {'token': 'the-accounts-token', 'login': 'pat'}
        cursor = self.poll(self.poll()['cursor'])['cursor']
        self.assertFalse(self.poll(cursor)['reset'])
        self.account.link = {'token': 'another-token', 'login': 'sam'}
        self.assertTrue(self.poll(cursor)['reset'])

    def test_a_server_without_a_design_gets_its_bytes(self):
        self.answers = [(409, {'missing': ['d' * 64]})]
        self.poll()
        self.assertEqual([{**ENTRY, 'data': 'ZG9j'}], self.calls[1]['ownDesigns'])

    def ordinary(self):
        """The one screen's last request, for the ordinary designs of its cards."""
        answer = self.poll()
        self.assertEqual(1, len(answer['screens']), answer)
        self.assertNotIn('ownDesigns', self.calls[-1])
        self.assertNotIn('design_id', json.dumps(self.calls[-1]))

    def test_a_design_whose_bytes_cannot_be_had_leaves_the_ordinary_one(self):
        self.answers, self.account.blob = [(409, {'missing': ['d' * 64]})], None
        self.ordinary()

    def test_so_does_a_server_that_does_not_take_them(self):
        self.answers = [(409, {'missing': ['d' * 64]})] * 2
        self.ordinary()

    def test_so_does_a_server_from_before_own_designs(self):
        self.answers = [(404, None)]
        self.ordinary()

    def test_so_does_an_account_without_the_design(self):
        self.account.entries = []
        self.ordinary()

    def test_so_does_no_link(self):
        self.account.link = None
        self.ordinary()
        self.assertEqual([], self.account.asked)

    def test_so_does_a_list_that_cannot_be_read_which_is_not_asked_for_each_time(self):
        self.account.entries = wall.Unreachable('down')
        self.ordinary()
        self.hass.states['cover.garage'] = state('cover.garage', 'open')
        wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'cover.garage'}))
        self.poll()
        self.assertEqual(['list'], self.account.asked)

    def test_once_its_size_is_known_the_screen_is_packed_with_it(self):
        self.heights = {'user:door': 533}
        first = self.poll()
        self.assertEqual(['v0.p0-1c1b0k0'], first['screens'])
        again = self.poll(first['cursor'])
        self.assertTrue(again['reset'])
        # As tall as wide: in half the width it is 262 dp, which is too low for the tile above it.
        self.assertEqual(['v0.p0-0c1', 'v0.p1-1c1'], again['screens'])
        self.assertEqual({'type': 'grid', 'columns': 2, 'square': False}, {
            k: v for k, v in self.calls[-1]['card'].items() if k != 'cards'})
        self.assertNotIn(wall.wall_api.OWN_SHAPE, json.dumps(self.calls))
        self.assertFalse(self.poll(again['cursor'])['reset'])

    def test_so_is_one_in_a_section(self):
        wide = {**GARAGE, 'grid_options': {'columns': 'full'}}
        self.config = {'views': [{'type': 'sections', 'sections': [
            {'cards': [{'type': 'tile', 'entity': 'light.kitchen'}, wide]}]}]}
        self.heights = {'user:door': 533}
        again = self.poll(self.poll()['cursor'])
        self.assertTrue(again['reset'])
        # In half the width, with the tile in the other half.
        self.assertEqual(['v0.g533c2-i0k0n0i1k1n0'], again['screens'])

    def test_panels_with_other_text_sizes_do_not_repack_each_other(self):
        cursors = {}
        for heights in (150, 190), (150, 190), (150, 190):
            for scale, height in zip(('1', '2'), heights):
                self.heights = {'user:door': height}
                answer = self.poll(cursors.get(scale, ''), font_scale=scale)
                cursors[scale] = answer['cursor']
        self.assertFalse(answer['reset'])

    def test_an_unlinked_accounts_design_leaves_the_card_its_ordinary_size(self):
        self.heights = {'user:door': 533}
        cursor = self.poll(self.poll()['cursor'])['cursor']
        self.account.link = None
        self.hass.states['cover.garage'] = state('cover.garage', 'open')
        wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'cover.garage'}))
        cursor = self.poll(cursor)['cursor']
        again = self.poll(cursor)
        self.assertEqual(['v0.p0-1c1b0k0'], again['screens'])
        self.assertEqual('tile', self.leaves(self.calls[-1]['card'])[1]['type'])
        self.assertFalse(self.poll(again['cursor'])['reset'])

    def test_a_lower_text_does_not_pack_the_screens_again_but_a_new_design_does(self):
        self.heights = {'user:door': 533}
        cursor = self.poll(self.poll()['cursor'])['cursor']
        self.heights = {'user:door': 80}
        for sha, screens in ('d', 2), ('e', 1):
            with self.subTest(sha):
                self.account.entries = [{**ENTRY, 'sha256': sha * 64}]
                self.hass.states['cover.garage'] = state('cover.garage', 'open' if sha == 'd' else 'closed')
                wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'cover.garage'}))
                cursor = self.poll(cursor)['cursor']
                self.assertEqual(screens, len(self.poll()['screens']))

    def test_one_as_tall_however_narrow_takes_that_height_in_a_column(self):
        low = {str(533 // n): 150 for n in (1, 2, 4, 8)}
        shape = wall.wall_api.own_shape(low)
        marked = wall.wall_api.with_own_shapes(GARAGE, {'user:door': shape}, 320)['card']
        self.assertEqual((1, 150), wall.wall_api.own_columns(marked, 262))

    def test_one_too_tall_however_narrow_keeps_the_whole_width(self):
        self.heights = {'user:door': {str(533 // n): 400 for n in (1, 2, 4, 8)}}
        again = self.poll(self.poll()['cursor'])
        self.assertEqual(2, len(again['screens']))
        self.assertNotIn('"grid"', json.dumps(self.calls[-1]))

    def test_an_account_that_turns_the_link_down_has_its_designs_drawn_no_more(self):
        self.poll()
        self.assertIn('ownDesigns', self.calls[-1])
        self.account.entries = wall.Rejected()
        self.hass.states['cover.garage'] = state('cover.garage', 'open')
        wall._wall(self.hass)._state_changed(types.SimpleNamespace(data={'entity_id': 'cover.garage'}))
        self.ordinary()

    def test_a_low_one_stays_where_it_is(self):
        self.heights = {'user:door': 150}
        first = self.poll()
        again = self.poll(first['cursor'])
        self.assertEqual(['v0.p0-1c1b0k0'], again['screens'])
        self.assertEqual('tile', self.leaves(self.calls[-1]['card'])[1]['type'])

    def test_a_finger_held_below_it_is_on_the_next_card(self):
        self.config = {'views': [{'cards': [GARAGE, {'type': 'tile', 'entity': 'light.kitchen'}]}]}
        self.heights = {'user:door': 150}
        self.poll()
        held = {'x': 100, 'y': 100, 'width': 533}
        self.assertEqual('terrazzo-details.light.kitchen', self.hold(held, 'v0.p0-1c1b0k0'))
        self.poll()
        self.assertEqual('terrazzo-details.cover.garage', self.hold(held, 'v0.p0-1c1b0k0'))
        # A panel as wide with larger text has it lower.
        self.heights = {'user:door': 80}
        for _ in range(2):
            self.poll(font_scale='2')
        larger = {**held, 'font_scale': 2}
        self.assertEqual('terrazzo-details.light.kitchen', self.hold(larger, 'v0.p0-1c1b0k0'))
        self.assertEqual('terrazzo-details.cover.garage', self.hold(held, 'v0.p0-1c1b0k0'))



if __name__ == '__main__':
    unittest.main()
