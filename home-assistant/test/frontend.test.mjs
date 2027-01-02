// Real TS-player rendering with HA's native <ha-card> already registered. No real credentials.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync, mkdirSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
const root = fileURLToPath(new URL('../../', import.meta.url));
const { chromium } = await import(process.env.PLAYWRIGHT_MODULE ?? `${root}embed/node_modules/playwright/index.mjs`);
const playerPath = process.env.RC_PLAYER_JS ?? `${root}design-server/build/generated/embed/embed/v1/rc-player.js`;
if (!existsSync(playerPath)) throw new Error('Build the TS player or set RC_PLAYER_JS');
const template = readFileSync(`${root}design-server/src/test/resources/tile-light.rc`);
const sha = createHash('sha256').update(template).digest('hex');
// Keep a real RC document but declare one string only its converter could provide.
const unsupportedTemplate = Buffer.from(template);
const variableOffset = unsupportedTemplate.indexOf(Buffer.from('light.s0.name'));
assert.ok(variableOffset >= 0);
Buffer.from('card.bad.name').copy(unsupportedTemplate, variableOffset);
const unsupportedSha = createHash('sha256').update(unsupportedTemplate).digest('hex');
const frontend = `${root}custom_components/terrazzo/frontend/`;

['library', 'local-url', 'remote-url'].forEach((source) => test(`HA custom card uses signed-in state/actions, updates live and renders real RC bytes (${source})`, async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 640, height: 360 }, deviceScaleFactor: 1 });
    const errors = [];
    const templateRequests = [];
    page.on('pageerror', (e) => errors.push(e.message));
    await page.route('https://templates.test/**', (route) => {
      templateRequests.push(route.request().url());
      return route.fulfill({ body: template, contentType: 'application/octet-stream',
        headers: { 'Access-Control-Allow-Origin': '*' } });
    });
    await page.route('https://ha.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) {
        const name = path.split('/').pop();
        const file = name === 'ha-card.js' ? `${root}embed/ha-card.js` : name === 'rc-player.js' ? playerPath : `${frontend}${name}`;
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(file) });
      }
      if (path.endsWith('.rc')) {
        templateRequests.push(route.request().url());
        return route.fulfill({ body: path.endsWith(`${unsupportedSha}.rc`) ? unsupportedTemplate : template, contentType: 'application/octet-stream' });
      }
      if (path === '/api/cards/resolve') throw new Error('explicit templates must bypass the resolver');
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8"><style>body{font:16px system-ui;background:#f4f4f4;margin:24px}remote-compose-card{width:400px;background:white;border-radius:16px}</style>
        <p>Home Assistant · Remote Compose</p><script>window.NativeHaCard = class extends HTMLElement {}; customElements.define('ha-card', NativeHaCard);</script>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(async ({sha, source}) => {
      await customElements.whenDefined('remote-compose-card');
      window.calls = [];
      window.moreInfo = [];
      window.hassFixture = {
        states: { 'light.kitchen': { state: 'off', attributes: { friendly_name: 'Kitchen' } } },
        themes: { darkMode: false }, user: { id: 'limited-user' },
        callService: async (...args) => window.calls.push(args),
      };
      const card = document.createElement('remote-compose-card');
      const templateConfig = source === 'library' ? { library: 'https://ha.test/designs/v1/', design: sha }
        : { template_url: source === 'local-url' ? '/local/cards/kitchen.rc' : 'https://templates.test/kitchen.rc' };
      card.setConfig({ type: 'custom:remote-compose-card', ...templateConfig,
        card: { type: 'tile', entity: 'light.kitchen', tap_action: { action: 'toggle' } } });
      card.hass = window.hassFixture;
      card.addEventListener('hass-more-info', (e) => moreInfo.push(e.detail.entityId));
      document.body.append(card);
      window.card = card;
    }, {sha, source});
    await page.waitForFunction(() => card.dataset.status === 'live' && card.player);
    assert.ok(templateRequests.includes(source === 'library' ? `https://ha.test/designs/v1/blobs/${sha}.rc`
      : source === 'local-url' ? 'https://ha.test/local/cards/kitchen.rc' : 'https://templates.test/kitchen.rc'));
    assert.equal(await page.evaluate(() => customElements.get('ha-card') === customElements.get('remote-compose-card')), false);
    await page.waitForFunction(() => card.pushed.get('USER:light.s0.state') === 'Off');
    const canvas = page.locator('remote-compose-card canvas');
    const before = await canvas.screenshot();
    const evidence = `${process.env.HA_PLUGIN_EVIDENCE ?? `${root}build/ha-plugin-evidence`}${source === 'library' ? '' : `/${source}`}`;
    mkdirSync(evidence, { recursive: true });
    await page.screenshot({ path: `${evidence}/card-before.png` });
    // A real document tap routes to hass.callService with the viewer's connection.
    await canvas.click({ position: { x: 100, y: 35 } });
    await page.waitForFunction(() => calls.length === 1);
    assert.deepEqual(await page.evaluate(() => calls[0]), ['homeassistant', 'toggle', {}, {entity_id: 'light.kitchen'}]);
    await page.evaluate(() => {
      hassFixture.states = { 'light.kitchen': { state: 'on', attributes: { friendly_name: 'Kitchen' } } };
      card.hass = { ...hassFixture };
    });
    await page.waitForFunction(() => card.pushed.get('USER:light.s0.state') === 'On');
    assert.notDeepEqual(await canvas.screenshot(), before);
    await page.screenshot({ path: `${evidence}/card-after.png` });
    await page.evaluate(() => card.tap({kind:'MoreInfo', entityId:'light.kitchen'}));
    assert.deepEqual(await page.evaluate(() => moreInfo), ['light.kitchen']);
    await page.evaluate(async () => {
      card.config.card.tap_action = { action: 'perform-action', perform_action: 'light.turn_on',
        target: {area_id:['kitchen','hall']}, confirmation: {text:'Confirm lights'} };
      const action = {kind:'CallService', domain:'light', service:'turn_on',serviceData:{brightness:128}};
      window.confirm = () => false;
      await card.tap(action);
      window.confirm = () => true;
      await card.tap(action);
    });
    assert.equal(await page.evaluate(() => calls.length), 2, 'cancelled confirmation must not call HA');
    assert.deepEqual(await page.evaluate(() => calls[1]), ['light','turn_on',{brightness:128},{area_id:['kitchen','hall']}]);
    await page.evaluate(async () => {
      card.config.card.tap_action = {action:'toggle'};
      card._hass.callService = async () => { throw new Error('Unauthorized'); };
      await card.tap({kind:'Toggle', entityId:'light.kitchen'});
    });
    assert.match(await page.locator('remote-compose-card .status').textContent(), /Unauthorized/);
    // Removing an entity must clear it, not retain the old live value.
    await page.evaluate(() => { card.hass = {...hassFixture, states:{}}; });
    assert.equal(await page.evaluate(() => card.pushed.get('USER:light.s0.state')), 'Unavailable');
    assert.deepEqual(errors, []);
    assert.deepEqual(await page.evaluate(() => Object.keys(localStorage)), []);
    await page.evaluate(() => {
      window.loadCardHelpers = async () => ({
        createCardElement: (config) => Object.assign(document.createElement('div'), {config}),
      });
      card.hass = {...hassFixture, user:{...hassFixture.user, is_admin:true}};
    });
    await page.evaluate(({source, unsupportedSha}) => card.setConfig(source === 'library'
      ? {...card.config, design: unsupportedSha}
      : {...card.config, template_url: `/local/cards/${unsupportedSha}.rc`}), {source, unsupportedSha});
    // Home Assistant's own card stands in, and an administrator is told why.
    await page.waitForFunction(() => card.dataset.status === 'home-assistant');
    assert.match(await page.locator('remote-compose-card .status').textContent(), /information this page can't give it/);
    assert.deepEqual(await page.evaluate(() => card.ownCard.config), await page.evaluate(() => card.config.card));
    assert.equal(await page.evaluate(() => card.player), null, 'never show fixture values from an incompatible template');
    // Its controls call Home Assistant themselves, so a read-only card takes no input at all.
    const standsInInert = async (wanted) => {
      await page.waitForFunction(() => card.dataset.status === 'home-assistant' && card.ownCard);
      assert.equal(await page.evaluate(() => card.ownCard.inert), wanted);
    };
    await standsInInert(false);
    await page.evaluate(() => card.setAttribute('read-only', ''));
    assert.equal(await page.evaluate(() => card.ownCard?.inert ?? true), true);
    await standsInInert(true);
    await page.evaluate(() => { card.removeOwnCard(); return card.showOwnCard(); });
    await standsInInert(true);
    await page.evaluate(() => card.removeAttribute('read-only'));
    await standsInInert(false);
    // HA can also lazy-load its chrome after the resource; do not claim its tag first.
    const early = await browser.newPage();
    await early.route('https://early.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) return route.fulfill({contentType:'text/javascript',body:readFileSync(
        path.endsWith('/ha-card.js') ? `${root}embed/ha-card.js` : `${frontend}remote-compose-card.js`)});
      return route.fulfill({contentType:'text/html',body:'<script type="module" src="/remote-compose-card.js"></script>'});
    });
    await early.goto('https://early.test/');
    await early.evaluate(() => customElements.whenDefined('remote-compose-card'));
    assert.equal(await early.evaluate(() => !!customElements.get('ha-card')), false);
    await early.close();
  } finally { await browser.close(); }
}));

