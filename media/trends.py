"""Otomatik videonun güncel konusu (sahip isteği 2026-12-18: "güncel konuları bulacak").

Kaynaklar (ücretsiz, anahtarsız; GitHub runner'dan çekilir, Render'a hiç uğramaz):
  1. Google Trends Türkiye günlük RSS: aranan başlık + o başlıkla ilgili haber başlıkları/özetleri.
  2. Türkçe Vikipedi "en çok okunanlar" (dünün): başlık + makale özeti.

Sağlık, siyaset, ölüm/suç/felaket, bahis ve benzeri konular elenir; kalanlar arasından yuvaya göre biri
seçilir. Senaryo yalnızca buradaki kaynak metinlere dayanır (uydurma bilgi yok). Hiçbiri olmazsa None döner
ve video_pipeline kalıcı konu listesine (AUTO_TOPICS) düşer.
"""
from __future__ import annotations

import datetime as dt
import html
import re
import xml.etree.ElementTree as ET

import requests

TRENDS_RSS = "https://trends.google.com/trending/rss?geo=TR"
WIKI_FEED = "https://tr.wikipedia.org/api/rest_v1/feed/featured/{y}/{m:02d}/{d:02d}"
HT = "{https://trends.google.com/trending/rss}"
UA = {"User-Agent": "apex-media/1.0 (otomatik video konu seçici)"}

# Küçük harfe çevrilmiş metinde aranır; kelime başı eşleşmesi.
BLOCKED = re.compile(
    r"\b(?:"
    # siyaset
    r"siyas|politi|seçim|secim|oy\s|parti|akp|ak\sparti|chp|mhp|dem\sparti|iyi\sparti|cumhurba[şs]kan|ba[şs]bakan|bakan|"
    r"milletvekil|meclis|tbmm|erdoğan|erdogan|imamoğlu|imamoglu|özgür\sözel|bahçeli|bahceli|kılıçdaroğlu|kilicdaroglu|mansur\syavaş|"
    r"belediye\sba[şs]kan|muhalefet|iktidar|hükümet|hukumet|seçmen|referandum|miting|protesto|gözalt|tutukla|"
    r"trump|biden|putin|zelensk|netanyahu|hamas|israil|filistin|gazze|ukrayna|rusya|nato|"
    # sağlık
    r"sağlık|saglik|hastal|hastane|kanser|tümör|virüs|virus|salgın|salgin|grip|covid|aşı\b|aşısı|aşılama|ilaç|ilac|tedavi|"
    r"doktor|ameliyat|diyet|kilo\sver|zayıfla|vitamin|semptom|belirti|kalp\skriz|felç|şeker\shastal|"
    # ölüm, suç, felaket
    r"öldü|ölüm|ölü\b|hayatını\skaybet|vefat|cenaze|yasa\sboğ|cinayet|öldür|bıçak|silah|saldırı|saldiri|"
    r"terör|teror|patlama|bomba|savaş|savas|kaza\b|kazası|kazada|yangın|yangin|deprem|sel\b|tsunami|enkaz|kayıp|intihar|"
    r"tecavüz|taciz|istismar|şiddet|siddet|kaçırıl|dolandır|hırsız|uyuşturucu|uyusturucu|cezaevi|hapis|dava\b|mahkeme|"
    # para riski, kumar, yetişkin
    r"bahis|iddaa|casino|kumar|kripto|bitcoin|borsa|hisse|altın\sfiyat|dolar\skur|euro\skur|faiz|"
    r"seks\b|seksüel|porno|çıplak|ciplak|erotik|"
    # din (tartışmalı)
    r"\bdin\b|dini\b|mezhep|"
    # Vikipedi iç sayfaları
    r"anasayfa|ana\ssayfa|özel:|ozel:|vikipedi:|dosya:"
    r")",
    re.I,
)


def low(text: str) -> str:
    return (text or "").replace("İ", "i").replace("I", "ı").lower()


def is_safe(*texts: str) -> bool:
    return not BLOCKED.search(low(" ".join(t for t in texts if t)))


