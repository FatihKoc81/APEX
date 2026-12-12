import { test } from "node:test";
import assert from "node:assert/strict";
process.env.DATABASE_PATH = ":memory:";
const { db } = await import("../src/db.js");
const { _setBlobStore } = await import("../src/blobstore.js");
const ts = await import("../src/taskstore.js");
const { createTask, getTask } = await import("../src/worker.js");

class MemStore { kind = "disk" as const; m = new Map<string, Buffer>();
  async get(k: string) { return this.m.get(k) ?? null; }
  async put(k: string, b: Buffer) { this.m.set(k, b); } }

test("a task survives a server restart and resumes from its checkpoint", async () => {
  const mem = new MemStore(); _setBlobStore(mem as any); ts._resetTaskStore();
  const id = createTask("ARENA'da tank oyununu güncelle", [], [{ name: "a.zip", mimeType: "application/zip", data: "UEs=" }]);
  db.prepare("UPDATE tasks SET status='running',step=2,result=? WHERE id=?").run(JSON.stringify({ notes: "tur 2 notu", transcript: ["T1", "T2"] }), id);
  assert.equal(await ts.backupTask(id), true);
  assert.equal(await ts.backupTask(id), false, "unchanged state is not written again");
  db.prepare("DELETE FROM events WHERE task_id=?").run(id); db.prepare("DELETE FROM tasks WHERE id=?").run(id);   // "restart": disk wiped
  assert.equal(getTask(id), null);
  ts._resetTaskStore();
  assert.equal(await ts.restoreTask(id), true);
  const t = getTask(id) as any;
  assert.equal(t.status, "queued");
  assert.equal(t.step, 2);
  assert.equal(t.workingNotes, "tur 2 notu");
  assert.match(JSON.parse(t.instruction).instruction, /tank oyununu/);
  assert.equal(JSON.parse(t.instruction).uploads[0].name, "a.zip");
  assert.ok(t.events.some((e: any) => e.stage === "restored"));
  assert.ok(t.events.some((e: any) => e.stage === "queued"));
  _setBlobStore(undefined);
});

test("restoreActiveTasks brings back every unfinished task at start", async () => {
  const mem = new MemStore(); _setBlobStore(mem as any); ts._resetTaskStore();
  const a = createTask("birinci emir"), b = createTask("ikinci emir");
  db.prepare("UPDATE tasks SET status='completed' WHERE id=?").run(b);
  await ts.backupTask(a); await ts.backupTask(b);
  mem.m.set("tasks/active.json", Buffer.from(JSON.stringify([a])));
  db.exec("DELETE FROM events; DELETE FROM tasks;");
  ts._resetTaskStore();
  assert.equal(await ts.restoreActiveTasks(), 1);
  assert.equal((getTask(a) as any).status, "queued");
  assert.equal(getTask(b), null);
  assert.equal(await ts.restoreTask(b), true, "a finished task is read on demand");
  assert.equal((getTask(b) as any).status, "completed");
  assert.equal(await ts.restoreTask("../etc"), false);
  _setBlobStore(undefined);
});
