import { createHash, createHmac, randomBytes, randomUUID, timingSafeEqual } from "node:crypto";
import app from "./index.js";
import adminPage from "./self-host-admin-page.mjs";
import loginPage from "./self-host-login-page.mjs";

// The site owner signs in with ADMIN_USER / ADMIN_PASSWORD and keeps the original library.
// GIST_PASSWORD is a long server-side secret that signs sessions; it is never typed in.
function adminName(env) {
  return (typeof env.ADMIN_USER === "string" && env.ADMIN_USER.trim() ? env.ADMIN_USER : "gist").trim().toLowerCase();
}
function adminPassword(env) {
  return typeof env.ADMIN_PASSWORD === "string" && env.ADMIN_PASSWORD ? env.ADMIN_PASSWORD : env.GIST_PASSWORD;
}
// Shared accounts. When the ACCOUNTS binding exists (the 手迹 Worker's "Accounts" entrypoint), people sign in with
// their 手迹 account and one sign-in covers every site on the domain. Its token arrives in the domain-wide cookie
// (browsers) or wrapped as "v3.<token>" in gist_session (the phone and tablet apps, which only know that cookie).
// Accounts made here before that keep working and are moved over the next time their owner signs in.
// Without the binding everything below falls back to Gist's own accounts.
const sharedCookie = "__Secure-kk";
const sharedDomain = "kkpcenluv.fun";
const tokenPattern = /^[0-9a-f]{64}$/;
const keyPattern = /^[0-9a-f]{64}$/;
const adminOwnerId = "gist-selfhost-owner";
const sessionCookie = "gist_session";
// Remember a signed-in device for one year. Changing a password signs that account out everywhere.
const sessionMaxAge = 60 * 60 * 24 * 365;
const usernamePattern = /^[a-z0-9_-]{2,32}$/;
const ownedTables = [
  "article_translations", "word_ai_enrichments", "saved_words", "saved_sentences",
  "articles", "ai_connections", "maimemo_connections", "baidu_translation_connections", "reading_daily", "word_reviews",
];

function safeEqual(a, b) {
  const left = createHash("sha256").update(a).digest();
  const right = createHash("sha256").update(b).digest();
  return timingSafeEqual(left, right);
}

function hashPassword(salt, password) {
  return createHash("sha256").update(`${salt}:${password}`).digest("base64url");
}

function generatePassword() {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
  return [...randomBytes(20)].map((byte) => alphabet[byte % alphabet.length]).join("");
}

function sessionToken(env, username, secret) {
  const mac = createHmac("sha256", env.GIST_PASSWORD).update(`gist-session-v2\n${username}\n${secret}`).digest("base64url");
  return `v2.${username}.${mac}`;
}

function readCookie(request, name) {
  const header = request.headers.get("Cookie") ?? "";
  for (const part of header.split(";")) {
    const [key, ...rest] = part.trim().split("=");
    if (key === name) return rest.join("=");
  }
  return null;
}

function shapeUser(row) {
  return row && { username: row.username, ownerId: row.owner_id, salt: row.password_salt, hash: row.password_hash, kkUid: row.kk_uid ?? null, kkName: row.kk_name ?? null, kkVer: row.kk_ver ?? null };
}

async function findUser(env, username) {
  if (!usernamePattern.test(username) || username === adminName(env)) return null;
  return env.DB.prepare("SELECT * FROM self_host_users WHERE username = ?")
    .bind(username).first().then(shapeUser);
}

// Once the owner changes their password on the site, it is kept (salted and hashed) in the database
// and replaces ADMIN_PASSWORD. Until then ADMIN_PASSWORD is the password.
async function adminCredential(env) {
  const row = await env.DB.prepare("SELECT value FROM self_host_settings WHERE key = 'admin_password'").first().catch(() => null);
  const [salt, hash] = typeof row?.value === "string" ? row.value.split(":") : [];
  return salt && hash ? { salt, hash } : null;
}

async function adminAccount(env) {
  const credential = await adminCredential(env);
  return { username: adminName(env), ownerId: adminOwnerId, isAdmin: true, secret: credential ? credential.hash : adminPassword(env) };
}

function userAccount(row) {
  return { username: row.username, ownerId: row.ownerId, isAdmin: false, secret: row.hash };
}

// Remembered for a minute per isolate, so opening a page does not ask once per request.
const remembered = new Map();
async function remember(key, load, keep = 60_000) {
  const known = remembered.get(key);
  if (known && known.till > Date.now()) return known.value;
  const value = await load();
  if (remembered.size > 1000) remembered.clear();
  if (value) remembered.set(key, { value, till: Date.now() + keep });
  else remembered.delete(key);
  return value;
}

