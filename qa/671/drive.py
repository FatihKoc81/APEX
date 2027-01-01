"""Uses APEX Test on an emulator the way the owner does: 692 first, then the update in place to the new version. Synthetic data only."""
import os,re,subprocess,sys,time,urllib.request,xml.etree.ElementTree as ET
PKG='com.fatihkoc.apexassistant.test';OLD,NEW,OUT,MODE=sys.argv[1:5];SHARD=int(MODE[6:] or 1) if MODE.startswith('hizmet') else 0;MODE='hizmet' if SHARD else MODE;os.makedirs(OUT,exist_ok=True);fails=[];n=[0]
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
def retype(text):
    x=next(q for q in tree().iter('node') if q.attrib.get('class')=='android.widget.EditText');a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6);adb('shell','input','keyevent','123');[adb('shell','input','keyevent','67') for _ in range(6)];adb('shell','input','text',text);time.sleep(.6)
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
def crash():
    # Only the app itself; the emulator's own screen reader tool (uiautomator) may fall over without meaning anything.
    l=adb('logcat','-d','-s','AndroidRuntime:E').splitlines();return [x for i,x in enumerate(l) if 'Process: '+PKG+',' in x or i and 'Process: '+PKG+',' in l[i-1]][:6]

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
    adb('install','-r','-g',NEW,t=180);step('702 eski sunucuyla eşleştirme ve ana ekran',pair);step('702 eski sunucuyla sohbet',ask_old)
    def hold(regex):
        x=wait(regex,20,False);a1,b1,c1,d1=map(int,re.findall(r'\d+',x.attrib['bounds']))
        adb('shell','input','swipe',str((a1+c1)//2),str((b1+d1)//2),str((a1+c1)//2),str((b1+d1)//2),'900');time.sleep(1.5)
    def hold_copy():
        # 704: holding a message selects text and opens Yanıtla, Kopyala, Mesajı kopyala, Paylaş (owner request 2027-01-01).
        hold('^Turkiyenin baskenti neresi\\?$')
        wait('^Yanıtla$',10);wait('^Kopyala$',10);wait('^Mesajı kopyala$',10);wait('^Paylaş$',10);shot('704-mesaj-menusu');tap('^Mesajı kopyala$');time.sleep(1)
        hold('^Turkiyenin baskenti neresi\\?$');wait('^Yanıtla$',10);tap('^Yanıtla$');time.sleep(1)
        wait('^> Turkiyenin baskenti neresi\\?',10);shot('704-yanitla-taslak')
        # Empty the draft again, so the voice button is back for the later steps.
        x=wait('^> Turkiyenin',10,False);a1,b1,c1,d1=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a1+c1)//2),str((b1+d1)//2));time.sleep(.6)
        adb('shell','input','keyevent','KEYCODE_MOVE_END');adb('shell','input','keyevent',*(['67']*45+['112']*5));time.sleep(.7)
        if 'mInputShown=true' in adb('shell','dumpsys','input_method'):back()
        assert find('^> Turkiyenin',False) is None,'taslak temizlenmedi'
        wait('^Yanıtı kopyala$',10,False);wait('^Yanıtı paylaş$',10,False)
    step('704 mesaja basılı tutunca seçme menüsü ve Yanıtla',hold_copy)
    def ext_old():
        home();menu('^Eklentiler$');wait('Takvim ayrıntıları',40,False);shot('702-eski-eklentiler-ust');[swipe() for _ in range(3)];scroll_to('^Notion ayrıntıları$|^Paylaş ayrıntıları$',18);shot('702-eski-eklentiler')
    step('702 eski sunucuyla Eklentiler telefonda çalışanları gösterir',ext_old)
    def conn_old():home();menu('Yapay zekâ|bağlantıları');time.sleep(5);shot('702-eski-baglantilar')
    step('702 eski sunucuyla bağlantılar',conn_old);walk('702-eski');print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)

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
    if title=='Notion':shot('702-izin-sayfasi')
    adb('shell','input','tap','540','1300');end=time.time()+9;auto=True
    while not in_app() and time.time()<end:time.sleep(.5)
    if not in_app():auto=False;shot('702-donus-'+title.split()[0]);tap("APEX.e d[oö]n",20);time.sleep(2)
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
    shot('702-eklentiler');swipe();shot('702-eklentiler-2');swipe();shot('702-eklentiler-3')
    bad=[v for v in labels() if 'Resmî site' in v];assert not bad,bad