def strip_tags(text: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", html.unescape(text or ""))).strip()


def traffic(value: str) -> int:
    digits = re.sub(r"[^0-9]", "", value or "")
    return int(digits) if digits else 0


def parse_trends_rss(xml_text: str) -> list[dict]:
    """Google Trends RSS → [{topic, score, facts:[...]}] (en çok arananlar önce)."""
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return []
    out = []
    for item in root.iter("item"):
        topic = strip_tags(item.findtext("title") or "")
        if not topic:
            continue
        facts = []
        for news in item.iter(HT + "news_item"):
            title = strip_tags(news.findtext(HT + "news_item_title") or "")
            snippet = strip_tags(news.findtext(HT + "news_item_snippet") or "")
            if title:
                facts.append(title + (": " + snippet if snippet else ""))
        out.append({"topic": topic, "score": traffic(item.findtext(HT + "approx_traffic") or ""), "facts": facts[:3], "source": "trends"})
    return sorted(out, key=lambda c: -c["score"])


def parse_wiki_mostread(data: dict) -> list[dict]:
    arts = ((data or {}).get("mostread") or {}).get("articles") or []
    out = []
    for a in arts:
        topic = strip_tags(a.get("normalizedtitle") or a.get("title", "").replace("_", " "))
        extract = strip_tags(a.get("extract") or "")
        if not topic or len(extract) < 80:  # kaynak metni olmayan konu: senaryo uydurmaya kayar
            continue
        desc = strip_tags(a.get("description") or "")
        out.append({"topic": topic, "score": int(a.get("views") or 0), "facts": [(desc + ". " if desc else "") + extract], "source": "wikipedia"})
    return sorted(out, key=lambda c: -c["score"])


def safe_candidates(cands: list[dict]) -> list[dict]:
    seen, out = set(), []
    for c in cands:
        key = low(c["topic"])
        if key in seen or not is_safe(c["topic"], *c["facts"]):
            continue
        # Kaynak metni olmayan başlıktan video yapılmaz.
        if not c["facts"]:
            continue
        seen.add(key)
        out.append(c)
    return out


def fetch_candidates(now: dt.datetime | None = None, http=requests) -> list[dict]:
    now = now or dt.datetime.now(dt.timezone.utc)
    trends, wiki = [], []
    try:
        r = http.get(TRENDS_RSS, headers=UA, timeout=30)
        if r.ok:
            trends = parse_trends_rss(r.text)
    except Exception as e:
        print("UYARI: Google Trends okunamadı:", type(e).__name__)
    day = now - dt.timedelta(days=1)
    try:
        r = http.get(WIKI_FEED.format(y=day.year, m=day.month, d=day.day), headers=UA, timeout=30)
        if r.ok:
            wiki = parse_wiki_mostread(r.json())
    except Exception as e:
        print("UYARI: Vikipedi okunamadı:", type(e).__name__)
    return safe_candidates(trends[:20]) + safe_candidates(wiki[:25])


def pick(cands: list[dict], slot: int) -> dict | None:
    """Yuvaya göre sırayla: çift yuvalar Trends, tek yuvalar Vikipedi (ikisi de yoksa diğeri); ilk 5 içinde döner."""
    trends = [c for c in cands if c["source"] == "trends"][:5]
    wiki = [c for c in cands if c["source"] == "wikipedia"][:5]
    first, second = (trends, wiki) if slot % 2 == 0 else (wiki, trends)
    pool = first or second
    return pool[(slot // 2) % len(pool)] if pool else None


def topic_text(c: dict) -> str:
    facts = "\n".join("- " + f[:400] for f in c["facts"][:3])
    return (
        f"GÜNCEL KONU (Türkiye'de bugün çok aranıyor): {c['topic']}\n"
        f"Kaynak bilgiler:\n{facts}\n"
        "Yalnızca bu kaynak bilgilere ve genel olarak bilinen kesin gerçeklere dayan; kaynakta olmayan rakam, tarih, "
        "alıntı ya da olay uydurma. Kesin olmayanı söyleme. Kişilerin özel hayatı hakkında iddia yok. "
        "Sağlık tavsiyesi, siyaset, yatırım tavsiyesi ve abartılı/yanıltıcı başlık yok."
    )[:1400]


def current_topic(slot: int, http=requests) -> str | None:
    c = pick(fetch_candidates(http=http), slot)
    if not c:
        return None
    print(f"Güncel konu ({c['source']}): {c['topic']}")
    return topic_text(c)
