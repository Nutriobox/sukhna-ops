// ---------------------------------------------------------------------------
// Sukhna Ops — eSSL/ZKTeco "ADMS / Cloud Push" receiver.
//
// The eSSL MB20 pushes each punch here (ZKTeco push protocol over HTTP). We
// forward each punch to Supabase apply_punch(biometric_id, punch_at), which
// TOGGLES the worker present/absent (and clears their allocation on punch-out).
// De-duplication is handled in the database by (biometric_id, punch_at).
//
// Node 18+ (global fetch). Env: SUPABASE_URL, SUPABASE_ANON_KEY, PORT, ALLOWED_SN.
// ---------------------------------------------------------------------------

const http = require("http");

const SUPABASE_URL = (process.env.SUPABASE_URL || "").replace(/\/+$/, "");
const SUPABASE_ANON_KEY = process.env.SUPABASE_ANON_KEY || "";
const PORT = parseInt(process.env.PORT || "8080", 10);
const ALLOWED_SN = (process.env.ALLOWED_SN || "").split(",").map((s) => s.trim()).filter(Boolean);
// The dedicated washroom machine's serial. Punches from it are stored as BREAK
// punches (record_break_punch), separate from attendance; every other serial
// toggles presence (apply_punch) as before.
const WASHROOM_SN = (process.env.WASHROOM_SN || "ADZV221360768").trim();

if (!SUPABASE_URL || !SUPABASE_ANON_KEY) { console.error("Set SUPABASE_URL and SUPABASE_ANON_KEY."); process.exit(1); }
function log(...a) { console.log(new Date().toISOString(), ...a); }

async function applyPunch(biometricId, punchAt) {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/apply_punch`, {
    method: "POST",
    headers: { apikey: SUPABASE_ANON_KEY, Authorization: `Bearer ${SUPABASE_ANON_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify({ p_biometric_id: biometricId, p_punch_at: punchAt }),
  });
  if (!res.ok) throw new Error(`apply_punch ${res.status}: ${await res.text()}`);
  return (await res.text()).replace(/"/g, "").trim(); // 'in' | 'out' | 'duplicate'
}

async function recordBreakPunch(biometricId, punchAt) {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/record_break_punch`, {
    method: "POST",
    headers: { apikey: SUPABASE_ANON_KEY, Authorization: `Bearer ${SUPABASE_ANON_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify({ p_biometric_id: biometricId, p_punch_at: punchAt }),
  });
  if (!res.ok) throw new Error(`record_break_punch ${res.status}: ${await res.text()}`);
  return (await res.text()).replace(/"/g, "").trim(); // 'ok' | 'duplicate'
}

function handshake(sn) {
  return [`GET OPTION FROM: ${sn}`, "ATTLOGStamp=None", "OPERLOGStamp=None", "ATTPHOTOStamp=None",
    "ErrorDelay=30", "Delay=10", "TransTimes=00:00;23:59", "TransInterval=1",
    "TransFlag=1111111111", "TimeZone=330", "Realtime=1", "Encrypt=0"].join("\n");
}

function readBody(req) {
  return new Promise((resolve) => { let d = ""; req.on("data", (c) => (d += c)); req.on("end", () => resolve(d)); });
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, "http://local");
  const path = url.pathname.replace(/\.aspx$/i, "");
  const sn = url.searchParams.get("SN") || "";
  const reply = (t) => { res.writeHead(200, { "Content-Type": "text/plain" }); res.end(t); };
  log("REQ", req.method, url.pathname, url.search);

  if (ALLOWED_SN.length && sn && !ALLOWED_SN.includes(sn)) { log("rejected SN:", sn); return reply("OK"); }
  if (req.method === "GET" && path === "/iclock/cdata") { return reply(handshake(sn)); }
  if (req.method === "GET" && path === "/iclock/getrequest") { return reply("OK"); }

  if (req.method === "POST" && path === "/iclock/cdata") {
    const table = (url.searchParams.get("table") || "").toUpperCase();
    const body = await readBody(req);
    if (table === "ATTLOG") {
      const rows = body.split("\n").map((l) => l.trim()).filter(Boolean);
      let ok = 0;
      for (const row of rows) {
        const f = row.split("\t");
        const pin = (f[0] || "").trim();
        // Device sends IST wall-clock time ("YYYY-MM-DD HH:MM:SS") with no zone.
        const raw = (f[1] || "").trim();
        const ts = raw ? raw.replace(" ", "T") + "+05:30" : "";
        if (!pin || !ts) continue;
        try {
          if (sn === WASHROOM_SN) {
            const r = await recordBreakPunch(pin, ts); ok++; log("break punch", pin, "@", ts, "->", r);
          } else {
            const state = await applyPunch(pin, ts); ok++; log("punch", pin, "@", ts, "->", state);
          }
        } catch (e) { log("punch failed for", pin, e.message); }
      }
      return reply(`OK: ${ok}`);
    }
    return reply("OK");
  }
  return reply("OK");
});
server.listen(PORT, () => log(`ADMS receiver listening on :${PORT}`));

