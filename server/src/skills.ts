// APEX skills ("Skiller", owner request 2026-12-20: "Web araması butonu Eklentiler ve Skiller olarak yan yana iki buton olsun").
//
// A skill is a packaged way of doing one kind of job, like Claude's skills: a short name the owner taps in the app, which puts
// "/<id> " in the composer, and instructions that go to the lanes (Kimi plans, Ergo writes the code) whenever an order starts
// with that tag. Task skills run as a task (GitHub work, APK); chat skills only shape a normal answer. The list comes from the
// server, so a new skill needs no new APK.

export type Skill = {
  id: string; name: string; description: string;
  /** What the app puts in the composer; the owner writes the rest. */
  prefill: string;
  /** true: runs as an APEX task (CEO → managers → executor); false: a normal chat answer. */
  task: boolean;
  /** Extra rules for the model(s) doing the job. */
  instructions: string;
  /** Extensions the skill needs (see connectors.ts). */
  needs: string[];
};

export const SKILLS: Skill[] = [
  {
    id: "yeni-uygulama", name: "Yeni uygulama", task: true, needs: ["github"],
    description: "Tarif ettiğin Android uygulamasını yeni bir depoda sıfırdan kurar ve APK'sını verir.",
    prefill: "/yeni-uygulama ",
    instructions: "SKILL yeni-uygulama: create_repo ile kısa, küçük harfli, tireli adla yeni depo aç; Kotlin + Jetpack Compose, tek aktivite, " +
      "çalışan eksiksiz dosyaları write_files ile yaz; APK üreten .github/workflows/android.yml ekle (imzalı debug APK'yı release olarak yayınlar); " +
      "README'de ne yaptığını Türkçe yaz. Bitince depo ve APK sürümü bağlantısını ver.",
  },
  {
    id: "apk", name: "APK derle", task: true, needs: ["github"],
    description: "Seçtiğin projenin son halinden yeni APK derletir ve indirme bağlantısını getirir.",
    prefill: "/apk ",
    instructions: "SKILL apk: emirde adı geçen depoda (yoksa APEX) Android derleme iş akışını dispatch_workflow ile başlat; kod değiştirme. " +
      "Derleme bitince release'teki APK bağlantısını ver; derleme hata verirse hatanın ilk satırını yaz.",
  },
  {
    id: "hata", name: "Hata düzelt", task: true, needs: ["github"],
    description: "Anlattığın hatayı ilgili depoda bulur, düzeltir, test eder ve yeni APK'yı verir.",
    prefill: "/hata ",
    instructions: "SKILL hata: önce read_file ile hatanın kaynağını bul, nedenini tek cümleyle not et; yalnız gereken satırları edit_file ile değiştir; " +
      "ilgili test varsa güncelle; PR aç. İlgisiz dosyaya dokunma. Sonuçta neden ve ne değiştiğini iki cümleyle yaz.",
  },
  {
    id: "gelistir", name: "Özellik ekle", task: true, needs: ["github"],
    description: "Bir uygulamana istediğin özelliği ekler, derler ve yeni sürümü verir.",
    prefill: "/gelistir ",
    instructions: "SKILL gelistir: mevcut kodu oku, var olan yapıya uyan en küçük değişiklikle özelliği ekle; kullanıcı metinleri Türkçe; " +
      "PR aç ve APK bağlantısını ver.",
  },
  {
    id: "incele", name: "Kod incele", task: true, needs: ["github"],
    description: "Bir deponun kodunu okur; hataları, riskleri ve iyileştirmeleri önem sırasıyla listeler. Kod değiştirmez.",
    prefill: "/incele ",
    instructions: "SKILL incele: yalnız list_files/read_file kullan, hiçbir dosyayı değiştirme. En önemli 5 bulguyu dosya:satır ile, " +
      "neden önemli olduğu ve önerilen düzeltmeyle yaz.",
  },
  {
    id: "gorsel", name: "Görsel oluştur", task: false, needs: [],
    description: "Tarif ettiğin görseli çizer ve sohbette gösterir. Ücretsiz çizer; sonuna “Open yapsın” yazarsan OpenAI çizer (ücretli).",
    prefill: "/gorsel ",
    instructions: "SKILL gorsel: görsel çizilir (images.ts).",
  },
  {
    id: "ara", name: "Web'de ara", task: false, needs: ["web_search"],
    description: "Güncel bilgiyi internetten arar, kaynaklarıyla birlikte özetler.",
    prefill: "/ara ",
    instructions: "SKILL ara: web_search aracıyla ara, en fazla 5 kaynağa dayan, her bilginin yanına kaynağını yaz.",
  },
  {
    id: "belge", name: "Belge yaz", task: false, needs: [],
    description: "Rapor, mektup, dilekçe, sözleşme taslağı gibi belgeleri yazar ve dosya olarak verir.",
    prefill: "/belge ",
    instructions: "SKILL belge: istenen belgeyi Türkçe, başlıklı ve düzenli yaz; sonunda ```dosya:belge.md bloğu olarak da ver. " +
      "Bilmediğin kişisel bilgileri [ ] içinde boş bırak, uydurma.",
  },
  {
    id: "ozetle", name: "Özetle", task: false, needs: [],
    description: "Yapıştırdığın metni veya eklediğin dosyayı kısa ve maddeli özetler.",
    prefill: "/ozetle ",
    instructions: "SKILL ozetle: önce tek cümlelik ana fikir, sonra en fazla 6 madde; tarihleri, tutarları ve isimleri aynen koru; yorum katma.",
  },
];

/** The skill an order starts with ("/apk ARENA" → apk), if any. */
export function skillFor(text: string): Skill | undefined {
  const m = String(text || "").trim().match(/^\/([a-zçğıöşü-]+)/i);
  if (!m) return undefined;
  const id = m[1].toLocaleLowerCase("tr");
  return SKILLS.find(s => s.id === id);
}

/** Public list for the app (no instructions: those are for the models). */
export function listSkills() {
  return SKILLS.map(({ instructions: _i, ...s }) => s);
}
