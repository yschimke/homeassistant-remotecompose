import { HaCardElement, cardEntityIds, parseLovelaceAction, serviceCallFor, hostValuesFromConfig, verifiedDesign, MESSAGE_CARD_TYPE, MESSAGE_SUBMIT, messageInputs, messageAction } from './ha-card.js?register=false';

/** A published Wear OS watch face as a card (`face`, optional `server` and `size`). */
export const WATCH_FACE_CARD_TYPE = 'watchface';
const WATCH_FACE_DEFAULT_SIZE = 450;

export const DEFAULT_LIBRARY = 'https://ha.coo.ee/designs/v1/';
const DOCUMENTATION_URL =
  'https://github.com/yschimke/homeassistant-remotecompose/blob/main/docs/HOME_ASSISTANT.md#add-a-remote-compose-lovelace-card';
/** The entities a Markdown card's template reads: what is quoted in it and is in [states]. */
const templateEntityIds = (content, states = {}) => [...new Set(
  [...String(content ?? '').matchAll(/['"]([a-z0-9_]+\.[a-z0-9_]+)['"]|\bstates\.([a-z0-9_]+\.[a-z0-9_]+)/g)]
    .map((match) => match[1] ?? match[2]).filter((id) => Object.hasOwn(states, id)))];
/** Cards of several entities where each is pressed on its own: a press between them opens nothing. */
const ROW_CARD_TYPES = ['entities', 'glance', 'picture-glance', 'picture-elements', 'entity-filter',
  'grid', 'vertical-stack', 'horizontal-stack', 'map', 'calendar', 'todo-list'];
/** The Home Assistant cards this card draws with live bindings, and the visual editor offers. */
export const BOUND_CARD_TYPES = ['tile', 'button', 'entity', 'gauge'];
/**
 * The domains whose icon says nothing of the state but on or off, which a design switches itself.
 * Any other's (a cover's, a lock's) changes with it, and a design has the one it was made with.
 */
const STEADY_ICON_DOMAINS = ['light', 'switch', 'sensor', 'binary_sensor'];
/** `HaUberTheme` ids, as the visual editor offers them. */
const CARD_STYLES = [
  ['home-assistant', 'Home Assistant'], ['classic', 'Classic'], ['expressive', 'Material 3 Expressive'],
  ['braun', 'Braun'], ['lcd', 'LCD'], ['ikea', 'IKEA Showroom'], ['trinitron', 'Trinitron'],
  ['nixie', 'Nixie'], ['console', 'Console'],
];
/** The style of a card that names none: it sits among Home Assistant's own cards, so it matches them. */
export const DEFAULT_CARD_STYLE = 'home-assistant';
/** The one card style that takes the active Home Assistant theme's colours. */
const THEMED_STYLE = 'home-assistant';
const MAX_SUGGESTIONS = 3;
const DESIGN_ID = /^[^\u0000-\u001f]{1,256}$/;

/**
 * What Home Assistant knows about [entityId]'s device, from the registries the frontend already
 * holds (`hass.entities`, `hass.devices`): `DeviceInfo` in `ha-model`, the fields design matching
 * reads. Null for an entity the registry doesn't list.
 */
export function deviceInfo(hass, entityId) {
  const entity = hass?.entities?.[entityId];
  const deviceClass = hass?.states?.[entityId]?.attributes?.device_class ?? null;
  // An entity the registry doesn't list still has its state's class: a class design matches it.
  if (!entity) {
    return deviceClass == null ? null : {
      integration: null, manufacturer: null, model: null, translationKey: null, deviceClass,
    };
  }
  const device = entity.device_id ? hass.devices?.[entity.device_id] : undefined;
  return {
    integration: entity.platform ?? null,
    manufacturer: device?.manufacturer ?? null,
    model: device?.model ?? null,
    translationKey: entity.translation_key ?? null,
    // What kind of thing it is (`garage`), whoever made it: the state's attribute, as HA draws it.
    deviceClass,
  };
}

const MATCH_FIELDS = ['integration', 'manufacturer', 'model', 'translationKey', 'deviceClass'];

/** `DeviceMatch.matches` (`ha-model`): every field the match sets, without case; `*` in a model. */
export function deviceMatches(match, device) {
  const fields = MATCH_FIELDS;
  const set = fields.filter((field) => typeof match?.[field] === 'string' && match[field].trim());
  if (!device || set.length === 0) return false;
  return set.every((field) => {
    const wanted = match[field].trim().toLowerCase();
    const actual = device[field];
    if (typeof actual !== 'string') return false;
    if (field !== 'model') return wanted === actual.toLowerCase();
    const glob = wanted.split('*').map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('.*');
    return new RegExp(`^${glob}$`, 'i').test(actual);
  });
}

/**
 * `DeviceMatch.rank` (`ha-model`): a model design over a brand design over a role design over a
 * class design (`deviceClass`: every garage door), however many fields each sets, then more fields
 * within a scope. Zero for an empty match.
 */
export function deviceRank(match) {
  const set = (field) => typeof match?.[field] === 'string' && match[field].trim() !== '';
  const fields = MATCH_FIELDS.filter(set).length;
  const scope = set('model') ? 4
    : set('integration') || set('manufacturer') ? 3
    : set('translationKey') ? 2
    : set('deviceClass') ? 1
    : 0;
  return scope === 0 ? 0 : scope * 8 + fields;
}

/** The card a suggestion draws [entityId] with: Home Assistant's own config for [cardType]. */
function suggestedCard(cardType, entityId) {
  return { type: cardType, entity: entityId };
}

/**
 * The picker's suggestions for [entityId] from the design library's device index
 * (`/designs/v1/suggestions.json`): the designs made for its device, most specific first, at most
 * a few, each as a Remote Compose card set to that design. None for an entity whose device has
 * nothing made for it: Home Assistant's own suggestions are the right ones there.
 */
export function entitySuggestions(hass, entityId, index) {
  const device = deviceInfo(hass, entityId);
  if (!device || !Array.isArray(index?.designs)) return [];
  const domain = entityId.split('.')[0];
  const seen = new Set();
  const matches = [];
  for (const design of index.designs) {
    if (!BOUND_CARD_TYPES.includes(design?.cardType) || typeof design.designId !== 'string') continue;
    if (!DESIGN_ID.test(design.designId) || !deviceMatches(design.device, device)) continue;
    // A design drawn for another domain (the printer's light, offered on its sensor) can't draw it.
    if (design.domain != null && design.domain !== domain) continue;
    const key = `${design.designId}\n${design.cardType}`;
    if (seen.has(key)) continue;
    seen.add(key);
    matches.push(design);
  }
  return matches
    .sort((a, b) => deviceRank(b.device) - deviceRank(a.device))
    .slice(0, MAX_SUGGESTIONS)
    .map((design) => ({
      config: {
        type: 'custom:remote-compose-card',
        card: suggestedCard(design.cardType, entityId),
        design_id: design.designId,
      },
      label: typeof design.title === 'string' && design.title.trim()
        ? design.title.trim()
        : `Made for this device (${design.cardType})`,
    }));
}

const suggestionIndexes = new Map();

/**
 * Start fetching [library]'s device index, once per page. The picker asks for suggestions
 * synchronously, so they come from this copy; it is fetched when an editor shows Remote Compose
 * (the card picker's preview, the visual editor) or an administrator's page is idle
 * ([preloadForEditors]); a page that can't edit dashboards never fetches it. The
 * request carries no cookies, referrer or Home Assistant data.
 */
export function loadSuggestionIndex(library = DEFAULT_LIBRARY, fetchImpl = globalThis.fetch) {
  const url = new URL('suggestions.json', library).toString();
  let entry = suggestionIndexes.get(url);
  if (!entry) {
    entry = { index: null };
    entry.pending = (async () => {
      try {
        const response = await fetchImpl(url, { credentials: 'omit', referrerPolicy: 'no-referrer' });
        if (response.ok) entry.index = await response.json();
      } catch (_) {
        // No index, no suggestions: the picker still has Home Assistant's own.
      }
      // A failure is forgotten, so the next editor hook asks again.
      if (entry.index == null) suggestionIndexes.delete(url);
      return entry.index;
    })();
    suggestionIndexes.set(url, entry);
  }
  return entry.pending;
}

function loadedSuggestionIndex(library = DEFAULT_LIBRARY) {
  return suggestionIndexes.get(new URL('suggestions.json', library).toString())?.index ?? null;
}

/**
 * Fetch the index ahead of the picker for someone who can edit dashboards: the picker's **By
 * entity** tab asks for suggestions before any other hook runs, and keeps its first answer for an
 * entity. Only administrators can save a dashboard, so only their pages fetch it, once, when idle.
 */
export function preloadForEditors(root = globalThis.document) {
  try {
    if (root?.querySelector?.('home-assistant')?.hass?.user?.is_admin) loadSuggestionIndex();
  } catch (_) {
    // Not Home Assistant's frontend: the editor hooks still load it.
  }
}

/** `getEntitySuggestion` for the card picker: synchronous, from the index already fetched. */
export function getEntitySuggestion(hass, entityId) {
  loadSuggestionIndex();
  const suggestions = entitySuggestions(hass, entityId, loadedSuggestionIndex());
  return suggestions.length ? suggestions : null;
}

const STUB_DOMAINS = ['light', 'switch', 'fan', 'input_boolean', 'sensor', 'binary_sensor'];

/** The entity a new card starts with: an unused one of a domain a tile shows well. */
export function stubEntity(hass, entities = [], entitiesFallback = []) {
  for (const list of [entities, entitiesFallback, Object.keys(hass?.states ?? {})]) {
    for (const domain of STUB_DOMAINS) {
      const found = (list ?? []).find((id) => typeof id === 'string' && id.startsWith(`${domain}.`));
      if (found) return found;
    }
  }
  return 'sun.sun';
}

/** The visual editor: Home Assistant's own card fields under `card`, and the card style. */
const CONFIG_FORM = {
  schema: [
    {
      name: 'card', type: 'expandable', title: 'Home Assistant card', expanded: true,
      schema: [
        { name: 'type', required: true, selector: { select: { mode: 'dropdown',
          options: BOUND_CARD_TYPES.map((value) => ({ value, label: value[0].toUpperCase() + value.slice(1) })) } } },
        { name: 'entity', required: true, selector: { entity: {} } },
        { name: 'name', selector: { text: {} } },
      ],
    },
    { name: 'card_style', selector: { select: { mode: 'dropdown',
      options: CARD_STYLES.map(([value, label]) => ({ value, label })) } } },
  ],
  computeLabel: (field) => ({
    type: 'Card type', entity: 'Entity', name: 'Name', card_style: 'Card style',
  })[field.name],
  computeHelper: (field) => (field.name === 'card_style'
    ? 'How Remote Compose draws the card. The card itself, its entity and its actions, stay a normal Home Assistant card.'
    : undefined),
  assertConfig: (config) => {
    if (!BOUND_CARD_TYPES.includes(config?.card?.type)) {
      throw new Error('This card type is edited in YAML.');
    }
    if (config.template_url != null || config.design != null) {
      throw new Error('A card with its own template is edited in YAML.');
    }
    if (config.bindings != null || config.actions != null) {
      throw new Error('A card with custom bindings or actions is edited in YAML.');
    }
  },
};

const parsedColors = new Map();
let colorProbe = null;

/** A CSS colour as an ARGB int, or null when it isn't one (a gradient, `none`, unset). */
export function argbColor(value) {
  const css = value.trim();
  if (!css) return null;
  if (parsedColors.has(css)) return parsedColors.get(css);
  if (!colorProbe) {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 1;
    colorProbe = canvas.getContext('2d', { willReadFrequently: true });
  }
  let argb = null;
  if (globalThis.CSS?.supports('color', css)) {
    // Drawn, not parsed: any colour syntax the browser knows comes back as sRGB bytes.
    colorProbe.clearRect(0, 0, 1, 1);
    colorProbe.fillStyle = css;
    colorProbe.fillRect(0, 0, 1, 1);
    const [r, g, b, a] = colorProbe.getImageData(0, 0, 1, 1).data;
    argb = (a << 24) | (r << 16) | (g << 8) | b;
  }
  parsedColors.set(css, argb);
  return argb;
}

function isPlainObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

/**
 * Where this Home Assistant serves a person's own designs (`user:`), which the public library can't
 * show: its Card Designs add-on (`design_route.py`), then the design account its owner linked from
 * the phone (`design_account_route.py`). Same order as the app (`dashboardDesignLoader`).
 */
const ADDON_DESIGNS = '/api/terrazzo/designs/designs/v1/';
const ACCOUNT_DESIGNS = '/api/terrazzo/account-designs/';
/** How long a page keeps one of those lists, so a view full of designed cards reads it once. */
const HOME_LIST_MS = 60_000;

/** A design key's shape, `domain=cover;device_class=garage`, as an object. */
function shapeOf(shape) {
  return Object.fromEntries((shape ?? '').split(';').filter((part) => part.includes('='))
    .map((part) => [part.slice(0, part.indexOf('=')), part.slice(part.indexOf('=') + 1)]));
}

/**
 * The entry of [designs] (a design manifest's) that draws [card] with the design [designId], or
 * null. Only what the card is counts: its type, its entity's domain and class, and its device. The
 * glyph of the entity's state doesn't, since a person's design draws every state
 * (`DesignsById.find`). It is taken in the wanted style and mode when it has them, else in the
 * default palette: a design someone chose is drawn in the styles it was published in.
 */
export function ownDesignEntry(designs, designId, card, hass, { cardStyle, dark }) {
  const entity = hass?.states?.[card.entity];
  const device = typeof card.entity === 'string' ? deviceInfo(hass, card.entity) : null;
  const known = {
    domain: typeof card.entity === 'string' ? card.entity.split('.')[0] : null,
    device_class: entity?.attributes?.device_class ?? null,
  };
  const mode = dark ? 'dark' : 'light';
  const themes = [`style:${cardStyle}:${mode}`, `style:${cardStyle}:${dark ? 'light' : 'dark'}`, `baked:Material3:${mode}`];
  const themeRank = (theme = '') => {
    const at = themes.indexOf(theme);
    return at >= 0 ? at : theme.endsWith(`:${mode}`) ? themes.length : themes.length + 1;
  };
  const fits = (designs ?? []).filter((entry) => {
    const key = entry?.key;
    if (entry?.designId !== designId || entry.revoked || !key) return false;
    if (key.surface !== 'mobile-app' || key.container != null) return false;
    // A card type with no design of its own is drawn by a tile's (`selectedDesignKeyFor`).
    if (key.cardType !== card.type && (key.cardType !== 'tile' || BOUND_CARD_TYPES.includes(card.type))) return false;
    if (entry.device && !deviceMatches(entry.device, device)) return false;
    const shape = shapeOf(key.shape);
    return Object.keys(known).every((name) => shape[name] == null || shape[name] === '*' || shape[name] === known[name]);
  });
  const rank = (entry) => [
    entry.key.cardType === card.type ? 0 : 1,
    entry.device ? -deviceRank(entry.device) : 0,
    themeRank(entry.key.theme),
  ];
  return fits.map((entry) => [rank(entry), entry])
    .sort(([a], [b]) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2])[0]?.[1] ?? null;
}

const homeLists = new Map();

/** The designs [base] lists, asked with the person's own Home Assistant session. */
async function homeDesigns(hass, base) {
  const key = `${hass.user?.id}\n${base}`;
  const kept = homeLists.get(key);
  if (kept && Date.now() - kept.at < HOME_LIST_MS) return kept.designs;
  const designs = (async () => {
    const response = await hass.fetchWithAuth(`${base}manifest.json`);
    if (!response.ok) {
      const problem = await response.json().catch(() => null);
      throw new Error(problem?.message ?? `Home Assistant couldn't list your designs (${response.status})`);
    }
    return (await response.json()).designs ?? [];
  })();
  homeLists.set(key, { at: Date.now(), designs });
  // A failure is forgotten: the next card, or the next start, asks again.
  designs.catch(() => { if (homeLists.get(key)?.designs === designs) homeLists.delete(key); });
  return designs;
}

/**
 * The bytes of a person's own design [designId] for [card] through this Home Assistant, or null
 * when none of its lists has it. [problems] collects why a list couldn't be read.
 */
export async function loadHomeDesign(hass, designId, card, choice, problems = []) {
  const addon = await hass.callWS({ type: 'terrazzo/design_server' }).then((found) => !!found?.available, () => false);
  for (const base of addon ? [ADDON_DESIGNS, ACCOUNT_DESIGNS] : [ACCOUNT_DESIGNS]) {
    try {
      const entry = ownDesignEntry(await homeDesigns(hass, base), designId, card, hass, choice);
      if (!entry) continue;
      const response = await hass.fetchWithAuth(`${base}blobs/${entry.sha256}.rc`);
      if (!response.ok) throw new Error(`Home Assistant couldn't fetch the design (${response.status})`);
      return await verifiedDesign(await response.arrayBuffer(), entry.sha256);
    } catch (error) {
      problems.push(error.message);
    }
  }
  return null;
}

// Register a distinct tag: HA already owns <ha-card> for its card chrome.
export class RemoteComposeCard extends HaCardElement {
  static get observedAttributes() { return HaCardElement.observedAttributes; }
  attributeChangedCallback(name, previous, next) {
    if (name === 'read-only' && this.ownCard) this.ownCard.inert = next != null;
    super.attributeChangedCallback(name, previous, next);
  }
  setConfig(config) {
    const watchFace = config.card?.type === WATCH_FACE_CARD_TYPE;
    if (!isPlainObject(config.card) || typeof config.card.type !== 'string' || !config.card.type.trim()) {
      throw new Error('Remote Compose needs `card`: the Home Assistant card it draws.');
    }
    if (watchFace) {
      // A published Wear OS face (design server WatchFaces): it ticks on the player's clock and
      // carries its own defaults for what a watch would push, so no host bindings are needed.
      if (typeof config.card.face !== 'string' || !config.card.face.trim()) {
        throw new Error('A watchface card needs `face`: a design id published on ui.coo.ee.');
      }
      if (config.card.size != null && !(Number.isInteger(config.card.size) && config.card.size >= 64 && config.card.size <= 1024)) {
        throw new Error('A watchface card\'s `size` is a whole number of pixels, 64 to 1024.');
      }
    }
    if (config.design_id != null) {
      if (typeof config.design_id !== 'string' || !DESIGN_ID.test(config.design_id) || !config.design_id.trim()) {
        throw new Error('design_id must be a design id such as library:tile.');
      }
      if (config.design != null || config.template_url != null) {
        throw new Error('Use design_id, design or template_url, not more than one.');
      }
    }
    if (config.template_url != null) {
      if (typeof config.template_url !== 'string' || !config.template_url.trim()) {
        throw new Error('template_url must be a non-empty URL or path.');
      }
      const url = new URL(config.template_url, document.baseURI);
      if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password) {
        throw new Error('template_url must be HTTP(S) without credentials.');
      }
      if (config.design != null) throw new Error('Use template_url or design, not both.');
    }
    if (config.device_id != null) {
      if (typeof config.device_id !== 'string' || !config.device_id.trim()) {
        throw new Error('device_id must be a non-empty string.');
      }
    }
    if (config.bindings != null) {
      if (!isPlainObject(config.bindings)) {
        throw new Error('bindings must be an object mapping variable names to entities.');
      }
      for (const [key, value] of Object.entries(config.bindings)) {
        if (!key.trim() || !(typeof value === 'string' ? value.trim() : isPlainObject(value))) {
          throw new Error(`bindings.${key} must be an entity id or binding object.`);
        }
      }
    }
    if (config.actions != null) {
      if (!isPlainObject(config.actions)) {
        throw new Error('actions must be an object mapping action names to actions.');
      }
      for (const [key, value] of Object.entries(config.actions)) {
        const valid = value === null || value === false || typeof value === 'string' || isPlainObject(value);
        if (!key.trim() || !valid) {
          throw new Error(`actions.${key} must be an entity id, action object, or null/false/"" to disable.`);
        }
      }
    }
    const previous = JSON.stringify(this.config?.card);
    if (previous !== JSON.stringify(config.card)) this.inputDrafts?.clear();
    this.config = structuredClone(config);
    // The card itself changed: Home Assistant's own is made again if it is still needed.
    if (previous !== JSON.stringify(config.card)) this.removeOwnCard?.();
    if (watchFace) this.removeAttribute('require-host-bindings');
    else this.setAttribute('require-host-bindings', '');
    // A design someone chose is drawn or is said to be missing, never swapped for another.
    this.setAttribute('require-design', '');
    // Set local mode before attributes can trigger an asynchronous start/OAuth.
    this.hostValues = hostValuesFromConfig(this._hass?.config);
    this.entityRegistry = isPlainObject(this._hass?.entities) ? this._hass.entities : null;
    this.setStates(this._hass?.states ?? {});
    const attrs = {
      card: JSON.stringify(config.card),
      library: config.library ?? DEFAULT_LIBRARY,
      design: config.design,
      'design-id': config.design_id,
      'template-url': config.template_url,
      'card-style': config.card_style ?? DEFAULT_CARD_STYLE,
      'device-id': config.device_id,
      bindings: config.bindings != null ? JSON.stringify(config.bindings) : undefined,
      actions: config.actions != null ? JSON.stringify(config.actions) : undefined,
      // A face is square: by default as tall as the document is wide.
      height: config.height ?? (watchFace ? (config.card.size ?? WATCH_FACE_DEFAULT_SIZE) : undefined),
      theme: this._hass?.themes?.darkMode ? 'dark' : 'light',
    };
    for (const [name, value] of Object.entries(attrs)) {
      if (value == null) this.removeAttribute(name);
      else this.setAttribute(name, String(value));
    }
    this.followTheme();
  }
  set hass(hass) {
    const previous = this._hass;
    const wasAuthenticated = !!previous;
    const accountChanged = this._hass?.user?.id != null && this._hass.user.id !== hass?.user?.id;
    if (accountChanged) { this.inputDrafts.clear(); this.forgetSetPoints(); this.stop(); }
    this._hass = hass;
    // Home Assistant's own unit system, for a design that shows its unit (a °F thermostat).
    this.hostValues = hostValuesFromConfig(hass.config);
    this.entityRegistry = isPlainObject(hass.entities) ? hass.entities : null;
    this.setStates(hass.states);
    if (!wasAuthenticated && this.player) this.configureInputPlayer(this.player, this.config.card);
    this.setAttribute('theme', hass.themes?.darkMode ? 'dark' : 'light');
    if (hass.themes !== previous?.themes || hass.selectedTheme !== previous?.selectedTheme) this.followTheme();
    if (this.ownCard) this.ownCard.hass = hass;
    if (accountChanged || this.awaitsHass) this.start();
  }
  /** Whether a Remote Compose design may draw [config]'s card; Home Assistant's own does otherwise. */
  static drawable(config) {
    // A thermostat only with a design (`pack:thermostat-…`): the library's own needs converter
    // bindings this host doesn't push.
    if (config.design_id != null || config.design != null || config.template_url != null) return true;
    const { type, entity, features } = config.card;
    if ([WATCH_FACE_CARD_TYPE, MESSAGE_CARD_TYPE].includes(type)) return true;
    // The library's tile has no part for `features:`, and they are the card's controls.
    if (!BOUND_CARD_TYPES.includes(type) || (Array.isArray(features) && features.length > 0)) return false;
    return type === 'gauge' || STEADY_ICON_DOMAINS.includes(String(entity ?? '').split('.')[0]);
  }
  async start() {
    this.awaitsHass = false;
    if (!this.config || RemoteComposeCard.drawable(this.config)) {
      // The library picks a design by what the entity is, which only Home Assistant knows.
      if (this.config && !this._hass && !this.usesOwnDesign()) { this.awaitsHass = true; this.stop(); return; }
      return super.start();
    }
    this.stop();
    await this.showOwnCard();
  }
  /** Whether the config names what draws the card, so that no design has to be looked up for it. */
  usesOwnDesign() {
    const { card, design_id: id, design, template_url: url } = this.config;
    return id != null || design != null || url != null
      || [WATCH_FACE_CARD_TYPE, MESSAGE_CARD_TYPE].includes(card.type);
  }
  async hostDesign(card, choice) {
    this.homeProblems = [];
    if (!choice.designId?.startsWith('user:')) return null;
    if (!this._hass) {
      this.awaitsHass = true;
      throw new Error('waiting for Home Assistant');
    }
    return loadHomeDesign(this._hass, choice.designId, card, choice, this.homeProblems);
  }
  async play(RC, bytes, card) {
    await super.play(RC, bytes, card);
    if (this.player) this.removeOwnCard();
  }
  /**
   * No design draws the card, so Home Assistant's own does: the card is always there and always
   * works. Only an administrator, who can do something about it, is told why a chosen design isn't.
   */
  designFailed(card, error) {
    if (this.awaitsHass) return;
    // These two are Remote Compose's own; Home Assistant has nothing to draw them with.
    if ([WATCH_FACE_CARD_TYPE, MESSAGE_CARD_TYPE].includes(card.type)) return super.designFailed(card, error);
    const chosen = this.config.design_id ?? this.config.design ?? this.config.template_url;
    const reason = [...(this.homeProblems ?? []), error.message][0];
    this.showOwnCard(chosen != null && this._hass?.user?.is_admin
      ? `This is Home Assistant's own card. Your chosen design couldn't be shown: ${reason}` : '');
  }
  async showOwnCard(notice = '') {
    const generation = this.generation;
    if (!this.ownCard) {
      let element;
      try {
        const helpers = await window.loadCardHelpers();
        if (generation !== this.generation) return;
        element = helpers.createCardElement(this.config.card);
      } catch (error) {
        if (generation === this.generation) this.setStatus('error', `ha-card: ${error.message}`);
        return;
      }
      this.placeOwnCard(element);
    }
    // A card given a fixed number of rows has no room below it: the note would cover the next card.
    const roomy = typeof this.config.grid_options?.rows !== 'number';
    this.setStatus('home-assistant', roomy ? notice : '');
    this.ownCard.title = roomy ? '' : notice;
    // Home Assistant asks for the size again, which is now its own card's.
    this.dispatchEvent(new CustomEvent('card-updated', { bubbles: true, composed: true }));
  }
  placeOwnCard(element) {
    this.removeOwnCard();
    this.ownCard = element;
    // Home Assistant's card runs its own actions, past the check in [tap].
    element.inert = this.hasAttribute('read-only');
    if (this._hass) element.hass = this._hass;
    // A card whose code arrives later asks to be made again (Home Assistant's `ll-rebuild`).
    element.addEventListener('ll-rebuild', (event) => {
      event.stopPropagation();
      if (this.ownCard !== element) return;
      this.removeOwnCard();
      this.showOwnCard(this.statusLine.textContent || element.title);
    }, { once: true });
    this.canvas.parentElement.style.display = 'none';
    this.shadowRoot.insertBefore(element, this.statusLine);
  }
  removeOwnCard() {
    if (!this.ownCard) return;
    this.ownCard.remove();
    this.ownCard = null;
    this.canvas.parentElement.style.display = '';
    this.fit();
  }
  /**
   * Read the theme's colours off this element, where Home Assistant's cards read them, so a theme
   * set on the view counts too. Only for the Home Assistant style: any other has its own colours.
   */
  followTheme() {
    if (!this.isConnected || this.getAttribute('card-style') !== THEMED_STYLE) {
      if (this.themeColor) this.setThemeColors(null);
      return;
    }
    const read = () => {
      const computed = getComputedStyle(this);
      this.setThemeColors((name) => argbColor(computed.getPropertyValue(name)));
    };
    read();
    // A view applies its own theme as it updates, which can be after its cards are given `hass`.
    cancelAnimationFrame(this._themeFrame);
    this._themeFrame = requestAnimationFrame(() => { if (this.isConnected && this.themeColor) read(); });
  }
  configureInputPlayer(player, card) {
    if (card.type !== MESSAGE_CARD_TYPE) return super.configureInputPlayer(player, card);
    if (!player.configureInputs) throw new Error('Update the player to use message inputs');
    const editable = !!this._hass && !this.hasAttribute('read-only');
    player.configureInputs({ editable, drafts: this.inputDrafts,
      onSubmit: (action) => {
        if (action !== MESSAGE_SUBMIT || !this._hass || this.hasAttribute('read-only')) return;
        try { this.tap(messageAction(this.config.card, this._hass.states, this.inputDrafts)); }
        catch (error) { this.setStatus('error', error.message); }
      },
    });
  }
  /** The card the picker previews and a new card starts as (HA adds `type`). */
  static getStubConfig(hass, entities, entitiesFallback) {
    loadSuggestionIndex();
    return { card: { type: 'tile', entity: stubEntity(hass, entities, entitiesFallback) } };
  }
  static getConfigForm() {
    loadSuggestionIndex();
    return CONFIG_FORM;
  }
  getCardSize() { return Math.max(1, Math.ceil((this.offsetHeight || 120) / 50)); }
  getGridOptions() {
    const own = this.ownCard?.getGridOptions?.();
    if (!own) return { columns: 12, rows: 'auto' };
    // Home Assistant's card asks for its own rows alone: a note below it needs the section to grow.
    return this.statusLine.textContent ? { ...own, rows: 'auto' } : own;
  }
  /**
   * A press where [card]'s drawing has nothing to press: the card's own `tap_action`, else what it
   * shows. One entity opens Home Assistant's details; several open its history page with all of
   * them on it, except from a card whose rows or cards each open their own.
   */
  tapMissed(card) {
    const taps = this.taps;
    // A slider hears the press as a touch, and says so right after.
    setTimeout(() => {
      if (taps !== this.taps || this.held || this.ownCard) return;
      if ([WATCH_FACE_CARD_TYPE, MESSAGE_CARD_TYPE].includes(card.type)) return;
      const entities = card.type === 'markdown' ? templateEntityIds(card.content, this._hass?.states) : cardEntityIds(card);
      if (isPlainObject(card.tap_action)) return this.tap(parseLovelaceAction(card.tap_action, entities[0] ?? null));
      if (entities.length === 1) return this.tap({ kind: 'MoreInfo', entityId: entities[0] });
      if (entities.length > 1 && !ROW_CARD_TYPES.includes(card.type)) {
        this.tap({ kind: 'Navigate', path: `/history?entity_id=${entities.join(',')}` });
      }
    });
  }
  async tap(action) {
    this.taps = (this.taps ?? 0) + 1;
    if (this.hasAttribute('read-only') || !this._hass || !action || action.kind === 'None') return;
    // The action's own question (a row's, a named action's), else the card's: a design's buttons ask
    // it too.
    const confirmation = action.confirmation ?? this.config.card.tap_action?.confirmation;
    if (confirmation && !confirmation.exemptions?.some((e) => e.user === this._hass.user.id)) {
      if (!window.confirm(confirmation.text || 'Run this action?')) return;
    }
    try {
      if (action.kind === 'MoreInfo') {
        this.dispatchEvent(new CustomEvent('hass-more-info', {
          detail: { entityId: action.entityId }, bubbles: true, composed: true,
        }));
      } else if (action.kind === 'Navigate') {
        const url = new URL(action.path, location.href);
        if (url.origin !== location.origin) throw new Error('Navigation must stay in Home Assistant');
        history.pushState(null, '', url);
        window.dispatchEvent(new CustomEvent('location-changed', { detail: { replace: false } }));
      } else if (action.kind === 'Url') {
        if (/^https?:/i.test(action.url)) window.open(action.url, '_blank', 'noopener');
      } else {
        const call = serviceCallFor(action);
        if (call) {
          const configured = this.config.card.tap_action;
          // Keep HA's full target (entity arrays, area/device/floor IDs) and service data. An
          // entity action (a garage door's Close) runs on the card's own entity, never the tap's.
          const target = action.entityAction ? call.target : configured?.target ?? call.target;
          await this.sendCall({ ...call, target },
            () => this._hass.callService(call.domain, call.service, call.service_data, target));
        }
      }
    } catch (error) {
      this.setStatus('error', `Action failed: ${error.message}`);
    }
  }
  connectedCallback() {
    super.connectedCallback?.();
    this.followTheme();
    if (this._longPressCleanup) return;
    let timer = null;
    let startX = 0;
    let startY = 0;
    let suppressNextClick = false;
    const cancel = () => {
      if (timer != null) { clearTimeout(timer); timer = null; }
    };
    const onDown = (event) => {
      if (event.button !== 0 || !event.isPrimary) return;
      const entityId = this.config?.card?.entity;
      // Home Assistant's own card has its own hold action.
      if (!entityId || this.ownCard) return;
      startX = event.clientX;
      startY = event.clientY;
      suppressNextClick = false;
      this.held = false;
      cancel();
      timer = setTimeout(() => {
        timer = null;
        suppressNextClick = true;
        this.held = true;
        this.dispatchEvent(new CustomEvent('hass-more-info', {
          detail: { entityId }, bubbles: true, composed: true,
        }));
      }, 500);
    };
    const onMove = (event) => {
      if (timer == null) return;
      if (Math.hypot(event.clientX - startX, event.clientY - startY) > 10) cancel();
    };
    const onClick = (event) => {
      if (!suppressNextClick) return;
      suppressNextClick = false;
      event.stopPropagation();
      event.preventDefault();
    };
    this.addEventListener('pointerdown', onDown, true);
    this.addEventListener('pointermove', onMove, true);
    this.addEventListener('pointerup', cancel, true);
    this.addEventListener('pointercancel', cancel, true);
    this.addEventListener('click', onClick, true);
    this._longPressCleanup = () => {
      cancel();
      this.removeEventListener('pointerdown', onDown, true);
      this.removeEventListener('pointermove', onMove, true);
      this.removeEventListener('pointerup', cancel, true);
      this.removeEventListener('pointercancel', cancel, true);
      this.removeEventListener('click', onClick, true);
    };
  }
  disconnectedCallback() {
    this._longPressCleanup?.();
    this._longPressCleanup = null;
    super.disconnectedCallback?.();
  }
}
// Terrazzo adds this module as a Lovelace resource; a resource the user added with another URL
// (a cache-busting query, an absolute URL) loads a second copy that must not redefine it.
if (!customElements.get('remote-compose-card')) {
  customElements.define('remote-compose-card', RemoteComposeCard);
  // HA's frontend sets `hass` on <home-assistant> after this resource loads; look once it's idle.
  const idle = globalThis.requestIdleCallback ?? ((run) => globalThis.setTimeout?.(run, 2000));
  idle?.(() => preloadForEditors());
  window.customCards = window.customCards || [];
  window.customCards.push({ type: 'remote-compose-card', name: 'Remote Compose',
    description: 'A Home Assistant card drawn by Remote Compose, in a card style or a design made for your device',
    preview: true, documentationURL: DOCUMENTATION_URL, getEntitySuggestion });
}
