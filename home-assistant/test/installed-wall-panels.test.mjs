// Wall panels in the app (custom_components/terrazzo/wall_manage.py) inside a real HA container: a
// made-up panel registers, an administrator chooses what it shows, and watches its screen.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { deflateSync } from 'node:zlib';

const base = process.env.HA_BASE ?? 'http://127.0.0.1:8123';
const client_id = `${base}/`;
const wall = `${base}/api/terrazzo/wall/v1`;
const json = (body) => ({method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)});

async function signIn(username, password, name) {
  const status = await fetch(`${base}/api/onboarding`);
  const onboarding = status.ok ? await status.json() : [];
  let code;
  if (onboarding.some((step) => step.step === 'user' && !step.done)) {
    code = (await (await fetch(`${base}/api/onboarding/users`,
      json({client_id, name, username, password, language: 'en'}))).json()).auth_code;
  } else {
    const flow = await (await fetch(`${base}/auth/login_flow`,
      json({client_id, handler: ['homeassistant', null], redirect_uri: client_id}))).json();
    const login = await (await fetch(`${base}/auth/login_flow/${flow.flow_id}`,
      json({client_id, username, password}))).json();
    assert.equal(login.type, 'create_entry', `${username} signs in`);
    code = login.result;
  }
  const form = new URLSearchParams({client_id, code, grant_type: 'authorization_code'});
  return (await (await fetch(`${base}/auth/token`, {method: 'POST', body: form})).json()).access_token;
}

/** A websocket session as the app has one: commands by promise, and each subscription's events. */
async function connect(token) {
  const ws = new WebSocket(`${base.replace('http', 'ws')}/api/websocket`);
  const waiting = new Map();
  let last = 0;
  await new Promise((resolve, reject) => {
    ws.onmessage = ({data}) => {
      const message = JSON.parse(data);
      if (message.type === 'auth_required') ws.send(JSON.stringify({type: 'auth', access_token: token}));
      else if (message.type === 'auth_ok') resolve();
      else if (message.type === 'auth_invalid') reject(new Error('auth_invalid'));
      else if (message.type === 'result') waiting.get(message.id)?.done(message);
      else if (message.type === 'event') waiting.get(message.id)?.event(message.event);
    };
  });
  const send = (type, fields = {}) => {
    const id = ++last;
    const events = [];
    const takers = [];
    const result = new Promise((done) => waiting.set(id, {
      done, event: (event) => (takers.shift() ?? ((one) => events.push(one)))(event),
    }));
    ws.send(JSON.stringify({id, type, ...fields}));
    const next = () => events.length ? Promise.resolve(events.shift()) : new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error(`${type}: no event`)), 10_000);
      takers.push((event) => { clearTimeout(timer); resolve(event); });
    });
    return {id, result, next, count: () => events.length};
  };
  return {
    send,
    ask: async (type, fields) => {
      const answer = await send(type, fields).result;
      if (!answer.success) throw new Error(answer.error.message);
      return answer.result;
    },
    close: () => ws.close(),
  };
}

const WIDTH = 4;
const HEIGHT = 3;

/** A frame of one-pixel runs: [rows] are [first, [colours…]], RGB565. */
function frame({number, over = 0, finger = [0xffff, 0xffff], rows}) {
  const head = Buffer.alloc(22 + rows.length * 4);
  head.write('ROWS');
  head.writeUInt16LE(WIDTH, 4);
  head.writeUInt16LE(HEIGHT, 6);
  head.writeUInt32LE(number, 8);
  head.writeUInt32LE(over, 12);
  head.writeUInt16LE(finger[0], 16);
  head.writeUInt16LE(finger[1], 18);
  head.writeUInt16LE(rows.length, 20);
  const runs = [];
  rows.forEach(([first, colours], at) => {
    head.writeUInt16LE(first, 22 + at * 4);
    head.writeUInt16LE(colours.length, 24 + at * 4);
    for (const colour of colours) runs.push(0x8000 | WIDTH, colour);
  });
  return Buffer.concat([head, deflateSync(Buffer.from(Uint16Array.from(runs).buffer))]);
}

/** A PNG's width and height. */
function size(png) {
  const bytes = Buffer.from(png, 'base64');
  assert.equal(bytes.toString('latin1', 1, 4), 'PNG');
  return [bytes.readUInt32BE(16), bytes.readUInt32BE(20)];
}

