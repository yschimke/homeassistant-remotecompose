// `terrazzo.save_camera_picture` inside a real HA container, with the go2rtc Home Assistant runs
// and a camera that streams as Google's Nest cameras do (nest_like_camera/).
import { test } from 'node:test';
import assert from 'node:assert/strict';

const base = process.env.HA_BASE ?? 'http://127.0.0.1:8123';
const client_id = `${base}/`;
const username = 'panel', password = 'fixture-only-password';
const json = (body) => ({method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)});

async function signIn() {
  const status = await fetch(`${base}/api/onboarding`);
  const onboarding = status.ok ? await status.json() : [];
  let code;
  if (onboarding.some((step) => step.step === 'user' && !step.done)) {
    ({auth_code: code} = await (await fetch(`${base}/api/onboarding/users`,
      json({client_id, name: 'Test panel user', username, password, language: 'en'}))).json());
  } else {
    const flow = await (await fetch(`${base}/auth/login_flow`,
      json({client_id, handler: ['homeassistant', null], redirect_uri: client_id}))).json();
    ({result: code} = await (await fetch(`${base}/auth/login_flow/${flow.flow_id}`,
      json({client_id, username, password}))).json());
  }
  const form = new URLSearchParams({client_id, code, grant_type: 'authorization_code'});
  const {access_token} = await (await fetch(`${base}/auth/token`, {method: 'POST', body: form})).json();
  return {Authorization: `Bearer ${access_token}`, 'Content-Type': 'application/json'};
}

const headers = await signIn();
const save = (entity_id, filename) => fetch(`${base}/api/services/terrazzo/save_camera_picture`,
  {method: 'POST', headers, body: JSON.stringify({entity_id, filename})});
const streams = async (entity_id = 'camera.nest_like') =>
  (await (await fetch(`${base}/api/states/${entity_id}`, {headers})).json()).attributes;

test('a camera that only streams is watched for one picture, then left', async () => {
  const before = await streams();
  const saved = await save('camera.nest_like', '/config/www/nest-like.jpg');
  assert.equal(saved.status, 200, await saved.text());

  const picture = Buffer.from(await (await fetch(`${base}/local/nest-like.jpg`)).arrayBuffer());
  assert.equal(picture.subarray(0, 3).toString('hex'), 'ffd8ff', 'a JPEG');
  assert.ok(picture.length > 5000, `a picture, not a placeholder: ${picture.length} bytes`);

  const after = await streams();
  assert.equal(after.opened, before.opened + 1, 'one stream');
  assert.equal(after.open, 0, 'none left open');
});

test('a picture that fails leaves the last one, and a folder not allowed is refused', async () => {
  const failed = await save('camera.nest_like_broken', '/config/www/nest-like.jpg');
  assert.equal(failed.status, 500);
  assert.equal((await fetch(`${base}/local/nest-like.jpg`)).status, 200);

  assert.equal((await save('camera.nest_like', '/etc/picture.jpg')).status, 400);
});

test('a picture cancelled while the camera answers leaves no stream open', async () => {
  const run = (service) => fetch(`${base}/api/services/script/${service}`,
    {method: 'POST', headers, body: JSON.stringify({entity_id: 'script.save_slow_camera'})});
  await run('turn_on');
  await new Promise((resolve) => setTimeout(resolve, 1000));
  await run('turn_off');
  // Past the camera's answer.
  await new Promise((resolve) => setTimeout(resolve, 3000));
  assert.equal((await streams('camera.nest_like_slow')).open, 0);
});
