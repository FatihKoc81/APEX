import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import Database from "better-sqlite3";
import { GoogleAuth } from "google-auth-library";

export type Purpose = "signin" | "delete";
export type Provider = "deepseek" | "kimi";
export type Principal = { sub: string; owner: boolean; displayName?: string };
export type Session = Principal & { expires: number };
export type PlayReport = {id:string; account:string; text:string; at:number};
const REPORT_LIMIT = 80;
const REPORT_TTL = 30 * 86_400;
const activeReports = (reports:PlayReport[], now:number) => reports.filter(r=>r.at > now - REPORT_TTL);
export interface PlayStore {
  issue(nonceHash: string, expires: number, purpose: Purpose, now: number): Promise<void>;
  signIn(nonceHash: string, now: number, hash: string, session: Session): Promise<boolean>;
  find(hash: string, now: number): Promise<Session | null>;
  logout(hash: string): Promise<void>;
  providers(sub: string): Promise<Provider[]>;
  setProvider(sessionHash: string, sub: string, id: Provider, value: string | null, now: number): Promise<boolean>;
  provider(sub: string, id: Provider): Promise<string | null>;
  deleteAccount(nonceHash: string, sub: string, now: number, eraseOwner?: boolean): Promise<boolean>;
  submitReport?(row:PlayReport, sid?:string): Promise<boolean>;
  purgeReports?(now:number, account?:string): Promise<void>;
  ownerErasePending?(): Promise<boolean>;
  finishOwnerErase?(): Promise<void>;
  close(): void;
}

export function sqlitePlayStore(path: string): PlayStore {
  const db = new Database(path);
  db.pragma("journal_mode = WAL");
  db.exec(`
    CREATE TABLE IF NOT EXISTS play_challenges (hash TEXT PRIMARY KEY, expires INTEGER NOT NULL, purpose TEXT NOT NULL DEFAULT 'signin');
    CREATE TABLE IF NOT EXISTS play_sessions (hash TEXT PRIMARY KEY, sub TEXT NOT NULL, owner_claim INTEGER NOT NULL, expires INTEGER NOT NULL, display_name TEXT);
    CREATE TABLE IF NOT EXISTS play_content_reports (id TEXT PRIMARY KEY, account TEXT NOT NULL, text TEXT NOT NULL, at INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS play_provider_keys (sub TEXT NOT NULL, provider TEXT NOT NULL, sealed TEXT NOT NULL, PRIMARY KEY(sub,provider));
  `);
  const cols = (t: string) => (db.pragma("table_info("+t+")") as {name:string}[]).map(x=>x.name);
  if (!cols("play_sessions").includes("display_name")) db.exec("ALTER TABLE play_sessions ADD COLUMN display_name TEXT");
  if (!cols("play_challenges").includes("purpose")) db.exec("ALTER TABLE play_challenges ADD COLUMN purpose TEXT NOT NULL DEFAULT 'signin'");
  const consume = (nonce: string, now: number, purpose: Purpose) => db.prepare("DELETE FROM play_challenges WHERE hash=? AND expires>? AND purpose=?").run(nonce,now,purpose).changes === 1;
  const find = (hash: string, now: number) => {
    const r = db.prepare("SELECT sub,owner_claim,display_name,expires FROM play_sessions WHERE hash=? AND expires>?").get(hash,now) as {sub:string; owner_claim:number; display_name:string|null; expires:number}|undefined;
    return r ? { sub:r.sub, owner:r.owner_claim===1, displayName:r.display_name??undefined, expires:r.expires } : null;
  };
  return {
    async issue(hash,expires,purpose,now){ db.prepare("DELETE FROM play_challenges WHERE expires<=?").run(now); db.prepare("INSERT INTO play_challenges(hash,expires,purpose) VALUES(?,?,?)").run(hash,expires,purpose); },
    async signIn(nonce,now,hash,s){ return db.transaction(()=>{
      if(!consume(nonce,now,"signin"))return false;
      db.prepare("DELETE FROM play_sessions WHERE expires<=?").run(now);
      db.prepare("INSERT INTO play_sessions(hash,sub,owner_claim,expires,display_name) VALUES(?,?,?,?,?)").run(hash,s.sub,s.owner?1:0,s.expires,s.displayName??null);
      return true;
    })(); },
    async find(hash,now){ return find(hash,now); },
    async logout(hash){ db.prepare("DELETE FROM play_sessions WHERE hash=?").run(hash); },
    async providers(sub){ return db.prepare("SELECT provider FROM play_provider_keys WHERE sub=?").all(sub).map(r=>(r as {provider:Provider}).provider); },
    async setProvider(hash,sub,id,value,now){ return db.transaction(()=>{
      if(find(hash,now)?.sub!==sub) return false;
      if(value===null)db.prepare("DELETE FROM play_provider_keys WHERE sub=? AND provider=?").run(sub,id);
      else db.prepare("INSERT INTO play_provider_keys(sub,provider,sealed) VALUES(?,?,?) ON CONFLICT(sub,provider) DO UPDATE SET sealed=excluded.sealed").run(sub,id,value);
      return true;
    })(); },
    async provider(sub,id){ return (db.prepare("SELECT sealed FROM play_provider_keys WHERE sub=? AND provider=?").get(sub,id) as {sealed:string}|undefined)?.sealed??null; },
    async submitReport(row,sid){ return db.transaction(()=>{
      if(sid && accountKey(find(sid,row.at)?.sub ?? "") !== row.account)return false;
      db.prepare("DELETE FROM play_content_reports WHERE at<=?").run(row.at-REPORT_TTL);
      if(db.prepare("SELECT id FROM play_content_reports WHERE id=?").get(row.id))return true;
      if((db.prepare("SELECT COUNT(*) AS n FROM play_content_reports").get() as {n:number}).n>=REPORT_LIMIT)return false;
      db.prepare("INSERT INTO play_content_reports(id,account,text,at) VALUES (?,?,?,?)").run(row.id,row.account,row.text,row.at);
      return true;
    })(); },
    async purgeReports(now,account){db.prepare("DELETE FROM play_content_reports WHERE at<=? OR account=?").run(now-REPORT_TTL,account??"");},
    async deleteAccount(nonce,sub,now){ return db.transaction(()=>{
      if(!consume(nonce,now,"delete"))return false;
      db.prepare("DELETE FROM play_provider_keys WHERE sub=?").run(sub);
      db.prepare("DELETE FROM play_sessions WHERE sub=?").run(sub);
      db.prepare("DELETE FROM play_content_reports WHERE account=?").run(accountKey(sub));
      return true;
    })(); },
    close(){ db.close(); },
  };
}

