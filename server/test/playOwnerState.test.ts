import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, readFile, mkdir, rm, symlink, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { recoverOwnerState } from "../src/playOwnerState.js";

test("pending owner-only deletion survives a failed marker acknowledgement and leaves unrelated state", async ()=>{
  const cwd=await mkdtemp(join(tmpdir(),"apex-owner-test-"));
  let pending=false, fail=false;
  const store={ownerErasePending:async()=>pending,finishOwnerErase:async()=>{if(fail)throw Error("offline");pending=false;}};
  try {
    const p=await recoverOwnerState(cwd,store);
    const other=join(cwd,"another-account");
    await writeFile(other,"preserved");
    await writeFile(p.database,"owner");
    await mkdir(p.uploads);
    await symlink(other,join(p.uploads,"owner-link"));
    pending=true;fail=true;
    await assert.rejects(recoverOwnerState(cwd,store),/offline/);
    assert.equal(pending,true);
    await assert.rejects(readFile(p.database),{code:"ENOENT"});
    fail=false;await recoverOwnerState(cwd,store);
    assert.equal(pending,false);
    assert.equal(await readFile(other,"utf8"),"preserved");
  } finally {await rm(cwd,{recursive:true,force:true});}
});

test("previous dedicated defaults migrate without changing installed feature paths", async()=>{
  const cwd=await mkdtemp(join(tmpdir(),"apex-owner-test-"));
  try {
    await writeFile(join(cwd,"apex.sqlite"),"synthetic history");
    const p=await recoverOwnerState(cwd, {ownerErasePending:async()=>false,finishOwnerErase:async()=>{}}, join(cwd,"prior-uploads"));
    assert.equal(await readFile(p.database,"utf8"),"synthetic history");
    await assert.rejects(readFile(join(cwd,"apex.sqlite")),{code:"ENOENT"});
  } finally {await rm(cwd,{recursive:true,force:true});}
});

test("startup refuses symlinked namespace parent and root without acknowledging pending or touching targets",async()=>{
  const cwd=await mkdtemp(join(tmpdir(),"apex-owner-boundary-"));
  const foreign=await mkdtemp(join(tmpdir(),"apex-owner-foreign-"));
  const store={ownerErasePending:async()=>true,finishOwnerErase:async()=>{throw Error("must not acknowledge");}};
  try {
    const parent=join(cwd,".apex-play-state");
    const secret=join(foreign,"unrelated");
    await writeFile(secret,"preserve");
    await symlink(foreign,parent);
    await assert.rejects(recoverOwnerState(cwd,store),/state parent/);
    await rm(parent);await mkdir(parent);
    await symlink(foreign,join(parent,"owner-v1"));
    await assert.rejects(recoverOwnerState(cwd,store),/owner store/);
    assert.equal(await readFile(secret,"utf8"),"preserve");
  } finally {await rm(cwd,{recursive:true,force:true});await rm(foreign,{recursive:true,force:true});}
});
