# APEX Test 666

Bu belge Test 665 üzerindeki uzman hattı değişikliklerini açıklar. Önceki V2 belgesinin Claude ve yedek model bilgileri bu sürüm için geçersizdir.

Kimi planı ve son değerlendirmeyi yapar. Sunucudaki görev motoru bağımlılıkları izler. Ergo ilk kod önerisini üretir. Doğrulanmış başarısızlıkta aynı kapsam önce DeepSeek'e, ardından yetkiliyse Opus'a gider. DeepSeek'in yazdığı kodu Ergo, diğerlerini DeepSeek kontrol eder. Muse araştırma ve yaratıcı analiz içindir. Faturalandırması belirsiz çağrı yinelenmez. İki belirsiz sonuçtan sonra o sağlayıcı iki dakika bekler.

Görsel için varsayılan Nano Banana'dır. FLUX kullanmak için görsel isteğinde FLUX yazılır. Tripo bağımsız 3B işleri paralel yürütebilir. Bir görseli referans alacaksa görselin doğrulanmasını ve ayrı paylaşım iznini bekler.

## Test ortamı

Mevcut kimi-specialists-v2 profili, kalıcı ortak koordinatör, sağlayıcı doğrulamaları ve bütçe sınırları korunur. Yeni FLUX bağlantısı flux_pro, flux-pro-1.1 ve APEX_CF_TEST_FLUX_KEY kullanır. Opus için claude_opus, claude-opus-5-6 ve APEX_CF_TEST_CLAUDE_OPUS_KEY gerekir. Model erişimini ve maliyetleri sağlayıcı hesaplarında ayrıca doğrulayın. Anahtarları kaynak dosyalarına koymayın. Test 666 iş akışı Worker dağıtmaz, gerçek model çağırmaz ve imzalama anahtarlarına erişmez.

## Android paketleri

APEX_CF_TEST_GITHUB_CI_PROFILES içindeki denetlenmiş hedef depo kaydında android.workflow iş akışı dosyasının tam depo yolunu, android.check zorunlu GitHub Actions iş adını, android.signerSha256 beklenen imza sertifikasının küçük harfli 64 haneli SHA-256 değerini tutar. GitHub uygulaması Actions okumaya yetkili olmalıdır.

Yalnızca güvenilir derleme hattında, imzalama sonrasında, aşağıdaki örneği kullanın. Doğrulama betiğini sabitlenmiş güvenilir kaynaktan alın. Aday kodun çalıştığı işe imza anahtarı vermeyin. AAB için aynı adımları ayrı bir kimlik ve dosya yolu ile uygulayın.

```yaml
- id: verify_package
  env:
    SIGNER_SHA256: ${{ vars.SIGNER_SHA256 }}
    APKSIGNER: ${{ env.ANDROID_HOME }}/build-tools/36.0.0/apksigner
  run: bash trusted/verify-android-output.sh output/app.apk
- uses: actions/upload-artifact@v4
  with:
    name: ${{ steps.verify_package.outputs.artifact }}
    path: output/app.apk
    if-no-files-found: error
```

Sunucu iş akışının bildirdiği imza ve dosya özetini ilgili commit, dal, çalıştırma ve deneme numarasıyla eşleştirir. ZIP dosyasının özeti ayrı tutulur. Cihazdaki bağlantı GitHub arşivini açar. Mağazaya otomatik yayın yapılmaz.