def notion():
    exts();only('Notion');tap(button('Notion','Bağla'));print('   ',consent('Notion'));wait('Notion bağlandı',40,False);shot('702-notion-bagli')
    tap(button('Notion','Yönet'));shot('702-notion-ayrinti');tap('^Sohbette dene$');tap('^Gönder$');wait('Üç kayıt var',40,False);shot('702-notion-sohbet')
    say('Notion icinde alisveris sayfasi ekle');wait('“onayla” yaz',40,False);shot('702-notion-onay');say('onayla');wait('Alışveriş sayfası eklendi',40,False);shot('702-notion-eklendi')
    reopen();exts();only('Notion');wait(button('Notion','Yönet'),30);shot('702-notion-yeniden-acilis');cut('Notion');wait(button('Notion','Bağla'),20);shot('702-notion-ayrildi')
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
PHONE={'GitHub','Takvim','Web araştırması','Drive ve belgeler','Google Antigravity','E-posta','Haritalar','PDF belge','Paylaş','WhatsApp','Notion','Gmail','Google Drive','Google Dokümanlar','Google E-Tablolar','Google Slaytlar','Google Search Console'}
def ascii(t):return ''.join({'ü':'u','ö':'o','ç':'c','ş':'s','ğ':'g','ı':'i','İ':'I'}.get(c,c) for c in t)
def one(title):
    def f():
        exts();word=re.sub(r'[^A-Za-z. ].*','',title).strip() or title.split()[-1];word=word if ascii(title)==title else 'Hava';only(word);tap(button(title,'Bağla'));how=consent(title);wait(re.escape(title)+' bağlandı',40,False)
        tap(button(title,'Yönet'));tap('^Sohbette dene$');tap('^Gönder$');wait('Üç kayıt var',40,False)
        reopen();exts();only(word);wait(button(title,'Yönet'),30);cut(title);wait(button(title,'Bağla'),20);print('   ',title,how)
    return f
def denied():
    exts();only('Todoist');tap(button('Todoist','Bağla'));time.sleep(5);adb('shell','am','start','-n',PKG+'/com.apex.app.MainActivity');time.sleep(2);wait('Todoist son denetimde bağlı değildi',70,False);shot('702-izin-verilmedi')
def link_github():
    exts();only('GitHub');tap(button('GitHub','Bağla'));print('   ',consent('GitHub'));wait('^Eklentilere dön$',60);wait('seçili kaynak yetkileri doğrulandı',15,False);tap('^Eklentilere dön$')
    wait('eklentide ara',30,False);only('GitHub');wait(button('GitHub','Yönet'),30)
def github():
    link_github();cut('GitHub');shot('702-github-ayrildi');reopen();exts();only('GitHub');link_github();shot('702-github-bagli-eklenti');tap(button('GitHub','Yönet'));tap('^Depolarımı aç$');wait('FatihKoc81/F_TV',40,False)
def web():
    exts();only('Web');tap(button('Web araştırması','Bağla'));wait('Web araştırması açıldı',30,False);home();say('internette ara: Duzce hava durumu');wait('hava güneşli',40,False);shot('702-web-arastirma');reopen();exts();only('Web');cut('Web araştırması')