export interface StoreTransaction {
  get<T>(path: string): Promise<T | null>;
  set(path: string, data: object): void;
  remove(path: string): void;
}
export interface FirestoreTransport {
  get<T>(path: string): Promise<T | null>;
  transaction<T>(fn: (tx: StoreTransaction) => Promise<T>): Promise<T>;
  purgeExpiredChallenges?(now:number): Promise<void>;
}
type ExceptionShape = { status?:string };
type FireDoc = { name?:string; updateTime?:string; fields?: { payload?: { stringValue?:string } } };
type Write = { update?: {name:string;fields:object}; delete?: string; currentDocument?:{updateTime:string} };
class FirestoreFailure extends Error {
  constructor(readonly status: number, readonly reason?: string) { super("APEX Play account store unavailable"); }
}

export function restFirestore(options: { project: string; accessToken: () => Promise<string>; fetch?: typeof globalThis.fetch }): FirestoreTransport {
  if (!/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(options.project)) throw Error("Invalid Firestore project ID");
  const db = "projects/" + options.project + "/databases/(default)";
  const base = "https://firestore.googleapis.com/v1/" + db + "/documents";
  const path = (p: string) => {
    if ((p !== "apexPlayMaintenance/owner-erase-v1" && p !== "apexPlayModeration/content-reports-v1") && !/^apexPlay(?:Challenges|Accounts|Sessions)\/[0-9a-f]{64}$/.test(p)) throw Error("Invalid APEX Play storage document");
    return p;
  };
  async function request<T>(suffix: string, method="GET", data?: object): Promise<T|null> {
    const token = await options.accessToken();
    if(!token)throw Error("APEX Play storage auth unavailable");
    const response = await (options.fetch??globalThis.fetch)(base+suffix,{ method, redirect:"error", signal:AbortSignal.timeout(12_000),
      headers:{Authorization:"Bearer "+token,"Content-Type":"application/json"}, ...(data && {body:JSON.stringify(data)}) });
    if(response.status===404&&method==="GET")return null;
    if(!response.ok){
      const detail = await response.json().catch(()=>null) as {error?:ExceptionShape}|null;
      throw new FirestoreFailure(response.status,detail?.error?.status);
    }
    return await response.json() as T;
  }
  async function get<T>(p: string, tx?: string) {
    const d=await request<FireDoc>("/"+path(p)+(tx?"?"+new URLSearchParams({transaction:tx}):""));
    if(d===null)return null;
    const json=d.fields?.payload?.stringValue;
    if(typeof json!=="string")throw Error("Invalid APEX Play storage document");
    return JSON.parse(json) as T;
  }
  return {get, async purgeExpiredChallenges(now){
    const list=await request<Array<{document?:FireDoc}>>(":runQuery","POST",{structuredQuery:{
      from:[{collectionId:"apexPlayChallenges"}],
      where:{fieldFilter:{field:{fieldPath:"expires"},op:"LESS_THAN_OR_EQUAL",value:{integerValue:String(now)}}},
      limit:30
    }});
    const writes=(list??[]).flatMap(({document:d})=>{ if(!d?.name||!d.updateTime)return [];
      const prefix=db+"/documents/";if(!d.name.startsWith(prefix))return [];
      const p=d.name.slice(prefix.length);
      if(!/^apexPlayChallenges\/[0-9a-f]{64}$/.test(p))return [];
      return [{delete:d.name,currentDocument:{updateTime:d.updateTime}}];
    });
    if(writes.length)await request(":commit","POST",{writes});
  }, async transaction<T>(fn: (tx:StoreTransaction)=>Promise<T>){
    for(let attempt=0;attempt<4;attempt++){
      let tx:string|undefined;
      try{
        tx=(await request<{transaction:string}>(":beginTransaction","POST",{options:{readWrite:{}}}))?.transaction;
        if(!tx)throw Error("APEX Play storage transaction unavailable");
        const writes:Write[]=[];
        const t=tx;
        const result=await fn({
          get<T>(p:string){ if(writes.length)throw Error("Firestore reads must precede transaction writes"); return get<T>(p,t); },
          set(p,data){
            const expiry=("expires" in data&&p.startsWith("apexPlayChallenges/")) ? {expires:{integerValue:String(data.expires)}} : {};
            writes.push({update:{name:db+"/documents/"+path(p),fields:{payload:{stringValue:JSON.stringify(data)},...expiry}}});
          },
          remove(p){ writes.push({delete:db+"/documents/"+path(p)}); },
        });
        if(writes.length)await request(":commit","POST",{transaction:tx,writes});
        else await request(":rollback","POST",{transaction:tx});
        return result;
      }catch(e){
        if(tx)await request(":rollback","POST",{transaction:tx}).catch(()=>undefined);
        if(!(e instanceof FirestoreFailure&&e.reason==="ABORTED"&&attempt<3))throw e;
        await new Promise(resolve=>setTimeout(resolve,20*(attempt+1)));
      }
    }
    throw Error("APEX Play storage retry exhausted");
  }};
}

