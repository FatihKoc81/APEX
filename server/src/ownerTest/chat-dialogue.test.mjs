import test from 'node:test';import assert from 'node:assert/strict';
import {turkishDialogue,knownBadTurkishReply,TURKISH_CHAT_SYSTEM} from './chat-dialogue.mjs';
import {classifyMessage} from './multi-engine.mjs';
import {realtimeSessionUpdate} from './realtime.mjs';
test('exact Turkish salutation and conversational check-ins are correctly written',()=>{
 for(const text of ['selamünaleyküm','Selamün Aleyküm!','SELAMUN ALEYKUM','selam aleyküm'])assert.equal(turkishDialogue(text),'Aleyküm selam.',text);
 for(const text of ['Naber','NABER?',"n'aber","n’aber?",'Ne haber','Naber, nasılsın?','Nasilsin','Nasılsınız?'])assert.equal(turkishDialogue(text),'İyiyim, sen nasılsın?',text);
 assert.equal(turkishDialogue('Selamünaleyküm, naber?'),'Aleyküm selam! İyiyim, sen nasılsın?');
 assert.equal(turkishDialogue('Günaydın!'),'Günaydın!');
});
test('same conversation short follow-up is natural; unrelated future or substantive messages are not swallowed',()=>{
 const asked=[{role:'user',content:'Naber'},{role:'assistant',content:'İyiyim, sen nasılsın?'}];
 assert.equal(turkishDialogue('İyiyim, sen?',asked),'Ben de iyiyim, teşekkür ederim.');
 assert.equal(turkishDialogue('İyiyim',asked),'İyi olmana sevindim.');
 assert.equal(turkishDialogue('Sen?',[...asked,{role:'user',content:'İyiyim'},{role:'assistant',content:'İyi olmana sevindim.'}]),'İyiyim, teşekkür ederim.');
 assert.equal(turkishDialogue('Sen?',[]),null);
 for(const text of ['Naber bugün hava nasıl?','Selamünaleyküm, bir soru soracağım','Naber, APEX kodunu düzelt','Selam APK oluştur','Naber bilgisayar nedir?','Naber ne demek?','İyiyim ama başım ağrıyor'])assert.equal(turkishDialogue(text,asked),null,text);
 assert.equal(classifyMessage('Naber, APEX kodunu düzelt',asked).kind,'command');
 assert.equal(classifyMessage('Selamünaleyküm, APEX kodunu düzelt',asked).kind,'command');
 assert.equal(classifyMessage('Naber ne demek?',asked).kind,'chat');
});
test('targeted quality guard catches actual typo but not correct Turkish or quoted language examples',()=>{
 const original='Selam Naber! Ben APEX ekibi için burada. Ne sorakınız ya da işi yapmanızı bekliyorum.';
 assert.equal(knownBadTurkishReply(original,'Naber'),true);
 assert.equal(knownBadTurkishReply('Selam Naber!','Naber'),true);
 assert.equal(knownBadTurkishReply('Ne sorakınız?','Selam ne haber duyuyor musun'),true);
 assert.equal(knownBadTurkishReply('İyiyim, sen nasılsın?','Naber'),false);
 assert.equal(knownBadTurkishReply('“Sorakınız” yazımı hatalıdır.','Sorakınız nasıl yazılır?'),false);
});
test('Gemini Live uses same natural-language guidance without changing server side silence/interruption',()=>{
 const s=realtimeSessionUpdate('Kore',true).setup;
 assert.ok(s.systemInstruction.parts[0].text.startsWith(TURKISH_CHAT_SYSTEM));
 assert.match(s.systemInstruction.parts[0].text,/Kullanıcının sözünü tamamlamasını bekle/u);
 assert.equal(s.realtimeInputConfig.automaticActivityDetection.silenceDurationMs,1000);
 assert.equal(s.realtimeInputConfig.activityHandling,'START_OF_ACTIVITY_INTERRUPTS');
 assert.deepEqual(s.generationConfig.responseModalities,['AUDIO']);
});