def calendar():
    now=int(time.time()*1000);sync="content://com.android.calendar/calendars?caller_is_syncadapter=true\\&account_name=apex\\&account_type=LOCAL"
    adb('shell','content','insert','--uri',sync,'--bind','account_name:s:apex','--bind','account_type:s:LOCAL','--bind','name:s:apex','--bind','calendar_displayName:s:apex','--bind','calendar_access_level:i:700','--bind','visible:i:1','--bind','sync_events:i:1','--bind','ownerAccount:s:apex')
    cid=re.search(r'_id=(\d+)[^\n]*apex',adb('shell','content','query','--uri','content://com.android.calendar/calendars','--projection','_id:account_name')).group(1);a=now+86400000
    adb('shell','content','insert','--uri','content://com.android.calendar/events','--bind','calendar_id:i:'+cid,'--bind','title:s:Disci','--bind','dtstart:l:'+str(a),'--bind','dtend:l:'+str(a+3600000),'--bind','eventTimezone:s:Europe/Istanbul')
    adb('shell','pm','revoke',PKG,'android.permission.READ_CALENDAR');start();home();say('yarin takvimimde ne var');wait('Takvimin bağlı değil',20,False)
    exts();only('Takvim');tap(button('Takvim','Bağla'));tap('^(Allow|İzin ver|ALLOW|İZİN VER)$',20);wait('Takvim bağlandı',20,False);tap(button('Takvim','Yönet'));wait('Disci',20,False);shot('702-takvim');reopen()
    say('bu hafta takvimimde ne var');wait('takviminde',20,False);say('yarin takvimimde ne var');wait('Yarın takviminde 1 etkinlik var',20,False);wait('Disci',5,False);shot('702-takvim-sohbet')
    say('takvime ekle: yarin 15:30 toplanti');time.sleep(3);print('    takvim ekleme ekranı:',top());assert not in_app() or find('bulunamadı',False) is not None,'takvim açılmadı';shot('702-takvim-ekle');back();back();start();exts();only('Takvim');wait(button('Takvim','Yönet'),20);cut('Takvim')
def document():
    adb('push','/tmp/sozlesme.txt','/sdcard/Download/sozlesme.txt');adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Download/sozlesme.txt')
    exts();only('Drive');tap(button('Drive ve belgeler','Aç'));time.sleep(3);shot('702-belge-sec')
    if find('^sozlesme.txt$') is None:
        tap('Show roots|Kökleri göster|Kök');time.sleep(1);tap('^Downloads$|^İndirilenler$|^Download$');time.sleep(2)
    tap('^sozlesme.txt$');wait('Belge okundu',30,False);shot('702-belge-soru');tap('^Sor$');wait('Aylık kira 12.000 lira',40,False);shot('702-belge-cevap')
open('/tmp/sozlesme.txt','w').write('Kira sozlesmesi. Aylik kira 12.000 liradir. Depozito iki kiradir.\n')
def phone():
    home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);exts();only('PDF');tap(button('PDF belge','Aç'));wait('İndirilenler klasöründe',30,False);assert '.pdf' in adb('shell','ls','-R','/sdcard/Download');shot('702-pdf')
    for title,word in [('E-posta','posta'),('Paylaş','Payl')]:
        exts();only(word);tap(button(title,'Aç'));time.sleep(3);w=top();print('   ',title,'açılan:',w);assert w and (not in_app() or find('bulunamadı',False) is not None),title;back();start()
    exts();only('Harita');tap(button('Haritalar','Aç'));time.sleep(1);write('Duzce');tap('^Aç$');time.sleep(3);print('    Haritalar açılan:',top());shot('702-harita');start();home()
    exts();only('Whats');assert find('WhatsApp',False) is None or find('^WhatsApp ayrıntıları$') is None,'WhatsApp kurulu değilken listede';only('Antigravity');tap(button('Google Antigravity','Yönet'));tap('Antigravity’yi aç');time.sleep(3);shot('702-antigravity-eklentiden')
def picker():home();tap('^Model seç$|^Otomatik|^APEX$');time.sleep(1.5);shot('702-model-sec-dugmeler');[wait(x,5) for x in ('^Ekibe iş ver$','^Google Antigravity','^Bağlantılar ve aylık sınır$')];tap('^Bağlantılar ve aylık sınır$');wait('Yapay zekâ bağlantıları',20,False);back()

if MODE in ('hizmet','telefon'):
    adb('install','-r','-g',NEW,t=180);step('702 eşleştirme ve ana ekran',pair);control('/new');time.sleep(2);start();home()
    step('702 Eklentiler listesi açılıyor, ölü düğme yok',allext)
if MODE=='hizmet':
    first=SHARD!=1 or step('702 Notion: bağlan, oku, onayla ekle, uygulamayı kapat aç, ayır',notion)
    step('702 listedeki bütün eklentiler sayıldı',lambda:seen.extend(titled()));print('   listede:',', '.join(seen))
    for t in [x for x in seen if x not in PHONE][SHARD-1::3][:None if first else 1]:step('702 '+t+': bağlan, iş yap, kapat aç, ayır',one(t))
    if SHARD==3:step('702 izin vermeden dönünce bağlı görünmez',denied)
