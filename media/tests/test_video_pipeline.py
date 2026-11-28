import json, os, sys, unittest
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

    def test_scene_story_builds_script_from_says(self):
        raw = json.dumps({"title": "T", "caption": "C", "look": "deep space, blue",
                          "scenes": [{"say": "Ay bir kazadan doğdu.", "query": "moon", "image": "the moon"},
                                     {"say": "Dev bir gezegen çarptı!", "query": "asteroid impact", "image": "impact"},
                                     {"say": " ", "query": "x"}]})
        s = vp.parse_story(raw)
        self.assertEqual(s["script"], "Ay bir kazadan doğdu. Dev bir gezegen çarptı!")
        self.assertEqual([x["query"] for x in s["scenes"]], ["moon", "asteroid impact"])
        self.assertEqual(s["pixabay_query"], "moon")
        self.assertEqual(s["look"], "deep space, blue")
        legacy = vp.parse_story('{"title":"T","script":"S","caption":"C","pixabay_query":"Q","scenes":["moon surface"," ",3]}')
        self.assertEqual([x["query"] for x in legacy["scenes"]], ["moon surface"])
        self.assertEqual(vp.parse_story('{"title":"T","script":"S","caption":"C","pixabay_query":"Q"}')["scenes"], [])

    def test_story_cues_and_ass(self):
        words = "Atari'yi durduran tek şey, Nintendo'nun küçük bir kilit çipiydi. Bu çip olmadan kartuş çalışmıyordu.".split()
        timed = [(i * 0.5, i * 0.5 + 0.4, w) for i, w in enumerate(words)]
        cues = vp.story_cues(timed)
        self.assertEqual([c[2] for c in cues], ["Atari'yi durduran tek şey, Nintendo'nun küçük bir kilit çipiydi.",
                                                "Bu çip olmadan kartuş çalışmıyordu."])
        self.assertEqual(cues[0][1], cues[1][0])  # bir sonraki cümleye kadar ekranda
        a = vp.build_story_ass(cues, 1080, 1920)
        self.assertIn("Style: Story,Liberation Sans,58", a)
        self.assertIn(",8,70,70,1220,1", a)  # görsel bandının hemen altı: 576 + 608 + 36
        self.assertIn("{\\fad(80,80)}Atari'yi", a)
        os.environ["VIDEO_STYLE"] = "shorts"
        try:
            self.assertEqual(vp.video_style("9:16"), "shorts")
        finally:
            del os.environ["VIDEO_STYLE"]
        self.assertEqual(vp.video_style("9:16"), "story")
        self.assertEqual(vp.video_style("16:9"), "shorts")
        self.assertIn("TEK bir gerçek hikâye", vp.story_prompt(vp.settings({})))

    def test_fit_length_keeps_hook_and_closing(self):
        st = {"scenes": [{"say": "kanca bir iki"}, {"say": "a b c"}, {"say": "d e f"}, {"say": "g h i"}, {"say": "soru mu?"}],
              "script": ""}
        out = vp.fit_length(st, 9)
        self.assertEqual([x["say"] for x in out["scenes"]], ["kanca bir iki", "a b c", "soru mu?"])
        self.assertEqual(out["script"], "kanca bir iki a b c soru mu?")

    def test_scene_spans_follow_the_voice(self):
        scenes = [{"say": "Ay bir kazadan doğdu."}, {"say": "Dev bir gezegen çarptı!"}, {"say": "Sence?"}]
        timed = [(0.2, 0.5, "Ay"), (0.5, 0.8, "bir"), (0.8, 1.2, "kazadan"), (1.2, 1.9, "doğdu."), (2.4, 2.7, "Dev"),
                 (2.7, 3.0, "bir"), (3.0, 3.5, "gezegen"), (3.5, 4.2, "çarptı!"), (4.8, 5.5, "Sence?")]
        spans = vp.scene_spans(scenes, timed, 6.0)
        self.assertEqual([(a, b) for a, b, _ in spans], [(0.0, 2.4), (2.4, 4.8), (4.8, 6.0)])
        even = vp.scene_spans([{"say": ""}, {"say": ""}], timed, 6.0)
        self.assertEqual([(a, b) for a, b, _ in even], [(0.0, 3.0), (3.0, 6.0)])
        self.assertEqual(vp.scene_spans([], timed, 6.0), [])

    def test_timed_by_chars_pauses_on_punctuation(self):
        t = vp.timed_by_chars("Ay doğdu. Sonra", 10.0)
        self.assertEqual([w for _, _, w in t], ["Ay", "doğdu.", "Sonra"])
        self.assertAlmostEqual(t[-1][1], 10.0)
        self.assertGreater(t[1][1] - t[1][0], t[2][1] - t[2][0])  # cümle sonu durak payı

    def test_scene_clips_one_search_per_scene_no_repeats(self):
        os.environ["PIXABAY_API_KEY"] = "k"
        results = {"moon": ["m1", "m2"], "impact": ["i1"], "space": ["s1", "s2", "s3"]}
        orig = vp.search_clips
        vp.search_clips = lambda q, aspect, key: results.get(q, [])
        try:
            spans = [(0.0, 3.0, {"query": "moon"}), (3.0, 10.0, {"query": "impact"}), (10.0, 12.0, {"query": "nothing"})]
            plan = vp.scene_clips(spans, {"pixabay_query": "space"}, "9:16")
        finally:
            vp.search_clips = orig; del os.environ["PIXABAY_API_KEY"]
        # 7 sn'lik sahne 2 kesme: kendi araması (i1) + genel konu (s1); bulunamayan sahne genel konudan (s2)
        self.assertEqual([u for _, _, u in plan], ["m1", "i1", "s1", "s2"])
        self.assertEqual(plan[1][:2], (3.0, 6.5))

    def test_group_words_follow_speech(self):
        words = [(0.0, 0.3, "Ay"), (0.4, 0.8, "nasıl"), (0.9, 1.4, "oluştu?"), (1.6, 2.0, "Dev"), (2.1, 2.6, "bir"),
                 (2.7, 3.2, "çarpışmayla"), (3.3, 3.9, "başladı.")]
        g = vp.group_words(words)
        self.assertEqual([" ".join(w[2] for w in ws) for _, _, ws in g], ["Ay nasıl oluştu?", "Dev bir", "çarpışmayla", "başladı."])
        self.assertEqual(g[0][:2], (0.0, 1.6))  # bir sonraki parçaya kadar ekranda
        self.assertEqual(g[-1][1], 3.9)
        eg = vp.even_groups("bir iki üç dört", 4.0)
        self.assertEqual(eg[1][2][0][2], "dört"); self.assertAlmostEqual(eg[1][1], 4.0)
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
        os.environ["VIDEO_CAPTIONS"] = "on"
        try:
            a = vp.build_ass(g, "Başlık", 1080, 1920)
        finally:
            del os.environ["VIDEO_CAPTIONS"]
        self.assertNotIn("Cap,,0,0,0", vp.build_ass(g, "Başlık", 1080, 1920))  # varsayılan: altyazı yok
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