// An account that moved to 手迹 stops accepting its old Gist password and sessions once the password changes there,
// or when the account is switched off or removed.
async function stillCurrent(env, row) {
  if (!row.kkUid || !env.ACCOUNTS) return true;
  const state = await remember(`state:${row.kkName}`, () => env.ACCOUNTS.state(row.kkName)).catch(() => undefined);
  if (state === undefined) return true; // the account service is briefly unreachable
  return Boolean(state && !state.off && state.uid === row.kkUid && state.ver === row.kkVer);
}

function sharedToken(request) {
  const wrapped = /^v3\.([0-9a-f]{64})$/.exec(readCookie(request, sessionCookie) ?? "")?.[1];
  const wide = readCookie(request, sharedCookie);
  return wrapped ?? (wide && tokenPattern.test(wide) ? wide : null);
}

// Who the token belongs to, and that person's Gist library. `pending` means: signed in, but new to Gist.
async function accountFromShared(env, token) {
  const me = await remember(`me:${token}`, () => env.ACCOUNTS.me(token));
  if (!me) return null;
  if (me.admin) return { ...await adminAccount(env), shared: token };
  const row = shapeUser(await env.DB.prepare("SELECT * FROM self_host_users WHERE kk_uid = ?").bind(me.uid).first());
  if (!row) return { username: me.show || me.name, pending: me, shared: token };
  if (!(row.kkVer >= me.ver)) await env.DB.prepare("UPDATE self_host_users SET kk_ver = ?, password_hash = ? WHERE kk_uid = ?").bind(me.ver, `moved:${randomUUID()}`, me.uid).run();
  return { ...userAccount(row), login: me.name, shared: token };
}

async function unclaimedAccounts(env) {
  return Boolean(await env.DB.prepare("SELECT 1 FROM self_host_users WHERE kk_uid IS NULL LIMIT 1").first());
}

async function startLibrary(env, me) {
  const name = me.show || me.name;
  const add = (username) => env.DB.prepare(
    "INSERT INTO self_host_users (username, owner_id, password_salt, password_hash, import_token, kk_uid, kk_name, kk_ver) VALUES (?, ?, '-', ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING RETURNING username",
  ).bind(username, `gist-user:${randomUUID()}`, `moved:${randomUUID()}`, randomBytes(32).toString("base64url"), me.uid, me.name, me.ver).first();
  // An old account may still hold the plain name; the display name then gets a short suffix.
  if (!await add(name.toLowerCase())) await add(`${name.toLowerCase()}-${me.uid.slice(0, 4)}`);
}

function linkAccount(env, row, me, keepPassword) {
  return env.DB.prepare(`UPDATE self_host_users SET kk_uid = ?, kk_name = ?, kk_ver = ?${keepPassword ? "" : ", password_hash = ?"} WHERE username = ? AND kk_uid IS NULL RETURNING username`)
    .bind(...[me.uid, me.name, me.ver, ...(keepPassword ? [] : [`moved:${randomUUID()}`]), row.username]).first();
}

async function accountFromSession(request, env) {
  const token = env.ACCOUNTS ? sharedToken(request) : null;
  if (token) {
    const account = await accountFromShared(env, token);
    if (account) return account;
  }
  const value = readCookie(request, sessionCookie);
  if (!value) return null;
  const match = /^v2\.([a-z0-9_-]{2,32})\.[A-Za-z0-9_-]+$/.exec(value);
  if (!match) return null;
  const row = match[1] === adminName(env) ? null : await findUser(env, match[1]);
  const account = match[1] === adminName(env) ? await adminAccount(env) : row && userAccount(row);
  if (!account || !safeEqual(Buffer.from(value), Buffer.from(sessionToken(env, account.username, account.secret)))) return null;
  return !row || await stillCurrent(env, row) ? account : null;
}

async function accountFromBasic(request, env) {
  const authorization = request.headers.get("Authorization") ?? "";
  const match = /^Basic ([A-Za-z0-9+/]+={0,2})$/i.exec(authorization);
  if (!match) return null;
  const decoded = Buffer.from(match[1], "base64").toString("utf8");
  const split = decoded.indexOf(":");
  if (split < 1) return null;
  return accountFromPassword(env, decoded.slice(0, split), decoded.slice(split + 1));
}