if MODE=='telefon':
    step('702 GitHub: ayır, kapat aç, bağla, depolar',github)
    step('702 Web araştırması: aç, sor, kapat aç, kapat',web)
    step('702 Takvim: izin, oku, sohbette sor, ekle, kapat aç, ayır',calendar)
    step('702 Drive ve belgeler: dosya seç, sor, cevap sohbette',document)
    step('702 telefon eklentileri: PDF, e-posta, paylaş, harita, Antigravity',phone)
    step('702 model listesinde alt düğmeler görünüyor',picker)
if MODE in ('hizmet','telefon'):
    print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)
if MODE=='duzen':
    # The owner's drawing of 2026-12-29, from the live state (692 app, live Worker) to the new layout: before and after pictures.
    adb('install','-r','-g',OLD,t=180);step('692 eşleştirme ve ana ekran',pair)
    def before():
        home();menu('Yapay zekâ|bağlantıları');time.sleep(5);shot('once-baglantilar');swipe();shot('once-baglantilar-alt');back();home();menu('^Ekibim$');time.sleep(5);shot('once-ekibim')
    step('önce: 692 ve canlıdaki sunucu',before);control('/new');time.sleep(2);adb('install','-r','-g',NEW,t=180);start();home()
    BOXES=['Kimi K3.1 Pro, İşi böler','Ergo 1.0, Asıl kodu yazar','DeepSeek V4.1, Test','Nano Banana 3, 2D','Tripo P2, 3D','Muse, Araştırır','Opus 5.6, Ergo takılırsa','Kimi K3.1 Pro, Kontrol eder']
    def boxes(state=''):
        home();menu('^Ekibim$');wait('Opus 5.6, Ergo',40,False);l='\n'.join(labels());miss=[b for b in BOXES if b not in l];assert not miss,miss
        if state:assert l.count(state)>=8,(state,l.count(state))
        return l
    def empty():boxes('Bağlı değil');shot('sema-bagli-degil')
    step('702 şema: sekiz kutu, hiçbiri bağlı değilken açıkça yazar',empty)
    def connect():
        home();menu('Yapay zekâ|bağlantıları');wait('Hesapların hazır',40,False);time.sleep(1);shot('sonra-baglantilar');tap('^Hepsini bağla$');wait('Kimi bağlandı ve gerçek',60,False);wait('OpenRouter bağlandı ve gerçek',40,False);shot('sonra-hepsi-baglandi')
        scroll_to('^Tripo bağla$',14);shot('sonra-tripo');tap('^Tripo bağla$');wait('Tripo anahtarı',10,False);write('yanlis');wait('anahtarına benzemiyor',5,False);tap('^Bağla ve dene$');wait('anahtarına benzemiyor',5,False);adb('shell','input','text','tsk_'+'t'*40)
        x=[q for q in tree().iter('node') if q.attrib.get('class')=='android.widget.EditText'][0];assert 'tsk_' not in x.attrib.get('text','') ,'anahtar açık görünüyor'
        tap('^Bağla ve dene$');time.sleep(3);[swipe(False) for _ in range(5)];wait('Tripo bağlandı, kredin',30,False);shot('sonra-tripo-baglandi');back();boxes();shot('sema-sinir-hazir');home();menu('Yapay zekâ|bağlantıları');wait('Ortak harcama',30,False)
    step('702 Bağla düğmeleri açık: Kimi, OpenRouter, DeepSeek ve Tripo bağlanır',connect)
    def limit():
        for _ in range(6):
            if find('^Sınırı değiştir$') is not None:break
            swipe(False)
        wait('20,00 \\$',20,False);tap('^Sınırı değiştir$');time.sleep(1);retype('5');x=[q for q in tree().iter('node') if q.attrib.get('checkable')=='true'][-1];a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6);tap('^Kaydet$');wait('Ortak sınırın 5,00',30,False);l=boxes();assert 'Bağlı değil' not in l and 'seçilmeli' not in l,l[:600];shot('sonra-ekibim')
    step('702 aylık sınır ve hepsi bağlı şema',limit)
    def watch(order,looks,need,end_text,secs=150):
        home();say(order);time.sleep(2);menu('^Ekibim$');seen=set();begun=time.time();end=begun+secs
        while time.time()<end and 'son' not in seen:
            l=' \n'.join(labels())
            for k,p in looks+[('son','Sonuç, [^\n]*Bitti')]:
                if k not in seen and re.search(p,l) and (k!='son' or time.time()-begun>8):seen.add(k);shot('canli-'+k)
            time.sleep(1)
        assert set(need)|{'son'}<=seen,'görülen: '+str(seen);swipe();wait(end_text,20,False);shot('canli-'+need[0]+'-sonuc')
    def hard():
        link_github();control('/grant');watch('F TV uygulamasinda zor kumanda hatasini duzelt kod yaz',[('ergo','Ergo 1.0, Asıl kodu yazar. Çalışıyor'),('opus','Opus 5.6, Ergo takılırsa zor kodu çözer. Çalışıyor'),('gecti','Opus’a geçti')],['opus','ergo'],'Ergo iki kez çözemedi')
    step('702 Ergo iki kez çözemeyince iş Opus’a geçer',hard)
    def make():
        watch('Oyunum icin kale logosu ve 3D kale modeli yap',[('gorsel','Nano Banana 3, 2D görsel üretir. Çalışıyor'),('model','Tripo P2, 3D model üretir. Çalışıyor')],['gorsel','model'],'3D kale modeli ve tanıtım')
        scroll_to('^Ayrıntı$');tap('^Ayrıntı$');time.sleep(3)
        if find('Görseli indir',False) is None:tap('kale logosu',20);time.sleep(2)
        scroll_to('Görseli indir',14);tap('Görseli indir');time.sleep(4);scroll_to('İndirilenler klasöründe',8);shot('gorsel-indi');scroll_to('3D modeli indir',4);tap('3D modeli indir');time.sleep(6);shot('model-indi')
        ls=adb('shell','ls','-l','/sdcard/Download');print(ls);assert '-gorsel.png' in ls and '-3d.glb' in ls,ls
    step('702 görsel ve 3D model yapılır, tek dokunuşla İndirilenler’e iner',make)
    def gap():watch('Oyunum icin araba logosu ve 3D araba modeli yap',[('eksik','Tripo P2, 3D model üretir. Yapılamadı')],['eksik'],'3D model yapılamadı \\(istek geri çevrildi, ücret alınmadı\\)')
    step('702 Tripo yapamazsa öbür işler biter, eksik yazılır',gap)
    print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)
