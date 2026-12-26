"""The dashboard tools as a Home Assistant LLM API (llm_tools.py), without Home Assistant: which
tools, their schemas, and how a call runs; installed-llm-api.test.mjs plays them in a real one."""
import asyncio
import json
import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'custom_components/terrazzo'
spec = importlib.util.spec_from_file_location('terrazzo_llm_tools', ROOT / 'llm_tools.py')
llm_tools = importlib.util.module_from_spec(spec)
spec.loader.exec_module(llm_tools)
mcp = llm_tools.mcp


class FakeHome:
    name = 'Test home'

    def __init__(self):
        self.entities = [{'entity_id': 'cover.garage_door', 'state': 'closed',
                          'attributes': {'friendly_name': 'Garage door', 'device_class': 'garage'}}]

    def states(self):
        return self.entities

    def state(self, entity_id):
        return next((e for e in self.entities if e['entity_id'] == entity_id), None)

    def device_info(self, entity_id):
        return None

    def image_links(self, pngs):
        return []

    async def design_index(self):
        return {'designs': [{'designId': 'pack:garage-door-controls-skeuomorphic', 'cardType': 'tile',
                             'device': {'deviceClass': 'garage'}, 'domain': 'cover', 'title': 'Garage door · Wall console'}]}

    def overview(self):
        return {'areas': [{'area': 'Garage', 'entities': ['cover.garage_door (Garage door): closed']}]}


def run(name, arguments=None):
    return asyncio.run(llm_tools.call(FakeHome(), name, arguments or {}))


