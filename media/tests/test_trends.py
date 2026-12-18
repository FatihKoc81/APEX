import os, sys, unittest
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import trends
import video_pipeline as vp

RSS = """<?xml version="1.0" encoding="UTF-8"?>
<rss xmlns:ht="https://trends.google.com/trending/rss" version="2.0"><channel>
<item><title>Galatasaray</title><ht:approx_traffic>50000+</ht:approx_traffic>
 <ht:news_item><ht:news_item_title>Galatasaray Avrupa&#39;da tur atladı</ht:news_item_title>
 <ht:news_item_snippet>Sarı-kırmızılılar &lt;b&gt;3-1&lt;/b&gt; kazandı.</ht:news_item_snippet></ht:news_item></item>
<item><title>Seçim anketi</title><ht:approx_traffic>100000+</ht:approx_traffic>
 <ht:news_item><ht:news_item_title>Son anket</ht:news_item_title></ht:news_item></item>
<item><title>James Webb</title><ht:approx_traffic>2000+</ht:approx_traffic>
 <ht:news_item><ht:news_item_title>Teleskop yeni gezegen buldu</ht:news_item_title></ht:news_item></item>
<item><title>Ünlü oyuncu</title><ht:approx_traffic>20000+</ht:approx_traffic>
 <ht:news_item><ht:news_item_title>Ünlü oyuncu hayatını kaybetti</ht:news_item_title></ht:news_item></item>
<item><title>Boş konu</title><ht:approx_traffic>9000+</ht:approx_traffic></item>
</channel></rss>"""

WIKI = {"mostread": {"articles": [
    {"normalizedtitle": "Kara delik", "views": 900, "description": "astronomik cisim",
     "extract": "Kara delik, kütleçekiminin o kadar güçlü olduğu bir uzay bölgesidir ki ışık dahil hiçbir şey ondan kaçamaz ve kenarına olay ufku denir."},
    {"normalizedtitle": "Kısa", "views": 5000, "extract": "çok kısa"},
    {"normalizedtitle": "Kanser", "views": 800, "extract": "Kanser, hücrelerin kontrolsüz bölünmesiyle ortaya çıkan bir hastalık grubudur ve birçok türü vardır, tedavisi uzun sürer."},
]}}


class Resp:
    def __init__(self, text="", data=None, ok=True):
        self.text, self._data, self.ok = text, data, ok

    def json(self):
        return self._data


class Http:
    def __init__(self, fail=False):
        self.fail = fail

    def get(self, url, **kw):
        if self.fail:
            raise OSError("ağ yok")
        return Resp(RSS) if "trends.google" in url else Resp(data=WIKI)


class TrendsTest(unittest.TestCase):
    def test_parse_rss_sorted_with_facts(self):
        c = trends.parse_trends_rss(RSS)
        self.assertEqual(c[0]["topic"], "Seçim anketi")  # en çok aranan önce
        g = next(x for x in c if x["topic"] == "Galatasaray")
        self.assertEqual(g["facts"][0], "Galatasaray Avrupa'da tur atladı: Sarı-kırmızılılar 3-1 kazandı.")
        self.assertEqual(trends.parse_trends_rss("bozuk"), [])

    def test_unsafe_and_empty_topics_dropped(self):
        c = trends.fetch_candidates(http=Http())
        names = [x["topic"] for x in c]
        self.assertEqual(names, ["Galatasaray", "James Webb", "Kara delik"])

    def test_blocklist_no_false_positives(self):
        for ok in ("Takım maçı kazandı", "Bu yıl ne oldu", "Aşırı soğuk hava", "Seksen yıllık köprü", "Özel bir tasarım"):
            self.assertTrue(trends.is_safe(ok), ok)
        for bad in ("Cumhurbaşkanı açıkladı", "Grip aşısı", "Trafik kazası", "İsrail saldırısı", "Bahis sitesi", "Hayatını kaybetti"):
            self.assertFalse(trends.is_safe(bad), bad)

    def test_pick_alternates_sources(self):
        c = trends.fetch_candidates(http=Http())
        self.assertEqual(trends.pick(c, 0)["source"], "trends")
        self.assertEqual(trends.pick(c, 1)["source"], "wikipedia")
        self.assertEqual(trends.pick(c, 2)["topic"], "James Webb")
        self.assertIsNone(trends.pick([], 3))

    def test_network_failure_is_quiet(self):
        self.assertEqual(trends.fetch_candidates(http=Http(fail=True)), [])
        self.assertIsNone(trends.current_topic(0, http=Http(fail=True)))

    def test_topic_text_keeps_to_sources(self):
        t = trends.current_topic(0, http=Http())
        self.assertIn("GÜNCEL KONU", t)
        self.assertIn("Galatasaray Avrupa'da tur atladı", t)
        self.assertIn("uydurma", t)
        self.assertLessEqual(len(t), 1400)

    def test_auto_prompt_uses_trend_then_falls_back(self):
        os.environ["VIDEO_MODE"] = "auto"
        try:
            p = vp.story_prompt(vp.settings({}), trend=lambda slot: "GÜNCEL KONU: Test başlığı")
            self.assertIn("GÜNCEL KONU: Test başlığı", p)
            p = vp.story_prompt(vp.settings({}), trend=lambda slot: None)
            self.assertTrue(any(t in p for t in vp.AUTO_TOPICS))
            os.environ["VIDEO_TRENDS"] = "false"
            p = vp.story_prompt(vp.settings({}), trend=lambda slot: "GÜNCEL KONU: Test başlığı")
            self.assertNotIn("GÜNCEL KONU", p)
        finally:
            os.environ.pop("VIDEO_MODE", None)
            os.environ.pop("VIDEO_TRENDS", None)

    def test_owner_prompt_skips_trends(self):
        os.environ["VIDEO_MODE"] = "auto"
        try:
            p = vp.story_prompt(vp.settings({"VIDEO_PROMPT": "uzay"}), trend=lambda slot: "GÜNCEL KONU: X")
            self.assertNotIn("GÜNCEL KONU", p)
        finally:
            os.environ.pop("VIDEO_MODE", None)


if __name__ == "__main__":
    unittest.main()
