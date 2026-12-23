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
