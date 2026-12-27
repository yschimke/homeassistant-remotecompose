// Exercise the actual packaged panel and compiled WASM against HA protocol fixtures.
// The installed.test.mjs suite separately runs the package inside real HA.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { resolve, extname } from 'node:path';
const root = fileURLToPath(new URL('../../', import.meta.url));
const { chromium } = await import(process.env.PLAYWRIGHT_MODULE ?? `${root}embed/node_modules/playwright/index.mjs`);
const dist = process.env.WASM_DIST ?? `${root}app-ui/build/dist/wasmJs/productionExecutable`;
const evidence = `${root}build/ha-plugin-evidence`;
mkdirSync(evidence, {recursive:true});

test('hosted WASM opens a supported dashboard directly, switches hidden dashboards and recovers from non-Lovelace Home', {timeout:180_000}, async () => {
  const browser = await chromium.launch();
  try {
    const page = await browser.newPage({viewport:{width:1200,height:800}});
    const errors = [];
    const requested = [];
    let named = [
      {url_path:'wall-panel',title:'Wall panel',mode:'yaml'},
      {url_path:'hidden-panel',title:'Hidden panel',mode:'storage',show_in_sidebar:false},
      {url_path:'generated-home',title:'Generated home',mode:'storage'},
    ];
    page.on('pageerror', error => errors.push(error.message));
    await page.route('https://ha.test/**', async route => {
      const path = new URL(route.request().url()).pathname;
      if (path.startsWith('/terrazzo-static/wasm/')) {
        const file = resolve(dist, decodeURIComponent(path.slice('/terrazzo-static/wasm/'.length)));
        assert.ok(file.startsWith(resolve(dist) + '/'));
        const contentType = {'.wasm':'application/wasm','.js':'text/javascript','.html':'text/html','.css':'text/css'}[extname(file)] ?? 'application/octet-stream';
        return route.fulfill({contentType,body:readFileSync(file)});
      }
      if (path === '/terrazzo-panel.js') return route.fulfill({contentType:'text/javascript',
        body:readFileSync(`${root}custom_components/terrazzo/frontend/terrazzo-panel.js`)});
      return route.fulfill({contentType:'text/html',body:`<script type="module">
        import '/terrazzo-panel.js';
        const panel = document.createElement('terrazzo-panel');
        panel.hass = {auth:{expired:false,accessToken:'hosted-fixture-token'}};
        panel.panel = {config:{dashboard:'wall-panel'}};
        document.body.style.margin = '0';
        document.body.append(panel);
      </script>`});
    });
    await page.routeWebSocket('wss://ha.test/api/websocket', socket => {
      socket.onMessage(raw => {
        const message = JSON.parse(raw);
        if (message.type === 'auth') {
          assert.equal(message.access_token, 'hosted-fixture-token');
          return socket.send(JSON.stringify({type:'auth_ok',ha_version:'2026.10.0'}));
        }
        const results = {
          'lovelace/dashboards/list':named,
          get_states:[], subscribe_events:null, unsubscribe_events:null,
          'config/entity_registry/list_for_display':{entity_categories:{},entities:[]},
          'config/device_registry/list':[], 'config/area_registry/list':[],
          'terrazzo/design_server':{available:false},
          get_config:{unit_system:{temperature:'°C',length:'km',mass:'kg',volume:'L'}},
          'auth/current_user':{id:'person',name:'Person',is_admin:true},
        };
        // Without the Terrazzo integration: Core doesn't know terrazzo/info and has no manifest
        // for it, which is how the app tells "not installed" from "too old".
        const refused = {'terrazzo/info':'unknown_command', 'manifest/get':'not_found'};
        if (message.type in refused) return socket.send(JSON.stringify({id:message.id,type:'result',
          success:false,error:{code:refused[message.type],message:refused[message.type]}}));
        let result = results[message.type];
        if (message.type === 'lovelace/config') {
          requested.push(message.url_path ?? null);
          if (message.url_path === 'generated-home') result = {strategy:{type:'home'}};
          else if (['wall-panel','hidden-panel'].includes(message.url_path)) result = {
            views:[{title:'Lights',cards:[{type:'markdown',content:`Selected ${message.url_path}`}]},
              {title:'Garden',cards:[{type:'markdown',content:`Garden of ${message.url_path}`}]}],
          };
          else return socket.send(JSON.stringify({id:message.id,type:'result',success:false,
            error:{code:'config_not_found',message:'No config found.'}}));
        } else assert.ok(message.type in results, `Unexpected command: ${message.type}`);
        socket.send(JSON.stringify({id:message.id,type:'result',success:true,result}));
      });
      socket.send(JSON.stringify({type:'auth_required',ha_version:'2026.10.0'}));
    });
    // What the app's own page was sent: tells a click that never arrived from one it didn't act on.
    await page.addInitScript(() => {
      window.presses = [];
      for (const type of ['pointerdown', 'pointerup', 'click']) window.addEventListener(type, event =>
        window.presses.push(`${type} ${event.clientX},${event.clientY} on ${event.target?.tagName} at ${Math.round(event.timeStamp)}`), true);
    });
    const frame = page.frameLocator('terrazzo-panel iframe');
    await page.goto('https://ha.test/terrazzo?dashboard=');
    await frame.getByText('Selected wall-panel', {exact:true}).waitFor({timeout:60_000}).catch(async error => {
      await page.screenshot({path:`${evidence}/dashboard-start-failure.png`});
      console.error('Startup document:', await frame.locator('body').ariaSnapshot());
      console.error('Requested configs:', requested, 'Page errors:', errors);
      throw error;
    });
    assert.equal(await frame.getByText('Choose a Lovelace dashboard.', {exact:true}).count(), 0);
    await page.screenshot({path:`${evidence}/dashboard-start.png`});
    await frame.getByRole('button', {name:/Switch dashboard/}).click({force:true});
    await frame.getByText('Hidden panel', {exact:true}).waitFor();
    assert.equal(await frame.getByText('Generated home', {exact:true}).count(), 0);
    assert.equal(await frame.getByRole('button', {name:/^Home(?: |$)/}).count(), 0);
    await page.screenshot({path:`${evidence}/dashboard-switcher.png`});
    await frame.getByText('Hidden panel', {exact:true}).click({force:true});
    await frame.getByText('Selected hidden-panel', {exact:true}).waitFor();
    await page.screenshot({path:`${evidence}/dashboard-hidden.png`});
    await page.goto('https://ha.test/terrazzo?dashboard=hidden-panel');
    await frame.getByText('Selected hidden-panel', {exact:true}).waitFor({timeout:60_000});
    await page.goto('https://ha.test/terrazzo');
    await frame.getByText('Selected wall-panel', {exact:true}).waitFor({timeout:60_000});
    // A wall panel left idle goes back to its dashboard's first view, from another view or
    // another dashboard.
    await page.goto('https://ha.test/terrazzo?return_after=5');
    await frame.getByText('Selected wall-panel', {exact:true}).waitFor({timeout:60_000});
    // Five seconds: with one, a slow runner is taken home before the test sees where it was.
    // Views are filter chips above the cards, not tabs.
    await frame.getByText('Garden', {exact:true}).click({force:true});
    await frame.getByText('Garden of wall-panel', {exact:true}).waitFor().catch(async error => {
      await page.screenshot({path:`${evidence}/dashboard-view-failure.png`});
      console.error('Document:', await frame.locator('body').ariaSnapshot());
      console.error('Presses:', await frame.locator('body').evaluate(() => window.presses), 'at', page.url());
      await frame.getByText('Garden', {exact:true}).click({force:true});
      console.error('A second click shows it:', await frame.getByText('Garden of wall-panel', {exact:true})
        .waitFor({timeout:4_000}).then(() => true, () => false));
      throw error;
    });
    await page.mouse.click(600, 400);
    await frame.getByText('Selected wall-panel', {exact:true}).waitFor({timeout:30_000});
    await page.screenshot({path:`${evidence}/dashboard-returned-home.png`});
    // The dashboard title is the switcher; it lists hidden dashboards too.
    await frame.getByRole('button', {name:/Switch dashboard/}).click({force:true});
    await frame.getByText('Hidden panel', {exact:true}).click({force:true});
    await frame.getByText('Selected hidden-panel', {exact:true}).waitFor();
    await frame.getByText('Selected wall-panel', {exact:true}).waitFor({timeout:30_000});
    await page.goto('https://ha.test/terrazzo?dashboard=home');
    await frame.getByText(/This dashboard is unavailable or is not a Lovelace dashboard/).waitFor({timeout:60_000});
    await page.screenshot({path:`${evidence}/dashboard-unavailable.png`});
    // The dashboard title is the switcher; it lists hidden dashboards too.
    await frame.getByRole('button', {name:/Switch dashboard/}).click({force:true});
    await frame.getByText('Hidden panel', {exact:true}).click({force:true});
    await frame.getByText('Selected hidden-panel', {exact:true}).waitFor();
    await page.goto('https://ha.test/terrazzo?dashboard=generated-home');
    await frame.getByText(/This dashboard needs Home Assistant's frontend/).waitFor({timeout:60_000});
    named = [];
    await page.goto('https://ha.test/terrazzo?dashboard=');
    // A home with no dashboard of its own starts on the ready-made ones.
    await frame.getByText('Pick your first dashboard', {exact:true}).waitFor({timeout:60_000});
    await page.screenshot({path:`${evidence}/dashboard-none.png`});
    assert.equal(await frame.getByRole('button', {name:/Switch dashboard/}).count(), 0);
    assert.ok(requested.includes(null) && requested.includes('hidden-panel'));
    assert.deepEqual(errors, []);
  } finally { await browser.close(); }
});
