"""What the agent that writes card adapters sees and does (card_writer.py imports nothing from HA)."""
import importlib.util
import json
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_card_writer',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/card_writer.py')
writer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(writer)

SOURCE = writer.Source({
    'plan.js': 'customElements.define("plan-card",P);callWS({type:"plan/config/get"});'
               'for(const r of c.rooms)r.name,r.poly,r.binding,r.open,"light"',
    'other.js': 'x' * 9000 + 'rooms',
})
KNOWN = writer.Known(SOURCE.words, ['sensor.den'], ['d1'], ['attic'])


class SourceTest(unittest.TestCase):
    def test_it_finds_text_in_every_file(self):
        found = SOURCE.search('rooms')
        self.assertEqual(found['total'], 2)
        self.assertEqual([f['file'] for f in found['found']], ['plan.js', 'other.js'])
        self.assertIn('for(const r of c.rooms)', found['found'][0]['text'])

    def test_a_search_with_many_places_is_paged(self):
        found = SOURCE.search('xx')
        self.assertEqual((found['total'], len(found['found']), found['next_start']), (4500, 12, 12))
        self.assertNotIn('next_start', SOURCE.search('xx', start=4490))

    def test_a_file_is_read_in_parts(self):
        first = SOURCE.read('other.js')
        self.assertEqual((len(first['text']), first['next_at']), (8000, 8000))
        self.assertEqual(SOURCE.read('other.js', 8000)['text'], 'x' * 1000 + 'rooms')
        self.assertIn('error', SOURCE.read('../secrets.yaml'))

    def test_a_command_counts_only_as_a_whole_quoted_word(self):
        self.assertTrue(SOURCE.names('plan/config/get'))
        self.assertFalse(SOURCE.names('plan/config'))

    def test_the_file_that_defines_a_card(self):
        self.assertTrue(writer.defines(SOURCE.files['plan.js'], 'custom:plan-card'))
        self.assertFalse(writer.defines('"plan-card-editor"', 'custom:plan-card'))


class ShapeTest(unittest.TestCase):
    def test_no_value_and_no_name_of_the_homes_is_told(self):
        home = {
            'rooms': [
                {'name': 'Nursery', 'poly': [[0, 1.5]], 'binding': 'device:d1', 'open': True},
                {'name': 'Den', 'binding': 'entity:light.nursery'},
            ],
            'Nursery': 3,
            'light.nursery': {'name': None},
            'd1': {'name': '#ff0000'},
        }
        self.assertEqual(writer.shape(home, KNOWN), {
            'rooms': {'list of': {
                'name': 'text',
                'poly?': {'list of': {'list of': 'number'}},
                'binding': 'text: device: and then a device id or text: entity: and then an entity id',
                'open?': 'true or false',
            }},
            '<key>': 'number',
            '<an entity id>': {'name': 'nothing'},
            '<a device id>': {'name': 'text: a colour'},
        })
        text = writer.shape_text(home, KNOWN).lower()
        for private in ('nursery', 'den', 'd1', '1.5', 'ff0000'):
            self.assertNotIn(private, text)

    def test_a_place_with_several_kinds_lists_them(self):
        self.assertEqual(
            writer.shape([1, 'x', {'name': 'y'}, []], KNOWN),
            {'list of': {'either': ['number or text', 'empty list', {'name': 'text'}]}})

    def test_data_nested_without_end_ends(self):
        deep = 'x'
        for _ in range(500):
            deep = [deep]
        self.assertIn('more', writer.shape_text(deep, KNOWN))


