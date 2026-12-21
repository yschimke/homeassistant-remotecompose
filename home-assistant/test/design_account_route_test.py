"""The linked design account's rules, driven with plain data (design_account_route.py imports
nothing from HA)."""
import asyncio
import base64
import hashlib
import importlib.util
import json
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'terrazzo_design_account_route',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/design_account_route.py')
route = importlib.util.module_from_spec(spec)
spec.loader.exec_module(route)

SHA = 'a' * 64
OTHER = 'b' * 64


def token(payload, signature='c2lnbmF0dXJl'):
    encoded = base64.urlsafe_b64encode(payload.encode()).decode().rstrip('=')
    return f'{encoded}.{signature}'


def design(sha=SHA, size=10, design_id='user:garage-door-yschimke-2', **extra):
    entry = {'cardType': 'button', 'sha256': sha, 'bytes': size}
    if design_id is not None:
        entry['designId'] = design_id
    return {'entry': entry, **extra}


class UpstreamTest(unittest.TestCase):
    def test_the_upstream_is_fixed_and_https(self):
        self.assertEqual('https://ha.coo.ee', route.UPSTREAM)
        self.assertTrue(route.UPSTREAM_DESIGNS.startswith('https://ha.coo.ee/'))
        self.assertEqual('https://ha.coo.ee/designs/v1/blobs/' + SHA + '.rc',
                         route.UPSTREAM_BLOB.format(sha=SHA))

    def test_the_proxy_is_not_under_the_add_ons_route(self):
        # `/api/terrazzo/designs/{path:.*}` would swallow it.
        self.assertFalse(route.ACCOUNT_DESIGNS_URL.startswith('/api/terrazzo/designs/'))


class TokenTest(unittest.TestCase):
    def test_a_device_tokens_login_and_expiry_are_read(self):
        self.assertEqual(('yschimke', 1893456000000),
                         route.token_claims(token('device|yschimke|1893456000000')))

    def test_anything_else_is_refused(self):
        for bad in ('', 'x' * 5000, 'no-dot', token('session|yschimke|1'),
                    token('device|yschimke'), token('device||1'), token('device|a b|1'),
                    token('device|yschimke|soon'), token('device|yschimke|1', 'sig\nnature'),
                    'ab.cd\r\nX-Injected: 1', None, 42):
            with self.assertRaises(route.BadToken, msg=repr(bad)):
                route.token_claims(bad)

    def test_the_status_never_carries_the_token(self):
        held = token('device|yschimke|1')
        answer = route.status({'token': held, 'login': 'yschimke', 'expires_at': 1}, False, True)
        self.assertNotIn(held, json.dumps(answer))
        self.assertEqual(route.fingerprint(held), answer['fingerprint'])
        # As the app computes it (DesignAccountLinkTest.kt).
        self.assertEqual('ba7816bf8f01cfea', route.fingerprint('abc'))
        self.assertTrue(answer['linked'])
        self.assertEqual({'linked': False, 'server': 'https://ha.coo.ee', 'can_link': False},
                         route.status(None, False, False))


class EntriesTest(unittest.TestCase):
    def test_only_user_designs_with_a_valid_blob_are_served(self):
        entries = route.account_entries([
            design(),
            design(sha='not-a-sha'),
            design(sha=OTHER, design_id='library:button'),
            design(sha=OTHER, size=0),
            design(sha=OTHER, size=route.MAX_BLOB_BYTES + 1),
            design(sha=OTHER, size=True),
            {'entry': 'nope'},
            'nope',
        ])
        self.assertEqual([SHA], [entry['sha256'] for entry in entries])

    def test_an_entry_from_before_design_ids_gets_its_user_id(self):
        entries = route.account_entries([design(design_id=None, sourceDesignId='garage')])
        self.assertEqual('user:garage', entries[0]['designId'])

    def test_a_listing_that_isnt_one_is_refused(self):
        for bad in ({}, 'x', [design()] * (route.MAX_DESIGNS + 1)):
            with self.assertRaises(ValueError):
                route.account_entries(bad)


