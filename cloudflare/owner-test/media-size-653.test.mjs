import test from 'node:test';
import assert from 'node:assert/strict';
import {decodeMedia650,DIRECT_MEDIA_MAX,DIRECT_TEXT_MAX,MEDIA_BODY_MAX} from './media-intake.mjs';
const mk=(parts,direct=true)=>({requestId:'12345678-1234-1234-1234-123456789012',text:'Review selected text',model:direct?'gemini-3.8-flash':'google/gemma-4-26b-a4b-it:free',endpoint:direct?'google-ai-studio-direct':'google',consent:true,freeOnly:true,retentionAccepted:true,parts});
const txt=n=>({mime:'text/plain',data:Buffer.alloc(n,0x61).toString('base64')});
const jpeg=n=>{const b=Buffer.alloc(n,0x41);b[0]=255;b[1]=216;b[2]=255;b[n-2]=255;b[n-1]=217;return {mime:'image/jpeg',data:b.toString('base64')}};
test('direct selected text larger than previous 32KB validates, legacy unchanged',()=>{
 assert.ok(decodeMedia650(mk([txt(DIRECT_TEXT_MAX)]),{directGoogle:true}));
 assert.equal(decodeMedia650(mk([txt(DIRECT_TEXT_MAX+1)]),{directGoogle:true}),null);
 assert.equal(decodeMedia650(mk([txt(32769)],false)),null);
});
test('direct aggregate exact cap; above cap, raw archive and excessive parts rejected',()=>{
 const parts=[jpeg(DIRECT_MEDIA_MAX/2),jpeg(DIRECT_MEDIA_MAX/2)];
 assert.ok(decodeMedia650(mk(parts),{directGoogle:true}));
 assert.ok(Buffer.byteLength(JSON.stringify(mk(parts)))<MEDIA_BODY_MAX);
 assert.equal(decodeMedia650(mk([parts[0],jpeg(DIRECT_MEDIA_MAX/2+1)]),{directGoogle:true}),null);
 assert.equal(decodeMedia650(mk([{mime:'application/zip',data:'UEsDBA=='}]),{directGoogle:true}),null);
 assert.equal(decodeMedia650(mk(Array(5).fill(txt(20))),{directGoogle:true}),null);
});