class EditTest(unittest.TestCase):
    def test_an_adapters_text_keeps_the_order_of_its_lets(self):
        new = writer.edited({'v': 1}, [
            {'path': 'let.rooms', 'value': {'get': 'plan.rooms'}},
            {'path': 'let.first', 'value': {'get': 'rooms.0'}},
        ])
        self.assertEqual(list(json.loads(writer.adapter_text(new))['let']), ['rooms', 'first'])

    def test_edits_build_an_adapter_and_leave_the_old_one(self):
        old = {'v': 1}
        new = writer.edited(old, [
            {'path': 'draw.-', 'value': {'label': {'at': [0, 0]}}},
            {'path': 'draw.0.label.text', 'value': '"Hi"'},
            {'path': 'integration', 'value': 'mine'},
            {'path': 'let.rooms', 'value': '{"get": "card.rooms"}'},
        ])
        self.assertEqual(old, {'v': 1})
        self.assertEqual(new, {
            'v': 1, 'integration': 'mine', 'draw': [{'label': {'at': [0, 0], 'text': 'Hi'}}],
            'let': {'rooms': {'get': 'card.rooms'}}})
        self.assertEqual(writer.edited(new, [{'path': 'draw.0'}])['draw'], [])

    def test_an_edit_that_fits_nowhere_says_where(self):
        for edits in ([], 'draw', [{}], [{'path': 'draw.3', 'value': 1}],
                      [{'path': 'v.x', 'value': 1}], [{'path': 'title', 'value': '{'}],
                      [{'path': 'title', 'value': '[' * 100_000}],
                      [{'path': 'title', 'value': json.dumps('x' * 200_000)}]):
            with self.subTest(edits=str(edits)[:40]), self.assertRaises(writer.BadEdit):
                writer.edited({'v': 1, 'draw': []}, edits)

    def test_its_reads_are_commands(self):
        self.assertEqual(
            writer.reads({'reads': {'a': {'command': 'plan/get', 'params': {'n': 1, 'type': 'x'}}, 'b': 3}}),
            {'a': {'n': 1, 'type': 'plan/get'}, 'b': {'type': None}})


class ToldTest(unittest.TestCase):
    def test_a_check_is_told_in_counts(self):
        check = {'layers': [
            {'path': 'draw[0].marker', 'items': 4, 'drawn': 3, 'outside': 1, 'live': 2},
            {'path': 'draw[1].label', 'items': None, 'drawn': 0, 'outside': 0, 'live': 0}]}
        self.assertEqual(writer.told(check)['layers'], [
            'draw[0].marker: 4 items, 3 drawn, 2 follow an entity, 1 OUTSIDE the bounds',
            'draw[1].label: its each found no list'])
        doubted = {'layers': [{'path': 'draw[0].line', 'items': 2, 'drawn': 2, 'outside': 0, 'live': 0,
                               'doubts': {'Thick': 2, 'Later': 1}}], 'never_found': ['m.ent']}
        self.assertEqual(writer.told(doubted)['paths_that_found_nothing'], ['m.ent'])
        self.assertIn('2 are THICKER than a fifth', writer.told(doubted)['layers'][0])
        self.assertEqual(writer.unread(
            {'type': 'custom:x', 'title': 'Air', 'hallway': 1, 'entities': [{'severity': [{'from': 1}], 'max': 5}]},
            '{"title":{"get":"card.title"},"max":{"get":"e.max"},"each":{"get":"card.entities"}}',
            {'title', 'entities', 'severity', 'from', 'max'}), ['severity', 'from'])
        self.assertEqual(writer.told({}, ['severity'])['config_not_used'], ['severity'])
        self.assertTrue(writer.draws(check))
        self.assertFalse(writer.draws({'layers': check['layers'][1:]}))
        self.assertEqual(writer.told({'problem': 'v is missing'}), {'ok': False, 'problem': 'v is missing'})


class PaceTest(unittest.TestCase):
    def test_an_agent_that_only_reads_is_told_to_draw_then_made_to(self):
        self.assertEqual(writer.pace(5, {}), {})
        self.assertIn("note", writer.pace(writer.DRAW_SOON, {}))
        self.assertTrue(writer.may_read(writer.DRAW_NOW, {}))
        self.assertFalse(writer.may_read(writer.DRAW_NOW + 1, {"draw": []}))

    def test_one_that_has_drawn_may_read_on_and_hears_when_little_is_left(self):
        drawn = {"draw": [{}]}
        self.assertTrue(writer.may_read(50, drawn))
        self.assertEqual(writer.pace(30, drawn), {})
        self.assertEqual(writer.pace(55, drawn), {"calls_left": 5})
        self.assertEqual(writer.pace(70, drawn), {"calls_left": 0})


class ProviderTest(unittest.TestCase):
    def test_a_provider_that_reaches_the_web_is_known_by_its_settings(self):
        for options in ({'web_search': True}, {'enable_google_search_tool': True}, {'web_fetch': True},
                        {'code_execution': True}, {'code_interpreter': True}, {'web_search': 'native'}):
            with self.subTest(options=options):
                self.assertEqual(writer.reaches_out(options), list(options))
        self.assertEqual(writer.reaches_out({
            'web_search': False, 'tool_search': True, 'search_context_size': 'medium',
            'web_search_max_uses': 5, 'chat_model': 'x', 'recommended': True}), [])
        self.assertEqual(writer.reaches_out(None), [])


if __name__ == '__main__':
    unittest.main()
