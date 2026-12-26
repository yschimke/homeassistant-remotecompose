"""The updater installs only a whole, matching release, and restarts Home Assistant once for it."""
import hashlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import zipfile

import aiohttp
from aiohttp import web
from aiohttp.test_utils import TestServer

from updater import Updater


def archive(version, manifest='manifest.json'):
    data = io.BytesIO()
    with zipfile.ZipFile(data, 'w') as bundle:
        bundle.writestr(manifest, version)
        bundle.writestr('frontend/panel.js', version)
        bundle.writestr('../escaped.txt', 'outside')
    return data.getvalue()


class UpdaterTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.archive = archive('1.0.0')
        self.sums = None
        self.restarts = []
        self.restart_status = 200
        self.states = []  # What Home Assistant answers before RUNNING.

        async def handle(request):
            if request.path == '/releases/SHA256SUMS-home-assistant.txt':
                return web.Response(text=self.sums or
                                    f'{"0" * 64}  terrazzo-home-assistant.zip\n'
                                    f'{hashlib.sha256(self.archive).hexdigest()}  terrazzo.zip\n')
            if request.path == '/releases/terrazzo.zip':
                return web.Response(body=self.archive)
            if request.path == '/api/config':
                return web.json_response({'state': self.states.pop(0) if self.states else 'RUNNING'})
            self.restarts.append((request.path, request.headers['Authorization']))
            return web.Response(status=self.restart_status)

        app = web.Application()
        app.router.add_route('*', '/{path:.*}', handle)
        self.server = TestServer(app)
        await self.server.start_server()
        self.addAsyncCleanup(self.server.close)
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        (root / 'token').write_text('fixture-token')
        self.components = root / 'custom_components'
        self.components.mkdir()
        base = str(self.server.make_url(''))
        self.updater = Updater(self.components, root / 'token', base, base.rstrip('/') + '/releases')
        self.session = aiohttp.ClientSession()
        self.addAsyncCleanup(self.session.close)

    def version(self):
        return (self.components / 'terrazzo/manifest.json').read_text()

    async def test_installs_a_release_and_restarts_once(self):
        self.assertTrue(await self.updater.check(self.session))
        self.assertEqual(self.version(), '1.0.0')
        self.assertEqual(self.restarts, [('/api/services/homeassistant/restart', 'Bearer fixture-token')])
        self.assertFalse(await self.updater.check(self.session))
        self.assertEqual(len(self.restarts), 1)
        self.assertEqual(list(self.components.parent.rglob('escaped.txt')),
                         [self.components / 'terrazzo/escaped.txt'])

    async def test_replaces_the_previous_release(self):
        await self.updater.check(self.session)
        (self.components / 'terrazzo/removed-since.py').touch()
        self.archive = archive('1.1.0')
        self.assertTrue(await self.updater.check(self.session))
        self.assertEqual(self.version(), '1.1.0')
        self.assertFalse((self.components / 'terrazzo/removed-since.py').exists())

    async def test_keeps_the_installed_release_when_the_new_one_is_not_whole(self):
        await self.updater.check(self.session)
        for data, sums in [(archive('1.1.0'), f'{"1" * 64}  terrazzo.zip\n'),
                           (archive('1.1.0'), 'no terrazzo here\n'),
                           (archive('1.1.0', manifest='other.json'), None)]:
            self.archive, self.sums = data, sums
            with self.assertRaises(RuntimeError):
                await self.updater.check(self.session)
            self.assertEqual(self.version(), '1.0.0')
        self.assertEqual(len(self.restarts), 1)

    async def test_asks_again_for_a_restart_that_was_refused(self):
        self.restart_status = 503
        with self.assertRaises(aiohttp.ClientResponseError):
            await self.updater.check(self.session)
        self.restart_status = 200
        self.assertTrue(await self.updater.check(self.session))
        self.assertEqual(len(self.restarts), 2)

    async def test_waits_for_home_assistant_to_start_before_asking(self):
        self.states = ['NOT_RUNNING', 'STARTING']
        with mock.patch('updater.START_POLL_SECONDS', 0):
            self.assertTrue(await self.updater.check(self.session))
        self.assertEqual((self.states, len(self.restarts)), ([], 1))

    async def test_keeps_the_restart_due_when_home_assistant_never_starts(self):
        self.states = ['NOT_RUNNING'] * 2
        with mock.patch('updater.START_POLL_SECONDS', 0), mock.patch('updater.START_POLLS', 2):
            with self.assertRaises(RuntimeError):
                await self.updater.check(self.session)
        self.assertEqual(self.restarts, [])
        self.assertTrue(await self.updater.check(self.session))
        self.assertEqual(len(self.restarts), 1)

    async def test_finishes_a_restart_while_releases_cannot_be_reached(self):
        self.restart_status = 503
        with self.assertRaises(aiohttp.ClientResponseError):
            await self.updater.check(self.session)
        self.restart_status = 200
        self.sums = 'an outage page'
        with self.assertRaises(RuntimeError):
            await self.updater.check(self.session)
        self.assertEqual(len(self.restarts), 2)
        self.assertFalse(self.updater.restart_due.exists())


if __name__ == '__main__':
    unittest.main()