test('panel passes only same-origin session capability, refreshes auth and cleans up iframe', async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage();
    await page.route('https://ha.test/**', (route) => {
      if (route.request().url().endsWith('terrazzo-panel.js')) return route.fulfill({
        contentType: 'text/javascript', body: readFileSync(`${frontend}terrazzo-panel.js`) });
      return route.fulfill({ contentType: 'text/html', body: '<script type="module" src="/terrazzo-static/terrazzo-panel.js"></script>' });
    });
    await page.goto('https://ha.test/terrazzo');
    const result = await page.evaluate(async () => {
      await customElements.whenDefined('terrazzo-panel');
      const panel = document.createElement('terrazzo-panel');
      const auth = { expired: true, accessToken: 'expired-fixture', async refreshAccessToken() { this.accessToken = 'fresh-fixture'; this.expired = false; } };
      panel.hass = { auth }; panel.panel = {config:{dashboard:'wall-panel', version:'1.2.3'}};
      document.body.append(panel);
      const token = await panel.frame.terrazzoHost.getAccessToken();
      const path = panel.frame.src;
      const dashboard = panel.frame.terrazzoHost.getDashboard();
      const height = panel.frame.getBoundingClientRect().height;
      const viewportHeight = window.innerHeight;
      panel.remove();
      let denied = false;
      try { await panel.frame.terrazzoHost.getAccessToken(); } catch { denied = true; }
      document.body.append(panel);
      return {height, viewportHeight, fresh: token === 'fresh-fixture', path, dashboard, denied, reattached: panel.frame.src};
    });
    assert.equal(result.height, result.viewportHeight, 'panel must fill HA height without a percentage-height ancestor');
    assert.equal(result.fresh, true);
    assert.equal(result.path, 'https://ha.test/terrazzo-static/wasm/index.html?ha-panel&v=1.2.3');
    assert.equal(result.dashboard, 'wall-panel');
    assert.deepEqual(await page.evaluate(() => {
      const panel = document.querySelector('terrazzo-panel');
      history.replaceState(null, '', '/terrazzo?dashboard=second-panel');
      const explicit = panel.frame.terrazzoHost.getDashboard();
      history.replaceState(null, '', '/terrazzo?dashboard=');
      const picker = panel.frame.terrazzoHost.getDashboard();
      history.replaceState(null, '', '/terrazzo');
      return {explicit, picker, configured: panel.frame.terrazzoHost.getDashboard()};
    }), {explicit:'second-panel', picker:'', configured:'wall-panel'});
    // An agent's link to a draft opens once, and leaves the rest of the address alone.
    assert.deepEqual(await page.evaluate(() => {
      const { takeDraft } = document.querySelector('terrazzo-panel').frame.terrazzoHost;
      history.replaceState(null, '', '/terrazzo?dashboard=garden&draft=aB3_-x');
      const first = takeDraft();
      const left = location.search;
      const again = takeDraft();
      history.replaceState(null, '', '/terrazzo?draft=%3Cscript%3E');
      const odd = takeDraft();
      history.replaceState(null, '', '/terrazzo');
      return {first, left, again, odd};
    }), {first:'aB3_-x', left:'?dashboard=garden', again:'', odd:''});
    assert.deepEqual(await page.evaluate(() => {
      const panel = document.querySelector('terrazzo-panel');
      const narrowEvents = [];
      let menuToggles = 0;
      const viewEvents = [];
      panel.addEventListener('hass-toggle-menu', () => { menuToggles++; });
      panel.frame.terrazzoHost.setNarrowListener((v) => narrowEvents.push(v));
      panel.frame.terrazzoHost.setViewPathListener((v) => viewEvents.push(v));
      panel.narrow = true;
      panel.frame.terrazzoHost.toggleMenu();
      panel.panel = { url_path: 'terrazzo-wall', config: { dashboard: 'wall-panel', pinned_dashboard: true, terrazzo_managed: true, version: '1.2.3' } };
      panel.hass = {
        auth: panel._hass.auth,
        panels: {
          'terrazzo-wall': panel._panel,
        },
      };
      history.replaceState(null, '', '/terrazzo-wall/kitchen?wall');
      panel.route = { path: '/kitchen' };
      const initialView = panel.frame.terrazzoHost.getViewPath();
      panel.frame.terrazzoHost.setViewPath('living');
      const updatedUrl = location.pathname + location.search;
      return {
        isNarrow: panel.frame.terrazzoHost.isNarrow(),
        narrowEvents,
        menuToggles,
        pinned: panel.frame.terrazzoHost.isPinnedDashboard(),
        initialView,
        viewEvents,
        updatedUrl,
      };
    }), {
      isNarrow: true,
      narrowEvents: [true],
      menuToggles: 1,
      pinned: true,
      initialView: 'kitchen',
      viewEvents: ['kitchen'],
      updatedUrl: '/terrazzo-wall/living?wall',
    });
    assert.equal(result.denied, true);
    assert.equal(result.reattached, result.path);
  } finally { await browser.close(); }
});