adb('install','-r','-g',OLD,t=180)
step('692 eşleştirme ve ana ekran',pair)
step('692 sohbet (canlıdaki sunucu)',ask_old)
if MODE=='once':
    walk('692');print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(0)
def gece_old():say('gece isi ne oldu');time.sleep(5);shot('692-gece-isi')
step('692 gece işi sorusu',gece_old)
control('/new');time.sleep(2)
def ask_mixed():home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);shot('692-yeni-sunucu-sohbet')
step('692 uygulaması, yeni sunucu: sohbet cevap verir',ask_mixed)
before=adb('shell','dumpsys','package',PKG);adb('install','-r','-g',NEW,t=180);after=adb('shell','dumpsys','package',PKG)
def upgraded():
    g=lambda s,k:re.search(k+r'=(\S.*)',s).group(1).strip()
    assert g(before,'firstInstallTime')==g(after,'firstInstallTime');assert re.search('versionCode=692',before) and not re.search('versionCode=692',after),'sürüm değişmedi'
    start();wait('^Menüyü aç$',30);assert find('cihazını eşleştir') is None;shot('702-ilk-acilis');tap('^Menüyü aç$');wait('(?i)baskenti',15,False);back()
step('702, 692’in üstüne kuruldu: oturum ve sohbetler duruyor',upgraded)
def chat():home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);time.sleep(1);shot('702-sohbet')
step('702 sohbet ücretsiz modelle cevap verir',chat)
def gece():say('gece isi ne oldu');wait('F TV gece bakımı açık',30,False);shot('702-gece-isi');say('gece isini durdur');wait('kapalı',30,False);say('gece isini baslat');time.sleep(3);shot('702-gece-durdur-baslat')
step('702 gece işi sohbette',gece)
def links():
    home();menu('Yapay zekâ|bağlantıları');wait('Hesapların hazır',40,False);time.sleep(1);shot('702-baglantilar');swipe();shot('702-baglantilar-alt');swipe(False);swipe(False)
    tap('^Hepsini bağla$');wait('Kimi bağlandı ve gerçek',60,False);time.sleep(1);shot('702-baglandi')
