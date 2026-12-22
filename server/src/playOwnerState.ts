import { mkdir, rm, lstat, rename, readdir } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { firestorePlayStoreFromEnv, type PlayStore } from "./playStore.js";

export type OwnerEraseStore = Required<Pick<PlayStore, "ownerErasePending" | "finishOwnerErase">>;

async function missing(path: string) {
  try { return await lstat(path); } catch (e) { if ((e as NodeJS.ErrnoException).code === "ENOENT") return null; throw e; }
}
/** Only call migration on the dedicated, previously default-configured Play container,
 * never the legacy installation or on a service sharing its temp filesystem. */
export async function recoverOwnerState(cwd: string, store: OwnerEraseStore, existingUploads?: string) {
  const parent = resolve(cwd, ".apex-play-state"), root = join(parent, "owner-v1");
  await mkdir(parent, {recursive:true, mode:0o700});
  const parentStat=await lstat(parent);
  if (!parentStat.isDirectory() || parentStat.isSymbolicLink()) throw Error("Play state parent is not a private directory");
  const stat=await missing(root);
  if(stat && (!stat.isDirectory() || stat.isSymbolicLink())) throw Error("Play owner store is not a private directory");
  await mkdir(root,{recursive:true,mode:0o700});
  const paths={database:join(root,"owner.sqlite"), blobs:join(root,"blobs"), uploads:join(root,"uploads"), scratch:join(root,"scratch")};
  if(existingUploads!==undefined) {
    // Preserve the deployed owner's pre-namespace data before the first startup of
    // this revision. Rename known default locations only; never overwrite a target.
    const dataDir=await missing(join(cwd,"data"));
    if(dataDir && (!dataDir.isDirectory() || dataDir.isSymbolicLink()))throw Error("Unexpected Play data directory");
    const oldDbs=await Promise.all(["nexora.sqlite","apex.sqlite"].map(async p=>({file:join(cwd,p),info:await missing(join(cwd,p))})));
    if(oldDbs.every(x=>x.info))throw Error("Multiple unclassified Play databases");
    const oldDb=oldDbs.find(x=>x.info);
    const source=oldDb?.file ?? oldDbs.find(x=>x.file===join(cwd,"apex.sqlite"))!.file;
    const legacy: [string,string,boolean][]=[
      [source+"-wal",paths.database+"-wal",false],[source+"-shm",paths.database+"-shm",false],
      [source+"-journal",paths.database+"-journal",false],[source,paths.database,false],
      [join(cwd,"data","filmlib"),paths.blobs,true],[existingUploads,paths.uploads,true],
    ];
    const priorTemp=(await readdir(tmpdir())).filter(x=>/^apex-art-[a-f0-9]{16}\.zip$/.test(x));
    if(priorTemp.length)await mkdir(paths.scratch,{mode:0o700,recursive:true});
    for(const file of priorTemp)legacy.push([join(tmpdir(),file),join(paths.scratch,file),false]);
    for(const [from,to,isDir] of legacy) {
      const before=await missing(from);
      if(!before)continue;
      if(before.isSymbolicLink() || (isDir?!before.isDirectory():!before.isFile()) || await missing(to))throw Error("Unexpected Play owner migration source or destination");
      await rename(from,to);
    }
  }
  if(await store.ownerErasePending()) {
    await rm(root,{recursive:true,force:true});
    await store.finishOwnerErase();
    await mkdir(root,{recursive:true,mode:0o700});
  }
  return paths;
}

let enabled=false;
let quiescing=false;

export function playOwnerEraseEnabled() { return enabled; }
export function playOwnerQuiescing() { return quiescing; }
export function holdPlayOwner() { if(quiescing)return false; quiescing=true; return true; }
export function releasePlayOwner() { quiescing=false; }
let rebootQueued=false;
export function restartPlayOwnerAfterDeletion() {
  if(rebootQueued)return;
  rebootQueued=true;
  setTimeout(()=>process.exit(75), 100).unref();
}

export async function prepareOwnerState() {
  if(process.env.APEX_AUTH_MODE!=="google-play" || process.env.APEX_PLAY_STORAGE!=="firestore")return;
  // Account data on external/shared stores is outside this lifecycle. Refuse this configuration.
  if(["R2_ACCOUNT_ID","R2_ACCESS_KEY_ID","R2_SECRET_ACCESS_KEY","R2_BUCKET","DATABASE_PATH","FILMLIB_DIR","DUB_UPLOAD_DIR"]
      .some(k=>Boolean(process.env[k]?.trim())))throw Error("APEX Play owner state must use dedicated local storage");
  const store=firestorePlayStoreFromEnv();
  if(!store.ownerErasePending || !store.finishOwnerErase)throw Error("APEX Play owner erase marker unavailable");
  const paths=await recoverOwnerState(process.cwd(), {
    ownerErasePending:store.ownerErasePending, finishOwnerErase:store.finishOwnerErase
  }, join(tmpdir(),"apex-dub-uploads"));
  await mkdir(paths.scratch,{recursive:true,mode:0o700});
  process.env.DATABASE_PATH=paths.database;
  process.env.FILMLIB_DIR=paths.blobs;
  process.env.DUB_UPLOAD_DIR=paths.uploads;
  process.env.APEX_PLAY_OWNER_SCRATCH=paths.scratch;
  enabled=true;
}
