import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { setTimeout as wait } from 'node:timers/promises';

if (process.argv[2] === 'configure') {
  const config = 'supabase/config.toml';
  const before = await readFile(config, 'utf8');
  const confirmationSetting = /(\[auth\.email\]\s[\s\S]*?^enable_confirmations\s*=\s*)(true|false)/m;
  assert.match(before, confirmationSetting, 'Unexpected default Supabase email configuration');
  const configured = before.replace(confirmationSetting, '$1true');
  await writeFile(config, configured + `
[auth.email.template.confirmation]
subject = "Chicken Day registration"
content_path = "./supabase/tests/mail_otp.html"

[auth.email.template.recovery]
subject = "Chicken Day password recovery"
content_path = "./supabase/tests/mail_otp.html"
`);
  process.exit(0);
}

const localEnv = execFileSync('supabase', ['status', '-o', 'env'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] });
function localValue(name) {
  return localEnv.match(new RegExp(`^${name}="?([^"\\r\\n]+)"?$`, 'm'))?.[1];
}
const key = localValue('PUBLISHABLE_KEY') ?? localValue('ANON_KEY');
const origin = 'http://127.0.0.1:54321';
const mailbox = 'http://127.0.0.1:54324';
assert.ok(key, 'Local Supabase client key was not available');

async function request(path, { data, token, method = 'POST', file, anyStatus = false } = {}) {
  const headers = { apikey: key };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (data) headers['Content-Type'] = 'application/json';
  if (file) headers['Content-Type'] = 'application/octet-stream';
  const response = await fetch(`${origin}/${path}`, { method, headers, body: file ?? (data && JSON.stringify(data)) });
  if (anyStatus) return response;
  assert.ok(response.ok, `${method} ${path.split('?')[0]} returned ${response.status}`);
  const body = await response.text();
  return body ? JSON.parse(body) : null;
}

async function mailCode(email, subject) {
  for (let tries = 0; tries < 25; tries++) {
    const res = await fetch(`${mailbox}/api/v1/search?query=${encodeURIComponent(`to:${email}`)}`);
    if (res.ok) {
      const search = await res.json();
      const message = search.messages?.find(item => item.Subject === subject);
      if (message) {
        const source = await fetch(`${mailbox}/api/v1/message/${message.ID}`).then(result => result.json());
        const code = `${source.Text} ${source.HTML}`.match(/CO-DE:\s*(\d{6,10})/)?.[1];
        assert.ok(code, 'Email did not contain an OTP');
        return code;
      }
    }
    await wait(500);
  }
  assert.fail(`Timed out waiting for ${subject}`);
}

const initial = 'ChickenDay-test-pass-2026';
const changed = 'Updated-chicken-day-pass-2026';
const email = `day-${randomUUID()}@example.com`;
const signup = await request('auth/v1/signup', { data: { email, password: initial } });
assert.ok(!signup.access_token, 'Registration should wait for email confirmation');
const confirmation = await mailCode(email, 'Chicken Day registration');
const first = await request('auth/v1/verify', { data: { email, token: confirmation, type: 'signup' } });
const login = password => request('auth/v1/token?grant_type=password', { data: { email, password } });
const second = await login(initial);
assert.equal(first.user.id, second.user.id);
await request('auth/v1/logout?scope=local', { token: first.access_token });
const refreshed = await request('auth/v1/token?grant_type=refresh_token', { data: { refresh_token: second.refresh_token } });
assert.equal(refreshed.user.id, second.user.id, 'The other device session was revoked');

await wait(1_200);
await request('auth/v1/recover', { data: { email } });
const otp = await mailCode(email, 'Chicken Day password recovery');
const recovery = await request('auth/v1/verify', { data: { email, token: otp, type: 'recovery' } });
await request('auth/v1/user', { method: 'PUT', token: recovery.access_token, data: { password: changed } });
const active = await login(changed);
const token = active.access_token;

const wallpaper = Buffer.from('A disposable wallpaper used to test Storage content round-trip.');
const hash = createHash('sha256').update(wallpaper).digest('hex');
const object = `chicken-day-files/${active.user.id}/wallpaper/${hash}`;
await request(`storage/v1/object/${object}`, { token, file: wallpaper });
const download = await request(`storage/v1/object/authenticated/${object}`, { token, method: 'GET', anyStatus: true });
assert.ok(download.ok, 'Owner could not download the wallpaper');
assert.deepEqual(Buffer.from(await download.arrayBuffer()), wallpaper);
const unauthenticated = await request(`storage/v1/object/authenticated/${object}`, { method: 'GET', anyStatus: true });
assert.ok(!unauthenticated.ok, 'Private Storage exposed the object to an anonymous caller');

const topic = `realtime:chicken-sync-${active.user.id}`;
const socket = new WebSocket(`ws://127.0.0.1:54321/realtime/v1/websocket?apikey=${encodeURIComponent(key)}&vsn=1.0.0`);
const messages = [];
socket.addEventListener('message', event => messages.push(JSON.parse(event.data)));
const expectMessage = async match => {
  for (let tries = 0; tries < 60; tries++) {
    const matchResult = messages.find(match);
    if (matchResult) return matchResult;
    await wait(250);
  }
  assert.fail('Timed out waiting for Realtime message');
};
try {
  for (let tries = 0; tries < 40 && socket.readyState === WebSocket.CONNECTING; tries++) await wait(250);
  assert.equal(socket.readyState, WebSocket.OPEN);
  socket.send(JSON.stringify({ topic, event: 'phx_join', ref: '1', payload: {
    access_token: token, config: { postgres_changes: [{ event: '*', schema: 'public',
      table: 'chicken_sync_heads', filter: `user_id=eq.${active.user.id}` }] },
  } }));
  const joined = await expectMessage(message => message.topic === topic && message.event === 'phx_reply');
  assert.equal(joined.payload.status, 'ok');
  await expectMessage(message => message.topic === topic && message.event === 'system' && message.payload.status === 'ok');
  assert.equal(await request('rest/v1/rpc/chicken_sync_push', { token, data: {
    p_device: randomUUID(), p_batch: randomUUID(),
    p_changes: [{ kind: 'wallpaper', id: randomUUID(), base_version: 0, body: { sha256: hash } }],
  } }), true);
  await expectMessage(message => message.topic === topic && message.event === 'postgres_changes');
  const changes = await request('rest/v1/rpc/chicken_sync_pull', { token, data: { p_after: 0, p_limit: 10 } });
  assert.equal(changes.length, 1);
  assert.equal(changes[0].body.sha256, hash);
} finally {
  socket.close();
}
console.log('Email registration, two sessions, single-device logout, recovery, Storage and Realtime passed.');
