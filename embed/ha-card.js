/**
 * `<ha-card>`: one Home Assistant card on any web page.
 *
 *   <script type="module" src="https://ha.coo.ee/embed/v1/ha-card.js"></script>
 *   <ha-card hass="https://my-ha.example:8123"
 *            design="<sha256 of the template>"
 *            card='{"type":"tile","entity":"light.kitchen"}'></ha-card>
 *
 * The card's look is a values-free card design template from the design library
 * (`<library>/blobs/<sha256>.rc`, see docs/architecture/card-design-server.md), played by the
 * TypeScript RemoteCompose player. Its values come from the *viewer's own* Home Assistant: the
 * viewer signs in with HA's OAuth (client_id = this page's origin, the way HA's Cast receiver
 * does), and the card subscribes to its entities over HA's WebSocket API and pushes the slot
 * bindings a template reads. A tap runs one of the card's own actions through `call_service`.
 * Nothing about the viewer's Home Assistant ever reaches the design server.
 *
 * Design: docs/architecture/card-embedding.md. This file is served as is (no build step) by the
 * design server at `/embed/v1/ha-card.js`, next to the player at `/embed/v1/rc-player.js`.
 *
 * The binding functions are a port of `ha-model` (`formatState`, `HaLiveBindings`,
 * `CardDesignSlots.slotBindings`); `embed/test/bindings-golden.json` pins them to the Kotlin
 * output on both sides (`EmbedBindingsGoldenTest` in design-server, `bindings.test.mjs` here).
 */

// ---------------------------------------------------------------------------------------------
// Bindings: a port of ha-model's host-reproducible slot bindings.
// ---------------------------------------------------------------------------------------------

/** `CardDesignSlots.CARD_TITLE`. */
export const CARD_TITLE = 'card.title';

export const STATUS_AVAILABLE = 0;
export const STATUS_UNAVAILABLE = 1;
export const STATUS_UNKNOWN = 2;
export const STATUS_MISSING = 3;

/** kotlinx `jsonPrimitive.contentOrNull`: a primitive's text, null for null and non-primitives. */
function content(value) {
  if (value === null || value === undefined) return null;
  if (typeof value === 'string') return value;
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  return null;
}

function isObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

export function domainOf(entityId) {
  const dot = entityId.indexOf('.');
  return dot < 0 ? '' : entityId.substring(0, dot);
}

export function slotId(domain, index) {
  return `${domain}.s${index}`;
}

/**
 * What a value that exists but can't be shown honestly reads as (`NO_VALUE` in ha-model): a
 * redacted (`21.xx`) or negative duration. Never a number the entity didn't report.
 */
export const NO_VALUE = '—';

/**
 * `formatState`: the display string the converters bake and the live binding pushes, read the way
 * Home Assistant's frontend shows a state — relative times, binary-sensor words, display
 * precision, currency, durations, compass bearings, count units; free text untouched. A port of
 * ha-model's `HaStateFormat.kt`, rule for rule.
 *
 * [entity] is `{ state, attributes }` for [entityId]. [displayPrecision] is the entity registry's
 * (`dp`); the embed doesn't read the registry, so it passes none, like a snapshot without devices.
 * [nowMs] is the reference instant for relative times (`3 h ago`): the embed's own clock, as on
 * every other host — see `isRelativeTimeState` for refreshing it.
 */
export function formatState(entity, entityId = '', displayPrecision = null, nowMs = Date.now()) {
  const raw = entity ? entity.state : null;
  if (raw === null || raw === undefined) return 'Unavailable';
  if (raw === 'unavailable') return 'Unavailable';
  if (raw === 'unknown') return 'Unknown';
  const attributes = isObject(entity.attributes) ? entity.attributes : {};
  const domain = domainOf(entityId);
  const deviceClass = attrString(attributes, 'device_class');
  const unit = (attrString(attributes, 'unit_of_measurement') ?? '').trim();

  if (isTimestampEntity(domain, deviceClass)) {
    const time = parseInstant(raw);
    if (time !== null) return formatRelativeTime(time, nowMs);
  }
  if (deviceClass === 'date') {
    const date = parseLocalDate(raw);
    if (date !== null) return formatDate(date.year, date.month, date.day);
  }
  if (domain === 'binary_sensor') {
    const label = binarySensorLabel(deviceClass, raw);
    if (label !== null) return label;
  }
  if (isRedacted(raw)) return NO_VALUE;
  if (isNumber(raw)) {
    const precision =
      displayPrecision ?? attrInt(attributes, 'display_precision') ?? attrInt(attributes, 'suggested_display_precision');
    return formatNumericState(raw, unit, deviceClass, precision, attrString(attributes, 'friendly_name'));
  }
  return humanize(raw);
}

/** `formatValueWithUnit`: [value] with its [unit], formatted as `formatState` formats a number. */
export function formatValueWithUnit(value, unit, deviceClass = null, displayPrecision = null) {
  const cleanUnit = (unit ?? '').trim();
  if (isRedacted(value)) return NO_VALUE;
  if (!isNumber(value)) return joinUnit(value, cleanUnit);
  return formatNumericState(value, cleanUnit, deviceClass, displayPrecision, null);
}

/** How often a card showing a relative time re-derives its bindings: well inside a minute. */
const RELATIVE_TIME_TICK_MS = 20_000;

/**
 * `isRelativeTimeState`: whether [entity]'s display string is relative to now (`3 h ago`), so the
 * embed re-derives it on a timer even when the entity doesn't change.
 */
export function isRelativeTimeState(entity, entityId) {
  if (!entity || typeof entity.state !== 'string') return false;
  const attributes = isObject(entity.attributes) ? entity.attributes : {};
  return isTimestampEntity(domainOf(entityId), attrString(attributes, 'device_class')) && parseInstant(entity.state) !== null;
}

/** `string()` in HaStateFormat.kt: a primitive's text, null when absent or blank. */
function attrString(attributes, key) {
  const text = content(attributes[key]);
  return text === null || text.trim().length === 0 ? null : text;
}

/** `int()` in HaStateFormat.kt: kotlinx `intOrNull`, kept to 0..10. */
function attrInt(attributes, key) {
  const text = content(attributes[key]);
  if (text === null || !/^[+-]?\d+$/.test(text)) return null;
  const value = Number.parseInt(text, 10);
  return value >= 0 && value <= 10 ? value : null;
}

/** Kotlin's `kotlin.math.round`: half to even. */
function roundHalfEven(x) {
  const floor = Math.floor(x);
  const diff = x - floor;
  if (diff < 0.5) return floor;
  if (diff > 0.5) return floor + 1;
  return floor % 2 === 0 ? floor : floor + 1;
}

// Time ---------------------------------------------------------------------------------------

