"""The setup flow's decisions (onboarding.py imports nothing from HA): what installing the Card
Designs add-on still needs, and an agent's AI tools with Terrazzo's turned on or off."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_onboarding',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/onboarding.py')
onboarding = importlib.util.module_from_spec(spec)
spec.loader.exec_module(onboarding)

API = 'terrazzo_dashboards'


class ChosenApisTest(unittest.TestCase):
    def chosen(self, apis, control):
        return onboarding.chosen_apis(apis, control, dashboards_api='terrazzo_dashboards',
                                      control_api='assist', control_apis=('assist', 'homeassistant'))

    def test_the_dashboard_tools_always_come_on(self):
        self.assertEqual({'terrazzo_dashboards': True}, self.chosen(None, False))

    def test_device_control_comes_on_only_when_asked_and_missing(self):
        self.assertEqual({'terrazzo_dashboards': True, 'assist': True}, self.chosen([], True))
        self.assertEqual({'terrazzo_dashboards': True}, self.chosen('assist', True))
        self.assertEqual({'terrazzo_dashboards': True}, self.chosen(['homeassistant'], True))


class StrongerModelTest(unittest.TestCase):
    def test_a_small_model_has_a_bigger_one_on_its_own_service(self):
        for integration, model, bigger in (
            ('anthropic', None, 'claude-opus-5-6'),
            ('anthropic', 'claude-haiku-5-5', 'claude-opus-5-6'),
            ('anthropic', 'claude-sonnet-5-6', None),
            ('openai_conversation', None, 'gpt-6.1-sol'),
            ('openai_conversation', 'gpt-4o-mini', 'gpt-6.1-sol'),
            ('openai_conversation', 'gpt-6.1-sol', None),
            ('google_generative_ai_conversation', 'models/gemini-3.1-flash-lite', 'models/gemini-3.8-flash'),
            ('google_generative_ai_conversation', 'models/gemini-3.8-flash', None),
            ('ollama', 'qwen3', None),
            ('open_router', None, None),
        ):
            with self.subTest(integration=integration, model=model):
                found = onboarding.stronger_model(integration, {'chat_model': model} if model else {})
                self.assertEqual(bigger, found and found[0])

    def test_its_twin_keeps_the_instructions_and_tools(self):
        before = {'recommended': True, 'llm_hass_api': ['assist', API], 'prompt': 'Hi'}
        self.assertEqual({'recommended': False, 'llm_hass_api': ['assist', API], 'prompt': 'Hi', 'max_tokens': 16_000,
                          'chat_model': 'claude-opus-5-6'}, onboarding.stronger_options('anthropic', before))


class LongerAnswersTest(unittest.TestCase):
    def test_a_new_agent_starts_short_where_the_limit_is_known(self):
        new = {'recommended': True, 'llm_hass_api': ['assist'], 'prompt': 'Hi'}
        for integration in ('anthropic', 'openai_conversation', 'google_generative_ai_conversation'):
            self.assertTrue(onboarding.short_answers(integration, new), integration)
        for integration in ('ollama', 'open_router'):
            self.assertFalse(onboarding.short_answers(integration, new), integration)

    def test_a_long_limit_is_never_lowered(self):
        for limit, short in ((3000, True), (15_999, True), (16_000, False), (64_000.0, False)):
            self.assertEqual(short, onboarding.short_answers('anthropic', {'max_tokens': limit}), limit)

    def test_a_model_that_cannot_write_so_much_is_left_alone(self):
        for integration, model, short in (
            ('openai_conversation', 'gpt-4', False),
            ('openai_conversation', 'gpt-4-turbo', False),
            ('openai_conversation', 'gpt-4o-mini', True),
            ('anthropic', 'claude-3-haiku-20240307', False),
            ('anthropic', 'claude-haiku-5-5', True),
            ('google_generative_ai_conversation', 'models/gemini-2.0-flash', False),
            ('google_generative_ai_conversation', 'models/gemini-2.5-flash', True),
        ):
            self.assertEqual(short, onboarding.short_answers(integration, {'chat_model': model}), model)

    def test_only_the_limit_changes_and_the_integration_still_picks_the_model(self):
        before = {'recommended': True, 'llm_hass_api': ['assist'], 'prompt': 'Hi'}
        self.assertEqual({**before, 'recommended': False, 'max_tokens': 16_000}, onboarding.longer_answers(before))
        self.assertTrue(before['recommended'])
        self.assertFalse(onboarding.short_answers('anthropic', onboarding.longer_answers(before)))


class RepositoryTest(unittest.TestCase):
    def test_added_once_whatever_its_spelling(self):
        self.assertTrue(onboarding.needs_repository([]))
        self.assertTrue(onboarding.needs_repository(None))
        self.assertTrue(onboarding.needs_repository([{'source': 'core'}, {'source': 'local'}]))
        for spelling in ('https://github.com/yschimke/homeassistant-remotecompose',
                         'https://github.com/yschimke/homeassistant-remotecompose/',
                         'https://GitHub.com/yschimke/homeassistant-remotecompose.git'):
            self.assertFalse(onboarding.needs_repository([{'source': 'core'}, {'source': spelling}]), spelling)

    def test_another_fork_is_not_this_repository(self):
        self.assertTrue(onboarding.needs_repository(
            [{'source': 'https://github.com/someone/homeassistant-remotecompose'}]))


class InstallStepsTest(unittest.TestCase):
    def test_what_is_left_to_do(self):
        self.assertEqual(['install', 'start'], onboarding.install_steps(None))
        self.assertEqual(['install', 'start'], onboarding.install_steps({'slug': 'x_card_designs', 'installed': False}))
        self.assertEqual(['start'], onboarding.install_steps({'installed': True, 'state': 'stopped'}))
        self.assertEqual(['start'], onboarding.install_steps({'installed': True, 'state': 'error'}))
        self.assertEqual([], onboarding.install_steps({'installed': True, 'state': 'started'}))


class ApisTest(unittest.TestCase):
    def test_turning_on_keeps_the_others_and_adds_once(self):
        self.assertEqual([API], onboarding.apis_with(None, API, True))
        self.assertEqual(['assist', API], onboarding.apis_with('assist', API, True))
        self.assertEqual(['assist', API], onboarding.apis_with(['assist', API], API, True))
        self.assertEqual(['assist', 'music', API], onboarding.apis_with(['assist', API, 'music'], API, True))

    def test_turning_off_removes_only_it(self):
        self.assertEqual([], onboarding.apis_with(None, API, False))
        self.assertEqual([], onboarding.apis_with(API, API, False))
        self.assertEqual(['assist'], onboarding.apis_with(['assist', API], API, False))

    def test_has_api(self):
        self.assertFalse(onboarding.has_api(None, API))
        self.assertFalse(onboarding.has_api(['assist'], API))
        self.assertFalse(onboarding.has_api({'odd': API}, API))
        self.assertTrue(onboarding.has_api(API, API))
        self.assertTrue(onboarding.has_api(('assist', API), API))


class OlderTest(unittest.TestCase):
    def test_only_an_older_plain_version_is_updated(self):
        self.assertTrue(onboarding.older('0.1.110', '0.1.111'))
        self.assertTrue(onboarding.older('0.1.9', '0.1.10'))
        self.assertTrue(onboarding.older('0.9', '0.10.0'))
        self.assertFalse(onboarding.older('0.1.111', '0.1.111'))
        self.assertFalse(onboarding.older('0.1.112', '0.1.111'))

    def test_unknown_versions_are_left_alone(self):
        for installed, wanted in (('dev', '0.1.111'), ('0.1.110', 'dev'), (None, '0.1.111'),
                                  ('0.1.110', ''), ('0.1.110-beta', '0.1.111')):
            self.assertFalse(onboarding.older(installed, wanted), (installed, wanted))
        self.assertTrue(onboarding.older('v0.1.110', '0.1.111'))


if __name__ == '__main__':
    unittest.main()