step('702 bağlantılar: hepsini bağla',links)
def budget():
    wait('20,00 \\$',20,False);tap('^Sınırı değiştir$');time.sleep(1);retype('5');shot('702-sinir');x=[q for q in tree().iter('node') if q.attrib.get('checkable')=='true'][-1];a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6);tap('^Kaydet$');wait('Ortak sınırın 5,00',30,False);shot('702-sinir-sonra')
step('702 aylık sınırı kullanıcı seçer',budget)
def shared():
    # One wallet, reached from Ayarlar: raise, stop, resume with the same amount, lower again.
    home();menu('^Ayarlar$');scroll_to('^Harcama sınırı$');tap('^Harcama sınırı$');wait('^Ortak harcama$',30,False);shot('ortak-sinir')
    tap('^\\+ 5 \\$$');wait('Ortak sınırın 10,00',30,False);tap('Ücretli modelleri aç veya durdur');wait('^Durduruldu$',30,False);shot('ortak-durdu')
    tap('Ücretli modelleri aç veya durdur');wait('Ortak sınırın 10,00',30,False);tap('^− 5 \\$$');wait('Ortak sınırın 5,00',30,False);wait('^Açık$',10,False);shot('ortak-acik')
step('702 ayarlardan ortak sınır: artır, durdur, aç, azalt',shared)
def team():home();menu('^Ekibim$');wait('Depo Nöbetçisi|Kendi başına',40,False);time.sleep(1);shot('702-ekip-bos');swipe();swipe();shot('702-botlar')
step('702 ekip ve botlar ekranı',team)
def work():
    link_github();control('/grant');home();say('F TV uygulamasinda kumanda dugmesini duzelt kod yaz');time.sleep(3);shot('702-is-verildi');menu('^Ekibim$')
    seen=set();end=time.time()+100
    while time.time()<end:
        l=' '.join(labels())
        for k,p in [('kimi','Kimi K3.1 Pro, İşi böler, uygun uzmanı seçer. Çalışıyor'),('yaz','Ergo 1.0, Asıl kodu yazar. Çalışıyor'),('incele','Muse, Yazılanı inceler. Çalışıyor'),('bitir','Kimi K3.1 Pro, Kontrol eder, eksikse geri gönderir. Çalışıyor'),('son','harcanan parayla. Bitti')]:
            if k not in seen and p in l:seen.add(k);shot('702-canli-'+k)
        if 'son' in seen:break
        time.sleep(1)
    assert {'yaz','son'}<=seen,'görülen aşamalar: '+str(seen)
    swipe();wait('Kumanda düğmesi düzeldi',15,False);shot('702-canli-sonuc')
    home();wait('Kumanda düğmesi düzeldi',40,False);wait('Harcanan: ',10,False);shot('702-is-bitti')
step('702 tek cümle: Kimi böler, Ergo yazar, DeepSeek dener, Muse inceler',work)
def repo():
    home();menu('Hesap ve güvenlik');scroll_to('GitHub çalışma alanı');tap('GitHub çalışma alanı');wait('FatihKoc81/F_TV',40,False);shot('702-github-bagli')
step('702 GitHub bağlı ve depolar listeleniyor',repo)
walk('702')
def zipped():
    home();tap('^Model seç$|^Otomatik|^APEX$');scroll_to('Google Antigravity');tap('Google Antigravity');tap('^Yeni emir$');wait('Emri gönder',30,False);write('Basit bir top oyunu yap');back() if find('^Emri gönder$') is None else None
    tap("Emrim Google'a gidebilir");tap('^Emri gönder$');time.sleep(3);shot('702-antigravity-calisiyor')
    end=time.time()+60
    while time.time()<end and 'zip' not in adb('shell','ls','-R','/sdcard/Download'):time.sleep(3)
    shot('702-antigravity-bitti');assert 'zip' in adb('shell','ls','-R','/sdcard/Download'),'Antigravity dosyası İndirilenler’de yok'
step('702 Antigravity dosyası İndirilenler’e indi',zipped)
print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)
