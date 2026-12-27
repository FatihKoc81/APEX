# APEX Eklentiler — kurulum (sahibin bir kez yapacağı adımlar)

> APEX Test 671'den beri Notion, Todoist ve benzeri hizmetler hiçbir kurulum istemeden "Bağla" ile bağlanır, Takvim ve belgeler telefondan okunur
> (`cloudflare/owner-test/mcp-connectors.mjs`). Aşağıdaki adımlar yalnız kendi uygulama kaydını isteyen Gmail ve Slack ile eski Render sunucusu içindir.

Kod hazır. Her servis, sahibin kendi hesabında oluşturacağı bir giriş anahtarıyla çalışır; anahtarlar yalnız Render'a girilir.
Render: Dashboard → APEX servisi → Environment → Add Environment Variable → kaydet (servis kendini yeniden başlatır).

## Web araması (Tavily, ayda 1000 arama ücretsiz, kart gerekmez)
1. https://app.tavily.com adresinde ücretsiz hesap aç.
2. "API Keys" sayfasındaki `tvly-` ile başlayan anahtarı kopyala.
3. Render'a `TAVILY_API_KEY` = o anahtar.

## Gmail, Google Takvim, Google Drive (tek Google girişi)
1. https://console.cloud.google.com → üstten yeni proje: "APEX".
2. "APIs & Services → Library": Gmail API, Google Calendar API, Google Drive API'yi aç (Enable).
3. "APIs & Services → OAuth consent screen" (Google Auth Platform): User type **External**, uygulama adı APEX, e-posta kendi adresin.
   "Audience / Test users" kısmına kendi Gmail adresini ekle (uygulama "Testing" modunda kalır; yalnız sen girersin).
4. "Credentials → Create credentials → OAuth client ID": tür **Web application**.
   Authorized redirect URI: `https://apex-oknl.onrender.com/auth/google/callback`
5. Çıkan **Client ID** → Render `GOOGLE_OAUTH_CLIENT_ID`, **Client secret** → `GOOGLE_OAUTH_CLIENT_SECRET`.
6. APEX → + → Eklentiler → Gmail / Google Takvim / Google Drive → Bağlan. Google "doğrulanmamış uygulama" uyarısı gösterirse
   "Gelişmiş → APEX'e git (güvenli değil)" ile devam et; bu senin kendi uygulaman.
Not: Testing modunda Google girişi 7 günde bir yenilenmek ister; o zaman Eklentiler'den tekrar Bağlan'a dokun.

## Slack
1. https://api.slack.com/apps → Create New App → From scratch → ad "APEX", kendi çalışma alanın.
2. "OAuth & Permissions" → Redirect URLs: `https://apex-oknl.onrender.com/auth/slack/callback` → Save.
3. Aynı sayfada **User Token Scopes**: `search:read`, `channels:read`, `channels:history`, `groups:read`, `groups:history`, `chat:write`, `users:read`.
4. "Basic Information" → App Credentials: **Client ID** → Render `SLACK_CLIENT_ID`, **Client Secret** → `SLACK_CLIENT_SECRET`.
5. APEX → + → Eklentiler → Slack → Bağlan.

## Güvenlik
- Posta gönderme, takvime etkinlik ekleme ve Slack'e mesaj yazma hiçbir zaman modelin kendisi tarafından yapılmaz: uygulamada
  "Onayını bekliyor" kartı çıkar, ancak **Onayla**'ya dokununca yapılır. Taslak kaydetme, okuma, arama ve yeni (özel) Google
  belgesi oluşturma onaysız çalışır.
- Anahtarlar uygulamada değil, şifreli olarak telefonda tutulur ve yalnız APEX sunucusu açabilir. Eklentiler'de "Bağlantıyı kes"
  bağlantıyı siler.
