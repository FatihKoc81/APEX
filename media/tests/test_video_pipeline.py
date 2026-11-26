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

    def test_captions(self):
        srt = vp.captions_srt("bir iki üç dört beş altı", 6.0)
        self.assertIn("00:00:00,000 --> 00:00:05,000", srt)
        self.assertIn("00:00:05,000 --> 00:00:06,000", srt)


    def test_parse_story_scenes(self):
        raw = '{"title":"T","script":"S","caption":"C","pixabay_query":"Q","scenes":["old train", 5, " ", "city night"]}'
        self.assertEqual(vp.parse_story(raw)["scenes"], ["old train", "city night"])
        self.assertEqual(vp.parse_story('{"title":"T","script":"S","caption":"C","pixabay_query":"Q"}')["scenes"], [])
        self.assertIn("scenes", vp.story_prompt(vp.settings({})))
        self.assertEqual((vp.scene_count(15), vp.scene_count(60), vp.scene_count(180)), (3, 10, 12))


class TimedCaptionsTest(unittest.TestCase):
    # edge-tts reports words without punctuation; times in seconds
    WORDS = [(0.1, 0.5, "Bunu"), (0.5, 0.9, "biliyor"), (0.9, 1.3, "muydunuz"),
             (2.0, 2.4, "İstanbul"), (2.4, 2.8, "1453'te"), (2.8, 3.2, "fethedildi")]

    def test_token_times_keep_punctuation_and_fill_gaps(self):
        timed = vp.token_times("Bunu biliyor muydunuz? İstanbul 1453'te fethedildi.", self.WORDS)
        self.assertEqual([t for t, _ in timed], ["Bunu", "biliyor", "muydunuz?", "İstanbul", "1453'te", "fethedildi."])
        self.assertEqual(timed[2][1], (0.9, 1.3))
        # a word edge-tts did not report gets a time between its neighbours
        timed = vp.token_times("Bunu biliyor gerçekten muydunuz?", [(0.0, 0.4, "Bunu"), (0.4, 0.8, "biliyor"), (1.6, 2.0, "muydunuz")])
        start, end = timed[2][1]
        self.assertTrue(0.8 <= start < end <= 1.6)
        self.assertEqual(vp.token_times("bir iki", []), [])

    def test_captions_follow_the_voice(self):
        srt = vp.captions_timed("Bunu biliyor muydunuz? İstanbul 1453'te fethedildi.", self.WORDS, 3.5)
        blocks = [b.split("\n") for b in srt.strip().split("\n\n")]
        self.assertEqual([b[2] for b in blocks], ["Bunu biliyor muydunuz?", "İstanbul 1453'te fethedildi."])
        self.assertEqual(blocks[0][1], "00:00:00,100 --> 00:00:01,300")  # pause before the next line: no stretch
        self.assertTrue(blocks[1][1].startswith("00:00:02,000 --> 00:00:03,"))

    def test_captions_split_long_lines_and_fall_back(self):
        words = [(i * 0.3, i * 0.3 + 0.3, w) for i, w in enumerate("bir iki üç dört beş altı yedi".split())]
        srt = vp.captions_timed("bir iki üç dört beş altı yedi", words, 2.5, max_words=4)
        self.assertIn("bir iki üç dört\n", srt)
        self.assertIn("beş altı yedi", srt)
        # a sentence's last word does not sit alone on a line
        words = [(i * 0.3, i * 0.3 + 0.3, w) for i, w in enumerate("Peki surlar neden yıkıldı".split())]
        self.assertIn("Peki surlar neden yıkıldı?", vp.captions_timed("Peki surlar neden yıkıldı?", words, 2.0, max_words=3))
        self.assertIn("00:00:00,000 --> 00:00:05,000", vp.captions_timed("bir iki üç dört beş altı", [], 6.0, 4))

    def test_ass_uses_video_pixels(self):
        srt = "1\n00:00:01,250 --> 00:00:02,000\nİstanbul {fethi}\nikinci satır\n\n2\nbozuk\n"
        ass = vp.srt_to_ass(srt, 1080, 1920, 84, "&H00FFFFFF", 2, 420, 6)
        self.assertIn("PlayResX: 1080\nPlayResY: 1920", ass)
        self.assertIn("Style: S,DejaVu Sans,84,&H00FFFFFF,", ass)
        self.assertIn("Dialogue: 0,0:00:01.25,0:00:02.00,S,,0,0,0,,İstanbul (fethi)\\Nikinci satır", ass)
        self.assertEqual(ass.count("Dialogue:"), 1)


