"""What a person's phone lets an agent reach (phone_tools.py imports nothing from HA): the app's
report is bounded and read as closed where it says nothing, a phone is its own user's only, the
tools say why something is closed instead of trying it, and a call waits for the phone's answer."""
import asyncio
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_phone_tools',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/phone_tools.py')
pt = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pt)

BATTERY = {
    'package': 'com.android.settings', 'id': 'getBatteryDeviceState', 'access': 'callable',
    'reads': True, 'description': 'The battery level and whether it is charging',
    'parameters': [{'name': 'verbose', 'type': 'boolean', 'required': False}],
}
WALLET = {'package': 'com.google.android.gms', 'id': 'Wallet#addCardToWallet', 'access': 'listed',
          'refused': 'Not on the allowlist'}


def report(**overrides):
    """An emulator with the test override: functions callable, the assistant's data readable."""
    values = {
        'platform': 'android', 'sdk': 37, 'assistant_role': True, 'assistant_eligible': True,
        'permissions': {'EXECUTE_APP_FUNCTIONS': True, 'READ_ASSISTANT_APP_SEARCH_DATA': True},
        'app_functions': {'supported': True, 'allowed_here': True, 'functions': [BATTERY, WALLET]},
        'app_search': {'supported': True, 'kinds': [{'package': 'notes.app', 'type': 'Note', 'count': 3}]},
    }
    values.update(overrides)
    return values


class Phone:
    """A connected phone that records what it is asked."""

    def __init__(self, phones, user='person', device='pixel', name='Pixel', **overrides):
        self.asked = []
        self.link = phones.connect(user, device, name, report(**overrides), self.asked.append)


class CleanReportTest(unittest.TestCase):
    def test_an_empty_report_reads_as_closed(self):
        cleaned = pt.clean_report(None)
        self.assertFalse(cleaned['assistant_role'])
        self.assertEqual(set(cleaned['permissions']), set(pt.PERMISSIONS))
        self.assertFalse(any(cleaned['permissions'].values()))
        self.assertEqual(cleaned['app_functions'], {'supported': False, 'allowed_here': False, 'functions': []})
        self.assertEqual(cleaned['app_search'], {'supported': False, 'kinds': []})

    def test_only_true_opens_anything(self):
        cleaned = pt.clean_report(report(
            assistant_role='yes', permissions={'EXECUTE_APP_FUNCTIONS': 1, 'ROOT': True}))
        self.assertFalse(cleaned['assistant_role'])
        self.assertFalse(cleaned['permissions']['EXECUTE_APP_FUNCTIONS'])
        self.assertNotIn('ROOT', cleaned['permissions'])

    def test_a_function_of_unknown_access_is_only_listed_and_counts_as_a_change(self):
        cleaned = pt.clean_report(report(app_functions={
            'supported': True, 'functions': [{'package': 'a.b', 'id': 'f', 'access': 'open', 'reads': 'true'}]}))
        self.assertEqual(cleaned['app_functions']['functions'],
                         [{'package': 'a.b', 'id': 'f', 'access': 'listed', 'reads': False}])

    def test_functions_are_bounded_named_and_listed_once(self):
        many = [{'package': 'a.b', 'id': f'f{i}'} for i in range(pt.MAX_FUNCTIONS + 50)]
        junk = [None, {'package': 'a.b'}, {'id': 'f'}, {'package': 'a.b', 'id': 'f0'}]
        cleaned = pt.clean_report(report(app_functions={'supported': True, 'functions': junk + many}))
        ids = [f['id'] for f in cleaned['app_functions']['functions']]
        self.assertEqual(len(ids), pt.MAX_FUNCTIONS)
        self.assertEqual(len(set(ids)), len(ids))

    def test_parameters_too_long_to_pass_on_are_left_out(self):
        long = {**BATTERY, 'parameters': [{'name': 'x' * pt.MAX_PARAMETERS}]}
        cleaned = pt.clean_report(report(app_functions={'supported': True, 'functions': [long, BATTERY | {'id': 'b'}]}))
        first, second = cleaned['app_functions']['functions']
        self.assertNotIn('parameters', first)
        self.assertEqual(second['parameters'], BATTERY['parameters'])