type Challenge = { expires:number; purpose:Purpose };
type Account = { sub:string; sessions:Record<string,Session>; keys:Partial<Record<Provider,string>> };
type Pointer = { account:string };
const doc=(c:string,h:string)=>"apexPlay"+c+"/"+h;
const accountKey=(sub:string)=>createHash("sha256").update("https://accounts.google.com:"+sub).digest("hex");
const MAX_SESSIONS=24;
export const playReportAccountKey=accountKey;
const reportInbox=doc("Moderation","content-reports-v1");
const ownerEraseMarker=doc("Maintenance","owner-erase-v1");

export function firestorePlayStore(db: FirestoreTransport): PlayStore {
  const nonce=(h:string)=>doc("Challenges",h);
  const sess=(h:string)=>doc("Sessions",h);
  const acc=(h:string)=>doc("Accounts",h);
  const valid=(c:Challenge|null,now:number,purpose:Purpose)=>Boolean(c&&c.expires>now&&c.purpose===purpose);
  let issued=0;
  return {
    async issue(hash,expires,purpose,now){
      await db.transaction(async tx=>{tx.set(nonce(hash),{expires,purpose});});
      if((issued++ % 10)===0 && db.purgeExpiredChallenges) await db.purgeExpiredChallenges(now).catch(()=>undefined);
    },
    async signIn(hash,now,sid,s){return db.transaction(async tx=>{
      const c=await tx.get<Challenge>(nonce(hash));
      if(!valid(c,now,"signin"))return false;
      if(s.owner && await tx.get(ownerEraseMarker))return false;
      const id=accountKey(s.sub);
      const old=await tx.get<Account>(acc(id));
      if(old&&old.sub!==s.sub)throw Error("Account storage mismatch");
      const account:Account=old??{sub:s.sub,sessions:{},keys:{}};
      const current=Object.entries(account.sessions).sort((a,b)=>b[1].expires-a[1].expires);
      const keep=Object.fromEntries(current.filter(([,v])=>v.expires>now).slice(0,MAX_SESSIONS-1));
      for(const [key] of current)if(!Object.hasOwn(keep,key))tx.remove(sess(key));
      keep[sid]=s;
      tx.remove(nonce(hash));
      tx.set(acc(id),{...account,sessions:keep});
      tx.set(sess(sid),{account:id});
      return true;
    });},
    async find(sid,now){
      const p=await db.get<Pointer>(sess(sid)); if(!p)return null;
      const a=await db.get<Account>(acc(p.account)); const s=a?.sessions[sid];
      return s&&s.sub===a?.sub&&s.expires>now?s:null;
    },
    async logout(sid){await db.transaction(async tx=>{
      const p=await tx.get<Pointer>(sess(sid)); if(!p)return;
      const a=await tx.get<Account>(acc(p.account));
      if(a?.sessions[sid]){delete a.sessions[sid]; tx.set(acc(p.account),a);}
      tx.remove(sess(sid));
    });},
    async providers(sub){const a=await db.get<Account>(acc(accountKey(sub)));return a?.sub===sub?(Object.keys(a.keys) as Provider[]):[];},
    async provider(sub,id){const a=await db.get<Account>(acc(accountKey(sub)));return a?.sub===sub?a.keys[id]??null:null;},
    async setProvider(sid,sub,id,value,now){return db.transaction(async tx=>{
      const key=accountKey(sub), a=await tx.get<Account>(acc(key));
      if(!a||a.sub!==sub||!(a.sessions[sid]?.expires>now))return false;
      if(value===null)delete a.keys[id];else a.keys[id]=value;
      tx.set(acc(key),a);return true;
    });},
    async submitReport(row,sid){return db.transaction(async tx=>{
      if(sid) {
        const a=await tx.get<Account>(acc(row.account));
        if(!a || a.sessions[sid]?.expires<=row.at || !a.sessions[sid])return false;
      }
      const queue=activeReports((await tx.get<{reports:PlayReport[]}>(reportInbox))?.reports??[],row.at);
      if(queue.some(r=>r.id===row.id))return true;
      if(queue.length>=REPORT_LIMIT)return false;
      tx.set(reportInbox,{reports:[...queue,row]});
      return true;
    });},
    async purgeReports(now,account){await db.transaction(async tx=>{
      const current=await tx.get<{reports:PlayReport[]}>(reportInbox);
      if(!current)return;
      const reports=activeReports(current.reports,now).filter(r=>r.account!==account);
      if(reports.length===current.reports.length)return;
      if(reports.length)tx.set(reportInbox,{reports}); else tx.remove(reportInbox);
    });},
    async deleteAccount(h,sub,now,eraseOwner=false){return db.transaction(async tx=>{
      const c=await tx.get<Challenge>(nonce(h));
      if(!valid(c,now,"delete"))return false;
      const id=accountKey(sub), a=await tx.get<Account>(acc(id));
      if(a&&a.sub!==sub)throw Error("Account storage mismatch");
      const queue=await tx.get<{reports:PlayReport[]}>(reportInbox);
      if(queue) {
        const remaining=activeReports(queue.reports,now).filter(r=>r.account!==id);
        if(remaining.length)tx.set(reportInbox,{reports:remaining}); else tx.remove(reportInbox);
      }
      for(const sid of Object.keys(a?.sessions??{}))tx.remove(sess(sid));
      tx.remove(acc(id));tx.remove(nonce(h));
      if(eraseOwner)tx.set(ownerEraseMarker,{pending:true});
      return true;
    });},
    async ownerErasePending(){ return Boolean(await db.get(ownerEraseMarker)); },
    async finishOwnerErase(){ await db.transaction(async tx=>{tx.remove(ownerEraseMarker);}); },
    close(){},
  };
}

