"""The phone resolving names for its watch (`PhoneDnsService`, `WearPhoneDns` on the watch).

A watch on Bluetooth reaches the internet through its phone, but resolves names with its own DNS,
which doesn't know the home network's: `http://homeassistant.local:8123`. The watch asks the phone
(`/wear/dns-lookup/v1`), which, on the home network, does. The simulator plays it realistically:
`homeassistant.local` is a home network name (`lanHosts`), resolvable on the phone's Wi-Fi and not
on a watch's Bluetooth. Skipped on an android-simulator without home network names.

The control channel plays the watch (`--data-layer agent`): it connects, finds the phone advertising
`terrazzo_phone_dns`, and sends the request a watch sends. The app is the debug APK as it ships;
nothing in it knows it runs in the simulator. No Home Assistant is needed: only the name is looked
up.

1. On Wi-Fi the phone answers `homeassistant.local` with the home network's address.
2. A name nothing resolves answers no addresses.
3. On cellular the phone is off the home network too, and can't resolve it either.

Run: `python3 simulator/phone_dns_test.py` (see simulator/README.md).
"""
from __future__ import annotations

import base64
import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from terrazzo import APK, Simulator  # noqa: E402

OUT = Path(os.environ.get("HARC_SIMULATOR_OUT", Path(__file__).resolve().parent / "build"))
DNS_LOOKUP = "/wear/dns-lookup/v1"
CAPABILITY = "terrazzo_phone_dns"
HOME_ADDRESS = "192.168.1.40"
LAN_HOSTS = {"homeassistant.local": HOME_ADDRESS}


def lookup_request(hostname: str) -> str:
    """`WearDnsLookup(hostname)` in proto3 wire bytes, base64: field 1, a string."""
    name = hostname.encode()
    return base64.b64encode(bytes([0x0A, len(name)]) + name).decode()


def answer_addresses(data: str) -> list[str]:
    """The addresses of a `WearDnsAnswer` (proto3 wire bytes, base64): repeated field 1."""
    raw = base64.b64decode(data or "")
    addresses, i = [], 0
    while i < len(raw):
        tag, length = raw[i], raw[i + 1]
        if tag != 0x0A:
            raise AssertionError(f"unexpected field {tag:#x} in {raw!r}")
        addresses.append(raw[i + 2 : i + 2 + length].decode())
        i += 2 + length
    return addresses


class PhoneDnsTest(unittest.TestCase):
    sim: Simulator

    @classmethod
    def setUpClass(cls) -> None:
        OUT.mkdir(parents=True, exist_ok=True)
        cls.sim = Simulator(
            [str(APK)],
            args=["--data-layer", "agent"],
            log=str(OUT / "phone-dns-simulator.log"),
        )
        cls.sim.wait_ready()
        if "lan" not in cls.sim.cmd("network"):
            # An android-simulator without the home network (lanHosts): nothing to test against.
            cls.sim.close()
            raise unittest.SkipTest("this android-simulator has no home network names (lanHosts)")
        cls.sim.cmd("network", lanHosts=LAN_HOSTS)
        cls.sim.cmd("dataLayer", action="connect", node="watch-agent", name="Pixel Watch 3")

    @classmethod
    def tearDownClass(cls) -> None:
        cls.sim.close()

    def ask(self, hostname: str) -> list[str]:
        mark = self.sim.mark()
        sent = self.sim.cmd(
            "dataLayer", action="request", node="watch-agent", path=DNS_LOOKUP,
            data=lookup_request(hostname),
        )
        response = self.sim.wait_event(
            lambda e: e.get("event") == "datalayer"
            and e.get("type") == "response"
            and e.get("requestId") == sent["requestId"],
            since=mark, timeout=30,
        )
        self.assertNotIn("error", response, f"the phone failed the lookup: {response}")
        return answer_addresses(response.get("data"))

    def test_the_phone_advertises_it_and_resolves_the_home_networks_names(self) -> None:
        self.sim.cmd("network", mode="wifi")
        state = self.sim.cmd("dataLayer")
        self.assertIn(CAPABILITY, str(state), "the phone doesn't advertise terrazzo_phone_dns")
        self.assertEqual([HOME_ADDRESS], self.ask("homeassistant.local"))
        self.assertEqual([], self.ask("nowhere.invalid"))

    def test_off_the_home_network_the_phone_cannot_resolve_it_either(self) -> None:
        self.sim.cmd("network", mode="cellular")
        try:
            self.assertEqual([], self.ask("homeassistant.local"))
        finally:
            self.sim.cmd("network", mode="wifi")


if __name__ == "__main__":
    unittest.main(verbosity=2)
