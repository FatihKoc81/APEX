"""Uses APEX Test on an emulator the way the owner does: 663 first, then the update in place to the new version. Synthetic data only."""
import os,re,subprocess,sys,time,urllib.request,xml.etree.ElementTree as ET
PKG='com.fatihkoc.apexassistant.test';OLD,NEW,OUT,MODE=sys.argv[1:5];SHARD=int(MODE[6:] or 1) if MODE.startswith('hizmet') else 0;MODE='hizmet' if SHARD else MODE;LAST=MODE=='telefon-son';MODE='telefon' if LAST else MODE;os.makedirs(OUT,exist_ok=True);fails=[];n=[0]
def adb(*a,t=40):
    p=subprocess.run(['adb',*a],text=True,capture_output=True,timeout=t)
    if p.returncode:raise RuntimeError('adb '+a[0]+' '+p.stderr[-200:])
    return p.stdout
def tree():
    for _ in range(4):
        try:
            adb('shell','uiautomator','dump','/sdcard/u.xml');return ET.fromstring(adb('exec-out','cat','/sdcard/u.xml'))
        except (RuntimeError,ET.ParseError,subprocess.TimeoutExpired):time.sleep(1)
    return ET.Element('hierarchy')
def labels(r=None):
    out=[]
    for x in (tree() if r is None else r).iter('node'):
        for k in ('text','content-desc'):
            v=x.attrib.get(k,'').strip()
            if v and v not in out:out.append(v)
    return out
def find(p,enabled=True):
    hits=[x for x in tree().iter('node') if (not enabled or x.attrib.get('enabled')=='true') and any(re.search(p,x.attrib.get(k,'')) for k in ('text','content-desc'))]
    return hits[-1] if hits else None
def wait(p,t=30,enabled=True):
    end=time.time()+t
    while time.time()<end:
        x=find(p,enabled)
        if x is not None:return x
        time.sleep(.7)
    raise RuntimeError('görünmedi: '+p+' | ekranda: '+' / '.join(v[:40] for v in labels()[:25]))
def tap(p,t=30):
    x=wait(p,t);a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(1.2)
def back():adb('shell','input','keyevent','4');time.sleep(1.2)
def swipe(up=True):adb('shell','input','swipe','540','1800' if up else '700','540','700' if up else '1800','350');time.sleep(1)
def scroll_to(p,n=7):
    for _ in range(n):
        if find(p,False) is not None:return
        adb('shell','input','swipe','540','1500','540','900','400');time.sleep(.8)
    wait(p,3,False)
def shot(name):
    n[0]+=1;f=f'{OUT}/{n[0]:02d}-{name}.png';open(f,'wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True,timeout=40).stdout)
    print(f'   [{n[0]:02d}-{name}] '+' / '.join(v.replace('\n',' ')[:90] for v in labels()[:45]),flush=True)
def write(text):
    # Turkish letters need the app's own field: set through the clipboard-free test keyboard is not available, so plain letters are typed.
    x=next(q for q in tree().iter('node') if q.attrib.get('class')=='android.widget.EditText');a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.8)
    adb('shell','input','text',text.replace(' ','%s').replace("'",'').replace('?','\\?'));time.sleep(.6)
def say(text):write(text);tap('^Gönder$');time.sleep(1)
def step(name,f):
    t=time.time()
    try:f();print(f'GEÇTİ  {name} ({time.time()-t:.0f} sn)',flush=True);return True
    except Exception as e:
        fails.append(name);print(f'KALDI  {name}: {str(e)[:600]}',flush=True)
        try:shot('KALDI-'+re.sub(r'\W+','-',name)[:40])
        except Exception:pass
        return False
def start():adb('shell','am','start','-W','-n',PKG+'/com.apex.app.MainActivity');time.sleep(3)
def home():
    for _ in range(5):
        if find('^Menüyü aç$') is not None and find('Sohbete ekle|^Kapat$|^Geri$') is None:return
        back()
    start()