// A gauge's range, bands and range line are card-level bindings no slot provides: the template
// carries a binding recipe (`meta.binding_recipe`, CardBindingRecipe in ha-model) that computes
// them here. Captured by rc-converter's CardBindingRecipeTemplateTest; checked by design-server's
// RecipeFixtureTest.
const gaugeTemplate = readFileSync(`${root}design-server/src/test/resources/gauge-unit.rc`);
// The same document with its recipe renamed away: nothing then supplies `card.min` and friends.
const gaugeWithoutRecipe = Buffer.from(gaugeTemplate);
const recipeOffset = gaugeWithoutRecipe.indexOf(Buffer.from('meta.binding_recipe'));
assert.ok(recipeOffset >= 0, 'the gauge fixture carries a recipe');
Buffer.from('card.binding_recipe').copy(gaugeWithoutRecipe, recipeOffset);

test('HA custom card computes a gauge template\'s card-level bindings from its recipe', async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 640, height: 360 }, deviceScaleFactor: 1 });
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));
    await page.route('https://ha.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) {
        const name = path.split('/').pop();
        const file = name === 'ha-card.js' ? `${root}embed/ha-card.js` : name === 'rc-player.js' ? playerPath : `${frontend}${name}`;
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(file) });
      }
      if (path.endsWith('.rc')) {
        return route.fulfill({ body: path.endsWith('no-recipe.rc') ? gaugeWithoutRecipe : gaugeTemplate, contentType: 'application/octet-stream' });
      }
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8"><style>body{margin:24px}remote-compose-card{width:400px}</style>
        <script>customElements.define('ha-card', class extends HTMLElement {});</script>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(async () => {
      await customElements.whenDefined('remote-compose-card');
      const card = document.createElement('remote-compose-card');
      card.setConfig({ type: 'custom:remote-compose-card', template_url: '/local/cards/gauge.rc',
        card: { type: 'gauge', entity: 'sensor.print_progress', name: 'Progress', min: 0, max: 100, severity: { green: 50, red: 90 } } });
      card.hass = { states: { 'sensor.print_progress': { state: '42', attributes: { unit_of_measurement: '%', friendly_name: 'Print progress' } } },
        themes: { darkMode: false }, user: { id: 'limited-user' }, callService: async () => {} };
      document.body.append(card);
      window.card = card;
    });
    await page.waitForFunction(() => card.dataset.status === 'live' && card.player);
    const pushed = await page.evaluate(() => Object.fromEntries(card.pushed));
    assert.equal(pushed['USER:card.min'], 0);
    assert.equal(pushed['USER:card.max'], 100);
    assert.equal(pushed['USER:card.severity_green'], 50);
    assert.equal(pushed['USER:card.severity_red'], 90);
    assert.equal(pushed['USER:card.severity_yellow'], Math.fround(1e30));
    assert.equal(pushed['USER:sensor.s0.numeric_state'], 42);
    assert.equal(pushed['USER:card.range'], '0 – 100 %');
    assert.equal(pushed['USER:sensor.s0.name'], 'Progress');
    // The sweep animates to a pushed value; let it settle before keeping the picture.
    await page.waitForTimeout(1500);
    const evidence = process.env.HA_PLUGIN_EVIDENCE ?? `${root}build/ha-plugin-evidence`;
    mkdirSync(evidence, { recursive: true });
    await page.screenshot({ path: `${evidence}/gauge-recipe.png` });
    // Live: a new state and a non-numeric one (which sits at min) both reach the template.
    const before = await page.locator('remote-compose-card canvas').screenshot();
    await page.evaluate(() => {
      card.hass = { ...card._hass, states: { 'sensor.print_progress': { state: '97', attributes: { unit_of_measurement: '%' } } } };
    });
    await page.waitForFunction(() => card.pushed.get('USER:sensor.s0.numeric_state') === 97);
    assert.notDeepEqual(await page.locator('remote-compose-card canvas').screenshot(), before);
    await page.evaluate(() => {
      card.hass = { ...card._hass, states: { 'sensor.print_progress': { state: 'unavailable', attributes: {} } } };
    });
    await page.waitForFunction(() => card.pushed.get('USER:sensor.s0.numeric_state') === 0);
    // Without the recipe the same template is rejected, never shown with the library's fixture values.
    await page.evaluate(() => {
      window.loadCardHelpers = async () => ({ createCardElement: () => document.createElement('div') });
      card.hass = { ...card._hass, user: { ...card._hass.user, is_admin: true } };
      card.setConfig({ ...card.config, template_url: '/local/cards/no-recipe.rc' });
    });
    await page.waitForFunction(() => card.dataset.status === 'home-assistant');
    assert.match(await page.locator('remote-compose-card .status').textContent(), /information this page can't give it/);
    assert.equal(await page.evaluate(() => card.player), null);
    assert.deepEqual(errors, []);
  } finally {
    await browser.close();
  }
});