async function accountFromPassword(env, rawUsername, password) {
  const username = String(rawUsername ?? "").trim().toLowerCase();
  if (!username || typeof password !== "string" || !password) return null;
  if (username === adminName(env)) {
    const credential = await adminCredential(env);
    const valid = credential
      ? safeEqual(Buffer.from(hashPassword(credential.salt, password)), Buffer.from(credential.hash))
      : safeEqual(Buffer.from(password), Buffer.from(adminPassword(env)));
    return valid ? adminAccount(env) : null;
  }
  const row = await findUser(env, username);
  if (!row) return null;
  if (!safeEqual(Buffer.from(hashPassword(row.salt, password)), Buffer.from(row.hash)) || !await stillCurrent(env, row)) return null;
  return { ...userAccount(row), row };
}

const FAILURE_LIMIT = 10;
const FAILURE_WINDOW_MINUTES = 15;

function clientKey(request) {
  return `ip:${request.headers.get("CF-Connecting-IP") ?? "unknown"}`;
}

async function tooManyFailures(env, request) {
  const row = await env.DB.prepare(`SELECT count FROM login_failures WHERE key = ? AND window_start > datetime('now', '-${FAILURE_WINDOW_MINUTES} minutes')`)
    .bind(clientKey(request)).first().catch(() => null);
  return Boolean(row && row.count >= FAILURE_LIMIT);
}

async function recordFailure(env, request) {
  await env.DB.prepare(`INSERT INTO login_failures (key, count, window_start) VALUES (?, 1, datetime('now'))
    ON CONFLICT(key) DO UPDATE SET count = CASE WHEN window_start > datetime('now', '-${FAILURE_WINDOW_MINUTES} minutes') THEN count + 1 ELSE 1 END,
    window_start = CASE WHEN window_start > datetime('now', '-${FAILURE_WINDOW_MINUTES} minutes') THEN window_start ELSE datetime('now') END`)
    .bind(clientKey(request)).run().catch(() => undefined);
}

async function clearFailures(env, request) {
  await env.DB.prepare("DELETE FROM login_failures WHERE key = ?").bind(clientKey(request)).run().catch(() => undefined);
}

function privateResponse(body, status, headers) {
  const result = new Headers(headers);
  result.set("Cache-Control", "private, no-store");
  return new Response(body, { status, headers: result });
}

function jsonResponse(body, status = 200) {
  return privateResponse(JSON.stringify(body), status, { "Content-Type": "application/json; charset=utf-8" });
}

function ownerHeaders(headers, account) {
  for (const name of [...headers.keys()]) {
    if (name.startsWith("oai-authenticated-")) headers.delete(name);
  }
  headers.set("oai-authenticated-user-id", account.ownerId);
  headers.set("oai-authenticated-user-email", `${/^[\w.-]+$/.test(account.username) ? account.username : "reader"}@gist.local`);
  return headers;
}

// Import-only MCP connector for scheduled assistants such as ChatGPT.
// Each secret path grants exactly one ability: adding an article to that account's library.
// It cannot read, change or delete anything else.
const connectorPath = /^\/connector\/([A-Za-z0-9_-]{20,200})\/mcp\/?$/;
const mcpVersions = ["2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"];

async function connectorAccount(env, token) {
  if (typeof env.IMPORT_TOKEN === "string" && env.IMPORT_TOKEN.length >= 32 && safeEqual(Buffer.from(token), Buffer.from(env.IMPORT_TOKEN))) {
    return adminAccount(env);
  }
  const row = await env.DB.prepare("SELECT username, owner_id AS ownerId, password_hash AS hash FROM self_host_users WHERE import_token = ?").bind(token).first();
  return row ? userAccount(row) : null;
}