def control(path):urllib.request.urlopen('http://127.0.0.1:18444'+path,timeout=20).read()
def menu(item):tap('^Menüyü aç$');tap(item)
def crash():return [l for l in adb('logcat','-d','-s','AndroidRuntime:E').splitlines() if 'FATAL' in l or 'Exception' in l][:6]

def pair():
    start();shot('giris');tap('cihazını eşleştir');tap('Kurulum isteği oluştur');time.sleep(2);tap('Sunucu hazır, eşleştir');wait('^Menüyü aç$',40);shot('ana-ekran')
def ask_old():say('Turkiyenin baskenti neresi?');time.sleep(8);shot('sohbet')
def walk(tag):
    def drawer():home();tap('^Menüyü aç$');shot(tag+'-menu');back()
    def ext():home();menu('^Eklentiler$');wait('Eklenti ara|eklentide ara',30,False);time.sleep(2);shot(tag+'-eklentiler')
    def tasks():
        home();menu('Hesap ve güvenlik');time.sleep(1);shot(tag+'-ayarlar');scroll_to('emirleri takip et');tap('emirleri takip et');time.sleep(3);shot(tag+'-gorevler')
    def attach():home();tap('^Ekle$');wait('Dosyalar',20,False);shot(tag+'-ek');back()
    def model():home();tap('^Model seç$|^Otomatik|^APEX$');time.sleep(2);shot(tag+'-model-sec')
    def ag():
        home();tap('^Model seç$|^Otomatik|^APEX$');scroll_to('Google Antigravity');tap('Google Antigravity');time.sleep(4);shot(tag+'-antigravity')
    def github():
        home();menu('Hesap ve güvenlik');scroll_to('GitHub çalışma alanı');tap('GitHub çalışma alanı');time.sleep(5);shot(tag+'-github')
    def voice():
        home();tap('Sesli|Ses modu|Canlı ses|Sesle');time.sleep(3);shot(tag+'-ses');back()
    for name,f in [('menü',drawer),('eklentiler',ext),('ayarlar ve görevler',tasks),('ek',attach),('model seçimi',model),('Antigravity',ag),('GitHub çalışma alanı',github),('ses ekranı',voice)]:step(tag+' '+name,f)

if MODE=='eski':
    # The new app with the server that is live today: nothing may crash, and what the server cannot do is said plainly.
    adb('install','-r','-g',NEW,t=180);step('671 eski sunucuyla eşleştirme ve ana ekran',pair);step('671 eski sunucuyla sohbet',ask_old)
    def ext_old():
        home();menu('^Eklentiler$');wait('Takvim ayrıntıları',40,False);shot('671-eski-eklentiler-ust');scroll_to('APEX sunucusu güncellenince');shot('671-eski-eklentiler')
    step('671 eski sunucuyla Eklentiler telefonda çalışanları gösterir',ext_old)
    def conn_old():home();menu('Yapay zekâ|bağlantıları');time.sleep(5);shot('671-eski-baglantilar')
    step('671 eski sunucuyla bağlantılar',conn_old);walk('671-eski');print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)

# ---- Eklentiler: every one of them, connect, real work, still connected after the app is closed, disconnect ----
def top():return re.search(r'(?:topResumedActivity|mResumedActivity|ResumedActivity)[^\n]*? (\S+/\S+)',adb('shell','dumpsys','activity','activities')).group(1)
def in_app():return top().startswith(PKG+'/')
def exts():
    home();menu('^Eklentiler$');wait('eklentide ara',30,False);time.sleep(1.5)
def only(name):
    x=next(q for q in tree().iter('node') if q.attrib.get('class')=='android.widget.EditText');a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6)
    adb('shell','input','keyevent','KEYCODE_MOVE_END');adb('shell','input','keyevent',*(['67']*24));adb('shell','input','text',name.replace(' ','%s'));time.sleep(.7)
    if 'mInputShown=true' in adb('shell','dumpsys','input_method'):back()
