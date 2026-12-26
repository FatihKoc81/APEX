// F TV gece bakımı, Görevler ekranında tek satır (sahip 2026-12-26: "Her gece 3te F TV ... hata raporu alıp, düzeltip
// yayınlayacak şekilde Apexi geliştir"). İşi F_TV deposundaki apex-gece.yml yapar; burada yalnız son gecenin sonucu okunur
// ve iş açılıp kapatılır (KV FTV_GECE: "durum" okunur, "acik" yazılır; "hayir" = kapalı). Depoya yazmaz, model çağırmaz.
export const GECE_ID='multi_ftv-gece-bakimi-0000000000000000';
const AYLAR=['Ocak','Şubat','Mart','Nisan','Mayıs','Haziran','Temmuz','Ağustos','Eylül','Ekim','Kasım','Aralık'];
const yazi=(v,n)=>typeof v==='string'?v.replace(/\s+/g,' ').trim().slice(0,n):'';
const gun=v=>{const m=/^(\d{4})-(\d{2})-(\d{2})$/.exec(v??'');return m&&AYLAR[m[2]-1]?Number(m[3])+' '+AYLAR[m[2]-1]:'';};
const ADIM={yayinlandi:'completed',denendi:'completed',hazir:'running',calisiyor:'running'};
/** KV kaydından uygulamanın tanıdığı görev satırı. ayrinti: tek görev sayfası; orada açık iş "Sırada" görünür ve Durdur düğmesi çıkar. */
export function geceGorevi({acik,durum},{ayrinti=false,now=Date.now()}={}){
 const son=durum?.sonGece&&typeof durum.sonGece==='object'?durum.sonGece:null,basladi=Date.parse(son?.basladi??''),bitti=Date.parse(son?.bitti??'');
 const suruyor=son?.durum==='calisiyor'&&now-basladi<14*3600000,ozet=suruyor?'şu an çalışıyor.':son?.durum==='calisiyor'?'Son gece yarıda kaldı.':yazi(son?.ozet,600);
 const status=!acik?'paused':suruyor?'running':ayrinti?'queued':'completed';
 const satirlar=[son?(gun(son.gece)?gun(son.gece)+' gecesi: ':'')+(ozet||'Sonuç yazılmadı.'):'Henüz bir gece çalışmadı.',
  acik?'Her gece 03:00’te F TV, İBRAHİM ve Play raporlarına bakar; bulduğu hatayı düzeltir, denemelerden geçerse yayınlar.':'Kapalı. Devam et’e basarsan her gece 03:00’te yeniden çalışır.'];
 const eski=(Array.isArray(durum?.gecmis)?durum.gecmis:[]).filter(g=>g&&g.gece!==son?.gece&&gun(g.gece)).slice(0,6).map(g=>gun(g.gece)+': '+yazi(g.ozet,220));
 if(ayrinti&&eski.length)satirlar.push('Önceki geceler\n'+eski.join('\n'));
 const steps=(Array.isArray(son?.hatalar)?son.hatalar:[]).slice(0,6).map((h,i)=>({id:'hata-'+(i+1),role:'fix',provider:'antigravity',status:ADIM[h?.durum]??'failed',attempts:1,text:[yazi(h?.yer,80),yazi(h?.aciklama,500)].filter(Boolean).join(': ')||undefined,error:ADIM[h?.durum]?undefined:yazi(h?.neden,300)||undefined,dependsOn:[]}));
 const zaman=Number.isFinite(bitti)?bitti:Number.isFinite(basladi)?basladi:0;
 return {id:GECE_ID,prompt:'F TV gece bakımı'+(acik?'':' kapalı')+(ayrinti||!son?'':': '+ozet),manager:null,status,priority:0,progress:suruyor?undefined:100,spentUsd:0,reservedUsd:0,budgetUsd:0,estimatedSpend:false,steps,result:satirlar.join('\n\n'),created:zaman,updated:zaman,repository:'FatihKoc81/F_TV',sourceBranch:'main',apks:[],mode:'ftv_gece'};
}
/** Sohbette yalnız bu konuyu soran kısa cümleler (Play sunucusundaki playGece.ts ile aynı); geri kalan her şey modele gider. */
/** Küçük harf ve Türkçe harfsiz yazım aynı sayılır: “gece isi ne oldu” da anlaşılır. */
export const sade=s=>s.toLocaleLowerCase('tr-TR').replace(/[çğıöşü]/g,h=>({ç:'c',ğ:'g',ı:'i',ö:'o',ş:'s',ü:'u'})[h]).replace(/[^a-z0-9 ]+/g,' ').replace(/\s+/g,' ').trim();
export function geceEmri(metin){
 if(typeof metin!=='string'||metin.length>90)return null;
 const s=sade(metin);
 const m=/^(?:(?:hey )?apex )?(f ?tv ?(?:nin|yi)? )?(?:her )?gece (?:3 )?(is|bakim|duzeltme)(?:i|si|ini|sini|inin|sinin)?(?: (.+))?$/.exec(s);if(!m)return null;
 const son=(m[3]??'').replace(/(^| )lutfen( |$)/g,' ').trim();
 if(/^(durdur|dursun|kapat|kapansin|iptal et)$/.test(son))return 'pause';
 if(/^(baslat|baslasin|ac|acilsin|devam et|devam etsin|calistir|yeniden baslat)$/.test(son))return 'resume';
 if(/^(ne oldu|ne yapti|ne durumda|nasil|nasil gecti|sonucu|sonucu ne|sonuc|sonuc ne|durumu|durumu ne|goster|calisti mi|calisiyor mu|acik mi)$/.test(son))return 'durum';
 return !son&&(m[1]||m[2]==='is')?'durum':null;
}
export function createFtvGece({kv,now=Date.now}){
 const oku=async()=>{const [acik,durum]=await Promise.all([kv.get('acik'),kv.get('durum')]);let v=null;try{v=durum?JSON.parse(durum):null;}catch{}return {acik:acik!=='hayir',durum:v};};
 return {
  /** Modelsiz cevap: sohbette "gece işi ne oldu / durdur / başlat". Bu konu değilse null. */
  async sohbet(metin){
   const is=geceEmri(metin);if(!is)return null;
   try{const v=await oku();if(is==='pause'&&v.acik){await kv.put('acik','hayir');v.acik=false;}if(is==='resume'&&!v.acik){await kv.put('acik','evet');v.acik=true;}
    const [ilk]=geceGorevi(v,{now:now()}).result.split('\n\n');
    return 'F TV gece bakımı '+(v.acik?'açık':'kapalı')+'.\n\n'+ilk+'\n\n'+(v.acik?'Her gece 03:00’te çalışır. Durdurmak için “gece işini durdur” yaz.':'Yeniden açmak için “gece işini başlat” yaz.');}
   catch{return 'F TV gece bakımına şu an ulaşamadım, hiçbir şey değişmedi. Biraz sonra yeniden dene.';}
  },
  detail:async()=>geceGorevi(await oku(),{ayrinti:true,now:now()}),
  /** Liste hiçbir zaman bu satır yüzünden düşmez: KV okunamazsa görevler satırsız gelir. */
  ekle:async liste=>{try{return {...liste,tasks:[geceGorevi(await oku(),{now:now()}),...liste.tasks]};}catch{return liste;}},
  async control(b){
   const v=await oku();
   if(['pause','cancel'].includes(b?.action)&&v.acik){await kv.put('acik','hayir');v.acik=false;}
   else if(b?.action==='resume'&&!v.acik){await kv.put('acik','evet');v.acik=true;}
   else if(b?.action!=='priority')return null;
   return geceGorevi(v,{ayrinti:true,now:now()});
  }};
}
