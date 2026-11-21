import Database from "better-sqlite3";
import dotenv from "dotenv";
dotenv.config();

export const db = new Database(process.env.DATABASE_PATH || "./nexora.sqlite");
db.pragma("journal_mode = WAL");
db.exec(`
CREATE TABLE IF NOT EXISTS tasks (
 id TEXT PRIMARY KEY, instruction TEXT NOT NULL, status TEXT NOT NULL,
 created_at TEXT NOT NULL, updated_at TEXT NOT NULL, step INTEGER NOT NULL DEFAULT 0,
 result TEXT, error TEXT, paused INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS devices (
 id TEXT PRIMARY KEY, name TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE,
 created_at TEXT NOT NULL, revoked_at TEXT
);
CREATE TABLE IF NOT EXISTS studio_jobs (
 id TEXT PRIMARY KEY, mode TEXT NOT NULL, topic TEXT NOT NULL, duration_seconds INTEGER NOT NULL DEFAULT 60,
 status TEXT NOT NULL, title TEXT, script TEXT, render_id TEXT, video_url TEXT, publish_status TEXT NOT NULL DEFAULT 'pending',
 error TEXT, created_at TEXT NOT NULL, updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS studio_events (
 id INTEGER PRIMARY KEY AUTOINCREMENT, job_id TEXT NOT NULL, at TEXT NOT NULL,
 stage TEXT NOT NULL, status TEXT NOT NULL, detail TEXT
);
CREATE TABLE IF NOT EXISTS events (
 id INTEGER PRIMARY KEY AUTOINCREMENT, task_id TEXT NOT NULL, at TEXT NOT NULL,
 stage TEXT NOT NULL, provider TEXT, status TEXT NOT NULL, detail TEXT
);
`);
for (const column of [
 "ALTER TABLE studio_jobs ADD COLUMN aspect_ratio TEXT NOT NULL DEFAULT '9:16'",
 "ALTER TABLE studio_jobs ADD COLUMN platforms TEXT NOT NULL DEFAULT '[\\\"YouTube\\\",\\\"Instagram\\\",\\\"TikTok\\\"]'",
 "ALTER TABLE studio_jobs ADD COLUMN reference_uri TEXT"
]) { try { db.exec(column); } catch { /* Column already exists. */ } }
export function event(taskId:string, stage:string, status:string, detail:string, provider?:string) {
 db.prepare("INSERT INTO events(task_id,at,stage,provider,status,detail) VALUES(?,?,?,?,?,?)")
   .run(taskId,new Date().toISOString(),stage,provider||null,status,detail);
}
