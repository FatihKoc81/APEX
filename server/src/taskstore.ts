// Görevler sunucu yeniden başlayınca kaybolmasın (sahip 2026-12-12: "Sunucu yeniden başladığı için görev kaydı silindi" diyip
// duruyor). Render'ın diski her deploy/uykuda silinir; SQLite yalnız çalışma kopyası. Her görev kalıcı depoya (R2) yazılır:
// tasks/<id>/input.json (emir + ekler, bir kez), tasks/<id>/state.json (durum, kontrol noktası, son olaylar), tasks/active.json
// (bitmemiş görevler). Açılışta bitmemiş görevler geri yüklenir ve kaldıkları turdan devam eder; bilinmeyen bir id istenince
// depodan okunur.
import { db } from "./db.js";
import { stateStore } from "./blobstore.js";
import { log, sanitizeError } from "./logger.js";

const ACTIVE = ["queued", "running", "paused"];
const MAX_EVENTS = 300;
const enabled = () => process.env.APEX_TASK_PERSIST !== "false";

const lastSaved = new Map<string, string>();   // id → updated_at|eventCount written last
const inputSaved = new Set<string>();
const pending = new Map<string, NodeJS.Timeout>();
let activeKey = "";
let chain: Promise<unknown> = Promise.resolve();
const serial = <T>(fn: () => Promise<T>) => { const p = chain.then(fn); chain = p.catch(() => {}); return p; };

function snapshot(id: string) {
  const row = db.prepare("SELECT * FROM tasks WHERE id=?").get(id) as any;
  if (!row) return null;
  const events = db.prepare("SELECT at,stage,provider,status,detail FROM events WHERE task_id=? ORDER BY id DESC LIMIT ?").all(id, MAX_EVENTS).reverse();
  return { row, events };
}

/** Görevin şu anki halini depoya yazar (değişmediyse yazmaz). */
export async function backupTask(id: string): Promise<boolean> {
  if (!enabled()) return false;
  const snap = snapshot(id);
  if (!snap) return false;
  const { instruction, ...state } = snap.row;
  const mark = `${state.updated_at}|${snap.events.length}|${state.status}`;
  if (lastSaved.get(id) === mark) return false;
  return serial(async () => {
    try {
      const store = stateStore();
      if (!inputSaved.has(id)) { await store.put(`tasks/${id}/input.json`, Buffer.from(String(instruction)), "application/json"); inputSaved.add(id); }
      await store.put(`tasks/${id}/state.json`, Buffer.from(JSON.stringify({ ...state, events: snap.events })), "application/json");
      lastSaved.set(id, mark);
      return true;
    } catch (e: any) { log.warn("taskstore.backup_failed", { taskId: id.slice(0, 8), error: sanitizeError(e?.message) }); return false; }
  });
}

/** Birkaç saniye içindeki değişiklikleri tek yazımda toplar. */
export function scheduleBackup(id: string, delayMs = Number(process.env.APEX_TASK_BACKUP_MS || 3000)) {
  if (!enabled() || process.env.NODE_ENV === "test") return;
  if (pending.has(id)) return;
  const t = setTimeout(() => { pending.delete(id); void backupTask(id).then(() => saveActiveList()); }, delayMs);
  t.unref?.();
  pending.set(id, t);
}

async function saveActiveList() {
  const ids = (db.prepare(`SELECT id FROM tasks WHERE status IN (${ACTIVE.map(() => "?").join(",")}) ORDER BY created_at`).all(...ACTIVE) as { id: string }[]).map(r => r.id);
  const key = ids.join(",");
  if (key === activeKey) return;
  await serial(async () => {
    try { await stateStore().put("tasks/active.json", Buffer.from(JSON.stringify(ids)), "application/json"); activeKey = key; }
    catch (e: any) { log.warn("taskstore.active_failed", { error: sanitizeError(e?.message) }); }
  });
}

/** Yerelde olmayan görevi depodan geri yükler. Yarıda kalan ("running") görev kuyruğa döner, işçi kaldığı turdan sürdürür. */
export async function restoreTask(id: string): Promise<boolean> {
  if (!enabled() || !/^[0-9a-f-]{36}$/.test(id)) return false;
  if (db.prepare("SELECT 1 FROM tasks WHERE id=?").get(id)) return true;
  try {
    const store = stateStore();
    const [stateRaw, inputRaw] = await Promise.all([store.get(`tasks/${id}/state.json`), store.get(`tasks/${id}/input.json`)]);
    if (!stateRaw || !inputRaw) return false;
    const s = JSON.parse(stateRaw.toString("utf8"));
    if (db.prepare("SELECT 1 FROM tasks WHERE id=?").get(id)) return true;
    const status = s.status === "running" ? "queued" : String(s.status || "queued");
    db.transaction(() => {
      db.prepare("INSERT INTO tasks(id,instruction,status,created_at,updated_at,step,result,error,paused,attempts) VALUES(?,?,?,?,?,?,?,?,?,?)")
        .run(id, inputRaw.toString("utf8"), status, s.created_at, new Date().toISOString(), Number(s.step || 0), s.result ?? null, s.error ?? null, Number(s.paused || 0), Number(s.attempts || 0));
      const ins = db.prepare("INSERT INTO events(task_id,at,stage,provider,status,detail) VALUES(?,?,?,?,?,?)");
      for (const e of Array.isArray(s.events) ? s.events : []) ins.run(id, e.at, e.stage, e.provider ?? null, e.status, e.detail ?? null);
      if (s.status === "running") ins.run(id, new Date().toISOString(), "restored", null, "running", `Sunucu yeniden başladı; görev kayıttan geri yüklendi, tur ${Number(s.step || 0) + 1}'den devam ediyor`);
    })();
    inputSaved.add(id);
    log.info("taskstore.restored", { taskId: id.slice(0, 8), status, step: Number(s.step || 0) });
    return true;
  } catch (e: any) { log.warn("taskstore.restore_failed", { taskId: id.slice(0, 8), error: sanitizeError(e?.message) }); return false; }
}

/** Açılışta: bitmemiş görevleri geri yükler. */
export async function restoreActiveTasks(): Promise<number> {
  if (!enabled()) return 0;
  try {
    const raw = await stateStore().get("tasks/active.json");
    const ids: string[] = raw ? JSON.parse(raw.toString("utf8")) : [];
    let n = 0;
    for (const id of ids) if (await restoreTask(id)) n++;
    activeKey = ids.join(",");
    if (n) log.info("taskstore.restored_active", { count: n });
    return n;
  } catch (e: any) { log.warn("taskstore.restore_active_failed", { error: sanitizeError(e?.message) }); return 0; }
}

/** Durum değişikliklerini (UPDATE tasks …) yakalamak için periyodik tarama. */
export function startTaskBackups(intervalMs = Number(process.env.APEX_TASK_SWEEP_MS || 10_000)) {
  if (!enabled()) return;
  const t = setInterval(() => {
    const rows = db.prepare("SELECT id FROM tasks WHERE updated_at > ?").all(new Date(Date.now() - 6 * 3600_000).toISOString()) as { id: string }[];
    void (async () => { for (const r of rows) await backupTask(r.id); await saveActiveList(); })();
  }, intervalMs);
  t.unref?.();
}

/** Testler için. */
export function _resetTaskStore() { lastSaved.clear(); inputSaved.clear(); activeKey = ""; for (const t of pending.values()) clearTimeout(t); pending.clear(); }