test('an administrator chooses what a panel shows, and watches it', async () => {
  const token = await signIn('panel', 'fixture-only-password', 'Test panel user');
  const auth = {Authorization: `Bearer ${token}`};
  const id = `test-${Date.now()}`;
  const own = `terrazzo-panel.${id}`;
  const report = async (more = {}) => (await (await fetch(`${wall}/panels/${id}`, {
    method: 'POST', headers: auth, body: JSON.stringify(
      {name: 'Hall', model: 'Test', version: '1', width: WIDTH, height: HEIGHT, scale: 1.5, font_scale: 1,
        dashboard: 'wall-panel', view: 0, ...more}),
  })).json()).panel;
  const post = (body) => fetch(`${wall}/panels/${id}/frame`, {method: 'POST', headers: auth, body});
  const app = await connect(token);
  try {
    const panels = app.send('terrazzo/wall_panels/subscribe');
    assert.equal((await panels.result).success, true);
    await panels.next();
    const mine = async (is) => {
      for (;;) {
        const found = (await panels.next()).panels.find((panel) => panel.id === id);
        if (found && is(found)) return found;
      }
    };
    const added = mine((panel) => panel.online);
    const told = await report();
    assert.equal(told.settings.start, null);
    assert.equal((await added).now.scale, 1.5);

    // Nothing is chosen: the panel has a dashboard of its own only when asked for.
    const {dashboards} = await app.ask('terrazzo/wall_panels/content', {panel_id: id});
    const [first] = dashboards;
    assert.equal(first.dashboard, 'wall-panel');
    const second = dashboards.find((dashboard) => dashboard.dashboard === 'second-panel');
    const [view] = first.views;
    assert.ok(view.cards.length >= 2);
    const card = view.cards[0];

    const changed = mine((panel) => panel.settings.pages);
    await app.ask('terrazzo/wall_panels/update', {panel_id: id, settings: {
      scale: 2,
      pages: [{dashboard: 'second-panel', view: second.views[0].view}, {dashboard: 'wall-panel', view: view.view}],
      hidden: [{dashboard: 'wall-panel', view: view.view, card: card.card, type: card.type, entities: card.entities}],
    }});
    assert.equal((await changed).settings.scale, 2);
    const after = await report({since: told.cursor});
    assert.equal(after.settings.start, own);
    assert.equal(after.settings.scale, 2);
    assert.equal(after.settings.pages, undefined);

    const layout = await (await fetch(`${wall}/dashboards/${own}`, {headers: auth})).json();
    assert.deepEqual(layout.views.map((one) => one.title), [second.views[0].title, view.title]);
    const cards = (one) => one.sections.flatMap((section) => section.cards).length;
    const whole = await (await fetch(`${wall}/dashboards/wall-panel`, {headers: auth})).json();
    assert.equal(cards(layout.views[1]), cards(whole.views[0]) - 1, 'hidden on the panel only');
    const listed = await (await fetch(`${wall}/dashboards?panel=${id}`, {headers: auth})).json();
    assert.deepEqual([listed.dashboards[0].url_path, listed.dashboards[0].title], [own, 'Hall']);
    assert.equal(listed.dashboards.filter((one) => one.default).length, 1);
    assert.equal((await fetch(`${wall}/dashboards/terrazzo-panel.nobody`, {headers: auth})).status, 404);
    await assert.rejects(app.ask('terrazzo/wall_panels/update', {panel_id: id, settings: {scale: 90}}), /scale/);

    // The screen: whole first, then only what changed, and the finger by itself.
    assert.equal((await (await post(frame({number: 1, rows: [[0, [1, 2, 3]]]}))).json()).watch, 0, 'nobody watches');
    const watch = app.send('terrazzo/wall_panels/watch', {panel_id: id});
    assert.equal((await watch.result).success, true);
    assert.ok((await report({since: after.cursor})).watch > 0, 'the panel is told');
    assert.equal((await post(frame({number: 2, over: 1, rows: [[1, [9]]]}))).status, 409, 'whole first');
    assert.ok((await (await post(frame({number: 3, rows: [[0, [1, 2, 3]]]}))).json()).watch > 0);
    const picture = await watch.next();
    assert.deepEqual([picture.top, picture.rows, size(picture.png)], [0, 3, [WIDTH, HEIGHT]]);
    await post(frame({number: 4, over: 3, finger: [2, 1], rows: [[1, [9]]]}));
    const row = await watch.next();
    assert.deepEqual([row.top, row.rows, size(row.png), row.finger], [1, 1, [WIDTH, 1], [2, 1]]);
    await post(frame({number: 5, over: 4, rows: []}));
    const lifted = await watch.next();
    assert.deepEqual([lifted.png, lifted.finger], [null, null]);
    assert.equal((await post(Buffer.from('nonsense'))).status, 400);

    // A second watcher gets all of it at once, and the panel stops once both are gone.
    const other = app.send('terrazzo/wall_panels/watch', {panel_id: id});
    assert.equal((await other.next()).rows, HEIGHT);
    for (const one of [watch, other]) {
      assert.ok((await (await post(frame({number: 9, rows: [[0, [1, 2, 3]]]}))).json()).watch > 0);
      await app.ask('unsubscribe_events', {subscription: one.id});
    }
    assert.equal((await (await post(frame({number: 9, rows: [[0, [1, 2, 3]]]}))).json()).watch, 0);
    assert.equal((await report()).watch, 0);

    // Its device in Home Assistant: a picture on demand, for which the panel sends its screen.
    const registry = await app.ask('config/entity_registry/list');
    const devices = await app.ask('config/device_registry/list');
    assert.equal(devices.find((one) => one.identifiers.some(([, own]) => own === id)).configuration_url,
      `homeassistant://terrazzo?wall_panel=${id}`);
    const entity = (key) => registry.find((one) => one.unique_id === `wall_panel_${id}_${key}`).entity_id;
    const state = async (key) => (await (await fetch(`${base}/api/states/${entity(key)}`, {headers: auth})).json()).state;
    const look = fetch(`${base}/api/camera_proxy/${entity('screen')}`, {headers: auth});
    let watching = 0;
    for (let tries = 0; !watching && tries < 50; tries++) {
      watching = (await report()).watch;
      if (!watching) await new Promise((resolve) => setTimeout(resolve, 100));
    }
    assert.ok(watching > 0, 'the camera wants its screen');
    await post(frame({number: 10, rows: [[0, [1, 2]]]}));
    await post(frame({number: 11, over: 10, rows: [[2, [3]]]}));
    const shot = await look;
    assert.equal(shot.status, 200);
    const seen = Buffer.from(await shot.arrayBuffer());
    assert.deepEqual(size(seen.toString('base64')), [WIDTH, HEIGHT]);
    // A panel that starts again counts its frames from 1, so a number can come back with another picture.
    await post(frame({number: 11, rows: [[0, [4, 5, 6]]]}));
    const next = await fetch(`${base}/api/camera_proxy/${entity('screen')}`, {headers: auth});
    assert.notDeepEqual(Buffer.from(await next.arrayBuffer()), seen);

    // Its settings are entities, and a dashboard of them that it can show.
    const settings = `terrazzo-panel-settings.${id}`;
    const all = (await (await fetch(`${wall}/dashboards?panel=${id}`, {headers: auth})).json()).dashboards;
    assert.equal(all.at(-1).url_path, settings);
    const made = await (await fetch(`${wall}/dashboards/${settings}`, {headers: auth})).json();
    assert.deepEqual(made.views.map((one) => one.title), ['Panel settings', 'Card style']);
    assert.equal((await fetch(`${wall}/dashboards/terrazzo-panel-settings.nobody`, {headers: auth})).status, 404);
    await fetch(`${base}/api/services/number/set_value`,
      {...json({entity_id: entity('scale'), value: 170}), headers: {...auth, 'Content-Type': 'application/json'}});
    assert.equal((await report()).settings.scale, 1.7);
    assert.equal(Number(await state('scale')), 170);

    await app.ask('terrazzo/wall_panels/update', {panel_id: id, settings: {pages: null, hidden: null, scale: null}});
    const back = await report();
    assert.deepEqual([back.settings.start, back.settings.scale], ['wall-panel', null]);
  } finally {
    app.close();
  }
});
