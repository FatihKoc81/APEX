import os, sys, unittest
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import video_pipeline as vp


class SettingsTest(unittest.TestCase):
    def test_defaults_and_bounds(self):
        c = vp.settings({})
        self.assertEqual((c["aspect"], c["duration"], c["voice"], c["prompt"]), ("9:16", 60, "tr-TR-AhmetNeural", ""))
        c = vp.settings({"VIDEO_ASPECT": "16:9", "VIDEO_DURATION": "999", "VIDEO_VOICE": "Kadın", "VIDEO_PROMPT": " uzay "})
        self.assertEqual((c["aspect"], c["duration"], c["voice"], c["prompt"]), ("16:9", 180, "tr-TR-EmelNeural", "uzay"))
        self.assertEqual(vp.settings({"VIDEO_DURATION": "abc", "VIDEO_ASPECT": "4:3"})["duration"], 60)
        self.assertEqual(vp.settings({"VIDEO_ASPECT": "4:3"})["aspect"], "9:16")
        self.assertEqual(vp.settings({"VIDEO_DURATION": "3"})["duration"], 15)

    def test_frame_and_words(self):
        self.assertEqual(vp.frame_size("9:16"), (1080, 1920))
        self.assertEqual(vp.frame_size("16:9"), (1920, 1080))
        lo, hi = vp.word_range(60)
        self.assertTrue(100 <= lo < hi <= 135)
        self.assertIn("Konu / talimat: uzay", vp.story_prompt(vp.settings({"VIDEO_PROMPT": "uzay"})))

    def test_parse_story(self):
        raw = '```json\n{"title":"T","script":"S","caption":"C","pixabay_query":"Q"}\n```'
        self.assertEqual(vp.parse_story(raw)["script"], "S")
        with self.assertRaises(ValueError):
            vp.parse_story('{"title":"T"}')
        with self.assertRaises(ValueError):
            vp.parse_story("yok")

    def test_llm_lanes_prefer_free_groq(self):
        self.assertEqual(vp.llm_lanes({}), [])
        lanes = vp.llm_lanes({"DUB_LLM_API_KEY": "g", "OPENAI_API_KEY": "o"})
        self.assertEqual([l[0] for l in lanes], ["https://api.groq.com/openai/v1", "https://api.openai.com/v1"])

    def test_scenes_are_optional(self):
        s = vp.parse_story('{"title":"T","script":"S","caption":"C","pixabay_query":"Q","scenes":["moon surface"," ",3]}')
        self.assertEqual(s["scenes"], ["moon surface", "3"])
        self.assertEqual(vp.parse_story('{"title":"T","script":"S","caption":"C","pixabay_query":"Q"}')["scenes"], [])

    def test_group_words_follow_speech(self):
        words = [(0.0, 0.3, "Ay"), (0.4, 0.8, "nasıl"), (0.9, 1.4, "oluştu?"), (1.6, 2.0, "Dev"), (2.1, 2.6, "bir"),
                 (2.7, 3.2, "çarpışmayla"), (3.3, 3.9, "başladı.")]
        g = vp.group_words(words)
        self.assertEqual([x[2] for x in g], ["Ay nasıl oluştu?", "Dev bir çarpışmayla", "başladı."])
        self.assertEqual(g[0][:2], (0.0, 1.6))  # bir sonraki parçaya kadar ekranda
        self.assertEqual(g[-1][1], 3.9)
        self.assertTrue(all(len(t) <= 20 or " " not in t for _, _, t in g))

    def test_ass_uses_frame_size_and_escapes(self):
        a = vp.build_ass([(0.0, 1.5, "merhaba {x}")], "Başlık", 1080, 1920)
        self.assertIn("PlayResX: 1080\nPlayResY: 1920", a)
        self.assertIn("Dialogue: 0,0:00:00.00,0:00:01.50,Cap,,0,0,0,,merhaba (x)", a)
        self.assertIn("Dialogue: 1,0:00:00.00,0:00:03.00,Title,,0,0,0,,Başlık", a)
        self.assertEqual(vp.ass_time(65.432), "0:01:05.43")
        g = vp.even_groups("bir iki üç dört", 4.0)
        self.assertEqual(g, [(0.0, 2.0, "bir iki üç"), (2.0, 4.0, "dört")])

    def test_pixabay_film_only_portrait_first(self):
        class R:
            def __init__(s, d): s.d = d
            def raise_for_status(s): pass
            def json(s): return s.d
        seen = {}
        def get(url, params=None, timeout=None):
            seen.update(params)
            return R({"hits": [
                {"downloads": 9, "videos": {"medium": {"url": "wide", "width": 1280, "height": 720}, "large": {"url": "wideL", "width": 1920, "height": 1080}}},
                {"downloads": 1, "videos": {"medium": {"url": "tall", "width": 720, "height": 1280}}},
                {"downloads": 5, "videos": {"small": {"url": "tiny", "width": 480, "height": 270}}}]})
        class H: pass
        h = H(); h.get = get
        self.assertEqual(vp.search_clips("moon", "9:16", "k", h), ["tall", "wideL"])
        self.assertEqual(seen["video_type"], "film")
        self.assertEqual(vp.search_clips("moon", "16:9", "k", h), ["wideL", "tall"])

if __name__ == "__main__":
    unittest.main()
