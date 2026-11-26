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
        self.assertTrue(120 <= lo < hi <= 160)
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
        self.assertEqual([" ".join(w[2] for w in ws) for _, _, ws in g], ["Ay nasıl oluştu?", "Dev bir", "çarpışmayla", "başladı."])
        self.assertEqual(g[0][:2], (0.0, 1.6))  # bir sonraki parçaya kadar ekranda
        self.assertEqual(g[-1][1], 3.9)
        self.assertEqual(vp.even_groups("bir iki üç dört", 4.0)[1], (3.0, 4.0, [(3.0, 4.0, "dört")]))
        self.assertEqual(vp.even_groups("", 4.0), [])

    def test_karaoke_highlights_spoken_word(self):
        g = [(0.0, 1.0, [(0.0, 0.4, "bir"), (0.5, 1.0, "iki")])]
        lines = vp.karaoke_lines(g)
        self.assertEqual(len(lines), 2)
        self.assertIn("0:00:00.00,0:00:00.50", lines[0])
        self.assertIn("{\\c&H0000D7FF&\\fscx112\\fscy112}BİR{", lines[0])
        self.assertIn("\\t(0,90", lines[0])  # ilk kelimede pop
        self.assertIn("0:00:00.50,0:00:01.00", lines[1])
        self.assertIn("BİR {\\c&H0000D7FF&", lines[1])

    def test_ass_uses_frame_size_hook_and_escapes(self):
        g = [(0.0, 1.5, [(0.0, 1.5, "kancada")]), (2.0, 4.0, [(2.0, 2.8, "sonra"), (2.9, 4.0, "{x}")])]
        a = vp.build_ass(g, "Başlık", 1080, 1920)
        self.assertIn("PlayResX: 1080\nPlayResY: 1920", a)
        self.assertIn("Hook,,0,0,0,,{\\fad(120,250)", a)
        self.assertIn("BAŞLIK", a)
        self.assertIn("Style: Cap,Poppins ExtraBold,", a)  # font depoda
        self.assertNotIn("kancada", a)  # kanca ekrandayken altyazı yok
        self.assertIn("0:00:02.60,0:00:02.90", a)
        self.assertIn("(X)", a)
        self.assertEqual(vp.ass_time(65.432), "0:01:05.43")

    def test_visual_and_audio_filters(self):
        f = vp.scale_filter(1080, 1920, 2.6, True)
        self.assertIn("eval=frame", f); self.assertIn("(1+0.09*t/2.60)", f); self.assertIn("vignette", f)
        self.assertIn("(1.09-0.09*t/2.60)", vp.scale_filter(1080, 1920, 2.6, False))
        self.assertIsNone(vp.audio_mix(False, 30))
        m = vp.audio_mix(True, 30)
        self.assertIn("sidechaincompress", m); self.assertIn("afade=t=out:st=28.50", m); self.assertTrue(m.endswith("[a]"))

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