def button(title,action):return '^'+re.escape(title)+' '+action+'$'
def consent(title):
    """What the owner does in the browser: the service's page, "İzin ver", and back in APEX."""
    end=time.time()+40
    while in_app() and time.time()<end:time.sleep(.5)
    assert not in_app(),title+': izin sayfası açılmadı';where=top()
    for _ in range(12):
        if find('Izin ver',False) is not None:break
        time.sleep(1)
    else:shot('izin-sayfasi-okunamadi-'+title.split()[0])
    page=[v for v in labels() if 'Izin ver' in v or '.com' in v or '.' in v][:3]
    if title=='Notion':shot('671-izin-sayfasi')
    adb('shell','input','tap','540','1300');end=time.time()+9;auto=True
    while not in_app() and time.time()<end:time.sleep(.5)
    if not in_app():auto=False;shot('671-donus-'+title.split()[0]);tap("APEX.e d[oö]n",20);time.sleep(2)
    assert in_app(),title+': uygulamaya dönülmedi, önde '+top()
    return f'{where.split("/")[0]} {page} dönüş '+('kendiliğinden' if auto else 'düğmeyle')
def reopen():adb('shell','am','force-stop',PKG);start();wait('^Menüyü aç$',30)
def cut(title):
    tap(button(title,'Yönet'));tap('^Bağlantıyı kes$');tap('^Ayır$|^Bağlantıyı kes$');wait(re.escape(title)+' ayrıldı',30,False)
def allext():
    exts();last=(0,0);end=time.time()+90
    while time.time()<end and last[1]<6:
        n=next((int(m.group(1)) for m in (re.match(r'(\d+) eklentide ara',v) for v in labels()) if m),0);last=(n,last[1]+1 if n==last[0] else 0);time.sleep(1.5)
    print('   eklenti sayısı:',last[0]);assert last[0]>=20,last
    shot('671-eklentiler');swipe();shot('671-eklentiler-2');swipe();shot('671-eklentiler-3')
    bad=[v for v in labels() if 'Resmî site' in v];assert not bad,bad
def notion():
    exts();only('Notion');tap(button('Notion','Bağla'));print('   ',consent('Notion'));wait('Notion bağlandı',40,False);shot('671-notion-bagli')
    tap(button('Notion','Yönet'));shot('671-notion-ayrinti');tap('^Sohbette dene$');tap('^Gönder$');wait('Üç kayıt var',40,False);shot('671-notion-sohbet')
    say('Notion icinde alisveris sayfasi ekle');wait('“onayla” yaz',40,False);shot('671-notion-onay');say('onayla');wait('Alışveriş sayfası eklendi',40,False);shot('671-notion-eklendi')
    reopen();exts();only('Notion');wait(button('Notion','Yönet'),30);shot('671-notion-yeniden-acilis');cut('Notion');wait(button('Notion','Bağla'),20);shot('671-notion-ayrildi')
OTHERS=['Todoist','Linear','Airtable','monday.com','Jira ve Confluence','Calendly','Miro','Gamma','Dropbox','Sentry','Netlify','Supabase','Hugging Face','Türk Hava Yolları']
def titled():
    out=[]
    exts();tap('^Tümü$')
    for _ in range(9):
        for v in labels():
            m=re.match(r'(.+) ayrıntıları$',v)
            if m and m.group(1) not in out:out.append(m.group(1))
        adb('shell','input','swipe','540','1700','540','1000','300');time.sleep(.8)
    return out
seen=[]
PHONE={'GitHub','Takvim','Web araştırması','Drive ve belgeler','Google Antigravity','E-posta','Haritalar','PDF belge','Paylaş','WhatsApp','Notion'}
def ascii(t):return ''.join({'ü':'u','ö':'o','ç':'c','ş':'s','ğ':'g','ı':'i','İ':'I'}.get(c,c) for c in t)
def one(title):
    def f():
        exts();word=re.sub(r'[^A-Za-z. ].*','',title).strip() or title.split()[-1];word=word if ascii(title)==title else 'Hava';only(word);tap(button(title,'Bağla'));how=consent(title);wait(re.escape(title)+' bağlandı',40,False)
        tap(button(title,'Yönet'));tap('^Sohbette dene$');tap('^Gönder$');wait('Üç kayıt var',40,False)
        reopen();exts();only(word);wait(button(title,'Yönet'),30);cut(title);wait(button(title,'Bağla'),20);print('   ',title,how)
    return f
