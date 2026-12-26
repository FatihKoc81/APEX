# Google Antigravity bağlantısı (APEX Test, yalnız sahip)

APEX, Antigravity ajanına Google'ın **resmî Gemini Interactions API**'siyle iş verir (`antigravity-preview-09-2026`, model
`gemini-4-hydrogen`). Ajan Google'ın Ubuntu çalışma alanında çalışır. Telefondaki Antigravity uygulamasının hesabı, sohbetleri
ve makinesi AYRIDIR: Google onlar için dış uygulamalara açık bir arayüz yayınlamıyor ve Antigravity oturum anahtarlarının başka
yazılımda kullanılmasını yasaklıyor. Bu yüzden oturum/çerez kopyalama yoktur ve eklenmez.

## Ne yapar
- Çekmece → **Google Antigravity** (veya Model seç): emir, isteğe bağlı herkese açık GitHub deposu, sonuç, durdurma,
  aynı çalışma alanında "Düzeltme iste", ajanın hazırladığı `sonuc.zip` iş bitince kendiliğinden telefonun Download klasörüne kaydedilir.
- Süren veya yeni biten iş sohbet ekranında tek satırla görünür ("Gör"). Sonuç Markdown'sız, kısa gösterilir; tamamı açılabilir.
- "Emri kopyala, uygulamada aç": emri panoya koyar, telefondaki Antigravity'yi açar (yüklü değilse Play sayfası).
- GitHub'a yazmaz; Google'a GitHub anahtarı, sohbet geçmişi veya başka hesap bilgisi gönderilmez (sahip kararı 2026-12-12).

## Anahtar
Sırayla: `APEX_ANTIGRAVITY_API_KEY` (ayrı, faturasız proje) → Gemini Live için ücretsiz olduğu doğrulanmış mevcut anahtar
(`APEX_GEMINI_LIVE_FREE_VERIFIED=true` ve `realtime.mjs` ile aynı denetim). Sıradan `GEMINI_API_KEY` tek başına kullanılmaz,
çünkü faturalı olabilir. Anahtar yalnız Render ortamında durur. Kapatmak için `APEX_ANTIGRAVITY_ENABLED=false`.
Sunucu bir anahtarın faturasız olduğunu kendisi kanıtlayamaz; güvence faturalandırması kapalı projedir.

## Sınırlar
Aynı anda 1 iş, günde 10 iş, tur başına 1.000.000 token hedefi (Google adım arasında denetler, biraz aşabilir) ve 30 dakika, dosya 20 MB.
Tur sınırına takılan iş aynı çalışma alanında kendiliğinden sürer, en çok 3 tur; bu günlük 10'dan bir hak sayılır, Google'ın kendi ücretsiz
kotasından her tur ayrı düşer. Durdurulan ya da cevabı kaybolan iş kendiliğinden sürdürülmez.
429/402'de ücretli yola geçilmez, kendiliğinden tekrar gönderilmez. Kayıtlar 24 saat tutulur (Google ücretsiz katmanda 1 gün);
emrin ilk 80 karakteri başlık olarak şifreli saklanır, tamamı saklanmaz. Ücretsiz katmanda Google içeriği inceleyebilir.

## F TV gece bakımı (sahip isteği, 2026-12-26)
F_TV deposundaki `apex-gece.yml` her gece 03:00'te (İstanbul) hatayı bu sunucuya düzelttirir: `POST /owner-test/ftv-gece/emir`, `GET …/emir/:id`,
`GET …/emir/:id/dosya`, `POST /owner-test/ftv-gece/denetim` (`ftv-gece.mjs`). Giriş yalnız o işin GitHub'daki imzalı kimliğiyledir (`github-kimlik.mjs`);
gizli anahtar yoktur, telefon oturumu bu yolları açmaz. Rapordan yalnız biçimi denetlenmiş yığın satırları kabul edilir, serbest yazı ajana gitmez.
Gece emirleri ayrı sayılır (gecede en çok 5), günlük 10 emirden düşmez ve İşlerim'de görünmez. Denetimi ayrı bir ücretsiz Gemini modeli yapar;
cevap veremezse düzeltme geçmez. Yazma ve yayın yetkisi bu sunucuda değildir, F_TV'nin kendi iş akışındadır (F_TV `tools/gece/README.md`).
Sonuç ve aç/kapa düğmesi APEX Test'te Görevler ekranındadır (`cloudflare/owner-test/ftv-gece.mjs`, KV `FTV_GECE`).

## Doğrulama
`node --test src/ownerTest/antigravity.test.mjs` sahte Google yanıtlarıyla çalışır; canlı Google isteği bu testlerde yapılmaz.

Belgeler: https://ai.google.dev/gemini-api/docs/antigravity-agent · https://ai.google.dev/gemini-api/docs/agent-environment ·
https://ai.google.dev/gemini-api/docs/background-execution · https://antigravity.google/docs/faq/
