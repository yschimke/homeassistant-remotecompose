"""Packaging must include both renderers, no credentials or generated Python files."""
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

spec = importlib.util.spec_from_file_location('package_ha', Path(__file__).resolve().parents[2] / 'scripts/package-home-assistant.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class PackageTest(unittest.TestCase):
    def test_installable_archive(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            wasm = root / 'wasm'
            wasm.mkdir()
            for name in ['index.html', 'terrazzo.js', 'app.wasm']:
                (wasm / name).write_text('fixture')
            (wasm / 'index.html').write_text('<script src="bootstrap.js" defer></script>'
                                             '<script src="terrazzo.js" defer></script>')
            player = root / 'player.js'
            player.write_text('fixture')
            archive = module.package(wasm, player, root / 'output')
            # Each release's scripts get their own URLs, so no browser runs a cached older one.
            version = json.loads((root / 'output/custom_components/terrazzo/manifest.json').read_text())['version']
            self.assertEqual(
                (root / 'output/custom_components/terrazzo/frontend/wasm/index.html').read_text(),
                f'<script src="bootstrap.js?v={version}" defer></script>'
                f'<script src="terrazzo.js?v={version}" defer></script>')
            self.assertIn(
                f"from './ha-card.js?register=false&v={version}'",
                (root / 'output/custom_components/terrazzo/frontend/remote-compose-card.js').read_text())
            with zipfile.ZipFile(archive) as bundle:
                names = bundle.namelist()
                for name in ['manifest.json', '__init__.py', 'frontend/wasm/app.wasm',
                             'frontend/ha-card.js', 'frontend/rc-player.js',
                             'frontend/remote-compose-card.js', 'frontend/terrazzo-panel.js',
                             'config_flow.py', 'const.py', 'mcp.py', 'mcp_view.py', 'panels.py',
                             'strings.json', 'translations/en.json']:
                    self.assertIn('custom_components/terrazzo/' + name, names)
                self.assertFalse(any('__pycache__' in name for name in names))
            # The Marketplace unpacks directly into the integration directory. Installing
            # either archive must produce byte-for-byte identical runnable files.
            with zipfile.ZipFile(root / 'output/terrazzo.zip') as release, zipfile.ZipFile(archive) as manual:
                self.assertIn('manifest.json', release.namelist())
                self.assertFalse(any(name.startswith('custom_components/') for name in release.namelist()))
                self.assertEqual(set(manual.namelist()),
                                 {'custom_components/terrazzo/' + name for name in release.namelist()})
                for name in release.namelist():
                    self.assertEqual(release.read(name), manual.read('custom_components/terrazzo/' + name))
                install = root / 'config/custom_components/terrazzo'
                release.extractall(install)
                self.assertEqual((install / 'frontend/wasm/app.wasm').read_text(), 'fixture')
            for line in (root / 'output/SHA256SUMS-home-assistant.txt').read_text().splitlines():
                digest, name = line.split()
                self.assertEqual(digest, hashlib.sha256((root / 'output' / name).read_bytes()).hexdigest())
            stale = root / 'output/custom_components/terrazzo/frontend/wasm/removed.js'
            stale.write_text('obsolete executable')
            module.package(wasm, player, root / 'output')
            self.assertFalse(stale.exists())
            with zipfile.ZipFile(archive) as bundle:
                self.assertFalse(any(name.endswith('/removed.js') for name in bundle.namelist()))

    def test_release_version_must_match_source(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            wasm = root / 'wasm'
            wasm.mkdir()
            for name in ['index.html', 'terrazzo.js']:
                (wasm / name).write_text('fixture')
            (root / 'player.js').write_text('fixture')
            source = module.ROOT / 'custom_components/terrazzo/manifest.json'
            original = source.read_bytes()
            version = json.loads(original)['version']
            archive = module.package(wasm, root / 'player.js', root / 'output', 'v' + version)
            with zipfile.ZipFile(archive) as bundle:
                manifest = json.loads(bundle.read('custom_components/terrazzo/manifest.json'))
                self.assertEqual(manifest['version'], version)
            self.assertEqual(source.read_bytes(), original)
            for invalid in ['v999.0.0', 'main', '', 'v1.2.3-rc1']:
                with self.subTest(version=invalid), self.assertRaises(ValueError):
                    module.package(wasm, root / 'player.js', root / 'unused', invalid)
                self.assertFalse((root / 'unused').exists())

    def test_marketplace_metadata_selects_built_release_only(self):
        metadata = json.loads((module.ROOT / 'hacs.json').read_text())
        self.assertTrue(metadata['zip_release'])
        self.assertEqual(metadata['filename'], 'terrazzo.zip')
        # The Marketplace (Home Assistant 2026.11) downloads the release asset itself: the
        # aiohttp client of earlier cores and of HACS rejects GitHub's oversized
        # Content-Security-Policy header on release redirects (hacs/integration#5643).
        floor = tuple(int(part) for part in metadata['homeassistant'].split('.')[:2])
        self.assertGreaterEqual(floor, (2026, 11))
        config = json.loads((module.ROOT / '.github/release-please-config.json').read_text())
        self.assertIn({'type': 'json', 'path': 'custom_components/terrazzo/manifest.json',
                       'jsonpath': '$.version'}, config['packages']['.']['extra-files'])

    def test_translations_match_strings(self):
        # HA reads translations/en.json at runtime; strings.json is the source it is copied from.
        integration = module.ROOT / 'custom_components/terrazzo'
        self.assertEqual(json.loads((integration / 'strings.json').read_text()),
                         json.loads((integration / 'translations/en.json').read_text()))
        manifest = json.loads((integration / 'manifest.json').read_text())
        self.assertTrue(manifest['config_flow'])
        self.assertTrue(manifest['single_config_entry'])

    def test_missing_build_fails(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with self.assertRaises(FileNotFoundError):
                module.package(root, root / 'absent', root / 'output')


if __name__ == '__main__':
    unittest.main()