class ExplainerStyleTest(unittest.TestCase):
    def test_how_it_works_prompts_pick_the_3d_style(self):
        for t in ("İstinat duvarını nasıl kurarsın?", "Asansör nasıl çalışır", "Köprü nasıl inşa edilir",
                  "kola nasil uretilir", "Kombinin çalışma prensibi"):
            self.assertEqual(vp.video_style("9:16", t), "explainer", t)
        self.assertEqual(vp.video_style("16:9", "Klima nasıl çalışır?"), "explainer")
        self.assertEqual(vp.video_style("9:16", "Ay'ın tarihi"), "story")
        os.environ["VIDEO_STYLE"] = "explainer"
        try:
            self.assertEqual(vp.video_style("9:16", ""), "explainer")
            p = vp.story_prompt(vp.settings({"VIDEO_DURATION": "45"}))
            self.assertIn("nasıl çalışır", p)
            self.assertIn('"key"', p)
            self.assertIn("tam %d sahneye" % vp.scene_count(45, "explainer"), p)
        finally:
            del os.environ["VIDEO_STYLE"]
        self.assertIn("3D animasyonlu", vp.story_prompt(vp.settings({"VIDEO_PROMPT": "Asansör nasıl çalışır?"})))

    def test_keys_are_parsed_and_coloured_word_by_word(self):
        raw = json.dumps({"title": "İstinat duvarı", "caption": "C", "scenes": [
            {"say": "Toprak duvarı dışarı iter.", "key": "DIŞARI", "image": "wall"},
            {"say": "Taban onu dengede tutar.", "key": "dengede", "image": "footing"}]})
        story = vp.parse_story(raw)
        keys = vp.explainer_keys(story["scenes"])
        self.assertEqual(keys, {"disari", "dengede"})
        timed = [(i * 0.4, i * 0.4 + 0.35, w) for i, w in enumerate(story["script"].split())]
        a = vp.build_explainer_ass(vp.group_words(timed, 2, 15), keys, story["title"], 1080, 1920)
        self.assertIn("İSTİNAT DUVARI\\N", a)
        self.assertIn("NASIL ÇALIŞIR?", a)
        self.assertIn("{\\c%s}DIŞARI{\\c&H00FFFFFF&}" % vp.EXPLAINER_TEAL, a)
        self.assertIn("}TOPRAK DUVARI", a)       # vurgusuz kelimeler beyaz, noktalama yok
        self.assertNotIn("ITER.", a.replace("İ", "I"))
        self.assertIn(",2,70,70,576,1", a)       # alt-orta, ekranın %30'u kadar yukarıda