// ---------------------------------------------------------------------------
// SavvyHRMS sync: every minute, read yesterday+today's punches from the HRMS
// API and push the set of workers whose latest punch is IN to sync_presence.
// Env: HRMS_URL, HRMS_USER, HRMS_PASS. An IN older than 16h counts as gone
// (forgotten punch-out). On any API error we skip, never wipe presence.
// ---------------------------------------------------------------------------
const HRMS_URL = process.env.HRMS_URL || "http://nutriobox.savvyhrms.com/PunchUtility/RestServiceImpel.svc/GetAllEmployeeListPunchDetails";
const HRMS_USER = process.env.HRMS_USER || "";
const HRMS_PASS = process.env.HRMS_PASS || "";
const SYNC_MS = 60_000;
const STALE_IN_MS = 16 * 3600_000;
const IST_MS = 330 * 60_000;

function istDate(offsetDays) { // dd/MM/yyyy in IST
  const d = new Date(Date.now() + IST_MS + offsetDays * 86400_000);
  const p = (n) => String(n).padStart(2, "0");
  return `${p(d.getUTCDate())}/${p(d.getUTCMonth() + 1)}/${d.getUTCFullYear()}`;
}

async function syncFromHrms() {
  const res = await fetch(HRMS_URL, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ UserName: HRMS_USER, Password: HRMS_PASS, fromDate: istDate(-1), ToDate: istDate(0) }),
  });
  if (!res.ok) throw new Error(`HRMS ${res.status}`);
  const rows = (await res.json())?.GetAllEmployeeListPunchDetailsResult?.EmployeeNutrioBox;
  if (!Array.isArray(rows)) throw new Error("HRMS: unexpected response");

  const latest = {}; // biometricId -> { at, mode }
  for (const r of rows) {
    const [dd, mm, yyyy] = (r.AttendanceDate || "").split("-");
    const at = Date.parse(`${yyyy}-${mm}-${dd}T${r.PunchTime}+05:30`);
    if (!r.BiometricId || isNaN(at)) continue;
    if (!latest[r.BiometricId] || at >= latest[r.BiometricId].at) latest[r.BiometricId] = { at, mode: r.Mode };
  }
  const now = Date.now();
  const ids = Object.keys(latest).filter((k) => latest[k].mode === "IN" && now - latest[k].at < STALE_IN_MS);

  const sb = await fetch(`${SUPABASE_URL}/rest/v1/rpc/sync_presence`, {
    method: "POST",
    headers: { apikey: SUPABASE_ANON_KEY, Authorization: `Bearer ${SUPABASE_ANON_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify({ p_ids: ids }),
  });
  if (!sb.ok) throw new Error(`sync_presence ${sb.status}: ${await sb.text()}`);
  log("hrms sync:", rows.length, "punches,", ids.length, "present");
}

if (HRMS_USER) {
  const tick = () => syncFromHrms().catch((e) => log("hrms sync failed:", e.message));
  tick();
  setInterval(tick, SYNC_MS);
} else {
  log("HRMS_USER not set; HRMS sync disabled.");
}
