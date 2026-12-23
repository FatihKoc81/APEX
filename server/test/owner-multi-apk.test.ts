import test from "node:test";import assert from "node:assert/strict";import {zipSync} from "fflate";import {extractVerifiedOwnerApk,verifyOwnerApk,manifestIdentity} from "../src/ownerMultiApk.js";
test("APK gate rejects unsigned archives and unsafe members",()=>{const apk=Buffer.from(zipSync({"AndroidManifest.xml":new Uint8Array(2048),"classes.dex":new Uint8Array([1,2,3])}));assert.throws(()=>verifyOwnerApk(apk));assert.throws(()=>extractVerifiedOwnerApk(Buffer.from(zipSync({"test.apk":apk}))));assert.throws(()=>extractVerifiedOwnerApk(Buffer.from(zipSync({"../test.apk":apk}))));assert.throws(()=>manifestIdentity(new Uint8Array(10)));});

import {createHash,createPrivateKey,createPublicKey,randomBytes,sign} from "node:crypto";
import {execFileSync} from "node:child_process";
import {mkdtempSync,readFileSync,rmSync} from "node:fs";
import {tmpdir} from "node:os";
import {join} from "node:path";
const n32=(n:number)=>{const b=Buffer.alloc(4);b.writeUInt32LE(n);return b;};
const n64=(n:number)=>{const b=Buffer.alloc(8);b.writeBigUInt64LE(BigInt(n));return b;};
const lp=(b:Buffer)=>Buffer.concat([n32(b.length),b]);
const hdr=(t:number,h:number,s:number)=>{const b=Buffer.alloc(8);b.writeUInt16LE(t);b.writeUInt16LE(h,2);b.writeUInt32LE(s,4);return b;};
function manifestFixture(){
 const names=["manifest","package","com.fatihkoc.fixture","versionCode"],strings=names.map(s=>Buffer.concat([Buffer.from([s.length,s.length]),Buffer.from(s),Buffer.from([0])]));let offset=0;const offsets=strings.map(s=>{const o=n32(offset);offset+=s.length;return o;});const data=Buffer.concat(strings),pool=Buffer.concat([hdr(1,28,28+offsets.length*4+data.length),n32(names.length),n32(0),n32(0x100),n32(28+offsets.length*4),n32(0),...offsets,data]);
 const start=Buffer.alloc(36+40);hdr(0x0102,16,start.length).copy(start);start.writeUInt32LE(0xffffffff,12);start.writeUInt32LE(0xffffffff,16);start.writeUInt32LE(0,20);start.writeUInt16LE(20,24);start.writeUInt16LE(20,26);start.writeUInt16LE(2,28);
 const attr=(o:number,name:number,raw:number,type:number,value:number)=>{start.writeUInt32LE(0xffffffff,o);start.writeUInt32LE(name,o+4);start.writeUInt32LE(raw,o+8);start.writeUInt16LE(8,o+12);start[o+15]=type;start.writeUInt32LE(value,o+16);};
 attr(36,1,2,3,2);attr(56,3,0xffffffff,0x10,42);return Buffer.concat([hdr(3,8,8+pool.length+start.length),pool,start]);
}
function digestFixture(parts:Buffer[]){const chunks=[];for(const part of parts)for(let i=0;i<part.length;i+=1024*1024){const c=part.subarray(i,Math.min(part.length,i+1024*1024));chunks.push(createHash("sha256").update(Buffer.concat([Buffer.from([0xa5]),n32(c.length),c])).digest());}return createHash("sha256").update(Buffer.concat([Buffer.from([0x5a]),n32(chunks.length),...chunks])).digest();}
test("synthetic cryptographically signed APK v2 verifies manifest and rejects tampering",()=>{
 const dir=mkdtempSync(join(tmpdir(),"apex-fixture-"));try{execFileSync("openssl",["req","-x509","-newkey","rsa:2048","-nodes","-days","1","-subj","/CN=APEX synthetic fixture","-keyout",join(dir,"key.pem"),"-out",join(dir,"cert.der"),"-outform","DER"],{stdio:"ignore"});
 const key=createPrivateKey(readFileSync(join(dir,"key.pem"))),pub=Buffer.from(createPublicKey(key).export({type:"spki",format:"der"})),cert=readFileSync(join(dir,"cert.der"));
 const manifest=manifestFixture();assert.deepEqual(manifestIdentity(manifest),{packageName:"com.fatihkoc.fixture",versionCode:42,versionName:undefined});
 const base=Buffer.from(zipSync({"AndroidManifest.xml":manifest,"classes.dex":randomBytes(2048)})),end=base.length-22,cd=base.readUInt32LE(end+16);
 const content=digestFixture([base.subarray(0,cd),base.subarray(cd,end),base.subarray(end)]),digestRecord=lp(Buffer.concat([n32(0x0103),lp(content)])),signedData=Buffer.concat([lp(digestRecord),lp(lp(cert)),lp(Buffer.alloc(0))]);
 const signature=sign("sha256",signedData,key),sigRecord=lp(Buffer.concat([n32(0x0103),lp(signature)])),signer=Buffer.concat([lp(signedData),lp(sigRecord),lp(pub)]),v2=lp(lp(signer)),pair=Buffer.concat([n64(4+v2.length),n32(0x7109871a),v2]),size=pair.length+24,block=Buffer.concat([n64(size),pair,n64(size),Buffer.from("APK Sig Block 42")]);
 const eocd=Buffer.from(base.subarray(end));eocd.writeUInt32LE(cd+block.length,16);const apk=Buffer.concat([base.subarray(0,cd),block,base.subarray(cd,end),eocd]);const expected=createHash("sha256").update(apk).digest("hex");assert.equal(verifyOwnerApk(apk),expected);const outer=Buffer.from(zipSync({"fixture.apk":apk}));const verified=extractVerifiedOwnerApk(outer);assert.equal(verified.sha256,expected);assert.equal(verified.packageName,"com.fatihkoc.fixture");assert.equal(verified.versionCode,42);const bad=Buffer.from(apk);bad[100]^=1;assert.throws(()=>verifyOwnerApk(bad));
 }finally{rmSync(dir,{recursive:true,force:true});}
});
