"""What `get_history` and `get_automations` tell the agent (home_past.py), without Home Assistant;
installed-agent-help.test.mjs plays them in a real one."""
import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'
spec = importlib.util.spec_from_file_location('terrazzo_home_past', ROOT / 'home_past.py')
home_past = importlib.util.module_from_spec(spec)
spec.loader.exec_module(home_past)


def everything(_):
    return True


class HomePastTest(unittest.TestCase):
    def test_a_number_has_its_extremes_and_few_points(self):
        rows = [(at, str(value)) for at, value in enumerate([20, 'unavailable', *range(21, 121), 5, 18.3])]
        self.assertTrue(home_past.is_numeric(rows, '°C'))
        course = home_past.course(rows, '°C', lambda at: f't{at}')
        self.assertEqual(course['highest'], {'value': 120.0, 'at': 't101'})
        self.assertEqual(course['lowest'], {'value': 5.0, 'at': 't102'})
        self.assertEqual(course['latest'], {'value': 18.3, 'at': 't103'})
        self.assertLessEqual(len(course['points']), home_past.MAX_POINTS)
        self.assertEqual(course['points'][-1], ['t103', 18.3])

    def test_words_and_nothing_known_are_no_number(self):
        self.assertFalse(home_past.is_numeric([(0, 'on'), (1, 'off')], None))
        self.assertFalse(home_past.is_numeric([(0, 'unavailable')], '°C'))

    def test_a_change_says_what_caused_it(self):
        row = {'when': 1, 'state': 'on', 'entity_id': 'light.porch', 'context_entity_id': 'automation.welcome',
               'context_name': 'Welcome home', 'context_source': 'state of binary_sensor.back_door'}
        found = home_past.changes([{'when': 0, 'state': 'off'}, row], str, everything, 'me')['changes']
        self.assertEqual(found[0]['because'],
                         'automation Welcome home (automation.welcome), started by state of binary_sensor.back_door')
        self.assertEqual(found[1], {'at': '0', 'state': 'off'})

    def test_a_cause_the_person_may_not_see_stays_unnamed(self):
        row = {'entity_id': 'light.porch', 'context_entity_id': 'automation.welcome', 'context_name': 'Welcome home',
               'context_source': 'state of binary_sensor.back_door'}
        self.assertEqual(home_past.cause(row, lambda _: False, 'me'), "something you can't see")
        self.assertEqual(home_past.cause(row, lambda one: one.startswith('automation.'), 'me'),
                         'automation Welcome home (automation.welcome)')
        self.assertEqual(home_past.cause({'context_user_id': 'me'}, everything, 'me'), 'you')
        self.assertEqual(home_past.cause({'context_user_id': 'them'}, everything, 'me'), 'another person')

    def test_long_histories_are_cut_and_say_so(self):
        found = home_past.plain_changes([(n, 'on' if n % 2 else 'off') for n in range(50)], str, -1)
        self.assertEqual(len(found['changes']), home_past.MAX_CHANGES)
        self.assertEqual(found['more'], 50 - home_past.MAX_CHANGES)
        self.assertEqual(found['changes'][0], {'at': '49', 'state': 'on'})

    def test_the_state_it_had_at_the_start_is_no_change(self):
        found = home_past.plain_changes([(10, 'off')], str, 10)
        self.assertEqual(found['changes'], [])
        self.assertIn("didn't change", found['note'])
        found = home_past.plain_changes([(10, 'off'), (12, 'off'), (15, 'on')], str, 10)
        self.assertEqual(found['changes'], [{'at': '15', 'state': 'on'}])
        self.assertEqual(home_past.course([(10, '20'), (12, '21')], '°C', str, 10)['changes'], 1)

    def test_an_attribute_that_changed_is_no_change_of_the_value(self):
        course = home_past.course([(0, '20'), (5, '21')] + [(5, '21.0')] * 100 + [(9, '20')], '°C', str, 0)
        self.assertEqual(course['changes'], 2)
        self.assertEqual(course['points'], [['0', 20.0], ['5', 21.0], ['9', 20.0]])

    def test_automations_come_whole_while_few_and_without_secrets(self):
        one = {'entity_id': 'automation.a', 'name': 'A', 'config': {
            'triggers': [{'trigger': 'webhook', 'webhook_id': 'x1'}], 'actions': [{'data': {'api_token': 'x2', 'entity_id': 'light.a'}}]}}
        found = home_past.automations([one])
        self.assertNotIn('x1', str(found))
        self.assertNotIn('x2', str(found))
        self.assertIn('light.a', str(found))
        many = home_past.automations([one] * (home_past.MAX_LISTED + 2))
        self.assertNotIn('config', many['automations'][0])
        self.assertEqual(many['more'], 2)

    def test_hours_are_held_to_what_there_can_be(self):
        self.assertEqual([home_past.hours_of({'hours': h}) for h in (None, True, 'x', 0, 6, 9999)],
                         [24, 24, 24, 1, 6, 240])

    def test_a_query_matches_names_and_descriptions(self):
        one = {'entity_id': 'automation.a', 'name': 'Night curtains', 'config': {'description': 'Closes them'}}
        self.assertTrue(home_past.matches(one, 'curtains closes'))
        self.assertFalse(home_past.matches(one, 'porch'))
        self.assertTrue(home_past.matches(one, None))


if __name__ == '__main__':
    unittest.main()
