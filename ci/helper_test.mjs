// Runs the real helper against a pretend GitHub: node ci/helper_test.mjs
// With --serve it answers on port 8787 instead, for the emulated phone. Its GitHub then only exists in memory.
import assert from "node:assert/strict";
import { readFileSync, writeFileSync, mkdtempSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
const here = new URL(".", import.meta.url).pathname;
const copy = join(mkdtempSync(join(tmpdir(), "helper-")), "worker.mjs");
writeFileSync(copy, readFileSync(here + "../helper/worker.js", "utf8") + "\nexport { checkCode, cleanName };\n"); // on Cloudflare it only exports its one entry
const { default: worker, checkCode, cleanName } = await import(copy);

let issues = [], calls = [], down = null;
const real = globalThis.fetch;
globalThis.fetch = async (url, options = {}) => {
  if (!String(url).startsWith("https://api.github.com/")) return real(url, options);
  calls.push([options.method, String(url)]);
  assert.equal(options.headers.Authorization, "Bearer KEY");
  assert.ok(String(url).startsWith("https://api.github.com/repos/VST007/vst-bench-phones/issues"));
  if (down) { if (down === "gone") throw new Error("no answer"); return new Response("{}", { status: down }); }
  if (options.method === "GET") return Response.json(issues.slice(0, 100));
  const n = issues.length + 100;
  const issue = { ...JSON.parse(options.body), html_url: `https://github.com/VST007/vst-bench-phones/issues/${n}`, created_at: new Date().toISOString() };
  issues.unshift(issue);
  return Response.json(issue, { status: 201 });
};
const env = { GITHUB_KEY: "KEY" };

if (process.argv.includes("--serve")) {
  createServer(async (q, a) => {
    const parts = []; for await (const p of q) parts.push(p);
    const mode = q.url.split("/")[1]; // /limit/send, /broken/send: how the app shows what goes wrong
    if (mode === "limit") return a.writeHead(429, { "Content-Type": "application/json" }).end('{"ok":false}');
    if (mode === "broken") return a.writeHead(502, { "Content-Type": "application/json" }).end('{"ok":false}');
    const body = Buffer.concat(parts);
    const r = await worker.fetch(new Request("http://helper" + q.url, { method: q.method, body: body.length ? body : undefined }), env);
    const text = await r.text();
    console.log("HELPER", q.method, q.url, r.status, text.trim(), "| public now:", issues.length, body.toString().slice(0, 1500));
    a.writeHead(r.status, { "Content-Type": "application/json" }).end(text);
  }).listen(8787, "0.0.0.0", () => console.log("helper ready"));
} else {
  const post = async (path, body, e = env) => {
    const r = await worker.fetch(new Request("https://helper.test" + path, { method: "POST", body: typeof body === "string" ? body : JSON.stringify(body) }), e);
    return [r.status, await r.json()];
  };
  const files = Object.fromEntries(["heat", "cpu", "gpu"].map((n) => [n, readFileSync(`${here}sent/${n}.txt`, "utf8").trim()]));
  /** With another line, and the right check code for it: what an expert could make. */
  const change = async (text, from, to) => { const l = text.replace(from, to).split("\n").slice(0, -1); assert.notEqual(l.join("\n"), text.split("\n").slice(0, -1).join("\n")); return [...l, "Check code: " + (await checkCode(l))].join("\n"); };

  // A test never writes, a real one does, and never twice.
  for (const text of Object.values(files)) {
    calls = [];
    assert.deepEqual(await post("/test", { result: text }), [200, { ok: true, test: true, url: "" }]);
    assert.ok(calls.every(([m]) => m === "GET") && issues.length === 0);
  }
  const [status, first] = await post("/send", { result: files.heat, contact: "@some.one" });
  assert.equal(status, 200); assert.equal(first.url, "https://github.com/VST007/vst-bench-phones/issues/100"); assert.equal(issues.length, 1);
  assert.ok(issues[0].body.startsWith("Sent from the app, not checked yet.\n") && issues[0].body.includes(files.heat) && issues[0].body.includes("```text\n@some.one\n```"));
  assert.equal(issues[0].title, "Samsung S26 Ultra (SM-S948B), CPU heat test"); assert.deepEqual(issues[0].labels, ["result", "from the app"]);
  assert.deepEqual(await post("/send", { result: files.heat }), [200, { ok: true, twice: true, test: false, url: first.url }]);
  issues[0].body = issues[0].body.replaceAll("\n", "\r\n"); // edited on github.com
  assert.equal((await post("/send", { result: files.heat }))[1].twice, true); assert.equal(issues.length, 1);

  // What isn't a complete result with the right check code never gets to GitHub.
  calls = [];
  const bad = {
    "a changed number": files.heat.replace("1,084", "1,094"), "no check code": files.cpu.split("\n").slice(0, -1).join("\n"), "nothing": "", "from 0.9.9": readFileSync(here + "sent/0.9.9-issue-3.txt", "utf8").trim(),
    "a short heat test": await change(files.heat, "20 minutes\nPeak", "5 minutes\nPeak"), "a missing line": await change(files.heat, /\nPlace: .*/, ""), "an unknown line": await change(files.cpu, "\nChip", "\nHello: you\nChip"),
    "a link": await change(files.cpu, /Phone: .*/, "Phone: see https://example.org"), "a mention": await change(files.cpu, /Phone: .*/, "Phone: @someone"), "the end of the text block": await change(files.cpu, /Phone: .*/, "Phone: ``` x"),
    "too many points": await change(files.cpu, /One core: .*/, "One core: 99,999"), "after over peak": await change(files.heat, "After 20 minutes: 559", "After 20 minutes: 1,559"), "a line twice": await change(files.cpu, "\nChip", "\nAndroid: 17\nChip"),
    "a wrong app number": await change(files.cpu, /App number: .*/, "App number: 1"), "no mode": await change(files.cpu, /Power mode: .*/, "Power mode: Not sure"), "an odd name": await change(files.cpu, "\nChip", "\n__proto__: 1\nChip"),
    "a right-to-left mark": await change(files.cpu, /Phone: .*/, "Phone: a\u202Eb"),
  };
  for (const [what, result] of Object.entries(bad)) assert.equal((await post("/send", { result }))[0], 400, what);
  for (const body of ["", "x", "null", "[]", '{"result":5}', "x".repeat(6001)]) assert.equal((await post("/send", body))[0], 400, body.slice(0, 9));
  assert.equal(calls.length, 0);
  assert.equal(cleanName("  <b>`Ana`</b>\n[x](http://a.b) "), "b Ana b x http a.b"); assert.equal(cleanName("Велиан_1"), "Велиан_1"); assert.equal(cleanName(null), ""); assert.equal(cleanName("a".repeat(90)).length, 40);

  // The limits, and old issues that don't count.
  const made = async (n, app, age = 0) => ({ body: `Sent from the app, not checked yet.\n\nApp number: ${app}\nCheck code: 0000-00${String(n).padStart(2, "0")}`, created_at: new Date(Date.now() - age).toISOString(), html_url: "" });
  const mine = /App number: (.*)/.exec(files.cpu)[1];
  issues = await Promise.all([...Array(9)].map((_, i) => made(i, mine))); assert.equal((await post("/test", { result: files.cpu }))[0], 200);
  issues = await Promise.all([...Array(10)].map((_, i) => made(i, mine))); assert.equal((await post("/send", { result: files.cpu }))[0], 429);
  issues = await Promise.all([...Array(10)].map((_, i) => made(i, mine, 25 * 3600e3))); assert.equal((await post("/test", { result: files.cpu }))[0], 200);
  issues = await Promise.all([...Array(100)].map((_, i) => made(i, "AAAA-" + (2000 + i)))); assert.equal((await post("/send", { result: files.cpu }))[0], 429); assert.equal(issues.length, 100);

  // GitHub is down, or the key is wrong or missing: says so, and never shows the key.
  issues = [];
  for (down of [401, 500, "gone"]) { const [s, a] = await post("/send", { result: files.cpu }); assert.equal(s, 502); assert.ok(!JSON.stringify(a).includes("KEY")); }
  down = null;
  assert.equal((await post("/send", { result: files.cpu }, {}))[0], 500);
  const get = (path) => worker.fetch(new Request("https://helper.test" + path), env);
  assert.equal(await (await get("/")).text(), "VST Bench helper. Ready.\n"); assert.equal((await get("/send")).status, 405); assert.equal((await get("/x")).status, 404);
  console.log("the helper: ok");
}
