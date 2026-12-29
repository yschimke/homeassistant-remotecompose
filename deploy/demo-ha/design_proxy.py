"""The demo Home Assistant's card design server: ha.coo.ee's, and nothing else on the internet.

Home Assistant has no internet access here, and Terrazzo's wall display API asks a design server to
draw each card (docs/architecture/wall-display-api.md). This passes on those few requests, without
the guest's token.
"""
import asyncio
import os
import re

import aiohttp
from aiohttp import web

DESIGNS = 'https://ha.coo.ee'
READS = re.compile(r'/designs/v1/(?:blobs/[0-9a-f]{64}\.rc|fonts/(?:glyphs|[A-Za-z0-9_-]+\.(?:json|ttf|otf|woff2?)))')
RESOLVE = '/api/cards/resolve'
MAX_REQUEST = 256 * 2**10
MAX_ANSWER = 8 * 2**20
# At once, whoever is looking: the rest wait their turn.
PARALLEL = 8


def create_app(designs=DESIGNS):
    gate = asyncio.Semaphore(PARALLEL)
    session = web.AppKey('session', aiohttp.ClientSession)

    async def lifecycle(app):
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=25)) as app[session]:
            yield

    async def forward(request):
        if request.path == '/healthz':
            return web.json_response({'status': 'ok'})
        read = request.method == 'GET' and READS.fullmatch(request.path)
        if not read and (request.method, request.path) != ('POST', RESOLVE):
            raise web.HTTPNotFound()
        headers = {} if read else {'Content-Type': 'application/json'}
        if etag := request.headers.get('If-None-Match'):
            headers['If-None-Match'] = etag
        body = None if read else await request.read()
        try:
            async with gate, request.app[session].request(
                    request.method, designs + request.path_qs, data=body, headers=headers,
                    allow_redirects=False) as answer:
                data = bytearray()
                async for chunk in answer.content.iter_chunked(2**16):
                    data += chunk
                    if len(data) > MAX_ANSWER:
                        raise web.HTTPBadGateway()
                kept = {name: answer.headers[name] for name in ('Content-Type', 'ETag', 'X-Glyphs') if name in answer.headers}
                return web.Response(status=answer.status, body=bytes(data) or None, headers=kept)
        except (aiohttp.ClientError, asyncio.TimeoutError):
            raise web.HTTPBadGateway() from None

    app = web.Application(client_max_size=MAX_REQUEST)
    app.router.add_route('*', '/{path:.*}', forward)
    app.cleanup_ctx.append(lifecycle)
    return app


if __name__ == '__main__':
    web.run_app(create_app(os.environ.get('DESIGNS_URL', DESIGNS)), host='0.0.0.0', port=8080, access_log=None)
