"""Uses APEX Test on an emulator the way the owner does: 663 first, then the update in place to the new version. Synthetic data only."""
import os,re,subprocess,sys,time,urllib.request,xml.etree.ElementTree as ET
PKG='com.fatihkoc.apexassistant.test';OLD,NEW,OUT,MODE=sys.argv[1:5];os.makedirs(OUT,exist_ok=True);fails=[];n=[0]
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
    def ext():home();menu('^Eklentiler$');wait('Eklenti ara',30,False);time.sleep(2);shot(tag+'-eklentiler')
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
    start();wait('^Menüyü aç$',30);assert find('cihazını eşleştir') is None;shot('670-ilk-acilis');tap('^Menüyü aç$');wait('(?i)baskenti',15,False);back()
step('670, 663’ün üstüne kuruldu: oturum ve sohbetler duruyor',upgraded)
def chat():home();say('Turkiyenin baskenti neresi?');wait('Ankara',40,False);time.sleep(1);shot('670-sohbet')
step('670 sohbet ücretsiz modelle cevap verir',chat)
def gece():say('gece isi ne oldu');wait('F TV gece bakımı açık',30,False);shot('670-gece-isi');say('gece isini durdur');wait('kapalı',30,False);say('gece isini baslat');time.sleep(3);shot('670-gece-durdur-baslat')
step('670 gece işi sohbette',gece)
def links():
    home();menu('Yapay zekâ|bağlantıları');wait('Hesapların hazır',40,False);time.sleep(1);shot('670-baglantilar');swipe();shot('670-baglantilar-alt');swipe(False);swipe(False)
    tap('^Hepsini bağla$');wait('Kimi bağlandı ve gerçek',60,False);time.sleep(1);shot('670-baglandi')
step('670 bağlantılar: hepsini bağla',links)
def budget():
    tap('^Aylık sınır seç$');time.sleep(1);write('5');shot('670-sinir');x=[q for q in tree().iter('node') if q.attrib.get('checkable')=='true'][-1];a,b,c,d=map(int,re.findall(r'\d+',x.attrib['bounds']));adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.6);tap('^Kaydet$');wait('Aylık sınırın 5,00',30,False);shot('670-sinir-sonra')
step('670 aylık sınırı kullanıcı seçer',budget)
def team():home();menu('^Ekibim$');wait('Depo Nöbetçisi|Kendi başına',40,False);time.sleep(1);shot('670-ekip-bos');swipe();swipe();shot('670-botlar')
step('670 ekip ve botlar ekranı',team)
def work():
    control('/grant');home();say('F TV uygulamasinda kumanda dugmesini duzelt kod yaz');time.sleep(3);shot('670-is-verildi');menu('^Ekibim$')
    seen=set();end=time.time()+100
    while time.time()<end:
        l=' '.join(labels())
        for k,p in [('kimi','Kimi, işi böler. Çalışıyor'),('yaz','Ergo, yazar. Çalışıyor'),('incele','Muse, araştırır, inceler. Çalışıyor'),('bitir','Kimi, denetler, bitirir. Çalışıyor'),('son','Tamamlandı')]:
            if k not in seen and p in l:seen.add(k);shot('670-canli-'+k)
        if 'son' in seen:break
        time.sleep(1)
    assert {'yaz','son'}<=seen,'görülen aşamalar: '+str(seen)
    wait('Kumanda düğmesi düzeldi',15,False)
    home();wait('Kumanda düğmesi düzeldi',40,False);shot('670-is-bitti')
step('670 tek cümle: Kimi böler, Ergo yazar, DeepSeek dener, Muse inceler',work)
def repo():
    home();menu('Hesap ve güvenlik');scroll_to('GitHub çalışma alanı');tap('GitHub çalışma alanı');wait('FatihKoc81/F_TV',40,False);shot('670-github-bagli')
step('670 GitHub bağlı ve depolar listeleniyor',repo)
walk('670')
def zipped():
    home();tap('^Model seç$|^Otomatik|^APEX$');scroll_to('Google Antigravity');tap('Google Antigravity');tap('^Yeni emir$');wait('Emri gönder',30,False);write('Basit bir top oyunu yap');back() if find('^Emri gönder$') is None else None
    tap("Emrim Google'a gidebilir");tap('^Emri gönder$');time.sleep(3);shot('670-antigravity-calisiyor')
    end=time.time()+60
    while time.time()<end and 'zip' not in adb('shell','ls','-R','/sdcard/Download'):time.sleep(3)
    shot('670-antigravity-bitti');assert 'zip' in adb('shell','ls','-R','/sdcard/Download'),'Antigravity dosyası İndirilenler’de yok'
step('670 Antigravity dosyası İndirilenler’e indi',zipped)
print('ÇÖKME:',crash() or 'yok');print('KALANLAR:',fails or 'yok');sys.exit(1 if fails or crash() else 0)
