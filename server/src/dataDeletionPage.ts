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

export const PLAY_DELETION_SCRIPT_PATH = `${DATA_DELETION_PATH}/app.js`;
export const playDataDeletionPage = (clientId: string, ownerSetup = false) => `<!doctype html>
<html lang="tr">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>APEX | Hesabı kalıcı olarak sil</title>
<script src="https://accounts.google.com/gsi/client" defer></script>
<script src="${PLAY_DELETION_SCRIPT_PATH}" defer></script>
</head>
<body>
<main id="delete-page" data-owner-setup="${ownerSetup}" data-client-id="${/^[a-zA-Z0-9_-]+\.apps\.googleusercontent\.com$/.test(clientId) ? clientId : ""}">
<h1 id="delete-title">APEX hesabını sil</h1><p id="owner-info" hidden>Yalnızca APEX sahibinin Google hesabını seçin. Bu sayfa sahip yetkisi vermez.</p><section id="delete-info">
<p>FK Game'in APEX Android uygulaması (<code>com.fatihkoc.apexassistant</code>) için hesabınızı, uygulama yüklü olmasa da buradan silebilirsiniz.</p>
<p>APEX'e girişte kullandığınız Google hesabını seçin. Ardından silmeyi ayrıca onaylayın. Bu işlem APEX Play hesabınızı, sunucuda kayıtlı kişisel sağlayıcı anahtarlarınızı ve oturumlarınızı siler. İşlem geri alınamaz.</p>
<p>Bu işlem Google hesabınızı, cihazınızdaki çevrimdışı kopyaları veya üçüncü taraf hizmetlerdeki kayıtları silmez.</p>
</section><button type="button" id="delete-begin">Google ile kimliğimi doğrula</button>
<div id="delete-google"></div>
<button type="button" id="delete-confirm" hidden>APEX hesabımı kalıcı olarak sil</button>
<p id="delete-status" role="status" aria-live="polite"></p>
<noscript>Hesabınızı silmek için tarayıcınızda JavaScript'in açık olması gerekir.</noscript>
<p><a href="${privacyPolicy}">APEX gizlilik politikası</a> · Destek: <a href="mailto:${privacyEmail}">${privacyEmail}</a></p>
</main>
</body>
</html>`;

export const playDeletionScript = `"use strict";
(() => {
  const page = document.getElementById("delete-page");
  const begin = document.getElementById("delete-begin");
  const googleButton = document.getElementById("delete-google");
  const confirm = document.getElementById("delete-confirm");
  const status = document.getElementById("delete-status");
  const ownerSetup = page.dataset.ownerSetup === "true";
  if (ownerSetup) {
    document.getElementById("delete-title").textContent = "APEX sahip doğrulaması";
    document.getElementById("delete-info").hidden = true;
    document.getElementById("owner-info").hidden = false;
  }
  let token, deadline = 0, generation = 0, finished = false;
  const send = (route, body) => fetch(route, {
    method: "POST", credentials: "omit", cache: "no-store", redirect: "error",
    headers: { "Content-Type": "application/json" }, body: JSON.stringify(body)
  });
  function reset(message) {
    generation++;
    token = undefined;
    googleButton.replaceChildren();
    begin.disabled = false;
    confirm.disabled = false;
    confirm.hidden = true;
    status.textContent = message;
  }
  begin.addEventListener("click", async () => {
    if (finished || begin.disabled) return;
    reset("");
    begin.disabled = true;
    const current = generation;
    try {
      const gis = window.google?.accounts?.id;
      if (!gis || !page.dataset.clientId) throw new Error();
      const started = Date.now();
      const response = await send("/play/auth/challenge", { purpose: ownerSetup ? "signin" : "delete" });
      const challenge = await response.json();
      if (generation !== current) return;
      if (!response.ok || !/^[A-Za-z0-9_-]{43}$/.test(challenge.nonce)
          || !Number.isInteger(challenge.expiresIn) || challenge.expiresIn < 1 || challenge.expiresIn > 300) throw new Error();
      deadline = started + 1000 * challenge.expiresIn;
      gis.initialize({
        client_id: page.dataset.clientId, nonce: challenge.nonce,
        ux_mode: "popup", auto_select: false, context: "signin",
        callback: async (result) => {
          if (finished || generation !== current || token) return;
          if (typeof result?.credential !== "string" || !result.credential || Date.now() >= deadline) {
            reset("Doğrulama sona erdi. Yeniden deneyin."); return;
          }
          if (ownerSetup) {
            begin.disabled = true;
            googleButton.replaceChildren();
            try {
              const r = await send("/play/auth/google", { idToken: result.credential });
              const profile = await r.json();
              if (r.ok && typeof profile.token === "string") void fetch("/play/auth/logout", {
                method:"POST", credentials:"omit", cache:"no-store", redirect:"error",
                headers: { Authorization: "Bearer " + profile.token }
              }).catch(() => {});
              if (!r.ok || typeof profile.ownerEnrollmentSubject !== "string" ||
                  !/^[A-Za-z0-9_-]{6,255}$/.test(profile.ownerEnrollmentSubject)) throw new Error();
              finished = true;
              status.textContent = "APEX_PLAY_OWNER_SUB: " + profile.ownerEnrollmentSubject;
            } catch { reset("Sahip kimliği doğrulanamadı."); }
            return;
          }
          token = result.credential;
          googleButton.replaceChildren();
          confirm.hidden = false;
          status.textContent = "Google doğrulaması alındı. Hesabı silmek için kalıcı silme düğmesine basın.";
          confirm.focus();
        }
      });
      gis.renderButton(googleButton, {type:"standard", theme:"outline", size:"large", locale:"tr"});
      begin.disabled = false;
      status.textContent = "Aşağıdaki Google düğmesinden APEX hesabınızı seçin.";
    } catch {
      if (generation === current) reset("Google doğrulaması başlatılamadı. Biraz sonra yeniden deneyin.");
    }
  });
  confirm.addEventListener("click", async () => {
    if (finished || confirm.disabled || !token) return;
    if (Date.now() >= deadline) { reset("Doğrulama sona erdi. Yeniden deneyin."); return; }
    begin.disabled = true;
    confirm.disabled = true;
    const proof = token;
    token = undefined;
    try {
      const response = await send("/play/auth/delete-account", { confirm: true, idToken: proof });
      const result = await response.json();
      if (!response.ok || result.ok !== true) throw new Error();
      finished = true;
      confirm.hidden = true;
      status.textContent = result.deletionPending === true ? "Silme isteğiniz kabul edildi. Sunucudaki veriler yeniden başlatma sırasında temizlenecek." : "APEX hesabınız ve sunucudaki ilişkili hesap verileri silindi.";
    } catch {
      reset("Silme işlemi doğrulanamadı. Yeniden doğrulayarak tekrar deneyin.");
    }
  });
})();
`;
