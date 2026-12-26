"""What a custom card's adapter may read, and what the app is told (custom_cards.py imports nothing
from HA)."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_custom_cards',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/custom_cards.py')
cards = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cards)

PLAN = {
    'card_type': 'custom:plan', 'integration': 'plan', 'adapter': 'a1',
    'reads': {'plan': {'type': 'plan/config/get'}, 'placed': {'type': 'plan/layout/get'}},
}
BUILT = {'adapter': 'a1', 'sha256': 's1', 'design': 'AAAA', 'playback': {'type': 'custom:plan'},
         'left_out': {'decorations': 2}}


class AdapterTest(unittest.TestCase):
    def test_only_a_custom_card_the_add_on_names_has_one(self):
        adapters = {'adapters': [PLAN]}
        self.assertIs(cards.adapter_for(adapters, {'type': 'custom:plan'}), PLAN)
        for card in ({'type': 'custom:other'}, {'type': 'tile'}, {}, {'type': 3}):
            self.assertIsNone(cards.adapter_for(adapters, card))
        self.assertIsNone(cards.adapter_for({}, {'type': 'custom:plan'}))

    def test_its_own_integrations_reads_pass(self):
        self.assertEqual(cards.commands(PLAN), PLAN['reads'])
        self.assertEqual(cards.commands({'integration': None, 'reads': {}}), {})

    def test_anything_else_is_refused(self):
        for command in (
            {'type': 'plan/config/set'},
            {'type': 'config/entity_registry/list'},
            {'type': 'plan'},
            {'type': 'call_service'},
            {'type': 'plan/config/get\n'},
            {'type': 'plan/config/get', 'id': 4},
            {'type': 'plan/config/get', 'where': {'a': 1}},
            'plan/config/get',
        ):
            with self.subTest(command=command), self.assertRaises(cards.Unreadable):
                cards.commands({**PLAN, 'reads': {'plan': command}})
        with self.assertRaises(cards.Unreadable):
            cards.commands({**PLAN, 'integration': None})


class AnswerTest(unittest.TestCase):
    def test_the_design_is_approved_by_its_adapters_version(self):
        self.assertEqual(cards.answer(BUILT), {
            'available': True, 'design_id': 'custom-card:a1', 'sha256': 's1', 'design': 'AAAA',
            'playback': {'type': 'custom:plan'}, 'left_out': {'decorations': 2}})

    def test_a_document_the_app_holds_is_not_sent_again(self):
        self.assertNotIn('design', cards.answer(BUILT, have='s1'))
        self.assertIn('design', cards.answer(BUILT, have='s0'))


class BuildsTest(unittest.TestCase):
    def test_a_build_is_told_by_its_adapter_and_data(self):
        body = cards.request({'type': 'custom:plan'}, {'plan': {}}, [], [], False)
        same = cards.digest(PLAN, dict(reversed(body.items())))
        self.assertEqual(cards.digest(PLAN, body), same)
        self.assertNotEqual(cards.digest({**PLAN, 'adapter': 'a2'}, body), same)
        self.assertNotEqual(cards.digest(PLAN, {**body, 'dark': True}), same)

    def test_the_least_recently_used_is_dropped(self):
        builds = cards.Builds(limit=2)
        builds.put('a', 1)
        builds.put('b', 2)
        builds.get('a')
        builds.put('c', 3)
        self.assertEqual([builds.get(k) for k in 'abc'], [1, None, 3])


if __name__ == '__main__':
    unittest.main()