async function handleConnector(request, env, context, url, token) {
  const account = await connectorAccount(env, token);
  if (!account) return privateResponse("Not found", 404);
  if (request.method !== "POST") {
    return privateResponse("Method not allowed", 405, { Allow: "POST" });
  }
  const rpc = await request.json().catch(() => null);
  if (!rpc || typeof rpc !== "object" || Array.isArray(rpc)) {
    return jsonResponse({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "Parse error" } }, 400);
  }
  const reply = (result) => jsonResponse({ jsonrpc: "2.0", id: rpc.id ?? null, result });
  if (rpc.id === undefined || rpc.id === null) return privateResponse(null, 202);

  switch (rpc.method) {
    case "initialize": {
      const requested = rpc.params?.protocolVersion;
      return reply({
        protocolVersion: mcpVersions.includes(requested) ? requested : mcpVersions[0],
        capabilities: { tools: { listChanged: false } },
        serverInfo: { name: "gist-daily-import", title: "Gist 每日文章导入", version: "1.1.0" },
        instructions: (account.ownerId === adminOwnerId
          ? "Use import_daily_article to add 5 different English articles a day to Gist's shared daily list, one call per article; readers then choose which ones to read. Stop when the result is list_full_today. "
          : "Use import_daily_article to save one English article per day to Gist. ") + "title = the original headline exactly as published; content = the article body only (no captions, photo credits, related links, newsletter prompts or ads), copied verbatim with a blank line between paragraphs and subheadings on their own lines; publisher = the publication name; publishedDate = the original publication date (YYYY-MM-DD); sourceUrl = the canonical https link without tracking parameters. If the result is already_imported_today, stop. If it is duplicate_article, choose a different article.",
      });
    }
    case "ping":
      return reply({});
    case "tools/list":
    case "tools/call": {
      const headers = ownerHeaders(new Headers({ "Content-Type": "application/json", Origin: url.origin }), account);
      const inner = new Request(new URL("/mcp", url.origin), { method: "POST", headers, body: JSON.stringify(rpc) });
      const response = await app.fetch(inner, env, context);
      return privateResponse(response.body, response.status, { "Content-Type": "application/json" });
    }
    default:
      return jsonResponse({ jsonrpc: "2.0", id: rpc.id, error: { code: -32601, message: "Method not found" } });
  }
}

async function newCredentials(env, password = generatePassword()) {
  const salt = randomBytes(16).toString("base64url");
  return { password, salt, hash: hashPassword(salt, password) };
}

async function handleAdminApi(request, env) {
  const body = await request.json().catch(() => null);
  const action = body?.action;
  const username = typeof body?.username === "string" ? body.username.trim().toLowerCase() : "";

  if (action === "list") {
    const { results } = await env.DB.prepare("SELECT username, created_at AS createdAt, kk_uid IS NOT NULL AS shared FROM self_host_users ORDER BY created_at, username").all();
    return jsonResponse({ users: results });
  }
  if (action !== "delete" && !usernamePattern.test(username)) return jsonResponse({ error: "用户名只能用小写字母、数字、- 和 _，2–32 位" }, 400);
  if (username === adminName(env)) return jsonResponse({ error: "这个用户名是你自己的，不能使用" }, 400);

  if (action === "create") {
    if (env.ACCOUNTS && await env.ACCOUNTS.state(username)) return jsonResponse({ error: "手迹里已经有这个账号了，让他直接用它登录 Gist" }, 409);
    // New accounts start with the username as the password; the friend changes it in Settings after signing in.
    const { password, salt, hash } = await newCredentials(env, username);
    const importToken = randomBytes(32).toString("base64url");
    const ownerId = `gist-user:${randomUUID()}`;
    const inserted = await env.DB.prepare(
      "INSERT INTO self_host_users (username, owner_id, password_salt, password_hash, import_token) VALUES (?, ?, ?, ?, ?) ON CONFLICT(username) DO NOTHING RETURNING username",
    ).bind(username, ownerId, salt, hash, importToken).first();
    if (!inserted) return jsonResponse({ error: "这个用户名已经有人用了" }, 409);
    return jsonResponse({ username, password, importToken }, 201);
  }
  if (action === "reset") {
    if ((await findUser(env, username))?.kkUid) return jsonResponse({ error: `这个账号和手迹是同一个，密码在 shouji.${sharedDomain}/admin 里换` }, 409);
    const { password, salt, hash } = await newCredentials(env);
    const updated = await env.DB.prepare("UPDATE self_host_users SET password_salt = ?, password_hash = ? WHERE username = ? RETURNING import_token AS importToken")
      .bind(salt, hash, username).first();
    if (!updated) return jsonResponse({ error: "没有找到这个账号" }, 404);
    return jsonResponse({ username, password, importToken: updated.importToken });
  }
  if (action === "delete") {
    const row = await env.DB.prepare("SELECT owner_id AS ownerId FROM self_host_users WHERE username = ?").bind(username).first();
    if (!row) return jsonResponse({ error: "没有找到这个账号" }, 404);
    await env.DB.batch([
      ...ownedTables.map((table) => env.DB.prepare(`DELETE FROM ${table} WHERE owner_id = ?`).bind(row.ownerId)),
      env.DB.prepare("DELETE FROM self_host_users WHERE username = ?").bind(username),
    ]);
    return jsonResponse({ ok: true });
  }
  return jsonResponse({ error: "未知操作" }, 400);
}

