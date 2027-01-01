"""Serves the app's OAuth `client_id` page where a sandboxed Home Assistant can fetch it.

Home Assistant approves the app's `rcha://auth-callback` redirect by fetching its `client_id` page
(`HaAuthService.CLIENT_ID`, published from `docs/terrazzo-auth/index.html`) and reading its
`<link rel="redirect_uri">`. On a GitHub runner the instance fetches the real page. Where Docker has
no route to `yschimke.github.io` (a cloud sandbox), this serves the repo's own copy of that page
under that name: a throwaway CA signs a certificate for it, the instance's container resolves the
name to the host (`--add-host … :host-gateway`) and trusts the CA (added to the image's certifi
bundle before Home Assistant starts). Home Assistant itself is unchanged.

Needs `openssl` and port 443 on the host.
"""
from __future__ import annotations

import functools
import http.server
import shutil
import ssl
import subprocess
import tempfile
import threading
from pathlib import Path

from ha_instance import REPO

HOST = "yschimke.github.io"
PAGE = REPO / "docs/terrazzo-auth/index.html"
SERVED_AT = "homeassistant-remotecompose/terrazzo-auth/index.html"


class ClientIdMirror:
    def __init__(self) -> None:
        self.dir = Path(tempfile.mkdtemp(prefix="client-id-mirror-"))
        self.ca = self.dir / "ca.pem"
        self._server: http.server.ThreadingHTTPServer | None = None

    def start(self) -> None:
        root = self.dir / "root"
        (root / SERVED_AT).parent.mkdir(parents=True)
        shutil.copy(PAGE, root / SERVED_AT)
        self._certificates()
        handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(root))
        server = http.server.ThreadingHTTPServer(("0.0.0.0", 443), handler)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(self.dir / "server.pem", self.dir / "server.key")
        server.socket = context.wrap_socket(server.socket, server_side=True)
        self._server = server
        threading.Thread(target=server.serve_forever, daemon=True).start()

    def stop(self) -> None:
        if self._server:
            self._server.shutdown()
            self._server.server_close()
        shutil.rmtree(self.dir, ignore_errors=True)

    def prepare(self, container: str, image: str) -> None:
        """Before [container] (created, not started) runs: it trusts the CA."""
        # Both trust stores: Home Assistant's own client uses certifi's bundle, and the plain
        # aiohttp session its IndieAuth check opens uses OpenSSL's default one.
        bundles = subprocess.run(
            ["docker", "run", "--rm", "--entrypoint", "python3", image, "-c",
             "import certifi, os, ssl; print(certifi.where());"
             " print(os.path.realpath(ssl.get_default_verify_paths().cafile or ''))"],
            capture_output=True, text=True, check=True,
        ).stdout.split()
        for i, where in enumerate(dict.fromkeys(b for b in bundles if b and b != "/")):
            local = self.dir / f"bundle-{i}.pem"
            subprocess.run(["docker", "cp", f"{container}:{where}", str(local)], check=True)
            local.write_text(local.read_text() + "\n" + self.ca.read_text())
            subprocess.run(["docker", "cp", str(local), f"{container}:{where}"], check=True)

    def _certificates(self) -> None:
        d = self.dir

        def openssl(*args: str) -> None:
            subprocess.run(["openssl", *args], check=True, capture_output=True)

        # Python 3.13+ checks key usage: the CA and leaf carry the extensions a public one has.
        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
                "-keyout", str(d / "ca.key"), "-out", str(self.ca),
                "-subj", "/CN=harc simulator client_id mirror",
                "-addext", "basicConstraints=critical,CA:TRUE",
                "-addext", "keyUsage=critical,keyCertSign,cRLSign",
                "-addext", "subjectKeyIdentifier=hash")
        openssl("req", "-newkey", "rsa:2048", "-nodes", "-keyout", str(d / "server.key"),
                "-out", str(d / "server.csr"), "-subj", f"/CN={HOST}")
        (d / "ext").write_text(
            f"subjectAltName=DNS:{HOST}\nbasicConstraints=CA:FALSE\n"
            "keyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\n"
            "authorityKeyIdentifier=keyid\nsubjectKeyIdentifier=hash\n"
        )
        openssl("x509", "-req", "-in", str(d / "server.csr"), "-CA", str(self.ca),
                "-CAkey", str(d / "ca.key"), "-CAcreateserial", "-days", "2",
                "-out", str(d / "server.pem"), "-extfile", str(d / "ext"))