def clip(i, w=1080, h=1920, dur=10):
    return {"id": "x:%d" % i, "url": "u%d" % i, "w": w, "h": h, "dur": dur}


class ClipsTest(unittest.TestCase):
    def test_pick_rendition_avoids_4k_and_tiny(self):
        files = [{"url": "a", "width": 640, "height": 360}, {"url": "b", "width": 1920, "height": 1080},
                 {"url": "c", "width": 3840, "height": 2160}, {"url": "", "width": 1, "height": 1}]
        self.assertEqual(vp.pick_rendition(files)["url"], "b")
        self.assertEqual(vp.pick_rendition(files[:1])["url"], "a")
        self.assertEqual(vp.pick_rendition([files[2]])["url"], "c")
        self.assertIsNone(vp.pick_rendition([]))

    def test_rank_orientation_short_and_duplicates(self):
        clips = [clip(1, 1920, 1080), clip(2), clip(2), clip(3, dur=2), clip(4)]
        self.assertEqual([c["id"] for c in vp.rank_clips(clips, "9:16")], ["x:2", "x:4", "x:1"])
        self.assertEqual([c["id"] for c in vp.rank_clips(clips, "16:9")], ["x:1", "x:2", "x:4"])

    def test_plan_uses_each_scene_in_order_without_repeats(self):
        scenes = [[clip(1), clip(2)], [clip(3)], [clip(4), clip(5)]]
        plan = vp.plan_clips(scenes, [clip(9)], 6)
        self.assertEqual([c["id"] for c in plan], ["x:1", "x:2", "x:3", "x:9", "x:4", "x:5"])
        plan = vp.plan_clips([[clip(1)]], [], 3)  # only one clip: reused
        self.assertEqual([c["id"] for c in plan], ["x:1", "x:1", "x:1"])
        self.assertEqual(vp.plan_clips([[], []], [], 4), [])
        self.assertEqual([c["id"] for c in vp.plan_clips([], [clip(7), clip(8)], 3)], ["x:7", "x:8", "x:7"])

    def test_search_clips_parses_both_sites(self):
        calls = []

        class R:
            def __init__(self, data): self.data = data
            def raise_for_status(self): pass
            def json(self): return self.data

        def fake_get(url, params=None, headers=None, timeout=None):
            calls.append((url, params, headers))
            if "pixabay" in url:
                return R({"hits": [{"id": 11, "duration": 12, "videos": {
                    "large": {"url": "pl", "width": 1920, "height": 1080}, "small": {"url": "ps", "width": 960, "height": 540}}}]})
            return R({"videos": [{"id": 22, "duration": 8, "video_files": [
                {"link": "xl", "width": 1080, "height": 1920, "file_type": "video/mp4"},
                {"link": "xs", "width": 360, "height": 640, "file_type": "video/mp4"}]}]})

        old = vp.requests.get
        vp.requests.get = fake_get
        try:
            found = vp.search_clips("old train", "9:16", {"PIXABAY_API_KEY": "p", "PEXELS_API_KEY": "k"})
            none = vp.search_clips("old train", "9:16", {})
        finally:
            vp.requests.get = old
        self.assertEqual([(c["id"], c["url"]) for c in found], [("pexels:22", "xl"), ("pixabay:11", "pl")])
        self.assertEqual(none, [])
        self.assertEqual(calls[1][1]["orientation"], "portrait")
        self.assertEqual(calls[1][2], {"Authorization": "k"})


if __name__ == "__main__":
    unittest.main()