class LlmToolsTest(unittest.TestCase):
    def test_offers_the_editing_tools_and_never_switching_or_long_polling(self):
        names = [spec['name'] for spec in llm_tools.tool_specs()]
        self.assertEqual(len(names), len(set(names)))
        self.assertTrue(set(names) - {'home_overview', 'get_history'} <= mcp.TOOL_NAMES)
        for name in ('start_edit_session', 'submit_draft', 'find_designs', 'get_card_guide', 'home_overview',
                     'get_draft_render', 'get_preview_data', 'send_message', 'publish_design', 'apply_draft'):
            self.assertIn(name, names)
        for name in ('turn_on', 'turn_off', 'toggle', 'await_feedback', 'await_request'):
            self.assertNotIn(name, names)

    def test_every_tool_schema_converts(self):
        for spec in llm_tools.tool_specs(with_controls=True, with_ui=True):
            fields = llm_tools.schema_fields(spec['inputSchema'])
            required = {name for name, _, req, _ in fields if req}
            self.assertEqual(required, set(spec['inputSchema'].get('required') or []), spec['name'])
            for name, kind, _, _ in fields:
                # Only a draft's config and show_ui's data model are objects; a nested input schema
                # here is a bug.
                expected = name == 'config' or (spec['name'], name) == ('show_ui', 'data')
                self.assertEqual(kind is dict, expected, f"{spec['name']}.{name}")
        submit = next(s for s in llm_tools.tool_specs() if s['name'] == 'submit_draft')
        self.assertIn(('edits', [dict]), [(n, t) for n, t, _, _ in llm_tools.schema_fields(submit['inputSchema'])])
        self.assertIn(('config', dict), [(n, t) for n, t, _, _ in llm_tools.schema_fields(submit['inputSchema'])])
        with self.assertRaises(ValueError):
            llm_tools.schema_fields({'properties': {'x': {'type': 'array'}}})

    def test_show_controls_only_where_the_app_draws_it(self):
        self.assertNotIn('show_controls', [s['name'] for s in llm_tools.tool_specs()])
        specs = {s['name']: s for s in llm_tools.tool_specs(with_controls=True)}
        fields = {n: t for n, t, _, _ in llm_tools.schema_fields(specs['show_controls']['inputSchema'])}
        self.assertEqual(fields['entity_ids'], [str])
        self.assertTrue(llm_tools.annotations(specs['show_controls'])['read_only'])

    def test_show_ui_only_where_the_app_draws_the_basic_catalog(self):
        self.assertNotIn('show_ui', [s['name'] for s in llm_tools.tool_specs(with_controls=True)])
        specs = {s['name']: s for s in llm_tools.tool_specs(with_ui=True)}
        self.assertNotIn('show_controls', specs)
        fields = {n: t for n, t, _, _ in llm_tools.schema_fields(specs['show_ui']['inputSchema'])}
        self.assertEqual(fields['components'], [dict])
        self.assertTrue(llm_tools.annotations(specs['show_ui'])['read_only'])
        result = run('show_ui', {'components': [{'id': 'root', 'component': 'Text', 'text': 'Hi'}]})
        self.assertTrue(result['a2ui']['surfaceId'].startswith('ui-'))

    def test_show_controls_answers_a_surface_of_readable_entities(self):
        result = run('show_controls', {'entity_ids': ['cover.garage_door', 'light.nowhere']})
        self.assertEqual([s['entity_id'] for s in result['shown']], ['cover.garage_door'])
        self.assertEqual(result['missing'], ['light.nowhere'])
        self.assertTrue(result['a2ui']['surfaceId'].startswith('controls-'))
        self.assertIn('error', run('show_controls', {}))

    def test_calls_run_the_mcp_tools_and_home_overview(self):
        self.assertEqual(run('home_overview')['areas'][0]['area'], 'Garage')
        designs = run('find_designs', {'entity_id': 'cover.garage_door'})['designs']
        self.assertEqual(designs[0]['config']['design_id'], 'pack:garage-door-controls-skeuomorphic')
        self.assertIn('remote_compose', run('get_card_guide'))

    def test_results_are_home_assistants_tool_result_where_it_has_one(self):
        class ToolResult:  # homeassistant.helpers.llm.ToolResult's shape (2026.11 and later).
            def __init__(self, data, error=False):
                self.data, self.error = data, error

        wrapped = llm_tools.tool_result({'designs': []}, ToolResult)
        self.assertIsInstance(wrapped, ToolResult)
        self.assertEqual(wrapped.data, {'designs': []})
        # A refusal is still a successful result: the model reads the reason and corrects itself.
        refused = llm_tools.tool_result({'error': 'No such entity'}, ToolResult)
        self.assertEqual((refused.data, refused.error), ({'error': 'No such entity'}, False))
        # An older Home Assistant takes the JSON object itself.
        self.assertEqual(llm_tools.tool_result({'designs': []}), {'designs': []})

    def test_a_draft_render_reaches_the_llm_api_as_json_without_image_bytes(self):
        rendered = {'draft_id': 'd1', 'drawn_by': 'app', mcp.IMAGE: [b'\x89PNG1', b'\x89PNG2']}
        result = llm_tools.text_only(rendered)
        self.assertNotIn(mcp.IMAGE, result)
        self.assertEqual(result['images'], 2)
        self.assertEqual(result['draft_id'], 'd1')
        json.dumps(result)  # Home Assistant's MCP Server encodes the result as JSON text.
        self.assertIn('get_preview_data', result['images_note'])
        # Each picture by a link instead, where this home knows its own address.
        linked = llm_tools.text_only(rendered, lambda pngs: [f'http://ha/{len(png)}' for png in pngs])
        self.assertNotIn(mcp.IMAGE, linked)
        self.assertEqual((linked['images'], linked['image_links']), (2, ['http://ha/5', 'http://ha/5']))
        self.assertIn('curl', linked['images_note'])
        one = llm_tools.text_only({mcp.IMAGE: b'\x89PNG'}, lambda pngs: ['http://ha/k'] * len(pngs))
        self.assertEqual((one['images'], one['image_links']), (1, ['http://ha/k']))
        self.assertEqual(llm_tools.text_only({'status': 'none'}), {'status': 'none'})

    def test_refusals_and_unoffered_tools_are_errors_for_the_model(self):
        self.assertIn('error', run('get_entity_state', {'entity_id': 'light.nope'}))
        self.assertIn('error', run('turn_on', {'entity_id': 'cover.garage_door'}))
        self.assertIn('error', run('nonsense'))

    def test_the_prompt_says_drafts_are_reviewed_not_saved(self):
        self.assertIn('submit_draft', llm_tools.API_PROMPT)
        self.assertIn('applies it themselves', llm_tools.API_PROMPT)
        # apply_draft only on the person's own word, passed on when they haven't seen the draft.
        self.assertIn('apply_draft only when the person, in their own words', llm_tools.API_PROMPT)
        self.assertEqual(llm_tools.API_ID, 'terrazzo_dashboards')


    def test_a_draft_in_the_agents_turn_goes_to_that_turns_session(self):
        config = {'views': []}
        self.assertEqual(llm_tools.for_turn('submit_draft', {'config': config}, 's9'),
                         {'config': config, 'session_id': 's9'})
        for arguments in ({'config': config, 'session_id': 's1'}, {'config': config, 'url_path': 'garden'},
                          {'config': config, 'new_dashboard_title': 'Garden'}):
            self.assertEqual(llm_tools.for_turn('submit_draft', arguments, 's9'), arguments)
        self.assertEqual(llm_tools.for_turn('find_entities', {}, 's9'), {})

    def test_a_turn_answering_someone_elses_note_cannot_apply(self):
        class Turn:
            apply_refusal = 'Not applied: someone else asked'

        self.assertEqual(llm_tools.turn_refusal(Turn(), 'apply_draft'), 'Not applied: someone else asked')
        self.assertIsNone(llm_tools.turn_refusal(Turn(), 'submit_draft'))
        self.assertIsNone(llm_tools.turn_refusal(None, 'apply_draft'))
        Turn.apply_refusal = None
        self.assertIsNone(llm_tools.turn_refusal(Turn(), 'apply_draft'))

    def test_a_read_only_mcp_server_keeps_the_reading_tools(self):
        # Home Assistant's MCP Server, set to read only, serves only tools marked read only.
        read_only = {spec['name'] for spec in llm_tools.tool_specs() if llm_tools.annotations(spec)['read_only']}
        self.assertEqual({'start_edit_session', 'submit_draft', 'send_message', 'publish_design', 'apply_draft'},
                         {s['name'] for s in llm_tools.tool_specs()} - read_only)
        self.assertIn('home_overview', read_only)
        for spec in llm_tools.tool_specs():
            hints = llm_tools.annotations(spec)
            # Only apply_draft overwrites anything: the dashboard, undoably.
            self.assertEqual(spec['name'] == 'apply_draft', hints['destructive'], spec['name'])
            # Only find_designs reaches outside Home Assistant: the design server's index.
            self.assertEqual(spec['name'] == 'find_designs', hints['open_world'], spec['name'])

if __name__ == '__main__':
    unittest.main()
