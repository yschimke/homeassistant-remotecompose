"""Only a wall display's design requests reach the design server, and never the guest's token."""
import unittest

from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from design_proxy import create_app

BLOB = '/designs/v1/blobs/' + 'a' * 64 + '.rc'


class DesignProxyTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.calls = []

        async def upstream(request):
            self.calls.append((request.method, request.path_qs, dict(request.headers), await request.read()))
            if request.path.endswith('gone.ttf'):
                raise web.HTTPNotFound()
            return web.Response(body=b'design', headers={'ETag': '"a"', 'X-Glyphs': '3', 'Set-Cookie': 'a=b'})

        app = web.Application()
        app.router.add_route('*', '/{path:.*}', upstream)
        self.upstream = TestServer(app)
        await self.upstream.start_server()
        self.client = TestClient(TestServer(create_app(str(self.upstream.make_url('')).rstrip('/'))))
        await self.client.start_server()
        self.addAsyncCleanup(self.upstream.close)
        self.addAsyncCleanup(self.client.close)

    async def test_design_requests_pass_without_the_token(self):
        guest = {'Authorization': 'Bearer guest-fixture', 'Cookie': 'a=b'}
        for path in (BLOB, '/designs/v1/fonts/fonts.json', '/designs/v1/fonts/Roboto-Regular.ttf',
                     '/designs/v1/fonts/glyphs?family=roboto&size=20&chars=%C3%A9'):
            response = await self.client.get(path, headers=guest)
            self.assertEqual((response.status, await response.read()), (200, b'design'))
            self.assertEqual(response.headers['X-Glyphs'], '3')
            self.assertNotIn('Set-Cookie', response.headers)
            self.assertEqual(self.calls[-1][1], path)
        response = await self.client.post('/api/cards/resolve', json={'card': {}}, headers=guest)
        self.assertEqual(response.status, 200)
        self.assertEqual(self.calls[-1][3], b'{"card": {}}')
        for call in self.calls:
            self.assertFalse({'Authorization', 'Cookie'} & set(call[2]), call)

    async def test_a_missing_design_stays_missing(self):
        self.assertEqual((await self.client.get('/designs/v1/fonts/gone.ttf')).status, 404)

    async def test_nothing_else_is_reachable(self):
        for method, path in (('GET', '/'), ('GET', '/api/cards/resolve'), ('POST', BLOB), ('GET', '/api/my/designs'),
                             ('POST', '/api/my/designs'), ('GET', '/designs/v1/manifest.json'),
                             ('GET', '/designs/v1/fonts/../../../api/my/designs'),
                             ('GET', '/designs/v1/fonts/%2e%2e%2f%2e%2e%2fmy.json')):
            self.assertEqual((await self.client.request(method, path)).status, 404, path)
        self.assertEqual((await self.client.post('/api/cards/resolve', data=b'x' * 300_000)).status, 413)
        self.assertEqual(self.calls, [])


if __name__ == '__main__':
    unittest.main()
