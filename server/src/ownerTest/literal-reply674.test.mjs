import test from 'node:test';
import assert from 'node:assert/strict';
import {classifyMessage} from './multi-engine.mjs';
test('short literal response imperatives are chat; external project tasks remain commands',()=>{
 for(const t of ['Sadece HAZIR yaz','Sadece HAZIR yaz.','Yalnızca merhaba yanıtla','Sadece evet söyle','Türkiye’nin başkenti neresi?'])assert.equal(classifyMessage(t).kind,'chat',t);
 for(const t of ['Antigravity Tetris oyunu oluştur','Sadece ARENA kodunu yaz','APEX uygulamasını geliştir','Sadece dosyayı sil'])assert.equal(classifyMessage(t).kind,'command',t);
});
