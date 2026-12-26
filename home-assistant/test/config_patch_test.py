"""The edits submit_draft takes in place of a whole config (config_patch.py)."""
import copy
import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'
spec = importlib.util.spec_from_file_location('terrazzo_config_patch', ROOT / 'config_patch.py')
patch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(patch)

HOME = {'title': 'Home', 'views': [
    {'title': 'Kitchen', 'cards': [{'type': 'tile', 'entity': 'light.sink'}, {'type': 'tile', 'entity': 'light.hob'}]},
    {'title': 'Garden', 'cards': [{'type': 'custom:remote-compose-card', 'design_id': 'pack:soil',
                                   'card': {'type': 'tile', 'entity': 'sensor.soil'}}]},
]}


class ConfigPatchTest(unittest.TestCase):
    def test_a_section_is_named_by_what_it_starts_with(self):
        grid = {'type': 'grid', 'cards': [{'type': 'heading', 'heading': 'Power'}, {'type': 'tile', 'entity': 'sensor.power'}]}
        config = {'views': [{'sections': [{'type': 'grid', 'cards': []}, grid]}]}
        changed = patch.apply(config, [{'op': 'move', 'from': '/views/0/sections/1', 'path': '/views/0/sections/0'},
                                       {'op': 'remove', 'path': '/views/0/sections/1'}])[1]
        self.assertEqual(changed, ['moved grid that starts with heading Power from /views/0/sections/1 to /views/0/sections/0',
                                   'removed grid from /views/0/sections/1'])

    def test_each_operation_changes_only_what_it_names_and_says_what_it_did(self):
        before = copy.deepcopy(HOME)
        cases = [
            ({'op': 'add', 'path': '/views/0/cards/-', 'value': {'type': 'tile', 'entity': 'fan.hood'}},
             lambda c: c['views'][0]['cards'].append({'type': 'tile', 'entity': 'fan.hood'}),
             'added tile fan.hood at /views/0/cards/2'),
            ({'op': 'add', 'path': '/views/0/cards/1', 'value': {'type': 'heading', 'heading': 'Hob'}},
             lambda c: c['views'][0]['cards'].insert(1, {'type': 'heading', 'heading': 'Hob'}),
             'added heading Hob at /views/0/cards/1'),
            ({'op': 'add', 'path': '/views/0/cards/0/name', 'value': 'Sink'},
             lambda c: c['views'][0]['cards'][0].update(name='Sink'),
             'added "Sink" at /views/0/cards/0/name'),
            ({'op': 'replace', 'path': '/views/1/title', 'value': 'Outside'},
             lambda c: c['views'][1].update(title='Outside'),
             'replaced "Garden" at /views/1/title with "Outside"'),
            ({'op': 'remove', 'path': '/views/1/cards/0'},
             lambda c: c['views'][1]['cards'].pop(0),
             'removed custom:remote-compose-card sensor.soil from /views/1/cards/0'),
            ({'op': 'move', 'from': '/views/1', 'path': '/views/0'},
             lambda c: c['views'].reverse(),
             'moved an object Garden from /views/1 to /views/0'),
        ]
        for edit, change, said in cases:
            with self.subTest(said):
                wanted = copy.deepcopy(HOME)
                change(wanted)
                self.assertEqual(patch.apply(HOME, [edit]), (wanted, [said]))
        self.assertEqual(HOME, before)

    def test_edits_run_in_order_on_what_the_last_one_left(self):
        config, changed = patch.apply(HOME, [
            {'op': 'remove', 'path': '/views/0/cards/0'},
            {'op': 'replace', 'path': '/views/0/cards/0/entity', 'value': 'light.oven'},
        ])
        self.assertEqual(config['views'][0]['cards'], [{'type': 'tile', 'entity': 'light.oven'}])
        self.assertEqual(len(changed), 2)

    def test_keys_with_slashes_and_tildes_are_escaped(self):
        config, _ = patch.apply({'a/b': {'c~d': 1}}, [{'op': 'replace', 'path': '/a~1b/c~0d', 'value': 2}])
        self.assertEqual(config, {'a/b': {'c~d': 2}})

    def test_an_edit_that_does_not_fit_says_why(self):
        cases = [
            ([], 'at least one'),
            ('no', 'must be a list'),
            ([{'op': 'remove', 'path': '/views/0/cards/0'}] * (patch.MAX_EDITS + 1), 'At most'),
            (['no'], 'op must be one of'),
            ([{'op': 'test', 'path': '/views', 'value': []}], 'op must be one of'),
            ([{'op': 'copy', 'from': '/views', 'path': '/views/-'}], 'op must be one of'),
            ([{'op': 'add', 'path': '/views/-'}], 'add needs value'),
            ([{'op': 'move', 'path': '/views/0'}], 'move needs from'),
            ([{'op': 'remove', 'path': 'views/0'}], 'a path looks like'),
            ([{'op': 'replace', 'path': '', 'value': {}}], 'a path looks like'),
            ([{'op': 'remove', 'path': '/views/0/cards/5'}], '/views/0/cards has 2 items, counted from 0'),
            ([{'op': 'remove', 'path': '/views/0/cards/-1'}], 'there is no -1'),
            ([{'op': 'add', 'path': '/views/0/cards/9', 'value': {}}], 'for the end'),
            ([{'op': 'replace', 'path': '/views/0/sections/0', 'value': {}}], '/views/0 has no sections; it has title, cards'),
            ([{'op': 'add', 'path': '/title/x', 'value': 1}], 'neither a list nor an object'),
            ([{'op': 'move', 'from': '/views/0', 'path': '/views/0/cards/0'}], "can't move inside itself"),
        ]
        for edits, reason in cases:
            with self.subTest(reason), self.assertRaisesRegex(patch.PatchError, reason):
                patch.apply(HOME, edits)
        with self.assertRaisesRegex(patch.PatchError, r'edits\[1\].*None of the edits'):
            patch.apply(HOME, [{'op': 'remove', 'path': '/views/0'}, {'op': 'remove', 'path': '/views/1'}])


if __name__ == '__main__':
    unittest.main()