const TIMESTAMP_DOMAINS = new Set(['event', 'button', 'input_button', 'scene']);
const MINUTE = 60;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;
const INSTANT =
  /^(\d{4})-(\d{2})-(\d{2})[Tt](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?(?:([Zz])|([+-])(\d{2}):?(\d{2}))$/;

function isTimestampEntity(domain, deviceClass) {
  return deviceClass === 'timestamp' || TIMESTAMP_DOMAINS.has(domain);
}

/** An ISO-8601 instant with an offset (`2026-04-20T12:22:53.298+00:00`) as epoch ms, or null. */
function parseInstant(raw) {
  if (raw.length < 10 || !/^\d/.test(raw)) return null;
  const m = INSTANT.exec(raw);
  if (!m) return null;
  const [year, month, day, hour, minute] = [1, 2, 3, 4, 5].map((i) => Number(m[i]));
  const second = m[6] ? Number(m[6]) : 0;
  if (month < 1 || month > 12 || day < 1 || day > daysIn(year, month) || hour > 23 || minute > 59 || second > 59)
    return null;
  const ms = m[7] ? Number(m[7].padEnd(3, '0').substring(0, 3)) : 0;
  const offset = m[8] ? 0 : (m[9] === '-' ? -1 : 1) * (Number(m[10]) * 60 + Number(m[11])) * 60_000;
  return Date.UTC(year, month - 1, day, hour, minute, second, ms) - offset;
}

function daysIn(year, month) {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

function parseLocalDate(raw) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(raw);
  if (!m) return null;
  const [year, month, day] = [1, 2, 3].map((i) => Number(m[i]));
  if (month < 1 || month > 12 || day < 1 || day > daysIn(year, month)) return null;
  return { year, month, day };
}

/**
 * `formatRelativeTime`: `just now`, `5 min ago`, `3 h ago`, `2 days ago` (`in …` ahead), with
 * Home Assistant's `selectUnit` thresholds; a date (`20 Apr 2026`, local time) a week or more away.
 */
export function formatRelativeTime(timeMs, nowMs) {
  const seconds = Math.trunc((nowMs - timeMs) / 1000);
  const past = seconds >= 0;
  const magnitude = Math.abs(seconds);
  const relative = (text) => (past ? `${text} ago` : `in ${text}`);
  const minutes = roundHalfEven(magnitude / MINUTE);
  const hours = roundHalfEven(magnitude / HOUR);
  const days = roundHalfEven(magnitude / DAY);
  if (magnitude < 45) return past ? 'just now' : 'now';
  if (minutes < 45) return relative(`${minutes} min`);
  if (hours < 22) return relative(`${hours} h`);
  if (days < 7) return relative(days === 1 ? '1 day' : `${days} days`);
  const local = new Date(timeMs);
  return formatDate(local.getFullYear(), local.getMonth() + 1, local.getDate());
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function formatDate(year, month, day) {
  return `${day} ${MONTHS[month - 1]} ${year}`;
}

// Binary sensors: Home Assistant's English state words by device class [off, on] ---------------

const BINARY_SENSOR_LABELS = {
  battery: ['Normal', 'Low'],
  battery_charging: ['Not charging', 'Charging'],
  carbon_monoxide: ['Clear', 'Detected'],
  co: ['Clear', 'Detected'],
  cold: ['Normal', 'Cold'],
  connectivity: ['Disconnected', 'Connected'],
  door: ['Closed', 'Open'],
  garage_door: ['Closed', 'Open'],
  gas: ['Clear', 'Detected'],
  heat: ['Normal', 'Hot'],
  light: ['No light', 'Light detected'],
  lock: ['Locked', 'Unlocked'],
  moisture: ['Dry', 'Wet'],
  motion: ['Clear', 'Detected'],
  moving: ['Not moving', 'Moving'],
  occupancy: ['Clear', 'Detected'],
  opening: ['Closed', 'Open'],
  plug: ['Unplugged', 'Plugged in'],
  presence: ['Away', 'Home'],
  problem: ['OK', 'Problem'],
  running: ['Not running', 'Running'],
  safety: ['Safe', 'Unsafe'],
  smoke: ['Clear', 'Detected'],
  sound: ['Clear', 'Detected'],
  tamper: ['Clear', 'Tampering detected'],
  update: ['Up-to-date', 'Update available'],
  vibration: ['Clear', 'Detected'],
  window: ['Closed', 'Open'],
};

function binarySensorLabel(deviceClass, raw) {
  if (deviceClass === null || !Object.hasOwn(BINARY_SENSOR_LABELS, deviceClass)) return null;
  const [off, on] = BINARY_SENSOR_LABELS[deviceClass];
  if (raw === 'off') return off;
  if (raw === 'on') return on;
  return null;
}

// Enum / free text ---------------------------------------------------------------------------

const ENUM_STATE = /^[a-z0-9_]*[a-z][a-z0-9_]*$/;
const ENUM_LABELS = { heat_cool: 'Heat/Cool', not_home: 'Away' };

/** Known enum / snake_case states humanised; anything else is the entity's own text, untouched. */
function humanize(raw) {
  if (!ENUM_STATE.test(raw)) return raw;
  if (Object.hasOwn(ENUM_LABELS, raw)) return ENUM_LABELS[raw];
  const text = raw.replaceAll('_', ' ');
  return text.charAt(0).toUpperCase() + text.substring(1);
}

// Numbers ------------------------------------------------------------------------------------

const REDACTED = /^-?\d+\.[xX]+$/;
const DECIMAL = /^([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/;

function isRedacted(raw) {
  return REDACTED.test(raw);
}

/** A plain finite decimal. `Number('')` is 0, so a digit is required, as Kotlin's parse does. */
function isNumber(raw) {
  return DECIMAL.test(raw) && /\d/.test(raw) && Number.isFinite(Number(raw));
}

function formatNumericState(value, unit, deviceClass, precision, name) {
  const number = Number(value);
  if (deviceClass === 'duration') {
    const duration = formatDuration(number, unit);
    if (duration !== null) return duration;
  }
  const currency = currencyOf(unit, deviceClass);
  if (currency !== null) return formatMoney(value, currency, precision);
  if (deviceClass === 'wind_direction' || (unit === '°' && mentionsBearing(name))) {
    const degrees = formatDecimal(value, precision ?? 0, precision ?? 0) ?? value;
    return `${compassPoint(number)} ${degrees}°`;
  }
  if (unit === 'm' && (deviceClass === null || deviceClass === 'distance') && Math.abs(number) >= 1000) {
    const km = formatDecimal(scaleDown(value, 3), 0, precision ?? 1);
    return km === null ? joinUnit(value, unit) : `${km} km`;
  }
  const [min, max] = precision !== null ? [precision, precision] : [0, defaultDecimals(deviceClass, unit)];
  const formatted = formatDecimal(value, min, max) ?? value;
  const shownUnit = repeatsName(unit, name) ? '' : countUnit(unit, formatted);
  return joinUnit(formatted, shownUnit);
}

function joinUnit(value, unit) {
  if (unit.length === 0) return value;
  if (unit === '°') return `${value}°`;
  return `${value} ${unit}`;
}

const DECIMALS_BY_UNIT = new Map([
  ...['°C', '°F', '℃', '℉', 'K'].map((u) => [u, 1]),
  ['%', 0],
  ...['W', 'Wh', 'lx', 'ppm', 'ppb', 'µg/m³', 'μg/m³', 'mg/m³', 'dB', 'dBm', 'dBA', 'hPa', 'mbar', 'Pa', 'W/m²', 'mA', 'g', 'cm', 'mL'].map((u) => [u, 0]),
  ...['kW', 'MW', 'kWh', 'MWh', 'A', 'inHg', 'bar', 'm³'].map((u) => [u, 2]),
  ...['V', 'kPa', 'psi', 'km/h', 'mph', 'm/s', 'kn', 'ft/s', 'km', 'mi', 'mm', 'in', 'mm/h', 'in/h', 'L', 'gal', 'kg', 'lb'].map((u) => [u, 1]),
]);
const DECIMALS_BY_CLASS = { temperature: 1, humidity: 0, battery: 0, moisture: 0, illuminance: 0, aqi: 0 };

function defaultDecimals(deviceClass, unit) {
  if (DECIMALS_BY_UNIT.has(unit)) return DECIMALS_BY_UNIT.get(unit);
  if (deviceClass !== null && Object.hasOwn(DECIMALS_BY_CLASS, deviceClass)) return DECIMALS_BY_CLASS[deviceClass];
  return 2;
}

/** `formatDecimal`: HALF_UP to [maxDecimals], trailing zeros trimmed down to [minDecimals]. */
export function formatDecimal(raw, minDecimals, maxDecimals) {
  const rounded = roundDecimal(raw, maxDecimals);
  if (rounded === null) return null;
  if (maxDecimals <= minDecimals || !rounded.includes('.')) return rounded;
  const [whole, fraction] = rounded.split('.');
  const kept = fraction.replace(/0+$/, '').padEnd(minDecimals, '0');
  return kept.length === 0 ? whole : `${whole}.${kept}`;
}

/** Decimal-string HALF_UP rounding, exactly as `HaStateFormat.kt` does it. */
function roundDecimal(raw, decimals) {
  const match = DECIMAL.exec(raw);
  if (!match || !isNumber(raw)) return null;
  const integer = match[2];
  const fraction = match[3] ?? '';
  const exponentText = match[4] ?? '';
  const exponent = exponentText.length === 0 ? 0 : Number.parseInt(exponentText, 10);
  // Kotlin's `toIntOrNull()`: an exponent outside Int is no number this can round.
  if (!Number.isSafeInteger(exponent) || exponent > 2147483647 || exponent < -2147483648) return null;
  const zero = decimals === 0 ? '0' : `0.${'0'.repeat(decimals)}`;
  if (exponent < -400) return zero;
  if (exponent > 400) return null;
  const digits = integer + fraction;
  if (digits.length === 0) return null;
  const decimalAt = integer.length + exponent;
  let whole;
  if (decimalAt <= 0) whole = '0';
  else if (decimalAt >= digits.length) whole = digits + '0'.repeat(Math.min(decimalAt - digits.length, 400));
  else whole = digits.substring(0, decimalAt);
  whole = whole.replace(/^0+/, '') || '0';
  let fractional;
  if (decimalAt <= 0) fractional = '0'.repeat(Math.min(-decimalAt, 400)) + digits;
  else if (decimalAt >= digits.length) fractional = '';
  else fractional = digits.substring(decimalAt);
  fractional = fractional.padEnd(decimals + 1, '0');
  let scaled = (whole + fractional.substring(0, decimals)).replace(/^0+/, '') || '0';
  if (fractional.charAt(decimals) >= '5') {
    const chars = scaled.split('');
    let carry = true;
    for (let i = chars.length - 1; i >= 0 && carry; i--) {
      if (chars[i] === '9') chars[i] = '0';
      else {
        chars[i] = String.fromCharCode(chars[i].charCodeAt(0) + 1);
        carry = false;
      }
    }
    scaled = (carry ? '1' : '') + chars.join('');
  }
  const padded = scaled.padStart(decimals + 1, '0');
  const result = decimals === 0 ? padded : `${padded.slice(0, -decimals)}.${padded.slice(-decimals)}`;
  const isZero = /^[0.]*$/.test(result);
  return match[1] === '-' && !isZero ? `-${result}` : result;
}

/** [raw] divided by 10^[places]: only the exponent moves. */
function scaleDown(raw, places) {
  const match = DECIMAL.exec(raw);
  if (!match) return raw;
  const exponent = match[4] ? Number.parseInt(match[4], 10) : 0;
  const mantissa = raw.split(/[eE]/)[0];
  return `${mantissa}e${exponent - places}`;
}

// Currency -----------------------------------------------------------------------------------

const CURRENCY_SYMBOLS = {
  GBP: '£', EUR: '€', USD: '$', JPY: '¥', CNY: 'CN¥', INR: '₹', KRW: '₩', AUD: 'A$', CAD: 'CA$',
  NZD: 'NZ$', HKD: 'HK$', MXN: 'MX$', BRL: 'R$', ILS: '₪', VND: '₫', TWD: 'NT$', PHP: '₱',
};
const CURRENCY_CODES = new Set([
  ...Object.keys(CURRENCY_SYMBOLS),
  'CHF', 'SEK', 'NOK', 'DKK', 'PLN', 'CZK', 'HUF', 'RON', 'BGN', 'ZAR', 'SGD', 'THB', 'TRY', 'IDR',
  'MYR', 'AED', 'SAR', 'ISK',
]);
const ZERO_DECIMAL_CURRENCIES = new Set(['JPY', 'KRW', 'VND', 'ISK', 'HUF']);
const CURRENCY_UNIT = /^([A-Z]{3})(?:\s*\/\s*(.+))?$/;

function currencyOf(unit, deviceClass) {
  const match = CURRENCY_UNIT.exec(unit);
  if (!match) return null;
  const code = match[1];
  if (!CURRENCY_CODES.has(code) && deviceClass !== 'monetary') return null;
  return { code, per: match[2] && match[2].length > 0 ? match[2] : null };
}

/** `£3.84`, `£0.25/kWh`, `CHF 3.84`. */
function formatMoney(value, currency, precision) {
  const fixed = ZERO_DECIMAL_CURRENCIES.has(currency.code) ? 0 : 2;
  let min;
  let max;
  if (precision !== null) [min, max] = [precision, precision];
  else if (currency.per !== null) [min, max] = [fixed, Math.max(fixed, 4)];
  else [min, max] = [fixed, fixed];
  const amount = formatDecimal(value, min, max) ?? value;
  const negative = amount.startsWith('-');
  const magnitude = negative ? amount.substring(1) : amount;
  const symbol = CURRENCY_SYMBOLS[currency.code];
  const money = symbol !== undefined ? `${symbol}${magnitude}` : `${currency.code} ${magnitude}`;
  const per = currency.per !== null ? `/${currency.per}` : '';
  return (negative ? '-' : '') + money + per;
}

// Durations, bearings, names, counts ---------------------------------------------------------

const SECOND_UNITS = new Set(['s', '', 'ms', 'µs', 'μs']);

/** `1 h 05 min`, `5 min`, `45 s`, `2 d 3 h`; negative is NO_VALUE; null for an unknown unit. */
function formatDuration(value, unit) {
  let seconds;
  switch (unit) {
    case 'd': seconds = value * DAY; break;
    case 'h': seconds = value * HOUR; break;
    case 'min': seconds = value * MINUTE; break;
    case 's':
    case '': seconds = value; break;
    case 'ms': seconds = value / 1000; break;
    case 'µs':
    case 'μs': seconds = value / 1_000_000; break;
    default: return null;
  }
  if (seconds < 0) return NO_VALUE;
  const total = roundHalfEven(seconds);
  const pad = (n) => String(n).padStart(2, '0');
  if (total < MINUTE) return `${total} s`;
  if (total < HOUR) {
    const rest = total % MINUTE;
    const minutes = Math.floor(total / MINUTE);
    return rest === 0 || !SECOND_UNITS.has(unit) ? `${minutes} min` : `${minutes} min ${pad(rest)} s`;
  }
  if (total < DAY) {
    const minutes = Math.floor((total % HOUR) / MINUTE);
    const hours = Math.floor(total / HOUR);
    return minutes === 0 ? `${hours} h` : `${hours} h ${pad(minutes)} min`;
  }
  const hours = Math.floor((total % DAY) / HOUR);
  const days = Math.floor(total / DAY);
  return hours === 0 ? `${days} d` : `${days} d ${hours} h`;
}

const COMPASS = ['N', 'NNE', 'NE', 'ENE', 'E', 'ESE', 'SE', 'SSE', 'S', 'SSW', 'SW', 'WSW', 'W', 'WNW', 'NW', 'NNW'];

/** The 16-point compass point for a bearing in degrees. */
export function compassPoint(degrees) {
  const normalized = (((degrees % 360) + 360) % 360);
  return COMPASS[Math.trunc((normalized + 11.25) / 22.5) % 16];
}

function mentionsBearing(name) {
  if (name === null) return false;
  const lower = name.toLowerCase();
  return lower.includes('bearing') || lower.includes('direction');
}

/** A unit the entity's name already ends with (`UV index` on "Garden UV index"): shown once. */
function repeatsName(unit, name) {
  if (name === null || unit.length < 3 || !/\p{L}/u.test(unit)) return false;
  const lowerName = name.trim().toLowerCase();
  const lowerUnit = unit.toLowerCase();
  if (!lowerName.endsWith(lowerUnit)) return false;
  const before = lowerName.length - lowerUnit.length - 1;
  return before < 0 || !/[\p{L}\p{Nd}]/u.test(lowerName.charAt(before));
}

const COUNT_UNITS = new Map([
  ...['alert', 'commit', 'cycle', 'device', 'download', 'email', 'error', 'event', 'file', 'follower', 'fork',
    'issue', 'item', 'message', 'notification', 'package', 'pull request', 'request', 'star', 'step', 'task',
    'time', 'update', 'visitor', 'warning', 'watcher'].map((one) => [one, `${one}s`]),
  ['entity', 'entities'],
  ['person', 'people'],
]);
const COUNT_SINGULAR = new Map([...COUNT_UNITS].map(([one, many]) => [many, one]));

/** `1 star`, `2 stars`: a known count unit agreeing with [formatted]; any other unit unchanged. */
function countUnit(unit, formatted) {
  const singular = COUNT_SINGULAR.get(unit) ?? (COUNT_UNITS.has(unit) ? unit : null);
  if (singular === null) return unit;
  return formatted === '1' || formatted === '-1' ? singular : COUNT_UNITS.get(singular);
}

const ON_OFF = new Set(['light', 'switch', 'input_boolean', 'fan', 'siren', 'humidifier', 'binary_sensor']);
const MEDIA_INACTIVE = new Set(['off', 'idle', 'standby', 'paused', 'unavailable']);
const MEDIA_KNOWN = new Set(['playing', 'paused', 'idle', 'off', 'on', 'standby', 'buffering', 'unavailable']);
const CLIMATE_ACTIVE = new Set(['heat', 'cool', 'heat_cool', 'auto', 'dry', 'fan_only']);
const ALARM_ACTIVE = new Set([
  'armed_home', 'armed_away', 'armed_night', 'armed_vacation', 'armed_custom_bypass',
  'triggered', 'pending', 'arming', 'disarming',
]);

/** `HaEntity.isActive`, null for domains without an active concept. */
function isActive(domain, state) {
  if (ON_OFF.has(domain)) return state === 'on';
  switch (domain) {
    case 'cover':
      return state === 'open' || state === 'opening' || state === 'closing';
    case 'lock':
      return state === 'locked';
    case 'media_player':
      // An unrecognised raw state parses to MediaPlayerState.Unknown, which is inactive.
      return MEDIA_KNOWN.has(state) && !MEDIA_INACTIVE.has(state);
    case 'climate':
      return CLIMATE_ACTIVE.has(state);
    case 'alarm_control_panel':
      return ALARM_ACTIVE.has(state);
    case 'vacuum':
      return state === 'cleaning' || state === 'returning';
    case 'person':
    case 'device_tracker':
      return state === 'home';
    default:
      return null;
  }
}

/** `HaLiveBindings.isOn` ↔ `<slot>.is_on`. */
export function isOn(entityId, state) {
  return isActive(domainOf(entityId), state) ?? (state === 'on' || state === 'open');
}

/** `HaLiveBindings.isAvailable` ↔ `<slot>.is_available`. */
export function isAvailable(state) {
  return state !== 'unavailable' && state !== 'unknown';
}

/** `AlarmStateInt`: wire keys, never reordered. */
const ALARM_STATE_INT = {
  disarmed: 0, armed_home: 1, armed_away: 2, armed_night: 3, armed_vacation: 4,
  armed_custom_bypass: 5, triggered: 6, pending: 7, arming: 8, disarming: 9, unavailable: 10,
};

/** `HaLiveBindings.coverStateInt`: wire keys, never reordered; anything else is 5 (unknown). */
const COVER_STATE_INT = { closed: 0, open: 1, opening: 2, closing: 3, unavailable: 4 };

/** `HaLiveBindings.stateInt` ↔ `<slot>.state_int`; null when the domain has no int key. */
export function stateInt(entityId, state) {
  switch (domainOf(entityId)) {
    case 'alarm_control_panel':
      return Object.hasOwn(ALARM_STATE_INT, state) ? ALARM_STATE_INT[state] : 11;
    case 'cover':
      return Object.hasOwn(COVER_STATE_INT, state) ? COVER_STATE_INT[state] : 5;
    default:
      return null;
  }
}

// Kotlin's toFloatOrNull follows Java's Float.valueOf grammar: surrounding control/space
// characters, an optional f/F/d/D suffix. Hexadecimal floats are not supported here; no Home
// Assistant state is one.
const JAVA_DECIMAL = /^[\x00-\x20]*[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?[fFdD]?[\x00-\x20]*$/;

/** `HaLiveBindings.numericState` ↔ `<slot>.numeric_state` (a 32-bit float), null if none. */
export function numericState(state) {
  if (!JAVA_DECIMAL.test(state)) return null;
  // eslint-disable-next-line no-control-regex
  const text = state.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '').replace(/[fFdD]$/, '');
  const value = Math.fround(Number(text));
  return Number.isFinite(value) ? value : null;
}

/**
 * `HaLiveBindings.lastChanged` ↔ `<slot>.last_changed`: HA's `last_changed` as whole Unix seconds,
 * 0 when unknown. The document formats "5 min ago" from it against the player's own clock.
 */
export function lastChanged(entity) {
  const seconds = entity ? entity.last_changed : undefined;
  return typeof seconds === 'number' && Number.isFinite(seconds) ? Math.floor(seconds) : 0;
}

/**
 * `HaLiveBindings.lastChangedOffset` ↔ `<slot>.last_changed_offset`: the UTC offset in force at
 * `last_changed` in the browser's time zone, in seconds; 0 when unknown. The document dates a week-old
 * change with it, so a daylight-saving switch since doesn't move the change to the next day.
 */
export function lastChangedOffset(entity) {
  const seconds = lastChanged(entity);
  // `0 -`, not unary minus: a zero offset must be 0, not -0.
  return seconds === 0 ? 0 : 0 - new Date(seconds * 1000).getTimezoneOffset() * 60;
}

/** `CardDesignSlots.statusOf` ↔ `<slot>.status`. */
export function statusOf(entity) {
  const state = entity ? entity.state : null;
  if (state === null || state === undefined) return STATUS_MISSING;
  if (state === 'unavailable') return STATUS_UNAVAILABLE;
  if (state === 'unknown') return STATUS_UNKNOWN;
  return STATUS_AVAILABLE;
}

/**
 * `CardDesignSlots.slotEntries`: the entities a card binds, in slot order, each with the config
 * object it came from (for its `tap_action`). Null when the card binds none.
 */
export function slotEntries(card) {
  if (!isObject(card)) return null;
  const entity = content(card.entity);
  if (entity !== null) return [{ entityId: entity, name: content(card.name), config: card }];
  if (Array.isArray(card.cards)) {
    return card.cards.flatMap((child) => {
      if (!isObject(child) || content(child.type) === null) return [];
      return slotEntries(child) ?? [];
    });
  }
  if (Array.isArray(card.elements)) {
    return card.elements.flatMap((el) => {
      const id = isObject(el) ? content(el.entity) : null;
      return id === null ? [] : [{ entityId: id, name: null, config: el }];
    });
  }
  if (!Array.isArray(card.entities)) return null;
  return card.entities.flatMap((row) => {
    if (isObject(row)) {
      const id = content(row.entity);
      return id === null ? [] : [{ entityId: id, name: content(row.name), config: row }];
    }
    const id = content(row);
    return id === null ? [] : [{ entityId: id, name: null, config: null }];
  });
}

/** `CardDesignSlots.cardTitle`. */
export function cardTitle(card) {
  return content(card.heading) ?? content(card.title);
}

/** Extract the entity id referenced by a semantic binding entry (string shorthand or object). */
export function bindingEntityId(spec) {
  if (typeof spec === 'string') return spec.trim() || null;
  if (isObject(spec)) return content(spec.entity);
  return null;
}

/** The distinct real entity ids a card binds: what the embed subscribes to. */
export function cardEntityIds(card, bindingsConfig = null) {
  const ids = new Set((slotEntries(card) ?? []).map((e) => e.entityId));
  const map = isObject(bindingsConfig) ? bindingsConfig : isObject(card?.bindings) ? card.bindings : null;
  if (map) {
    for (const spec of Object.values(map)) {
      const id = bindingEntityId(spec);
      if (id !== null) ids.add(id);
    }
  }
  return [...ids];
}

/**
 * `CardDesignSlots.slotBindings`: every binding a template reads, keyed by slot name, from
 * [states] (entity id → `{ state, attributes }`). Missing values get neutral defaults.
 */
export function slotBindings(card, states) {
  const strings = {};
  const booleans = {};
  const ints = {};
  const floats = {};
  const title = cardTitle(card);
  if (title !== null) strings[CARD_TITLE] = title;
  (slotEntries(card) ?? []).forEach((entry, i) => {
    const entityId = entry.entityId;
    const slot = slotId(domainOf(entityId), i);
    const state = states[entityId] ?? null;
    const name =
      entry.name ?? content(state && state.attributes ? state.attributes.friendly_name : null) ?? entityId;
    strings[`${slot}.state`] = formatState(state, entityId);
    strings[`${slot}.name`] = name;
    booleans[`${slot}.is_on`] = state ? isOn(entityId, state.state) : false;
    booleans[`${slot}.is_available`] = state ? isAvailable(state.state) : false;
    ints[`${slot}.state_int`] = (state ? stateInt(entityId, state.state) : null) ?? -1;
    ints[`${slot}.status`] = statusOf(state);
    ints[`${slot}.last_changed`] = lastChanged(state);
    ints[`${slot}.last_changed_offset`] = lastChangedOffset(state);
    floats[`${slot}.numeric_state`] = (state ? numericState(state.state) : null) ?? Number.NaN;
  });
  return { strings, booleans, ints, floats };
}

// ---------------------------------------------------------------------------------------------
// Binding recipes: a port of ha-model's `CardBindingRecipe`, a template's card-level bindings
// (`card.min`, `card.range`, …) as data.
// ---------------------------------------------------------------------------------------------

/** `CardBindingRecipe.BINDING`: the named string a template carries its recipe in. */
export const RECIPE_BINDING = 'meta.binding_recipe';
const RECIPE_VERSION = 1;
const JAVA_SPECIAL = /^[\x00-\x20]*([+-]?)(NaN|Infinity)[\x00-\x20]*$/;

/** Kotlin's `String.toDoubleOrNull` (decimal forms; hexadecimal floats read as null). */
function toDoubleOrNull(text) {
  const special = JAVA_SPECIAL.exec(text);
  if (special) return special[2] === 'NaN' ? Number.NaN : special[1] === '-' ? -Infinity : Infinity;
  if (!JAVA_DECIMAL.test(text)) return null;
  // eslint-disable-next-line no-control-regex
  const value = Number(text.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '').replace(/[fFdD]$/, ''));
  return Number.isNaN(value) ? null : value;
}

/** `CardBindingRecipe.formatRangeNumber`: whole numbers bare, else one decimal, half up. */
export function formatRangeNumber(d) {
  if (!Number.isFinite(d)) return String(d);
  if (Number.isInteger(d)) return BigInt(d).toString();
  const tenths = Math.floor(d * 10 + 0.5);
  const sign = tenths < 0 ? '-' : '';
  const abs = Math.abs(tenths);
  return `${sign}${Math.floor(abs / 10)}.${abs % 10}`;
}

/** `CardBindingRecipe.rangeText`. */
export function rangeText(min, max, unit) {
  return `${formatRangeNumber(min)} – ${formatRangeNumber(max)} ${unit ?? ''}`;
}

/** `CardBindingRecipe.hvacLabel`: a thermostat's activity as its card's chip names it. */
const HVAC_LABELS = {
  heating: 'Heating', cooling: 'Cooling', drying: 'Drying', fan: 'Fan', idle: 'Idle', off: 'Off',
  preheating: 'Preheating', defrosting: 'Defrosting',
};
export function hvacLabel(hvacAction, mode) {
  if (typeof hvacAction === 'string' && Object.hasOwn(HVAC_LABELS, hvacAction)) return HVAC_LABELS[hvacAction];
  if (typeof mode !== 'string' || mode.trim() === '') return null;
  const text = mode.replaceAll('_', ' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/** A recipe value as text, as `CardBindingRecipe.text` writes it. */
function recipeText(value) {
  return typeof value === 'number' ? formatRangeNumber(value) : String(value);
}

/** `CardBindingRecipe.FUNCTIONS`. */
const RECIPE_FUNCTIONS = {
  range_text: ([min, max, unit]) =>
    typeof min === 'number' && typeof max === 'number' && typeof unit === 'string'
      ? rangeText(min, max, unit)
      : null,
  with_unit: ([value, unit]) =>
    typeof value === 'number' && typeof unit === 'string' ? formatRangeNumber(value) + unit : null,
  concat: (args) => (args.some((a) => a === null || a === undefined) ? null : args.map(recipeText).join('')),
  hvac_label: ([action, mode]) =>
    hvacLabel(typeof action === 'string' ? action : null, typeof mode === 'string' ? mode : null),
  index_of: ([value, ...options]) => {
    if (value === null || value === undefined) return null;
    const index = options.indexOf(value);
    return index < 0 ? null : index;
  },
};

/** `CardBindingRecipe.HOST_TEMPERATURE_UNIT`: what a `host` expression may name. */
export const HOST_TEMPERATURE_UNIT = 'temperature_unit';

/**
 * The host values a recipe's `host` expression reads, from Home Assistant's `config`
 * (`hass.config`, or `get_config`): its unit system's temperature unit.
 */
export function hostValuesFromConfig(config) {
  const unit = content(config?.unit_system?.temperature);
  return unit !== null && unit.trim() !== '' ? { [HOST_TEMPERATURE_UNIT]: unit } : {};
}

/** `CardBindingRecipe.parse`: the recipe in [json] (text or object), or null. */
export function parseRecipe(json) {
  let recipe = json;
  if (typeof json === 'string') {
    try {
      recipe = JSON.parse(json);
    } catch {
      return null;
    }
  }
  if (!isObject(recipe) || recipe.v !== RECIPE_VERSION || typeof recipe.prototype !== 'string') return null;
  return {
    prototype: recipe.prototype,
    floats: isObject(recipe.floats) ? recipe.floats : {},
    strings: isObject(recipe.strings) ? recipe.strings : {},
  };
}

/**
 * `CardBindingRecipe.evaluate`: the bindings [recipe] gives for [card] and [states]. [host] holds
 * the values a `host` expression reads (`hostValuesFromConfig`; `HaSnapshot.temperatureUnit`).
 */
export function recipeBindings(recipe, card, states, host = {}) {
  const slots = (slotEntries(card) ?? []).map((e) => e.entityId);
  const values = new Map();
  const floats = {};
  const strings = {};
  const number = (v) => (typeof v === 'number' ? v : typeof v === 'string' ? toDoubleOrNull(v) : null);
  // kotlinx `intOrNull`: the primitive's text as an Int.
  const slotIndex = (slot) => {
    const text = content(slot);
    return text !== null && /^[+-]?\d{1,9}$/.test(text) ? Number(text) : null;
  };
  const entity = (slot) => {
    const index = slotIndex(slot);
    return index !== null && index >= 0 && index < slots.length ? states[slots[index]] ?? null : null;
  };
  const bindingName = (name) => {
    if (!name.startsWith('$')) return name;
    const dot = name.indexOf('.');
    const index = name.substring(1, dot < 0 ? name.length : dot);
    if (!/^[+-]?\d+$/.test(index)) return null;
    const entityId = slots[Number(index)];
    if (entityId === undefined) return null;
    const slot = slotId(domainOf(entityId), Number(index));
    return dot < 0 ? slot : slot + name.substring(dot);
  };
  const evaluate = (expr) => {
    if (expr === null || expr === undefined || Array.isArray(expr)) return null;
    if (typeof expr === 'string') return expr;
    if (typeof expr === 'number') return expr;
    if (typeof expr === 'boolean') return null;
    if ('config' in expr) {
      const path = typeof expr.config === 'string' || typeof expr.config === 'number' ? String(expr.config) : null;
      if (path === null) return null;
      let node = card;
      for (const part of path.split('.')) {
        if (!isObject(node) || !(part in node)) return null;
        node = node[part];
      }
      return content(node);
    }
    if ('state' in expr) {
      const state = entity(expr.state);
      return state ? state.state : null;
    }
    if ('attr' in expr) {
      const name = content(expr.attr);
      const state = entity('slot' in expr ? expr.slot : 0);
      if (name === null || !state || !isObject(state.attributes)) return null;
      return content(state.attributes[name]);
    }
    if ('number' in expr) return number(evaluate(expr.number));
    if ('first' in expr) {
      if (!Array.isArray(expr.first)) return null;
      for (const e of expr.first) {
        const v = evaluate(e);
        if (v !== null) return v;
      }
      return null;
    }
    if ('ref' in expr) return values.get(content(expr.ref)) ?? null;
    if ('host' in expr) {
      if (content(expr.host) !== HOST_TEMPERATURE_UNIT) return null;
      const unit = content(host?.[HOST_TEMPERATURE_UNIT]);
      return unit !== null && unit.trim() !== '' ? unit : '°C';
    }
    if ('fn' in expr) {
      const fn = Object.hasOwn(RECIPE_FUNCTIONS, content(expr.fn) ?? '') ? RECIPE_FUNCTIONS[content(expr.fn)] : null;
      const args = Array.isArray(expr.args) ? expr.args.map(evaluate) : [];
      return fn ? fn(args) : null;
    }
    return null;
  };
  for (const [name, expr] of Object.entries(recipe.floats)) {
    const value = number(evaluate(expr));
    const key = bindingName(name);
    if (value === null || key === null) continue;
    values.set(name, value);
    floats[key] = Math.fround(value);
  }
  for (const [name, expr] of Object.entries(recipe.strings)) {
    const v = evaluate(expr);
    const value = v === null ? null : typeof v === 'number' ? formatRangeNumber(v) : String(v);
    const key = bindingName(name);
    if (value === null || key === null) continue;
    values.set(name, value);
    strings[key] = value;
  }
  return { strings, floats };
}

// ---------------------------------------------------------------------------------------------
// Multi-entity semantic device bindings (`bindings:` + HA Device Registry auto-discovery).
// ---------------------------------------------------------------------------------------------

// Longest-first so multi-word domains (`binary_sensor`, `input_boolean`, `alarm_control_panel`)
// match before shorter prefixes (`sensor`, `input`).
const HA_DOMAINS = [
  'alarm_control_panel', 'image_processing', 'binary_sensor', 'device_tracker',
  'input_boolean', 'input_datetime', 'input_button', 'input_number', 'input_select',
  'media_player', 'water_heater', 'air_quality', 'input_text', 'lawn_mower',
  'humidifier', 'datetime', 'calendar', 'climate', 'weather', 'button', 'camera',
  'number', 'notify', 'person', 'remote', 'script', 'select', 'sensor', 'switch',
  'update', 'vacuum', 'cover', 'event', 'image', 'light', 'scene', 'siren', 'valve',
  'lock', 'text', 'time', 'todo', 'fan',
];

const ACTIONABLE_DOMAINS = new Set([
  'button', 'input_button', 'switch', 'input_boolean', 'light', 'fan', 'cover', 'lock',
  'select', 'input_select', 'number', 'input_number', 'climate', 'media_player',
  'vacuum', 'valve', 'script', 'scene', 'humidifier', 'water_heater', 'remote', 'siren',
]);

const SLOT_BINDING_KEY = /^[a-z0-9_]+\.s\d+\./;

/** The HA `device_id` for [card]: explicit `deviceId`, or the primary/first bound entity's device. */
export function resolveDeviceId(card, { deviceId = null, bindings = null, entities = null } = {}) {
  const explicit = content(deviceId) ?? content(card?.device_id);
  if (explicit !== null) return explicit;
  if (!isObject(entities)) return null;
  for (const id of cardEntityIds(card, bindings)) {
    const found = content(entities[id]?.device_id);
    if (found !== null) return found;
  }
  return null;
}

/**
 * Auto-discover a sibling entity on [deviceId] via HA's entity registry (`hass.entities`) matching
 * a semantic variable or action name (`<domain>_<suffix>` or `translation_key`).
 */
export function discoverDeviceEntity(
  varName,
  deviceId,
  entityRegistry,
  { preferActionable = false, onlyActionable = false } = {},
) {
  if (!varName || !deviceId || !isObject(entityRegistry)) return null;
  const key = String(varName).replace(/^USER:/, '').trim().toLowerCase();
  if (!key) return null;
  const siblings = [];
  for (const [id, entry] of Object.entries(entityRegistry)) {
    if (!isObject(entry) || entry.device_id !== deviceId) continue;
    const entityId = content(entry.entity_id) ?? id;
    const dot = entityId.indexOf('.');
    if (dot < 0) continue;
    siblings.push({
      entityId,
      domain: entityId.substring(0, dot).toLowerCase(),
      objectId: entityId.substring(dot + 1).toLowerCase(),
      translationKey: typeof entry.translation_key === 'string' ? entry.translation_key.toLowerCase() : null,
    });
  }
  if (siblings.length === 0) return null;

  const pick = (candidates, suffix) => {
    const filtered = onlyActionable ? candidates.filter((c) => ACTIONABLE_DOMAINS.has(c.domain)) : candidates;
    const ordered = preferActionable
      ? [
          ...filtered.filter((c) => ACTIONABLE_DOMAINS.has(c.domain)),
          ...filtered.filter((c) => !ACTIONABLE_DOMAINS.has(c.domain)),
        ]
      : filtered;
    const tail = `_${suffix}`;
    return (
      ordered.find((c) => c.translationKey === suffix)?.entityId ??
      ordered.find((c) => c.objectId === suffix)?.entityId ??
      ordered.find((c) => c.objectId.endsWith(tail))?.entityId ??
      ordered.find((c) => c.translationKey !== null && c.translationKey.endsWith(tail))?.entityId ??
      null
    );
  };

  for (const domain of HA_DOMAINS) {
    const prefix = `${domain}_`;
    if (key.startsWith(prefix) && key.length > prefix.length) {
      const suffix = key.substring(prefix.length);
      const matched = pick(siblings.filter((c) => c.domain === domain), suffix);
      if (matched) return matched;
    }
  }
  return pick(siblings, key);
}

function matchesDefaultIf(raw, defaultIf) {
  if (defaultIf === undefined || defaultIf === null) return false;
  const list = Array.isArray(defaultIf) ? defaultIf : [defaultIf];
  const rawLower = typeof raw === 'string' ? raw.toLowerCase() : null;
  return list.some((item) => {
    if (item === raw) return true;
    if (rawLower !== null && typeof item === 'string') return rawLower === item.toLowerCase();
    if (rawLower !== null && (typeof item === 'number' || typeof item === 'boolean')) {
      return rawLower === String(item).toLowerCase();
    }
    return false;
  });
}

function formatDurationValue(raw, unit, mode) {
  if (typeof raw === 'string' && /^\d+:\d{2}(?::\d{2})?$/.test(raw.trim())) {
    const parts = raw.trim().split(':').map(Number);
    if (mode === 'hhmm' && parts.length === 3) return `${parts[0]}:${String(parts[1]).padStart(2, '0')}`;
    return raw.trim();
  }
  let seconds = null;
  if (typeof raw === 'string' && raw.includes('T')) {
    const ts = Date.parse(raw);
    if (Number.isFinite(ts)) seconds = Math.max(0, Math.round((ts - Date.now()) / 1000));
  }
  if (seconds === null) {
    const num = typeof raw === 'number' ? raw : toDoubleOrNull(String(raw));
    if (num === null || !Number.isFinite(num)) return String(raw);
    const u = typeof unit === 'string' ? unit.trim().toLowerCase() : '';
    const mult = ['h', 'hr', 'hrs', 'hour', 'hours'].includes(u)
      ? 3600
      : ['m', 'min', 'mins', 'minute', 'minutes'].includes(u)
        ? 60
        : 1;
    seconds = Math.max(0, Math.round(num * mult));
  }
  const h = Math.floor(seconds / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  const s = seconds % 60;
  if (mode === 'hhmm') return `${h}:${String(m).padStart(2, '0')}`;
  if (mode === 'mmss') return `${Math.floor(seconds / 60)}:${String(s).padStart(2, '0')}`;
  if (h > 0) return `${h}h ${String(m).padStart(2, '0')}m`;
  if (m > 0) return `${m}m`;
  return `${s}s`;
}

function truthyValue(entityId, raw, hasAttribute) {
  if (!hasAttribute && entityId) return isOn(entityId, String(raw));
  if (typeof raw === 'boolean') return raw;
  if (typeof raw === 'number') return raw !== 0 && !Number.isNaN(raw);
  const text = String(raw).trim().toLowerCase();
  return text !== '' && !['0', 'false', 'off', 'closed', 'unavailable', 'unknown', 'none'].includes(text);
}

/**
 * Evaluate one semantic binding ([spec]: entity id string or `{ entity, attribute, format, prefix,
 * suffix, scale, on_text, off_text, uppercase, default_if, fallback }`) for a RemoteCompose
 * variable of [variableType] (0 = string, 1 = float, 4 = int/bool).
 */
export function formatSemanticBinding(spec, states, variableType = 0) {
  const cfg = typeof spec === 'string' ? { entity: spec } : isObject(spec) ? spec : {};
  const entityId = content(cfg.entity);
  const stateObj = entityId ? states?.[entityId] ?? null : null;
  const hasAttr = cfg.attribute !== undefined && cfg.attribute !== null && cfg.attribute !== '';
  const raw = hasAttr ? stateObj?.attributes?.[cfg.attribute] : stateObj?.state;
  const unavailable =
    raw === null ||
    raw === undefined ||
    raw === '' ||
    (!hasAttr && (raw === 'unavailable' || raw === 'unknown'));
  const hitDefault = matchesDefaultIf(raw, cfg.default_if);

  if (unavailable || hitDefault) {
    if (variableType === 1) {
      if (typeof cfg.fallback === 'number' && Number.isFinite(cfg.fallback)) return Math.fround(cfg.fallback);
      if (typeof cfg.fallback === 'string') {
        const parsed = toDoubleOrNull(cfg.fallback);
        if (parsed !== null && Number.isFinite(parsed)) return Math.fround(parsed);
      }
      return 0;
    }
    if (variableType === 4) {
      if (typeof cfg.fallback === 'boolean') return cfg.fallback ? 1 : 0;
      if (typeof cfg.fallback === 'number' && Number.isFinite(cfg.fallback)) return Math.round(cfg.fallback);
      return 0;
    }
    let text;
    if (cfg.fallback !== undefined && cfg.fallback !== null) text = String(cfg.fallback);
    else if (hitDefault || hasAttr) text = '';
    else text = entityId ? formatState(stateObj, entityId) : '';
    return cfg.uppercase === true ? text.toUpperCase() : text;
  }

  const rawNum = typeof raw === 'number' ? raw : toDoubleOrNull(String(raw));
  const scale = typeof cfg.scale === 'number' && Number.isFinite(cfg.scale) ? cfg.scale : null;
  const num = rawNum !== null && Number.isFinite(rawNum) ? (scale !== null ? rawNum * scale : rawNum) : null;
  const active = truthyValue(entityId, raw, hasAttr);

  if (variableType === 1) {
    return num !== null ? Math.fround(num) : active ? 1 : 0;
  }
  if (variableType === 4) {
    if (!hasAttr && entityId && isActive(domainOf(entityId), String(raw)) !== null) return active ? 1 : 0;
    if (typeof raw === 'boolean' || (typeof raw === 'string' && ['on', 'off', 'true', 'false'].includes(raw.toLowerCase()))) {
      return active ? 1 : 0;
    }
    if (num !== null) return Math.round(num);
    return active ? 1 : 0;
  }

  let text;
  if (active && cfg.on_text !== undefined && cfg.on_text !== null) {
    text = String(cfg.on_text);
  } else if (!active && cfg.off_text !== undefined && cfg.off_text !== null) {
    text = String(cfg.off_text);
  } else {
    const fmt = typeof cfg.format === 'string' ? cfg.format.trim().toLowerCase() : '';
    const printfMatch = /^%\.(\d+)f$/.exec(fmt) ?? /^(\d+)dp$/.exec(fmt);
    if (fmt === 'raw') {
      text = num !== null && scale !== null ? formatRangeNumber(num) : String(raw);
    } else if (fmt === 'int' || fmt === 'integer' || fmt === 'round') {
      text = num !== null ? String(Math.round(num)) : String(raw);
    } else if (printfMatch) {
      const decimals = Math.min(Number(printfMatch[1]), 6);
      text = num !== null ? num.toFixed(decimals) : String(raw);
    } else if (fmt === 'float' || fmt === 'number') {
      text = num !== null ? formatRangeNumber(num) : String(raw);
    } else if (fmt === 'percent' || fmt === 'pct') {
      text = num !== null ? `${Math.round(num)}${cfg.suffix != null ? '' : '%'}` : String(raw);
    } else if (fmt === 'duration' || fmt === 'hhmm' || fmt === 'mmss' || fmt === 'timer') {
      text = formatDurationValue(raw, stateObj?.attributes?.unit_of_measurement, fmt === 'timer' ? 'hhmm' : fmt);
    } else if (fmt === 'title' || fmt === 'capitalize') {
      const cleaned = String(raw).replaceAll('_', ' ');
      text = cleaned.charAt(0).toUpperCase() + cleaned.slice(1);
    } else if (fmt === 'lower' || fmt === 'lowercase') {
      text = String(raw).toLowerCase();
    } else if (fmt === 'upper' || fmt === 'uppercase') {
      text = String(raw).toUpperCase();
    } else if (scale !== null && num !== null) {
      const unit = !hasAttr && cfg.suffix == null ? content(stateObj?.attributes?.unit_of_measurement) : null;
      text = unit ? `${formatRangeNumber(num)} ${unit}` : formatRangeNumber(num);
    } else if (hasAttr) {
      text = typeof raw === 'number' ? formatRangeNumber(raw) : String(raw);
    } else if (cfg.suffix != null) {
      text = num !== null ? formatRangeNumber(num) : String(raw);
    } else {
      text = entityId ? formatState(stateObj, entityId) : String(raw);
    }
  }
  if (typeof cfg.prefix === 'string') text = cfg.prefix + text;
  if (typeof cfg.suffix === 'string') text = text + cfg.suffix;
  if (cfg.uppercase === true) text = text.toUpperCase();
  return text;
}

const ACTION_VISIBLE_UNDERSCORE = /^action_(.+)_visible$/;
const ACTION_VISIBLE_DOTTED = /^action\.(.+)\.visible$/;
const ACTION_UNDERSCORE = /^action_(.+)$/;
const ACTION_DOTTED = /^action\.(.+)$/;

/** Parse an action visibility/presence variable key into `{ action, kind }`, or null. */
export function semanticActionVariable(key) {
  if (typeof key !== 'string' || !key) return null;
  let m = ACTION_VISIBLE_UNDERSCORE.exec(key) || ACTION_VISIBLE_DOTTED.exec(key);
  if (m && m[1]) return { action: m[1], kind: 'visibility' };
  m = ACTION_UNDERSCORE.exec(key) || ACTION_DOTTED.exec(key);
  if (m && m[1]) return { action: m[1], kind: 'action' };
  return null;
}

/** Whether semantic action [name] resolves to a real action (not `None`), including compound keys. */
export function isNamedActionMapped(card, name, options = {}) {
  if (typeof name !== 'string' || !name.trim()) return false;
  const resolved = resolveNamedAction(card, name, '', options);
  if (resolved && resolved.kind !== 'None') return true;
  const actionKey = name.trim();
  const actionsMap = isObject(options?.actions) ? options.actions : isObject(card?.actions) ? card.actions : null;
  if (actionsMap) {
    const entries = slotEntries(card) ?? [];
    const primary = entries.length > 0 ? entries[0].entityId : null;
    const prefix = `${actionKey}:`;
    for (const [key, cfg] of Object.entries(actionsMap)) {
      if (!key.startsWith(prefix)) continue;
      const parsed = parseConfiguredAction(cfg, primary, key.slice(prefix.length));
      if (parsed && parsed.kind !== 'None') return true;
    }
  }
  return false;
}

/**
 * Multi-entity semantic bindings for [card] and [states]: explicit `bindings:` entries, automatic
 * semantic action visibility (`action_<name>_visible` / `action_<name>`), and HA Device Registry
 * auto-discovery for any remaining unbound `namedVariables` on the same `device_id`.
 */
export function semanticBindings(card, states, options = {}) {
  const strings = {};
  const booleans = {};
  const ints = {};
  const floats = {};
  const explicit = isObject(options?.bindings) ? options.bindings : isObject(card?.bindings) ? card.bindings : null;
  const namedVariables = options?.namedVariables ?? null;
  const existing = options?.existing ?? null;
  const hasExisting = (key) =>
    Boolean(
      existing &&
      (Object.hasOwn(existing.strings, key) ||
        Object.hasOwn(existing.floats, key) ||
        Object.hasOwn(existing.ints, key) ||
        Object.hasOwn(existing.booleans, key)),
    );
  const varTypeOf = (key) => {
    const v = namedVariables?.get?.(`USER:${key}`);
    return v && typeof v.type === 'number' ? v.type : 0;
  };
  const assign = (key, spec, type) => {
    const value = formatSemanticBinding(spec, states, type);
    if (type === 1) floats[key] = value;
    else if (type === 4) ints[key] = value;
    else strings[key] = value;
  };
  const boundKeys = new Set();
  if (explicit) {
    for (const [rawKey, spec] of Object.entries(explicit)) {
      const key = rawKey.replace(/^USER:/, '');
      if (!key) continue;
      const type = varTypeOf(key);
      if (type === 2) continue;
      boundKeys.add(key);
      assign(key, spec, type);
    }
  }
  const entities = options?.entities ?? null;
  const deviceId = resolveDeviceId(card, { deviceId: options?.deviceId, bindings: explicit, entities });
  if (namedVariables) {
    const actionOptions = {
      actions: options?.actions,
      bindings: explicit,
      deviceId,
      entities,
      states,
      host: options?.host,
    };
    for (const [name, variable] of namedVariables) {
      if (!variable || variable.type === 2) continue;
      const key = name.replace(/^USER:/, '');
      if (!key || boundKeys.has(key) || hasExisting(key)) continue;
      const actionVar = semanticActionVariable(key);
      if (!actionVar) continue;
      boundKeys.add(key);
      const mapped = isNamedActionMapped(card, actionVar.action, actionOptions);
      if (variable.type === 4) ints[key] = mapped ? 1 : 0;
      else if (variable.type === 1) floats[key] = mapped ? 1 : 0;
      else if (actionVar.kind === 'action') strings[key] = mapped ? actionVar.action : '';
      else strings[key] = mapped ? '1' : '0';
    }
  }
  if (deviceId && namedVariables && entities) {
    for (const [name, variable] of namedVariables) {
      if (!variable || variable.type === 2) continue;
      const key = name.replace(/^USER:/, '');
      if (
        !key ||
        boundKeys.has(key) ||
        key === AMBIENT_BINDING ||
        key === RECIPE_BINDING ||
        key === CARD_TITLE ||
        key.startsWith('meta.') ||
        key.startsWith('host.') ||
        key.startsWith('__cell.') ||
        key.startsWith('HA:') ||
        SLOT_BINDING_KEY.test(key)
      ) {
        continue;
      }
      if (hasExisting(key)) {
        continue;
      }
      const discovered = discoverDeviceEntity(key, deviceId, entities);
      if (discovered) assign(key, discovered, variable.type);
    }
  }
  return { strings, booleans, ints, floats };
}

/** Slot bindings with [recipe]'s card-level ones and optional semantic device bindings on top. */
export function cardBindings(card, states, recipe, host = {}, options = null) {
  let bindings = slotBindings(card, states);
  if (recipe) {
    const extra = recipeBindings(recipe, card, states, host);
    bindings = {
      ...bindings,
      strings: { ...bindings.strings, ...extra.strings },
      floats: { ...bindings.floats, ...extra.floats },
    };
  }
  const hasSemantic =
    isObject(options?.bindings) ||
    isObject(card?.bindings) ||
    isObject(options?.actions) ||
    isObject(card?.actions) ||
    Boolean(options?.namedVariables);
  if (!hasSemantic) return bindings;
  const semantic = semanticBindings(card, states, { ...options, host, existing: bindings });
  return {
    strings: { ...bindings.strings, ...semantic.strings },
    booleans: { ...bindings.booleans, ...semantic.booleans },
    ints: { ...bindings.ints, ...semantic.ints },
    floats: { ...bindings.floats, ...semantic.floats },
  };
}

// ---------------------------------------------------------------------------------------------
// Theme colours: the named colours a Home Assistant style design leaves for the active theme.
// ---------------------------------------------------------------------------------------------

/** What precedes a theme variable's name in a design (`HaHostColors.VARIABLE_PREFIX`). */
const THEME_VARIABLE_PREFIX = 'HaTheme.';

/**
 * The theme variables each card role (`HaTheme.namedRoleColors`) is worth, first one set wins. The
 * placeholder background has none: Home Assistant names no colour like it.
 */
const ROLE_VARIABLES = {
  'WearM3.surfaceContainerHigh': ['--ha-card-background', '--card-background-color'],
  'WearM3.background': ['--primary-background-color'],
  'WearM3.surfaceContainer': ['--primary-background-color'],
  'WearM3.onSurface': ['--primary-text-color'],
  'WearM3.onSurfaceVariant': ['--secondary-text-color'],
  'WearM3.tertiary': ['--primary-color'],
  'WearM3.outlineVariant': ['--divider-color'],
  'WearM3.primary': ['--primary-color'],
  'WearM3.secondary': ['--secondary-text-color'],
};

/** Variables that stand in for another the theme leaves unset, as `<ha-card>` reads them. */
const VARIABLE_FALLBACKS = { '--ha-card-border-color': ['--divider-color'] };

/** `STATE_COLORED_DOMAIN` in Home Assistant's `state_color.ts`: any other has the icon colour. */
const STATE_COLORED_DOMAINS = new Set([
  'alarm_control_panel', 'alert', 'automation', 'binary_sensor', 'calendar', 'camera', 'climate',
  'cover', 'device_tracker', 'fan', 'group', 'humidifier', 'input_boolean', 'lawn_mower', 'light',
  'lock', 'media_player', 'person', 'plant', 'remote', 'schedule', 'script', 'siren', 'sun',
  'switch', 'timer', 'update', 'vacuum', 'valve', 'water_heater', 'weather',
]);

/** The state a colour is asked for while the entity is in the other one. */
const OTHER_STATE = {
  lock: ['locked', 'unlocked'], person: ['home', 'not_home'], device_tracker: ['home', 'not_home'],
  cover: ['open', 'closed'],
};

/**
 * The theme variables that colour [entityId] (`stateColorProperties` in Home Assistant's
 * `state_color.ts`), first one set wins: while it is on ([on]) or off. An entity in the other
 * state is asked for by the usual state of that kind, so a switch's track has both its colours.
 */
export function stateColorVariables(entityId, entity, on) {
  const domain = domainOf(entityId);
  const deviceClass = entity?.attributes?.device_class;
  if (domain === 'sensor' && deviceClass === 'battery') {
    const level = Number(entity.state);
    if (Number.isFinite(level) && String(entity.state).trim() !== '') {
      return [`--state-sensor-battery-${level >= 70 ? 'high' : level > 20 ? 'medium' : 'low'}-color`];
    }
  }
  if (!STATE_COLORED_DOMAINS.has(domain)) return [on ? '--state-icon-color' : '--state-inactive-color'];
  const current = entity != null && isOn(entityId, entity.state) === on;
  const state = current ? entity.state : (OTHER_STATE[domain] ?? ['on', 'off'])[on ? 0 : 1];
  const key = String(state).toLowerCase().replace(/[^a-z0-9]+/g, '_');
  // Home Assistant's "active" lock is the one to act on: unlocked.
  const active = (domain === 'lock' ? !on : on) ? 'active' : 'inactive';
  return [
    ...(typeof deviceClass === 'string' && deviceClass ? [`--state-${domain}-${deviceClass}-${key}-color`] : []),
    `--state-${domain}-${key}-color`,
    `--state-${domain}-${active}-color`,
    `--state-${active}-color`,
  ];
}

/** The colour names Home Assistant's `color:` option takes that are theme variables. */
const THEME_COLOR_NAMES = new Set([
  'primary', 'accent', 'disabled', 'red', 'pink', 'purple', 'deep-purple', 'indigo', 'blue',
  'light-blue', 'cyan', 'teal', 'green', 'light-green', 'lime', 'yellow', 'amber', 'orange',
  'deep-orange', 'brown', 'light-grey', 'grey', 'dark-grey', 'blue-grey', 'black', 'white',
]);

/**
 * The theme variables the design's colour [name] is worth for [card], first one set wins; none for
 * a colour that is the design's own, or that the card's config sets itself (`color: "#ff0000"`).
 */
export function themeColorVariables(name, card, states) {
  if (Object.hasOwn(ROLE_VARIABLES, name)) return ROLE_VARIABLES[name];
  if (name.startsWith(THEME_VARIABLE_PREFIX)) {
    const variable = `--${name.slice(THEME_VARIABLE_PREFIX.length)}`;
    return [variable, ...(VARIABLE_FALLBACKS[variable] ?? [])];
  }
  const match = /^([a-z_]+\.s(\d+))\.(active|inactive)_color$/.exec(name);
  if (!match) return [];
  const entry = (slotEntries(card) ?? [])[Number(match[2])];
  if (!entry || slotId(domainOf(entry.entityId), Number(match[2])) !== match[1]) return [];
  const on = match[3] === 'active';
  const configured = typeof card.color === 'string' ? card.color.trim().toLowerCase().replaceAll('_', '-') : '';
  if (configured && !['state', 'default', 'none'].includes(configured)) {
    if (!on) return ['--state-inactive-color'];
    return THEME_COLOR_NAMES.has(configured) ? [`--${configured}-color`] : [];
  }
  return stateColorVariables(entry.entityId, states[entry.entityId] ?? null, on);
}

/**
 * The host's ambient flag (`RcAmbientValue`, docs/architecture/ambient-mode.md): `1` while the
 * display is in a low-power ambient state. The display's state, not the card's data.
 */
export const AMBIENT_BINDING = 'host.ambient';

/** The flag's value for an `ambient` attribute: `true`/empty is 1, `false` is 0, absent is none. */
export function ambientValue(attribute) {
  if (attribute === null || attribute === undefined) return null;
  return attribute === 'false' ? 0 : 1;
}

/**
 * The cell a design lays itself out for (`HaCellSize`). Only a host whose cell has a fixed size (a
 * launcher widget) sets it: here the design's own defaults, the card's width and the height its
 * proportions give that, are the right size.
 */
const CELL_PREFIX = '__cell.';

/** The domain of [sharedBindings]' names, as `USER:` is the card's own (`HaSharedValues.PREFIX`). */
const SHARED_PREFIX = 'HA:';
const SUN = 'sun.sun';
/** The sun's times, and what each reads without the data: a day that never ends. */
const SUN_TIMES = {
  next_dawn: 0, next_rising: 0, next_noon: 720, next_setting: 1440, next_dusk: 1440, next_midnight: 0,
};

/** An attribute's timestamp as the minute of the viewer's local day (0–1440), else null. */
function minuteOfDay(value) {
  if (typeof value !== 'string' || !/T.*(?:Z|[+-]\d{2}:?\d{2})$/i.test(value)) return null;
  const time = new Date(value);
  if (Number.isNaN(time.getTime())) return null;
  return time.getHours() * 60 + time.getMinutes() + time.getSeconds() / 60;
}

/**
 * `HaSharedValues.bindings`: the values any design may read besides its card's own, by full name
 * (`HA:sun.sun.elevation`). Without the data each reads daytime; only `is_available` tells.
 */
export function sharedBindings(states) {
  const name = (value) => `${SHARED_PREFIX}${SUN}.${value}`;
  const sun = states[SUN] && isAvailable(states[SUN].state) ? states[SUN] : null;
  const attributes = isObject(sun?.attributes) ? sun.attributes : {};
  const number = (key) => {
    const text = content(attributes[key]);
    return text === null ? null : toDoubleOrNull(text);
  };
  const floats = {
    [name('elevation')]: number('elevation') ?? 45,
    [name('azimuth')]: number('azimuth') ?? 180,
  };
  for (const [attribute, daytime] of Object.entries(SUN_TIMES)) {
    floats[name(`${attribute}.minute_of_day`)] = minuteOfDay(attributes[attribute]) ?? daytime;
  }
  return {
    strings: { [name('state')]: sun ? sun.state : 'above_horizon' },
    booleans: {
      [name('is_available')]: sun !== null,
      [name('above_horizon')]: sun ? sun.state === 'above_horizon' : true,
      [name('rising')]: attributes.rising === true,
    },
    floats,
  };
}

/** The shared values a document declares ([namedVariables]), for [states]; none for most designs. */
function declaredSharedBindings(states, namedVariables) {
  const declared = (values) => Object.fromEntries(Object.entries(values).filter(([name]) => namedVariables.has(name)));
  if (![...(namedVariables?.keys() ?? [])].some((name) => name.startsWith(SHARED_PREFIX))) return null;
  const shared = sharedBindings(states);
  return { strings: declared(shared.strings), booleans: declared(shared.booleans), floats: declared(shared.floats) };
}

/** [bindings] with the shared values beside the card's own. */
function withShared(bindings, shared) {
  if (!shared) return bindings;
  return {
    ...bindings,
    strings: { ...bindings.strings, ...shared.strings },
    booleans: { ...bindings.booleans, ...shared.booleans },
    floats: { ...bindings.floats, ...shared.floats },
  };
}

/**
 * The player beside this script. A host that names its release in this script's address
 * (`?v=1.8.0`) gets that release's player too, never one a browser kept from an older release.
 */
function playerUrl() {
  const url = new URL('rc-player.js', import.meta.url);
  const version = new URL(import.meta.url).searchParams.get('v');
  if (version !== null) url.searchParams.set('v', version);
  return url.toString();
}

const OPPOSITE_STATES = new Map([
  ['on', 'off'], ['On', 'Off'], ['open', 'closed'], ['Open', 'Closed'],
  ['locked', 'unlocked'], ['Locked', 'Unlocked'], ['home', 'not_home'], ['Home', 'Away'],
]);
for (const [a, b] of [...OPPOSITE_STATES]) OPPOSITE_STATES.set(b, a);

/**
 * Other values for a design's [values] (`{strings, floats, ints, booleans}`): each one changed so
 * that a design bound to it moves. A fraction swings across its range and stays in it, a number
 * grows, a flag or an on/off state flips; an entity's status and other text are kept. Changing them back is the same call
 * on the result's source, so a page toggles between the two.
 */
export function changedValues(values) {
  const floats = {};
  for (const [name, x] of Object.entries(values.floats ?? {})) {
    floats[name] = x >= 0 && x <= 1 ? (x <= 0.5 ? x + 0.4 : x - 0.4) : x * 1.5;
  }
  const ints = {};
  for (const [name, x] of Object.entries(values.ints ?? {})) {
    // A status stays available ([STATUS_AVAILABLE]): changing it would show a different card, not
    // the same card moving.
    ints[name] = name.endsWith('.status') ? x : x === 0 || x === 1 ? 1 - x : x + 1;
  }
  const booleans = {};
  for (const [name, x] of Object.entries(values.booleans ?? {})) booleans[name] = !x;
  const strings = {};
  for (const [name, x] of Object.entries(values.strings ?? {})) strings[name] = OPPOSITE_STATES.get(x) ?? x;
  return { strings, floats, ints, booleans };
}

// ---------------------------------------------------------------------------------------------
// Actions: a template only picks which of the card's own actions runs.
// ---------------------------------------------------------------------------------------------

const HA_ACTION_NAME = 'ha';
const HA_ACTION_TYPE = 'ee.schimke.ha.rc.components.HaAction.';

/** Decode an `ha` host action's JSON payload (`HaAction`, kotlinx polymorphic) or null. */
export function decodeTemplateAction(value) {
  if (typeof value !== 'string') return null;
  try {
    const action = JSON.parse(value);
    if (!isObject(action) || typeof action.type !== 'string') return null;
    if (!action.type.startsWith(HA_ACTION_TYPE)) return null;
    return { ...action, kind: action.type.substring(HA_ACTION_TYPE.length) };
  } catch {
    return null;
  }
}

/**
 * `parseHaAction`: a Lovelace `tap_action` object; `{ kind: 'None' }` when it is none or broken. One
 * with a `confirmation:` carries it, `{ text?, exemptions? }`, for the host to ask.
 */
export function parseLovelaceAction(cfg, defaultEntityId) {
  if (!isObject(cfg)) return null;
  const action = parseUnconfirmedAction(cfg, defaultEntityId);
  if (action.kind === 'None' || !(cfg.confirmation === true || isObject(cfg.confirmation))) return action;
  return { ...action, confirmation: isObject(cfg.confirmation) ? cfg.confirmation : {} };
}

function parseUnconfirmedAction(cfg, defaultEntityId) {
  const none = { kind: 'None' };
  switch (content(cfg.action)) {
    case 'toggle': {
      const entityId = content(cfg.entity) ?? defaultEntityId;
      return entityId ? { kind: 'Toggle', entityId } : none;
    }
    case 'more-info': {
      const entityId = content(cfg.entity) ?? defaultEntityId;
      return entityId ? { kind: 'MoreInfo', entityId } : none;
    }
    case 'navigate': {
      const path = content(cfg.navigation_path);
      return path ? { kind: 'Navigate', path } : none;
    }
    case 'url': {
      const url = content(cfg.url_path);
      return url ? { kind: 'Url', url } : none;
    }
    case 'call-service':
    case 'perform-action': {
      const svc = content(cfg.perform_action ?? cfg.service);
      const dot = svc ? svc.indexOf('.') : -1;
      if (dot < 0) return none;
      const data = isObject(cfg.data) ? cfg.data : isObject(cfg.service_data) ? cfg.service_data : {};
      const target = isObject(cfg.target) ? cfg.target : null;
      const entityId =
        content(target ? target.entity_id : null) ??
        content(isObject(cfg.service_data) ? cfg.service_data.entity_id : null) ??
        defaultEntityId;
      return { kind: 'CallService', domain: svc.substring(0, dot), service: svc.substring(dot + 1), entityId, serviceData: data };
    }
    default:
      return none;
  }
}

const TOGGLE_DEFAULT = new Set(['light', 'switch', 'input_boolean', 'fan', 'cover', 'media_player', 'lock']);

/** `defaultTapActionFor`: HA's default tap action per domain. */
export function defaultTapActionFor(entityId) {
  if (!entityId) return { kind: 'None' };
  return TOGGLE_DEFAULT.has(domainOf(entityId)) ? { kind: 'Toggle', entityId } : { kind: 'MoreInfo', entityId };
}

const SLOT_ENTITY = /^[a-z0-9_]+\.s(\d+)$/;

/**
 * The card-local action for a tap whose template-encoded action is [value], the counterpart of
 * `CardTemplatePlayback.resolveTap`. A template is remote content, so what it encodes only picks a
 * slot: a tap on slot N runs that slot's own `tap_action`, or else its entity's domain default.
 * The template's action kind, service and service data are never run, but they do say which of the
 * card's own controls was tapped ([CONTROLS]), whose step starts from [states] in [host]'s unit.
 * Anything else runs the card's own `tap_action` or its domain default.
 */
export function resolveTap(card, value, states = {}, host = {}) {
  const entries = slotEntries(card) ?? [];
  const first = entries.length > 0 ? entries[0].entityId : null;
  const cardAction = () => parseLovelaceAction(card.tap_action, first) ?? defaultTapActionFor(first);
  const templateAction = decodeTemplateAction(value);
  const slotMatch = templateAction && typeof templateAction.entityId === 'string'
    ? SLOT_ENTITY.exec(templateAction.entityId)
    : null;
  if (!slotMatch) return cardAction();
  const index = Number(slotMatch[1]);
  const entry = entries[index];
  if (!entry || slotId(domainOf(entry.entityId), index) !== templateAction.entityId) return cardAction();
  const real = entry.entityId;
  const configured = entry.config ? parseLovelaceAction(entry.config.tap_action, real) : null;
  const control = controlAction(templateAction, entry.config, real, states, host);
  // It asks what the card's own tap asks.
  if (control) return configured?.confirmation ? { ...control, confirmation: configured.confirmation } : control;
  return configured ?? defaultTapActionFor(real);
}

/** The attribute [name] one [step] on, in [min]..[max]; null without one. */
function stepped(entity, name, step, min, max) {
  const value = attrNumber(entity, name);
  return value === null ? null : setPoint(value + step, min, max);
}

function thermostatControl({ service, data }, entity, host) {
  const direction = { 19.5: -1, 20.5: 1 }[data.temperature];
  if (service !== 'set_temperature' || !direction) return null;
  const step = attrNumber(entity, 'target_temp_step') ?? (temperatureUnitFor(entity, host) === '°F' ? 1 : 0.5);
  const temperature = stepped(entity, 'temperature', direction * step,
    attrNumber(entity, 'min_temp') ?? 7, attrNumber(entity, 'max_temp') ?? 35);
  return temperature === null ? null : [service, { temperature }];
}

function humidifierControl({ service, data }, entity) {
  const direction = { 45: -1, 55: 1 }[data.humidity];
  if (service !== 'set_humidity' || !direction) return null;
  const humidity = stepped(entity, 'humidity', direction * 5,
    attrNumber(entity, 'min_humidity') ?? 0, attrNumber(entity, 'max_humidity') ?? 100);
  return humidity === null ? null : [service, { humidity }];
}

function lightControl({ service, data }, entity) {
  if (Object.keys(data).length === 0) return ['turn_on', 'turn_off'].includes(service) ? [service, {}] : null;
  const direction = { 103: -1, 153: 1 }[data.brightness];
  if (service !== 'turn_on' || !direction || entity.state !== 'on') return null;
  const brightness = setPoint((attrNumber(entity, 'brightness') ?? 255) + direction * 25, 0, 255);
  return [service, { brightness: Math.trunc(brightness) }];
}

function mediaControl({ service, data }, entity) {
  if (Object.keys(data).length > 0) return null;
  // One button: what it does follows the player.
  if (service === 'media_play' || service === 'media_pause') {
    return [entity.state === 'playing' ? 'media_pause' : 'media_play', {}];
  }
  return ['media_previous_track', 'media_next_track'].includes(service) ? [service, {}] : null;
}

/**
 * The controls in a card's design besides its tap, by the card's type, as the app's
 * `CardConverter.designAction` and `CONTROLS` in `custom_components/terrazzo/wall_api.py`. A design
 * is made once, for a made-up entity (a thermostat set to 20, a light at 128), so its + always sends
 * 20.5: that says which control it is, and what it does is worked out from the entity's state now.
 */
const CONTROLS = {
  thermostat: ['climate', thermostatControl],
  humidifier: ['humidifier', humidifierControl],
  light: ['light', lightControl],
  'media-control': ['media_player', mediaControl],
};

function controlAction(template, config, entityId, states, host) {
  const [domain, control] = Object.hasOwn(CONTROLS, config?.type) ? CONTROLS[config.type] : [];
  const entity = states[entityId];
  if (!control || !entity || template.kind !== 'CallService') return null;
  if (domainOf(entityId) !== domain || template.domain !== domain) return null;
  const data = template.serviceData ?? {};
  if (!isObject(data) || Object.keys(data).length > 1) return null;
  const call = control({ service: template.service, data }, entity, host);
  // An entity action: it runs on this entity, whatever the card's tap targets.
  return call && { kind: 'CallService', domain, service: call[0], entityId, serviceData: call[1], entityAction: true };
}

/** The `call_service` message for [action], or null when it is not a service call. */
export function serviceCallFor(action) {
  if (action.kind === 'Toggle') {
    return { domain: 'homeassistant', service: 'toggle', service_data: {}, target: { entity_id: action.entityId } };
  }
  if (action.kind === 'CallService') {
    const message = { domain: action.domain, service: action.service, service_data: action.serviceData ?? {} };
    if (isObject(action.target)) message.target = action.target;
    else if (action.entityId) message.target = { entity_id: action.entityId };
    return message;
  }
  return null;
}

/** Each set point service, with the field it sends, which is the attribute that reports it. */
const SET_POINTS = { 'climate.set_temperature': 'temperature', 'humidifier.set_humidity': 'humidity' };
/** How long an accepted set point is shown without Home Assistant reporting it. */
const SET_POINT_UNCONFIRMED_MS = 30_000;
const SET_POINT_MAX_ROUNDING = 0.25;

/**
 * The set points the viewer has asked for and Home Assistant hasn't reported yet: a port of the
 * app's `PendingSetPoints`. A thermostat behind a cloud service reports a new target seconds after
 * it takes it; until then the card would show the old one, and a second tap would step from it
 * again. A card draws from [applyTo], so it moves on the tap and the next tap steps on from there.
 * The value goes when Home Assistant reports it ([observe]), refuses it, or says nothing for
 * [SET_POINT_UNCONFIRMED_MS].
 *
 * Calls for one set point go one at a time and only the newest waits its turn, so quick taps don't
 * flood a rate-limited service or land out of order.
 */
export class PendingSetPoints {
  /** [changed] runs when what [applyTo] shows has changed; [unconfirmed] when a value is given up. */
  constructor(changed = () => {}, unconfirmed = () => {}) {
    this.changed = changed;
    this.unconfirmed = unconfirmed;
    this.pending = new Map();
    this.waiting = new Map();
    this.sending = new Set();
    this.reported = {};
  }

  /** [states] with every asked-for set point in place of the one reported. */
  applyTo(states) {
    if (this.pending.size === 0) return states;
    const shown = { ...states };
    for (const { entityId, attribute, value } of this.pending.values()) {
      const entity = shown[entityId];
      if (entity) shown[entityId] = { ...entity, attributes: { ...entity.attributes, [attribute]: value } };
    }
    return shown;
  }

  /** Home Assistant's own [states], before [applyTo]: drops each set point they now report. */
  observe(states) {
    this.reported = states;
    for (const key of [...this.pending.keys()]) this.settle(key);
  }

  settle(key) {
    const asked = this.pending.get(key);
    if (!asked) return;
    const now = attrNumber(this.reported[asked.entityId], asked.attribute);
    if (now !== asked.from) asked.moved = true;
    // While a call is on its way, a matching report may be from before it.
    if (this.sending.has(key) || !this.isReported(asked, now)) return;
    // Back where it started (+ then −): the value between may still be on its way.
    if (asked.value === asked.from && !asked.moved) return;
    this.pending.delete(key);
  }

  isReported(asked, now) {
    // A device may round what it was asked for, but one step short of it is not there yet.
    return now !== null && Math.abs(now - asked.value) <= Math.min(SET_POINT_MAX_ROUNDING, asked.step / 4) + 1e-6;
  }

  /**
   * Shows the set point [call] moves at once, and sends it with [send]. Null, having done nothing,
   * for any other call; else a promise that rejects when the call fails.
   */
  submit(call, send) {
    const entityId = call.target?.entity_id;
    const attribute = SET_POINTS[`${call.domain}.${call.service}`];
    const fields = Object.entries(call.service_data ?? {});
    // With anything else in the call (a mode, a range, an area) more than the set point changes.
    if (!attribute || typeof entityId !== 'string' || Object.keys(call.target).length !== 1) return null;
    if (fields.length !== 1 || fields[0][0] !== attribute || typeof fields[0][1] !== 'number') return null;
    const key = `${entityId} ${attribute}`;
    const value = fields[0][1];
    const earlier = this.pending.get(key);
    // + at the highest it goes: nothing to hold, and holding it would hide a change made elsewhere.
    if (!earlier && value === attrNumber(this.reported[entityId], attribute)) return null;
    const from = earlier ? earlier.from : attrNumber(this.reported[entityId], attribute);
    const previous = earlier ? earlier.value : from;
    const change = previous === null ? 0 : Math.abs(value - previous);
    const steps = [earlier?.step, change].filter((step) => step > 1e-6);
    this.pending.set(key, {
      entityId, attribute, value, from, step: steps.length ? Math.min(...steps) : 0, moved: earlier?.moved ?? false,
    });
    this.waiting.set(key, send);
    this.changed();
    return this.sending.has(key) ? Promise.resolve() : this.drain(key);
  }

  /** Sends nothing more: what still waits was asked for by someone who has left. */
  cancel() {
    this.waiting.clear();
    this.pending.clear();
  }

  async drain(key) {
    this.sending.add(key);
    try {
      while (this.waiting.has(key)) {
        const send = this.waiting.get(key);
        this.waiting.delete(key);
        await send();
      }
    } catch (error) {
      this.waiting.delete(key);
      this.pending.delete(key);
      this.changed();
      throw error;
    } finally {
      this.sending.delete(key);
    }
    this.settle(key);
    this.changed();
    const sent = this.pending.get(key);
    if (!sent) return;
    const timer = setTimeout(() => {
      if (this.pending.get(key) !== sent) return;
      this.pending.delete(key);
      this.changed();
      // Held though it matches: + and − that left the device where it was has nothing to report.
      if (!this.isReported(sent, attrNumber(this.reported[sent.entityId], sent.attribute))) this.unconfirmed(sent.entityId);
    }, SET_POINT_UNCONFIRMED_MS);
    timer.unref?.();
  }
}

// ---------------------------------------------------------------------------------------------
// Entity actions: a port of ha-model's `CardEntityActions`, the named actions a design's control
// sends on the card's own entity (a garage door's Close), resolved here against the real entity.
// ---------------------------------------------------------------------------------------------

/** `CardEntityActions.NAME`: the host action an entity action travels under (not `ha`). */
export const ENTITY_ACTION_NAME = 'ha.entity_action';

function attrNumber(entity, name) {
  const text = content(entity && isObject(entity.attributes) ? entity.attributes[name] : null);
  if (text === null) return null;
  const value = toDoubleOrNull(text);
  return value !== null && Number.isFinite(value) ? value : null;
}

/** The entity reports [feature] in `supported_features`, or reports none. */
function supports(entity, feature) {
  const features = attrNumber(entity, 'supported_features');
  return features === null || (Math.trunc(features) & feature) !== 0;
}

/** `temperatureUnitFor`: the entity's own unit, else Home Assistant's, else °C. */
function temperatureUnitFor(entity, host) {
  const attributes = entity && isObject(entity.attributes) ? entity.attributes : {};
  for (const key of ['temperature_unit', 'unit_of_measurement']) {
    const value = attributes[key];
    if (typeof value === 'string' && value.trim() !== '') return value;
  }
  const unit = content(host?.[HOST_TEMPERATURE_UNIT]);
  return unit !== null && unit.trim() !== '' ? unit : '°C';
}

/** `CardEntityActions.setPoint`: in range, to hundredths. */
function setPoint(value, min, max) {
  const clamped = Math.min(Math.max(value, min), Math.max(min, max));
  return Math.round(clamped * 100) / 100;
}

const entityService = (service, feature = 0) => (entityId, entity) =>
  feature !== 0 && !supports(entity, feature) ? null : { domain: domainOf(entityId), service, entityId, data: {} };

const stepTemperature = (direction) => (entityId, entity, host) => {
  const target = attrNumber(entity, 'temperature');
  if (target === null) return null;
  const step = attrNumber(entity, 'target_temp_step') ?? (temperatureUnitFor(entity, host) === '°F' ? 1 : 0.5);
  const min = attrNumber(entity, 'min_temp') ?? 7;
  const max = attrNumber(entity, 'max_temp') ?? 35;
  return {
    domain: 'climate', service: 'set_temperature', entityId,
    data: { temperature: setPoint(target + direction * step, min, max) },
  };
};

const ENTITY_ON_OFF = { turn_on: entityService('turn_on'), turn_off: entityService('turn_off'), toggle: entityService('toggle') };

/** `CardEntityActions.RULES`: the actions a design may name, by the slot entity's domain. */
const ENTITY_ACTIONS = {
  cover: {
    open_cover: entityService('open_cover', 1),
    close_cover: entityService('close_cover', 2),
    stop_cover: entityService('stop_cover', 8),
    toggle: entityService('toggle'),
  },
  climate: {
    turn_on: entityService('turn_on'),
    turn_off: entityService('turn_off'),
    temperature_up: stepTemperature(1),
    temperature_down: stepTemperature(-1),
  },
  light: ENTITY_ON_OFF,
  switch: ENTITY_ON_OFF,
  fan: ENTITY_ON_OFF,
  input_boolean: ENTITY_ON_OFF,
};

/** `CardEntityActions.ACTIONS`: each domain's action names. */
export function entityActionNames() {
  return Object.fromEntries(Object.entries(ENTITY_ACTIONS).map(([domain, rules]) => [domain, Object.keys(rules)]));
}

/** `CardEntityActions.resolve`: the call [action] makes on the real [entityId], or null. */
export function entityActionCall(entityId, action, states, host = {}) {
  const rules = ENTITY_ACTIONS[domainOf(entityId)];
  const rule = rules && Object.hasOwn(rules, action) ? rules[action] : null;
  if (!rule) return null;
  return rule(entityId, states[entityId] ?? null, host);
}

/**
 * `CardTemplatePlayback.resolveEntityAction`: the action an entity action ([value], its
 * `{entityId, action}` payload) runs on [card]: the named action on the real entity of the slot it
 * names, or `{ kind: 'None' }`. The template picks only the name and the slot.
 */
export function resolveEntityAction(card, value, states = {}, host = {}) {
  const none = { kind: 'None' };
  let payload;
  try {
    payload = typeof value === 'string' ? JSON.parse(value) : null;
  } catch {
    return none;
  }
  if (!isObject(payload) || typeof payload.entityId !== 'string' || typeof payload.action !== 'string') return none;
  const slotMatch = SLOT_ENTITY.exec(payload.entityId);
  if (!slotMatch) return none;
  const index = Number(slotMatch[1]);
  const entry = (slotEntries(card) ?? [])[index];
  if (!entry || slotId(domainOf(entry.entityId), index) !== payload.entityId) return none;
  const call = entityActionCall(entry.entityId, payload.action, states, host);
  if (!call) return none;
  return {
    kind: 'CallService', domain: call.domain, service: call.service, entityId: call.entityId,
    serviceData: call.data, entityAction: true,
  };
}

// ---------------------------------------------------------------------------------------------
// Semantic named actions (`actions:` map + HA Device Registry auto-resolution for HostNamedAction).
// ---------------------------------------------------------------------------------------------

function actionForEntity(entityId, value = '') {
  const domain = domainOf(entityId);
  if (domain === 'button' || domain === 'input_button') {
    return { kind: 'CallService', domain, service: 'press', entityId, serviceData: {}, entityAction: true };
  }
  if (domain === 'script' || domain === 'scene') {
    return { kind: 'CallService', domain, service: 'turn_on', entityId, serviceData: {}, entityAction: true };
  }
  if (domain === 'select' || domain === 'input_select') {
    const option = typeof value === 'string' ? value.trim() : '';
    if (option) {
      return { kind: 'CallService', domain, service: 'select_option', entityId, serviceData: { option }, entityAction: true };
    }
    return { kind: 'MoreInfo', entityId };
  }
  if (domain === 'number' || domain === 'input_number') {
    const num = typeof value === 'number' ? value : typeof value === 'string' ? toDoubleOrNull(value) : null;
    if (num !== null && Number.isFinite(num)) {
      return { kind: 'CallService', domain, service: 'set_value', entityId, serviceData: { value: num }, entityAction: true };
    }
    return { kind: 'MoreInfo', entityId };
  }
  if (TOGGLE_DEFAULT.has(domain)) return { kind: 'Toggle', entityId, entityAction: true };
  return { kind: 'MoreInfo', entityId };
}

function parseConfiguredAction(cfg, defaultEntityId, value = '') {
  if (typeof cfg === 'string') {
    const id = cfg.trim();
    return id.includes('.') ? actionForEntity(id, value) : { kind: 'None' };
  }
  if (!isObject(cfg)) return { kind: 'None' };
  const entityId = content(cfg.entity) ?? content(cfg.entity_id) ?? defaultEntityId;
  const hasService = content(cfg.perform_action ?? cfg.service) !== null;
  if (content(cfg.action) !== null || hasService) {
    const normalized = content(cfg.action) !== null ? cfg : { ...cfg, action: 'perform-action' };
    const parsed = parseLovelaceAction(normalized, entityId);
    if (!parsed || parsed.kind === 'None') return { kind: 'None' };
    const result = { ...parsed, entityAction: true };
    if (parsed.kind === 'CallService' && isObject(cfg.target)) result.target = cfg.target;
    return result;
  }
  if (entityId) {
    const domain = domainOf(entityId);
    if ((domain === 'select' || domain === 'input_select') && cfg.option !== undefined && cfg.option !== null) {
      return {
        kind: 'CallService', domain, service: 'select_option', entityId,
        serviceData: { option: String(cfg.option) }, entityAction: true,
      };
    }
    if ((domain === 'number' || domain === 'input_number') && cfg.value !== undefined && cfg.value !== null) {
      const num = typeof cfg.value === 'number' ? cfg.value : toDoubleOrNull(String(cfg.value));
      if (num !== null && Number.isFinite(num)) {
        return {
          kind: 'CallService', domain, service: 'set_value', entityId,
          serviceData: { value: num }, entityAction: true,
        };
      }
    }
    return actionForEntity(entityId, value);
  }
  return { kind: 'None' };
}

/**
 * Resolve a semantic button `HostNamedAction(name, value)` via explicit `actions:` config first,
 * then HA Device Registry sibling auto-discovery on the card's `device_id`, then `CardEntityActions`
 * on the card's primary entity. Templates only send semantic names; the host decides the service.
 */
export function resolveNamedAction(card, name, value = '', options = {}) {
  const none = { kind: 'None' };
  if (typeof name !== 'string' || !name.trim()) return none;
  const entries = slotEntries(card) ?? [];
  const primary = entries.length > 0 ? entries[0].entityId : null;
  const actionsMap = isObject(options?.actions) ? options.actions : isObject(card?.actions) ? card.actions : null;
  const valueText = typeof value === 'string' ? value.trim() : '';

  let actionKey = name.trim();
  let actionValue = value;
  if ((actionKey === 'ha.device_action' || actionKey === 'ha.action') && valueText) {
    if (valueText.startsWith('{')) {
      try {
        const parsed = JSON.parse(valueText);
        if (isObject(parsed) && typeof parsed.action === 'string' && parsed.action.trim()) {
          actionKey = parsed.action.trim();
          actionValue = parsed.value ?? '';
        }
      } catch {
        // Treat raw string as action key.
        actionKey = valueText;
        actionValue = '';
      }
    } else {
      actionKey = valueText;
      actionValue = '';
    }
  }

  if (actionsMap) {
    const valStr = typeof actionValue === 'string' ? actionValue.trim() : '';
    const compound = valStr ? `${actionKey}:${valStr}` : null;
    if (compound && Object.hasOwn(actionsMap, compound)) {
      return parseConfiguredAction(actionsMap[compound], primary, actionValue);
    }
    if (Object.hasOwn(actionsMap, actionKey)) {
      return parseConfiguredAction(actionsMap[actionKey], primary, actionValue);
    }
    if (actionKey !== name.trim() && Object.hasOwn(actionsMap, name.trim())) {
      return parseConfiguredAction(actionsMap[name.trim()], primary, value);
    }
  }

  const deviceId = resolveDeviceId(card, {
    deviceId: options?.deviceId,
    bindings: options?.bindings,
    entities: options?.entities,
  });
  if (deviceId && options?.entities) {
    const matched = discoverDeviceEntity(actionKey, deviceId, options.entities, {
      preferActionable: true,
      onlyActionable: true,
    });
    if (matched) return actionForEntity(matched, actionValue);
  }

  if (primary) {
    const call = entityActionCall(primary, actionKey, options?.states ?? {}, options?.host ?? {});
    if (call) {
      return {
        kind: 'CallService', domain: call.domain, service: call.service, entityId: call.entityId,
        serviceData: call.data, entityAction: true,
      };
    }
  }
  return none;
}

/** Versioned form schema. Editing remains a player custom component, not a host-only control. */
export const MESSAGE_CARD_TYPE = 'custom:terrazzo-message';
export const MESSAGE_SUBMIT = 'ha:submit-inputs:v1';
export function messageInputs(card, states = {}) {
  if (!Array.isArray(card.inputs) || !card.inputs.length) throw new Error('Message card needs inputs');
  const seen = new Set();
  return card.inputs.map((field, index) => {
    if (!/^[a-z][a-z0-9_]*$/.test(field.key) || seen.has(field.key)) throw new Error('Invalid/duplicate input key');
    seen.add(field.key);
    const entity = states[field.entity];
    const type = field.type ?? (['select', 'input_select'].includes(domainOf(field.entity ?? '')) ? 'choice' : 'text');
    if (!['text', 'multiline', 'choice'].includes(type)) throw new Error(`Unsupported input type: ${type}`);
    const chrome = field.chrome ?? 'default';
    if (!['default', 'none'].includes(chrome)) throw new Error('Unsupported input chrome');
    const options = type === 'choice' ? (field.options ?? entity?.attributes?.options ?? []) : [];
    if (!Array.isArray(options) || (type === 'choice' && !options.length) ||
        options.some(o => typeof o !== 'string' || !o || o.includes('\n')) || new Set(options).size !== options.length) {
      throw new Error('Choice input needs unique, non-empty options');
    }
    return { key: field.key, label: field.label ?? field.key, value: entity?.state ?? field.value ?? '',
      options, chrome, multiline: type === 'multiline', submit: index === card.inputs.length - 1 ? MESSAGE_SUBMIT : '' };
  });
}
/** Exact data placeholders only. Never template service names or targets, or evaluate code. */
export function messageAction(card, states, drafts) {
  const values = {};
  for (const field of messageInputs(card, states)) {
    const value = drafts instanceof Map ? drafts.get(field.key) ?? field.value : drafts[field.key] ?? field.value;
    if (typeof value !== 'string' || value.length > 4096 || (field.options.length && !field.options.includes(value))) {
      throw new Error(`Enter a valid ${field.label}`);
    }
    values[field.key] = value;
  }
  const action = parseLovelaceAction(card.tap_action, null);
  if (action?.kind !== 'CallService') throw new Error('Message card needs a configured service action');
  const bind = value => {
    if (typeof value === 'string' && value.startsWith('{{input.') && value.endsWith('}}')) {
      const key = value.slice(8, -2);
      if (!Object.hasOwn(values, key)) throw new Error(`Unknown input ${key}`);
      return values[key];
    }
    if (Array.isArray(value)) return value.map(bind);
    if (isObject(value)) return Object.fromEntries(Object.entries(value).map(([key, v]) => [key, bind(v)]));
    return value;
  };
  return { ...action, serviceData: bind(action.serviceData) };
}

// ---------------------------------------------------------------------------------------------
// Home Assistant: OAuth (client_id = this page's origin) and the WebSocket API.
// ---------------------------------------------------------------------------------------------

const AUTH_CALLBACK_PARAM = 'ha_card_auth';
const STORAGE_PREFIX = 'ha-card-auth:';

export function normalizeHassUrl(url) {
  return new URL(url).origin;
}

function pageClientId() {
  return `${location.protocol}//${location.host}/`;
}

function pageRedirectUri() {
  const url = new URL(location.href);
  url.hash = '';
  for (const p of [AUTH_CALLBACK_PARAM, 'code', 'state']) url.searchParams.delete(p);
  url.searchParams.set(AUTH_CALLBACK_PARAM, '1');
  return url.toString();
}

function readTokens(hassUrl) {
  try {
    const raw = localStorage.getItem(STORAGE_PREFIX + hassUrl);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

function writeTokens(hassUrl, tokens) {
  try {
    if (tokens) localStorage.setItem(STORAGE_PREFIX + hassUrl, JSON.stringify(tokens));
    else localStorage.removeItem(STORAGE_PREFIX + hassUrl);
  } catch {
    // Storage blocked: the session lasts as long as the page.
  }
}

export class AuthError extends Error {}

async function tokenRequest(hassUrl, params) {
  const response = await fetch(`${hassUrl}/auth/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams(params),
  });
  if (response.status === 400 || response.status === 403) throw new AuthError(`token request refused (${response.status})`);
  if (!response.ok) throw new Error(`token request failed (${response.status})`);
  const body = await response.json();
  return {
    hassUrl,
    clientId: params.client_id,
    access_token: body.access_token,
    refresh_token: body.refresh_token ?? params.refresh_token,
    expires: Date.now() + (body.expires_in ?? 1800) * 1000,
  };
}

/** One viewer's sign-in to one Home Assistant, shared by every card on the page that uses it. */
export class HaAuth {
  constructor(hassUrl) {
    this.hassUrl = hassUrl;
    this.tokens = readTokens(hassUrl);
    this.refreshing = null;
  }

  get signedIn() {
    return !!(this.tokens && this.tokens.refresh_token);
  }

  /** Send the viewer to Home Assistant's sign-in page; it comes back to this page with a code. */
  signIn() {
    const nonce =
      typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : Array.from(crypto.getRandomValues(new Uint8Array(16)), b => b.toString(16).padStart(2, '0')).join('');
    const clientId = pageClientId();
    try {
      sessionStorage.setItem(
        `terrazzo.embed.oauth.pending.${this.hassUrl}`,
        JSON.stringify({ hassUrl: this.hassUrl, clientId, nonce }),
      );
    } catch {
      // Storage blocked: completeSignIn will refuse without a matching pending nonce.
    }
    const state = btoa(JSON.stringify({ hassUrl: this.hassUrl, clientId, nonce }));
    const url = new URL(`${this.hassUrl}/auth/authorize`);
    url.searchParams.set('response_type', 'code');
    url.searchParams.set('client_id', clientId);
    url.searchParams.set('redirect_uri', pageRedirectUri());
    url.searchParams.set('state', state);
    location.assign(url.toString());
  }

  signOut() {
    this.tokens = null;
    writeTokens(this.hassUrl, null);
  }

  /** Finish a sign-in this page was redirected back from, if it was for this Home Assistant. */
  async completeSignIn() {
    const params = new URLSearchParams(location.search);
    if (params.get(AUTH_CALLBACK_PARAM) !== '1' || !params.get('code')) return false;
    let state;
    try {
      state = JSON.parse(atob(params.get('state') ?? ''));
    } catch {
      return false;
    }
    if (state.hassUrl !== this.hassUrl) return false;
    const pendingKey = `terrazzo.embed.oauth.pending.${this.hassUrl}`;
    let expected = null;
    try {
      const raw = sessionStorage.getItem(pendingKey);
      sessionStorage.removeItem(pendingKey);
      expected = raw ? JSON.parse(raw) : null;
    } catch {
      // Storage blocked: no sign-in can be completed.
    }
    const expectedClientId = pageClientId();
    if (
      !expected ||
      !expected.nonce ||
      state.nonce !== expected.nonce ||
      state.hassUrl !== expected.hassUrl ||
      state.clientId !== expectedClientId
    ) {
      const url = new URL(location.href);
      for (const p of [AUTH_CALLBACK_PARAM, 'code', 'state']) url.searchParams.delete(p);
      history.replaceState(history.state, '', url.toString());
      return false;
    }
    const code = params.get('code');
    exchanges[code] ??= tokenRequest(this.hassUrl, {
      grant_type: 'authorization_code',
      code,
      client_id: expectedClientId,
    });
    try {
      this.tokens = await exchanges[code];
      writeTokens(this.hassUrl, this.tokens);
    } finally {
      const url = new URL(location.href);
      for (const p of [AUTH_CALLBACK_PARAM, 'code', 'state']) url.searchParams.delete(p);
      history.replaceState(history.state, '', url.toString());
    }
    return true;
  }

  /** A current access token, refreshed when it is about to expire. */
  async accessToken() {
    if (!this.tokens) throw new AuthError('not signed in');
    if (this.tokens.expires - Date.now() > 30_000) return this.tokens.access_token;
    this.refreshing ??= tokenRequest(this.hassUrl, {
      grant_type: 'refresh_token',
      refresh_token: this.tokens.refresh_token,
      client_id: this.tokens.clientId,
    }).finally(() => {
      this.refreshing = null;
    });
    try {
      this.tokens = await this.refreshing;
      writeTokens(this.hassUrl, this.tokens);
    } catch (e) {
      if (e instanceof AuthError) this.signOut();
      throw e;
    }
    return this.tokens.access_token;
  }
}

const exchanges = {};

/**
 * Applies one `subscribe_entities` event (HA's compressed state format) to [states], entity id →
 * `{ state, attributes, last_changed }` (`lc`, epoch seconds).
 */
export function applyEntitiesEvent(states, event) {
  if (event.a) {
    for (const [id, s] of Object.entries(event.a)) {
      states[id] = { state: s.s, attributes: s.a ?? {}, last_changed: s.lc };
    }
  }
  if (event.c) {
    for (const [id, diff] of Object.entries(event.c)) {
      const current = states[id];
      if (!current) continue;
      const next = { state: current.state, attributes: { ...current.attributes }, last_changed: current.last_changed };
      if (diff['+']) {
        if (diff['+'].s !== undefined) next.state = diff['+'].s;
        if (diff['+'].lc !== undefined) next.last_changed = diff['+'].lc;
        if (diff['+'].a) Object.assign(next.attributes, diff['+'].a);
      }
      if (diff['-'] && diff['-'].a) for (const key of diff['-'].a) delete next.attributes[key];
      states[id] = next;
    }
  }
  if (event.r) for (const id of event.r) delete states[id];
  return states;
}

/** One WebSocket to one Home Assistant, shared by the page's cards; reconnects and resubscribes. */
export class HaConnection {
  constructor(auth) {
    this.auth = auth;
    this.socket = null;
    this.nextId = 1;
    this.pending = new Map();
    this.subscriptions = new Set();
    this.ready = null;
    this.retryMs = 1000;
    this.listeners = new Set();
  }

  onState(state) {
    for (const listener of this.listeners) listener(state);
  }

  connect() {
    this.ready ??= this.open().catch((e) => {
      this.ready = null;
      throw e;
    });
    return this.ready;
  }

  async open() {
    const token = await this.auth.accessToken();
    const url = `${this.auth.hassUrl.replace(/^http/, 'ws')}/api/websocket`;
    const socket = new WebSocket(url);
    await new Promise((resolve, reject) => {
      socket.onmessage = (message) => {
        const msg = (this.decodeMessage ?? JSON.parse)(message.data);
        if (msg.type === 'auth_required') socket.send(JSON.stringify({ type: 'auth', access_token: token }));
        else if (msg.type === 'auth_ok') resolve();
        else if (msg.type === 'auth_invalid') {
          this.auth.signOut();
          reject(new AuthError(msg.message ?? 'auth invalid'));
        }
      };
      socket.onerror = () => reject(new Error('could not reach Home Assistant'));
      socket.onclose = () => reject(new Error('Home Assistant closed the connection'));
    });
    this.socket = socket;
    this.retryMs = 1000;
    socket.onmessage = (message) => this.receive((this.decodeMessage ?? JSON.parse)(message.data));
    socket.onclose = () => this.lost();
    for (const sub of this.subscriptions) this.startSubscription(sub);
    this.onState('live');
  }

  lost() {
    this.socket = null;
    this.ready = null;
    for (const { reject } of this.pending.values()) reject(new Error('connection lost'));
    this.pending.clear();
    if (this.subscriptions.size === 0) return;
    this.onState('reconnecting');
    const delay = this.retryMs;
    this.retryMs = Math.min(this.retryMs * 2, 30_000);
    setTimeout(() => {
      this.connect().catch((e) => {
        if (e instanceof AuthError) this.onState('signed-out');
        else this.lost();
      });
    }, delay);
  }

  receive(msg) {
    if (msg.type === 'result') {
      const pending = this.pending.get(msg.id);
      if (!pending) return;
      if (!pending.subscription) this.pending.delete(msg.id);
      if (msg.success) pending.resolve(msg.result);
      else pending.reject(new Error(msg.error ? msg.error.message : 'request failed'));
    } else if (msg.type === 'event') {
      const pending = this.pending.get(msg.id);
      if (pending && pending.subscription) pending.subscription.callback(msg.event);
    }
  }

  send(message, subscription) {
    if (!this.socket) return Promise.reject(new Error('not connected'));
    const id = this.nextId++;
    const promise = new Promise((resolve, reject) => this.pending.set(id, { resolve, reject, subscription }));
    this.socket.send(JSON.stringify({ ...message, id }));
    if (subscription) subscription.id = id;
    return promise;
  }

  startSubscription(sub) {
    this.send(sub.message, sub).catch(() => {});
  }

  /** `subscribe_entities` for [entityIds]; [callback] gets each compressed event. */
  async subscribeEntities(entityIds, callback) {
    const sub = { message: { type: 'subscribe_entities', entity_ids: entityIds }, callback, id: null };
    await this.connect();
    // Added once connected: a (re)connect starts every subscription already in the set.
    this.subscriptions.add(sub);
    this.startSubscription(sub);
    return () => {
      this.subscriptions.delete(sub);
      if (sub.id !== null) {
        this.pending.delete(sub.id);
        if (this.socket) this.send({ type: 'unsubscribe_events', subscription: sub.id }).catch(() => {});
      }
    };
  }

  async callService(call) {
    await this.connect();
    return this.send({ type: 'call_service', ...call });
  }
}

const sessions = new Map();

/** The page's shared sign-in and connection for [hassUrl]. */
export function sessionFor(hassUrl) {
  let session = sessions.get(hassUrl);
  if (!session) {
    const auth = new HaAuth(hassUrl);
    session = { auth, connection: new HaConnection(auth), callback: null };
    sessions.set(hassUrl, session);
  }
  return session;
}

// ---------------------------------------------------------------------------------------------
// Player
// ---------------------------------------------------------------------------------------------

let playerScript = null;

function loadPlayer(src) {
  if (globalThis.RC && globalThis.RC.RcdPlayer) return Promise.resolve(globalThis.RC);
  playerScript ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = src;
    script.onload = () => resolve(globalThis.RC);
    script.onerror = () => reject(new Error(`could not load the player from ${src}`));
    document.head.appendChild(script);
  });
  return playerScript;
}

async function sha256Hex(bytes) {
  const digest = await crypto.subtle.digest('SHA-256', bytes);
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

const SHA256 = /^[0-9a-f]{64}$/;

/** Fetch only template bytes; send cookies only for same-origin URLs, never cross-origin or referrer. */
export async function fetchTemplateUrl(value, baseUrl, fetcher = fetch) {
  const url = new URL(value, baseUrl);
  if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password) {
    throw new Error('template URL must be HTTP(S) without credentials');
  }
  const pageOrigin = globalThis.location?.origin ?? (baseUrl ? new URL(baseUrl).origin : null);
  const sameOrigin = pageOrigin !== null && url.origin === pageOrigin;
  const response = await fetcher(url, {
    credentials: sameOrigin ? 'same-origin' : 'omit',
    referrerPolicy: 'no-referrer',
  });
  if (!response.ok) throw new Error(`template URL request failed (${response.status})`);
  return response.arrayBuffer();
}

/** [bytes], once they are known to be the document [sha] names. */
export async function verifiedDesign(bytes, sha) {
  if (globalThis.crypto && crypto.subtle && (await sha256Hex(bytes)) !== sha) {
    throw new Error('design bytes do not match their sha256');
  }
  return bytes;
}

/** The template's bytes: by sha256, or by design key looked up in the library's manifest. */
async function fetchTemplate(library, design, designKey) {
  let sha = design;
  if (!sha && designKey) {
    const manifest = await (await fetch(new URL('manifest.json', library))).json();
    const want = JSON.stringify(Object.entries(designKey).sort());
    const entry = manifest.designs.find((d) => JSON.stringify(Object.entries(d.key).sort()) === want);
    if (!entry) throw new Error('no design in the library for this design key');
    sha = entry.sha256;
  }
  if (!sha || !SHA256.test(sha)) throw new Error('design must be a template sha256');
  const response = await fetch(new URL(`blobs/${sha}.rc`, library));
  if (!response.ok) throw new Error(`design ${sha.substring(0, 12)}… not found (${response.status})`);
  return verifiedDesign(await response.arrayBuffer(), sha);
}

/**
 * The library design that draws [card], asked of the design server's resolver
 * (`POST /api/cards/resolve`, at [resolveUrl]): its sha256. Only the design is taken: the card's
 * slot values come live from [slotBindings], and the answer's other values are the library
 * example's, not this card's, so a template's own placeholders are left to show instead. [states]
 * holds the card's entities', for the shape they give it; what is sent is [anonymousRequest].
 */
export async function resolveDesign(resolveUrl, card, { cardStyle = 'classic', dark = false, designId = null, states = {} } = {}, fetchImpl = fetch) {
  // A watch face is a published design's id: there is nothing of the person's in it.
  // A chosen design (`design-id`) is asked for by id: never the device facts it was matched on.
  const request = card.type === WATCH_FACE_TYPE ? { card } : anonymousRequest(card, designId ? {} : states);
  // An element restarts as its attributes arrive: ask once per card, style and mode. A failure
  // is forgotten, so a later start asks again.
  const key = JSON.stringify([String(resolveUrl), request, cardStyle, dark, designId]);
  if (!resolved.has(key)) {
    const pending = askResolver(resolveUrl, request, cardStyle, dark, designId, fetchImpl);
    resolved.set(key, pending);
    pending.catch(() => resolved.delete(key));
  }
  return resolved.get(key);
}

const resolved = new Map();

/** A published Wear OS face, asked for by its own id. */
const WATCH_FACE_TYPE = 'watchface';
/** Config a template doesn't show: the card's own taps run here, from the card's own config. */
const HOST_RUN_KEYS = /(^|_)(tap|hold)_action$/;
/** Config strings that say what a card looks like, and nothing about whose it is. */
const LOOK_KEYS = new Set(['type', 'icon', 'color', 'unit', 'theme']);
/** The attributes a converter shapes a card on. */
const SHAPE_ATTRIBUTES = ['device_class', 'unit_of_measurement', 'icon'];

/**
 * What the design server needs to know to pick [card]'s design, and no more: the card with its
 * entities as slot names (`light.s0`) and its words as placeholders, and, for the entities in
 * [states], a stand-in state with only the attributes that shape a card. Names, readings, paths
 * and actions stay here. Without every entity's state it holds none: the server then picks the
 * closest design rather than the card's exact one.
 */
export function anonymousRequest(card, states = {}) {
  const slots = [];
  const slot = (entityId) => {
    slots.push(entityId);
    return slotId(domainOf(entityId), slots.length - 1);
  };
  const value = (key, v) => {
    if (typeof v === 'string') return LOOK_KEYS.has(key) ? v : 'text';
    if (Array.isArray(v)) return v.map((item) => value(key, item));
    return isObject(v) ? object(v) : v;
  };
  const row = (item) => (typeof item === 'string' ? slot(item) : value('', item));
  function object(source) {
    const out = {};
    for (const [key, v] of Object.entries(source)) {
      if (HOST_RUN_KEYS.test(key)) continue;
      if (key === 'entity' && typeof v === 'string') out[key] = slot(v);
      else out[key] = key === 'entities' && Array.isArray(v) ? v.map(row) : value(key, v);
    }
    return out;
  }
  const request = { card: object(card) };
  if (slots.length > 0 && slots.every((id) => states[id])) {
    request.states = Object.fromEntries(slots.map((id, i) => {
      const attributes = {};
      for (const name of SHAPE_ATTRIBUTES) {
        const attribute = content(states[id].attributes?.[name]);
        if (attribute !== null) attributes[name] = attribute;
      }
      const entity = slotId(domainOf(id), i);
      const state = 'unit_of_measurement' in attributes ? '0' : 'off';
      return [entity, { entity_id: entity, state, attributes }];
    }));
  }
  return request;
}

async function askResolver(resolveUrl, request, cardStyle, dark, designId, fetchImpl) {
  const response = await fetchImpl(resolveUrl, {
    method: 'POST',
    // A simple request: no CORS preflight.
    headers: { 'Content-Type': 'text/plain' },
    body: JSON.stringify({ ...request, cardStyle, dark, ...(designId ? { designId } : {}) }),
  });
  if (!response.ok) {
    const reason = (await response.text()).trim();
    throw new Error(`no design for this card${reason ? `: ${reason}` : ''} (${response.status})`);
  }
  const match = await response.json();
  if (!SHA256.test(match.sha256 ?? '')) throw new Error('the resolver returned no design');
  const answer = { sha256: match.sha256, exact: match.exact !== false };
  // Said only when it is so: the server drew another design than the one asked for.
  if (designId && !servesDesign(designId, match.key ? match.key.variant ?? DEFAULT_VARIANT : undefined)) answer.substituted = true;
  return answer;
}

/** `DesignKey`'s own variant: the library's designs, whose keys leave it out. */
const DEFAULT_VARIANT = 'default';

/**
 * Whether a resolver's answer of key [variant] is the design [designId]. A library that lacks the
 * chosen design answers with its own for the card, told apart by the variant it publishes under: a
 * pack's `pack-<name>` (`DevicePackLibrary.variant`), a person's own `mine-<hash>`
 * (`CardStudioClient`). True for an id or an answer that doesn't say.
 */
export function servesDesign(designId, variant) {
  if (typeof variant !== 'string') return true;
  if (designId.startsWith('pack:')) return variant === `pack-${designId.slice('pack:'.length)}`;
  if (designId.startsWith('user:')) return variant.startsWith('mine-');
  return true;
}

/**
 * TEMPORARY, until the upstream player fix in embed/upstream/remote-compose-player.patch ships:
 * the player draws text from its paint context's cache, which `setNamedStringOverride` does not
 * update and the document's own TextData puts back on every pass. Keep each overridden text in
 * that cache ourselves. Skipped on a player that already has the fix (`textOverrides`).
 */
function patchStringOverrides(context) {
  if (context.textOverrides instanceof Map || context.__haCardTexts) return;
  const texts = new Map();
  const paint = context.canvasPaintContext;
  const loadText = context.loadText.bind(context);
  context.loadText = (id, text) => {
    loadText(id, text);
    if (texts.has(id)) paint.loadText(id, texts.get(id));
  };
  const setNamed = context.setNamedStringOverride.bind(context);
  context.setNamedStringOverride = (name, value) => {
    const variable = context.namedVariables && context.namedVariables.get(name);
    if (variable && paint) {
      texts.set(variable.id, value);
      paint.loadText(variable.id, value);
    }
    setNamed(name, value);
  };
  context.__haCardTexts = texts;
}

/**
 * The binding recipe a loaded template carries ([RECIPE_BINDING]), or null: a template captured
 * from a converter whose card-level bindings are data (`CardConverter.designRecipe`).
 */
function templateRecipe(context) {
  const variable = context && context.namedVariables && context.namedVariables.get(`USER:${RECIPE_BINDING}`);
  if (!variable || variable.type !== 0) return null;
  try {
    return parseRecipe(context.getText(variable.id));
  } catch {
    return null;
  }
}

/** Push the theme's colours into [element]'s design ([HaCardElement.setThemeColors]); whether any changed. */
function pushThemeColors(element, context, card) {
  if (!element.themeColor && !element.designColors?.size) return false;
  let changed = false;
  for (const [key, variable] of context.namedVariables ?? []) {
    if (variable.type !== 2) continue;
    const variables = themeColorVariables(key.replace(/^USER:/, ''), card, element.states);
    let color = null;
    for (const name of variables) {
      color ??= element.themeColor?.(name) ?? null;
    }
    // Nothing to put back until a theme has replaced the design's own colour.
    if (color === null && !element.designColors.has(key)) continue;
    if (!element.designColors.has(key)) element.designColors.set(key, context.getColor(variable.id));
    color ??= element.designColors.get(key);
    if (element.pushed.get(key) === color) continue;
    element.pushed.set(key, color);
    context.setNamedColorOverride(key, color);
    changed = true;
  }
  return changed;
}

/** Height of the laid-out card in canvas pixels, read from the root layout; 0 if unknown. */
function contentHeight(player) {
  try {
    const root = player.getDocument().mRootLayoutComponent;
    let bottom = 0;
    for (const child of root.mChildren ?? []) {
      if (typeof child.mHeight === 'number') bottom = Math.max(bottom, (child.mY ?? 0) + child.mHeight);
    }
    return Math.ceil(bottom);
  } catch {
    return 0;
  }
}

/** How tall, in CSS px, a card with no fixed height is laid out to find its own. */
const MEASURE_HEIGHT = 1200;
/** Layouts a design's height may take to settle: each value worked out from another takes one. */
const MAX_LAYOUTS = 6;

/**
 * The design's own height at [width], with [tall] canvas pixels to find it in. One whose height
 * follows its measured width (a photo in proportion) knows it a layout later than the width, and a
 * layout never gives it more than the canvas has, so it is laid out tall until its height settles.
 */
function settledHeight(player, width, tall) {
  const context = player.getRemoteContext();
  const animated = context?.isAnimationEnabled?.() ?? false;
  // A part that changes size glides there, and would be measured on its way.
  context?.setAnimationEnabled?.(false);
  try {
    player.resize(width, tall);
    let height = contentHeight(player);
    for (let layout = 1; layout < MAX_LAYOUTS; layout++) {
      player.getDocument()?.invalidateMeasure?.();
      player.repaint();
      const next = contentHeight(player);
      // The first repeat may only be a value that hasn't reached the layout yet.
      if (next === height && layout > 1) break;
      height = next;
    }
    return height;
  } finally {
    context?.setAnimationEnabled?.(animated);
  }
}

// ---------------------------------------------------------------------------------------------
// <ha-card>
// ---------------------------------------------------------------------------------------------

const BaseElement = globalThis.HTMLElement ?? class {};

/**
 * Attributes:
 * - `hass`: the viewer's Home Assistant, e.g. `https://my-ha.example:8123`.
 * - `card`: the Lovelace card config, as JSON.
 * - `design`: the template's sha256 in the library; or `design-key`, a DesignKey as JSON. With
 *   neither, the design server picks the design that draws the card (`POST /api/cards/resolve`).
 * - `card-style`: with neither, the card style to draw in (an `HaUberTheme` id; default `classic`).
 * - `design-id`: with neither, the design the card was set to (`library:tile`, a device design's
 *   id), sent to the resolver by id; a library with no entry of it for the card picks as usual.
 * - `require-design`: fail when the library lacks the `design-id`, rather than pick another.
 * - `library`: the design library (default: `/designs/v1/` on the host serving this script).
 * - `template-url`: a direct HTTP(S) RC template URL, relative to the embedding page if needed.
 *   Bypasses library lookup; cannot be combined with `design` or `design-key`.
 * - `theme`: `light`, `dark` or `auto` (default).
 * - `height`: a fixed CSS height in px (default: the card's own).
 * - `read-only`: taps run no service calls.
 * - `require-host-bindings`: reject templates declaring data this host cannot populate.
 * - `ambient`: the display is in a low-power ambient state (`true`) or not (`false`); written to a
 *   design that reads the host's ambient flag. Absent, the design keeps its own value. Changing it
 *   doesn't reload the card, so the design's own transition plays.
 *
 * Events (bubbling, composed): `ha-card-action` (cancelable, before a tap runs: detail is the
 * action), `ha-card-more-info` and `ha-card-navigate` (actions a page handles itself). The
 * element's `data-status` is `loading`, `signed-out`, `connecting`, `live`, `reconnecting` or
 * `error`.
 */
export class HaCardElement extends BaseElement {
  static get observedAttributes() {
    return ['hass', 'card', 'design', 'design-key', 'design-id', 'template-url', 'card-style', 'library', 'theme', 'height', 'require-host-bindings', 'require-design', 'read-only', 'ambient', 'bindings', 'device-id', 'actions'];
  }

  constructor() {
    super();
    this.forgetSetPoints();
    this.states = {};
    this.pushed = new Map();
    this.inputDrafts = new Map();
    this.generation = 0;
    this.player = null;
    this.unsubscribe = null;
    this.localStates = null;
    this.localValues = null;
    this.entityRegistry = null;
    // Reads a theme variable (`--primary-color`) as an ARGB int, null when it is no colour: set by
    // a host whose theme the card follows ([setThemeColors]).
    this.themeColor = null;
    // The design's own colours, by name, for a theme that stops setting one.
    this.designColors = new Map();
    // What a recipe's `host` expression reads (`hostValuesFromConfig`): Home Assistant's own unit.
    this.hostValues = {};
    const root = this.attachShadow({ mode: 'open' });
    root.innerHTML = `
      <style>
        :host { display: block; position: relative; }
        .player { position: relative; }
        canvas { display: block; width: 100%; }
        .status { font: 14px system-ui, sans-serif; padding: 8px 0; color: #555; }
        .status:empty { display: none; }
        button { font: inherit; cursor: pointer; }
      </style>
      <div class="player"><canvas part="canvas"></canvas></div>
      <div class="status" part="status"></div>`;
    this.canvas = root.querySelector('canvas');
    this.statusLine = root.querySelector('.status');
  }

  /** What the card shows: what Home Assistant reports, with the set points just asked for. */
  get states() {
    return this.setPoints?.applyTo(this.reported) ?? this.reported;
  }

  set states(states) {
    this.reported = states;
    this.setPoints?.observe(states);
  }

  /** Start with no set point asked for: a new card, or another person's. */
  forgetSetPoints() {
    this.setPoints?.cancel();
    const setPoints = new PendingSetPoints(
      () => { if (this.setPoints === setPoints) this.render(); },
      (entityId) => {
        if (this.setPoints !== setPoints) return;
        const name = content(this.reported[entityId]?.attributes?.friendly_name) ?? entityId;
        this.unconfirmed = `${name}: Home Assistant hasn't confirmed the change`;
        this.setStatus(this.dataset.status, this.unconfirmed);
      },
    );
    this.setPoints = setPoints;
  }

  /** Run [call] with [send], its set point shown at once; rejects when the call fails. */
  async sendCall(call, send) {
    // The last set point's note is about a value this tap has moved on from.
    if (this.unconfirmed && this.statusLine?.textContent === this.unconfirmed) this.setStatus(this.dataset.status);
    this.unconfirmed = null;
    await (this.setPoints?.submit(call, send) ?? send());
  }

  connectedCallback() {
    this.start();
    // A relative time ("3 h ago") moves with the clock, not the entity: while the card shows one,
    // re-derive the bindings on a tick, as the app's dashboard does. Only changed values are
    // pushed, so a tick that rolls no label over repaints nothing.
    this.clockTimer = setInterval(() => {
      const card = this.card;
      if (card && cardEntityIds(card, this.semanticBindingsConfig).some((id) => isRelativeTimeState(this.states[id], id))) {
        this.render();
      }
    }, RELATIVE_TIME_TICK_MS);
    if (globalThis.ResizeObserver) {
      this.resizer = new ResizeObserver(() => this.fit());
      this.resizer.observe(this);
    }
  }

  disconnectedCallback() {
    this.stop();
    clearInterval(this.clockTimer);
    if (this.resizer) this.resizer.disconnect();
  }

  attributeChangedCallback(name, previous, next) {
    if (previous === next) return;
    // What was asked of one Home Assistant is nothing to another.
    if (name === 'hass') this.forgetSetPoints();
    if (!this.isConnected) return;
    // The host's state, pushed into the running card: a reload would skip the design's transition.
    if (name === 'ambient' || name === 'actions') {
      this.render();
    } else if ((name === 'bindings' || name === 'device-id') && this.player && this.localStates) {
      this.render();
    } else {
      this.start();
    }
  }

  /** Provide Home Assistant's entity registry (`hass.entities`) for sibling device auto-discovery. */
  setEntityRegistry(entities) {
    this.entityRegistry = isObject(entities) ? entities : null;
    if (this.player) this.render();
  }

  /**
   * Fill the colours the design leaves to the theme with [read]'s: a theme variable's name to an
   * ARGB int, or null when the theme sets no such colour. Null [read] keeps the design's own. Call
   * it again when the theme changes.
   */
  setThemeColors(read) {
    this.themeColor = read;
    this.render();
  }

  /** Render from these states instead of a Home Assistant: entity id → `{ state, attributes }`. */
  setStates(states) {
    this.localStates = states;
    // States again, not a design's values ([setValues]).
    this.localValues = null;
    // Without any Home Assistant: no more events over these states, and no service calls.
    this.detachHass();
    this.states = { ...states };
    this.render();
  }

  /**
   * Play the design with these values, as its named bindings (`{strings, floats, ints, booleans}`,
   * by binding name) rather than derived from entity states: a design library's own page showing a
   * design with its example values. No Home Assistant is used.
   */
  setValues(values) {
    this.localValues = values;
    this.localStates ??= {};
    this.detachHass();
    this.render();
  }

  get card() {
    try {
      const card = JSON.parse(this.getAttribute('card') ?? 'null');
      return isObject(card) ? card : null;
    } catch {
      return null;
    }
  }

  get semanticBindingsConfig() {
    try {
      const raw = this.getAttribute('bindings');
      if (raw === null) return null;
      const parsed = JSON.parse(raw);
      return isObject(parsed) ? parsed : null;
    } catch {
      return null;
    }
  }

  get actionsConfig() {
    try {
      const raw = this.getAttribute('actions');
      if (raw === null) return null;
      const parsed = JSON.parse(raw);
      return isObject(parsed) ? parsed : null;
    } catch {
      return null;
    }
  }

  get deviceId() {
    return content(this.getAttribute('device-id'));
  }

  stop() {
    this.generation++;
    this.detachHass();
    if (this.player) this.player.destroy();
    this.player = null;
  }

  /** Drop this card's subscription, connection listener, pending retry and session. */
  detachHass() {
    if (this.retryTimer) clearTimeout(this.retryTimer);
    this.retryTimer = null;
    if (this.unsubscribe) this.unsubscribe();
    this.unsubscribe = null;
    if (this.stateListener && this.session) this.session.connection.listeners.delete(this.stateListener);
    this.stateListener = null;
    this.session = null;
  }

  setStatus(status, message = '', action = null) {
    this.dataset.status = status;
    this.statusLine.textContent = message;
    if (action) {
      const button = document.createElement('button');
      button.textContent = action.label;
      button.addEventListener('click', action.run);
      this.statusLine.append(' ', button);
    }
  }

  /**
   * The chosen design's bytes from somewhere only this host can read (Home Assistant's own copy of
   * a private design), asked before the library. Null here: a page has only the library.
   */
  async hostDesign(_card, _choice) {
    return null;
  }

  /** [card] can't be drawn, because of [error]. A host with another way to draw it does so here. */
  designFailed(_card, error) {
    this.setStatus('error', `ha-card: ${error.message}`);
  }

  async start() {
    this.stop();
    const generation = this.generation;
    const current = () => generation === this.generation;
    const card = this.card;
    if (!this.localStates) this.states = {};
    if (!card) return this.setStatus('error', 'ha-card: the card attribute is not a JSON card config.');
    this.setStatus('loading');
    try {
      if (card.type === MESSAGE_CARD_TYPE) {
        const RC = await loadPlayer(playerUrl());
        if (!RC.inputDocument) throw new Error('Update the Remote Compose player for message inputs');
        const bytes = RC.inputDocument(messageInputs(card, this.states));
        if (!current()) return;
        await this.play(RC, bytes, card);
        if (this.localStates) return this.setStatus('live');
        await this.connectHass(card, current);
        return;
      }
      const libraryAttr = this.getAttribute('library');
      const library = libraryAttr !== null
        ? new URL(libraryAttr, globalThis.document?.baseURI ?? import.meta.url)
        : new URL('../../designs/v1/', import.meta.url);
      if (!library.pathname.endsWith('/')) library.pathname += '/';
      const designKey = this.getAttribute('design-key');
      let design = this.getAttribute('design');
      const templateUrl = this.getAttribute('template-url');
      if (templateUrl !== null && (design || designKey)) {
        throw new Error('template-url cannot be combined with design or design-key');
      }
      if (templateUrl !== null && !templateUrl.trim()) throw new Error('template-url must not be empty');
      let hosted = null;
      if (templateUrl === null && !design && !designKey) {
        // Neither given: the library's own server picks the design for this card.
        const theme = this.getAttribute('theme');
        const dark =
          theme === 'dark' ||
          (theme !== 'light' && !!globalThis.matchMedia?.('(prefers-color-scheme: dark)').matches);
        const choice = {
          cardStyle: this.getAttribute('card-style') ?? 'classic',
          dark,
          designId: this.getAttribute('design-id'),
          states: this.states,
        };
        hosted = await this.hostDesign(card, choice);
        if (!current()) return;
        if (!hosted) {
          const resolver = new URL('/api/cards/resolve', library);
          let resolved = await resolveDesign(resolver, card, choice);
          // A person's own design may be published in the app's palettes alone: still theirs.
          if (resolved.substituted && choice.cardStyle !== 'classic') {
            const classic = await resolveDesign(resolver, card, { ...choice, cardStyle: 'classic' });
            if (!classic.substituted) resolved = classic;
          }
          if (!current()) return;
          if (resolved.substituted && this.hasAttribute('require-design')) {
            throw new Error(`the design library doesn't have ${choice.designId} for this card`);
          }
          // The closest design is another card's: its icon, or a part this card doesn't have.
          if (!choice.designId && !resolved.exact && card.type !== WATCH_FACE_TYPE && this.hasAttribute('require-design')) {
            throw new Error('the design library has no design for exactly this card');
          }
          design = resolved.sha256;
        }
      }
      const [RC, bytes] = await Promise.all([
        loadPlayer(playerUrl()),
        hosted ? hosted : templateUrl !== null
          ? fetchTemplateUrl(templateUrl, document.baseURI)
          : fetchTemplate(library, design, designKey ? JSON.parse(designKey) : null),
      ]);
      if (!current()) return;
      await this.play(RC, bytes, card);
      if (!current()) return;
    } catch (e) {
      if (current()) this.designFailed(card, e);
      return;
    }
    if (this.localStates) return this.setStatus('live');
    await this.connectHass(card, current);
  }

  configureInputPlayer(player, _card) {
    player.configureInputs?.({ editable: false, drafts: this.inputDrafts });
  }

  async play(RC, bytes, card) {
    const dpr = globalThis.devicePixelRatio || 1;
    // Laid out tall first, so nothing is clipped, then fitted to the card's own height; hidden
    // until then.
    this.canvas.style.visibility = 'hidden';
    this.canvas.width = Math.round((this.canvas.parentElement?.clientWidth || this.clientWidth || 360) * dpr);
    this.canvas.height = Math.round(Number(this.getAttribute('height') || MEASURE_HEIGHT) * dpr);
    const player = new RC.RcdPlayer(this.canvas);
    player.setDensity(dpr);
    this.configureInputPlayer(player, card);
    const theme = this.getAttribute('theme');
    if (theme === 'light' || theme === 'dark') player.setTheme(theme);
    const doc = await new Promise((resolve, reject) => {
      player.setOnLoad(resolve);
      player.loadFromArrayBuffer(bytes).catch(reject);
    });
    this.player = player;
    this.inputRuntime = RC;
    this.inputSignature = card.type === MESSAGE_CARD_TYPE ? JSON.stringify(messageInputs(card, this.states)) : null;
    this.pushed.clear();
    this.designColors = new Map();
    const context = player.getRemoteContext();
    patchStringOverrides(context);
    this.recipe = templateRecipe(context);
    if (this.hasAttribute('require-host-bindings')) {
      const bindings = withShared(cardBindings(card, this.states, this.recipe, this.hostValues, {
        bindings: this.semanticBindingsConfig,
        actions: this.actionsConfig,
        deviceId: this.deviceId,
        entities: this.entityRegistry,
        namedVariables: context.namedVariables,
      }), declaredSharedBindings(this.states, context.namedVariables));
      for (const [name, variable] of context.namedVariables) {
        const key = name.replace(/^USER:/, '');
        // Colors are template/theme constants; dot-less named variables are the design's own local
        // state (UserDesignRoutes.kt), or semantic device bindings populated above. Every dotted
        // data declaration must have a host value so a library fixture is never shown stale.
        const supported = variable.type === 2 ||
          !key.includes('.') ||
          key === AMBIENT_BINDING ||
          key.startsWith(CELL_PREFIX) ||
          (variable.type === 0 && key === RECIPE_BINDING) ||
          (variable.type === 0 && Object.hasOwn(bindings.strings, key)) ||
          (variable.type === 1 && Object.hasOwn(bindings.floats, key)) ||
          (variable.type === 4 && (Object.hasOwn(bindings.ints, key) || Object.hasOwn(bindings.booleans, key)));
        if (!supported) {
          console.warn(`Remote Compose card: no value for ${name}`);
          player.destroy();
          this.player = null;
          this.canvas.style.visibility = 'hidden';
          throw new Error("it uses information this page can't give it");
        }
      }
    }
    // A press on a part of the drawing with nothing to press, which the host may answer.
    const press = doc.onClick?.bind(doc);
    if (press) {
      doc.onClick = (...at) => {
        const taken = press(...at);
        if (!taken) this.tapMissed?.(card);
        return taken;
      };
    }
    doc.addActionCallback({
      onAction: (name, value) => {
        if (name === HA_ACTION_NAME) this.tap(resolveTap(card, value, this.states, this.hostValues));
        else if (name === ENTITY_ACTION_NAME) this.tap(resolveEntityAction(card, value, this.states, this.hostValues));
        else if (name && name !== MESSAGE_SUBMIT) {
          this.tap(resolveNamedAction(card, name, value, {
            actions: this.actionsConfig,
            bindings: this.semanticBindingsConfig,
            deviceId: this.deviceId,
            entities: this.entityRegistry,
            states: this.states,
            host: this.hostValues,
          }));
        }
      },
    });
    this.render();
    // Shown even when there was nothing to push: a design played with no values (a library
    // without catalog bindings) is still drawn.
    this.fit();
  }

  async connectHass(card, started) {
    // Live while this start is current and nobody has switched the card to local states.
    const current = () => started() && !this.localStates;
    const hass = this.getAttribute('hass');
    if (!hass) return this.setStatus('error', 'ha-card: set hass to your Home Assistant URL.');
    let hassUrl;
    try {
      hassUrl = normalizeHassUrl(hass);
    } catch {
      return this.setStatus('error', 'ha-card: hass is not a URL.');
    }
    const session = sessionFor(hassUrl);
    try {
      session.callback ??= session.auth.completeSignIn();
      await session.callback;
    } catch (e) {
      if (current()) this.setStatus('error', `ha-card: sign-in failed: ${e.message}`);
      return;
    }
    if (!current()) return;
    if (!session.auth.signedIn) {
      this.forgetSetPoints();
      return this.setStatus('signed-out', '', {
        label: `Connect to Home Assistant (${new URL(hassUrl).host})`,
        run: () => session.auth.signIn(),
      });
    }
    this.setStatus('connecting');
    this.session = session;
    this.stateListener = (state) => {
      if (!current()) return;
      if (state === 'signed-out') this.start();
      else this.setStatus(state);
    };
    session.connection.listeners.add(this.stateListener);
    await this.subscribe(session, card, current, 1000);
  }

  /**
   * Subscribe to the card's entities, retrying a failed first connection with backoff; once
   * connected, [HaConnection] reconnects and resubscribes by itself.
   */
  async subscribe(session, card, current, delay) {
    const entityIds = cardEntityIds(card, this.semanticBindingsConfig);
    // A design that reads a shared value reads its entity too.
    const declared = this.player?.getRemoteContext()?.namedVariables;
    if (declaredSharedBindings(this.states, declared) && !entityIds.includes(SUN)) entityIds.push(SUN);
    // Home Assistant reads an empty `entity_ids` as no filter, which would stream every entity.
    if (entityIds.length === 0) return this.setStatus('live');
    try {
      const unsubscribe = await session.connection.subscribeEntities(entityIds, (event) => {
        if (!current()) return;
        applyEntitiesEvent(this.reported, event);
        this.setPoints.observe(this.reported);
        this.render();
      });
      if (!current()) return unsubscribe();
      this.unsubscribe = unsubscribe;
      this.setStatus('live');
      // Home Assistant's unit system, for a design that shows its unit (a °F thermostat).
      session.config ??= session.connection.send({ type: 'get_config' }).catch(() => {
        session.config = null;
        return null;
      });
      const config = await session.config;
      if (!current() || !config) return;
      this.hostValues = hostValuesFromConfig(config);
      this.render();
    } catch (e) {
      if (!current()) return;
      if (e instanceof AuthError) return this.start();
      this.setStatus('reconnecting', `ha-card: ${e.message}; retrying in ${Math.round(delay / 1000)} s`);
      this.retryTimer = setTimeout(() => {
        this.retryTimer = null;
        if (current()) this.subscribe(session, card, current, Math.min(delay * 2, 30_000));
      }, delay);
    }
  }

  /** Push the card's slot bindings for the current states; only the ones that changed. */
  render() {
    const player = this.player;
    const card = this.card;
    if (!player || !card) return;
    if (card.type === MESSAGE_CARD_TYPE) {
      try {
        const fields = messageInputs(card, this.states);
        const signature = JSON.stringify(fields);
        if (signature !== this.inputSignature) {
          this.inputSignature = signature;
          player.loadFromArrayBuffer(this.inputRuntime.inputDocument(fields)).then(() => {
            if (this.player === player) { player.repaint(); this.fit(); }
          }).catch(error => this.setStatus('error', error.message));
        }
        this.fit();
      } catch (error) { this.setStatus('error', error.message); }
      return;
    }
    const context = player.getRemoteContext();
    if (!context) return;
    const bindings = this.localValues ?? withShared(cardBindings(card, this.states, this.recipe, this.hostValues, {
      bindings: this.semanticBindingsConfig,
      actions: this.actionsConfig,
      deviceId: this.deviceId,
      entities: this.entityRegistry,
      namedVariables: context.namedVariables,
    }), declaredSharedBindings(this.states, context.namedVariables));
    const push = (name, value, set) => {
      // A shared value is pushed under its own domain, the card's under `USER:`.
      const key = name.startsWith(SHARED_PREFIX) ? name : `USER:${name}`;
      if (Object.is(this.pushed.get(key), value)) return false;
      this.pushed.set(key, value);
      set(key, value);
      return true;
    };
    let changed = false;
    for (const [n, v] of Object.entries(bindings.strings ?? {})) changed = push(n, v, (k, x) => context.setNamedStringOverride(k, x)) || changed;
    // A RemoteBoolean is an int (0/1) in the document.
    for (const [n, v] of Object.entries(bindings.booleans ?? {})) changed = push(n, v ? 1 : 0, (k, x) => context.setNamedIntegerOverride(k, x)) || changed;
    for (const [n, v] of Object.entries(bindings.ints ?? {})) changed = push(n, v, (k, x) => context.setNamedIntegerOverride(k, x)) || changed;
    for (const [n, v] of Object.entries(bindings.floats ?? {})) changed = push(n, v, (k, x) => context.setNamedFloatOverride(k, x)) || changed;
    const ambient = ambientValue(this.getAttribute('ambient'));
    if (ambient !== null && context.namedVariables?.has(`USER:${AMBIENT_BINDING}`)) {
      changed = push(AMBIENT_BINDING, ambient, (k, x) => context.setNamedFloatOverride(k, x)) || changed;
    }
    const recolored = pushThemeColors(this, context, card);
    if (!changed && !recolored) return;
    // A colour moves nothing: laying the card out again would replay its entrance.
    const doc = player.getDocument();
    const layOut = changed && doc && doc.invalidateMeasure;
    if (layOut) doc.invalidateMeasure();
    player.repaint();
    if (layOut) {
      // A text the design works out from a value (`42%`) is new only once that is drawn: lay it out
      // again, or it is cut off at its old width.
      doc.invalidateMeasure();
      player.repaint();
    }
    this.fit();
  }

  /** Size the canvas to the element's width and the card's own height. */
  fit() {
    const player = this.player;
    if (!player) return;
    const dpr = globalThis.devicePixelRatio || 1;
    const width = Math.round((this.canvas.parentElement?.clientWidth || this.clientWidth || 360) * dpr);
    const fixed = Number(this.getAttribute('height'));
    let height = Math.round(fixed * dpr);
    if (!(fixed > 0)) {
      // The design decides again how tall it is when the card is new or another width.
      const measured = this.measured?.player === player && this.measured.width === width;
      height = measured ? contentHeight(player) : settledHeight(player, width, Math.round(MEASURE_HEIGHT * dpr));
      this.measured = { player, width };
    } else if (width !== this.canvas.width) player.resize(width, this.canvas.height);
    if (height > 0 && height !== this.canvas.height) player.resize(width, height);
    this.canvas.style.visibility = '';
  }

  /** Run a resolved tap: a service call through the viewer's connection, or an event. */
  async tap(action) {
    if (!action || action.kind === 'None') return;
    const event = new CustomEvent('ha-card-action', { detail: action, bubbles: true, composed: true, cancelable: true });
    if (!this.dispatchEvent(event)) return;
    if (action.kind === 'MoreInfo') {
      this.dispatchEvent(new CustomEvent('ha-card-more-info', { detail: { entityId: action.entityId }, bubbles: true, composed: true }));
      return;
    }
    if (action.kind === 'Navigate') {
      this.dispatchEvent(new CustomEvent('ha-card-navigate', { detail: { path: action.path }, bubbles: true, composed: true }));
      return;
    }
    if (action.kind === 'Url') {
      // Only from the card's own config; never a URL a template carries.
      if (/^https?:/i.test(action.url)) window.open(action.url, '_blank', 'noopener');
      return;
    }
    const call = serviceCallFor(action);
    if (!call || this.hasAttribute('read-only') || !this.session) return;
    try {
      const { connection } = this.session;
      await this.sendCall(call, () => connection.callService(call));
    } catch (e) {
      this.setStatus(this.dataset.status, `ha-card: ${call.domain}.${call.service} failed: ${e.message}`);
    }
  }
}

// Hosts with their own <ha-card> (Home Assistant) import with ?register=false.
if (globalThis.customElements && !customElements.get('ha-card') &&
    new URL(import.meta.url).searchParams.get('register') !== 'false') {
  customElements.define('ha-card', HaCardElement);
}