test('a photo design that reads its cell size and the sun is drawn, and follows both entities', async () => {
  const garage = readFileSync(`${root}app/src/test/resources/designs/garage-photo-controls.rc`);
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 640, height: 600 }, deviceScaleFactor: 1 });
    const errors = [];
    const players = [];
    page.on('pageerror', (e) => errors.push(e.message));
    await page.route('https://ha.test/**', (route) => {
      const url = new URL(route.request().url());
      if (url.pathname.endsWith('.js')) {
        const name = url.pathname.split('/').pop();
        if (name === 'rc-player.js') players.push(url.search);
        if (name === 'remote-compose-card.js') {
          // As packaged: the import names the release (scripts/package-home-assistant.py).
          return route.fulfill({ contentType: 'text/javascript', body: readFileSync(`${frontend}${name}`, 'utf8')
            .replace('./ha-card.js?register=false', './ha-card.js?register=false&v=1.2.3') });
        }
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(name === 'ha-card.js' ? `${root}embed/ha-card.js` : playerPath) });
      }
      if (url.pathname.endsWith('.rc')) return route.fulfill({ body: garage, contentType: 'application/octet-stream' });
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8"><style>remote-compose-card{width:390px}</style>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(async () => {
      await customElements.whenDefined('remote-compose-card');
      const card = document.createElement('remote-compose-card');
      card.setConfig({ type: 'custom:remote-compose-card', template_url: '/local/garage.rc',
        card: { type: 'tile', entity: 'cover.garage', features: [{ type: 'cover-open-close' }] } });
      window.hassWith = (position, elevation) => ({
        states: {
          'cover.garage': { state: position ? 'open' : 'closed', attributes: { device_class: 'garage', current_position: position } },
          'sun.sun': { state: elevation > 0 ? 'above_horizon' : 'below_horizon', attributes: { elevation } },
        },
        themes: { darkMode: false }, user: { id: 'viewer', is_admin: true },
      });
      card.hass = hassWith(0, 30);
      document.body.append(card);
      window.card = card;
    });
    await page.waitForFunction(() => ['live', 'home-assistant', 'error'].includes(card.dataset.status));
    assert.equal(await page.evaluate(() => `${card.dataset.status}${card.statusLine.textContent}`), 'live');
    assert.deepEqual(players, ['?v=1.2.3'], "the release's own player");
    assert.equal(await page.evaluate(() => card.pushed.get('HA:sun.sun.elevation')), 30);
    assert.equal(await page.evaluate(() => [...card.pushed.keys()].some((key) => key.startsWith('USER:HA:') || key.includes('__cell'))), false);
    const wide = await page.evaluate(() => card.offsetHeight);
    assert.ok(wide > 150 && wide < 600, `the photo's own height, not ${wide}`);
    // Its height follows the card's width both ways.
    for (const width of [260, 390]) {
      await page.evaluate((width) => { card.style.width = `${width}px`; }, width);
      await page.waitForTimeout(500);
      const height = await page.evaluate(() => card.offsetHeight);
      assert.ok(Math.abs(height - wide * width / 390) <= 2, `${height} px tall at ${width} px wide`);
    }
    const canvas = page.locator('remote-compose-card canvas');
    const day = await canvas.screenshot();
    await page.evaluate(() => { card.hass = hassWith(0, -20); });
    await page.waitForTimeout(1000);
    const night = await canvas.screenshot();
    assert.notDeepEqual(day, night, 'darker after dusk');
    await page.evaluate(() => { card.hass = hassWith(100, -20); });
    await page.waitForTimeout(1000);
    assert.notDeepEqual(night, await canvas.screenshot(), 'the door follows its position');
    assert.deepEqual(errors, []);
  } finally { await browser.close(); }
});

