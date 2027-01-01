"""The wall panels' records, driven with plain data (wall_panel_rules.py imports nothing from HA)."""
import importlib
from pathlib import Path
import sys
import types
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'
# Its `__init__` needs Home Assistant, so the package is one without it.
package = types.ModuleType('terrazzo_panel_rules')
package.__path__ = [str(ROOT)]
sys.modules['terrazzo_panel_rules'] = package
rules = importlib.import_module('terrazzo_panel_rules.wall_panel_rules')

KITCHEN = 'esp32s3-0011'
REPORT = {'name': 'Kitchen', 'model': 'ESP32', 'version': 'abc', 'width': 800, 'height': 480,
          'style': 'ikea', 'keeps_bar': False, 'dashboard': 'home', 'view': 0, 'scale': 1.5}


class WallPanelRulesTest(unittest.TestCase):
    def setUp(self):
        self.panels = rules.Panels(None, 1000)
        self.panel, self.is_new, _ = self.panels.report(KITCHEN, 'yuri', REPORT, 0)

    def refused(self, status, run):
        with self.assertRaises(rules.Refused) as caught:
            run()
        self.assertEqual(status, caught.exception.status)

    def test_a_report_registers_a_panel_once(self):
        self.assertTrue(self.is_new)
        self.assertEqual('Kitchen', self.panel.name)
        self.assertEqual('home', self.panel.place['dashboard'])
        _, is_new, is_changed = self.panels.report(KITCHEN, 'yuri', {**REPORT, 'view': 1}, 1)
        self.assertEqual((False, False), (is_new, is_changed), 'a page turned is not saved')

    def test_a_report_keeps_only_what_it_should(self):
        panel, *_ = self.panels.report(KITCHEN, 'yuri', {'width': '800', 'view': True, 'scale': 2, 'evil': 1}, 1)
        self.assertEqual(({}, {'scale': 2.0}), (panel.about, panel.place))
        self.refused(400, lambda: self.panels.report('../x', 'yuri', {}, 1))
        self.refused(400, lambda: self.panels.report(KITCHEN, 'yuri', [], 1))

    def test_another_users_panel_is_taken_over_only_once_it_is_gone(self):
        self.refused(403, lambda: self.panels.report(KITCHEN, 'guest', REPORT, 30))
        self.assertIsNone(self.panels.of(KITCHEN, 'guest'))
        self.panels.report(KITCHEN, 'guest', REPORT, 100)
        self.assertIsNotNone(self.panels.of(KITCHEN, 'guest'))

    def test_panels_have_a_limit(self):
        for n in range(1, rules.MAX_PANELS):
            self.panels.report(f'panel-{n}', 'yuri', {}, 1)
        self.refused(409, lambda: self.panels.report('one-more', 'yuri', {}, 1))
        self.panels.report(KITCHEN, 'yuri', {}, 1)

    def test_a_panel_with_chosen_views_starts_on_its_own_dashboard(self):
        page = {'dashboard': 'home', 'view': 'rooms'}
        self.assertTrue(self.panels.set(self.panel, {'pages': [page]}))
        told = self.panels.answer(self.panel, '', 1)['settings']
        self.assertEqual(f'terrazzo-panel.{KITCHEN}', told['start'])
        self.assertNotIn('pages', told)
        self.assertEqual('home', self.panel.settings['start'], 'the dashboard it had')
        self.assertTrue(self.panels.set(self.panel, {'pages': []}), 'none is as if never chosen')
        self.assertEqual('home', self.panels.answer(self.panel, '', 1)['settings']['start'])
        self.assertNotIn('pages', self.panel.settings)

    def test_sizes_have_limits(self):
        self.assertTrue(self.panels.set(self.panel, {'scale': 2, 'font_scale': 1.25}))
        self.assertEqual({'scale': 2.0, 'font_scale': 1.25}, self.panel.settings)
        for bad in (0, 9, True, '2', float('nan')):
            self.refused(400, lambda bad=bad: self.panels.set(self.panel, {'scale': bad}))
        self.refused(400, lambda: self.panels.set(self.panel, {'hidden': [{'dashboard': 'home'}]}))

    def test_cards_are_compact_or_rich(self):
        self.assertTrue(self.panels.set(self.panel, {'layout': 'rich'}))
        self.assertEqual('rich', self.panel.told_settings()['layout'])
        for wrong in ('large', '', 1, True):
            with self.assertRaises(rules.Refused):
                self.panels.set(self.panel, {'layout': wrong})

    def test_settings_are_told_once_and_all_of_them(self):
        first = self.panels.answer(self.panel, '', 1)
        self.assertEqual(dict.fromkeys(rules.SETTINGS.keys() - set(rules.COMPOSED)), first['settings'])
        since = first['cursor']
        self.assertFalse(self.panels.has_news(self.panel, since, 1))
        self.assertTrue(self.panels.set(self.panel, {'style': 'braun'}))
        self.assertFalse(self.panels.set(self.panel, {'style': 'braun'}))
        self.assertTrue(self.panels.has_news(self.panel, since, 1))
        answer = self.panels.answer(self.panel, since, 1)
        self.assertEqual('braun', answer['settings']['style'])
        self.assertNotIn('settings', self.panels.answer(self.panel, answer['cursor'], 1))
        self.panels.set(self.panel, {'style': None})
        self.assertIsNone(self.panels.answer(self.panel, answer['cursor'], 1)['settings']['style'])

    def test_settings_are_checked(self):
        for changes in ({'style': 'nope'}, {'dark': 1}, {'keeps_bar': 'yes'}, {'name': ' '}, {'evil': 1}, []):
            with self.subTest(changes):
                self.refused(400, lambda: self.panels.set(self.panel, changes))

    def test_what_is_picked_on_the_panel_is_kept(self):
        _, _, is_changed = self.panels.report(KITCHEN, 'yuri', {**REPORT, 'picked': {'style': 'lcd'}}, 1)
        self.assertTrue(is_changed)
        self.assertEqual({'style': 'lcd'}, self.panel.settings)

    def test_a_command_is_told_once_while_it_is_new(self):
        since = self.panels.cursor(self.panel)
        self.panels.command(self.panel, rules.show('home', 'door', 30), 10)
        self.assertTrue(self.panels.has_news(self.panel, since, 11))
        answer = self.panels.answer(self.panel, since, 11)
        [command] = answer['commands']
        self.assertEqual(('show', 'home', 'door', 30),
                         tuple(command[key] for key in ('kind', 'dashboard', 'view', 'seconds')))
        self.assertFalse(self.panels.has_news(self.panel, answer['cursor'], 11))
        self.assertFalse(self.panels.has_news(self.panel, since, 10 + rules.COMMAND_FOR))
        self.assertEqual([], self.panels.answer(self.panel, '', 11)['commands'], 'nothing from before it started')

    def test_only_the_last_place_to_show_counts(self):
        since = self.panels.cursor(self.panel)
        self.panels.command(self.panel, rules.show('one'), 1)
        self.panels.command(self.panel, rules.show('two'), 1)
        self.assertEqual(['two'], [c['dashboard'] for c in self.panels.answer(self.panel, since, 1)['commands']])

    def test_watching_is_told_as_it_begins_goes_on_and_ends(self):
        since = self.panels.cursor(self.panel)
        self.panels.watch(self.panel, 0, 1)
        self.assertFalse(self.panels.has_news(self.panel, since, 1))
        for seconds in (30, 30, 0):
            self.panels.watch(self.panel, seconds, 1)
            self.assertTrue(self.panels.has_news(self.panel, since, 1))
            answer = self.panels.answer(self.panel, since, 1)
            self.assertEqual(seconds, answer['watch'])
            since = answer['cursor']

    def test_records_outlive_a_restart(self):
        self.panels.set(self.panel, {'name': 'By the door'})
        since = self.panels.cursor(self.panel)
        again = rules.Panels(self.panels.to_data(), 2000)
        panel = again.of(KITCHEN, 'yuri')
        self.assertEqual('By the door', panel.name)
        self.assertFalse(again.has_news(panel, since, 0))
        again.command(panel, rules.show('home'), 0)
        self.assertEqual(1, len(again.answer(panel, since, 0)['commands']))

    def test_a_panel_is_gone_after_a_while_without_a_request(self):
        self.assertTrue(self.panel.is_connected(59))
        self.assertFalse(self.panel.is_connected(60))
        self.panel.polls = 1
        self.assertTrue(self.panel.is_connected(6000))

    def test_finds_a_view_by_path_or_number(self):
        config = {'views': [{'path': 'home'}, {'title': 'No path'}]}
        self.assertEqual([True, True, False, False],
                         [rules.find_view(config, view) for view in ('home', 1, '2', 'nope')])


if __name__ == '__main__':
    unittest.main()
