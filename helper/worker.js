// VST's helper for "Send my result". It runs on Cloudflare Workers and puts a result from the app on GitHub, as an issue in
// VST007/vst-bench-phones, so that nobody needs a GitHub account for it.
//
// - The key for GitHub is only a secret in Cloudflare (GITHUB_KEY). It is never in this file, and never in an answer or a log.
// - It keeps nothing: no results, no IP addresses, no log. What it needs to know, it reads from the newest issues on GitHub.
// - /send makes the result public. /test checks everything in the same way, but never writes anything. Test builds only know /test.
// - The check code stops simple cheating, not an expert. VST still checks every result by hand.

const REPO = "VST007/vst-bench-phones";
const LABEL = "from the app";
const FIRST_LINE = "Sent from the app, not checked yet.";
const DAY = 24 * 60 * 60 * 1000;
const PER_APP = 10; // results a day for one app number
const PER_DAY = 100; // for everybody together. GitHub gives 100 issues at once, so not more than that
const LONGEST = 6000; // characters of a request. A real one has about 1,200

const number = (text) => (/^[1-9]\d{0,2}(,\d{3})*$|^0$/.test(text) ? Number(text.replaceAll(",", "")) : NaN);
const points = (text) => number(text) >= 1 && number(text) <= 20000;
const words = (text) => text.length <= 120;
const celsius = /^-?\d{1,2}\.\d °C$/;
const cores = /^\d\.\d → \d\.\d GHz$|^Hidden by this phone$|^Not shown, they didn't fit the points$|^Not measured$/;
const TESTS = { "CPU test": "cpu", "GPU test": "gpu", "CPU heat test, 20 minutes": "heat", "GPU heat test, 20 minutes": "gpu_heat" };

// Every line that the app can send, and what it has to look like.
const LINES = {
  Phone: words, Android: words, "System version": words, "Security patch": words, Chip: words,
  Memory: /^\d{1,3}\.\d GB$/,
  Test: (text) => text in TESTS,
  "One core": points, "All cores": points, Score: points, Peak: points,
  "Frames per second": /^\d{1,4}\.\d$/,
  "After 20 minutes": (text) => { const m = /^([\d,]+), keeps (\d{1,3})%$/.exec(text); return !!m && points(m[1]) && Number(m[2]) >= 1 && Number(m[2]) <= 100; },
  "Score per minute": /^\d{1,5}( \d{1,5}){17,20}$/,
  "Core speed, one core": /^\d\.\d( of \d\.\d)? GHz( \(\d{1,3}%\))?$|^Hidden by this phone$|^Not measured$/,
  "Big cores": cores, "Middle cores": cores, "Small cores": cores, "Core speed, all cores": cores, "Core speeds": cores,
  "Power mode": /^(Light|Normal|High performance)( \([A-Za-z ]{1,30}\))?$/,
  "Battery saver": /^(On|Off|Not known)$/,
  "Battery at the start": /^\d{1,3}%, -?\d{1,2}\.\d °C(, charging)?$/,
  "Battery at the end": celsius,
  "Heat warning from phone": /^[A-Z][a-z ]{2,12}( at \d{1,2}:\d\d)?$/,
  Case: /^(On|Off)$/,
  Place: /^(On a table|In the hand|In a holder|Somewhere else)$/,
  App: /^VST Bench \d{1,2}\.\d{1,2}\.\d{1,3}(, CPU test version \d{1,2})?$/,
  "App number": /^[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$/,
  "Check code": /^[0-9A-F]{4}-[0-9A-F]{4}$/,
};
const ALWAYS = ["Phone", "Android", "System version", "Security patch", "Chip", "Memory", "Test", "Power mode", "Battery saver", "App", "App number", "Check code"];
const NEEDS = {
  cpu: ["One core", "All cores", "Core speed, one core"], gpu: ["Score", "Frames per second"],
  heat: ["Peak", "After 20 minutes", "Score per minute", "Case", "Place"], gpu_heat: ["Peak", "After 20 minutes", "Score per minute", "Case", "Place"],
};

/** The same sum as Send.code in the app and ci/check_sent.py. */
async function checkCode(lines) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode("VST Bench\n" + lines.join("\n")));
  const text = [...new Uint8Array(hash).slice(0, 4)].map((b) => b.toString(16).padStart(2, "0")).join("").toUpperCase();
  return text.slice(0, 4) + "-" + text.slice(4);
}