test('two Lovelace resources for the card at different URLs register it once', async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));
    await page.route('https://ha.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) {
        const name = path.split('/').pop();
        const file = name === 'ha-card.js' ? `${root}embed/ha-card.js` : name === 'rc-player.js' ? playerPath : `${frontend}${name}`;
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(file) });
      }
      // Terrazzo's resource, and the user's own whose query makes it a second copy.
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8">
        <script>window.NativeHaCard = class extends HTMLElement {}; customElements.define('ha-card', NativeHaCard);</script>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>
        <script type="module" src="/terrazzo-static/remote-compose-card.js?v=old"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(() => customElements.whenDefined('remote-compose-card'));
    await page.waitForLoadState('load');
    const pickerEntries = await page.evaluate(() => window.customCards.filter((card) => card.type === 'remote-compose-card').length);
    assert.equal(pickerEntries, 1, 'one card picker entry');
    assert.deepEqual(errors, []);
  } finally { await browser.close(); }
});

async function wallPanelPage(browser, query) {
  const page = await browser.newPage({ viewport: { width: 800, height: 480 } });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.addInitScript(() => {
    window.wakeLocks = 0;
    window.wakeLockReleases = 0;
    window.wakeLockDelay = 0;
    Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: {
      request: async () => {
        window.wakeLocks++;
        await new Promise((resolve) => setTimeout(resolve, window.wakeLockDelay));
        return { released: false, release: async () => { window.wakeLockReleases++; } };
      },
    } });
    window.fullscreenRequests = 0;
    window.refuseFullscreen = false;
    HTMLElement.prototype.requestFullscreen = function () {
      window.fullscreenRequests++;
      return window.refuseFullscreen ? Promise.reject(new TypeError('Permissions check failed')) : Promise.resolve();
    };
  });
  await page.route('https://ha.test/**', (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith('terrazzo-panel.js')) return route.fulfill({ contentType: 'text/javascript', body: readFileSync(`${frontend}terrazzo-panel.js`) });
    // A stand-in dashboard that counts the taps it receives.
    if (path.startsWith('/terrazzo-static/wasm/')) return route.fulfill({ contentType: 'text/html',
      body: '<body style="margin:0;height:100vh" onpointerdown="parent.dashboardTaps++">dashboard</body>' });
    return route.fulfill({ contentType: 'text/html', body: '<body style="margin:0"><script>window.dashboardTaps = 0</script><script type="module" src="/terrazzo-static/terrazzo-panel.js"></script></body>' });
  });
  await page.goto(`https://ha.test/terrazzo${query}`);
  await page.evaluate(async () => {
    await customElements.whenDefined('terrazzo-panel');
    const panel = document.createElement('terrazzo-panel');
    panel.hass = { auth: {}, locale: { language: 'en-GB' } }; panel.panel = { config: { dashboard: '' } };
    document.body.append(panel);
    await new Promise((resolve) => panel.frame.addEventListener('load', resolve, { once: true }));
    window.returns = 0;
    panel.frame.terrazzoHost.setReturnHome(() => window.returns++);
  });
  return { page, errors, cover: () => page.evaluate(() => {
    const cover = document.querySelector('terrazzo-panel').shadowRoot.querySelector('.cover');
    return { hidden: cover.hidden, kind: cover.className, time: cover.querySelector('.time').textContent };
  }) };
}

