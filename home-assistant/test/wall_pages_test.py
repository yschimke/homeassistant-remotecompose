"""What one wall panel shows (wall_pages.py), driven with plain data."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_wall_pages',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/wall_pages.py')
pages = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pages)

LAMP = {'type': 'tile', 'entity': 'light.lamp'}
OVEN = {'type': 'tile', 'entity': 'sensor.oven', 'name': 'Oven'}
DOORS = {'type': 'entities', 'title': 'Doors', 'entities': ['lock.front', {'entity': 'lock.back'}]}
KITCHEN = {'type': 'heading', 'heading': 'Kitchen'}
HALL = {'type': 'heading', 'heading': 'Hall'}
HOME = {
    'title': 'Home',
    'views': [
        {'path': 'rooms', 'title': 'Rooms', 'sections': [
            {'cards': [KITCHEN, LAMP, OVEN]},
            {'title': 'Doors', 'cards': [DOORS]},
        ]},
        {'title': 'Plain', 'cards': [LAMP, OVEN]},
        {'path': 'detail', 'subview': True, 'cards': [OVEN]},
    ],
}
ENERGY = {'title': 'Energy', 'views': [{'path': 'rooms', 'cards': [OVEN]}]}
CONFIGS = {'lovelace': HOME, 'energy': ENERGY}


def hide(card, view='rooms', dashboard='lovelace'):
    return {'dashboard': dashboard, 'view': view, 'card': pages.card_key(card),
            'type': card['type'], 'entities': pages.entities_of(card)}


def compose(chosen=(), hidden=(), configs=None):
    chosen = [{'dashboard': d, 'view': v} for d, v in chosen]
    return pages.compose(configs or CONFIGS, chosen, list(hidden), 'lovelace')


class ComposeTest(unittest.TestCase):
    def test_views_of_several_dashboards_come_in_the_chosen_order(self):
        made = compose([('energy', 'rooms'), ('lovelace', '1'), ('lovelace', 'rooms')])
        self.assertEqual(['energy.rooms', 'lovelace.1', 'lovelace.rooms'], [v['path'] for v in made['views']])
        self.assertEqual('Energy', made['views'][0]['title'])

    def test_without_pages_it_is_the_whole_dashboard(self):
        made = compose()
        self.assertEqual(['lovelace.rooms', 'lovelace.1', 'lovelace.detail'], [v['path'] for v in made['views']])
        self.assertTrue(made['views'][2]['subview'])
        self.assertEqual('Home', made['title'])

    def test_a_subview_that_was_chosen_is_a_page(self):
        self.assertNotIn('subview', compose([('lovelace', 'detail')])['views'][0])

    def test_a_page_that_is_gone_is_left_out(self):
        made = compose([('gone', 'x'), ('lovelace', 'gone'), ('energy', 'rooms')])
        self.assertEqual(['energy.rooms'], [v['path'] for v in made['views']])

    def test_a_card_is_hidden_in_its_view_only_and_the_dashboard_stays(self):
        before = repr(HOME)
        made = compose([('lovelace', 'rooms'), ('lovelace', '1')], [hide(OVEN)])
        self.assertEqual([KITCHEN, LAMP], made['views'][0]['sections'][0]['cards'])
        self.assertEqual([LAMP, OVEN], made['views'][1]['cards'])
        self.assertEqual(before, repr(HOME))

    def test_a_section_or_heading_with_nothing_left_goes_too(self):
        made = compose([('lovelace', 'rooms')], [hide(DOORS)])
        self.assertEqual(1, len(made['views'][0]['sections']))
        both = {'views': [{'path': 'rooms', 'cards': [KITCHEN, LAMP, HALL, OVEN]}]}
        made = compose([('lovelace', 'rooms')], [hide(LAMP)], {'lovelace': both})
        self.assertEqual([HALL, OVEN], made['views'][0]['cards'])

    def test_views_with_every_card_hidden_are_not_views_that_are_gone(self):
        alone = {'views': [{'path': 'rooms', 'cards': [OVEN]}, {'path': 'hall', 'cards': [LAMP]}]}
        hidden = [hide(OVEN)]
        made = compose([('lovelace', 'rooms')], hidden, {'lovelace': alone})
        self.assertEqual([('lovelace.rooms', [])], [(v['path'], v['cards']) for v in made['views']])
        made = compose([], hidden, {'lovelace': alone})
        self.assertEqual(['lovelace.hall'], [v['path'] for v in made['views']])
        self.assertEqual([], compose([('lovelace', 'gone')], hidden, {'lovelace': alone})['views'])

    def test_a_view_keeps_the_card_layout_of_its_dashboard(self):
        views = [{'path': 'rooms', 'cards': [OVEN]}, {'path': 'hall', 'cards': [LAMP], 'terrazzo_layout': 'compact'}]
        config = {'terrazzo_layout': 'rich', 'views': views}
        made = compose([('lovelace', 'rooms'), ('lovelace', 'hall')], (), {'lovelace': config})
        self.assertEqual(['rich', 'compact'], [view['terrazzo_layout'] for view in made['views']])

    def test_a_heading_that_stood_alone_stays(self):
        alone = {'views': [{'path': 'rooms', 'cards': [KITCHEN, HALL, LAMP, OVEN]}]}
        made = compose([('lovelace', 'rooms')], [hide(OVEN)], {'lovelace': alone})
        self.assertEqual([KITCHEN, HALL, LAMP], made['views'][0]['cards'])

    def test_an_edited_card_stays_hidden_while_it_can_be_told_apart(self):
        edited = {**OVEN, 'name': 'Big oven'}
        one = {'views': [{'path': 'rooms', 'cards': [LAMP, edited]}]}
        self.assertEqual([LAMP], compose([('lovelace', 'rooms')], [hide(OVEN)], {'lovelace': one})['views'][0]['cards'])
        two = {'views': [{'path': 'rooms', 'cards': [edited, {**OVEN, 'name': 'Small'}]}]}
        self.assertEqual(2, len(compose([('lovelace', 'rooms')], [hide(OVEN)], {'lovelace': two})['views'][0]['cards']))

    def test_a_header_card_can_be_hidden(self):
        text = {'type': 'markdown', 'content': 'Hi'}
        config = {'views': [{'path': 'rooms', 'header': {'card': text}, 'sections': [{'cards': [LAMP]}]}]}
        made = compose([('lovelace', 'rooms')], [hide(text)], {'lovelace': config})
        self.assertNotIn('card', made['views'][0]['header'])


class NavigateTest(unittest.TestCase):
    SHOWN = compose([('energy', 'rooms'), ('lovelace', '1'), ('lovelace', 'rooms')])['views']

    def test_a_cards_link_goes_to_the_panels_own_view(self):
        self.assertEqual('lovelace.rooms', pages.moved('/lovelace/rooms', self.SHOWN))
        self.assertEqual('lovelace.1', pages.moved('/lovelace', self.SHOWN))
        self.assertEqual('lovelace.rooms', pages.moved('/lovelace/0', self.SHOWN), 'by its number')

    def test_a_link_to_what_the_panel_lacks_is_left_as_it_is(self):
        for path in ('/lovelace/other', '/other', 'rooms', '/', None):
            self.assertIsNone(pages.moved(path, self.SHOWN), path)


class SettingsTest(unittest.TestCase):
    def test_settings_keep_only_what_they_need_and_each_once(self):
        page = {'dashboard': 'lovelace', 'view': 'rooms'}
        self.assertEqual([page], pages.clean_pages([{**page, 'x': 1}, page]))
        self.assertEqual([hide(OVEN)], pages.clean_hidden([{**hide(OVEN), 'x': 1}, hide(OVEN)]))

    def test_anything_else_is_refused(self):
        for bad in (None, {}, ['x'], [{}], [{'dashboard': 'a', 'view': 3}], [{'dashboard': '', 'view': 'a'}]):
            with self.assertRaises(ValueError, msg=repr(bad)):
                pages.clean_pages(bad)
        for bad in (None, [{}], [{**hide(OVEN), 'entities': 'light.x'}], [{**hide(OVEN), 'card': None}]):
            with self.assertRaises(ValueError, msg=repr(bad)):
                pages.clean_hidden(bad)

    def test_a_panels_dashboard_names_it(self):
        self.assertEqual('a1b2', pages.panel_of(pages.panel_path('a1b2')))
        for other in ('lovelace', None, pages.PANEL_PREFIX):
            self.assertIsNone(pages.panel_of(other))


class CatalogueTest(unittest.TestCase):
    def test_it_lists_views_and_cards_and_what_is_hidden(self):
        listed = pages.catalogue('lovelace', 'Home', HOME, [hide(OVEN)])
        self.assertEqual(['rooms', '1', 'detail'], [v['view'] for v in listed['views']])
        cards = listed['views'][0]['cards']
        self.assertEqual([None, None, True, None], [c['hidden'] or None for c in cards])
        self.assertEqual(['Kitchen', None, 'Oven', 'Doors'], [c['title'] for c in cards])
        self.assertEqual(['lock.front', 'lock.back'], cards[3]['entities'])


if __name__ == '__main__':
    unittest.main()
