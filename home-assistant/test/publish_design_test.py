"""publish_design, and the person's own designs in find_designs and submit_draft, against a fake
Card Designs add-on. `addon_designs.py` and `mcp.py` import nothing from Home Assistant; the home
here wires them as `HassHome` does (mcp_view.py), with the fake add-on standing in for
`design_server.async_as_user`'s ingress call."""
import asyncio
import hashlib
import importlib.util
import json
from pathlib import Path
import unittest

from mcp_test import FakeHome, call, entity as ha_entity, mcp

spec = importlib.util.spec_from_file_location(
    'terrazzo_addon_designs',
    Path(__file__).resolve().parents[2] / 'custom_components/terrazzo/addon_designs.py')
addon_designs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(addon_designs)

TILE_KEY = {'cardType': 'tile', 'variant': 'default', 'surface': 'mobile-app', 'rcApiLevel': 7,
            'shape': 'device_class=garage;domain=cover;state_icon=garage', 'theme': 'baked:Terrazzo:light', 'schema': 1}


class FakeAddon:
    """The add-on's app API for one signed-in person, as the design server answers it: their
    studio designs, their published ones, resolve and publish. Publishing checks who may edit the
    design, as `mayPublish` does."""

    def __init__(self, login='yuri'):
        self.login = login
        self.studio = [{'designId': 'door-1', 'login': login, 'cardType': 'tile', 'createdAtEpochMs': 2},
                       {'designId': 'dial-2', 'login': login, 'createdAtEpochMs': 1}]
        self.editors = {'door-1': [login], 'dial-2': [login], 'theirs': ['someone-else']}
        self.published = []
        self.requests = []

    async def request(self, method, path, body):
        self.requests.append((method, path, body))
        if (method, path) == ('GET', 'api/my/studio'):
            return 200, json.dumps(self.studio)
        if (method, path) == ('GET', 'api/my/designs'):
            return 200, json.dumps(self.published)
        if (method, path) == ('POST', 'api/cards/resolve'):
            card = body['card']
            if card['type'] != 'tile':
                return 404, f"no library design draws this card in {body['cardStyle']}"
            if card['entity'] not in body['states']:
                return 200, json.dumps({'key': TILE_KEY, 'exact': False})
            key = TILE_KEY if body['cardStyle'] == 'classic' else {**TILE_KEY, 'theme': f"style:{body['cardStyle']}:light"}
            return 200, json.dumps({'key': key, 'exact': True, 'design': 'tile-cover'})
        if (method, path) == ('POST', 'api/my/designs'):
            if self.login not in self.editors.get(body['designId'], []):
                return 403, 'Only a design you own or edit in UI Builder can be published.'
            key = {**body['key'], 'variant': body['variant']}
            design = {'entry': {'key': key, 'designId': 'user:' + body['designId'], 'title': 'My door',
                                'author': 'github:' + self.login},
                      'shared': False, 'sourceDesignId': body['designId']}
            self.published.append(design)
            return 201, json.dumps(design)
        return 404, 'not found'


class AddonHome(FakeHome):
    """FakeHome with the add-on wired as HassHome wires it."""

    def __init__(self, addon=None, offered_tools=None):
        super().__init__()
        self.addon = addon
        self.offered_tools = offered_tools

    def _designs(self):
        async def request(method, path, body):
            if self.addon is None:
                raise addon_designs.NoAddon('no running Card Designs add-on')
            return await self.addon.request(method, path, body)
        return addon_designs.AddonDesigns(request)

    async def own_designs(self):
        try:
            return await self._designs().designs()
        except (addon_designs.NoAddon, addon_designs.Refused):
            return None

    async def publish_design(self, ui_id, card, states, style):
        try:
            return await self._designs().publish(ui_id, card, states, style)
        except addon_designs.NoAddon as failure:
            raise mcp.NoDesignAddon(str(failure)) from failure
        except addon_designs.Refused as failure:
            raise mcp.DesignRefused(str(failure), failure.status) from failure


def text(result):
    return result['content'][0]['text']