async function handlePasswordChange(request, env, account, url) {
  if (await tooManyFailures(env, request)) return jsonResponse({ error: "尝试次数太多，请 15 分钟后再试" }, 429);
  const body = await request.json().catch(() => null);
  if (account.shared) {
    if (account.isAdmin) return jsonResponse({ error: "管理员的密码和手迹是同一个，在 Cloudflare 里改" }, 403);
    if (!keyPattern.test(body?.currentKey ?? "") || !keyPattern.test(body?.nextKey ?? "")) return jsonResponse({ error: "这个版本太旧了，请更新 App，或者在网页里改密码" }, 400);
    const wrapped = wrapsToken(request);
    const made = await env.ACCOUNTS.password({ token: account.shared, old: body.currentKey, key: body.nextKey, app: wrapped });
    if (made.error) return jsonResponse({ error: made.error === "原来的密码不对" ? "当前密码不正确" : made.error }, made.status === 401 ? 403 : made.status);
    remembered.clear();
    await env.DB.prepare("UPDATE self_host_users SET kk_ver = ?, password_hash = ? WHERE kk_uid = ?").bind(made.ver, `moved:${randomUUID()}`, made.uid).run();
    return withCookies(jsonResponse({ ok: true }), sharedCookies(made.token, url, wrapped));
  }
  const current = typeof body?.current === "string" ? body.current : "";
  const next = typeof body?.next === "string" ? body.next : "";
  if (!account.isAdmin && (await findUser(env, account.username))?.kkUid) return jsonResponse({ error: "这个账号和手迹是同一个了，请重新登录后再改密码" }, 409);
  if (!await accountFromPassword(env, account.username, current)) {
    await recordFailure(env, request);
    return jsonResponse({ error: "当前密码不正确" }, 403);
  }
  if (next.length < 8 || next.length > 128) return jsonResponse({ error: "新密码至少 8 位" }, 400);
  if (next === current) return jsonResponse({ error: "新密码和当前密码一样" }, 400);
  const salt = randomBytes(16).toString("base64url");
  const hash = hashPassword(salt, next);
  if (account.isAdmin) {
    await env.DB.prepare("INSERT INTO self_host_settings (key, value) VALUES ('admin_password', ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value").bind(`${salt}:${hash}`).run();
  } else {
    await env.DB.prepare("UPDATE self_host_users SET password_salt = ?, password_hash = ? WHERE username = ? AND kk_uid IS NULL").bind(salt, hash, account.username).run();
  }
  await clearFailures(env, request);
  // Other devices are signed out (their sessions were signed with the old password); this one stays signed in.
  const response = jsonResponse({ ok: true });
  response.headers.append("Set-Cookie", sessionCookieValue(env, { ...account, secret: hash }, url));
  return response;
}

function sessionCookieValue(env, account, url) {
  const secure = url.protocol === "https:" ? "; Secure" : "";
  return `${sessionCookie}=${sessionToken(env, account.username, account.secret)}; Path=/; Max-Age=${sessionMaxAge}; HttpOnly; SameSite=Lax${secure}`;
}

function wrapsToken(request) {
  return (readCookie(request, sessionCookie) ?? "").startsWith("v3.") || /^GistApp\//.test(request.headers.get("User-Agent") ?? "");
}

function sharedCookies(token, url, wrapped) {
  const secure = url.protocol === "https:" ? "; Secure" : "";
  const rest = `Path=/; Max-Age=${sessionMaxAge}; HttpOnly; SameSite=Lax${secure}`;
  if (wrapped) return [`${sessionCookie}=v3.${token}; ${rest}`];
  const domain = url.hostname === sharedDomain || url.hostname.endsWith(`.${sharedDomain}`) ? `Domain=${sharedDomain}; ` : "";
  return [`${sharedCookie}=${token}; ${domain}Path=/; Max-Age=${sessionMaxAge}; HttpOnly; SameSite=Lax; Secure`, `${sessionCookie}=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax${secure}`];
}

function clearedCookies(url) {
  const secure = url.protocol === "https:" ? "; Secure" : "";
  const domain = url.hostname.endsWith(`.${sharedDomain}`) ? `Domain=${sharedDomain}; ` : "";
  return [`${sessionCookie}=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax${secure}`, `${sharedCookie}=; ${domain}Path=/; Max-Age=0; HttpOnly; SameSite=Lax; Secure`];
}

