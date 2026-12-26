// Stands between an agent and the Claude API: passes each request on and keeps what was asked, what
// it cost and why it stopped. The real key is added here, so no home and no transcript ever holds it.
import http from 'node:http';

/** Dollars per million tokens: input, output, cache read, 5-minute cache write. */
const PRICES = {
  'claude-haiku-5-5': [0.1, 0.5, 0.01, 0.125],
  'claude-sonnet-5-6': [2, 10, 0.1, 2.5],
  'claude-opus-5-5': [4, 20, 0.2, 5],
  'claude-opus-5-6': [4, 20, 0.2, 5],
};

export function cost(model, usage) {
  const price = PRICES[model];
  if (!price) return null;
  const [input, output, read, write] = price;
  return ((usage.input_tokens || 0) * input + (usage.output_tokens || 0) * output
    + (usage.cache_read_input_tokens || 0) * read + (usage.cache_creation_input_tokens || 0) * write) / 1e6;
}

/** The usage and stop reason of a Messages API answer, streamed or whole. */
export function readAnswer(text) {
  const usage = {};
  let stop = null;
  const take = (message) => {
    for (const [key, value] of Object.entries(message?.usage ?? {})) if (typeof value === 'number') usage[key] = value;
    stop = message?.delta?.stop_reason ?? message?.stop_reason ?? stop;
  };
  const events = text.split('\n').filter((line) => line.startsWith('data: '));
  if (!events.length) {
    try { take(JSON.parse(text)); } catch { /* Not JSON: an error page. */ }
  }
  for (const line of events) {
    let event;
    try { event = JSON.parse(line.slice(6)); } catch { continue; }
    take(event.message ?? event);
  }
  return { usage, stop };
}

const DROPPED = new Set(['host', 'connection', 'content-length', 'x-api-key', 'authorization', 'accept-encoding']);

/** `finish()` turns new requests away and waits for those under way, which are paid for too. */
export function record({ upstream = 'https://api.anthropic.com', key, port = 0 }) {
  const calls = [];
  const open = new Set();
  let finishing = false;
  const finish = async () => {
    finishing = true;
    await Promise.all([...open].map((res) => new Promise((resolve) => res.once('recorded', resolve))));
  };
  const server = http.createServer((req, res) => {
    if (finishing) {
      res.writeHead(400, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ type: 'error', error: { type: 'invalid_request_error', message: 'The recorder has finished' } }));
      return;
    }
    open.add(res);
    const recorded = () => {
      if (open.delete(res)) res.emit('recorded');
    };
    // A request cut off before it was whole is never passed on.
    req.on('close', () => { if (!req.complete) recorded(); });
    const chunks = [];
    req.on('data', (chunk) => chunks.push(chunk));
    req.on('end', async () => {
      const body = Buffer.concat(chunks);
      const headers = Object.fromEntries(Object.entries(req.headers).filter(([name]) => !DROPPED.has(name)));
      headers['x-api-key'] = key;
      try {
        const answer = await fetch(upstream + req.url, { method: req.method, headers, body: body.length ? body : undefined });
        res.writeHead(answer.status, { 'Content-Type': answer.headers.get('content-type') ?? 'application/json' });
        let text = '';
        const decoder = new TextDecoder();
        for await (const chunk of answer.body ?? []) {
          text += decoder.decode(chunk, { stream: true });
          res.write(chunk);
        }
        res.end();
        if (req.url.startsWith('/v1/messages')) {
          const { model, system, tools, max_tokens, messages } = JSON.parse(body);
          calls.push({ status: answer.status, model, max_tokens, system, tools: (tools ?? []).map((tool) => tool.name),
            tool_bytes: JSON.stringify(tools ?? []).length, messages, ...readAnswer(text),
            ...(answer.ok ? {} : { error: text.slice(0, 500) }) });
        }
      } catch (failure) {
        calls.push({ status: 0, error: String(failure) });
        if (!res.headersSent) res.writeHead(502, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ type: 'error', error: { type: 'api_error', message: String(failure) } }));
      } finally {
        recorded();
      }
    });
  });
  return new Promise((resolve) => server.listen(port, '0.0.0.0', () => resolve({ server, calls, finish, port: server.address().port })));
}