def denied():
    exts();only('Todoist');tap(button('Todoist','Bağla'));time.sleep(5);adb('shell','am','start','-n',PKG+'/com.apex.app.MainActivity');time.sleep(2);wait('Todoist bağlanmadı',50,False);shot('671-izin-verilmedi')
def github():
    exts();only('GitHub')
    if find(button('GitHub','Bağla')) is not None:tap(button('GitHub','Bağla'));wait('GitHub bağlandı',40,False)
    cut('GitHub');shot('671-github-ayrildi');reopen();exts();only('GitHub');tap(button('GitHub','Bağla'));wait('GitHub bağlandı',40,False);shot('671-github-bagli-eklenti');tap(button('GitHub','Yönet'));tap('^Depolarımı aç$');wait('FatihKoc81/F_TV',40,False)
def web():
    exts();only('Web');tap(button('Web araştırması','Bağla'));wait('Web araştırması açıldı',30,False);home();say('internette ara: Duzce hava durumu');wait('hava güneşli',40,False);shot('671-web-arastirma');reopen();exts();only('Web');cut('Web araştırması')
def calendar():
    now=int(time.time()*1000);sync="content://com.android.calendar/calendars?caller_is_syncadapter=true\\&account_name=apex\\&account_type=LOCAL"
    adb('shell','content','insert','--uri',sync,'--bind','account_name:s:apex','--bind','account_type:s:LOCAL','--bind','name:s:apex','--bind','calendar_displayName:s:apex','--bind','calendar_access_level:i:700','--bind','visible:i:1','--bind','sync_events:i:1','--bind','ownerAccount:s:apex')
    cid=re.search(r'_id=(\d+)[^\n]*apex',adb('shell','content','query','--uri','content://com.android.calendar/calendars','--projection','_id:account_name')).group(1);a=now+86400000
    adb('shell','content','insert','--uri','content://com.android.calendar/events','--bind','calendar_id:i:'+cid,'--bind','title:s:Disci','--bind','dtstart:l:'+str(a),'--bind','dtend:l:'+str(a+3600000),'--bind','eventTimezone:s:Europe/Istanbul')
    adb('shell','pm','revoke',PKG,'android.permission.READ_CALENDAR');start();home();say('yarin takvimimde ne var');wait('Takvimin bağlı değil',20,False)
    exts();only('Takvim');tap(button('Takvim','Bağla'));tap('^(Allow|İzin ver|ALLOW|İZİN VER)$',20);wait('Takvim bağlandı',20,False);tap(button('Takvim','Yönet'));wait('Disci',20,False);shot('671-takvim');reopen()
    say('bu hafta takvimimde ne var');wait('takviminde',20,False);say('yarin takvimimde ne var');wait('Yarın takviminde 1 etkinlik var',20,False);wait('Disci',5,False);shot('671-takvim-sohbet')
    say('takvime ekle: yarin 15:30 toplanti');time.sleep(3);print('    takvim ekleme ekranı:',top());assert not in_app() or find('bulunamadı',False) is not None,'takvim açılmadı';shot('671-takvim-ekle');back();back();start();exts();only('Takvim');wait(button('Takvim','Yönet'),20);cut('Takvim')
def document():
    adb('push','/tmp/sozlesme.txt','/sdcard/Download/sozlesme.txt');adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Download/sozlesme.txt')
    exts();only('Drive');tap(button('Drive ve belgeler','Aç'));time.sleep(3);shot('671-belge-sec')
    if find('^sozlesme.txt$') is None:
        tap('Show roots|Kökleri göster|Kök');time.sleep(1);tap('^Downloads$|^İndirilenler$|^Download$');time.sleep(2)
    tap('^sozlesme.txt$');wait('Belge okundu',30,False);shot('671-belge-soru');tap('^Sor$');wait('Aylık kira 12.000 lira',40,False);shot('671-belge-cevap')