export function firestorePlayStoreFromEnv(): PlayStore {
  const project=process.env.APEX_PLAY_FIRESTORE_PROJECT_ID?.trim()??"";
  if(project!=="apex-play-c9ea6")throw Error("APEX Play Firestore project is not the dedicated deployment project");
  const inline=process.env.APEX_PLAY_FIRESTORE_SERVICE_ACCOUNT_JSON?.trim();
  const path=process.env.APEX_PLAY_FIRESTORE_CREDENTIALS_FILE?.trim() || "/etc/secrets/apex-play-firebase.json";
  if(path!=="/etc/secrets/apex-play-firebase.json")throw Error("Invalid APEX Play Firestore credential file location");
  const raw=inline || readFileSync(path,"utf8");
  if(!project||!raw)throw Error("APEX Play Firestore credentials missing");
  const a=JSON.parse(raw) as {project_id?:string;client_email?:string;private_key?:string};
  if(a.project_id!==project||!a.client_email?.endsWith("@"+project+".iam.gserviceaccount.com")||!a.private_key?.startsWith("-----BEGIN PRIVATE KEY-----"))throw Error("APEX Play Firestore service account does not match project");
  const auth=new GoogleAuth({credentials:{client_email:a.client_email,private_key:a.private_key},scopes:["https://www.googleapis.com/auth/datastore"]});
  return firestorePlayStore(restFirestore({project,accessToken:async()=>await auth.getAccessToken()??""}));
}
