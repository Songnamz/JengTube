/**
 * JengTube error-report Worker (Cloudflare Workers, free plan).
 *
 * The app POSTs each new Error log entry to https://jengtube.songnam.xyz/api/report.
 * This Worker files it as a GitHub issue in env.REPO, grouping repeats of the same error
 * into one issue (as comments) so you see each problem once, with a count.
 *
 * Settings (Worker → Settings → Variables and Secrets):
 *   REPO          plain text  e.g. "Songnamz/JengTube"
 *   GITHUB_TOKEN  secret      fine-grained token: only that repo, Issues = Read and write
 *
 * Only the newest release is listened to: reports from older versions are answered "ok" (so the
 * app doesn't keep retrying) and dropped, because their problems may be fixed already.
 *
 * The token never leaves Cloudflare; the app contains no secret.
 */

const LABEL = "error-report";
const MAX_BODY = 64 * 1024;
const MAX_COMMENTS_PER_ISSUE = 50; // after this, repeats are only counted in the title
const PER_IP_PER_HOUR = 40;
const NEW_ISSUES_PER_DAY = 40;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname !== "/api/report") return text("Not found", 404);
    if (request.method !== "POST") return text("JengTube error reports: POST only", 405);
    if (request.headers.get("X-JengTube-Report") !== "1") return text("Forbidden", 403);
    if (!env.REPO || !env.GITHUB_TOKEN) return text("Worker not configured", 500);

    const raw = await request.text();
    if (raw.length > MAX_BODY) return text("Too large", 413);
    let r;
    try { r = JSON.parse(raw); } catch { return text("Bad JSON", 400); }
    if (typeof r !== "object" || typeof r.stage !== "string" || typeof r.message !== "string") {
      return text("Bad report", 400);
    }

    const latest = await latestVersion(env.REPO);
    const version = Number(r.versionCode) || 0;
    if (version < latest) return json({ ok: true, ignored: `version ${version} is older than ${latest}` });

    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    if (!(await allow(`ip:${ip}`, PER_IP_PER_HOUR, 3600))) return text("Slow down", 429);

    const sig = await signature(r);
    const gh = github(env);
    try {
      const existing = await findOpenIssue(gh, env.REPO, sig);
      if (existing) {
        const count = (parseCount(existing.title) || 1) + 1;
        await gh("PATCH", `/repos/${env.REPO}/issues/${existing.number}`, {
          title: withCount(existing.title, count),
        });
        if (existing.comments < MAX_COMMENTS_PER_ISSUE) {
          await gh("POST", `/repos/${env.REPO}/issues/${existing.number}/comments`, { body: details(r, false) });
        }
        return json({ ok: true, issue: existing.number, repeat: count });
      }
      if (!(await allow("new-issues", NEW_ISSUES_PER_DAY, 86400))) return text("Daily limit reached", 429);
      const created = await gh("POST", `/repos/${env.REPO}/issues`, {
        title: titleOf(r),
        body: `${details(r, true)}\n\n<!-- sig:${sig} -->`,
        labels: [LABEL],
      });
      return json({ ok: true, issue: created.number });
    } catch (e) {
      return text(`GitHub error: ${e.message}`, 502);
    }
  },
};

// ---------- Versions ----------

/** Used when GitHub can't be asked. Versions before this one are always ignored. */
const OLDEST_ACCEPTED = 91;

/** The newest release's versionCode, from the file the app's updater reads (kept for 5 minutes). */
async function latestVersion(repo) {
  try {
    const res = await fetch(`https://github.com/${repo}/releases/latest/download/update.json`, {
      headers: { "User-Agent": "jengtube-report-worker" },
      cf: { cacheEverything: true, cacheTtlByStatus: { "200-299": 300, "300-599": 0 } },
    });
    if (!res.ok) return OLDEST_ACCEPTED;
    return Math.max(OLDEST_ACCEPTED, Number((await res.json()).versionCode) || 0);
  } catch {
    return OLDEST_ACCEPTED;
  }
}

// ---------- GitHub ----------

