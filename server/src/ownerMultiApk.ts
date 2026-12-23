// Strict APK v2 verifier for owner-only CI artifacts. No APK code executes.
import {createHash,createPublicKey,verify,X509Certificate,constants,timingSafeEqual} from "node:crypto";
import {unzipSync} from "fflate";
const LIMIT=100*1024*1024;
const FAIL=()=>{throw new Error("apk_signature_or_archive_invalid");};
const u32=(b:Buffer,o:number)=>{if(o<0||o+4>b.length)return FAIL();return b.readUInt32LE(o);};
const u64=(b:Buffer,o:number)=>{if(o<0||o+8>b.length)return FAIL();const n=b.readBigUInt64LE(o);if(n>BigInt(LIMIT))return FAIL();return Number(n);};
function list(b:Buffer){let o=0;const out:Buffer[]=[];while(o<b.length){const n=u32(b,o);o+=4;if(o+n>b.length||out.length>100)return FAIL();out.push(b.subarray(o,o+n));o+=n;}return out;}
const number=(n:number)=>{const b=Buffer.alloc(4);b.writeUInt32LE(n);return b;};
const digest=(name:string,b:Buffer)=>createHash(name).update(b).digest();
function zipEnd(b:Buffer){for(let i=b.length-22;i>=Math.max(0,b.length-65557);i--)if(u32(b,i)===0x06054b50&&i+22+b.readUInt16LE(i+20)===b.length)return i;return FAIL();}
function contentDigest(apk:Buffer,start:number,cd:number,eocd:number,algorithm:string){const last=Buffer.from(apk.subarray(eocd));last.writeUInt32LE(start,16);const pieces=[apk.subarray(0,start),apk.subarray(cd,eocd),last];const hashes=[];for(const section of pieces)for(let o=0;o<section.length;o+=1024*1024){const chunk=section.subarray(o,Math.min(section.length,o+1024*1024));hashes.push(digest(algorithm,Buffer.concat([Buffer.from([0xa5]),number(chunk.length),chunk])));}return digest(algorithm,Buffer.concat([Buffer.from([0x5a]),number(hashes.length),...hashes]));}
export function manifestIdentity(axml:Uint8Array){
 const b=Buffer.from(axml);if(b.length<8||b.readUInt16LE(0)!==3)return FAIL();let strings:string[]=[];
 const len16=(p:number)=>{const n=b.readUInt16LE(p);return n&0x8000?{len:((n&0x7fff)<<16)|b.readUInt16LE(p+2),next:p+4}:{len:n,next:p+2};};
 const len8=(p:number)=>{const n=b[p];return n&0x80?{len:((n&127)<<8)|b[p+1],next:p+2}:{len:n,next:p+1};};
 for(let p=b.readUInt16LE(2);p+8<=b.length;){const type=b.readUInt16LE(p),header=b.readUInt16LE(p+2),size=u32(b,p+4);if(header<8||size<header||p+size>b.length)return FAIL();
  if(type===1){const count=u32(b,p+8),flags=u32(b,p+16),start=u32(b,p+20);if(count>50000||header+count*4>size||start>=size)return FAIL();strings=[];for(let i=0;i<count;i++){const off=p+start+u32(b,p+header+4*i);if(off>=p+size)return FAIL();if(flags&0x100){const n=len8(len8(off).next);if(n.next+n.len>p+size)return FAIL();strings.push(b.toString("utf8",n.next,n.next+n.len));}else{const n=len16(off);if(n.next+n.len*2>p+size)return FAIL();strings.push(b.toString("utf16le",n.next,n.next+n.len*2));}}}
  if(type===0x0102&&strings.length&&strings[u32(b,p+20)]==="manifest"){const attrStart=b.readUInt16LE(p+24),attrSize=b.readUInt16LE(p+26),count=b.readUInt16LE(p+28);if(attrSize<20||count>100)return FAIL();const attrs:Record<string,string|number>={};for(let i=0;i<count;i++){const o=p+16+attrStart+i*attrSize;if(o+20>p+size)return FAIL();const name=strings[u32(b,o+4)],raw=u32(b,o+8),dataType=b[o+15],data=u32(b,o+16);if(!name)continue;if(raw!==0xffffffff)attrs[name]=strings[raw];else if(dataType===3)attrs[name]=strings[data];else if(dataType===0x10||dataType===0x11)attrs[name]=data;}
   const packageName=attrs.package;if(typeof packageName!=="string"||!/^([A-Za-z][A-Za-z0-9_]*\.)+[A-Za-z][A-Za-z0-9_]*$/.test(packageName))return FAIL();return {packageName,versionCode:attrs.versionCode,versionName:attrs.versionName};}
  p+=size;
 }return FAIL();
}
export function verifyOwnerApk(apk:Buffer):string{
 if(apk.length<1024||apk.length>LIMIT)return FAIL();
 const end=zipEnd(apk),cd=u32(apk,end+16),cdSize=u32(apk,end+12);if(cd+cdSize!==end||cd<24||apk.subarray(cd-16,cd).toString()!=="APK Sig Block 42")return FAIL();
 const size=u64(apk,cd-24),start=cd-size-8;if(start<0||u64(apk,start)!==size)return FAIL();
 let v2:Buffer|undefined;for(let p=start+8;p<cd-24;){const n=u64(apk,p);p+=8;if(n<4||p+n>cd-24)return FAIL();const id=u32(apk,p);if(id===0x7109871a){if(v2)return FAIL();v2=apk.subarray(p+4,p+n);}p+=n;}
 if(!v2)return FAIL();const outer=list(v2);if(outer.length!==1)return FAIL();const signers=list(outer[0]);if(!signers.length||signers.length>4)return FAIL();
 for(const signer of signers){const parts=list(signer);if(parts.length!==3)return FAIL();const [signed,signatures,pub]=parts,inner=list(signed);if(inner.length<2)return FAIL();const [digests,certificates]=inner;const cert=list(certificates)[0];if(!cert)return FAIL();
  const key=createPublicKey({key:pub,format:"der",type:"spki"}),certKey=new X509Certificate(cert).publicKey.export({type:"spki",format:"der"});if(!Buffer.from(certKey).equals(pub))return FAIL();
  const sigs=list(signatures),ds=list(digests);let passed=false;
  for(const sig of sigs){const id=u32(sig,0),value=list(sig.subarray(4))[0];if(!value)continue;const entry=ds.find(d=>u32(d,0)===id);if(!entry)continue;const expected=list(entry.subarray(4))[0];if(!expected)continue;const options:Record<number,{alg:string;pss?:boolean}>={0x0101:{alg:"sha256",pss:true},0x0102:{alg:"sha512",pss:true},0x0103:{alg:"sha256"},0x0104:{alg:"sha512"},0x0201:{alg:"sha256"},0x0202:{alg:"sha512"}},opt=options[id];if(!opt)continue;
   const verifier=opt.pss?{key,padding:constants.RSA_PKCS1_PSS_PADDING,saltLength:opt.alg==="sha256"?32:64}:key;
   if(!verify(opt.alg,signed,verifier,value))return FAIL();
   const actual=contentDigest(apk,start,cd,end,opt.alg);if(actual.length!==expected.length||!timingSafeEqual(actual,expected))return FAIL();passed=true;
  }if(!passed)return FAIL();
 }
 // Prove the signed archive contains an Android manifest; reject huge/bomb metadata.
 const files=unzipSync(apk,{filter:f=>f.name==="AndroidManifest.xml"&&f.originalSize>0&&f.originalSize<=2*1024*1024});
 if(!files["AndroidManifest.xml"]?.length)return FAIL();manifestIdentity(files["AndroidManifest.xml"]);
 return digest("sha256",apk).toString("hex");
}
export function extractVerifiedOwnerApk(zip:Buffer){
 if(zip.length<22||zip.length>LIMIT)return FAIL();const end=zipEnd(zip),entries=zip.readUInt16LE(end+10);if(!entries||entries>200)return FAIL();const cd=u32(zip,end+16);let p=cd;const candidates=[];
 for(let i=0;i<entries;i++){if(u32(zip,p)!==0x02014b50||p+46>zip.length)return FAIL();const compressed=u32(zip,p+20),size=u32(zip,p+24),n=zip.readUInt16LE(p+28),extra=zip.readUInt16LE(p+30),comment=zip.readUInt16LE(p+32),name=zip.subarray(p+46,p+46+n).toString("utf8");if(p+46+n+extra+comment>end||name.split("/").includes("..")||name.startsWith("/")||name.includes("\\"))return FAIL();if(/\.apk$/i.test(name)){if(size<1024||size>LIMIT||compressed>LIMIT)candidates.push(null);else candidates.push({name,size});}p+=46+n+extra+comment;}
 if(candidates.length!==1||!candidates[0])return FAIL();const candidate=candidates[0],files=unzipSync(zip,{filter:f=>f.name===candidate.name&&f.originalSize===candidate.size});const apk=Buffer.from(files[candidate.name]??[]);if(apk.length!==candidate.size)return FAIL();const sha256=verifyOwnerApk(apk),name=candidate.name.split("/").pop()!;if(!/^[A-Za-z0-9._-]{1,120}\.apk$/.test(name))return FAIL();const manifest=unzipSync(apk,{filter:f=>f.name==="AndroidManifest.xml"&&f.originalSize<=2*1024*1024})["AndroidManifest.xml"];return {name,sha256,apk,...manifestIdentity(manifest)};
}
export const OWNER_APK_LIMIT=LIMIT;
