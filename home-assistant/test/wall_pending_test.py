"""The set points wall panels have asked for (wall_pending.py)."""
import asyncio
import importlib.util
from pathlib import Path
import types
import unittest
from unittest import mock

PATH = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/wall_pending.py'
spec = importlib.util.spec_from_file_location('wall_pending', PATH)
wall_pending = importlib.util.module_from_spec(spec)
spec.loader.exec_module(wall_pending)

HALL = ('climate.hall', 'temperature')


class SetPointTest(unittest.TestCase):
    def test_which_calls_move_a_set_point(self):
        hall = {'entity_id': 'climate.hall'}
        for call, expected in [
            (('climate', 'set_temperature', {**hall, 'temperature': 21.5}), (HALL, 21.5)),
            (('humidifier', 'set_humidity', {'entity_id': 'humidifier.a', 'humidity': 45}),
             (('humidifier.a', 'humidity'), 45)),
            (('climate', 'set_temperature', {**hall, 'temperature': 21, 'hvac_mode': 'heat'}), None),
            (('climate', 'set_temperature', {'entity_id': ['climate.hall'], 'temperature': 21}), None),
            (('climate', 'set_temperature', {**hall, 'temperature': '{{ x }}'}), None),
            (('climate', 'turn_off', hall), None),
            (('cover', 'toggle', {'entity_id': 'cover.garage'}), None),
        ]:
            with self.subTest(call):
                self.assertEqual(expected, wall_pending.set_point(call))


class PendingTest(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.home = {'climate.hall': self.hall(20)}
        self.changed = []
        self.sent = []
        self.pending = wall_pending.PendingSetPoints(self.home.get, self.changed.append)
        self.answers = asyncio.Event()
        pause = mock.patch.object(wall_pending, 'SEND_AFTER', 0.02)
        pause.start()
        self.addCleanup(pause.stop)

    @staticmethod
    def hall(target):
        return types.SimpleNamespace(state='heat', attributes={'temperature': target, 'min_temp': 7})

    def ask(self, value, failure=None):
        async def send():
            self.sent.append(value)
            await self.answers.wait()
            if failure:
                raise failure
        self.pending.ask(HALL, value, send)

    def report(self, target):
        self.home['climate.hall'] = self.hall(target)
        self.pending.reported('climate.hall')

    def shown(self):
        return self.pending.shown('climate.hall', self.home['climate.hall']).attributes['temperature']

    async def answer(self):
        self.answers.set()
        await asyncio.sleep(0.07)

    async def test_it_is_shown_until_home_assistant_reports_it(self):
        self.ask(20.5)
        self.assertEqual(20.5, self.shown())
        self.assertEqual(['climate.hall'], self.changed)
        await self.answer()
        self.assertEqual(20.5, self.shown())
        self.report(20.5)
        self.assertEqual({}, self.pending._asked)
        self.report(19)
        self.assertEqual(19, self.shown())

    async def sending(self, value):
        """Asks for [value], and waits until its call has gone."""
        self.ask(value)
        await asyncio.sleep(0.03)
        self.assertEqual(value, self.sent[-1])

    async def test_a_row_of_presses_is_sent_as_one(self):
        # Long enough that a slow machine doesn't count as somebody who stopped pressing.
        with mock.patch.object(wall_pending, 'SEND_AFTER', 0.3):
            for value in (20.5, 21, 21.5, 22):
                self.ask(value)
                await asyncio.sleep(0.1)
                self.assertEqual([], self.sent)
                self.assertEqual(value, self.shown())
            self.answers.set()
            await asyncio.sleep(0.6)
        self.assertEqual([22], self.sent)

    async def test_presses_during_a_call_are_sent_after_it(self):
        await self.sending(20.5)
        self.ask(21)
        self.ask(21.5)
        await asyncio.sleep(0.03)
        self.assertEqual([20.5], self.sent)
        await self.answer()
        self.assertEqual([20.5, 21.5], self.sent)

    async def test_a_report_on_the_way_there_does_not_move_it_back(self):
        await self.sending(20.5)
        self.ask(21)
        await self.answer()
        self.report(20.5)
        self.assertEqual(21, self.shown())
        self.report(21)
        self.assertEqual({}, self.pending._asked)

    async def test_plus_then_minus_waits_out_the_value_between(self):
        await self.sending(20.5)
        self.ask(20)
        await self.answer()
        self.report(20.5)
        self.assertEqual(20, self.shown())
        self.report(20)
        self.assertEqual({}, self.pending._asked)

    async def test_one_that_is_already_set_hides_nothing_reported_later(self):
        """A + at the top of the range."""
        self.ask(20)
        await self.answer()
        self.report(18)
        self.assertEqual(18, self.shown())

    async def test_a_failure_brings_the_old_one_back(self):
        self.ask(20.5, failure=RuntimeError('no cloud'))
        with self.assertLogs(wall_pending._LOGGER, 'WARNING'):
            await self.answer()
        self.assertEqual(20, self.shown())
        self.assertEqual(['climate.hall'] * 2, self.changed)
        self.ask(20.5)
        await self.answer()
        self.assertEqual([20.5, 20.5], self.sent)

    async def test_one_that_is_never_reported_goes(self):
        with mock.patch.object(wall_pending, 'UNCONFIRMED_AFTER', 0.1):
            self.ask(20.5)
            await self.answer()
            self.assertEqual(20.5, self.shown())
            await asyncio.sleep(0.1)
        self.assertEqual(20, self.shown())

    async def test_another_entitys_state_is_as_it_was(self):
        self.ask(20.5)
        other = self.hall(18)
        self.assertIs(other, self.pending.shown('climate.study', other))


if __name__ == '__main__':
    unittest.main()
