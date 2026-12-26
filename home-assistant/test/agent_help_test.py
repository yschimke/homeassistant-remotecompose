"""What agent_help.py tells the chat's agent and the person about a limit, without Home Assistant;
installed-agent-help.test.mjs plays it in a real one."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_agent_help',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/agent_help.py')
agent_help = importlib.util.module_from_spec(spec)
spec.loader.exec_module(agent_help)


def setup(**over):
    """A Claude agent as Terrazzo's app sets one up: longer answers, Assist's tools, no bigger model."""
    return {'name': 'Claude', 'model': 'claude-haiku-5-5', 'path': '/config/integrations/integration/anthropic',
            'short_answers': False, 'control': True, 'home_tools': False, 'has_home_tools': True,
            'stronger': 'Claude Opus 5.6', 'has_stronger': False, **over}


class PartsTest(unittest.TestCase):
    def test_a_part_is_shorter_than_home_assistants_cap(self):
        self.assertLess(agent_help.PART, agent_help.ROUNDS)
        self.assertIsNone(agent_help.round_note(agent_help.PART - 1))
        for used in range(agent_help.PART, agent_help.ROUNDS + 1):
            self.assertIn(f'Round {used} of {agent_help.ROUNDS}', agent_help.round_note(used))

    def test_carry_on_counts_only_as_the_last_words(self):
        for speech, expected in (
            ('Two done, three left.\nCARRY ON', ('Two done, three left.', True)),
            ('Two done.\n\n**CARRY ON**\n', ('Two done.', True)),
            ('CARRY ON', ('', True)),
            ('Say CARRY ON and I will.', ('Say CARRY ON and I will.', False)),
            ('Shall I carry on', ('Shall I carry on', False)),
            (None, ('', False)),
        ):
            with self.subTest(speech=speech):
                self.assertEqual(expected, agent_help.split_reply(speech))


class CauseTest(unittest.TestCase):
    def test_reads_each_services_words(self):
        for text, expected in (
            ('Claude reached the output token limit before completing the response.', agent_help.SHORT),
            ('OpenAI response incomplete: max output tokens reached', agent_help.SHORT),
            ('Sorry, I had a problem getting a response from Google Generative AI. Reason: MAX_TOKENS', agent_help.SHORT),
            ('Sorry, I had a problem getting a response. Reason: FinishReason.MAX_TOKENS', agent_help.SHORT),
            ('Anthropic API error: Your credit balance is too low to access the Anthropic API.', agent_help.CREDIT),
            ('Insufficient funds for OpenAI', agent_help.CREDIT),
            ('Authentication error with Anthropic API: invalid x-api-key. Reauthentication required.', agent_help.KEY),
            ('Claude reached the context window limit before completing the response.', agent_help.LONG_CHAT),
            ("The model `gpt-9` does not exist or you do not have access to it.", agent_help.MODEL),
            ('Anthropic API error: Overloaded.', agent_help.BUSY),
            ('Anthropic API error: Connection error..', agent_help.OFFLINE),
            ('Potential policy violation detected.', agent_help.UNKNOWN),
        ):
            with self.subTest(text=text):
                self.assertEqual(expected, agent_help.cause(text))

    def test_no_response_is_the_cap_only_after_that_many_rounds(self):
        self.assertEqual(agent_help.STEPS, agent_help.cause('Unable to get response.', agent_help.ROUNDS))
        self.assertEqual(agent_help.UNKNOWN, agent_help.cause('Unable to get response.', 2))
        self.assertEqual(agent_help.BUSY, agent_help.cause('Overloaded', agent_help.ROUNDS))


class AdviceTest(unittest.TestCase):
    def test_each_cause_leads_to_what_is_missing(self):
        for why, over, fix, path in (
            (agent_help.SHORT, {'short_answers': True}, agent_help.FIX_LONGER, None),
            (agent_help.SHORT, {}, agent_help.FIX_STRONGER, None),
            (agent_help.STEPS, {}, agent_help.FIX_STRONGER, None),
            (agent_help.KEY, {}, None, '/config/integrations/integration/anthropic'),
            ('history', {}, None, agent_help.TERRAZZO_PATH),
            ('automations', {}, None, agent_help.AUTOMATIONS_PATH),
            ('devices', {}, None, agent_help.EXPOSE_PATH),
            ('devices', {'control': False}, agent_help.FIX_CONTROL, None),
        ):
            with self.subTest(why=why, over=over):
                found = agent_help.advice(why, setup(**over))
                self.assertEqual((fix, path), (found['fix'], found['path']))
                self.assertTrue(found['label'])

    def test_nothing_is_offered_that_is_already_so(self):
        for why, over in (
            ('history', {'home_tools': True}),
            ('devices', {'home_tools': True}),
            ('stronger_model', {'has_stronger': True}),
            (agent_help.UNKNOWN, {'stronger': None}),
            (agent_help.BUSY, {}),
        ):
            with self.subTest(why=why):
                self.assertIsNone(agent_help.advice(why, setup(**over)))

    def test_flags_a_short_limit_then_a_small_model_ahead(self):
        self.assertEqual(agent_help.FIX_LONGER, agent_help.ahead(setup(short_answers=True))['fix'])
        self.assertEqual(agent_help.FIX_STRONGER, agent_help.ahead(setup())['fix'])
        self.assertIsNone(agent_help.ahead(setup(has_stronger=True)))
        self.assertIsNone(agent_help.ahead(setup(stronger=None)))

    def test_only_an_administrator_is_offered_the_change(self):
        found = agent_help.advice('history', setup())
        self.assertEqual(found, agent_help.shown(found, True))
        other = agent_help.shown(found, False)
        self.assertIn('An administrator can do that', other['text'])
        self.assertEqual((None, None, None), (other['label'], other['fix'], other['path']))

    def test_the_agent_is_told_whether_the_person_can(self):
        self.assertIn('button', agent_help.explained('history', setup(), True)['who'])
        self.assertIn('Only an administrator', agent_help.explained('history', setup(), False)['who'])
        self.assertNotIn('who', agent_help.explained('other', setup(has_stronger=True), True))


class ToolsPromptTest(unittest.TestCase):
    def test_names_handing_over_only_when_it_can(self):
        self.assertIn('hand_over', agent_help.tools_prompt(True))
        self.assertNotIn('hand_over', agent_help.tools_prompt(False))
        self.assertIn('explain_limit', agent_help.tools_prompt(False))


if __name__ == '__main__':
    unittest.main()
