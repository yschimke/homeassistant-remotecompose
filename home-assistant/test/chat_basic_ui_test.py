"""A2UI's basic catalog in the chat (chat_basic_ui.py): the surface show_ui answers with, and what it
drops or refuses."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_chat_basic_ui',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/chat_basic_ui.py')
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)

ROOM_PICKER = [
    {'id': 'root', 'component': 'Column', 'children': ['q', 'rooms', 'go']},
    {'id': 'q', 'component': 'Text', 'text': 'Which room?', 'variant': 'h5'},
    {
        'id': 'rooms', 'component': 'ChoicePicker', 'value': {'path': '/room'},
        'options': [{'label': 'Kitchen', 'value': 'kitchen'}, {'label': 'Hall', 'value': 'hall'}],
    },
    {'id': 'go_label', 'component': 'Text', 'text': 'Show it'},
    {
        'id': 'go', 'component': 'Button', 'child': 'go_label',
        'action': {'event': {'name': 'pick', 'context': {'room': {'path': '/room'}}}},
    },
]


class ShowTest(unittest.TestCase):
    def test_a_surface_on_the_basic_catalog(self):
        result = ui.show({'components': ROOM_PICKER, 'data': {'room': ['kitchen']}}, 'ui-1')
        create, update, data = result['a2ui']['messages']
        self.assertEqual(create['createSurface'], {'surfaceId': 'ui-1', 'catalogId': ui.BASIC_CATALOG_ID})
        self.assertEqual([c['id'] for c in update['updateComponents']['components']],
                         ['root', 'q', 'rooms', 'go_label', 'go'])
        self.assertEqual(data['updateDataModel'], {'surfaceId': 'ui-1', 'path': '/', 'value': {'room': ['kitchen']}})
        self.assertEqual(result['shown'], 5)
        self.assertNotIn('dropped', result)

    def test_components_outside_the_basic_catalog_are_dropped_and_named(self):
        # An HaCard is show_controls': its taps go through the app's controls lock, not show_ui.
        result = ui.show({'components': [
            {'id': 'root', 'component': 'Column', 'children': ['card']},
            {'id': 'card', 'component': 'HaCard', 'card': {'type': 'tile', 'entity': 'lock.front'}},
            {'id': 'root', 'component': 'Text', 'text': 'again'},
        ]}, 'ui-2')
        components = result['a2ui']['messages'][1]['updateComponents']['components']
        self.assertEqual([c['id'] for c in components], ['root'])
        self.assertEqual(result['dropped'], ['card:HaCard', 'root:Text'])
        self.assertEqual(len(result['a2ui']['messages']), 2, 'no data, no updateDataModel')

    def test_refusals_say_what_to_fix(self):
        self.assertIn('error', ui.show({}))
        self.assertIn('error', ui.show({'components': [{'id': 'a', 'component': 'Text'}]}))
        too_many = [{'id': f'c{i}', 'component': 'Text'} for i in range(ui.MAX_COMPONENTS + 1)]
        self.assertIn('error', ui.show({'components': too_many}))
        big = {'x': 'y' * ui.MAX_DATA_CHARS}
        self.assertIn('error', ui.show({'components': ROOM_PICKER, 'data': big}))

    def test_a_surface_gets_its_own_id(self):
        first = ui.show({'components': ROOM_PICKER})['a2ui']['surfaceId']
        second = ui.show({'components': ROOM_PICKER})['a2ui']['surfaceId']
        self.assertTrue(first.startswith('ui-'))
        self.assertNotEqual(first, second)


if __name__ == '__main__':
    unittest.main()
