"""What get_preview_data reads and hands out, driven with plain data (preview_rules.py)."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_preview_rules',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/preview_rules.py')
rules = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rules)

DEVICE = 'a' * 32
CONFIG = {'views': [{'type': 'sections', 'sections': [{'type': 'grid', 'cards': [
    {'type': 'tile', 'entity': 'light.hall', 'tap_action': {
        'action': 'perform-action', 'perform_action': 'light.turn_on', 'target': {'entity_id': 'light.porch'}}},
    {'type': 'markdown', 'content': "{{ states('sensor.hall') }} and {{ states.sensor.attic.state }}"},
    {'type': 'area', 'area': 'kitchen'},
    {'type': 'custom:remote-compose-card', 'device_id': DEVICE, 'card': {'type': 'tile', 'entity': 'cover.garage'}},
    {'type': 'history-graph', 'entities': ['sensor.hall', {'entity': 'sensor.attic'}], 'hours_to_show': 900},
    {'type': 'vertical-stack', 'cards': [
        {'type': 'history-graph', 'entities': ['sensor.hall', 'sensor.cellar']},
        {'type': 'weather-forecast', 'entity': 'weather.home', 'forecast_type': 'hourly'},
        {'type': 'weather-forecast', 'entity': 'weather.away', 'show_forecast': False}]},
]}]}]}


def data(points=3):
    return {'of': {'draft_id': 'd1'}, 'now': 'then', 'dashboard': CONFIG, 'entities': [{}],
            'history': {'sensor.hall': [[str(i), str(i)] for i in range(points)]}, 'forecasts': {}}


class PreviewRulesTest(unittest.TestCase):
    def test_finds_what_a_dashboard_reads_and_no_action(self):
        entities, devices, areas = rules.references(CONFIG)
        self.assertEqual(entities, {
            'light.hall', 'light.porch', 'sensor.hall', 'sensor.attic', 'sensor.cellar',
            'cover.garage', 'weather.home', 'weather.away', 'sun.sun'})
        self.assertEqual((devices, areas), ({DEVICE}, {'kitchen'}))
        self.assertEqual(rules.design_entities(CONFIG), {'cover.garage'})

    def test_history_and_forecasts_only_for_the_cards_that_show_them(self):
        self.assertEqual(rules.history_windows(CONFIG),
                         {'sensor.hall': 168, 'sensor.attic': 168, 'sensor.cellar': 24})
        self.assertEqual(rules.forecast_requests(CONFIG), {'hourly': {'weather.home'}})

    def test_a_picture_address_or_token_is_never_handed_out(self):
        shown = rules.shown_attributes({
            'friendly_name': 'Drive', 'access_token': 's', 'entity_picture': '/api/x?token=s',
            'entity_picture_local': '/y?token=s', 'blob': 'x' * 9000})
        self.assertEqual(shown, {'friendly_name': 'Drive'})

    def test_a_link_gives_the_same_copy_until_it_expires(self):
        now = [0]
        links = rules.Links(clock=lambda: now[0])
        key = links.add(b'one')
        self.assertGreaterEqual(len(key), 43)
        self.assertEqual((links.get(key), links.get(key), links.get('guess')), (b'one', b'one', None))
        now[0] = rules.LINK_LASTS
        self.assertIsNone(links.get(key))
        first = links.add(b'first')
        for _ in range(rules.LINKS_KEPT):
            links.add(b'more')
        self.assertIsNone(links.get(first))

    def test_one_drafts_pictures_never_push_each_other_out(self):
        links = rules.Links(clock=lambda: 0)
        pictures = [b'%d' % i for i in range(rules.LINKS_KEPT * 2)]
        keys = links.add_all(pictures)
        self.assertEqual([links.get(key) for key in keys], pictures)
        self.assertEqual(links.add_all([]), [])
        for _ in range(rules.LINKS_KEPT):
            links.add(b'more')
        self.assertEqual({links.get(key) for key in keys}, {None})

    def test_a_link_serves_a_picture_as_one(self):
        self.assertEqual(rules.content_type(b'\x89PNG\r\n\x1a\n...'), 'image/png')
        self.assertEqual(rules.content_type(b'{"now": 1}'), 'application/json')

    def test_the_answer_is_a_link_or_the_data_itself(self):
        linked = rules.result(data(), 'http://ha/api/terrazzo/preview-data/k', ['light.gone'], False)
        self.assertNotIn('data', linked)
        self.assertIn("curl -fsS 'http://ha/api/terrazzo/preview-data/k'", linked['next'])
        self.assertEqual(linked['not_found'], ['light.gone'])
        inline = rules.result(data(500), None, [], True)
        line = inline['data']['history']['sensor.hall']
        self.assertEqual((len(line), line[0], line[-1]), (rules.INLINE_HISTORY_POINTS, ['0', '0'], ['499', '499']))
        self.assertNotIn('note', inline)
        self.assertIn('no link', rules.result(data(), None, [], False)['note'])


if __name__ == '__main__':
    unittest.main()