class KineticStyleTest(unittest.TestCase):
    def test_style_is_picked_by_word_or_variable(self):
        import kinetic as kn
        self.assertEqual(vp.video_style("9:16", "Heretic hakkında kinetik yazı videosu"), "kinetic")
        self.assertEqual(vp.video_style("9:16", "Ay'ın tarihi"), "story")
        os.environ["VIDEO_STYLE"] = "kinetic"
        try:
            p = vp.story_prompt(vp.settings({"VIDEO_DURATION": "30"}))
            self.assertIn('"type"', p)
            self.assertIn("tam %d sahneye" % vp.scene_count(30, "kinetic"), p)
        finally:
            del os.environ["VIDEO_STYLE"]

    def test_scene_fields_and_animations(self):
        import kinetic as kn
        raw = json.dumps({"title": "Heretic", "caption": "C", "scenes": [
            {"say": "Bunu otomatik yapan araç var.", "type": "text", "show": "Bunu otomatik yapan araç", "mark": "otomatik"},
            {"say": "Adı Heretic.", "type": "scramble", "show": "HERETIC", "label": "Sansürü kaldıran araç"},
            {"say": "Sekiz bin beş yüz model.", "type": "number", "show": "8500+", "sub": "88 milyon indirme"},
            {"say": "Sayısız model.", "type": "number", "show": "çok"},
            {"say": "Görselsiz.", "type": "image", "show": "Görselsiz"}]})
        sc = vp.parse_story(raw)["scenes"]
        self.assertEqual([kn.scene_type(x) for x in sc], ["text", "scramble", "number", "text", "text"])
        a = kn.build_kinetic_ass([(i * 3.0, i * 3.0 + 3.0, x) for i, x in enumerate(sc)], 1080, 1920)
        self.assertIn("\\c%s\\fscx70\\fscy70" % kn.SALMON, a)   # vurgu kelimesi somon
        self.assertIn("}OTOMATİK", a)
        self.assertIn("SANSÜRÜ KALDIRAN ARAÇ", a)
        self.assertIn("}HERETIC", a)                             # karışık harfler sonunda kelimeye döner
        self.assertIn("}8500+", a)                               # sayaç hedefte durur
        self.assertIn("88 MİLYON İNDİRME", a)
        self.assertEqual(kn.split_number("1.250.000"), ("", 1250000, "", True))
        self.assertEqual(kn.fmt_number("", 1250000, "", True), "1.250.000")
        self.assertEqual(kn.scrambled("HERETIC", 12, 12, __import__("random").Random(1)), "HERETIC")


class OwnVoiceTest(unittest.TestCase):
    def test_settings(self):
        url = "https://x.example/dub/source/" + "a" * 32 + ".mp4"
        self.assertEqual(vp.settings({"VIDEO_VOICE": "benim", "VIDEO_VOICE_SAMPLE": url})["own_voice"], url)
        self.assertEqual(vp.settings({"VIDEO_VOICE": "benim"})["own_voice"], "")
        self.assertEqual(vp.settings({"VIDEO_VOICE": "kadın", "VIDEO_VOICE_SAMPLE": url})["own_voice"], "")
        self.assertEqual(vp.settings({"VIDEO_VOICE": "benim", "VIDEO_VOICE_SAMPLE": "http://x/a"})["own_voice"], "")

    def test_own_voice_end_to_end_with_fake_model(self):
        import subprocess, tempfile, shutil
        from pathlib import Path
        tmp = Path(tempfile.mkdtemp())
        old = vp.OUT
        vp.OUT = tmp / "output"
        try:
            src = tmp / "s.m4a"  # 8 sn ton, başında 1 sn sessizlik
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=16000:cl=mono:d=1",
                            "-f", "lavfi", "-i", "sine=f=180:d=8:sample_rate=16000", "-filter_complex", "[0][1]concat=n=2:v=0:a=1",
                            "-c:a", "aac", str(src)], check=True)

            class Resp:
                status_code, content = 200, src.read_bytes()

            class Http:
                def get(self, url, timeout):
                    self.url = url
                    return Resp()

            asked = []

            class FakeVoice:
                def __init__(self, py, work):
                    self.work = work

                def ask(self, **m):
                    asked.append(m)
                    if m["op"] == "ref":
                        d = vp.media_duration(m["wavs"][0])
                        assert 3 <= d <= vp.REF_SECONDS + 0.1, d
                    if m["op"] == "speak":
                        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "sine=f=120:d=2",
                                        m["dst"]], check=True)
                    return {"ok": True}

                def close(self):
                    pass

            p = vp.own_voice({"script": "Merhaba dünya."}, {"own_voice": "https://x/a.mp4"}, Http(), FakeVoice)
            self.assertTrue(p.exists())
            self.assertAlmostEqual(vp.media_duration(p), 2.0, delta=0.2)
            self.assertEqual([m["op"] for m in asked], ["ref", "speak"])
            self.assertEqual(asked[1]["text"], "Merhaba dünya.")

            class Bad(Resp):
                status_code = 404

            class BadHttp(Http):
                def get(self, url, timeout):
                    return Bad()
            with self.assertRaises(RuntimeError):
                vp.own_voice({"script": "x"}, {"own_voice": "https://x/a.mp4"}, BadHttp(), FakeVoice)
        finally:
            vp.OUT = old
            shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    unittest.main()