function withCookies(response, cookies) {
  for (const cookie of cookies) response.headers.append("Set-Cookie", cookie);
  return response;
}

// The sign-in page and the apps talk to this. Passwords for shared accounts are stretched on the device
// and arrive as `key`; the plain password is sent only to check an account that was made on Gist itself.
//   in     sign in with a shared account
//   join   make a shared account; the invite code is all it takes
//   old    sign in with an account made here; moves it over when its name is free
//   renew  the same, for passwords too weak to move: sets a new one on the way
//   link   signed in with a shared account, attach the library of an older Gist account
//   start  signed in with a shared account, begin with an empty library
async function handleSignIn(request, env, url, body, account) {
  const app = wrapsToken(request);
  const { act, name = "", key = "", pass = "", newKey = "", code = "" } = body ?? {};
  if ([act, name, key, pass, newKey, code].some((value) => typeof value !== "string" || value.length > 200)) return jsonResponse({ error: "请求不对" }, 400);
  const enter = async (made) => {
    const pending = !made.admin && (await accountFromShared(env, made.token))?.pending;
    if (pending) {
      if (!await unclaimedAccounts(env)) await startLibrary(env, pending);
      else if (app) return jsonResponse({ error: `第一次用这个账号，先在浏览器打开 ${url.host} 登录一次` }, 409);
      else return withCookies(jsonResponse({ step: "first", name: pending.show || pending.name }), sharedCookies(made.token, url, false));
    }
    return withCookies(jsonResponse({ ok: true }), sharedCookies(made.token, url, app));
  };

  if (act === "in") {
    const made = await env.ACCOUNTS.login({ name, key, pass, app, ip: request.headers.get("CF-Connecting-IP") ?? undefined });
    if (made.error) return jsonResponse({ error: made.status === 401 ? "账号或密码不对" : made.error }, made.status);
    return enter(made);
  }
  if (act === "join") {
    // The name may belong to someone whose older Gist account has not moved over yet.
    const taken = await findUser(env, name.normalize("NFKC").trim().toLowerCase());
    if (taken && !taken.kkUid) return jsonResponse({ error: "这个账号名有人用了。如果是你以前的 Gist 账号，直接登录就行" }, 409);
    const made = await env.ACCOUNTS.register({ name, key, code, app, ip: request.headers.get("CF-Connecting-IP") ?? undefined });
    if (made.error) return jsonResponse({ error: made.error }, made.status);
    const { pending } = await accountFromShared(env, made.token);
    if (pending) await startLibrary(env, pending);
    return withCookies(jsonResponse({ ok: true }), sharedCookies(made.token, url, app));
  }
  if (act === "start") {
    if (!account?.pending) return jsonResponse({ ok: true });
    await startLibrary(env, account.pending);
    return jsonResponse({ ok: true });
  }

  if (await tooManyFailures(env, request)) return jsonResponse({ error: "登录失败次数太多，请 15 分钟后再试" }, 429);
  const wrong = async () => { await recordFailure(env, request); await new Promise((resolve) => setTimeout(resolve, 700)); return jsonResponse({ error: "账号或密码不对" }, 401); };
  // The owner's name here differs from the one on 手迹; the shared password works with either.
  if (act === "old" && name.trim().toLowerCase() === adminName(env)) {
    const made = await env.ACCOUNTS.login({ name: "admin", pass, app, ip: request.headers.get("CF-Connecting-IP") ?? undefined });
    if (!made.error) return enter(made);
  }
  const legacy = await accountFromPassword(env, name, pass);
  if (!legacy) return wrong();
  await clearFailures(env, request);

  if (act === "link") {
    if (!account?.pending) return jsonResponse({ error: "请先登录" }, 401);
    if (legacy.isAdmin || legacy.row.kkUid) return jsonResponse({ error: "这个账号已经接到别的账号上了" }, 409);
    if (!await linkAccount(env, legacy.row, account.pending, false)) return jsonResponse({ error: "这个账号已经接到别的账号上了" }, 409);
    return jsonResponse({ ok: true });
  }
  if (!["old", "renew"].includes(act)) return jsonResponse({ error: "请求不对" }, 400);

  if (!legacy.isAdmin && !legacy.row.kkUid) {
    const free = legacy.username.length <= 24 && !await env.ACCOUNTS.state(legacy.username);
    const weak = pass.length < 8 || pass.toLowerCase() === legacy.username;
    if (free && weak && act === "old" && !app) return jsonResponse({ step: "renew" });
    const strong = act === "renew" ? newKey : weak ? "" : key;
    if (free && keyPattern.test(strong)) {
      const made = await env.ACCOUNTS.adopt({ name: legacy.username, key: strong, app });
      if (!made.error) {
        await linkAccount(env, legacy.row, { uid: made.uid, name: legacy.username, ver: made.ver }, act === "old");
        return withCookies(jsonResponse({ ok: true }), sharedCookies(made.token, url, app));
      }
    }
  }
  return withCookies(jsonResponse({ ok: true }), [sessionCookieValue(env, legacy, url)]);
}