test('wall panel settings come from the bookmarked URL, with ?wall as a preset', async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const { page } = await wallPanelPage(browser, '');
    const parse = (query) => page.evaluate(async (query) =>
      (await import('/terrazzo-static/terrazzo-panel.js')).wallSettings(query), query);
    assert.deepEqual(await parse(''), { kiosk: false, keepAwake: false, returnAfter: 0, screensaverAfter: 0 });
    assert.deepEqual(await parse('?wall'), { kiosk: true, keepAwake: true, returnAfter: 120, screensaverAfter: 600 });
    assert.deepEqual(await parse('?wall&kiosk=0&screensaver_after=0&return_after=30'),
      { kiosk: false, keepAwake: true, returnAfter: 30, screensaverAfter: 0 });
    assert.deepEqual(await parse('?keep_awake&return_after=nonsense'), { kiosk: false, keepAwake: true, returnAfter: 0, screensaverAfter: 0 });
    // Nothing asked for: no wake lock, no cover, no timers.
    assert.equal(await page.evaluate(() => window.wakeLocks), 0);
    assert.equal((await page.evaluate(() => document.querySelector('terrazzo-panel').shadowRoot.querySelector('.cover').hidden)), true);
  } finally { await browser.close(); }
});

test('wall panel keeps awake, returns home only after use, and a screensaver swallows the waking tap', async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const { page, errors, cover } = await wallPanelPage(browser, '?keep_awake&return_after=0.4&screensaver_after=1.5');
    assert.equal(await page.evaluate(() => window.wakeLocks), 1, 'wake lock requested on open');
    await page.waitForTimeout(700);
    assert.equal(await page.evaluate(() => window.returns), 0, 'an untouched panel is already home');
    await page.frameLocator('terrazzo-panel iframe').locator('body').click();
    assert.equal(await page.evaluate(() => window.dashboardTaps), 1);
    await page.waitForFunction(() => window.returns === 1, null, { timeout: 2000 });
    await page.waitForTimeout(500);
    assert.equal(await page.evaluate(() => window.returns), 1, 'one return per use');
    await page.waitForFunction(() => !document.querySelector('terrazzo-panel').shadowRoot.querySelector('.cover').hidden, null, { timeout: 3000 });
    const shown = await cover();
    assert.equal(shown.kind, 'cover screensaver');
    assert.match(shown.time, /\d/);
    await page.screenshot({ path: `${root}build/ha-plugin-evidence/wall-panel-screensaver.png` }).catch(() => {});
    await page.mouse.click(400, 240);
    assert.equal((await cover()).hidden, true, 'a tap wakes the panel');
    assert.equal(await page.evaluate(() => window.dashboardTaps), 1, 'the waking tap never reaches the dashboard');
    await page.waitForTimeout(700);
    assert.equal(await page.evaluate(() => window.returns), 1, 'waking the screensaver is not use');
    // A wake lock granted only after the panel was left is released at once.
    await page.evaluate(async () => {
      window.wakeLockDelay = 300;
      const panel = document.querySelector('terrazzo-panel');
      panel.remove();
      document.body.append(panel);
      panel.remove();
      await new Promise((resolve) => setTimeout(resolve, 600));
      document.body.append(panel);
      window.wakeLockDelay = 0;
    });
    assert.equal(await page.evaluate(() => window.wakeLockReleases), 2, 'the open lock, then the late one');
    await page.evaluate(() => new Promise((resolve) => setTimeout(resolve, 100)));
    // Leaving the panel releases everything; nothing fires afterwards.
    await page.evaluate(() => document.querySelector('terrazzo-panel').remove());
    await page.waitForTimeout(2000);
    assert.equal(await page.evaluate(() => window.returns), 1);
    assert.deepEqual(errors, []);
  } finally { await browser.close(); }
});

test('kiosk mode asks for one tap to go full screen, and again after leaving it', async () => {
  const browser = await chromium.launch({ headless: true });
  try {
    const { page, errors, cover } = await wallPanelPage(browser, '?kiosk');
    assert.deepEqual((await cover()).kind, 'cover start');
    await page.mouse.click(400, 240);
    assert.equal(await page.evaluate(() => window.fullscreenRequests), 1);
    assert.equal((await cover()).hidden, true);
    assert.equal(await page.evaluate(() => window.dashboardTaps), 0, 'the start tap never reaches the dashboard');
    await page.evaluate(() => document.dispatchEvent(new Event('fullscreenchange')));
    assert.equal((await cover()).kind, 'cover start', 'leaving full screen offers it again');
    await page.evaluate(() => { window.refuseFullscreen = true; });
    await page.mouse.click(400, 240);
    await page.waitForFunction(() => window.fullscreenRequests === 2);
    await page.waitForFunction(() => !document.querySelector('terrazzo-panel').shadowRoot.querySelector('.cover').hidden);
    assert.equal((await cover()).kind, 'cover start', 'a refused request offers the tap again');
    assert.equal(await page.evaluate(() => window.dashboardTaps), 0);
    assert.deepEqual(errors, []);
  } finally { await browser.close(); }
});

