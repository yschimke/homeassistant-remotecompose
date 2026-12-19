"""The private design server's routing rules, driven with plain data (design_route.py imports
nothing from HA)."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_design_route',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/design_route.py')
route = importlib.util.module_from_spec(spec)
spec.loader.exec_module(route)


class FindAddonTest(unittest.TestCase):
    def test_a_repository_or_local_install_is_found_and_a_started_one_wins(self):
        addons = [
            {'slug': 'core_mosquitto', 'state': 'started'},
            {'slug': 'local_card_designs', 'state': 'stopped'},
            {'slug': 'a1b2c3d4_card_designs', 'state': 'started'},
        ]
        self.assertEqual('a1b2c3d4_card_designs', route.find_addon(addons)['slug'])

    def test_none_without_it(self):
        self.assertIsNone(route.find_addon([{'slug': 'a1b2c3d4_card_designs_extra'}]))
        self.assertIsNone(route.find_addon([]))


class AppPathTest(unittest.TestCase):
    def test_the_app_api_passes(self):
        for path in ('designs/v1/manifest.json', '/designs/v1/blobs/ab.rc', 'api/cards/resolve',
                     'api/studio/open', 'api/my/designs'):
            self.assertIsNotNone(route.app_path(path), path)

    def test_ui_builder_pages_and_escapes_are_refused(self):
        for path in ('', 'ui-builder/designs', 'api/ui-builder/v1/identity', 'studio/abc', 'my',
                     'designs', 'designs/v1/../../ui-builder/x', 'api/my/..%2f', 'api/my\\x',
                     'api/mystery'):
            self.assertIsNone(route.app_path(path), path)


class PagePathTest(unittest.TestCase):
    def test_design_pages_open_and_nothing_else(self):
        self.assertEqual('ui-builder/card-x', route.page_path('/ui-builder/card-x'))
        self.assertEqual('studio/abc', route.page_path('/studio/abc'))
        self.assertEqual('my', route.page_path('/my'))
        for path in ('/api/ui-builder/v1/identity', '/', '/designs/v1/manifest.json',
                     '/ui-builder/../api/x', '/ui-builder/x?token=t', '//evil.example/ui-builder/x'):
            self.assertIsNone(route.page_path(path), path)


class PageUrlTest(unittest.TestCase):
    # What the Supervisor's `GET /addons/<slug>/info` answers for this add-on: config.yaml sets
    # `ingress_entry: /designs` (the panel opens the design server's front page), so its
    # `ingress_url` is the root, a slash, then that entry.
    INFO = {
        'ingress_entry': '/api/hassio_ingress/Tok_en-123',
        'ingress_url': '/api/hassio_ingress/Tok_en-123//designs',
    }

    def test_a_page_opens_under_the_ingress_root_not_the_panels_entry_page(self):
        self.assertEqual('/api/hassio_ingress/Tok_en-123',
                         route.ingress_root(self.INFO))
        self.assertEqual('/api/hassio_ingress/Tok_en-123/ui-builder/card-x',
                         route.page_url(self.INFO, route.page_path('/ui-builder/card-x')))
        self.assertEqual('/api/hassio_ingress/Tok_en-123/studio/abc',
                         route.page_url(self.INFO, route.page_path('/studio/abc')))

    def test_the_root_comes_from_ingress_url_when_ingress_entry_is_missing(self):
        for url in ('/api/hassio_ingress/Tok_en-123//designs',
                    '/api/hassio_ingress/Tok_en-123/',
                    '/api/hassio_ingress/Tok_en-123'):
            self.assertEqual('/api/hassio_ingress/Tok_en-123/my',
                             route.page_url({'ingress_url': url}, 'my'), url)

    def test_no_ingress_no_page(self):
        for info in ({}, {'ingress_entry': None, 'ingress_url': None},
                     {'ingress_url': 'https://evil.example/api/hassio_ingress/t/'},
                     {'ingress_entry': '/api/hassio_ingress/'}):
            self.assertIsNone(route.page_url(info, 'my'), info)


class HeadersTest(unittest.TestCase):
    def test_the_apps_token_goes_on_and_identity_is_ours_to_set(self):
        sent = {'Authorization': 'Bearer t', 'Accept': 'application/json', 'Cookie': 'x=y',
                'X-Remote-User-Name': 'someone-else', 'X-Ingress-Path': '/elsewhere'}
        headers = route.upstream_headers(sent, 'yuri', 'home.example')
        self.assertEqual('Bearer t', headers['Authorization'])
        self.assertEqual('yuri', headers['X-Remote-User-Name'])
        self.assertEqual(route.DESIGNS_URL, headers['X-Ingress-Path'])
        self.assertEqual('home.example', headers['X-Forwarded-Host'])
        self.assertNotIn('Cookie', headers)
        self.assertNotIn('X-Remote-User-Name', route.upstream_headers(sent, None, 'h'))

    def test_only_the_responses_own_headers_come_back(self):
        self.assertEqual(
            {'Content-Type': 'application/json', 'ETag': '"1"'},
            route.downstream_headers({'Content-Type': 'application/json', 'ETag': '"1"',
                                      'Set-Cookie': 'a=b', 'Server': 'nginx'}))


class IngressRequestTest(unittest.TestCase):
    INFO = {'slug': 'local_card_designs', 'ingress_entry': '/api/hassio_ingress/Tok_en-1',
            'ingress_url': '/api/hassio_ingress/Tok_en-1/designs'}

    def test_an_agent_call_goes_through_the_supervisor_ingress_with_only_the_session(self):
        path, headers = route.ingress_request(self.INFO, 'sess', '/api/my/designs')
        self.assertEqual(path, '/ingress/Tok_en-1/api/my/designs')
        self.assertEqual(headers['Cookie'], 'ingress_session=sess')
        # Who the person is, the Supervisor's gateway says: never this call, and no token goes.
        self.assertNotIn('X-Remote-User-Name', headers)
        self.assertNotIn('Authorization', headers)

    def test_only_the_app_api_and_only_with_ingress(self):
        self.assertIsNone(route.ingress_request(self.INFO, 'sess', 'ui-builder/door'))
        self.assertIsNone(route.ingress_request(self.INFO, 'sess', 'api/my/../../x'))
        self.assertIsNone(route.ingress_request({'slug': 'x'}, 'sess', 'api/my/studio'))
        self.assertIsNone(route.ingress_request(self.INFO, '', 'api/my/studio'))
        self.assertEqual(route.ingress_token({'ingress_url': '/api/hassio_ingress/abc/'}), 'abc')
        self.assertIsNone(route.ingress_token({'ingress_entry': '/api/hassio_ingress/a%2Fb'}))


class RequiresAdminTest(unittest.TestCase):
    def test_admin_paths_and_mutations_require_admin(self):
        self.assertTrue(route.requires_admin('api/my/device-token', 'POST'))
        self.assertTrue(route.requires_admin('api/my/designs', 'GET'))
        self.assertTrue(route.requires_admin('api/studio/draft', 'POST'))
        self.assertTrue(route.requires_admin('designs/v1/index.json', 'DELETE'))

    def test_library_reads_and_card_resolve_allow_signed_in_users(self):
        self.assertFalse(route.requires_admin('designs/v1/index.json', 'GET'))
        self.assertFalse(route.requires_admin('designs/v1/index.json', 'HEAD'))
        self.assertFalse(route.requires_admin('api/cards/resolve', 'POST'))


if __name__ == '__main__':
    unittest.main()
