/** Public request instructions. This endpoint neither accepts credentials nor deletes data. */
export const DATA_DELETION_PATH = "/privacy/data-deletion";

const privacyEmail = "fatihkoc7@gmail.com";
const privacyPolicy = "https://fk-game-gizlilik.bluechipmunk4.chatgpt.site/apex/";
const requestEmail = `mailto:${privacyEmail}?subject=${encodeURIComponent("APEX — veri silme talebi")}`;

export const dataDeletionPage = `<!doctype html>
<html lang="tr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>APEX | Veri silme talebi</title>
</head>
<body>
<main>
<h1>APEX veri silme talebi</h1>
<p>Bu sayfa FK Game tarafından yayımlanan APEX Android uygulaması (<code>com.fatihkoc.apexassistant</code>) içindir. Uygulama yüklü olmasa da talep gönderebilirsiniz.</p>
<h2>Talep nasıl gönderilir?</h2>
<ol>
  <li><a href="${requestEmail}">Silme talebi için e-posta oluştur</a> veya <a href="mailto:${privacyEmail}">${privacyEmail}</a> adresine <strong>APEX — veri silme talebi</strong> konusuyla yazın.</li>
  <li>APEX hesabınızı veya cihaz kaydınızı ve ilgili kişisel verileri mi, yalnızca belirli verileri mi silmek istediğinizi belirtin. Belirli kayıtlar için veri türünü ve yaklaşık tarihi yazabilirsiniz. Parolanızı, davet kodunuzu, doğrulama kodunuzu, cihaz anahtarınızı veya erişim belirtecinizi göndermeyin.</li>
  <li>FK Game, talebi değerlendirmeden önce kaydın size ait olduğunu doğrulamak için sizinle e-posta üzerinden iletişime geçer. Bu sayfayı açmak veya e-posta taslağı oluşturmak tek başına talep göndermez ya da veri silmez.</li>
</ol>
<h2>Kapsam</h2>
<p>Doğrulama sonrasında, sizinle ilişkilendirilebilen APEX hesap, cihaz ve kayıt bilgileri ile APEX’in sakladığı ilgili kişisel içerik (ör. görev içerikleri veya yüklemeler) talep kapsamında değerlendirilir. Güvenlik veya yasal yükümlülük nedeniyle tutulması gereken kayıtlar silme dışında kalabilir. Silinen veya saklanan veri türleri ve geçerli saklama süresi ya da ölçütü talep yanıtında bildirilir.</p>
<p>Talep Google, GitHub veya Slack hesabınızı silmez. Bu hizmetlere doğrudan aktarılan veriler için ilgili sağlayıcıya başvurmanız gerekebilir. Cihazdaki sohbet geçmişinizi APEX’in geçmiş bölümünden yönetebilirsiniz; cihaz verisini temizlemek tek başına sunucu kaydını silmez.</p>
<p><a href="${privacyPolicy}">APEX gizlilik politikası</a></p>
</main>
</body>
</html>`;