test('the round thermostat\'s needle stays on its dial when the set point changes after a rest', async () => {
  const dial = readFileSync(`${root}home-assistant/test/thermostat-controls-round.rc`);
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 400, height: 400 }, deviceScaleFactor: 1 });
    await page.route('https://ha.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) {
        const name = path.split('/').pop();
        const file = name === 'ha-card.js' ? `${root}embed/ha-card.js` : name === 'rc-player.js' ? playerPath : `${frontend}${name}`;
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(file) });
      }
      if (path.endsWith('.rc')) return route.fulfill({ body: dial, contentType: 'application/octet-stream' });
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8">
        <style>remote-compose-card{display:block;width:280px}</style>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(async () => {
      await customElements.whenDefined('remote-compose-card');
      // Every angle the player turns the canvas by, in radians: the needle and the room reading.
      window.turns = [];
      const { rotate } = CanvasRenderingContext2D.prototype;
      CanvasRenderingContext2D.prototype.rotate = function (angle) { turns.push(angle); return rotate.call(this, angle); };
      window.setTo = (temperature) => ({
        states: { 'climate.study': { state: 'heat', attributes: {
          friendly_name: 'Study', temperature, current_temperature: 19, min_temp: 5, max_temp: 35, hvac_action: 'idle' } } },
        themes: { darkMode: false }, user: { id: 'user' }, callService: async () => {},
      });
      window.card = document.createElement('remote-compose-card');
      card.setConfig({ type: 'custom:remote-compose-card', template_url: '/local/dial.rc',
        card: { type: 'thermostat', entity: 'climate.study' } });
      card.hass = setTo(16.5);
      document.body.append(card);
    });
    await page.waitForFunction(() => card.dataset.status === 'live' && card.player);
    // One change to start the spring, then a rest long enough for it to ask for no frames.
    await page.evaluate(() => { card.hass = setTo(17); });
    await page.waitForTimeout(3000);
    await page.evaluate(() => { turns.length = 0; card.hass = setTo(17.5); });
    await page.waitForTimeout(1000);
    const turns = await page.evaluate(() => window.turns);
    // 17 and 17.5 on a scale of 5 to 35 that sweeps 300 degrees.
    const degrees = turns.map((t) => t * 180 / Math.PI);
    const furthest = Math.max(...degrees.map(Math.abs));
    assert.ok(furthest <= 300, `the needle turned ${Math.round(furthest)} degrees, past the end of its scale`);
    assert.ok(degrees.some((d) => d > 121 && d < 124), 'the needle is drawn between the two set points');
    assert.ok(degrees.some((d) => Math.abs(d - 125) < 0.5), 'the needle arrives at 17.5');
  } finally {
    await browser.close();
  }
});

test('a thermostat\'s + moves its dial on the tap and adds up, before Home Assistant reports it', async () => {
  const dial = readFileSync(`${root}home-assistant/test/thermostat-controls-round.rc`);
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 400, height: 400 }, deviceScaleFactor: 1 });
    await page.route('https://ha.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) {
        const name = path.split('/').pop();
        const file = name === 'ha-card.js' ? `${root}embed/ha-card.js` : name === 'rc-player.js' ? playerPath : `${frontend}${name}`;
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(file) });
      }
      if (path.endsWith('.rc')) return route.fulfill({ body: dial, contentType: 'application/octet-stream' });
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8">
        <style>body{margin:0}remote-compose-card{display:block;width:280px}</style>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(async () => {
      await customElements.whenDefined('remote-compose-card');
      window.calls = [];
      window.hassAt = (temperature) => ({
        states: { 'climate.study': { state: 'heat', attributes: {
          friendly_name: 'Study', temperature, current_temperature: 19, min_temp: 5, max_temp: 35, hvac_action: 'idle' } } },
        themes: { darkMode: false }, user: { id: 'user' },
        // A thermostat behind a cloud service: no answer until the test gives one.
        callService: (...args) => new Promise((resolve, reject) => calls.push({ args, resolve, reject })),
      });
      // What the dial reads: the numbers the player draws.
      window.texts = [];
      const { fillText } = CanvasRenderingContext2D.prototype;
      CanvasRenderingContext2D.prototype.fillText = function (text, ...rest) { texts.push(text); return fillText.call(this, text, ...rest); };
      window.card = document.createElement('remote-compose-card');
      card.setConfig({ type: 'custom:remote-compose-card', template_url: '/local/dial.rc',
        card: { type: 'thermostat', entity: 'climate.study' } });
      card.hass = hassAt(20);
      document.body.append(card);
    });
    await page.waitForFunction(() => card.dataset.status === 'live' && card.player);
    await page.waitForTimeout(500);
    const height = await page.evaluate(() => card.canvas.clientHeight);
    const plus = { x: 280 * 0.655, y: height * 0.79 };
    const canvas = page.locator('remote-compose-card canvas');
    const reads = (text) => page.waitForFunction((t) => texts.includes(t), text, { timeout: 2000 });
    await page.evaluate(() => { texts.length = 0; });
    await canvas.click({ position: plus });
    await reads('20.5');
    await canvas.click({ position: plus });
    await reads('21');
    const sent = () => page.evaluate(() => calls.map(({ args }) => args[2].temperature));
    assert.deepEqual(await sent(), [20.5], 'the second waits for the first');
    await page.evaluate(() => calls[0].resolve());
    await page.waitForFunction(() => calls.length === 2);
    assert.deepEqual(await sent(), [20.5, 21]);
    // An update from before the change leaves the dial where the viewer put it.
    await page.evaluate(() => { texts.length = 0; card.hass = { ...card._hass, states: hassAt(20).states }; });
    assert.equal(await page.evaluate(() => card.states['climate.study'].attributes.temperature), 21);
    // A call Home Assistant refuses puts the dial back and says so.
    await page.evaluate(() => calls[1].reject(new Error('rate limited')));
    await reads('20');
    assert.match(await page.locator('remote-compose-card .status').textContent(), /rate limited/);
  } finally {
    await browser.close();
  }
});