class ManifestTest(unittest.TestCase):
    def test_it_is_what_the_client_reads(self):
        entries = route.account_entries([design()])
        body, etag = route.manifest(entries, 1_000)
        manifest = json.loads(body)
        self.assertEqual(1, manifest['schema'])
        self.assertEqual(1_000, manifest['serial'])
        self.assertEqual(1_000 + route.MANIFEST_TTL_SECONDS * 1000, manifest['expiresAtEpochMs'])
        self.assertEqual(entries, manifest['designs'])
        # Refreshed often, so a UI Builder edit reaches the client; valid for much longer.
        self.assertEqual(route.MANIFEST_REFRESH_SECONDS, manifest['ttlSeconds'])
        self.assertLess(route.MANIFEST_REFRESH_SECONDS, route.MANIFEST_TTL_SECONDS)
        self.assertNotIn('signature', manifest)
        self.assertTrue(etag.startswith('"') and etag.endswith('"'))

    def test_a_304_is_only_answered_while_the_revalidated_copy_is_unexpired(self):
        entries = route.account_entries([design()])
        window = route.ETAG_WINDOW_SECONDS * 1000
        self.assertLessEqual(route.ETAG_WINDOW_SECONDS, route.MANIFEST_TTL_SECONDS)
        # Fetched anywhere in a window, revalidated anywhere later in it: same ETag (a 304), and
        # the copy the client holds is still good then.
        for fetched in (0, 1, window // 2, window - 1):
            body, etag = route.manifest(entries, fetched)
            expires = json.loads(body)['expiresAtEpochMs']
            for later in range(fetched, window, max(1, window // 7)):
                self.assertEqual(etag, route.manifest(entries, later)[1])
                self.assertGreater(expires, later)
            # The next window answers a fresh body, with a renewed expiry.
            self.assertNotEqual(etag, route.manifest(entries, window)[1])
        # Revalidating a copy at its own expiry never gets a 304 for it.
        body, etag = route.manifest(entries, 0)
        expires = json.loads(body)['expiresAtEpochMs']
        self.assertNotEqual(etag, route.manifest(entries, expires)[1])

    def test_the_expiry_tolerates_a_client_clock_ahead_of_home_assistants(self):
        body, _ = route.manifest(route.account_entries([design()]), 0)
        self.assertGreaterEqual(json.loads(body)['expiresAtEpochMs'], 12 * 60 * 60 * 1000)

    def test_the_etag_follows_the_designs(self):
        entries = route.account_entries([design()])
        self.assertEqual(route.manifest(entries, 1)[1], route.manifest(entries, 2)[1])
        changed = route.account_entries([design(sha=OTHER)])
        self.assertNotEqual(route.manifest(entries, 1)[1], route.manifest(changed, 1)[1])

    def test_refusals_are_forwarded_and_affect_etag(self):
        item = design()
        item['refusal'] = {'revision': 4, 'message': 'bad binding', 'atEpochMs': 123}
        entries = route.account_entries([item])
        refusals = route.account_refusals([item])
        self.assertEqual({'user:garage-door-yschimke-2': 'r4: bad binding'}, refusals)
        plain_body, plain_etag = route.manifest(entries, 1)
        ref_body, ref_etag = route.manifest(entries, 1, refusals=refusals)
        self.assertNotIn('refusals', json.loads(plain_body))
        self.assertEqual(
            {'user:garage-door-yschimke-2': 'r4: bad binding'},
            json.loads(ref_body)['refusals'],
        )
        self.assertNotEqual(plain_etag, ref_etag)


class BlobTest(unittest.TestCase):
    def test_only_a_sha_named_blob_passes(self):
        self.assertEqual(SHA, route.blob_sha(SHA + '.rc'))
        for bad in ('', SHA, SHA + '.rc/', '../' + SHA + '.rc', SHA.upper() + '.rc',
                    SHA[:-1] + '.rc', SHA + '.rc?x=1', '%2e%2e/' + SHA + '.rc', None):
            self.assertIsNone(route.blob_sha(bad), repr(bad))

    def test_only_the_accounts_blobs_are_fetched_and_they_must_hash(self):
        data = b'remote compose'
        sha = hashlib.sha256(data).hexdigest()
        entries = route.account_entries([design(sha=sha, size=len(data))])
        entry = route.blob_entry(entries, sha)
        self.assertIsNotNone(entry)
        self.assertIsNone(route.blob_entry(entries, OTHER))
        self.assertTrue(route.blob_ok(entry, data))
        self.assertFalse(route.blob_ok(entry, data + b'!'))
        self.assertFalse(route.blob_ok(entry, b'x' * len(data)))


class AccountCacheTest(unittest.TestCase):
    def test_a_fetch_begun_under_the_old_link_never_serves_after_a_relink(self):
        async def run():
            cache = route.AccountCache({'token': 'old'})
            release = asyncio.Event()
            asked = []

            async def fetch(token):
                asked.append(token)
                if token == 'old':
                    await release.wait()
                    return ['old designs']
                return ['new designs']

            pending = asyncio.ensure_future(cache.entries(fetch, now=0))
            await asyncio.sleep(0)  # The old fetch is in flight.
            cache.relink({'token': 'new'})
            release.set()
            # The in-flight request gets the new account's designs, asked with the new token.
            self.assertEqual(['new designs'], await pending)
            self.assertEqual(['old', 'new'], asked)
            # And only the new account's are kept.
            self.assertEqual(['new designs'], await cache.entries(fetch, now=1))
            self.assertEqual(['old', 'new'], asked, 'served from the cache')

        asyncio.run(run())

    def test_a_refusal_of_the_old_token_doesnt_mark_the_new_link_refused(self):
        async def run():
            cache = route.AccountCache({'token': 'old'})
            release = asyncio.Event()

            async def fetch(token):
                if token == 'old':
                    await release.wait()
                    raise route.Rejected('refused')
                return ['new designs']

            pending = asyncio.ensure_future(cache.entries(fetch, now=0))
            await asyncio.sleep(0)
            cache.relink({'token': 'new'})
            release.set()
            self.assertEqual(['new designs'], await pending)
            self.assertFalse(cache.rejected)

        asyncio.run(run())

    def test_unlinked_refused_and_expired(self):
        async def run():
            cache = route.AccountCache(None)
            with self.assertRaises(route.Rejected):
                await cache.entries(None, now=0)
            cache.relink({'token': 't'})
            calls = []

            async def refuse(token):
                calls.append(token)
                raise route.Rejected('refused')

            with self.assertRaises(route.Rejected):
                await cache.entries(refuse, now=0)
            self.assertTrue(cache.rejected)

            async def ok(token):
                calls.append(token)
                return ['designs']

            self.assertEqual(['designs'], await cache.entries(ok, now=0))
            self.assertFalse(cache.rejected)
            await cache.entries(ok, now=route.LIST_FOR_SECONDS - 1)
            self.assertEqual(2, len(calls), 'kept for a minute')
            await cache.entries(ok, now=route.LIST_FOR_SECONDS + 1)
            self.assertEqual(3, len(calls), 'then asked again')

        asyncio.run(run())


if __name__ == '__main__':
    unittest.main()
