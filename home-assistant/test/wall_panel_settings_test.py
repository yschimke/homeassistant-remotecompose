"""A panel's settings as a dashboard on its own screen (wall_panel_settings.py), driven with plain data."""
import importlib
from pathlib import Path
import sys
import types
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'
# Its `__init__` needs Home Assistant, so the package is one without it.
package = types.ModuleType('terrazzo_panel_settings')
package.__path__ = [str(ROOT)]
sys.modules['terrazzo_panel_settings'] = package
settings = importlib.import_module('terrazzo_panel_settings.wall_panel_settings')
wall_api = importlib.import_module('terrazzo_panel_settings.wall_api')

ENTITIES = {key: f'{domain}.hall_{key}' for key, domain in settings.ENTITIES.items()}


def panel(chosen=None, **place):
    return types.SimpleNamespace(settings=chosen or {}, place={'layout': 'compact', 'style': 'braun', **place})


def taps(config, service):
    """What each card that runs [service] gives it, by the card's name."""
    found = []

    def look(node):
        if isinstance(node, dict):
            action = node.get('tap_action')
            if action and action['perform_action'] == service:
                found.append((node['name'], action['target']['entity_id'], action['data']))
            for child in node.values():
                look(child)
        elif isinstance(node, list):
            for child in node:
                look(child)

    look(config['views'])
    return found


class PanelSettingsTest(unittest.TestCase):
    def sizes(self, scale, chosen=None):
        made = settings.config(panel(chosen, scale=scale), {'scale': 'number.size'})
        return [data['value'] for _, _, data in taps(made, 'number.set_value')]

    def test_its_address_names_the_panel(self):
        self.assertEqual('a.b', settings.panel_of(settings.path('a.b')))
        for other in ('terrazzo-panel.a', settings.PREFIX, None, 'lovelace'):
            self.assertIsNone(settings.panel_of(other))

    def test_a_size_goes_to_the_next_ten(self):
        self.assertEqual([140, 160], self.sizes(1.5))
        self.assertEqual([130, 140], self.sizes(1.33333))
        self.assertEqual([90, 110], self.sizes(None))

    def test_a_size_just_chosen_counts_before_the_panel_has_it(self):
        self.assertEqual([150, 170], self.sizes(1.5, {'scale': 1.6}))

    def test_a_size_stays_where_the_buttons_can_be_hit(self):
        self.assertEqual([80, 90], self.sizes(0.8))
        self.assertEqual([240, 250], self.sizes(2.5))
        self.assertEqual([290, 300], self.sizes(3.0), 'set further in Home Assistant: only back')
        self.assertEqual([50, 60], self.sizes(0.5))

    def test_every_style_can_be_chosen_and_one_is_marked(self):
        made = settings.config(panel(), ENTITIES)
        styles = [(name, data['option']) for name, _, data in taps(made, 'select.select_option')]
        self.assertEqual({theme[1] for theme in wall_api.THEMES}, {name for name, _ in styles})
        self.assertEqual(len(wall_api.THEMES), len(styles))
        self.assertTrue(all(name == option for name, option in styles))
        marked = [card['name'] for card in made['views'][1]['sections'][0]['cards'] if 'check' in card['icon']]
        self.assertEqual(['Braun'], marked)

    def test_only_what_there_is_has_a_card(self):
        made = settings.config(panel(), {'dark': 'switch.hall_dark'})
        self.assertEqual(['switch.hall_dark'], [c['entity'] for c in made['views'][0]['sections'][0]['cards']])
        self.assertEqual(1, len(made['views']))
        old = panel()
        del old.place['layout']
        self.assertEqual([], taps(settings.config(old, ENTITIES), 'select.select_next'))


if __name__ == '__main__':
    unittest.main()