test('a press where the drawing has nothing to press opens what the card shows', async () => {
  const dial = readFileSync(`${root}home-assistant/test/thermostat-controls-round.rc`);
  const browser = await chromium.launch({ headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 400, height: 400 }, deviceScaleFactor: 1 });
    await page.route('https://ha.test/**', (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path.endsWith('.js')) {
        const name = path.split('/').pop();
        const file = name === 'ha-card.js' ? `${root}embed/ha-card.js` : name === 'rc-player.js' ? playerPath : `${frontend}${name}`;
        return route.fulfill({ contentType: 'text/javascript', body: readFileSync(file) });
      }
      if (path.endsWith('.rc')) return route.fulfill({ body: dial, contentType: 'application/octet-stream' });
      return route.fulfill({ contentType: 'text/html', body: `<!doctype html><meta charset="utf-8">
        <style>body{margin:0}remote-compose-card{display:block;width:280px}</style>
        <script type="module" src="/terrazzo-static/remote-compose-card.js"></script>` });
    });
    await page.goto('https://ha.test/lovelace/0');
    await page.evaluate(async () => {
      await customElements.whenDefined('remote-compose-card');
      window.calls = [];
      window.moreInfo = [];
      window.card = document.createElement('remote-compose-card');
      card.setConfig({ type: 'custom:remote-compose-card', template_url: '/local/dial.rc',
        card: { type: 'thermostat', entity: 'climate.study' } });
      card.hass = {
        states: {
          'climate.study': { state: 'heat', attributes: { temperature: 20, current_temperature: 19, min_temp: 5, max_temp: 35 } },
          'sensor.boiler': { state: 'Idle', attributes: {} },
        },
        themes: { darkMode: false }, user: { id: 'user' }, callService: async (...args) => calls.push(args),
      };
      card.addEventListener('hass-more-info', (e) => moreInfo.push(e.detail.entityId));
      document.body.append(card);
    });
    await page.waitForFunction(() => card.dataset.status === 'live' && card.player);
    await page.waitForTimeout(500);
    const height = await page.evaluate(() => card.canvas.clientHeight);
    const canvas = page.locator('remote-compose-card canvas');
    const face = { x: 140, y: height * 0.45 };
    const opened = () => page.evaluate(() => moreInfo);
    await canvas.click({ position: { x: 280 * 0.655, y: height * 0.79 } });
    await page.waitForFunction(() => calls.length === 1);
    assert.deepEqual(await opened(), [], 'its + is only a +');
    await canvas.click({ position: face });
    await page.waitForFunction(() => moreInfo.length === 1);
    assert.deepEqual(await opened(), ['climate.study']);
    await canvas.click({ position: face, delay: 700 });
    await page.waitForTimeout(50);
    assert.equal((await opened()).length, 2, 'a long press opens it once');
    await page.evaluate(() => card.setAttribute('read-only', ''));
    await canvas.click({ position: face });
    await page.waitForTimeout(50);
    assert.equal((await opened()).length, 2, 'a read-only card opens nothing');
    await page.evaluate(() => card.removeAttribute('read-only'));
    const miss = async (config) => {
      await page.evaluate((c) => card.tapMissed(c), config);
      await page.waitForTimeout(20);
    };
    await miss({ type: 'thermostat', entity: 'climate.study', tap_action: { action: 'none' } });
    await miss({ type: 'entities', entities: ['climate.study', 'sensor.boiler'] });
    assert.equal((await opened()).length, 2);
    await miss({ type: 'markdown', content: "{{ states('sensor.boiler') }} {{ 'not.there' }}" });
    assert.equal((await opened()).at(-1), 'sensor.boiler');
    await miss({ type: 'history-graph', entities: ['climate.study', { entity: 'sensor.boiler' }] });
    assert.equal(new URL(page.url()).pathname + new URL(page.url()).search,
      '/history?entity_id=climate.study,sensor.boiler', 'both on one page');
  } finally {
    await browser.close();
  }
});
