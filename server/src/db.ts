import Database from "better-sqlite3";
import { existsSync } from "node:fs";
import dotenv from "dotenv";
import { log, sanitizeError } from "./logger.js";
dotenv.config();

// Default file was nexora.sqlite before the APEX rename; keep using it if it exists.
function databasePath() {
  if (process.env.DATABASE_PATH?.trim()) return process.env.DATABASE_PATH.trim();
  return existsSync("./nexora.sqlite") ? "./nexora.sqlite" : "./apex.sqlite";
}

export const db = new Database(databasePath());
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
CREATE TABLE IF NOT EXISTS events (
 id INTEGER PRIMARY KEY AUTOINCREMENT, task_id TEXT NOT NULL, at TEXT NOT NULL,
 stage TEXT NOT NULL, provider TEXT, status TEXT NOT NULL, detail TEXT
);
`);
// Idempotent migration: bounded retry counter for the task worker.
const taskColumns = db.prepare("PRAGMA table_info(tasks)").all() as { name: string }[];
if (!taskColumns.some(c => c.name === "attempts")) db.exec("ALTER TABLE tasks ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0");

export function event(taskId:string, stage:string, status:string, detail:string, provider?:string) {
 db.prepare("INSERT INTO events(task_id,at,stage,provider,status,detail) VALUES(?,?,?,?,?,?)")
   .run(taskId,new Date().toISOString(),stage,provider||null,status,detail);
 // Task progress in the Render logs too (2026-11-27: a task ran 3 turns and nothing showed why it wrote nothing).
 // Event details are status lines and sanitized errors, never message content; cut short anyway.
 log.info("task.event",{taskId:taskId.slice(0,8),stage,status,provider:provider||undefined,detail:sanitizeError(detail,300)});
}