function withSession(response, env, account, url, viaBasic) {
  if (viaBasic) response.headers.append("Set-Cookie", sessionCookieValue(env, account, url));
  return response;
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (ch) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[ch]);
}

function safeNext(value) {
  if (typeof value !== "string" || !value.startsWith("/") || value.startsWith("//") || value.startsWith("/\\")) return "/";
  if (value === "/login" || value.startsWith("/login?") || value.startsWith("/logout")) return "/";
  return value.slice(0, 500);
}

function themeOf(request) {
  return /(?:^|;\s*)gist_theme=light(?:;|$)/.test(request.headers.get("cookie") || "") ? "light" : "dark";
}

function loginResponse({ next = "/", username = "", error = "", theme = "dark", shared = false, first = "" }, status = 200) {
  const nonce = randomBytes(16).toString("base64");
  const html = loginPage
    .replaceAll("{{NONCE}}", nonce)
    .replace("{{SHARED}}", shared ? "1" : "")
    .replace("{{FIRST}}", () => escapeHtml(first))
    .replace("{{THEME}}", theme === "light" ? "light" : "dark")
    .replace("{{NEXT}}", escapeHtml(next))
    .replace("{{USERNAME}}", escapeHtml(username))
    .replace("{{ERROR}}", escapeHtml(error))
    .replace("{{USER_FOCUS}}", username ? "" : "autofocus")
    .replace("{{PASS_FOCUS}}", username ? "autofocus" : "");
  return privateResponse(html, status, {
    "Content-Type": "text/html; charset=utf-8",
    "X-Frame-Options": "DENY",
    "Content-Security-Policy": `default-src 'none'; script-src 'nonce-${nonce}'; connect-src 'self'; style-src 'unsafe-inline'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'`,
  });
}

function redirect(location, cookie) {
  const headers = new Headers({ Location: location, "Cache-Control": "private, no-store" });
  if (cookie) headers.append("Set-Cookie", cookie);
  return new Response(null, { status: 303, headers });
}

function isCrossSiteWrite(request, url) {
  const origin = request.headers.get("Origin");
  const fetchSite = request.headers.get("Sec-Fetch-Site");
  return (origin && origin !== url.origin) || fetchSite === "cross-site" || fetchSite === "same-site";
}

function wantsPage(request) {
  if (!["GET", "HEAD"].includes(request.method)) return false;
  return request.headers.get("Sec-Fetch-Mode") === "navigate" || (request.headers.get("Accept") ?? "").includes("text/html");
}