/** The lines of a complete result as the app wrote it, or null. */
async function read(text) {
  if (typeof text !== "string" || /[^\P{C}\n]/u.test(text)) return null; // no control characters
  if (/[<>`@[\]]|:\/\/|www\./i.test(text)) return null; // nothing that GitHub would turn into a link or a mention
  const lines = text.split("\n");
  if (lines.length > 40) return null;
  const found = {};
  for (const line of lines) {
    const at = line.indexOf(": ");
    const name = line.slice(0, at);
    const value = line.slice(at + 2);
    if (at < 1 || !Object.hasOwn(LINES, name) || Object.hasOwn(found, name) || !value.trim()) return null;
    const rule = LINES[name];
    if (!(rule instanceof RegExp ? rule.test(value) : rule(value))) return null;
    found[name] = value;
  }
  if (lines.at(-1) !== `Check code: ${found["Check code"]}` || !lines[0].startsWith("Phone: ")) return null;
  if (![...ALWAYS, ...(NEEDS[TESTS[found.Test]] ?? [])].every((name) => Object.hasOwn(found, name))) return null;
  if (found.Peak && number(found["After 20 minutes"].split(", keeps")[0]) > number(found.Peak)) return null;
  return found["Check code"] === (await checkCode(lines.slice(0, -1))) ? found : null;
}

/** A Telegram or YouTube name: one short line without anything that GitHub would act on. */
const cleanName = (text) => (typeof text === "string" ? text.replace(/[^\p{L}\p{N} ._@-]/gu, " ").replace(/\s+/g, " ").trim().slice(0, 40) : "");

const answer = (status, body) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });

function github(env, path, body) {
  return fetch(`https://api.github.com/repos/${REPO}/${path}`, {
    method: body ? "POST" : "GET",
    headers: { Authorization: `Bearer ${env.GITHUB_KEY}`, Accept: "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "vst-bench-helper", "Cache-Control": "no-cache" },
    body: body && JSON.stringify(body),
  });
}

async function send(request, env, test) {
  if (Number(request.headers.get("Content-Length") ?? 0) > LONGEST) return answer(400, { ok: false, why: "too long" });
  const text = await request.text();
  if (text.length > LONGEST) return answer(400, { ok: false, why: "too long" });
  let sent;
  try { sent = JSON.parse(text); } catch { return answer(400, { ok: false, why: "not a result" }); }
  const result = await read(sent?.result);
  if (!result) return answer(400, { ok: false, why: "not a complete result" });

  // The newest issues say everything: was this result sent already, and how many came today?
  const list = await github(env, "issues?state=all&sort=created&direction=desc&per_page=100");
  if (!list.ok) return answer(502, { ok: false, why: `GitHub said ${list.status}` });
  const issues = (await list.json()).filter((issue) => !issue.pull_request);
  const code = `\nCheck code: ${result["Check code"]}`;
  const app = `\nApp number: ${result["App number"]}`;
  const same = issues.find((issue) => { const body = (issue.body ?? "").replaceAll("\r", ""); return body.includes(code) && body.includes(app); });
  if (same) return answer(200, { ok: true, twice: true, test, url: test ? "" : same.html_url });
  const today = issues.filter((issue) => (issue.body ?? "").startsWith(FIRST_LINE) && Date.now() - Date.parse(issue.created_at) < DAY);
  if (today.length >= PER_DAY || today.filter((issue) => issue.body.replaceAll("\r", "").includes(app)).length >= PER_APP) return answer(429, { ok: false, why: "enough for today" });

  if (test) return answer(200, { ok: true, test: true, url: "" });
  const name = cleanName(sent.contact);
  const made = await github(env, "issues", {
    title: `${result.Phone}, ${result.Test.split(",")[0]}`,
    body: `${FIRST_LINE}\n\n### Result\n\n\`\`\`text\n${sent.result}\n\`\`\`\n` + (name ? `\n### Telegram or YouTube name\n\n\`\`\`text\n${name}\n\`\`\`\n` : ""),
    labels: ["result", LABEL],
  });
  if (made.status !== 201) return answer(502, { ok: false, why: `GitHub said ${made.status}` });
  return answer(200, { ok: true, url: (await made.json()).html_url });
}

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (request.method === "GET" && path === "/") return new Response(`VST Bench helper. ${env.GITHUB_KEY ? "Ready." : "The key for GitHub is missing."}\n`);
    if (path !== "/send" && path !== "/test") return answer(404, { ok: false, why: "nothing here" });
    if (request.method !== "POST") return answer(405, { ok: false, why: "only from the app" });
    if (!env.GITHUB_KEY) return answer(500, { ok: false, why: "the key for GitHub is missing" });
    try { return await send(request, env, path === "/test"); } catch { return answer(502, { ok: false, why: "GitHub didn't answer" }); }
  },
};
