"""The dashboard chat (assist_chat.py): what the agent is told about the open dashboard, where its
drafts go, and what the chat answers."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_assist_chat',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/assist_chat.py')
chat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(chat)


class ScreenPromptTest(unittest.TestCase):
    def test_names_the_dashboard_view_and_what_is_on_screen(self):
        prompt = chat.screen_prompt(
            'Test home', 'Home', 'home-main', 'Kitchen',
            [('light.kitchen', 'Kitchen light', 'on'), ('sensor.temp', None, '21.5 °C')])
        self.assertIn("'Test home'", prompt)
        self.assertIn("the dashboard 'Home', on its 'Kitchen' view", prompt)
        self.assertIn('url_path is home-main', prompt)
        self.assertIn('- light.kitchen (Kitchen light): on', prompt)
        self.assertIn('- sensor.temp (sensor.temp): 21.5 °C', prompt)
        self.assertIn('Assist tools', prompt)
        self.assertIn('without a session_id', prompt)

    def test_an_open_session_takes_the_drafts(self):
        prompt = chat.screen_prompt('Test home', None, None, session_id='abc')
        self.assertIn("'Overview'", prompt)
        self.assertIn('omit url_path', prompt)
        self.assertIn('session_id abc', prompt)
        self.assertNotIn('without a session_id', prompt)
        self.assertNotIn('cards on the person', prompt)

    def test_names_only_the_ui_tools_the_app_draws(self):
        # A client that declared no A2UI catalog isn't offered show_controls or show_ui: the
        # prompt doesn't send the model looking for them.
        plain = chat.screen_prompt('H', 'D', 'd')
        self.assertNotIn('show_controls', plain)
        self.assertNotIn('show_ui', plain)
        cards = chat.screen_prompt('H', 'D', 'd', shows_controls=True)
        self.assertIn('call show_controls', cards)
        self.assertIn('After you switch something, show it', cards)
        self.assertNotIn('show_ui', cards)
        both = chat.screen_prompt('H', 'D', 'd', shows_controls=True, shows_ui=True)
        self.assertIn('with show_ui', both)

    def test_long_states_are_clipped(self):
        prompt = chat.screen_prompt('H', 'D', 'd', on_screen=[('sensor.x', 'X', 'y' * 500)])
        self.assertNotIn('y' * 100, prompt)


class HomePromptTest(unittest.TestCase):
    def test_is_about_the_home_and_not_a_dashboard(self):
        prompt = chat.home_prompt('Test home', shows_controls=True, shows_ui=True)
        self.assertIn("'Test home'", prompt)
        self.assertIn('call show_controls', prompt)
        self.assertIn('with show_ui', prompt)
        self.assertIn('No dashboard is open', prompt)
        self.assertNotIn('looking at', prompt)
        self.assertNotIn('read aloud', prompt)

    def test_opened_over_a_dashboard_knows_what_is_on_screen(self):
        prompt = chat.home_prompt('H', elsewhere=('abc', None), screen={
            'title': 'Downstairs', 'url_path': 'down-stairs', 'view': 'Lights',
            'entities': [('light.hall', 'Hall', 'on')],
        })
        self.assertNotIn('No dashboard is open', prompt)
        self.assertIn("'Downstairs', on its 'Lights' view", prompt)
        self.assertIn('- light.hall (Hall): on', prompt)
        self.assertIn('is down-stairs.', prompt)
        self.assertIn('another dashboard', prompt)
        self.assertIn('session_id abc', prompt)
        # Still the assistant for the whole home, and nothing to say of entities it wasn't told.
        self.assertIn('for the whole home', prompt)
        self.assertNotIn("person's screen", chat.home_prompt('H', screen={'title': None, 'url_path': None}))

    def test_a_spoken_turn_asks_for_words_to_say(self):
        self.assertIn('read aloud', chat.home_prompt('H', spoken=True))

    def test_locked_controls_leave_only_reading(self):
        for prompt in (chat.home_prompt('Home', locked=True), chat.screen_prompt('Home', 'Overview', None, locked=True)):
            self.assertIn('controls are locked', prompt)
        self.assertNotIn('controls are locked', chat.home_prompt('Home'))
        runs = chat.runs_while_locked
        self.assertTrue(runs('get_history', True, None))
        self.assertFalse(runs('HassTurnOn', False, None))
        self.assertFalse(runs('unmarked', None, None))
        # Terrazzo's own only draft and show, until one is applied.
        self.assertTrue(runs('submit_draft', False, 'terrazzo'))
        self.assertFalse(runs('apply_draft', False, 'terrazzo'))

    def test_retells_a_chat_home_assistant_forgot(self):
        self.assertNotIn('Earlier in this same chat', chat.home_prompt('H'))
        earlier = chat.earlier_lines([
            {'person': True, 'text': 'Is the\nhall light on?'}, {'person': False, 'text': 'Yes.'},
            {'text': 5}, 'junk', {'person': True, 'text': ' '},
        ])
        self.assertEqual(earlier, ['Person: Is the hall light on?', 'You: Yes.'])
        self.assertIn('Person: Is the hall light on?\nYou: Yes.', chat.home_prompt('H', earlier=earlier))
        long = chat.earlier_lines([{'person': True, 'text': f'{n} ' + 'x' * 900} for n in range(40)])
        self.assertEqual(len(long), chat.MAX_EARLIER)
        self.assertTrue(long[-1].startswith('Person: 39 '))
        self.assertLess(len(long[-1]), chat.MAX_EARLIER_CHARS + 20)
        self.assertEqual(chat.earlier_lines(None), [])

    def test_names_only_the_ui_tools_the_app_draws(self):
        prompt = chat.home_prompt('H', session_id='abc')
        self.assertNotIn('show_controls', prompt)
        self.assertNotIn('show_ui', prompt)
        self.assertIn('session_id abc', prompt)


class CleanTest(unittest.TestCase):
    def test_text_is_required_and_bounded(self):
        with self.assertRaises(ValueError):
            chat.clean_text('  ')
        with self.assertRaises(ValueError):
            chat.clean_text(None)
        self.assertEqual(chat.MAX_TEXT, len(chat.clean_text('x' * 5000)))

    def test_entities_are_well_formed_readable_unique_and_bounded(self):
        readable = lambda entity_id: entity_id != 'lock.front'
        self.assertEqual(
            ['light.a', 'sensor.b'],
            chat.clean_entities(['light.a', 'nodot', 7, 'lock.front', 'light.a', 'sensor.b'], readable))
        many = [f'sensor.s{i}' for i in range(200)]
        self.assertEqual(chat.MAX_ON_SCREEN, len(chat.clean_entities(many, lambda _: True)))

    def test_apis_on(self):
        self.assertEqual({'assist': True, 'dashboards': True},
                         chat.apis_on(['assist', 'terrazzo_dashboards']))
        self.assertEqual({'assist': True, 'dashboards': False}, chat.apis_on('assist'))
        # Home Assistant's own API for administrators switches devices too.
        self.assertEqual({'assist': True, 'dashboards': False}, chat.apis_on(['homeassistant']))
        self.assertIsNone(chat.apis_on(None))
        self.assertIsNone(chat.apis_on(3))


class ForChatTest(unittest.TestCase):
    def test_a_draft_goes_to_the_open_session(self):
        self.assertEqual(
            {'config': {}, 'session_id': 's1'},
            chat.for_chat('submit_draft', {'config': {}, 'url_path': 'home', 'revision': 'r'}, 'home', 's1'))

    def test_without_a_session_a_draft_names_the_open_dashboard(self):
        self.assertEqual(
            {'config': {}, 'revision': 'r', 'url_path': 'home'},
            chat.for_chat('submit_draft', {'config': {}, 'revision': 'r'}, 'home', None))
        # Overview: nothing to add.
        self.assertEqual({'config': {}}, chat.for_chat('submit_draft', {'config': {}}, None, None))

    def test_another_dashboard_or_a_new_one_is_left_alone(self):
        other = {'config': {}, 'url_path': 'other', 'revision': 'r'}
        self.assertEqual(other, chat.for_chat('submit_draft', other, 'home', 's1'))
        new = {'config': {}, 'new_dashboard_title': 'Garden'}
        self.assertEqual(new, chat.for_chat('submit_draft', new, 'home', 's1'))
        named = {'config': {}, 'session_id': 's2'}
        self.assertEqual(named, chat.for_chat('submit_draft', named, 'home', 's1'))

    def test_other_tools_are_untouched(self):
        self.assertEqual({'url_path': 'x'}, chat.for_chat('get_dashboard', {'url_path': 'x'}, 'home', 's1'))


class ReplyTest(unittest.TestCase):
    def test_drafted_session_is_read_from_a_successful_result(self):
        self.assertEqual('s1', chat.drafted_session('submit_draft', {'session_id': 's1'}))
        self.assertIsNone(chat.drafted_session('submit_draft', {'error': 'no', 'session_id': 's1'}))
        self.assertIsNone(chat.drafted_session('get_dashboard', {'session_id': 's1'}))
        # A draft to a session already open returns no id: its arguments name it.
        self.assertEqual('s2', chat.drafted_session('submit_draft', {'status': 'ok'}, {'session_id': 's2'}))
        self.assertEqual('s3', chat.drafted_session('submit_draft', {'session_id': 's3'}, {'session_id': 's2'}))
        self.assertIsNone(chat.drafted_session('start_edit_session', {}, {'session_id': 's2'}))

    def test_a_draft_without_words_still_says_something(self):
        answer = chat.reply('', 'answer', 'c1', 's1', True, [])
        self.assertEqual("I've drafted that on the dashboard.", answer['speech'])
        self.assertFalse(answer['error'])
        self.assertEqual('c1', answer['conversation_id'])
        self.assertTrue(chat.reply('No', 'error', None, None, False, [])['error'])

    def test_cards_shown_travel_in_ui(self):
        surface = {'surfaceId': 'controls-1', 'messages': [{'createSurface': {}}]}
        self.assertIs(surface, chat.surface_of('show_controls', {'a2ui': surface}))
        self.assertIsNone(chat.surface_of('show_controls', {'error': 'no'}))
        self.assertIsNone(chat.surface_of('find_entities', {'a2ui': surface}))
        answer = chat.reply('', 'answer', None, None, False, [], [surface])
        self.assertEqual([surface], answer['ui'])
        self.assertEqual('Here you go.', answer['speech'])
        self.assertEqual([], chat.reply('Hi', 'answer', None, None, False, [])['ui'])


if __name__ == '__main__':
    unittest.main()
