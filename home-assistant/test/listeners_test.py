"""Every plain function the integration hands Home Assistant as a listener is a `@callback`.

Home Assistant runs a listener that is neither a coroutine function nor marked `@callback` in an
executor thread, so one that calls `hass.async_create_task` (or anything else `async_`) breaks
thread safety: HA logs "calls hass.async_create_task from a thread other than the event loop", and
the coroutine it made is never awaited. The other tests load modules outside Home Assistant, where
nothing runs a listener, so this reads the source instead."""
import ast
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'

# Registrations whose listener argument HA runs as a job: the bus, and the event helpers.
REGISTERS = {
    'async_listen': 1,
    'async_listen_once': 1,
    'async_track_state_change_event': 2,
    'async_track_time_interval': 1,
    'async_track_point_in_time': 1,
    'async_track_point_in_utc_time': 1,
    'async_call_later': 2,
    'async_track_template_result': 2,
}


def _is_callback(node):
    return any(
        (isinstance(d, ast.Name) and d.id == 'callback')
        or (isinstance(d, ast.Attribute) and d.attr == 'callback')
        for d in node.decorator_list
    )


def unmarked_listeners(source, name='<test>'):
    """Listeners in [source] that are plain functions without `@callback`, as `name:line fn`."""
    tree = ast.parse(source)
    functions = {}
    for node in ast.walk(tree):
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            functions.setdefault(node.name, []).append(node)
    found = []
    for node in ast.walk(tree):
        if not isinstance(node, ast.Call):
            continue
        func = node.func
        called = func.attr if isinstance(func, ast.Attribute) else getattr(func, 'id', None)
        if called not in REGISTERS or len(node.args) <= REGISTERS[called]:
            continue
        listener = node.args[REGISTERS[called]]
        target = listener.attr if isinstance(listener, ast.Attribute) else getattr(listener, 'id', None)
        for definition in functions.get(target, []):
            if isinstance(definition, ast.FunctionDef) and not _is_callback(definition):
                found.append(f'{name}:{node.lineno} {target}')
    return found


class ListenersTest(unittest.TestCase):
    def test_every_sync_listener_is_a_callback(self):
        found = []
        for path in sorted(ROOT.glob('*.py')):
            found += unmarked_listeners(path.read_text(), path.name)
        self.assertEqual([], found)

    def test_the_check_finds_an_unmarked_listener(self):
        source = (
            'def setup(hass, manager):\n'
            '    def _sync(_event):\n'
            '        hass.async_create_task(manager.async_sync())\n'
            '    hass.bus.async_listen("x", _sync)\n'
        )
        self.assertEqual(['<test>:4 _sync'], unmarked_listeners(source))
        marked = source.replace('    def _sync', '    @callback\n    def _sync')
        self.assertEqual([], unmarked_listeners(marked))
        coroutine = source.replace('def _sync', 'async def _sync')
        self.assertEqual([], unmarked_listeners(coroutine))


if __name__ == '__main__':
    unittest.main()
