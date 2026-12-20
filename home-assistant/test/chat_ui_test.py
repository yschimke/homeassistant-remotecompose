"""Cards with working controls in the chat (chat_ui.py): which card an entity gets, the A2UI surface
show_controls answers with, and what it refuses."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_chat_ui',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/chat_ui.py')
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)

STATES = {
    'climate.hall': {'entity_id': 'climate.hall', 'state': 'heat', 'attributes': {'friendly_name': 'Hall'}},
    'light.kitchen': {'entity_id': 'light.kitchen', 'state': 'on', 'attributes': {'friendly_name': 'Kitchen'}},
    'sensor.temp': {
        'entity_id': 'sensor.temp', 'state': '21.5',
        'attributes': {'friendly_name': 'Temperature', 'unit_of_measurement': '°C'},
    },
}


def show(arguments, search=lambda query: []):
    return ui.show(arguments, STATES.get, search, 'controls-1')


class CardForTest(unittest.TestCase):
    def test_each_domain_gets_the_apps_first_suggestion(self):
        self.assertEqual(ui.card_for('climate.hall'), {'type': 'thermostat', 'entity': 'climate.hall'})
        self.assertEqual(ui.card_for('media_player.tv'), {'type': 'media-control', 'entity': 'media_player.tv'})
        self.assertEqual(ui.card_for('scene.movie'), {'type': 'button', 'entity': 'scene.movie'})
        self.assertEqual(ui.card_for('light.kitchen'), {'type': 'tile', 'entity': 'light.kitchen'})

    def test_weather_shows_conditions_until_the_chat_fetches_forecasts(self):
        self.assertEqual(
            ui.card_for('weather.home'),
            {'type': 'weather-forecast', 'entity': 'weather.home', 'show_forecast': False})

    def test_lists_whose_contents_are_not_in_the_state_are_tiles(self):
        # The chat doesn't fetch a to-do list's items or a calendar's events yet: a tile shows
        # the state, not an empty list.
        self.assertEqual(ui.card_for('todo.shopping'), {'type': 'tile', 'entity': 'todo.shopping'})
        self.assertEqual(ui.card_for('calendar.home'), {'type': 'tile', 'entity': 'calendar.home'})


class RequestedIdsTest(unittest.TestCase):
    def test_a_list_or_a_string_each_once(self):
        self.assertEqual(ui.requested_ids({'entity_ids': ['light.a', 'light.a', 'nope', 3]}), ['light.a'])
        self.assertEqual(ui.requested_ids({'entity_ids': 'light.a, switch.b light.a'}), ['light.a', 'switch.b'])
        self.assertEqual(ui.requested_ids({}), [])

    def test_at_most_max_ids(self):
        many = [f'light.l{i}' for i in range(50)]
        self.assertEqual(len(ui.requested_ids({'entity_ids': many})), ui.MAX_IDS)


class ShowTest(unittest.TestCase):
    def test_answers_cards_by_reference_and_never_states(self):
        result = show({'entity_ids': ['climate.hall', 'sensor.temp'], 'title': 'Heating'})
        self.assertEqual(
            result['shown'],
            [{'entity_id': 'climate.hall', 'name': 'Hall', 'state': 'heat'},
             {'entity_id': 'sensor.temp', 'name': 'Temperature', 'state': '21.5 °C'}])
        surface = result['a2ui']
        self.assertEqual(surface['surfaceId'], 'controls-1')
        create, update = surface['messages']
        self.assertEqual(create['createSurface'], {'surfaceId': 'controls-1', 'catalogId': ui.CATALOG_ID})
        components = {c['id']: c for c in update['updateComponents']['components']}
        self.assertEqual(components['root']['children'], ['title', 'card0', 'card1'])
        self.assertEqual(components['title']['text'], 'Heating')
        self.assertEqual(
            components['card0'],
            {'id': 'card0', 'component': 'HaCard', 'card': {'type': 'thermostat', 'entity': 'climate.hall'},
             'slots': ['climate.hall']})
        self.assertNotIn('heat', str(update))

    def test_a_query_matches_names(self):
        result = show({'query': 'kitchen'}, search=lambda q: [STATES['light.kitchen']] if q == 'kitchen' else [])
        self.assertEqual([s['entity_id'] for s in result['shown']], ['light.kitchen'])

    def test_unknown_or_unreadable_entities_are_named(self):
        result = show({'entity_ids': ['light.kitchen', 'lock.front']})
        self.assertEqual(result['missing'], ['lock.front'])
        self.assertEqual(len(result['shown']), 1)
        self.assertIn('error', show({'entity_ids': ['lock.front']}))

    def test_needs_ids_or_a_query(self):
        self.assertIn('error', show({}))

    def test_at_most_max_cards(self):
        many = {f'light.l{i}': {'entity_id': f'light.l{i}', 'state': 'off'} for i in range(10)}
        result = ui.show({'entity_ids': list(many)}, many.get, lambda q: [], 's')
        self.assertEqual(len(result['shown']), ui.MAX_CARDS)
        components = result['a2ui']['messages'][1]['updateComponents']['components']
        self.assertEqual(len(components), ui.MAX_CARDS + 1)


if __name__ == '__main__':
    unittest.main()


class CatalogsOfTest(unittest.TestCase):
    def test_reads_what_a2ui_clients_declare(self):
        self.assertEqual(
            ui.catalogs_of({'v0.9': {'supportedCatalogIds': [ui.CATALOG_ID, 'basic', 3]}}),
            {ui.CATALOG_ID, 'basic'})
        self.assertEqual(ui.catalogs_of({'1.0': {'supportedCatalogIds': ['basic']}}), {'basic'})
        self.assertEqual(ui.catalogs_of({'supportedCatalogIds': ['basic']}), {'basic'})

    def test_a_client_that_says_nothing_draws_nothing(self):
        for nothing in (None, {}, {'v0.9': {}}, 'x', {'v0.9': {'supportedCatalogIds': 'basic'}}):
            self.assertEqual(ui.catalogs_of(nothing), frozenset(), nothing)