class ClosedTest(unittest.TestCase):
    def closed(self, **overrides):
        return pt.closed(pt.clean_report(report(**overrides)))

    def test_an_open_phone_has_nothing_to_explain(self):
        self.assertEqual(self.closed(), [])

    def test_each_state_android_leaves_a_phone_in_is_told_apart(self):
        cases = {
            'no App Functions': dict(app_functions={'supported': False}),
            'switched off': dict(app_functions={'supported': True, 'allowed_here': False, 'functions': [BATTERY]}),
            "no other app's functions": dict(app_functions={'supported': True, 'allowed_here': True, 'functions': []}),
            'refuses to run them': dict(app_functions={'supported': True, 'allowed_here': True, 'functions': [WALLET]}),
            'no AppSearch': dict(app_search={'supported': False}),
            'not this phone\'s default assistant.': dict(permissions={}),
            "can't be chosen as one": dict(permissions={}, assistant_eligible=False),
            'no app shares anything': dict(app_search={'supported': True, 'kinds': []}),
        }
        for words, overrides in cases.items():
            with self.subTest(words):
                notes = self.closed(**overrides)
                self.assertTrue(any(words in note for note in notes), notes)


class PhonesTest(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.phones = pt.Phones(timeout=0.05)

    async def test_no_phone_says_what_is_needed(self):
        answer = await pt.call(self.phones, 'person', pt.ABILITIES, {})
        self.assertEqual(answer['phones'], [])
        self.assertIn('open', answer['note'])
        self.assertIn('No phone is connected', (await pt.call(self.phones, 'person', pt.FIND, {}))['error'])

    async def test_abilities_count_what_is_open_per_app(self):
        Phone(self.phones)
        [phone] = (await pt.call(self.phones, 'person', pt.ABILITIES, {}))['phones']
        self.assertEqual(phone['device'], 'pixel')
        self.assertTrue(phone['default_assistant'])
        self.assertEqual(phone['app_functions']['functions'], 2)
        self.assertEqual(phone['app_functions']['callable'], 1)
        self.assertEqual(phone['app_functions']['apps'], [
            {'package': 'com.android.settings', 'functions': 1, 'callable': 1},
            {'package': 'com.google.android.gms', 'functions': 1, 'callable': 0},
        ])
        self.assertEqual(phone['app_search'], {
            'readable': True, 'kinds': [{'package': 'notes.app', 'type': 'Note', 'count': 3}]})
        self.assertEqual(phone['closed'], [])

    async def test_a_phone_is_its_own_users_only(self):
        Phone(self.phones)
        self.assertEqual((await pt.call(self.phones, 'guest', pt.ABILITIES, {}))['phones'], [])
        refused = await pt.call(self.phones, 'guest', pt.CALL, {
            'package': BATTERY['package'], 'function': BATTERY['id']})
        self.assertIn('No phone is connected', refused['error'])

    async def test_find_matches_every_word_and_puts_callable_first(self):
        Phone(self.phones)
        found = await pt.call(self.phones, 'person', pt.FIND, {})
        self.assertEqual([f['id'] for f in found['functions']], [BATTERY['id'], WALLET['id']])
        found = await pt.call(self.phones, 'person', pt.FIND, {'query': 'battery CHARGING'})
        self.assertEqual([f['id'] for f in found['functions']], [BATTERY['id']])
        found = await pt.call(self.phones, 'person', pt.FIND, {'package': WALLET['package']})
        self.assertEqual([f['id'] for f in found['functions']], [WALLET['id']])

    async def test_finding_nothing_on_a_closed_phone_says_why(self):
        Phone(self.phones, app_functions={'supported': True, 'allowed_here': True, 'functions': []})
        found = await pt.call(self.phones, 'person', pt.FIND, {'query': 'battery'})
        self.assertEqual(found['functions'], [])
        self.assertIn("no other app's functions", found['closed'][0])

    async def test_two_phones_need_naming(self):
        Phone(self.phones)
        tablet = Phone(self.phones, device='tablet', name='Tablet')
        self.assertIn('More than one', (await pt.call(self.phones, 'person', pt.FIND, {}))['error'])
        self.assertEqual((await pt.call(self.phones, 'person', pt.FIND, {'device': 'tablet'}))['device'], 'tablet')
        self.assertIn('No connected phone', (await pt.call(self.phones, 'person', pt.FIND, {'device': 'x'}))['error'])
        self.phones.disconnect(tablet.link)
        self.assertEqual((await pt.call(self.phones, 'person', pt.FIND, {}))['device'], 'pixel')

    async def test_a_call_goes_to_the_phone_and_returns_its_answer(self):
        phone = Phone(self.phones)
        calling = asyncio.create_task(pt.call(self.phones, 'person', pt.CALL, {
            'package': BATTERY['package'], 'function': BATTERY['id'], 'arguments': {'verbose': True}}))
        await asyncio.sleep(0)
        [asked] = phone.asked
        self.assertEqual({k: v for k, v in asked.items() if k != 'call_id'}, {
            'type': 'call', 'kind': 'function', 'package': BATTERY['package'],
            'function': BATTERY['id'], 'arguments': {'verbose': True}})
        self.assertFalse(self.phones.answer('guest', 'pixel', asked['call_id'], {'level': 1}))
        self.assertFalse(self.phones.answer('person', 'tablet', asked['call_id'], {'level': 1}))
        self.assertTrue(self.phones.answer('person', 'pixel', asked['call_id'], {'level': 80}))
        self.assertEqual(await calling, {'result': {'level': 80}})
        self.assertFalse(self.phones.answer('person', 'pixel', asked['call_id'], {'level': 80}))

    async def test_a_function_android_refuses_or_the_phone_never_listed_is_not_sent(self):
        phone = Phone(self.phones)
        refused = await pt.call(self.phones, 'person', pt.CALL, {
            'package': WALLET['package'], 'function': WALLET['id']})
        self.assertEqual(refused, {'error': 'Not on the allowlist'})
        unknown = await pt.call(self.phones, 'person', pt.CALL, {'package': 'a.b', 'function': 'f'})
        self.assertIn('lists no function', unknown['error'])
        self.assertEqual(phone.asked, [])

    async def test_the_phones_refusal_a_late_answer_and_a_long_one_are_errors(self):
        phone = Phone(self.phones)
        arguments = {'package': BATTERY['package'], 'function': BATTERY['id']}

        async def answered(**answer):
            calling = asyncio.create_task(pt.call(self.phones, 'person', pt.CALL, arguments))
            await asyncio.sleep(0)
            self.phones.answer('person', 'pixel', phone.asked[-1]['call_id'], **answer)
            return await calling

        self.assertEqual(await answered(error='It changes something'), {'error': 'It changes something'})
        self.assertIn('too long', (await answered(result='x' * pt.MAX_RESULT))['error'])
        self.assertIn("didn't answer", (await pt.call(self.phones, 'person', pt.CALL, arguments))['error'])

    async def test_a_phone_that_disconnects_fails_its_waiting_call(self):
        phone = Phone(self.phones)
        calling = asyncio.create_task(pt.call(self.phones, 'person', pt.CALL, {
            'package': BATTERY['package'], 'function': BATTERY['id']}))
        await asyncio.sleep(0)
        self.phones.disconnect(phone.link)
        self.assertIn('disconnected', (await calling)['error'])

    async def test_connecting_again_replaces_the_report_and_an_old_disconnect_leaves_it(self):
        old = Phone(self.phones)
        Phone(self.phones, app_functions={'supported': True, 'allowed_here': True, 'functions': [BATTERY]})
        self.phones.disconnect(old.link)
        [phone] = (await pt.call(self.phones, 'person', pt.ABILITIES, {}))['phones']
        self.assertEqual(phone['app_functions']['functions'], 1)

    async def test_search_runs_only_where_the_assistants_data_is_readable(self):
        phone = Phone(self.phones)
        searching = asyncio.create_task(pt.call(self.phones, 'person', pt.SEARCH, {'query': 'keynote'}))
        await asyncio.sleep(0)
        [asked] = phone.asked
        self.assertEqual((asked['kind'], asked['query']), ('search', 'keynote'))
        self.phones.answer('person', 'pixel', asked['call_id'], {'documents': []})
        self.assertEqual(await searching, {'documents': []})
        closed = Phone(self.phones, device='other', permissions={})
        refused = await pt.call(self.phones, 'person', pt.SEARCH, {'query': 'keynote', 'device': 'other'})
        self.assertIn('default assistant', refused['error'])
        self.assertEqual(closed.asked, [])

    async def test_a_user_connects_only_so_many_phones(self):
        for i in range(pt.MAX_DEVICES_PER_USER):
            Phone(self.phones, device=f'phone{i}')
        with self.assertRaises(pt.PhoneError):
            Phone(self.phones, device='one-more')
        Phone(self.phones, device='phone0')  # the same device again is not one more


class ToolSpecsTest(unittest.TestCase):
    def test_only_the_call_changes_anything(self):
        changing = [s['name'] for s in pt.TOOL_SPECS if not s['annotations']['readOnlyHint']]
        self.assertEqual(changing, [pt.CALL])

    def test_every_tool_is_answered(self):
        phones = pt.Phones()
        for name in pt.TOOL_NAMES:
            with self.subTest(name):
                answer = asyncio.run(pt.call(phones, 'person', name, {'query': 'x', 'package': 'a', 'function': 'f'}))
                self.assertNotIn('No tool', answer.get('error', ''))


if __name__ == '__main__':
    unittest.main()
