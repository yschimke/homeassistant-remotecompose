"""Keeps the demo Home Assistant on Terrazzo's latest release.

Home Assistant itself has no internet access, so it can't use its Marketplace. This does the
Marketplace's work from outside: it downloads the release's `terrazzo.zip`, checks it against the
release's checksums, unpacks it into the `custom_components` volume and restarts Home Assistant.
The checksum of what is installed is its version: no GitHub API, so no rate limit or token.
"""
import argparse
import asyncio
import hashlib
import io
import os
from pathlib import Path
import shutil
import zipfile

import aiohttp

RELEASES = 'https://github.com/yschimke/homeassistant-remotecompose/releases/latest/download'
SUMS = 'SHA256SUMS-home-assistant.txt'
ARCHIVE = 'terrazzo.zip'
CHECK_SECONDS = 60 * 60
RETRY_SECONDS = 60
START_POLLS = 100
START_POLL_SECONDS = 3
MAX_DOWNLOAD = 64 * 2**20
MAX_UNPACKED = 256 * 2**20


class Updater:
    def __init__(self, components, token_file, ha_url, releases=RELEASES):
        self.components = Path(components)
        self.token_file = Path(token_file)
        self.ha_url = ha_url.rstrip('/')
        self.releases = releases.rstrip('/')
        # Kept beside the integration, in a directory without a manifest, which Home Assistant skips.
        self.work = self.components / '.terrazzo-updater'
        self.installed = self.work / 'installed.sha256'
        self.restart_due = self.work / 'restart-due'

    async def download(self, session, name, limit):
        async with session.get(f'{self.releases}/{name}') as response:
            response.raise_for_status()
            data = bytearray()
            async for chunk in response.content.iter_chunked(2**16):
                data += chunk
                if len(data) > limit:
                    raise RuntimeError(f'{name} is larger than expected')
            return bytes(data)

    async def latest_checksum(self, session):
        for line in (await self.download(session, SUMS, 2**16)).decode().splitlines():
            digest, _, name = line.partition('  ')
            if name == ARCHIVE:
                return digest
        raise RuntimeError(f'{SUMS} does not list {ARCHIVE}')

    def install(self, archive, digest):
        if hashlib.sha256(archive).hexdigest() != digest:
            # Also when a release came out between the two downloads: the next check settles it.
            raise RuntimeError(f'{ARCHIVE} does not match {SUMS}')
        new, old, live = self.work / 'new', self.work / 'old', self.components / 'terrazzo'
        for leftover in (new, old):
            shutil.rmtree(leftover, ignore_errors=True)
        with zipfile.ZipFile(io.BytesIO(archive)) as bundle:
            if sum(member.file_size for member in bundle.infolist()) > MAX_UNPACKED:
                raise RuntimeError(f'{ARCHIVE} unpacks to more than expected')
            bundle.extractall(new)  # Drops `..` and absolute paths.
        if not (new / 'manifest.json').is_file():
            raise RuntimeError(f'{ARCHIVE} has no manifest.json')
        # Before the swap, so that stopping anywhere from here on still ends in a restart.
        self.restart_due.touch()
        if live.exists():
            live.rename(old)
        new.rename(live)
        self.installed.write_text(digest)
        shutil.rmtree(old, ignore_errors=True)

    async def wait_until_running(self, session, headers):
        # Home Assistant answers before it has started, and then accepts a restart but ignores it.
        for _ in range(START_POLLS):
            try:
                async with session.get(self.ha_url + '/api/config', headers=headers) as response:
                    if response.status == 200 and (await response.json())['state'] == 'RUNNING':
                        return
            except aiohttp.ClientError:
                pass
            await asyncio.sleep(START_POLL_SECONDS)
        raise RuntimeError('Home Assistant has not finished starting')

    async def restart_home_assistant(self, session):
        headers = {'Authorization': 'Bearer ' + self.token_file.read_text().strip()}
        await self.wait_until_running(session, headers)
        try:
            async with session.post(self.ha_url + '/api/services/homeassistant/restart',
                                    json={}, headers=headers) as response:
                response.raise_for_status()
        except (aiohttp.ServerDisconnectedError, aiohttp.ClientOSError) as error:
            if isinstance(error, aiohttp.ClientConnectorError):
                raise  # Not up yet, so it wasn't asked.
        self.restart_due.unlink()

    async def check(self, session):
        """Installs a release that isn't installed yet. Returns whether it changed anything."""
        self.work.mkdir(exist_ok=True)
        # An install whose restart failed: finish it first, which needs no download.
        restarted = self.restart_due.exists()
        if restarted:
            await self.restart_home_assistant(session)
        digest = await self.latest_checksum(session)
        current = self.installed.read_text() if self.installed.exists() else ''
        if digest != current or not (self.components / 'terrazzo' / 'manifest.json').is_file():
            self.install(await self.download(session, ARCHIVE, MAX_DOWNLOAD), digest)
        if not self.restart_due.exists():
            return restarted
        await self.restart_home_assistant(session)
        return True

    async def run(self, once=False):
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=300)) as session:
            while True:
                delay = CHECK_SECONDS
                try:
                    changed = await self.check(session)
                    if changed or once:
                        print('Installed the latest Terrazzo release and restarted Home Assistant.'
                              if changed else 'Terrazzo is up to date.', flush=True)
                except (aiohttp.ClientError, asyncio.TimeoutError, OSError, RuntimeError,
                        zipfile.BadZipFile) as error:
                    if once:
                        raise
                    # Never the response or the token; the installed release keeps running.
                    print(f'Update failed, trying again: {type(error).__name__}', flush=True)
                    delay = RETRY_SECONDS
                if once:
                    return
                await asyncio.sleep(delay)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--once', action='store_true', help='check once, and fail if that fails')
    updater = Updater('/custom_components', '/run/secrets/ha_token',
                      os.environ.get('HA_URL', 'http://homeassistant:8123'),
                      os.environ.get('TERRAZZO_RELEASES', RELEASES))
    asyncio.run(updater.run(once=parser.parse_args().once))