open('/tmp/sozlesme.txt','w').write('Kira sozlesmesi. Aylik kira 12.000 liradir. Depozito iki kiradir.\n')
def phone():
    home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);exts();only('PDF');tap(button('PDF belge','Aç'));wait('İndirilenler klasöründe',30,False);assert '.pdf' in adb('shell','ls','-R','/sdcard/Download');shot('671-pdf')
    for title,word in [('E-posta','posta'),('Paylaş','Payl')]:
        exts();only(word);tap(button(title,'Aç'));time.sleep(3);w=top();print('   ',title,'açılan:',w);assert w and (not in_app() or find('bulunamadı',False) is not None),title;back();start()
    exts();only('Harita');tap(button('Haritalar','Aç'));time.sleep(1);write('Duzce');tap('^Aç$');time.sleep(3);print('    Haritalar açılan:',top());shot('671-harita');start();home()
    exts();only('Whats');assert find('WhatsApp',False) is None or find('^WhatsApp ayrıntıları$') is None,'WhatsApp kurulu değilken listede';only('Antigravity');tap(button('Google Antigravity','Yönet'));tap('Antigravity’yi aç');time.sleep(3);shot('671-antigravity-eklentiden')
def picker():home();tap('^Model seç$|^Otomatik|^APEX$');time.sleep(1.5);shot('671-model-sec-dugmeler');[wait(x,5) for x in ('^Ekibe iş ver$','^Google Antigravity','^Bağlantılar ve aylık sınır$')];tap('^Bağlantılar ve aylık sınır$');wait('Yapay zekâ bağlantıları',20,False);back()

if MODE in ('hizmet','telefon'):
    adb('install','-r','-g',NEW,t=180);step('671 eşleştirme ve ana ekran',pair);control('/new');time.sleep(2);start();home()
    step('671 Eklentiler listesi açılıyor, ölü düğme yok',allext)
if MODE=='hizmet':
    first=SHARD!=1 or step('671 Notion: bağlan, oku, onayla ekle, uygulamayı kapat aç, ayır',notion)
    step('671 listedeki bütün eklentiler sayıldı',lambda:seen.extend(titled()));print('   listede:',', '.join(seen))
    for t in [x for x in seen if x not in PHONE][SHARD-1::3][:None if first else 1]:step('671 '+t+': bağlan, iş yap, kapat aç, ayır',one(t))
    if SHARD==3:step('671 izin vermeden dönünce bağlı görünmez',denied)
if MODE=='telefon':
    LAST or step('671 GitHub: ayır, kapat aç, bağla, depolar',github)
    LAST or step('671 Web araştırması: aç, sor, kapat aç, kapat',web)
    LAST or step('671 Takvim: izin, oku, sohbette sor, ekle, kapat aç, ayır',calendar)
    LAST or step('671 Drive ve belgeler: dosya seç, sor, cevap sohbette',document)
    step('671 telefon eklentileri: PDF, e-posta, paylaş, harita, Antigravity',phone)
    step('671 model listesinde alt düğmeler görünüyor',picker)
if MODE in ('hizmet','telefon'):
    print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)
adb('install','-r','-g',OLD,t=180)
step('663 eşleştirme ve ana ekran',pair)
step('663 sohbet (canlıdaki sunucu 662)',ask_old)
if MODE=='once':
    walk('663');print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(0)
def gece_old():say('gece isi ne oldu');time.sleep(5);shot('663-gece-isi')
step('663 gece işi sorusu',gece_old)
control('/new');time.sleep(2)
def ask_mixed():home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);shot('663-yeni-sunucu-sohbet')
step('663 uygulaması, yeni sunucu: sohbet cevap verir',ask_mixed)
before=adb('shell','dumpsys','package',PKG);adb('install','-r','-g',NEW,t=180);after=adb('shell','dumpsys','package',PKG)
def upgraded():
    g=lambda s,k:re.search(k+r'=(\S.*)',s).group(1).strip()
    assert g(before,'firstInstallTime')==g(after,'firstInstallTime');assert re.search('versionCode=663',before) and not re.search('versionCode=663',after),'sürüm değişmedi'
    start();wait('^Menüyü aç$',30);assert find('cihazını eşleştir') is None;shot('671-ilk-acilis');tap('^Menüyü aç$');wait('(?i)baskenti',15,False);back()