export default {
  async fetch(request, env, context) {
    const url = new URL(request.url);
    const loopback = ["127.0.0.1", "localhost", "[::1]"].includes(url.hostname);
    if (url.protocol === "http:" && !loopback) {
      url.protocol = "https:";
      return Response.redirect(url, 308);
    }
    if (typeof env.GIST_PASSWORD !== "string" || env.GIST_PASSWORD.length < 24) {
      return privateResponse("Gist is waiting for its server password to be configured.", 503);
    }
    const connector = connectorPath.exec(url.pathname);
    if (connector) return handleConnector(request, env, context, url, connector[1]);

    let account = await accountFromSession(request, env);
    const viaBasic = !account;
    if (!account && request.headers.has("Authorization")) {
      if (await tooManyFailures(env, request)) return jsonResponse({ error: "登录失败次数太多，请 15 分钟后再试" }, 429);
      account = await accountFromBasic(request, env);
      if (!account) await recordFailure(env, request);
    }

    if (url.pathname === "/logout") {
      if (account?.shared) { remembered.delete(`me:${account.shared}`); await env.ACCOUNTS.out(account.shared).catch(() => undefined); }
      return withCookies(redirect("/login"), clearedCookies(url));
    }
    if (url.pathname === "/login") {
      if (request.method === "POST") {
        if (isCrossSiteWrite(request, url)) return privateResponse("Cross-origin writes are not allowed.", 403);
        const form = await request.formData().catch(() => null);
        // The apps send the stretched password first, and the plain one only if that is not a shared account.
        if (env.ACCOUNTS && form?.get("key")) {
          const field = (name) => String(form.get(name) ?? "");
          const answer = await handleSignIn(request, env, url, { act: field("act") || "in", name: field("username"), key: field("key"), pass: field("password"), code: field("code") }, account);
          return answer.status === 200 ? withCookies(redirect("/"), answer.headers.getSetCookie()) : answer;
        }
        const next = safeNext(form?.get("next"));
        const username = String(form?.get("username") ?? "").trim().slice(0, 64);
        if (await tooManyFailures(env, request)) return loginResponse({ next, username, error: "登录失败次数太多，请 15 分钟后再试", theme: themeOf(request) }, 429);
        const signedIn = await accountFromPassword(env, username, form?.get("password"));
        if (!signedIn) {
          await recordFailure(env, request);
          await new Promise((resolve) => setTimeout(resolve, 700));
          return loginResponse({ next, username, error: "账号或密码不对", theme: themeOf(request) }, 401);
        }
        await clearFailures(env, request);
        return redirect(next, sessionCookieValue(env, signedIn, url));
      }
      const page = { next: safeNext(url.searchParams.get("next")), theme: themeOf(request), shared: Boolean(env.ACCOUNTS) };
      if (account?.pending && await unclaimedAccounts(env)) return loginResponse({ ...page, first: account.username });
      if (account?.pending) await startLibrary(env, account.pending);
      if (account) return redirect(page.next);
      return loginResponse(page);
    }
    if (url.pathname === "/login/api" && request.method === "POST" && env.ACCOUNTS) {
      if (isCrossSiteWrite(request, url)) return privateResponse("Cross-origin writes are not allowed.", 403);
      return handleSignIn(request, env, url, await request.json().catch(() => null), account);
    }
    if (account?.pending) {
      // Signed in on another site and opening Gist for the first time.
      if (await unclaimedAccounts(env)) {
        if (wantsPage(request)) return redirect(`/login?next=${encodeURIComponent(url.pathname + url.search)}`);
        return jsonResponse({ error: "请先登录" }, 401);
      }
      await startLibrary(env, account.pending);
      account = await accountFromShared(env, account.shared);
    }

    if (!account) {
      if (wantsPage(request)) return redirect(`/login?next=${encodeURIComponent(url.pathname + url.search)}`);
      return jsonResponse({ error: "请先登录" }, 401);
    }
    if (!["GET", "HEAD", "OPTIONS"].includes(request.method) && isCrossSiteWrite(request, url)) {
      return privateResponse("Cross-origin writes are not allowed.", 403);
    }

    if (url.pathname === "/account" && request.method === "GET") {
      return withSession(jsonResponse({ username: account.username, isAdmin: account.isAdmin, shared: Boolean(account.shared), login: account.login, fixedPassword: Boolean(account.shared && account.isAdmin) }), env, account, url, viaBasic);
    }
    if (url.pathname === "/account/password" && request.method === "POST") {
      return handlePasswordChange(request, env, account, url);
    }

    if (url.pathname === "/admin" || url.pathname.startsWith("/admin/")) {
      if (!account.isAdmin) return privateResponse("Not found", 404);
      if (url.pathname === "/admin/api" && request.method === "POST") {
        return withSession(await handleAdminApi(request, env), env, account, url, viaBasic);
      }
      if (url.pathname === "/admin" && request.method === "GET") {
        return withSession(privateResponse(adminPage, 200, { "Content-Type": "text/html; charset=utf-8" }), env, account, url, viaBasic);
      }
      return privateResponse("Not found", 404);
    }

    const headers = new Headers(request.headers);
    headers.delete("Authorization");
    const otherCookies = (request.headers.get("Cookie") ?? "")
      .split(";")
      .map((part) => part.trim())
      .filter((part) => part && !part.startsWith(`${sessionCookie}=`) && !part.startsWith(`${sharedCookie}=`));
    if (otherCookies.length) headers.set("Cookie", otherCookies.join("; "));
    else headers.delete("Cookie");
    ownerHeaders(headers, account);

    const response = await app.fetch(new Request(request, { headers }), env, context);
    const result = new Response(response.body, response);
    result.headers.set("Cache-Control", "private, no-store");
    return withSession(result, env, account, url, viaBasic);
  },
};