class PublishDesignTest(unittest.TestCase):
    def test_publishes_privately_for_the_card_and_returns_a_ready_config(self):
        addon = FakeAddon()
        home = AddonHome(addon)
        result = call(home, 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        self.assertFalse(result.get('isError'), result)
        out = result['structuredContent']
        self.assertEqual(out['design_id'], 'user:door-1')
        self.assertEqual((out['published'], out['shared'], out['draws']), (True, False, True))
        self.assertEqual(out['card_style'], 'classic')
        self.assertEqual(out['config'], {'type': 'custom:remote-compose-card',
                                         'card': {'type': 'tile', 'entity': 'cover.garage_door'},
                                         'design_id': 'user:door-1'})
        self.assertIn('submit_draft', out['next'])
        # The card's key comes from resolve, with its entity's state; the variant is the app's own.
        resolve = next(r for r in addon.requests if r[1] == 'api/cards/resolve')
        self.assertEqual(resolve[2]['states']['cover.garage_door']['state'], 'closed')
        self.assertEqual(resolve[2]['cardStyle'], 'classic')
        publish = next(r for r in addon.requests if r[:2] == ('POST', 'api/my/designs'))
        expected_variant = 'mine-' + hashlib.sha256(b'door-1').hexdigest()[:12]
        self.assertEqual(publish[2], {'designId': 'door-1', 'key': TILE_KEY, 'variant': expected_variant})
        # Never shared, and nothing but the add-on's app API was asked.
        self.assertFalse(any('share' in path for _, path, _ in addon.requests))
        self.assertEqual(home.calls, [])
        self.assertFalse(hasattr(home, 'submitted'))

    def test_a_card_style_other_than_classic_is_named_on_the_config(self):
        # remote-compose-card draws an omitted card_style as classic, and a key matches one theme.
        addon = FakeAddon()
        out = call(AddonHome(addon), 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door',
                                                        'card_style': 'braun'})['structuredContent']
        self.assertEqual(out['card_style'], 'braun')
        self.assertEqual(out['config']['card_style'], 'braun')
        listed = call(AddonHome(addon), 'find_designs', {'entity_id': 'cover.garage_door'})['structuredContent']
        mine = {d['design_id']: d for d in listed['your_designs']}
        self.assertEqual(mine['user:door-1']['config']['card_style'], 'braun')
        # Classic is the default and stays unnamed.
        classic = call(AddonHome(FakeAddon()), 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        self.assertNotIn('card_style', classic['structuredContent']['config'])

    def test_publishes_in_the_card_style_of_the_config_it_is_given(self):
        addon = FakeAddon()
        config = {'type': 'custom:remote-compose-card', 'design_id': 'user:door-1', 'card_style': 'braun',
                  'card': {'type': 'tile', 'entity': 'cover.garage_door'}}
        out = call(AddonHome(addon), 'publish_design', {'design': 'door-1', 'config': config})['structuredContent']
        self.assertEqual(out['card_style'], 'braun')
        self.assertEqual(out['config']['card_style'], 'braun')
        resolve = [r for r in addon.requests if r[1] == 'api/cards/resolve'][-1]
        self.assertEqual(resolve[2]['cardStyle'], 'braun')
        # An explicit card_style still wins.
        out = call(AddonHome(addon), 'publish_design', {'design': 'door-1', 'config': config, 'card_style': 'classic'})['structuredContent']
        self.assertEqual(out['card_style'], 'classic')
        self.assertNotIn('card_style', out['config'])

    def test_takes_the_card_as_a_config_and_a_url_from_the_addon(self):
        addon = FakeAddon()
        config = {'type': 'custom:remote-compose-card', 'design_id': 'user:door-1',
                  'card': {'type': 'tile', 'entity': 'cover.garage_door', 'features': [{'type': 'cover-open-close'}]}}
        for design in ('door-1', 'https://ha.local:8123/api/hassio_ingress/abc_DEF-1/ui-builder/door-1'):
            out = call(AddonHome(addon), 'publish_design', {'design': design, 'config': config})['structuredContent']
            self.assertEqual(out['design_id'], 'user:door-1')
            self.assertEqual(out['config']['card'], config['card'])

    def test_refuses_a_design_the_person_cant_edit(self):
        addon = FakeAddon()
        result = call(AddonHome(addon), 'publish_design', {'design': 'user:theirs', 'entity_id': 'cover.garage_door'})
        self.assertTrue(result['isError'])
        self.assertIn('Only a design you own or edit', text(result))
        self.assertIn('hosted designs', text(result))
        self.assertEqual(addon.published, [])

    def test_refuses_without_an_addon(self):
        result = call(AddonHome(None), 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        self.assertTrue(result['isError'])
        self.assertIn("can't reach a Card Designs add-on", text(result))
        self.assertIn('no running Card Designs add-on', text(result))
        # A home with no add-on support at all says so too.
        result = call(FakeHome(), 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        self.assertTrue(result['isError'])
        self.assertIn('no Card Designs add-on', text(result))

    def test_refuses_for_someone_who_isnt_an_administrator(self):
        home = AddonHome(FakeAddon())

        async def refused(*_):
            raise mcp.NoDesignAddon("only an administrator can use the Card Designs add-on's panel")
        home.publish_design = refused
        result = call(home, 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        self.assertTrue(result['isError'])
        self.assertIn('only an administrator', text(result))

    def test_refuses_a_hosted_design_without_asking_the_addon(self):
        addon = FakeAddon()
        for design in ('https://ui.coo.ee/door-1', 'https://preview.coo.ee/ui-builder/door-1'):
            result = call(AddonHome(addon), 'publish_design', {'design': design, 'entity_id': 'cover.garage_door'})
            self.assertTrue(result['isError'], design)
            self.assertIn("hosted designs can't be published from here yet", text(result))
        self.assertEqual(addon.requests, [])

    def test_refuses_to_republish_a_shared_design(self):
        addon = FakeAddon()
        addon.published = [{'entry': {'key': {**TILE_KEY, 'variant': 'mine-x'}, 'designId': 'user:door-1'},
                            'shared': True, 'sourceDesignId': 'door-1'}]
        result = call(AddonHome(addon), 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        self.assertTrue(result['isError'])
        self.assertIn('shared with everyone', text(result))
        self.assertFalse(any(r[:2] == ('POST', 'api/my/designs') for r in addon.requests))

    def test_refuses_a_card_no_design_draws_and_bad_arguments(self):
        home = AddonHome(FakeAddon())
        gauge = call(home, 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door', 'card_type': 'gauge'})
        self.assertIn('No card design draws a gauge card', text(gauge))
        for arguments, said in (
            ({'design': 'user:door-1'}, 'Give entity_id'),
            ({'design': 'user:door-1', 'entity_id': 'cover.nope'}, 'No entity cover.nope'),
            ({'design': 'user:door-1', 'entity_id': 'cover.garage_door', 'card_type': 'picture-elements'}, 'card_type must be'),
            ({'design': 'not a design', 'entity_id': 'cover.garage_door'}, 'design must be'),
        ):
            result = call(home, 'publish_design', arguments)
            self.assertTrue(result['isError'], arguments)
            self.assertIn(said, text(result))


class OwnDesignsTest(unittest.TestCase):
    def test_find_designs_lists_the_persons_designs_with_their_publish_state(self):
        addon = FakeAddon()
        addon.published = [{'entry': {'key': {**TILE_KEY, 'variant': 'mine-x'}, 'designId': 'user:dial-2', 'title': 'Dial'},
                            'shared': False, 'sourceDesignId': 'dial-2'},
                           # A Wear widget made with it isn't a second listing.
                           {'entry': {'key': {**TILE_KEY, 'surface': 'wear-widget'}, 'designId': 'user:dial-2'},
                            'sourceDesignId': 'dial-2'}]
        result = call(AddonHome(addon), 'find_designs', {'entity_id': 'cover.garage_door'})['structuredContent']
        self.assertTrue(result['designs'])  # The packs are still there.
        mine = {d['design_id']: d for d in result['your_designs']}
        self.assertEqual(set(mine), {'user:door-1', 'user:dial-2'})
        self.assertFalse(mine['user:door-1']['published'])
        self.assertEqual(mine['user:door-1']['seeded_for'], 'tile')
        self.assertEqual(mine['user:door-1']['config']['card'], {'type': 'tile', 'entity': 'cover.garage_door'})
        self.assertTrue(mine['user:dial-2']['published'])
        self.assertEqual(mine['user:dial-2']['title'], 'Dial')
        self.assertEqual(mine['user:dial-2']['published_for'], [{'card_type': 'tile', 'card_style': 'classic'}])
        self.assertIn('publish_design', result['next'])
        self.assertIn('user:door-1', result['next'])
        # Without an add-on, find_designs is as it was.
        self.assertNotIn('your_designs', call(AddonHome(None), 'find_designs', {'entity_id': 'cover.garage_door'})['structuredContent'])

    def test_a_published_design_with_no_seeded_card_type_wraps_the_card_it_was_published_for(self):
        # Made in UI Builder directly: the studio entry has no cardType; its publish says gauge.
        addon = FakeAddon()
        addon.studio = [{'designId': 'gauge-3', 'login': 'yuri', 'createdAtEpochMs': 3}]
        addon.published = [{'entry': {'key': {**TILE_KEY, 'cardType': 'gauge', 'shape': 'domain=cover;has_unit=*',
                                              'variant': 'mine-x'},
                                      'designId': 'user:gauge-3'}, 'sourceDesignId': 'gauge-3'}]
        result = call(AddonHome(addon), 'find_designs', {'entity_id': 'cover.garage_door'})['structuredContent']
        mine = result['your_designs'][0]
        self.assertEqual(mine['config']['card'], {'type': 'gauge', 'entity': 'cover.garage_door'})

    def test_a_design_published_for_another_kind_of_card_isnt_offered_ready_for_this_one(self):
        # Published for a cover tile: the app's DesignKey.accepts() won't draw it on a light.
        addon = FakeAddon()
        addon.studio = []
        addon.published = [{'entry': {'key': {**TILE_KEY, 'variant': 'mine-x'}, 'designId': 'user:door-1'},
                            'sourceDesignId': 'door-1'}]
        light = call(AddonHome(addon), 'find_designs', {'entity_id': 'light.kitchen'})['structuredContent']
        mine = light['your_designs'][0]
        self.assertFalse(mine['draws_for_this_card'])
        self.assertNotIn('config', mine)
        self.assertIn('publish_design', mine['note'])
        self.assertIn('publish_design', light['next'])
        cover = call(AddonHome(addon), 'find_designs', {'entity_id': 'cover.garage_door'})['structuredContent']
        mine = cover['your_designs'][0]
        self.assertTrue(mine['draws_for_this_card'])
        self.assertEqual(mine['config']['card'], {'type': 'tile', 'entity': 'cover.garage_door'})
        # Its shape's device_class is checked too, and a published "any" matches every value.
        door = {'entity_id': 'cover.garage_door', 'state': 'closed', 'attributes': {'device_class': 'garage'}}
        tile = {'type': 'tile', 'entity': 'cover.garage_door'}
        self.assertFalse(mcp.published_key_fits({'card_type': 'tile', 'shape': 'device_class=gate;domain=cover;state_icon=*'}, tile, door))
        self.assertTrue(mcp.published_key_fits({'card_type': 'tile', 'shape': 'device_class=*;domain=cover;state_icon=*'}, tile, door))
        self.assertFalse(mcp.published_key_fits({'card_type': 'button', 'shape': 'device_class=garage;domain=cover;state_icon=*'}, tile, door))

    def test_own_designs_are_listed_when_the_public_library_cant_be_reached(self):
        home = AddonHome(FakeAddon())

        async def offline():
            return None
        home.design_index = offline
        result = call(home, 'find_designs', {'entity_id': 'cover.garage_door'})
        self.assertFalse(result.get('isError'), result)
        out = result['structuredContent']
        self.assertEqual(out['designs'], [])
        self.assertEqual({d['design_id'] for d in out['your_designs']}, {'user:door-1', 'user:dial-2'})
        self.assertIn("can't be reached", out['next'])
        # With nothing of their own either, it still refuses as before.
        nothing = AddonHome(None)
        nothing.design_index = offline
        self.assertTrue(call(nothing, 'find_designs', {'entity_id': 'cover.garage_door'})['isError'])

    def test_a_query_for_an_own_design_says_whether_it_is_published(self):
        result = call(AddonHome(FakeAddon()), 'find_designs', {'query': 'user:door-1', 'entity_id': 'cover.garage_door'})['structuredContent']
        self.assertEqual(result['your_designs'][0]['design_id'], 'user:door-1')
        self.assertIn('publish_design (design user:door-1', result['next'])

    def test_hints_name_publish_design_only_when_the_agent_has_it(self):
        offered = frozenset({'find_designs', 'submit_draft'})
        result = call(AddonHome(FakeAddon(), offered), 'find_designs', {'entity_id': 'cover.garage_door'})['structuredContent']
        self.assertNotIn('publish_design', result['next'])
        self.assertIn('Card Studio', result['next'])

    def test_submit_draft_sends_the_agent_to_publish_an_unpublished_own_design(self):
        addon = FakeAddon()
        addon.published = [{'entry': {'key': {**TILE_KEY, 'variant': 'mine-x'}, 'designId': 'user:dial-2'},
                            'sourceDesignId': 'dial-2'}]

        async def published():
            return {}
        config = {'views': [{'cards': [
            {'type': 'custom:remote-compose-card', 'card': {'type': 'tile', 'entity': 'cover.garage_door'},
             'design_id': 'user:door-1'},
            {'type': 'custom:remote-compose-card', 'card': {'type': 'tile', 'entity': 'cover.garage_door'},
             'design_id': 'user:dial-2'}]}]}
        for offered, named in ((None, True), (frozenset({'submit_draft'}), False)):
            home = AddonHome(addon, offered)
            home.published_designs = published
            out = call(home, 'submit_draft', {'session_id': 's1', 'config': config})['structuredContent']
            # The published one draws for them: no warning. The other one is theirs to publish.
            self.assertEqual(len(out['warnings']), 1, out['warnings'])
            self.assertIn('user:door-1', out['warnings'][0])
            self.assertEqual('publish_design' in out['warnings'][0], named)
            self.assertEqual('publish_design' in out.get('next', ''), named)
            self.assertEqual(out['draft_id'], 'd1')

        # Once published, the draft draws: no warnings at all.
        call(AddonHome(addon), 'publish_design', {'design': 'user:door-1', 'entity_id': 'cover.garage_door'})
        home = AddonHome(addon)
        home.published_designs = published
        self.assertNotIn('warnings', call(home, 'submit_draft', {'session_id': 's1', 'config': config})['structuredContent'])


class AddonDesignsTest(unittest.TestCase):
    def test_card_style_reads_a_design_key_theme(self):
        self.assertEqual(addon_designs.card_style('baked:Terrazzo:dark'), 'classic')
        self.assertEqual(addon_designs.card_style('style:neon:light'), 'neon')
        self.assertEqual(addon_designs.card_style('baked:Terrazzo:dark:retro'), 'retro')

    def test_a_card_whose_key_cant_be_told_is_refused(self):
        designs = addon_designs.AddonDesigns(FakeAddon().request)
        with self.assertRaises(addon_designs.Refused) as refused:
            asyncio.run(designs.publish('door-1', {'type': 'tile', 'entity': 'cover.x'}, {}))
        self.assertIn('exact design', str(refused.exception))


def keyed(card_type, theme, shape):
    return {'designId': 'x', 'key': {'cardType': card_type, 'surface': 'mobile-app', 'theme': theme, 'shape': shape}}


class PublishedStyleTest(unittest.TestCase):
    """Every config a tool offers names the card style its design is published under, and is
    offered only for a card a published key fits."""

    BRAUN_ONLY = {'designs': [
        {**keyed('tile', 'style:braun:light', 'device_class=garage;domain=cover;state_icon=garage'), 'designId': 'user:door-shared', 'title': 'Shared door'},
        {**keyed('tile', 'style:braun:dark', 'device_class=garage;domain=cover;state_icon=garage'), 'designId': 'user:door-shared'},
        {**keyed('tile', 'baked:Material3:light', 'device_class=garage;domain=cover;state_icon=garage'), 'designId': 'user:both'},
        {**keyed('tile', 'style:braun:light', 'device_class=garage;domain=cover;state_icon=garage'), 'designId': 'user:both'},
        # A Wear widget key says nothing about the phone card.
        {**keyed('tile', 'baked:Material3:light', 'domain=light'), 'designId': 'user:door-shared',
         'key': {'cardType': 'tile', 'surface': 'wear-widget', 'theme': 'baked:Material3:light', 'shape': 'domain=light'}},
    ]}

    def home(self):
        home = FakeHome()
        published = mcp.published_designs(json.dumps(self.BRAUN_ONLY))

        async def lookup():
            return published
        home.published_designs = lookup
        return home

    def test_the_manifest_summary_keeps_each_phone_key_with_its_style(self):
        published = mcp.published_designs(json.dumps(self.BRAUN_ONLY))
        self.assertEqual(published['user:door-shared']['card_type'], 'tile')
        self.assertEqual(published['user:door-shared']['title'], 'Shared door')
        self.assertEqual(published['user:door-shared']['keys'],
                         [{'card_type': 'tile', 'card_style': 'braun', 'shape': 'device_class=garage;domain=cover;state_icon=garage'}])

    def test_a_shared_design_looked_up_by_url_carries_its_style_and_prefers_classic(self):
        home = self.home()
        out = call(home, 'find_designs', {'query': 'https://ui.coo.ee/door-shared', 'entity_id': 'cover.garage_door'})['structuredContent']
        self.assertEqual(out['designs'][0]['config']['card_style'], 'braun')
        both = call(home, 'find_designs', {'query': 'user:both', 'entity_id': 'cover.garage_door'})['structuredContent']
        self.assertNotIn('card_style', both['designs'][0]['config'])

    def test_a_shared_design_published_for_another_card_offers_no_config(self):
        out = call(self.home(), 'find_designs', {'query': 'user:door-shared', 'entity_id': 'light.kitchen'})['structuredContent']
        design = out['designs'][0]
        self.assertNotIn('config', design)
        self.assertFalse(design['draws_for_this_card'])
        self.assertIn("won't draw", out['next'])

    def test_submit_draft_warns_of_a_card_no_published_key_fits(self):
        home = self.home()

        def draft(design_id, entity_id='cover.garage_door', **extra):
            return {'views': [{'cards': [{'type': 'custom:remote-compose-card', 'design_id': design_id,
                                          'card': {'type': 'tile', 'entity': entity_id}, **extra}]}]}
        def warnings(config):
            return call(home, 'submit_draft', {'session_id': 's1', 'config': config})['structuredContent'].get('warnings', [])
        self.assertEqual(warnings(draft('user:door-shared', card_style='braun')), [])
        # Without card_style it draws classic, where it isn't published.
        missing = warnings(draft('user:door-shared'))
        self.assertEqual(len(missing), 1)
        self.assertIn('braun', missing[0])
        self.assertIn('card_style', missing[0])
        # Another kind of entity: no key fits.
        self.assertIn('light.kitchen', warnings(draft('user:door-shared', 'light.kitchen', card_style='braun'))[0])
        self.assertEqual(warnings(draft('user:both')), [])

    def test_submit_draft_warns_of_an_own_design_published_in_another_style(self):
        addon = FakeAddon()
        addon.published = [{'entry': {'key': {**TILE_KEY, 'theme': 'style:braun:light', 'variant': 'mine-x'},
                                      'designId': 'user:door-1'}, 'sourceDesignId': 'door-1'}]
        home = AddonHome(addon)

        async def published():
            return {}
        home.published_designs = published
        config = {'views': [{'cards': [{'type': 'custom:remote-compose-card', 'design_id': 'user:door-1',
                                        'card': {'type': 'tile', 'entity': 'cover.garage_door'}}]}]}
        out = call(home, 'submit_draft', {'session_id': 's1', 'config': config})['structuredContent']
        self.assertEqual(len(out['warnings']), 1)
        self.assertIn('braun', out['warnings'][0])
        self.assertIn('publish_design', out['warnings'][0])
        config['views'][0]['cards'][0]['card_style'] = 'braun'
        self.assertNotIn('warnings', call(home, 'submit_draft', {'session_id': 's1', 'config': config})['structuredContent'])

    def test_a_pack_found_by_words_is_bound_only_to_an_entity_its_device_class_fits(self):
        # The garage pack's key is device_class=garage: a gate cover found by words isn't bound.
        home = FakeHome()
        gate = call(home, 'find_designs', {'entity_id': 'cover.side_gate', 'query': 'wall console'})['structuredContent']
        pack = next(d for d in gate['designs'] if d['design_id'] == 'pack:garage-door-controls-skeuomorphic')
        self.assertNotIn('entity', pack['config']['card'])
        garage = call(home, 'find_designs', {'entity_id': 'cover.garage_door', 'query': 'wall console'})['structuredContent']
        pack = next(d for d in garage['designs'] if d['design_id'] == 'pack:garage-door-controls-skeuomorphic')
        self.assertEqual(pack['config']['card']['entity'], 'cover.garage_door')
        # Packs are published in every card style, classic among them: no card_style to name.
        self.assertNotIn('card_style', pack['config'])

    def test_the_card_guide_says_to_keep_card_style(self):
        self.assertTrue(any('card_style' in rule for rule in mcp.CARD_GUIDE['remote_compose']))


def state(entity_id, value='on', **attributes):
    return {'entity_id': entity_id, 'state': value, 'attributes': attributes}


class CardDesignPropertiesTest(unittest.TestCase):
    """`mcp.card_design_properties` mirrors each wrapped converter's `designProperties()`
    (rc-converter: TileCardConverter, ButtonCardConverter, EntityCardConverter,
    GaugeCardConverter, through EntityDesign and framedDesignProperties), and
    `selectedDesignKeyFor`'s tile fallback for a card with no shape of its own."""

    U = 'unchecked'
    CASES = [
        # (name, card, entity, expected card type and properties, or None: no design draws it)
        ('tile light', {'type': 'tile', 'entity': 'light.a'}, state('light.a'), ('tile', {'domain': 'light'})),
        ('tile icons', {'type': 'tile', 'entity': 'light.a', 'icon': ' mdi:lamp '},
         state('light.a', icon=' MDI:Bulb '), ('tile', {'domain': 'light', 'icon': 'mdi:bulb', 'card_icon': 'mdi:lamp'})),
        ('tile colour', {'type': 'tile', 'entity': 'light.a', 'color': ' red '}, state('light.a'),
         ('tile', {'domain': 'light', 'color': 'red'})),
        ('tile meter by class', {'type': 'tile', 'entity': 'sensor.t'},
         state('sensor.t', '21', device_class='temperature', unit_of_measurement='°C'),
         ('tile', {'domain': 'sensor', 'device_class': 'temperature', 'unit': '°C'})),
        ('tile meter by unit', {'type': 'tile', 'entity': 'sensor.p'}, state('sensor.p', '5', unit_of_measurement='%'),
         ('tile', {'domain': 'sensor', 'unit': '%'})),
        ('tile energy has no meter', {'type': 'tile', 'entity': 'sensor.e'},
         state('sensor.e', '5', device_class='energy', unit_of_measurement='kWh'),
         ('tile', {'domain': 'sensor', 'device_class': 'energy'})),
        ('tile generic reading', {'type': 'tile', 'entity': 'sensor.c'}, state('sensor.c', '400', unit_of_measurement='ppm'),
         ('tile', {'domain': 'sensor'})),
        ('tile cover glyph', {'type': 'tile', 'entity': 'cover.g'}, state('cover.g', 'closed', device_class='garage'),
         ('tile', {'domain': 'cover', 'device_class': 'garage', 'state_icon': U})),
        ('tile unavailable', {'type': 'tile', 'entity': 'light.a'}, state('light.a', 'unavailable'),
         ('tile', {'domain': 'light', 'unavailable': '1'})),
        ('tile layout keys', {'type': 'tile', 'entity': 'light.a', 'grid_options': {'columns': 6}}, state('light.a'),
         ('tile', {'domain': 'light'})),
        ('tile features: the plain tile', {'type': 'tile', 'entity': 'light.a', 'features': [{'type': 'toggle'}]},
         state('light.a'), ('tile', {'domain': 'light'})),
        ('tile climate', {'type': 'tile', 'entity': 'climate.a'}, state('climate.a', 'heat'), None),
        ('button', {'type': 'button', 'entity': 'switch.a'}, state('switch.a'), ('button', {'domain': 'switch', 'show_name': '1'})),
        ('button no name', {'type': 'button', 'entity': 'switch.a', 'show_name': False}, state('switch.a'),
         ('button', {'domain': 'switch', 'show_name': '0'})),
        ('button cover: the tile', {'type': 'button', 'entity': 'cover.g'}, state('cover.g', 'open'),
         ('tile', {'domain': 'cover', 'state_icon': U})),
        ('entity', {'type': 'entity', 'entity': 'binary_sensor.d'}, state('binary_sensor.d', 'off', device_class='door'),
         ('entity', {'domain': 'binary_sensor', 'device_class': 'door'})),
        ('entity light has no device_class', {'type': 'entity', 'entity': 'light.a'}, state('light.a', device_class='x'),
         ('entity', {'domain': 'light'})),
        ('gauge unit', {'type': 'gauge', 'entity': 'sensor.t', 'min': 0, 'max': 40, 'severity': {'green': 10}},
         state('sensor.t', '21', unit_of_measurement='°C'), ('gauge', {'domain': 'sensor', 'has_unit': '1'})),
        ('gauge no unit', {'type': 'gauge', 'entity': 'input_number.n'}, state('input_number.n', '3'),
         ('gauge', {'domain': 'input_number', 'has_unit': '0'})),
        ('gauge card unit', {'type': 'gauge', 'entity': 'input_number.n', 'unit': 'x'}, state('input_number.n', '3'),
         ('gauge', {'domain': 'input_number', 'has_unit': '1'})),
        ('gauge unknown severity: no tile for its domain', {'type': 'gauge', 'entity': 'input_number.n', 'severity': {'blue': 1}},
         state('input_number.n', '3'), None),
        ('no entity state', {'type': 'tile', 'entity': 'light.gone'}, None, None),
    ]

    def test_each_converter_property(self):
        for name, card, entity, expected in self.CASES:
            found = mcp.card_design_properties(card, entity)
            if found is not None:
                found = (found[0], {k: (self.U if v is mcp.UNCHECKED else v) for k, v in found[1].items()})
            self.assertEqual(found, expected, name)

    def test_accepts_needs_the_same_names_and_equal_or_any_values(self):
        sensor = state('sensor.t', '70', device_class='temperature', unit_of_measurement='°F')
        celsius = {'card_type': 'tile', 'shape': 'device_class=temperature;domain=sensor;unit=°C'}
        any_unit = {'card_type': 'tile', 'shape': 'device_class=temperature;domain=sensor;unit=*'}
        no_unit = {'card_type': 'tile', 'shape': 'device_class=temperature;domain=sensor'}
        extra = {'card_type': 'tile', 'shape': 'color=red;device_class=temperature;domain=sensor;unit=°F'}
        card = {'type': 'tile', 'entity': 'sensor.t'}
        self.assertFalse(mcp.published_key_fits(celsius, card, sensor))   # A °C design on a °F sensor.
        self.assertTrue(mcp.published_key_fits(any_unit, card, sensor))
        self.assertFalse(mcp.published_key_fits(no_unit, card, sensor))   # The card has unit, the key doesn't.
        self.assertFalse(mcp.published_key_fits(extra, card, sensor))     # The key has color, the card doesn't.
        # A glyph this home can't work out is left to publish_design's resolve.
        door = state('cover.g', 'closed', device_class='garage')
        self.assertTrue(mcp.published_key_fits(
            {'card_type': 'tile', 'shape': 'device_class=garage;domain=cover;state_icon=garage'}, {'type': 'tile', 'entity': 'cover.g'}, door))
        self.assertIn('state_icon', mcp.UNCHECKABLE_PROPERTIES)

    def test_a_meter_design_is_not_offered_for_a_sensor_in_another_unit(self):
        addon = FakeAddon()
        addon.published = [{'entry': {'key': {**TILE_KEY, 'shape': 'device_class=temperature;domain=sensor;unit=°C',
                                              'variant': 'mine-x'}, 'designId': 'user:door-1'}, 'sourceDesignId': 'door-1'}]
        home = AddonHome(addon)
        home.entities.append(ha_entity('sensor.outside', 'Outside', '70', device_class='temperature', unit_of_measurement='°F'))
        mine = call(home, 'find_designs', {'entity_id': 'sensor.outside'})['structuredContent']['your_designs']
        door = next(d for d in mine if d['design_id'] == 'user:door-1')
        self.assertFalse(door['draws_for_this_card'])


if __name__ == '__main__':
    unittest.main()
