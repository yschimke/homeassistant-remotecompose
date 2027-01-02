// Pure unit tests for terrazzo-panel.js routes (no browser needed).
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.HTMLElement ??= class {};
globalThis.customElements ??= { define() {}, get() {} };

const { TerrazzoPanel, viewPathFromRoute, wallSettings } = await import(
  '../../custom_components/terrazzo/frontend/terrazzo-panel.js'
);

test('viewPathFromRoute extracts the first decoded sub-view segment', () => {
  assert.equal(viewPathFromRoute(null), '');
  assert.equal(viewPathFromRoute({ path: '' }), '');
  assert.equal(viewPathFromRoute({ path: '/' }), '');
  assert.equal(viewPathFromRoute({ path: '/kitchen' }), 'kitchen');
  assert.equal(viewPathFromRoute({ path: '/kitchen/sub' }), 'kitchen');
  assert.equal(viewPathFromRoute({ path: '/living%20room/' }), 'living room');
  assert.equal(viewPathFromRoute({ path: '/0' }), '0');
});

test('wallSettings preserves existing query flag parsing', () => {
  assert.deepEqual(wallSettings('?wall'), {
    kiosk: true,
    keepAwake: true,
    returnAfter: 120,
    screensaverAfter: 600,
  });
});

test('setViewPath synchronizes _route so navigating back to the initial view notifies the listener', () => {
  const prevLocation = globalThis.location;
  const prevHistory = globalThis.history;
  const stubEl = () => ({ addEventListener() {}, setAttribute() {}, getAttribute() { return ''; } });
  const origAttachShadow = HTMLElement.prototype.attachShadow;
  HTMLElement.prototype.attachShadow = function () {
    const frame = stubEl();
    const cover = stubEl();
    this.shadowRoot = { querySelector: (sel) => (sel === 'iframe' ? frame : cover) };
    return this.shadowRoot;
  };
  const replaced = [];
  globalThis.location = { pathname: '/terrazzo-wall/kitchen', search: '', hash: '' };
  globalThis.history = {
    replaceState(_state, _title, url) {
      replaced.push(url);
      globalThis.location.pathname = url;
    },
  };
  try {
    const panel = new TerrazzoPanel();
    panel.panel = { url_path: 'terrazzo-wall', config: { dashboard: 'wall', pinned_dashboard: true } };
    panel.route = { prefix: '/terrazzo-wall', path: '/kitchen' };

    const seen = [];
    panel.frame.terrazzoHost.setViewPathListener((next) => seen.push(next));
    assert.equal(panel.frame.terrazzoHost.getViewPath(), 'kitchen');

    // Selecting the living tab updates both the URL and internal route state.
    panel.frame.terrazzoHost.setViewPath('living');
    assert.deepEqual(replaced, ['/terrazzo-wall/living']);
    assert.equal(panel.frame.terrazzoHost.getViewPath(), 'living');

    // A subsequent navigation back to kitchen must notify the listener instead of being suppressed.
    panel.route = { prefix: '/terrazzo-wall', path: '/kitchen' };
    assert.deepEqual(seen, ['kitchen']);

    // Selecting the root view clears the route path and notifies on subsequent non-root navigation.
    panel.frame.terrazzoHost.setViewPath('');
    assert.equal(panel.frame.terrazzoHost.getViewPath(), '');
    assert.equal(replaced.at(-1), '/terrazzo-wall');
    panel.route = { prefix: '/terrazzo-wall', path: '/kitchen' };
    assert.deepEqual(seen, ['kitchen', 'kitchen']);
  } finally {
    if (origAttachShadow === undefined) delete HTMLElement.prototype.attachShadow;
    else HTMLElement.prototype.attachShadow = origAttachShadow;
    globalThis.location = prevLocation;
    globalThis.history = prevHistory;
  }
});

test('the Drafts item leads to the inbox on the panel that stays, and loads nothing itself', () => {
  const previous = { location: globalThis.location, history: globalThis.history, window: globalThis.window, CustomEvent: globalThis.CustomEvent };
  const attachShadow = HTMLElement.prototype.attachShadow;
  const el = () => ({ addEventListener() {}, setAttribute() {}, getAttribute: () => '' });
  HTMLElement.prototype.attachShadow = function () {
    const frame = el();
    this.shadowRoot = { querySelector: (sel) => (sel === 'iframe' ? frame : el()) };
    return this.shadowRoot;
  };
  const told = [];
  globalThis.location = { pathname: '/terrazzo-drafts', search: '', hash: '' };
  globalThis.history = { replaceState(_s, _t, url) { const at = new URL(url, 'https://ha.test'); Object.assign(globalThis.location, { pathname: at.pathname, search: at.search }); } };
  globalThis.window = { dispatchEvent: (event) => told.push([event.type, event.detail]) };
  globalThis.CustomEvent = class { constructor(type, init) { this.type = type; this.detail = init.detail; } };
  try {
    const panel = new TerrazzoPanel();
    panel.panel = { url_path: 'terrazzo-drafts', config: { drafts: true } };
    assert.equal(panel.frame.terrazzoHost.isDrafts(), false);
    panel.connectedCallback();
    assert.equal(location.pathname + location.search, '/terrazzo?drafts');
    assert.deepEqual(told, [['location-changed', { replace: true }]]);
    assert.equal(panel.frame.src, undefined);
    assert.equal(panel.frame.terrazzoHost.isDrafts(), true);
    // A wall panel's device page leads to it by its id.
    assert.equal(panel.frame.terrazzoHost.getWallPanel(), null);
    location.search = '?wall_panel=esp32s3-0011';
    assert.equal(panel.frame.terrazzoHost.getWallPanel(), 'esp32s3-0011');
    location.search = '?wall_panel';
    assert.equal(panel.frame.terrazzoHost.getWallPanel(), '');
  } finally {
    HTMLElement.prototype.attachShadow = attachShadow;
    Object.assign(globalThis, previous);
  }
});