function github(env) {
  return async (method, path, body) => {
    const res = await fetch(`https://api.github.com${path}`, {
      method,
      headers: {
        Authorization: `Bearer ${env.GITHUB_TOKEN}`,
        Accept: "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "jengtube-report-worker",
        ...(body ? { "Content-Type": "application/json" } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    if (!res.ok) throw new Error(`${res.status} ${(await res.text()).slice(0, 200)}`);
    return res.status === 204 ? null : res.json();
  };
}

async function findOpenIssue(gh, repo, sig) {
  const marker = `<!-- sig:${sig} -->`;
  for (let page = 1; page <= 3; page++) {
    const issues = await gh("GET", `/repos/${repo}/issues?state=open&labels=${LABEL}&per_page=100&page=${page}`);
    const hit = issues.find((i) => (i.body || "").includes(marker));
    if (hit) return hit;
    if (issues.length < 100) return null;
  }
  return null;
}

// ---------- Grouping ----------

/** Same error = same stage, same message shape and same top app frames. */
async function signature(r) {
  const message = normalize(firstLine(r.message));
  const frames = String(r.stackTrace || "")
    .split("\n")
    .map((l) => l.trim())
    .filter((l) => l.startsWith("at "))
    .filter((l, i, all) => l.includes("xyz.jeng") || i < 2 || !all.some((x) => x.includes("xyz.jeng")))
    .slice(0, 4)
    .map((l) => l.replace(/:\d+\)/g, ")"));
  const data = new TextEncoder().encode([r.stage, message, ...frames].join("|"));
  const hash = await crypto.subtle.digest("SHA-256", data);
  return [...new Uint8Array(hash)].slice(0, 6).map((b) => b.toString(16).padStart(2, "0")).join("");
}

function normalize(s) {
  return s
    .replace(/https?:\/\/\S+/g, "<url>")
    .replace(/"[^"]*"|'[^']*'/g, "<str>")
    .replace(/\b[0-9a-f]{8,}\b/gi, "<hex>")
    .replace(/[A-Za-z0-9_-]{11}(?=\b)/g, (m) => (/\d/.test(m) && /[A-Za-z]/.test(m) ? "<id>" : m))
    .replace(/\d+/g, "<n>");
}

// ---------- Text ----------

function titleOf(r) {
  const t = `[${r.stage}] ${firstLine(r.message)}`.replace(/\s+/g, " ").trim();
  return t.length > 110 ? t.slice(0, 107) + "…" : t;
}

function parseCount(title) {
  const m = / · ×(\d+)$/.exec(title);
  return m ? parseInt(m[1], 10) : null;
}

function withCount(title, n) {
  return title.replace(/ · ×\d+$/, "") + ` · ×${n}`;
}

function details(r, first) {
  const s = (v, n = 300) => String(v ?? "").slice(0, n).replace(/[|\n\r]/g, " ");
  const rows = [
    ["Time", s(r.time)],
    ["App", `${s(r.appVersion, 40)} (${s(r.versionCode, 20)})`],
    ["Android", `${s(r.android, 20)} (SDK ${s(r.sdk, 5)})`],
    ["Device", s(r.device, 80)],
    ["Language", s(r.language, 20)],
    ["Install", s(r.installId, 8)],
    ["Video", r.videoUrl ? s(r.videoUrl, 200) : "–"],
  ];
  const table = "| | |\n|---|---|\n" + rows.map(([k, v]) => `| ${k} | ${v} |`).join("\n");
  const fence = (v) => "```text\n" + String(v ?? "").replace(/```/g, "ʼʼʼ").slice(0, 30000) + "\n```";
  return [
    first ? "Automatic error report from the JengTube app." : "Happened again:",
    "",
    table,
    "",
    "**Message**",
    fence(r.message),
    r.stackTrace ? "<details><summary>Stack trace / log</summary>\n\n" + fence(r.stackTrace) + "\n</details>" : "",
  ].join("\n");
}

function firstLine(s) {
  return String(s || "").split("\n")[0].slice(0, 300);
}

// ---------- Helpers ----------

/** Rough rate limit with the Cache API (per data center; good enough to stop floods). */
async function allow(key, limit, ttlSeconds) {
  const cache = caches.default;
  const req = new Request(`https://ratelimit.jengtube.invalid/${encodeURIComponent(key)}`);
  const hit = await cache.match(req);
  const n = hit ? parseInt(await hit.text(), 10) || 0 : 0;
  if (n >= limit) return false;
  await cache.put(req, new Response(String(n + 1), { headers: { "Cache-Control": `max-age=${ttlSeconds}` } }));
  return true;
}

function text(body, status = 200) {
  return new Response(body, { status, headers: { "Content-Type": "text/plain; charset=utf-8" } });
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), { status, headers: { "Content-Type": "application/json" } });
}