step('671, 663’ün üstüne kuruldu: oturum ve sohbetler duruyor',upgraded)
def chat():home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);time.sleep(1);shot('671-sohbet')
step('671 sohbet ücretsiz modelle cevap verir',chat)
def gece():say('gece isi ne oldu');wait('F TV gece bakımı açık',30,False);shot('671-gece-isi');say('gece isini durdur');wait('kapalı',30,False);say('gece isini baslat');time.sleep(3);shot('671-gece-durdur-baslat')
step('671 gece işi sohbette',gece)
def links():
    home();menu('Yapay zekâ|bağlantıları');wait('Hesapların hazır',40,False);time.sleep(1);shot('671-baglantilar');swipe();shot('671-baglantilar-alt');swipe(False);swipe(False)
    tap('^Hepsini bağla$');wait('Kimi bağlandı ve gerçek',60,False);time.sleep(1);shot('671-baglandi')
step('671 bağlantılar: hepsini bağla',links)
def budget():
    tap('^Aylık sınır seç$');time.sleep(1);write('5');shot('671-sinir');x=[q for q in tree().iter('node') if q.attrib.get('checkable')=='true'][-1];a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6);tap('^Kaydet$');wait('Aylık sınırın 5,00',30,False);shot('671-sinir-sonra')
step('671 aylık sınırı kullanıcı seçer',budget)
def team():home();menu('^Ekibim$');wait('Depo Nöbetçisi|Kendi başına',40,False);time.sleep(1);shot('671-ekip-bos');swipe();swipe();shot('671-botlar')
step('671 ekip ve botlar ekranı',team)
def work():
    control('/grant');home();say('F TV uygulamasinda kumanda dugmesini duzelt kod yaz');time.sleep(3);shot('671-is-verildi');menu('^Ekibim$')
    seen=set();end=time.time()+100
    while time.time()<end:
        l=' '.join(labels())
        for k,p in [('kimi','Kimi, işi böler ve dağıtır. Çalışıyor'),('yaz','Ergo, kodu yazar. Çalışıyor'),('incele','Muse, inceler. Çalışıyor'),('bitir','Kimi, denetler, eksiği geri gönderir. Çalışıyor'),('son','Tamamlandı')]:
            if k not in seen and p in l:seen.add(k);shot('671-canli-'+k)
        if 'son' in seen:break
        time.sleep(1)
    assert {'yaz','son'}<=seen,'görülen aşamalar: '+str(seen)
    wait('Kumanda düğmesi düzeldi',15,False)
    home();wait('Kumanda düğmesi düzeldi',40,False);wait('Harcanan: ',10,False);shot('671-is-bitti')
step('671 tek cümle: Kimi böler, Ergo yazar, DeepSeek dener, Muse inceler',work)
def repo():
    home();menu('Hesap ve güvenlik');scroll_to('GitHub çalışma alanı');tap('GitHub çalışma alanı');wait('FatihKoc81/F_TV',40,False);shot('671-github-bagli')
step('671 GitHub bağlı ve depolar listeleniyor',repo)
walk('671')
def zipped():
    home();tap('^Model seç$|^Otomatik|^APEX$');scroll_to('Google Antigravity');tap('Google Antigravity');tap('^Yeni emir$');wait('Emri gönder',30,False);write('Basit bir top oyunu yap');back() if find('^Emri gönder$') is None else None
    tap("Emrim Google'a gidebilir");tap('^Emri gönder$');time.sleep(3);shot('671-antigravity-calisiyor')
    end=time.time()+60
    while time.time()<end and 'zip' not in adb('shell','ls','-R','/sdcard/Download'):time.sleep(3)
    shot('671-antigravity-bitti');assert 'zip' in adb('shell','ls','-R','/sdcard/Download'),'Antigravity dosyası İndirilenler’de yok'
step('671 Antigravity dosyası İndirilenler’e indi',zipped)
print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)
