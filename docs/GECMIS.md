# APEX — Development Guide for AI Assistants

Read this file at the start of every session and keep it current: update the task lists when
work is completed. APEX is a Turkish-first, mobile-first, multi-provider AI command center.

## Production endpoints (do not break)
- API (Render): `https://apex-oknl.onrender.com` — service `apex-api`, defined in `render.yaml`.
- Domain: `apexai.com.tr` — keep it. As of 2026-11-23 it did not serve the API (see open tasks).
- Android default base URL: `BuildConfig.API_BASE_URL` → the Render URL above.
- Yedek (owner 2026-12-20): Cloudflare Worker `apex-yedek` (`cloudflare/yedek/README.md`); the app falls back to it when
  Render is suspended/unreachable (`ServerFallback.kt`, `BuildConfig.API_FALLBACK_URL`) and returns to Render by itself.

## ElevenLabs (owner decision 2026-12-01, optional)
- DublajTR line voices (`server/src/dubtts.ts`): with `ELEVENLABS_API_KEY` on Render, order is cached ElevenLabs →
  cached OpenAI → ElevenLabs API → OpenAI API → phone voice. On 401/402/429/quota ElevenLabs is skipped for the month.
- APEX video dubbing (`dub-kaggle.yml`): with the `ELEVENLABS_API_KEY` repo secret, `media/scripts/eleven_dub.py` runs
  ElevenLabs Dubbing on the GitHub runner first; on failure the free Kaggle GPU pipeline runs as before.
- Anlatım tarzları (owner 2026-12-19, approved "Evet, Github üzerinden yap"): always the owner's OWN ElevenLabs voice, styled
  "Fikret tarzı" (warm, conversational) or "Kiper tarzı" (deep, slow, emotional, poem-like); no other person's recording is uploaded
  or imitated. `ses-tarzlari.yml` (push on its files / manual) runs `media/scripts/eleven_styles.py create`: Voice Remix of his own
  voice saved as "Fatih · <tarz>" (else his own voice + style settings), sample MP3s as artifact `ses-tarzlari`.
  `server/src/voicestyles.ts`: `GET /voice/styles`; `voiceStyle` on `/voice/read` (poem pauses as `<break>`), `/voice/tts` and `/dub`
  (input `voice_style` → `eleven_self.style_voice`, STS settings); any failure falls back to the old path. App: `VoiceStylePref`
  (prefs `apex_voice`), picker in "Ses kayıtlarım" and the Ş settings menu. Songs keep the RVC singing clone. Unit tests + CI only.
  Same day, owner heard the remix samples: "Benim sesime hiç benzemiyor" → remixes are NOT used (left in his account); every style
  is his own clone ("Fatih – Turkish Natural") with voice settings only, similarity 1.0. `ses-tarzlari.yml` is manual-only, remix off.

## Architecture
```
Android (Compose) ──HTTPS + device token──▶ Express API on Render ──▶ AI providers
                                            ├─ POST /chat   (sync, stateless, fallback router)
                                            └─ POST /tasks  (agent worker, SQLite, GitHub tools)
```
- `server/src/llm.ts` — provider registry, per-attempt timeout, total budget, cooldown/health,
  fallback order (`APEX_PROVIDER_ORDER`). Anthropic uses the official `@anthropic-ai/sdk`;
  others use the OpenAI-compatible Chat Completions shape.
- `server/src/app.ts` — routes, validation (zod), rate limits, JSON errors. `index.ts` only starts
  the server and worker (so tests can import `createApp()`).
- `server/src/auth.ts` — enrollment with `APEX_ENROLLMENT_CODE`, HMAC-signed device tokens
  (`apx1.<payload>.<sig>`, secret `APEX_TOKEN_SECRET` or derived from the enrollment code).
  Signed tokens survive restarts; Render's free-tier disk is ephemeral, so never rely on SQLite
  for anything that must persist.
- `server/src/worker.ts` — long-running multi-agent tasks (`/görev ...` in the app). Each turn
  (`runHierarchyTurn`): CEO plan → tier 1/2 briefs in parallel → Yazılım executor with GitHub tools
  → Gemini/Kalite/Güvenlik audit → CEO decision (`TASK_STATUS`). Needs one tool-capable provider;
  bounded by steps, minutes and `MAX_TASK_ATTEMPTS`.
- `server/src/hierarchy.ts` — APEX command structure (approved diagram, 2026-11-23). Claude Code is
  CEO (plan, assignment, final decision; the only paid lane, `anthropic`). Tier 1 managers: GPT
  (openai), Gemini (gemini), Yazılım (groq — executes GitHub tools), Sistem (openrouter),
  Kalite and Güvenlik (free gateways). Tier 2: 8 domain specialists picked from the CEO's
  `EKİP:` line or by keywords (`APEX_MAX_SPECIALISTS`, default 3). Tier 3: 9 worker roles carried
  inside the manager prompts, including the OpenCode coding agent (below). Rules: `PAID_PROVIDERS` = anthropic, deepseek (DeepSeek bills per
  token, owner decision 2026-11-23); no lane uses a paid provider unless it is the CEO's own
  (`anthropic`) or listed in `APEX_APPROVED_PAID_PROVIDERS`; on quota/error an agent
  moves to the next free provider; paid steps make the CEO return `BLOCKED` for owner approval.
  Without `ANTHROPIC_API_KEY` the CEO lane falls back to a free model. Executor order:
  `APEX_EXECUTOR_ORDER` (default groq, openai, openrouter, gemini; paid ones need approval); it never falls back
  after a tool call already ran, so writes are not replayed.
- Android header (owner request 2026-11-27): D (dubbing, left) and V (video, right) share one outlined frame, `MediaPill`;
  2026-11-28 ("D ve V aynı değil"): V is the same italic gradient letter as D. Welcome text: greeting, then the question on a new line.
- Orders, not advice (owner complaint 2026-11-27: "Apex ana sayfa, sağ üstteki V ile D nin yerini değiştir" went to chat
  and FreeLLMAPI told the owner how to edit HTML): `isTaskOrder` also takes APEX's own UI words (ana sayfa, buton, menü,
  başlık, logo, …) and the owner's project names with a word-initial change verb (değiştir, kaldır, taşı, ekle, …); the
  executor prompt sends such orders to repo APEX (`android/app/src/main/java/com/apex/app/`) and tells it to do the change
  itself; `SYSTEM_PROMPT` forbids "şunu yapın" instructions.
- `.github/workflows/opencode-task.yml` — OpenCode coding agent (`opencode-ai@1.19.6`) on
  `workflow_dispatch` (inputs `prompt`, `model` default `openrouter/openrouter/free`; Groq free tier (8K TPM) is too small for OpenCode requests (~10K), verified 2026-11-24; hard 20-minute limit; `small_model` pinned to the free router because OpenCode otherwise picks a paid model (gemini-3.8-flash) for titles, `task_id`).
  Runs on a real checkout, runs the server tests, opens a PR `opencode/<run>`; merging is the
  owner's approval. Only `groq/`, `openrouter/`, `google/` models; keys from repository secrets.
  The Yazılım executor hands multi-file / test-needing work to it via `dispatch_workflow`.
  PRs opened with `GITHUB_TOKEN` do not trigger other workflows, so CI does not run on them.
- `.github/workflows/apex-ship.yml` + `.github/ship/` — APEX Ship (like Claude Ship), owner decision
  2026-11-24: free models only, runs on every same-repo PR from OWNER/MEMBER/COLLABORATOR.
  `review.mjs` asks OpenRouter (best free code model from `/models`, e.g. qwen coder) → Gemini → Groq
  for JSON findings, splitting big diffs by file into chunks (first run on PR #28 timed out on one
  72k-character request), and comments on the PR. Each lane tries up to four candidate models
  (OpenRouter free list, Gemini newest stable flash from `/models`) and skips busy/retired ones;
  high/medium findings go to OpenCode (`openrouter/openrouter/free`), which pushes a fix commit to the
  PR branch; up to 3 reviews. Clean review + passing server tests → label `apex-onaylı`, approval
  comment (and an approving review if the repo allows it). Never merges. Its fix commits are pushed with
  `GITHUB_TOKEN`, so they do not re-trigger CI; pull the branch before pushing to a PR Ship has fixed.
  Daily free quotas run out (2026-11-24 23:41: OpenRouter `free-models-per-day` 429 on every free model,
  Gemini 429, Groq answer cut off mid-JSON); `parseFindings` now salvages the complete findings of a
  truncated reply. OpenRouter's limit rises to 1000 free requests/day after a one-time 10-credit top-up.
- `server/src/github.ts` — executor GitHub tools (owner decision 2026-11-24): every ordered app gets its
  OWN new private repo under the owner (`create_repo`, then `write_files`/`upload_files` to its main —
  only for repos created in that task, `ctx.createdRepos`; every EXISTING project such as VIDEO-OTOMASYON
  gets branch `apex/<task>` + `open_pull_request`, owner decision 2026-11-24);
  "kendini güncelle" targets APEX itself, but only on branch `apex/<task>` + `open_pull_request` (never
  main; Ship reviews, the owner merges). Multi-file commits via the Git data API; `.env`/keys never
  written. `upload_files` commits the ZIP/files attached to the order
  (stored as task `uploads`). PRs a task opens are stored with it (`cp.prs`, `pullRequests` in
  `GET /tasks/:id`); when the task ends the app asks "Birleştireyim mi?" and only the owner's reply
  "birleştir" (`isMergeCommand`) calls `POST /tasks/:id/merge {confirm:true}` → `mergeTaskPullRequests`
  (open PR on this task's branch, no conflicts, all checks green; never an executor tool, never automatic).
  Owner decision (2026-11-24, "güvenlik falan boş ver"): APEX may change ANY path of any of the owner's
  repos (no `SELF_ROOTS` list; secret files are still never written) and dispatch workflows in any of them;
  after red/running checks the owner's "yap"/"yine de birleştir" (`isForceMergeCommand`) sends `force:true`.
  Owner decisions 2026-11-27 ("Direkt birleştirsin." + "Kod yazmayı onlar yapsa da, ship kontrol etsin. Claude tamam
  derse birleştirsin Apex."): a COMPLETED task merges its PRs itself (`autoMergeTask` in `worker.ts`) only when (1) checks
  are green, (2) APEX Ship put the `apex-onaylı` label on it and (3) Claude (`anthropic`, strict, `shipAndClaudeGate`)
  answers `KARAR: ONAY` on the order + diff (≤120k chars). Waits up to `APEX_AUTO_MERGE_WAIT_MIN` (30) for running checks
  and Ship; never forces. Otherwise nothing merges and the app shows why (Claude's reason too); the owner's
  "birleştir"/"yap" still merges by hand. Results are `merges` in `GET /tasks/:id`. `APEX_AUTO_MERGE=false` brings back
  the "Birleştireyim mi?" question. Needs ANTHROPIC_API_KEY with credit; without it nothing auto-merges.
  Executor file safety (2026-11-27, APEX #64 closed: the executor rewrote MainActivity.kt from a 50 KB cut-off
  `read_file` and deleted ~1400 lines, plus invented HomeScreen.kt/test): `read_file` returns line windows
  (`total_lines`, `start_line`/`end_line`, 40k chars), new tool `edit_file` (exact search/replace, each `old` must occur
  once), and `write_files` refuses to shrink an existing >150-line file below 80 % of its lines. `read_file` on a task branch not created yet falls back to main (GitHub answers "No commit found for the ref",
  fixed 2026-11-28 after an F-SPEED task read nothing). Task events and every
  executor tool call (`task.event`, `executor.tool`: name, ok, bytes) are in the Render log.
  `/chat` turns orders (`isTaskOrder`: app/repo/GitHub + verb, or
  "kendini güncelle"; not questions) into tasks and returns `taskId`; the app follows it (`pollTask`).
  Needs a fine-grained `GITHUB_TOKEN` with All repositories + Administration and Contents read/write
  (not verified from here: the session proxy hides the token's scope). Dubbing is separate: `dubbing.ts`
  uses `DUB_GITHUB_TOKEN` (Actions on VIDEO-OTOMASYON only) to dispatch `dub-kaggle.yml`; the Kaggle
  keys live in VIDEO-OTOMASYON's Actions secrets.
- `media/` — dubbing/video Python scripts, moved from VIDEO-OTOMASYON on 2026-11-26 (owner request);
  workflows `dub-kaggle.yml`, `generate-video.yml`, `dub-video.yml` (all `working-directory: media`) and
  `media-tests.yml` (unittest). The Kaggle kernel clones APEX (`DUB_REPO_URL`) and runs in `media/`.
  `DUB_GITHUB_REPOSITORY` now defaults to `FatihKoc81/APEX`; set it to `FatihKoc81/VIDEO-OTOMASYON` in Render
  to roll back. Secrets needed in APEX's Actions: `KAGGLE_USERNAME`, `KAGGLE_KEY`, `DUB_LLM_API_KEY`,
  `PIXABAY_API_KEY`. Keep VIDEO-OTOMASYON until a real dub + video job has run from APEX (its TikTok
  verification file and privacy/terms pages may still be in use).
- Social publishing (owner request 2026-11-26, ported into `media/` from the other session's unmerged APEX #49 /
  VIDEO-OTOMASYON #3): `media/scripts/publish.py` uploads the run's own video to TikTok (Content Posting API; AI label on by default, owner decision 2026-11-26: `is_aigc`/`containsSyntheticMedia` + caption note; `AI_LABEL=false` turns it off),
  Reels and Shorts, each only if its secrets exist; silent or < 5 s videos are refused. **Public by default** (owner
  decision 2026-11-26: "herkese açık olarak otomatik"; private via `TIKTOK_PRIVACY=SELF_ONLY`/`YT_PRIVACY=private`;
  an unaudited TikTok app only offers SELF_ONLY, an unverified YouTube project locks uploads private).
  `generate-video.yml` input `publish` (sent by `/video` only when `publish: true`); a run where only the "Yayınla" step
  failed is done with `publishFailed`. `autopilot.yml` (every 4 hours, :17 UTC 0/4/8/12/16/20, owner decision 2026-11-27) **is OFF until the owner presses Başla**
  (owner 2026-12-18: "ben başla dediğim zaman başlayacak"): it runs only while repository variable `AUTOPILOT_ON=true`;
  `GET/POST /video/autopilot {enabled}` sets that variable, enables/disables the workflow and, on enable, dispatches one run
  now (token needs Variables read/write too). On but no platform secret → the check job fails ("Hesap bağlı değil") so the app
  never shows a skipped run as "yüklendi". 60 s by default (`AUTOPILOT_SECONDS`). Topic: `AUTOPILOT_TOPIC`, else
  `media/trends.py` (Google Trends TR RSS + Turkish Wikipedia most-read with their headlines/extracts as the only facts;
  politics/health/death/crime/betting filtered; `VIDEO_TRENDS=false` turns it off), else `AUTO_TOPICS`. Not run on the
  runner yet: the trend hosts are blocked from the Claude session. App: tile "Yayınla" (pref `video_publish`) and the
  "Otomatik video" row with a Başla/Durdur button. Unit tests only; no platform keys yet, nothing uploaded by this path. The 4 TikTok videos the
  owner saw on 2026-11-26 did not come from any APEX/VIDEO-OTOMASYON/X-VIDEO/NEXORA run (none posted that day).
- `android/app/src/main/java/com/apex/app/MainActivity.kt` — single-activity Compose UI.
  Chat history lives in SharedPreferences (`apex_device_auth` → `chat_history`).
- `cloudflare/worker.js` — separate optional OpenAI-compatible gateway for Custom GPT Actions.

## API
| Method | Path | Auth | Notes |
| --- | --- | --- | --- |
| GET | `/health` | – | `{ok, version, commit, providersConfigured, enrollmentConfigured}` |
| GET | `/auth/status` | – | `{enrollmentConfigured}` |
| POST | `/auth/enroll` | invite code | `{inviteCode, deviceName}` → `{id, token}`; 10 / 15 min / IP |
| GET | `/auth/me` | device | token check |
| GET | `/providers` | device | config + health per provider, never key values |
| POST | `/providers/test` | device | real tiny prompt per provider; 5 / 10 min |
| POST | `/chat` | device | `{messages:[{role,content}], provider?, strict?, attachments?, voice?, screen?}` → `{reply, provider, providerLabel, model, latencyMs, fallbackUsed, attempts}`; 502 all failed, 503 none configured; 30 / min / device |
| POST | `/transcribe` | device | `{audio (base64), mimeType}` → `{text, model, ms}`; Groq Whisper, Turkish; 30 / min / device |
| POST | `/livedub/segment` | device | `{audio (base64 16 kHz WAV ≤ ~30 s), mimeType?, context?: string[], sourceLang?}` → `{text, source, language, skipped?: silence\|turkish\|empty, sttMs, translateMs, provider}`; Whisper auto language + free translation (`LIVEDUB_PROVIDER_ORDER`); 40 / min / device |
| POST | `/livedub/prepare` | device | `{link? \| title?, year?, subtitle? (.srt/.vtt text), subtitleName?}` → 202 `{id}`; finds subtitles (OpenSubtitles), builds the Turkish dub script with speakers; 10 / h / device |
| GET | `/livedub/prepare/:id` | device | `{state running\|done\|failed, step, progress, title, error?, script?: {title, year, sourceLanguage, lines:[{s,e,t,sp,g}], speakers}}`; in memory, 6 h |
| GET | `/agents` | device | org chart: CEO, 6 managers, 8 specialists, 9 workers with active/fallback provider |
| POST/GET | `/tasks`, `/tasks/:id`, `/tasks/:id/:action` | device | agent tasks |
| POST | `/tasks/:id/merge` | device | `{confirm:true}` → merges the task's PRs if checks are green; 6 / min |
| POST | `/dub/upload` | device | raw `video/*` part (≤64 MB; later parts with `x-apex-upload`/`x-apex-offset`, 409 `{stored}`) → 201/200 `{name, sourceUrl, bytes}`, 2 GB total; GET `/dub/source/<name>.mp4` serves it (no auth) |
| POST | `/dub` | device | `{sourceUrl (https), sourceLang?, selfVoice?, selfFace?, voiceUrl?, faceUrl?, consent:true}` → 202 `{id}`; dispatches VIDEO-OTOMASYON `dub-kaggle.yml`; 6 / h / device |
| GET | `/dub/:id`, `/dub/:id/video`, `/dub/status` | device | state from GitHub (`pending/queued/running/done/failed`, current step); video streamed out of artifact `dublaj-<id>` |
| POST | `/video` | device | `{prompt?, aspect 9:16\|16:9, durationSeconds 15–180, voice erkek\|kadın, imageUrl? (https photo → video)}` → 202 `{id}`; dispatches VIDEO-OTOMASYON `generate-video.yml`; 10 / h / device |
| GET | `/video/:id`, `/video/:id/file` | device | same states as dubbing; MP4 from artifact `video-<id>` |
| POST | `/phone` | device | `{action, workspace?, path?}` (allow-list in `phone.ts`) → 202 `{id}`; 409 `phone_busy`; 6 / min |
| GET | `/phone/:id`, `/phone/latest` | device | phone answer `{status done\|queued, ok, result}` from the bridge repo |
| GET/POST | `/admin/devices`, `/admin/devices/:id/revoke`, `/admin/providers/test` | `x-apex-admin` | |

## Commands
```bash
cd server && npm ci && npm run build && npm test     # TypeScript build + node:test suite
cd server && npm run dev                              # local server (needs .env)
cd android && gradle assembleDebug                    # needs Android SDK (CI has it)
```
CI: `.github/workflows/server-build.yml` (build + tests) and `android-build.yml` (APK). Both run on
pull requests; the APK release `apex-v<run>` is published only from `main`.

## Coding standards
- TypeScript strict mode, ES modules, `.js` suffix in relative imports.
- Validate request bodies with zod; return JSON errors with a Turkish `error` and a stable `code`.
- Log with `log.*` from `logger.ts` (JSON lines). Never log keys, tokens or message content;
  pass upstream error text through `sanitizeError`.
- Every server change gets a test in `server/test/`. Mock providers through `llm.transport.call`
  or `globalThis.fetch`; never call real providers in tests.
- User-facing strings are Turkish. Keep the approved black welcome screen and APEX branding.

## Security rules
- Provider API keys exist only in the Render environment. Never in the app, repo or logs.
- Never commit `.env`, keystores, tokens or real invite codes.
- `applicationId` stays `com.nexora.mobile` and the legacy debug keystore is reused so installed
  apps can update; both are deliberate. Introduce a real release key via GitHub Secrets before a
  public store release.
- Do not report a feature as working unless it was tested. Distinguish: unit tests, local server
  smoke test, CI APK build, installation on a device, real-device use.

## Workflow
- Work on a feature branch and open a pull request into `main`; merging to `main` triggers the
  Render auto-deploy (if enabled in the Render dashboard) and the APK release.
- Commit each coherent, tested step separately.

## Completed (2026-11-23)
- Diagnosed unanswered chat messages (see PR): production lacked `/auth/enroll`, device tokens
  were lost on every Render restart, the app hid errors in a status string that was never
  rendered, the worker retried forever when OpenAI or Gemini was missing, and it sent raw JSON
  (including base64 images) to the models.
- New `/chat` endpoint with fallback across 9 providers, timeouts, cooldowns, rate limiting,
  structured logs, `/providers/test`; signed device tokens; bounded worker retries.
- Android: chat via `/chat`, typing indicator, double-send guard, error bubble with retry,
  persistent history, model picker, provider test dialog, 401 → re-enroll.
- Renamed NEXORA leftovers (source package, project name, docs); removed the dead import workflow.
- APEX command structure (Claude CEO → managers → specialists → workers) in the task worker,
  `GET /agents`, tool loop on any OpenAI-compatible provider (unit tests only; not yet run against
  real providers in production).
- Android logo (2026-11-25, owner's image "APEX YAPAY ZEKA ÜSSÜ", steel frame + red X): `apex_mark.png`, launcher
  mipmaps and the adaptive foreground (logo fills the 72 dp visible area on black).
  2026-11-27: new owner image (galaxy + Earth, steel ring, "YAPAY ZEKA ÜSSÜ" + wave) in the same files.
- Android update prompt (2026-11-25, like the owner's F-TRADE card): `showUpdateCard` — navy card, 24 dp corners,
  blue outline, outlined "İNDİR VE KUR" (blue) and "ŞİMDİ DEĞİL" (grey) buttons.
  2026-11-27 (owner: "güncelleme butonu Arena ile aynı olsun"): same colours/sizes as ARENA's `guncelleme.js`; the card
  stays open and downloads inside it ("İNDİRİLİYOR %N" + progress bar, DownloadManager polled), then opens the installer
  and the button turns "KUR"; without install permission it opens that setting and continues when allowed.
  Opening the drawer (menu button or swipe) now hides the keyboard (`drawerKeyboard`).
- Android (2026-11-24): edge-to-edge canvas behind status/navigation bars (`enableEdgeToEdge`,
  light icons); composer is one pill with `+` inside on the left.
- Live voice: `/chat` takes `voice: true` → `VOICE_SYSTEM_PROMPT` (short, spoken, no markdown), 400 tokens,
  last 12 messages, fast provider first (`APEX_VOICE_PROVIDER_ORDER`, default groq,gemini,openai,openrouter).
  The app strips markdown (`speakableText`), speaks sentence by sentence (`speakLive`) and ends the
  listening turn after ~0.9 s of silence.

- Provider resilience (2026-11-24, from Render logs): Groq had retired `llama-3.3-70b-versatile` and
  Gemini's model answered 404, so both now look up a working model from `/models` once and remember it
  (`pickModel`, also in the executor tool loop). Empty balance / no credits (OpenAI, Anthropic, DeepSeek
  on 2026-11-24) is error kind `quota` with a 30-minute cooldown. OpenRouter's free router gets one more
  roll after an empty answer. Voice picks the first healthy lane in `APEX_VOICE_PROVIDER_ORDER`.
- Android: Gemini-style header (owner's screen recording, 2026-11-24): no pills or bar, two-line menu
  glyph, "APEX Otomatik ⌄" left-aligned next to it, pen and ⋯ on the right, 52 dp row; the
  conversation scrolls behind the status bar and the header under a dark fade.
- Android colours/drawer like ChatGPT dark (owner's screenshot, 2026-11-24): pure black canvas,
  drawer #212121 full height with "APEX" title + search, menu rows, flat history (open chat #424242,
  long press to delete, "Tümünü gör…" after 8), blue "Sohbet" pill (#2F6BF2) and green initials avatar;
  the voice button is blue.
- Voice speed measured 2026-11-24 in production: 5 voice turns, all Groq `gpt-oss-120b`, server time
  0.32–1.08 s. Barge-in: while APEX speaks the recognizer stays open (`bargeIn`); `isBargeIn` stops TTS
  when the heard words are a short command (dur/sus/bekle/tamam…) or mostly not in the sentence being
  spoken (filters APEX's own echo). Not yet tested on a device.
- Live screen sharing in voice mode (like Gemini Live), 2026-11-24: `ScreenShareService` (foreground
  service, types mediaProjection|microphone) keeps the latest frame in an ImageReader (~720 px wide);
  each voice turn attaches it as `ekran.jpg` with `screen: true`. Server: `SCREEN_VOICE_PROMPT`, first
  healthy provider in `APEX_VISION_PROVIDER_ORDER` (default openai,gemini,anthropic), 400 tokens.
  One frame per spoken turn, not a video stream. Unit test only; not yet tested on a device
  (background speech recognition while another app is open may be refused by some recognizers).
  Owner test on a Galaxy A52s (2026-11-24): screen sharing worked (Facebook screen described
  correctly), but the recognizer beeped every few seconds while silent (it times out and restarts).
  Fix: `muteBeeps` mutes STREAM_MUSIC/NOTIFICATION/SYSTEM while APEX only listens and unmutes before
  it speaks or when voice mode ends (pref `beeps_muted` undoes it after a crash); barge-in sessions
  restart at most twice per reply. Side effect: other apps' sound is muted while APEX is listening.

- Dubbing (2026-11-24): drawer → **Dublaj** or the header "D" monogram (2026-11-25: `LetterBadge`, replaces ⋯) (owner request 2026-11-25: the ⋯ sheet is now only the
  dubbing panel `DubPanel` in `DubScreen.kt`, no full page; same height as the + sheet (280 dp, measured on the owner's A52s screenshots), opens at that height every time, swipe up → full screen with the jobs list under the form, swipe down → back (`dubSheetSwipe`), no explanatory text: link pill with paste, tiles Dil (cycles Otomatik/EN/DE…) · İşlerim (jobs view in the same height), blue "Dublajı başlat"; consent asked once in a dialog, pref `dub_consent`; "Sohbeti paylaş" moved to the drawer). `server/src/dubbing.ts` dispatches
  `FatihKoc81/VIDEO-OTOMASYON` `.github/workflows/dub-kaggle.yml` (token `DUB_GITHUB_TOKEN` or `GITHUB_TOKEN`,
  needs Actions write on that repo; `DUB_GITHUB_REF` default `main`), which runs `dub_clone.py` in a private Kaggle
  GPU kernel (Demucs, Whisper, NLLB, XTTS-v2 voice clone — non-commercial licence). Stateless:
  the job id lives in the run name `Dublaj <id>`; jobs are listed per device in SharedPreferences `dub_jobs`; the
  video is saved to Movies/APEX (Android 10+). Unit tests only; the Kaggle/GPU path has not run for real yet.

- Video (NEXORA moved into APEX, owner request 2026-11-25): the header pen is now a stylised V (`VeeIcon`);
  a new chat is the drawer's "Sohbet" pill. V opens `VideoSheet` (`VideoScreen.kt`, own overlay, not
  ModalBottomSheet): same height as the + sheet (280 dp content), drag up → full screen with the job list,
  drag down → back / close. Tiles: oran 9:16/16:9 · süre 30/60/90/120 · ses Erkek/Kadın · İşlerim; prompt pill;
  blue "Videoyu oluştur". Jobs in SharedPreferences `video_jobs`. `server/src/video.ts` dispatches
  `generate-video.yml` (same token as dubbing); `video_pipeline.py` there: script via free Groq
  (`DUB_LLM_API_KEY`, else `OPENAI_API_KEY`), edge-tts voice, Pixabay clips (`PIXABAY_API_KEY`, else dark
  background). No auto-publishing. Unit tests only; the workflow has not run from the app yet and the APK
  was not built locally (no Android SDK here; CI builds it).

- Video style "explainer" (2026-11-27, owner's reference: @makineleşelim "İstinat duvarını nasıl kurarsın?" 3D shorts):
  `video_pipeline.video_style` picks it when the prompt says "… nasıl çalışır / kurulur / yapılır / inşa edilir / üretilir"
  (`EXPLAINER_RE`), `VIDEO_STYLE=explainer`, or workflow input / `POST /video` field `style`. The script is a step-by-step
  engineering explanation (`explainer_prompt`, scenes 3.6 s with a `key` word); every scene is a Flux still in a 3D-render
  style (`video_ai.RENDER3D_STYLE`, same object in every scene) with Ken Burns motion, full screen; captions are the spoken
  1–2 words in big Poppins ExtraBold caps at the lower middle, key words teal (`EXPLAINER_TEAL`), topic title + "NASIL
  ÇALIŞIR?" for the first 3 s (`build_explainer_ass`). Stills, not real 3D animation (the Kaggle Wan/LTX bench is not wired in).
  Real runs on the branch: 45975177694 (Flux refused 1/13 scenes as NSFW → old code dropped every image → stock clips; now
  a refused scene tries the fallback model, then borrows its neighbour's picture) and 45976158886 (Cloudflare's daily free
  10,000 neurons were used up → HTTP 429 on all 13, and SDXL Lightning is retired, HTTP 410; now a 429 stops Cloudflare
  for the run and a 410 drops the fallback). One 13-scene video uses most of the free daily allowance. Video file not
  watched from here (artifact storage blocked). `server/src/images.ts` still names the retired SDXL Lightning fallback.
- Video style "kinetic" (2026-11-27, owner's reference short): `media/kinetic.py`. Picked by `VIDEO_STYLE=kinetic`,
  workflow input / `POST /video` `style: "kinetic"`, the app's new "Üslup" tile (Oto/Kinetik/3D/Hikâye, pref `video_style`) or
  words like "kinetik / tipografi / yazı animasyonu" in the prompt. Dark brown background, cream Poppins headlines appearing word by
  word with one salmon `mark` word + bar, grey mono `label`, `number` scenes count up (ease-out), `scramble` scenes resolve random
  characters into the word, `image` scenes are 3D character stills (Flux) with the headline lower left. Scene fields
  `type/show/mark/label/sub` come from the LLM. Rendered locally with a test story (frames checked); not yet run in Actions.
- Dubbing voice engine (2026-11-26, owner asked to try VoiceStudio): VoiceStudio itself was NOT used — its default
  OmniVoice weights are CC-BY-NC and its own licence inventory clears no model for commercial use; it is an
  Electron/Docker app, not something to run in a Kaggle kernel. Instead `dub_clone.py` now defaults to Resemble AI
  Chatterbox Multilingual (`chatterbox-tts==0.1.7`, MIT code + weights per the model card, Turkish included, Perth
  watermark in the output) through `chatterbox_worker.py` (own virtualenv in the kernel, because the package pins
  torch 2.6 / transformers 5.2; JSON lines over stdin, replies prefixed `@@`). `DUB_VOICE_ENGINE` (repository
  variable, default chatterbox; `xtts` = old XTTS-v2) → `kaggle_job.py build` → `--voice-engine`.
  Unit tests + the real worker run end to end with stub chatterbox/librosa/torch modules; the real model has not run
  (Hugging Face is blocked from this sandbox, no GPU here).
- Dubbing translation (2026-11-26): no API key goes into the Kaggle kernel, so it used to translate with NLLB-200
  (CC-BY-NC). Now `translate_offline` runs the same JSON dubbing prompt (`build_translate_messages`, line lengths
  fit the timing) on a local Qwen3-4B-Instruct-2507 (`DUB_LOCAL_LLM`, Apache-2.0, `LocalChat`), freed before the voice
  clone loads (translation is now step 3, speakers step 4); NLLB only as a warned fallback
  (`DUB_LOCAL_TRANSLATOR=nllb` forces it). `dublaj.json` records `translator` and `voice_clone`. Kernel installs
  `transformers>=4.56` + `accelerate`. Unit tests with a fake chat model; the real model has not run here.
- Lip sync removed (owner 2026-12-03: "Dudaktan vazgeçtim, koddan da her yerden de sil"): no LatentSync, no `lipsync`
  input/field/tile anywhere (app, server, workflow, kernel, notebook). Dubs keep the original lips.
  Turkish source (owner same day): own-voice jobs never translate a Turkish video — `eleven_self.detect_language` (ElevenLabs
  Speech-to-Text `scribe_v1` on the first 30 s) when no language is given, "tr" → only Speech-to-Text voice change + face;
  app Dil tile has TR, and "türkçe video" / "video türkçe" in a chat order sets `lang = tr`.
- Dubbing source links (2026-11-27): the app sends YouTube page links, which were saved as an HTML page
  (`moov atom not found`). `dub_pipeline.fetch_source` now sends page hosts (`is_page_url`) and text/html answers
  through yt-dlp (`fetch_with_ytdlp`, 720p MP4). YouTube answers BOTH Kaggle (run 45917208349) and the GitHub runner
  (run 45918119109) with "Sign in to confirm you're not a bot" — datacenter IPs are blocked. So the workflow step
  "Kaynak videoyu indir" downloads page links on the runner (`kaggle_job.py stage`), uploads them as a private Kaggle
  dataset `dublaj-kaynak-<id>` (`wait-dataset`), the kernel reads `/kaggle/input/**/source.mp4`; a page link that
  cannot be downloaded fails that step before any GPU time. Optional secret `YT_COOKIES` (Netscape cookies.txt,
  ideally from a spare Google account) is passed to yt-dlp as `--cookies`. `GET /dub/:id` returns `reason` (Turkish,
  from the failed step, `failureReason`) and the app shows it. `DUB_REF` now defaults to the ref the workflow runs on.
- First real dub end to end (2026-11-27, run 45925262692, 12 min on Kaggle, artifact dublaj-a1b2c3d4e5fe, 3 files
  875 KB) from `media/tests/fixtures/dub_sample_en.mp4` (15 s espeak-ng English over testsrc, kept for smoke runs).
  Fixes found on the way, one Kaggle run each: faster-whisper 1.1.1 + PyAV 15 (`metadata_errors`) → `read_wav16k`
  passes samples; `libcublas.so.12` missing → kernel installs `nvidia-cublas-cu12`/`nvidia-cudnn-cu12==9.*` and sets
  LD_LIBRARY_PATH, Whisper redoes on CPU if the GPU run fails (segments are lazy); perth watermarker None →
  `setuptools<81` in cb-venv (pkg_resources); `refs/` never created → `assign_speakers` mkdirs; raw clone wav and its
  resampled copy shared one name → `raw_%04d`. The output video was not watched from here (artifact storage blocked);
  YouTube links still need `YT_COOKIES`.
- Dubbing from a phone file (2026-11-27): the owner's YouTube job (run 45957450001) failed again with "not a bot" and
  the owner has NO computer (only the phone), so cookies cannot be exported. The dub panel's link pill has an upload
  button (video picker, `uploadDubSource`, streamed, % on the button) → `POST /dub/upload` (raw `video/*` body,
  `server/src/dubUploads.ts`, streamed to the temp disk, `DUB_UPLOAD_MAX_MB` default 300, deleted after
  `DUB_UPLOAD_TTL_HOURS` 6) → `{sourceUrl: <RENDER_EXTERNAL_URL>/dub/source/<32 hex>.mp4}` (no device auth; the
  random name is the key) → normal `POST /dub`. The workflow's stage step copies such URLs (`is_upload_url`) into the
  private Kaggle dataset right away, because Render's disk dies on spin-down/deploy. Unit tests only; not yet run
  from the device.
  Owner follow-up (same day): "paste the link, press start, it should download it itself". YouTube/TikTok/… links
  (`isPageUrl`, same hosts as `PAGE_HOSTS`) are now downloaded ON THE PHONE (`PhoneDownload.kt`, youtubedl-android
  `io.github.junkfood02.youtubedl-android:library:0.18.1`: bundled Python + QuickJS, yt-dlp updated from GitHub at
  most once a day), then uploaded the same way; the button shows "İndiriliyor %" then "Yükleniyor %". No ffmpeg module
  (140 MB AAR), so only single-file formats (`b[ext=mp4][height<=720]/b`, usually 360p). APK: abiFilters arm64-v8a +
  armeabi-v7a, `extractNativeLibs` + legacy jniLibs packaging (the library runs libpython.so as an executable),
  about +30 MB. CI build only; not yet run on the device.
  No 300 MB cap any more (owner: "parça parça indirsin, birleştirsin"): yt-dlp fetches in 10 MB HTTP chunks with
  retries (`--http-chunk-size 10M`), the app uploads in 16 MB parts (`x-apex-upload` + `x-apex-offset`; 409 returns
  `stored` so a part whose answer was lost is skipped, IO errors retry 5×), the server appends them
  (`DUB_UPLOAD_PART_MB` 64 per request, `DUB_UPLOAD_MAX_MB` 2048 total, ENOSPC → 507). Pipeline download limits are
  2 GB. Long videos still face the workflow's 270-minute Kaggle wait and the weekly GPU quota.

- Canlı Dublaj (2026-11-27, owner request: live Turkish dubbing of any film on Google TV and the phone): separate app
  `livedub/` (`com.apex.canlidublaj`, one APK for phone + Android TV: leanback launcher, banner, D-pad focus rings;
  workflow `livedub-build.yml`, release `canli-dublaj-v<run>` from main). `DubService` (foreground, mediaProjection)
  captures other apps' media sound with AudioPlaybackCapture (48 kHz stereo), `Segmenter` cuts 16 kHz pieces at pauses
  (2.5–7 s), `POST /livedub/segment` (`server/src/livedub.ts`: Groq Whisper verbose_json auto language, drops
  no-speech > 0.6 and Turkish speech, translates with `LIVEDUB_SYSTEM_PROMPT`), on-device Turkish TTS
  (`synthesizeToFile`) with one voice/pitch per speaker (`Speakers`, pitch clustering; NOT a voice clone), mixed with
  the original at 15 % (ducked under the dub) into its own AudioTrack on the ALARM channel; media volume is muted while
  it runs (volume keys are moved to the alarm channel, restored on stop). The app is excluded from capture
  (`allowAudioPlaybackCapture=false`). Limits: Netflix/HBO Max/Disney+ opt out of playback capture (silence → warning);
  HDMI sticks with fixed media volume cannot mute the original; Groq free Whisper ≈ 20 req/min, 2000/day (~1–2 films).
  Unit tests (server + JVM tests for Audio/Segmenter/Speakers/PcmQueue); APK built by CI only; not yet run on a device.
- Film dublajı (owner follow-up 2026-11-27: "paste the film link, it prepares the Turkish lines and who says them, I press
  start and open the film; film sound at a third, Turkish on top"): tab "Film dublajı" (default). `server/src/filmscript.ts`:
  `resolveTitle` (Netflix/HBO/IMDb page og:title, YouTube oEmbed, typed name), `findSubtitles` (OpenSubtitles REST:
  `OPENSUBTITLES_API_KEY` required, optional `OPENSUBTITLES_USERNAME`/`PASSWORD`; Turkish preferred, else English),
  `parseSubtitles` (SRT/VTT, tags/sound notes removed, "- a / - b" split), `buildScript` (batches of 60,
  `SCRIPT_SYSTEM_PROMPT`: speaker, gender m/f/?, Turkish text). Jobs in memory (keepalive via `registerActivity`).
  Or the user picks an .srt on the phone (UTF-8 / Windows-1254). App: `Prepare` polls, saves to `filesDir/films`,
  notifies "Türkçe dublaj hazır". `PlayService` (foreground mediaPlayback): film position from the film app's
  MediaSession (`MediaListener` = notification access), `CueClock` (seek/late handling), TTS rendered ~20 s ahead per
  character (`castVoices`), AudioTrack on ALARM; media volume → `filmPercent` (33 %) of itself, alarm at the film's old
  level, volume keys keep the ratio; offset ±0.5 s (app + phone notification). No notification access (some TVs hide
  the screen) → manual clock from Başlat, paused while `isMusicActive` is false. No voice clone, no film audio is read.
  Production check 2026-11-27 (merge 22eda7e, OpenSubtitles key + login in Render): Netflix link
  `netflix.com/title/70131314` → "Inception", Turkish subtitle, 1663 lines, 381 s (batches 4 at a time,
  `FILMSCRIPT_CONCURRENCY`; one at a time took ~20 min and two env-update redeploys killed it), speakers Cobb 547,
  Arthur 373, Ariadne 207, Saito 136, Mal 113, 111 unknown ("?"). Groq was rate-limited, most batches ran on FreeLLMAPI.
  The app restarts a preparation once when the server forgot it (404). Not yet run on a device.

- Drawer "Sohbet" while a reply is pending (2026-11-28, owner: "yan menüdeki yeni sohbet hatası"): the pill was disabled
  (`enabled = !sending`) and `newChat`/`openSavedChat` returned while `sending`. Now `detachPending` cancels the chat call,
  bumps `chatGen` and unlocks the composer; every background callback of chat/task/merge runs through `ui(gen)`, so a late
  reply never lands in the new chat; task polling stops (the server task keeps running). Not compiled here (no Android SDK
  in this sandbox); CI builds the APK. Replaces ChatGPT's unwanted PR #81/#82 on GitHub.

- ■ stop during an agent task (2026-11-28, owner: "durdurma çalışmıyor"): the button only toasted "Görev arka planda
  sürüyor". `stopPending` now calls `POST /tasks/:id/cancel` (also when pressed before `POST /tasks` answered,
  `cancelWhenStarted`), detaches and shows "Görev durduruldu."; the worker re-checks `isCancelled` after each turn / fast
  answer / error, so a cancelled task is never completed, auto-merged or requeued (it stops after the running turn).
- Logo 2026-11-30 (owner image: four-petal blue/purple/orange knot with an orange star in a glowing rounded frame; before: 2026-11-28 spiral galaxy) in `apex_mark.png`, launcher mipmaps
  and the adaptive foreground (72 dp on black).

- ZIP hand-off (2026-11-28, GitHub account flagged: no app can be authorized, Claude cannot push): Claude works on a
  local copy and gives the owner a ZIP of changed files (same paths; `_silinecek.txt` lists deletions). The owner uploads
  it to the repo root on github.com; `.github/workflows/zip-uygula.yml` unpacks it, deletes the ZIP, commits to main and
  dispatches the builds (android/server/livedub/media). Workflow files cannot travel this way. Back to normal PRs once
  the flag is lifted.

- Local APK (2026-11-28): GitHub Actions also stopped running for the flagged account, so the APK was built in the Claude
  sandbox (Android SDK from dl.google.com, owner accepted the SDK licence; `gradle assembleDebug`, same stable keystore)
  with versionCode 400 and handed to the owner as a file. CI's versionCode offset is now +200 so later CI builds
  (run 286 → 486) still update over it. Until CI runs again, "Güncellemeleri denetle" offers the older v285 (downgrade).

- DublajTR (livedub/, eski adı Canlı Dublaj; 2026-11-29): Anlık dublaj sekmesi kaldırıldı, yalnız Film dublajı. Film satırları
  sunucuda OpenAI gpt-4o-mini-tts ile seslendirilir (`POST /livedub/tts`, `server/src/dubtts.ts`; erkek onyx/ash/echo…,
  kadın nova/coral/shimmer…, satırın duygusu `d` alanından talimat olarak; ücretli, sahip onayı 2026-11-29, `DUBLAJ_TTS_MODEL`,
  `DUBLAJ_TTS_RATE_PER_MIN`). Sunucu yoksa/hata verirse telefonun Google TTS sesine düşülür. Film senaryosuna `d` (duygu) eklendi.
  YouTube adı telefonda oEmbed ile alınır; "YouTube" ya da <60 satırlık sonuç "Film bulunamadı" sayılır. Sunucu kısmı GitHub
  kısıtlaması yüzünden henüz canlıda değil (Render GitHub'a erişemiyor).
- Ortak film kütüphanesi (sahip 2026-11-29: "bir filme bir defa para verilsin, 1000 kişi izlese de"): `server/src/blobstore.ts`
  (Cloudflare R2: `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`; yoksa yerel disk `FILMLIB_DIR`,
  Render'da her deploy'da silinir) + `server/src/filmlib.ts`. Hazırlanan senaryo `lib/films/<slug>.json` + `lib/index.json`
  (≥60 satır, aynı slug varsa ilki kalır); "Hazırla" adı kütüphanede bulursa altyazı/çeviri yapmadan biter (`fromLibrary`).
  TTS artık Ogg Opus ve içerik özetiyle `tts/<sha256>.ogg` olarak depolanır (hız 0.05 adım); aynı satır ikinci kez OpenAI'a
  gitmez (`x-dublaj-cache: hit`). `GET /livedub/library`, `GET /livedub/library/:id`. Uygulama: "Hazır filmler" penceresi
  (Ekle), satır sesleri `filesDir/ses/<film>/` altında kalır (film silinince gider), `Decode.kt` Opus/MP3/WAV çözer.
  Depo sınırı (sahip "Limit koyalım"): `LimitedStore`, `FILMLIB_MAX_GB` varsayılan 9 (R2 ücretsiz 10 GB); `usage.json` yazılan
  baytı tutar, dolunca yeni dosya yazılmaz. Cloudflare'de ayrıca $1 Budget Alert (yalnız e-posta).
  Aylık ses bütçesi (sahip "Limit belirleyelim"): `DUBLAJ_TTS_MONTHLY_USD` varsayılan 10, karakterle tahmin (`DUBLAJ_TTS_CHARS_PER_USD`
  64000 ≈ 1 $/film), `tts-usage/<ay>.json`; dolunca 429 `tts_budget`, uygulama telefonun sesine geçer, depodaki satırlar çalar.
  Android TV (sahip 2026-11-29: asıl kullanım TV): aynı APK TV'ye kurulur (leanback, banner); TV'de sayfa iki sütun
  (solda hazırlama, sağda filmler). Her sürümde APK "DublajTR-TV-<sürüm>.apk" adıyla verilir.
  Ödeme/satın alma yok (sahip kendisi ayarlayacak). Telif uyarısı sahibe söylendi (dublaj dağıtımı hak gerektirir).

- 2026-12-03 (owner: "modeller yazmıyor, seçemiyorum", "emirler V ve D'yi harekete geçirsin", "benim sesim ve yüzümle yeniden
  oluştur"): model picker is `ModelListPopup` (`ModelList.kt`, translucent vertical list, loading/retry). `parseMediaOrder`
  (`MediaOrders.kt`) sends chat orders to V (`VideoSheet(order)`, starts at once) or D (`DubPanel(order, orderUri)`; link in the
  text or a video attached with +). D tile "Ben": owner's voice sample (audio/video) and face photo, persistable URIs, uploaded via
  `/dub/upload` (now audio/image too) → `/dub {voiceUrl, faceUrl}` → workflow inputs `voice_url`/`face_url` → dataset
  `voice.bin`/`face.img` → `dub_clone.py --voice-ref` (every line in that voice) / `--face` (`face_swap.py`, InsightFace buffalo_l
  + inswapper_128, non-commercial licences; failure keeps the original face, `uyari.txt`). Such jobs skip
  ElevenLabs. Unit tests + CI APK build; not yet run on Kaggle or a device.
  Same day (owner: "ElevenLabs'te ses kaydım var, onu al; önce onu dene, kredi bitince Kaggle"): "Ben"/"sesimle" sends
  `selfVoice: true` → input `self_voice=eleven`. Workflow: `eleven_self.py sample` saves the owner's ElevenLabs voice recording
  (first cloned/professional voice, or `vars.ELEVENLABS_VOICE_ID`) into the dataset as `voice.bin`; `eleven_self.py convert`
  dubs to Turkish (ElevenLabs Dubbing, skipped for `tr`) and turns the speech into that voice (Speech-to-Speech
  `eleven_multilingual_sts_v2`, 4-min chunks, original at 12 %). Face too → Kaggle `--face-only` (face swap only on the
  ElevenLabs result). Any ElevenLabs failure (credit/429) → Kaggle full pipeline with the ElevenLabs recording as `--voice-ref`.
  A phone sample (menu "Yedek seç") replaces that recording for Kaggle. Unit tests only; not run against ElevenLabs.
  Owner (same day): "ses klonunu Kaggle'a da kaydet, APEX'e de": `server/src/selfvoice.ts` copies the sample of the owner's
  own ElevenLabs voice (`ELEVENLABS_SELF_VOICE_ID` or first cloned/professional) into R2 `voice/self.bin` (+ `self.json`) at
  start and on the first own-voice job; `GET /voice/self`, `POST /voice/self/sync`; `/dub {selfVoice}` without a phone sample
  sends `voice_url=<RENDER_EXTERNAL_URL>/dub/voice/<HMAC key>`. `ses-klonu-kaggle.yml` (dispatch) stores it as the private
  Kaggle dataset `<user>/apex-ses-klonu`; `dub-kaggle.yml` attaches it to own-voice kernels (`SELF_DATASET`).
  Owner's own file (30 s mp3 sent in chat, "Kullan işte bunu"): `server/assets/ses_klonu.enc` (AES-256-GCM, nonce|ct|tag; key
  `SES_KLONU_KEY` only in Render — public repo, GitHub secrets cannot be written from the session). `ensureSelfVoice` prefers it
  over the ElevenLabs sample (`source: owner-file:<sha>`). Runner links are short-lived (`issueVoiceLink`, 3 uses / 6 h)
  because workflow inputs are public. At start the server dispatches `ses-klonu-kaggle.yml {voice_url}` once, again only
  if that run failed. ElevenLabs voice picking: own `cloned` first, `professional` only with `is_owner` (library "Jessica"
  was picked once). 2026-12-03: delivery to the runner verified (779,271 bytes); Kaggle answered 401 with the stored
  KAGGLE_KEY (legacy key expired?) → workflows accept new `KGAT_` tokens (CLI ≥1.7, `KAGGLE_API_TOKEN`).
  Owner's face (3 photos sent in chat, "Yüzümü de ekle"; the colour frontal one kept): `server/assets/yuz.enc` (same key/format).
  `/dub {selfFace: true}` without a phone photo → `face_url=<base>/dub/face/<link>` (short-lived, 3 uses). App: "Yüzüm" no longer
  forces a picker; "Yedek seç" overrides with a phone photo. Kaggle dataset `apex-ses-klonu` run 47164989918 ok (voice).
  2026-12-03 test dub ae0a3d556766: the ElevenLabs key lacks `dubbing_write` (401) and the Kaggle kernel stayed `queued`
  for 2 h. Now: no Dubbing → `eleven_self.runner_dub` (dub_pipeline on the runner: Whisper + `DUB_LLM_API_KEY` translation +
  edge-tts) then STS into the owner's voice; the face is swapped on the runner CPU (step "Yüzü değiştir (CPU)", ~20 s CPU per
  video second, frames detection-only, `DUB_FACE_DET`); Kaggle only if that fails; `wait` gives up after `KAGGLE_QUEUE_MINUTES`
  (45) queued. inswapper URL fixed (`models-3.0.0`; the old one was 404). CPU swap verified locally on a 20 s clip.

- APEX's own voice clone (owner 2026-12-08: "ElevenLabs'e bağımlı mı kalacağız? Klonumuz bir defa kaydedilsin, oradan üretsin";
  same day: "bedava hakkımız bitene kadar ElevenLabs, ürettiği sesler referans olsun ki sesimiz gelişsin"). Order for own-voice dubs
  in `dub-kaggle.yml`: ElevenLabs first (free quota) → step "Kendi ses klonunla dublaj (APEX, CPU)" when it fails → Kaggle.
  The own step runs `dub_clone.py --voice-ref srcdata/voice.bin` (the owner's stored recording `ses_klonu.enc`, served by Render)
  on the GitHub runner CPU — Demucs, Whisper small, `DUB_LLM_API_KEY` translation, Chatterbox Multilingual (MIT) in a Python 3.11
  venv (`$RUNNER_TEMP/cb`, CPU torch 2.6), face swap too when `face.img` exists. Verified 2026-12-08 on the 15 s fixture (run
  47995359438, ~4.5 min, voicing 92 s CPU). Videos over `vars.SELF_CPU_MAX_SECONDS` (900) go to Kaggle; `vars.SELF_VOICE_ENGINE=apex`
  skips ElevenLabs. References: after every successful ElevenLabs own-voice dub `eleven_self.save_reference` cuts ≤ 90 s of the
  result (`kout/ses_referansi.mp3`) and the workflow posts it to `POST /dub/voice/<link>/ref` (≤ 2 per link) → R2 ring
  `voice/refs/<0..11>.mp3` + `voice/refs.json` (`SELF_VOICE_REFS_MAX` 12). The own step downloads them (`GET …/refs`,
  `…/ref/<slot>`, do not use up the link) as `--voice-extra`; `chatterbox_worker.blend_speaker` sets the speaker embedding to
  50 % recording + 50 % mean of the pieces (timbre prompt stays the recording). Unit tests only for the reference path. Real
  improvement beyond this needs fine-tuning on the collected pieces (not done).

- Owner voice library (owner 2026-12-08: "ses kayıtlarımı ekleyeyim, ElevenLabs'teki ve başka yerdeki seslerimi al, her videoya uygun
  tonu ayarlayan bir sistem yap, APEX'e ekle"): `server/src/voicelib.ts`, R2 `voice/lib/<sha16>` + `voice/lib.json` (≤ `VOICE_LIB_MAX` 40,
  25 MB each, same audio kept once). Sources: app recordings (`POST /voice/samples`, raw body, `x-apex-name`; also pushed to the owner's
  ElevenLabs voice via `/voices/<id>/edit`, best effort, `eleven: true` when it worked), the owner file, the saved recording and every
  sample of his own ElevenLabs voices (`POST /voice/samples/import`; run once at start when the library has none). `GET /voice/samples`,
  `DELETE /voice/samples/:id`. `materialList` fixes one order (0 = voice.bin, library newest first, then ElevenLabs result pieces, ≤ 12)
  shared by Modal (`syncOwnVoice`) and the runner (`GET /dub/voice/<link>/samples`, `/sample/<i>` → `srcdata/lib/<i>.bin`).
  Per video `media/voice_match.py` compares the video's speech (Whisper segments of the Demucs vocals) with every recording —
  intonation spread, loudness dynamics, brightness, speech density — and the closest one becomes Chatterbox's timbre prompt; the
  speaker signature stays the blend of all. The GPU path sends that index as `ref` to `/speak` (Modal prepares conds per prompt lazily).
  Owner's 7 recordings sent in chat (2026-12-08, ~22 min, "bunları kullan"): `server/assets/ses_kayitlari/ses_NN.enc` (same key/format
  as `ses_klonu.enc`), imported at every start (`ownerRecordings`, deduped) and pushed once to his ElevenLabs clone (best effort).
  Tones (owner: "ElevenLabs'te tek sesim var, daha fazla ses ürettirelim"): `generateToneSamples` has his ElevenLabs voice read 6
  Turkish texts (sakin, coşkulu, gür, sohbet, haber, duygulu; own `voice_settings` each) into the library (source `eleven-tts`), once at
  start and via `POST /voice/samples/generate` / app button; synthetic audio is NOT added back to the ElevenLabs clone. Material ≤ 16.
  App: "Ses kayıtlarım" in the "Benim sesim ve yüzüm" dialog (`VoiceLibrary.kt`: record ≤ 3 min AAC 44.1 kHz, add a file, pull from
  ElevenLabs, list, delete). Unit tests only; ElevenLabs edit permission and the real matching on a dub not yet verified.

- Main character only (owner 2026-12-08, permanent: "Diğer oyuncuların sesi bozuluyor. Ben sadece en çok konuşması olan …
  baş karakteri seslendiriyorum. Bundan sonra hep böyle olacak."): every own-voice dub changes ONLY the speaker with the most
  speech time. `eleven_self.main_speaker_segments` diarizes the original video's Demucs vocals with ElevenLabs Speech-to-Text
  (`scribe_v1`, `diarize=true`; verified against the real API), groups words into turns (`turns_from_words`, gap 0.6 s), picks the
  longest talker (`main_speaker`); fallback Resemblyzer clustering (not installed on the runner → old behaviour with a warning).
  `convert` gates the speech to those turns before STS (`gate_audio`, other actors never reach ElevenLabs) and `gated_mix` changes
  only them: Turkish videos keep the other actors' original voices, translated ones keep their Turkish dub voices.
  APEX clone (`dub_clone.py --voice-ref`): `main_speaker_lines` (ElevenLabs diarization, else voice-model signatures, else
  `spectral_signature`); Turkish video → only the main lines are voiced and `keep_others` keeps the original audio elsewhere;
  translated → other actors get edge-tts `tr-TR-AhmetNeural`. `dublaj.json` → `only_main_speaker`. Unit tests; no real dub yet.
- Face = main character only (owner 2026-12-10, permanent: "Sadece baş rol. En çok konuşan. Unutma sakın. Her video için geçerli"):
  `face_swap.swap_video(turns=…)` swaps ONLY the face of the speaker with the most speech time, never other actors. 48 frames
  sampled inside the main speaker's turns (`eleven_self` writes `main_turns` into `dublaj.json`, runner step passes
  `--main-turns kout/eleven/dublaj.json`; the APEX clone path uses `main_speaker_lines`) → InsightFace identities clustered,
  the one seen in most frames is the hero (`main_identity`); each frame swaps only the face matching it (cos ≥ 0.3,
  `pick_target`, IoU tracking skips recognition). No turns → most-seen face of the whole video. Frames are scaled to 720p
  first (`fit_size`, `DUB_FACE_MAX`). CPU swap ≈ 0.8 s/frame here (inswapper dominates; int8 quantization gave no gain).
  Owner 2026-12-11 ("Yüzü hiç güzel yapmamış"): inswapper outputs a 128×128 face (blurry at 720p), so every swapped face is
  sharpened by GPEN-BFR-256 onnx (`Enhancer`, FFHQ 5-point alignment, feathered paste, 80 % `DUB_FACE_ENHANCE`;
  `DUB_ENHANCER_URL` = gfpgan_1.4.onnx is similar but ~1.4 s/frame vs 0.16 s). Checked on a test photo + 1.5 s clip here.
  Same day ("Bi saat oldu ama.": a phone video sat > 1 h in "Yüzü değiştir (CPU)"): the swap runs on the owner's Modal L4 first —
  `modal/face_app.py` (app `apex-yuz`, function `swap(video, face, turns) -> bytes`, same `face_swap.swap_video`, weights in the
  image, onnxruntime-gpu), deployed + GPU-checked by `face-modal.yml`; `dub_clone.swap_face` → `face_swap.swap_remote` when
  `MODAL_TOKEN_ID` is set (runner steps get the Modal secrets), any error → local CPU as before; `DUB_FACE_GPU=0` skips Modal.
- APEX Ses on GPU (owner 2026-12-08: "cevap hızlanır mı? Yap. Ama kalite düşmesin"): `modal/voice_app.py` (app `apex-ses`, L4,
  idle 300 s, max 1 container, weights baked in, deployed by `voice-modal.yml` on push to it/`chatterbox_worker.py`) runs the SAME
  Chatterbox Multilingual + `chatterbox_worker.Worker` (incl. `blend_speaker`) as the dub; the voice (owner recording + ≤ 8 newest
  ElevenLabs pieces) is posted once per version by `server/src/ownvoice.ts` (`syncOwnVoice`, at start and after every new piece;
  Modal Dict `apex-ses`; 409 from /speak → resend). Auth = `HERETIC_API_KEY` (Modal secret `apex-heretic-key`); URL default
  `https://fatihkoc7--apex-ses-voicegen-web.us-east.modal.run` (`APEX_VOICE_URL`), `APEX_VOICE_OWN=false` turns it off. Uses:
  `/voice/tts` answers in the owner's voice (`x-apex-voice: own`) if the GPU answers within `APEX_VOICE_OWN_TIMEOUT_MS` (7000),
  else OpenAI as before; `/chat {voice:true}` wakes it. Dub: `GET/POST /dub/voice/<link>/speak` (link not used up) → own step
  passes `--voice-remote` (`RemoteVoices`, wav per line) and skips the CPU Chatterbox install; GPU failure → same clone on CPU.

- APEX Klon — professional voice clone (owner 2026-12-10: "Profesyonel ses klonu teknolojisini Apex'in içine koy. Benim yüklediğim
  seslerden profesyonel ses klonunu sen yap. Eleven ne yapsın, yaptığı kadar iyi olsun"): a model TRAINED on all his real recordings
  (like ElevenLabs PVC, not an instant clone). `modal/clone_app.py` (app `apex-klon`, L4, Volume `apex-klon` ~70 MB for the model,
  Dict `apex-klon` for status): RVC v2 via Applio (MIT, pinned commit), ContentVec + RMVPE + HiFi-GAN 40 kHz pretrained, 250 epochs
  (`APEX_KLON_EPOCHS`), `/upload` (raw sample), `/train {ids, version, epochs}` (spawns `train`, ≤ 5 h), `/health`, `/convert?pitch=`
  (WAV). Deployed by `clone-modal.yml` on push to it; auth = `HERETIC_API_KEY`; URL default
  `https://fatihkoc7--apex-klon-web.us-east.modal.run` (`APEX_KLON_URL`, `APEX_KLON=false` off). `server/src/proclone.ts`
  (`syncProClone`, at start and after every new app recording): training set = voice library without `eleven-tts` (synthetic),
  version = hash of the ids; a new set retrains, a failed set waits 24 h. `GET /voice/clone`, `POST /voice/clone/train {force}`;
  runner: `GET /dub/voice/<link>/clone` → `{ready}`, `POST /dub/voice/<link>/convert?pitch=` (raw ≤ 40 MB → WAV).
  `eleven_self.convert` asks `clone_url()` (VOICE_URL link) and, when ready, converts every main-speaker chunk with the clone
  (`clone_convert`, 3 tries; pitch moved by RVC to his median F0 instead of rubberband), else ElevenLabs STS per chunk;
  `dublaj.json` → `voice_engine`. Unit tests only; first real training/deploy not yet verified when written.
- Phone management (owner 2026-12-03: "Samsung telefonun yönetim emrini Termux yöntemiyle Apex'e ver"): `server/src/phone.ts`
  writes `queue/task.json` of the private repo `FatihKoc81/-TERMUX-COMMAND-BRIDGE` (`PHONE_BRIDGE_REPO`, token
  `PHONE_BRIDGE_TOKEN` or `GITHUB_TOKEN`) and waits ≤110 s (`PHONE_WAIT_MS`) for `results/<id>.json`; the phone's `agent.py`
  (Termux, pulls every 15 s, self-updates when a new agent.py arrives) runs ONE allow-listed action: device_status (model,
  Android, battery via Termux:API, uptime, memory, storage), services_status (FreeLLMAPI 127.0.0.1:3001 + cloudflared),
  restart_services (only stopped ones, via their Termux:Boot scripts), update_bridge, and the F-TRADE/freellmapi project
  actions. No shell strings, no app/account/file deletion. `/chat` orders (`phoneOrder`: "telefon durumu", "telefon
  servisleri", "… yeniden başlat", "telefon köprüsünü güncelle", "telefon komutları") answer directly (provider `telefon`);
  executor tool `phone_command`. The phone was on the old agent (last result 2026-11-23); the owner must run once in
  Termux: `cd ~/-TERMUX-COMMAND-BRIDGE && git pull && bash kur.sh` (also adds Termux:Boot autostart `30-apex-bridge.sh`).
  Unit tests only; not yet run against the real phone.
  Owner 2026-12-03 ("Bütün yetkileri ver … ne istersem hepsini yapsın"): bridge action `shell` — the owner's own typed
  command, verbatim, `bash -lc` in Termux `$HOME` (≤ 10 min from chat, ≤ 30 min via `/phone`): chat "telefonda çalıştır: …",
  "termux: …" or "$ …"; "telefon son sonuç" shows `results/latest.json`. The executor tool `phone_command` cannot send
  `shell` (AI-written commands never run on the phone).
  Gallery orders (same day, `Gallery.kt` + `galleryRef` in `MediaOrders.kt`): "galerideki son resmi videoya dönüştür" →
  newest MediaStore photo → JPEG (≤ 2048 px) → `/dub/upload` → `/video {imageUrl}` → workflow input `image_url` →
  `video_pipeline.fetch_photo` + `describe_photo` (Gemini looks at it, the script is about it) and the photo is every
  scene with Ken Burns motion. "galerideki 3 dakikalık videoyu benim sesimle dublaj yap" → newest video within
  max(20 s, 20 %) of that length → D panel as if attached with + (own voice). Media permission asked once
  (READ_MEDIA_IMAGES/VIDEO, 14+ partial access). A photo attached with + and "videoya dönüştür" works the same way.
  Unit tests (server, media) + CI APK build only; not yet run on the device.
  2026-12-04 (owner: "rast gele bi resim oluşturmuş"): the "newest gallery photo" was APEX's own saved Flux picture
  (Pictures/APEX) → `Gallery.newest` skips RELATIVE_PATH `%APEX%` and `Download%`; `isImageRequest` ignores galeri/videoya.
  Message orders (owner: "Aşkıma mesaj at. Seni seviyorum yaz." got "doğrudan mesaj gönderemiyorum"): `Messages.kt`
  `parseMessageOrder` ("<kişi> mesaj/sms at|gönder|yolla … <metin> yaz", "'…' diye mesaj at", typo "mesaj ay") → contact
  from the phone book (`findContact`, Turkish suffix stems aşkıma→aşkım) → SMS sent directly with SmsManager (READ_CONTACTS +
  SEND_SMS asked once, result shown); WhatsApp anywhere in the order ("WhatsApp'tan", "whatsapp üzerinden", typos masaj/yağız handled) → WhatsApp chat opened
  with the text and `WaSendService` (accessibility service "APEX WhatsApp gönderici", enabled once; the app opens the
  setting and resends on return) presses `:id/send` within 25 s, then goes back. CI APK only.
  "Hey APEX" (owner 2026-12-04, "telefon kapalıyken de"): drawer switch (pref `hey_apex`) → `WakeService` (microphone
  foreground service, partial wake lock, START_STICKY) runs offline Vosk (`com.alphacephei:vosk-android:0.3.47`, model
  vosk-model-small-en-us-0.15 downloaded once from alphacephei.com into `filesDir/vosk-en`, grammar "hey apex"/"okay apex").
  On the phrase: screen on, APEX opened over the lock screen (overlay permission + full-screen notification), voice mode
  starts and takes the order; the service frees the mic while voice mode runs and listens again afterwards. Not after a
  reboot until APEX is opened once (Android 14 forbids starting microphone services at boot). Persistent notice: channel
  `hey_apex` (MIN, secret on lock screen); enabling opens its channel settings so the owner switches it off (owner: "sürekli
  bildirim olmasın"; the service keeps running). CI APK only.
  Owner test 2026-12-04 ("ekran kapalıyken zor duyuyor", "Apex hakkında ne öğrenmek istersiniz diyor", "ekranı açmıyor"):
  MIC source + ×3 software gain, "apex" alone also wakes; Android 14+ needs "Tam ekran bildirimleri"
  (`canUseFullScreenIntent`, asked in the Hey APEX setup) to turn the screen on; `stripWake` removes "Hey APEX" from
  the order; voice turns handled on the phone (SMS/WhatsApp/V/D) are spoken back; "Aşkıma mesaj at" without a text asks
  "… için ne yazayım?" and the next sentence is sent (`pendingMsgTo`).
  Voice WhatsApp order answered "doğrudan mesaj gönderemiyorum" (owner screenshot): phrasings the app parser misses reach
  `/chat`; `server/src/messageorder.ts` (`isMessageIntent` + LLM JSON {to, body, channel}) returns `action: {type:"message"}` and the
  app runs it (`executeMessage`, spoken back in voice mode). SYSTEM_PROMPT forbids "mesaj gönderemiyorum".
  Owner 2026-12-04 ("bi uyanmıyor", "cebimdeyken kendi kendine uyanıyor", "menü açık", "talimat almıyor", "ses kalitesi seninle aynı"):
  wake only on a FINAL Vosk result "hey/okay/hi apex" with word conf ≥ 0.7, never while the proximity sensor is covered, gain ×2;
  `WakeService.pendingWake` starts voice mode also when the wake created the activity (the counter was already bumped);
  the drawer snaps closed on wake. `/chat` phone actions (`isPhoneActionIntent` / `extractPhoneAction`): message, call
  (CALL_PHONE, dialer until granted), open app (launcher label match), alarm (AlarmClock, skip UI) — `PhoneActions.kt`; task
  orders now also work in voice; VOICE_SYSTEM_PROMPT forbids "yapamıyorum". Voice replies use `POST /voice/tts` (OpenAI
  gpt-4o-mini-tts, voice `APEX_VOICE_TTS_VOICE` default marin, MP3, same monthly TTS budget) via `VoiceTts.kt`; phone TTS on error.

- Termux removed (owner 2026-12-07, battery drain on the A52s): FreeLLMAPI lane, Cloudflare tunnel and the phone bridge
  are off. `freellmapi` needs `FREELLMAPI_ENABLED=true`, phone orders/`/phone` answer 503 `phone_disabled` unless
  `PHONE_BRIDGE_ENABLED=true`. Storage was never on the phone (R2, capped 9 GB → $0).

- Own-voice dubbing (owner 2026-12-07/08, standing rule: "her videoda sadece ses değişecek"): `eleven_self.convert` separates the
  ORIGINAL video's music with Demucs htdemucs on the runner CPU (`isolate_vocals`, torch 2.5.1 CPU + demucs 4.0.1 in
  `dub-kaggle.yml`); only speech goes to ElevenLabs speech-to-speech; the music/ambience track (`no_vocals.wav`) stays at full
  volume under the owner's voice, the original speech is never heard. Turkish videos (language from ElevenLabs STT, else Whisper
  tiny `local_language`, else the runner dub's `dublaj.json`) keep their own words and timing; translated runner dubs speed lines
  up at most 1.2× (`SELF_MAX_SPEEDUP`). Queue (2026-12-10, owner: a queued job lost its phone video when Render restarted, and
  GitHub's concurrency group cancelled older pending jobs): no `concurrency` any more; job `kaynak` copies a `/dub/source/` upload
  to artifact `kaynak-<id>` at once, job `sira` waits (FIFO, `actions: read`) while an older dub run is unfinished, job `dub`
  uses the artifact (`kaggle_job.py stage --staged`). App "İşlerim": while a job runs its button is "İptal" (`POST /dub/:id/cancel`
  cancels the GitHub run too), when it ended it is "Sil".
  Only speech changes (owner 2026-12-08: "gereksiz sesi benim sesimle yapmaya uğraşmış, müzik de bozulmuş"): for Turkish
  videos `speech_segments` (faster-whisper base, VAD, no_speech < 0.6) finds the spoken parts of the Demucs vocals and
  `gated_mix` keeps the ORIGINAL audio untouched outside them (no Demucs artifacts, shouts/songs/effects stay), inside them
  music stem + owner's voice, 0.2 s pad, 60 ms ramps, peak-limited. No segments found → whole track as before.
  Voice tone (owner 2026-12-08: "sesim gür ve net, dublajdaki ton benzemiyor"): STS sends `voice_settings` (`STS_SETTINGS`:
  similarity 1.0, stability 0.45, speaker boost), no second noise removal on Demucs vocals, 192k input, and the voice track gets
  `VOICE_FILTER` (high-pass 70 Hz, 3:1 compressor, loudnorm -14 LUFS). Clone quality itself depends on the ElevenLabs sample.
  Owner 2026-12-10 ("sesim biraz kısık, zor duyuluyor"): `gated_mix` raises the owner's voice to the original speech level in
  the main speaker's turns × `SELF_VOICE_BOOST` (1.6 ≈ +4 dB, gain 1–8, `voice_gain`), music under it × `SELF_MUSIC_UNDER_VOICE`
  (0.7), and `soft_limit` (tanh knee) replaces the whole-mix peak scaling that turned the voice down with every loud effect.
  Same day ("sesime yeterince benzemiyor"; his clone "Fatih – Turkish Natural" is an instant clone, 8 samples): STS kept the
  source actor's pitch, so the main speaker's speech is first shifted to the median F0 of his own ElevenLabs sample
  (`median_f0`, `match_pitch`: ffmpeg rubberband, formants preserved, ≤ `SELF_PITCH_MAX_ST` 6 semitones, `SELF_PITCH_MATCH=false`
  turns it off); STS stability 0.45 → 0.6. A Professional Voice Clone (Creator plan) would be the next real step.
  Owner 2026-12-17 ("Türkçe'ye Türkçe dublaj, ses çok güzel ama bir yerlerde kısıyor"; both runs that day used the APEX Klon
  path): (1) `gate_audio` used pad 0.05 s while `gated_mix` removed the original for ±0.2 s, so every turn's word heads/tails
  (ElevenLabs word times end early) reached neither the clone nor the mix → now both use `GATE_PAD`; (2) `voice_gain` could
  reach 2.5× on loud phone videos and `soft_limit` (tanh) crushed the peaks (≈ −29 dB distortion on loud, emotional lines) →
  gain capped by the voice's 99.9 % peak (`SELF_VOICE_PEAK_ROOM` 1.4) and `limit` (5 ms look-ahead gain limiter, 0.15 s release,
  ceil 0.97) replaces `soft_limit` in `gated_mix`; (3) quiet syllables made RVC/RMVPE lose the pitch (whispery, hoarse output) →
  speech sent to the clone is levelled first (`CLONE_INPUT_FILTER`, highpass 60 + loudnorm −18 LUFS LRA 7; env
  `SELF_CLONE_INPUT_FILTER=""` off). Unit tests + synthetic checks only; not yet heard on a real dub.
  Standard output 720p (owner 2026-12-08: a 4-min phone video gave a 413 MB dub because the video stream was copied): every
  final encode (`eleven_self.mix_cmd`, `dub_clone` face-only, `dub_pipeline` mux) scales the short side to ≤ 720
  (`SCALE_720`) with H.264 CRF 23 veryfast (`VIDEO_720`), AAC 160k. `GET /dub/:id/video` and `/video/:id/file` stream the
  artifact through the temp disk (`streamArtifactFile`, ≤ 2 GB) instead of buffering; the app saves every finished dub to
  Movies/APEX by itself: one WorkManager `DubSaveWorker` per job (enqueued at start and for unsaved jobs of the last
  7 days when the app opens; polls every 30 s, works with the app closed, notification "Dublaj galeriye kaydedildi",
  pref `dub_saved`). The first in-app loop downloaded jobs one by one, so the old 413 MB job held up the new one.

- Lanes + APK delivery (owner 2026-12-12, screenshot: "Görevi Kimi yönetsin. Ergoya yazdırsın kodu" went to chat and the model said
  it did not know Kimi/Ergo; "Bedava yapamıyorsak ya da ben böyle yapın dediysem … kodu yazıp GitHub'da uygulamayı güncelleyecek, bana
  güncel APK'yı verecek"): `parseLaneOrder` (hierarchy.ts) reads who leads / who writes ("Kimi yönetsin" → CEO `kimi`, "Ergoya yazdırsın"
  → executor `amazon_ergo`; also Claude/Gemini/Groq/GPT/DeepSeek/OpenRouter; "kimi zaman" ignored); such an order is a task
  (`isTaskOrder`) and a lanes-only follow-up carries the previous user message as the order. Named lanes go first (`prefer` in
  `candidatesFor`/`executorCandidates`/`runAgent`); otherwise free lanes first and Kimi/Ergo only after them (CEO = anthropic, then free,
  then approved paid; `TOOL_PROVIDERS` groq, openai, openrouter, gemini, amazon_ergo, kimi, deepseek). After COMPLETE + auto-merge,
  `deliverTaskApks` (worker.ts) → `server/src/apkbuild.ts` waits (≤ `APEX_APK_WAIT_MIN` 40) for the build of every repo the task created or
  changed (merged PR → default branch; unmerged PR → its task branch; no run after 90 s → dispatches the repo's workflow_dispatch APK
  workflow), returns the newest release `.apk` (GitHub link) or the run artifact's APK via `GET /apk/<32 hex>.apk` (no auth, random key,
  3 days, in memory); `apks` in `GET /tasks/:id`; the app shows "📦 Güncel APK hazır" and the ARENA-style update card per APK.
  `APEX_TASK_APK=false` turns it off. Tests written but not run here (npm registry blocked in this session); CI runs them.
  Same night (owner: "Baş yönetici Claude yapmıştık. Sen çok kredi harcıyorsun. Gerek yok. Kimi olsun bundan sonra."): CEO = `kimi`
  (`CEO.providers`), no lane uses `anthropic` unless the order names Claude (`prefer` skips the paid check: naming it is approval);
  the auto-merge review is Kimi too (`APEX_REVIEW_PROVIDER`, default kimi; "Kimi onaylamadı"); `candidatesFor` always puts free lanes
  before approved paid ones (the rotation used to put Kimi before Groq for some specialists).
- Drawer (owner 2026-12-06): "Dublaj" and "Sohbeti paylaş" rows removed (dubbing stays on the header D).

- 2026-12-09 (owner: three X screenshots, "Bunları da ekleyelim Apexe"): (1) EVREN is credit-based and free (64 H200 GPU pool,
  credits by tasks, e-Devlet) → `evrenAllowed` has no end date unless `EVREN_FREE_UNTIL` is set; the drawer row "EVREN GPU (ücretsiz H200)"
  was removed again (owner 2026-12-10: "sistemimize dahil olsun ama burada yazmasın"); EVREN stays a provider lane
  (GPU reservation/training is web only, no API). (2) HappyWan (Alibaba Wan 4, ≤45 s single shot with sound)
  via fal.ai queue: `server/src/happywan.ts` (`FAL_KEY`, `alibaba/happy-wan/text-to-video` or `image-to-video` with `start_image_url`,
  `HAPPYWAN_RESOLUTION` 720p), V panel Üslup tile "HappyWan" or "happywan" in the prompt; job id `hw-<fal request id>`, status/MP4
  from fal (paid per second). (3) Golaio (DeepSeek V4.1 Flash reseller from an X ad) was added and removed the same
  evening: unknown company, no public API docs; EVREN serves the same model free. Unit tests only; none called for real.

- NoMask (owner 2026-12-12): added as provider `nomask` + Özelleştir button, then removed the same morning at the owner's request
  (ScamAdviser trust score 0, flagged by DNSFilter, 3 Product Hunt followers, unknown company).

- GitHub'a Bağlan (owner request 2026-12-12): drawer row → `POST /auth/github/link` → GitHub OAuth (scope `repo workflow`) →
  `GET /auth/github/callback` seals the token (AES-GCM, key from the device-token secret) and redirects to `apex://github?t=…`;
  the app stores only the sealed blob (`GithubLink.kt`) and sends it as `x-apex-github` on API calls, so the link survives restarts.
  `githubToken()` (`githubAuth.ts`) = linked token, else Render `GITHUB_TOKEN`. Render needs `GITHUB_OAUTH_CLIENT_ID`/`_SECRET`;
  OAuth App callback `https://apex-oknl.onrender.com/auth/github/callback`.

- Default lanes (owner 2026-12-12, later): every task runs with Kimi as CEO and Amazon Ergo as the code executor even when the
  order names no lane (`APEX_DEFAULT_CEO` / `APEX_DEFAULT_EXECUTOR`, "none" = free-first); a lane named in the order wins; free
  lanes remain the fallback. `/chat`: "güzelleştir/iyileştir/tamamla" and "oyun" count as project orders; a short follow-up
  ("Emrimi yerine getir", "yap dedim") after a project message runs that earlier message as a task (`followUpOrder`).

- CEO chain (owner 2026-12-12, later): Kimi → OpenAI → Claude Code (`anthropic`), fixed order regardless of health, then free
  lanes. Task events show why a lane was skipped ("kimi: … → openai devraldı").

- Kimi timeout (owner 2026-12-12): K3.1 Pro thinks at max effort; lane calls give it `KIMI_TIMEOUT_MS` (default 300 s, was 90 s)
  and max_tokens ≥ 16384, so the CEO no longer falls to OpenAI on "Zaman aşımı".

- F-SPEED via ChatGPT (owner 2026-12-17: "ChatGPT F-SPEED'e kod yazsın; main'e doğrudan gönderme, yeni dal aç, iş bitince PR aç";
  OpenAI cost approved): `server/src/repolanes.ts`. An order naming F-SPEED is coded by `openai` (a lane named in the order wins;
  `APEX_REPO_EXECUTOR="F-SPEED=openai,..."`, "none" = off), writes to `feature/<konu>-<id6>` or `fix/<konu>-<id6>` (ToolContext
  `branch`), and at the end `finishRepoTask` opens the PR if the executor did not (`ensureTaskPullRequest`). Not auto-merged
  (`APEX_REPO_AUTO_MERGE=true` brings Ship + Kimi auto-merge back); the owner merges ("birleştir" in the app works). At most
  `APEX_REPO_TASK_MAX_TURNS` (8) turns; at the limit the task pauses and its PR is opened anyway. Unit tests only.

- F-SPEED jobs from GitHub issues (owner 2026-12-17, "Ayarla"): `server/src/issuejobs.ts` reads, every `APEX_ISSUE_POLL_MIN` (5)
  minutes, open issues in `APEX_ISSUE_REPOS` (default F-SPEED) with label `APEX_ISSUE_LABEL` (`apex`) opened by the repo owner
  (`APEX_ISSUE_AUTHORS`); per issue it removes the label, starts a task (order carries `APEX-ISSUE <repo>#N`, so the F-SPEED rule
  applies: ChatGPT, feature/fix branch, 8 turns) and comments; the PR gets "Closes #N" and its link is commented on the issue.
  Handled issues are recorded in the state store (`issues/handled.json`), because Render's `GITHUB_TOKEN` has no Issues permission (2026-12-17: label removal and comments answer "Resource not accessible"; add Issues: Read and write to the token for those). F-SPEED `apex-uyandir.yml` wakes the sleeping Render server when such an issue is opened or labelled; `/health` shows `issueJobs` (last pass, last error). At most `APEX_ISSUE_DAILY_MAX` (5) a day, counted from today's tasks (SQLite, resets on a Render restart). `APEX_ISSUE_JOBS=false` off.
- Ş / Şiirler (owner 2026-12-13: "en bilinen şiirlerin listesi, oku deyince benim sesimle kaydedip mp3 olarak telefona kaydetsin;
  sağ üstte V'nin yanına Ş"): third letter in `MediaPill` → `PoemSheet` (`PoemScreen.kt`, list in `Poems.kt`, only pre-1929 public-domain
  poems: İstiklal Marşı, Çanakkale Şehitlerine son bölüm, Yunus Emre ×2, Fuzuli, Nedim). "Oku" splits at stanzas (`poemChunks`, ≤ 900),
  `POST /voice/read {text}` reads each piece ONLY in the owner's clone (APEX Ses, `speakOwn`, `APEX_VOICE_READ_TIMEOUT_MS` 180 s, no
  OpenAI fallback; 503 `own_voice_off`, 504 `own_voice_timeout`), the app joins the MP3s and saves them to Music/APEX (Android 10+),
  then plays the file. Server unit test; APK by CI only, not yet run on the device.
  2026-12-13 owner video ("bozuk galiba"): the progress line sat under the full-height list (invisible, buttons just greyed) →
  list is weight(1f), pieces ≤ 450 chars, status says the first read can take 1-2 min; search box; "Kendi şiirini oku" (paste any
  text). Owner asked for 10,000 poems: only public-domain texts ship in the app, so any other poem goes through the paste box.
  Categories (chips with counts; built-in ones by poet). "＋ Şiir dosyası ekle" (owner: 10,000 poems, he provides the texts): the
  owner picks a poem book/list (.txt UTF-8/1254, .pdf, .docx ≤ 200 MB, `POEM_FILE_MAX_MB`, streamed from the phone; Render free 512 MB RAM may drop a huge PDF) → `POST /poems/parse` (`server/src/poemfile.ts`, raw body,
  `x-apex-name`) splits it without AI: "# Kategori"/"Kategori: X" headings, separators (***, ---), 2+ blank lines, ALL-CAPS titles
  after a blank line, "Şair: X"/"— X" poet lines, page numbers dropped; ≤ `POEM_FILE_MAX_POEMS` 20,000. The app keeps them in
  `filesDir/siirler.json` (`ImportedPoems`, "Temizle" removes them); the file name is the category when the file has none.
  Several files can be picked at once (`OpenMultipleDocuments`, read one after another, owner: "Tek seferde sadece bir").
  Owner 2026-12-13 14:41 ("dosya eklenmiyor", "oku diyorum hepsi soluk oluyor", "hangisini okuduğu belli değil", "kaydetme seçeneği
  çıkmadı"): a file picked while a poem was being read was silently dropped (one shared `busy`) → reading (`reading`/`readStep`) and
  importing (`importing`, result kept in `importNote`) are separate; only the poem being read shows a spinner + "2/5" on its button,
  the others stay blue (a tap says "Önce … bitsin"); the status line names the poem; after saving, a bar "✓ <title> · Kaydedildi:
  Müzik/APEX" with Oynat/Durdur and Paylaş; saved poems get "▶ Dinle" in the list (`SavedPoems`, prefs `apex_poems`).
  Design (owner 2026-12-13 16:26, his mock-up "Böyle yap"): dark navy + gold. Banner = the top of his own picture
  (`drawable-nodpi/siir_banner.jpg`, baked title) with real buttons drawn over its three icons (Favoriler, bildirim = last
  import/read note with red dot, ayarlar menu: eklenenleri temizle / kapat); search pill with voice search (RecognizerIntent tr-TR);
  icon chips (gold selected); two cards "Şiir Dosyası Ekle" (purple) / "Kendi Şiirini Oku" (blue); rows with picture (5 cut from his
  picture, `siir_*.jpg`; others a category-coloured tile), gold ▶ (plays the saved MP3), blue "Oku", bookmark (`PoemFavorites`);
  bottom tabs Ana Sayfa / Şairler (grouped, tap filters) / Kategoriler / Favoriler / İndirilenler (saved MP3s). EPUB import added
  (`epubText`: container.xml → OPF spine → XHTML to text).
  Second mock-up (owner 16:43 "Böyle olsun", "Aynısı olsun. Olmamış tam"): his phone's large font scale + system font made titles wrap
  letter by letter → the Ş screen pins fontScale 1 (`LocalDensity`) and uses Source Sans 3 (OFL, `res/font/siir_sans_400/600/700`,
  static instances of the variable font). Banner, both cards and poem pictures are cut from the new mock-up (the banner's own icons
  get invisible buttons); no chips any more: under "Son Eklenen Şiirler" (5 rows; "Tümünü Gör" lists all) comes a "Kategoriler" grid of
  16 picture tiles (`siir_kat_*.jpg`, text removed with OpenCV inpaint; name + real count drawn) — Tüm Şiirler, Milli, Aşk, Tasavvuf,
  Doğa, Vatan, Şehir, Ayrılık, Hiciv, Çocuk, Dini, Serbest, Gazel, Rubai, Ağıt, Diğer (imported categories outside these count as Diğer).
  Owner 17:54 (video: the grid was below the fold): the home page fits one screen; 18:54 ("kategorileri bir tık alta al, alttaki boşluğu
  değerlendir, üste en az bir şiir daha"): `homeRows` (2–8) is measured from the real free height (BoxWithConstraints, rows 74 dp) so the
  grid ends at the bottom nav; "Tümünü Gör" still lists all.
  20:27 (video, "Sığdır": still ~20 dp of scrolling): the home page is a plain Column, not a LazyColumn — banner, search, cards,
  header and `homeRows` poems on top, `CategoryGrid(fill)` takes the rest (tile rows weighted), so it never scrolls.
  Reading quality (owner 18:57 "Çok kötü olmuş. Hızlı okuyor. Duygusuz."): Modal `/speak` used to join the poem into one line (all line
  breaks lost). Now `/voice/read` sends `style: "siir"` → `voice_app.poem_lines` keeps every line (0.8 s pause after a line, 1.6 s after a
  stanza), `chatterbox_worker` voices each line separately with `exaggeration 0.8, cfg_weight 0.3, temperature 0.75` (more emotion,
  slower pace) and the MP3 gets `atempo=0.92`; app pieces ≤ 320 chars, timeouts 240 s server / 300 s app. Not yet heard on the device.
  Audiobooks removed (owner 2026-12-15: "sesli kitabı kaldır, yerine şarkı koy, en çok dinlenen 1000 Türk şarkı"): no prose/book
  splitting in `/poems/parse`, no `style: "kitap"`. The gold pill beside "Kategoriler" is now "Şarkılar (1000)" → `SongList`
  (`Songs.kt`, `res/raw/sarkilar.tsv`: title, artist, Spotify track id): the 1000 Turkish songs with the most summed streams in
  Spotify Türkiye's daily Top 200, 2017–2021 (Kaggle `koraybayso/spotify-charts-but-only-turkish-songs`); search, green ▶ opens
  Spotify. No lyrics ship (copyrighted), songs are not read in the owner's voice. CI APK only.
  Owner same day ("2157 şarkının hepsini ekle. Ben görmek istemiyorum. Bir şarkıya bir defa dokunacağım … APEX benim sesimle şarkıyı
  okuyacak, müziği de alacak, telefona otomatik kaydedecek. Şiirler için de aynısını yap youtube için"): all 2157 songs of that dataset (Ezhel removed on owner request, 2116 left)
  (by summed streams). One tap → `CoverWorker` (WorkManager, runs with the app closed, one unique job per song/poem, tags
  `apex-cover:<key>`): yt-dlp on the phone searches YouTube (`PhoneDownload.searchYoutube`, `<artist> <title> official audio`) and
  downloads only the sound (`downloadAudio`, m4a ≤ 60 MB) → `POST /voice/cover` (raw ≤ 60 MB) → Modal `apex-klon` `/cover/start`
  spawns `cover_job`: `Ayirici.split` (Demucs htdemucs two-stems, own image torch 2.5.1 + demucs 4.0.1, L4) then `Klon.cover` (vocals
  through the trained RVC clone, −12 st when the singer's median F0 > 255 Hz, level matched to the original vocal, mixed over the
  music, MP3 192k) → app polls `GET /voice/cover/:id` (202 running / MP3; stateless, Modal call id `fc-…`) → Music/APEX/Şarkılar,
  notification, row turns gold with ▶. Poems: "Oku" is the same job with `<title> <poet> şiir`; the YouTube video title must carry ≥ 60 %
  of the poem's title words (`titleMatches`), otherwise or on any failure the poem is read from its text (`/voice/read`, pieces kept on
  disk so a stopped worker resumes); own pasted text always from the text. No video is shown. Needs the APEX Klon model trained
  (409 `clone_not_trained` otherwise). Lyrics are never stored or shown. Server unit test; Modal deploy by `clone-modal.yml`; not yet
  run on the device.

- 50 MB attachments (owner 2026-12-15, "Şu limiti 50 MB yap" after "1000308809.mp4 5 MB sınırını aşıyor"): a message may carry up to
  50 MB of files in total (app `encodeOne`/`encodeAttachment`; server `attachmentSchema` 70M base64 chars, ≤ 12 attachments, JSON body
  75 MB, ZIPs read up to 50 MB). A video attached in chat is sent as 24 evenly spaced JPEG frames (`videoFrames`, ≤ 1024 px, time in the
  name; owner "8 az"; ≤ 40 attachments), because no provider lane reads video files. Unit tests + CI APK only.

- Owner 2026-12-15 ("Hani şarkılar? Kitapları kaldır demiştim"): `ImportedPoems` drops (and never saves) imported entries whose
  title/poet/category says kitap/özet/roman or whose lines average > 110 chars; Ş bottom tab "Kategoriler" is now "Şarkılar".

- Cover quality (owner 2026-12-15 after two songs: "Müzik güzel. Ama ses kısık ve çok kötü. Benle alakası yok"): `Klon.cover` measures
  vocal level only where singing happens (`active_rms`) and puts the clone ~3 dB above the original vocal (gain ≤ 10), light compressor +
  short echo to blend, music × 0.85, whole mix `loudnorm` −12 LUFS, MP3 256k; pitch moves only by octaves toward the owner's own median
  F0 (`_owner_f0` from his recordings, cached per model version in the Dict; −24/−12/+12); RVC index 0.9, protect 0.4; Demucs
  `htdemucs_ft --shifts 2` (cleaner vocals). ffmpeg chain checked locally; Modal run not verified here.
  Second report the same day ("Sesim hala kısık", cover ran on the new code at 14:06): levels are now set by measured loudness
  (`_lufs`, ffmpeg ebur128): processed vocal (compressor 4:1) → −14 LUFS, music `VOCAL_OVER_MUSIC` (6) dB below and ducked by the vocal
  (`sidechaincompress`), final −11 LUFS + limiter. Checked locally with a 24 dB too-quiet test vocal (→ +33.6 dB, final −11.0 LUFS).
  Third round ("Daha iyi. Ama daha iyi olsun. Müziği fazla kısmışsın"): music 3 dB under the vocal (was 6), lighter ducking (ratio 2,
  threshold 0.06); RVC follows the singer's dynamics (`volume_envelope` 0.3) with light autotune (0.35); vocal EQ −2 dB @250 Hz,
  +3 dB @3.2 kHz, de-esser, compressor 3:1.

- Song records (owner 2026-12-15: "Telefondan sildim. Aynı şarkıya yeniden kayıt yapmak istiyorum. İzin vermiyor. Sil olsun"): the
  song list drops saved marks whose MP3 is gone (`SavedSongs.loadExisting`), and every saved song has a red "Sil" (confirm dialog →
  `SavedSongs.delete`: MediaStore delete when still owned + mark removed), after which a tap makes it again. CI APK only.

- Ş home mixed (owner 2026-12-15: "Şiir şair ara yerinde şarkı ve şarkıcı da olsun", "son eklenen bölümünü kaldır, orası ve daha aşağısı
  şarkı şiir karışık olsun"): search pill "Şiir, şarkı, şair, sanatçı ara..." finds poems and songs (interleaved, `mixPoemsSongs`); the
  home page under the two cards is one scrolling list of poems and songs alternating (no "Son Eklenen", no category grid there). Song
  tap/save/delete logic shared via `SongUi`/`rememberSongUi`/`SongRow`. CI APK only.
  Same evening ("Böyle değil. Önceki gibi. Kategoriler olsun. Şiir için de, şarkı için de."): one-screen home again — a few mixed
  rows (`homeRows`), then "Kategoriler" with a Şiir/Şarkı toggle: poem picture grid, or `SongCategoryGrid` (`SONG_GENRES`: Tüm Şarkılar,
  Pop, Rap, Rock & Alternatif, Arabesk & Fantezi, Elektronik, Kaydettiklerim, Diğer; genre from the first artist via a hand-made list
  in `Songs.kt`) → `SongList(genre)`.

## Veri tasarrufu (sahip 2026-12-18)
- Render ayda ~5 GB çıkış harcıyordu (dublaj videosu indirme + sık durum sorma). Uygulama dublaj, video ve şarkı/şiir/ses işlerini
  dakikada bir sorar (DUB_POLL_MS, VIDEO_POLL_MS, CoverWorker, DubSaveWorker 60 s). Telefonda olan dublaj (`localDubUri`) bir daha
  indirilmez ve sorulmaz; kaydedilince `POST /dub/:id/saved` GitHub artifact'ını siler (başarısızsa `dub_drop_pending`, worker tekrar dener).
- "S" (üst çubukta Ş'nin yanında, `SesScreen.kt`): telefondaki ses dosyası (M4A vb.) `CoverWorker` kind "file" ile sahibin klon
  sesine çevrilir, Music/APEX/Sesim'e MP3 kaydedilir. Ş ekranında Kategoriler Şarkı seçili açılır; site adı taşıyan başlıklar
  (antoloji.com vb.) üstteki listede gösterilmez (`looksLikeSite`).
- "Sesim" (sahip 2026-12-20): S sayfası D paneliyle aynı yükseklikte açılır; içinde Otomatik / Doğal / Fikret / Kiper. Hepsi sahibin
  eğitilmiş APEX Klon'u (RVC), tarz yalnız çeviri ayarı + vokal işlemesi (`modal/clone_app.py` `STYLES`). Otomatik: Modal vokalin
  tonlama/dinamik/yoğunluğunu ölçüp seçer (`_pick_style`). Elle seçim yalnız o dosya içindir, sonra yine otomatik. `?style=` →
  `/voice/cover` → Modal; sonuç başlığı `x-apex-style`. Cloudflare yedek Worker da `/voice/cover`'ı Modal'a aktarır
  (`KLON_YEDEK_KEY`, MODAL_TOKEN_SECRET'tan türetilir; clone-modal.yml Modal secret `apex-klon-yedek`, cloudflare-yedek.yml şifreler).
- F-SPEED issue işleri Render'da `APEX_ISSUE_JOBS=false` ile kapalı (GITHUB_TOKEN "Bad credentials" veriyordu, 5 dk'da bir).

## Open tasks
0. **Security:** `apex/free-multi-provider` (deployed) exposed an unauthenticated `POST /auth/claim`.
   Removed on 2026-11-23 (commit 7eb47f2, verified 404 in production) and replaced with
   invite-gated `/auth/enroll`. Still to do: revoke unknown devices via `/admin/devices`
   (at least one "APEX kişisel telefon" row was created by the verification request). The APK
   built from that branch has no invite-code screen, so after a Render disk reset it cannot get
   a new token; install the APK from `main` (invite-code screen) once this work is merged.
1. Render service `APEX` (srv-dbscfm8n74is739fqv70) auto-deploys `main` (verified 2026-11-23:
   merge b8b9652 went live). `apex/free-multi-provider` still holds Android composer/attachment
   work that `main` lacks; port it if still wanted.
2. In Render set `APEX_ENROLLMENT_CODE`, `APEX_TOKEN_SECRET`, `APEX_ADMIN_TOKEN` and the provider
   keys (live on 2026-11-23: openai, anthropic, gemini, openrouter, groq, deepseek, freellmapi;
   DeepSeek stays unused until approved); then `POST /admin/providers/test` to verify each provider with a real reply.
3. `apexai.com.tr` returned 502 from this environment; point DNS / Cloudflare at the Render
   service (custom domain in Render, CNAME in Cloudflare) and verify `/health`.
4. Verify the APK on a real device (enroll, chat, fallback, retry, history after restart).
5. Web search toggle is disabled in the app until a server-side search provider exists.
6. Done 2026-11-24: `server/src/files.ts` (`expandAttachments`) reads ZIP (fflate; skips `.env`, keys,
   binaries, entries > 2 MB, max 1000 entries / 5 MB per ZIP / 40 MB inflated), PDF
   (unpdf) and text/code files into the last user
   message (120k chars total) for `/chat` and `/tasks`; images stay image attachments.
   The app used to send non-image files with empty `data` (the real cause of "ZIP açılamıyor"); it now
   sends the bytes, the real display name, and uses a 10-minute call timeout for big uploads. Owner
   decision (2026-11-24, after the 512 MB free-plan memory warning): 5 MB per file (images 8 MB); a bigger
   project is sent as up to 4 ZIP parts in one message (multi-select), all read and all unpacked by
   `upload_files`. Body limit 36 MB.
6b. Done 2026-11-24 (owner request): APEX hands out files. `FILE_PROMPT` tells the model to write
   ```dosya:<name> blocks; `server/src/outputs.ts` (`extractFiles`) cuts them out, packs
   `x.zip/<path>` entries into one ZIP (fflate) and returns `files` from `/chat` (PDFs as text). The app
   (`OutputFiles.kt`) renders PDFs with `PdfDocument`, shows file cards with "İndir" (MediaStore →
   Downloads/APEX, then opens the file) and code blocks with a "Kopyala" button (`splitSegments`).
7. Show the `/agents` org chart and per-tier task events in the Android app.
8. Verified 2026-11-24 after PR #22 (`/admin/providers/test`): openai, anthropic, groq
   (`openai/gpt-oss-120b`, auto-picked), openrouter OK. Gemini (`gemini-flash-latest`, auto-picked)
   returned HTTP 503 twice; recheck, pin `GEMINI_MODEL` if it persists. DeepSeek has no balance
   (unused by design); FreeLLMAPI returns HTTP 530 (its origin is down).
9. Done 2026-12-07 (owner: "ikisini de bağla, onaylıyorum"): provider `kimi` (Kimi K3.1 Pro, `KIMI_API_KEY`/`MOONSHOT_API_KEY`,
   `https://api.moonshot.ai/v1` (`KIMI_BASE_URL`; a China-platform key needs `https://api.moonshot.cn/v1`), model `kimi-k3.1-pro`,
   `/models` discovery) and `amazon_ergo` (Bedrock when `AWS_BEARER_TOKEN_BEDROCK`, else OpenRouter `amazon/ergo-1.0` with
   `OPENROUTER_API_KEY`). Both paid and approved in code (`OWNER_APPROVED_PAID`; `APEX_REVOKED_PAID_PROVIDERS=kimi,...` takes it
   back): in auto chat fallback after the free lanes; Ergo is the first executor (Yazılım), Kimi the CEO's fallback and first
   lane of Kalite/Güvenlik and a late executor. Unit tests only; not yet called for real (Moonshot balance / OpenRouter credit
   needed; the Render key's platform was not checked).
10. EVREN (SSB) wired 2026-11-24 as provider `evren`: key `FK_EVREN_API_KEY`/`EVREN_API_KEY`
   (`evren_llm_…`), base URL `https://evren-llmapi.ssyz.org.tr/v1` (from the site's CSP and docs;
   override `EVREN_BASE_URL`), default model `deepseek-v4.1-flash`, `/models` discovery. Free quota
   (15M tokens/day) until 2026-12-01 00:00 TRT; after that it switches itself off unless
   `APEX_APPROVED_PAID_PROVIDERS` contains `evren` (`EVREN_FREE_UNTIL` overrides the date).
   First lane of Kalite and Güvenlik. Verified 2026-11-24 (`deepseek-v4.1-flash`, ~7 s) after the
   owner accepted EVREN's terms v1 (`POST /v1/terms/accept`; a new material version blocks the key
   until accepted again). Gemini (new key 2026-11-24, `/models` works): PRs #25/#26 swap up to three
   models per attempt and send `reasoning_effort: low` to Gemini 3; Google still answers 503 "This model
   is currently experiencing high demand" (gemini-3.8-flash, 3.7-flash) — upstream capacity, not the key.
   FreeLLMAPI runs on the owner's phone (Galaxy A52s, Termux): `tashfeenahmed/freellmapi` in
   `~/freellmapi/server` on port 3001 (`~/.termux/boot/start-freellmapi.sh`), exposed through Cloudflare
   Tunnel `APEX-A52S` → `ai.apexai.com.tr`. The tunnel was down (HTTP 530); restarted 2026-11-24 and
   added to Termux:Boot (`~/.termux/boot/20-apex-tunnel.sh`, token in `~/.cf-tunnel-token`, mode 600,
   passed as `TUNNEL_TOKEN` env so it never shows in `ps`/`pgrep`; token rotated 2026-11-24 after it
   appeared in a screenshot). FreeLLMAPI's own boot script waits 20 s before starting. Verified via
   `/admin/providers/test` after a phone reboot (1.6–3.2 s). Available only while the phone is on and online.
   Never ask the owner to run `pgrep -af`/`ps` output that could include secrets.

10e. NVIDIA NIM (owner request 2026-11-27): provider `nvidia`, `https://integrate.api.nvidia.com/v1`, key `NVIDIA_API_KEY`
   (`nvapi-…`, from build.nvidia.com → API key; owner adds it in Render), default `meta/llama-3.3-70b-instruct`, `/models`
   discovery prefers DeepSeek → Qwen3 instruct → Llama 3.3 70B → Nemotron Super. Free developer tier, in auto fallback.
   Production 2026-11-28: the default answered HTTP 410 (end of life 2026-08-26), so 410 now counts as a retired model
   (`MODEL_GONE_RE`) and the next one comes from `/models`.
   Then discovery picked bigcode/starcoder2-15b and fastino/gliner2-pii (422): NVIDIA now prefers gpt-oss-120b/DeepSeek/Kimi/
   Qwen3/Nemotron and only falls back to instruct/chat ids.
10f. Image follow-ups (2026-11-28): "Görsel istiyorum. Yazı değil." with no subject → `isVagueImageRequest` takes the
   subject from the last 3 user turns. The app renders light markdown in prose (`proseMarkdown`). `alternateRoles` merges
   same-role neighbours for every OpenAI-compatible call (strict chat templates refuse two user turns in a row).
10c. Image generation 2026-11-26 (owner: "araba bile çizemiyor"): `server/src/images.ts`. `/chat` (not voice, no
   attached image, not a task order) turns `isImageRequest` texts ("araba çiz", "görsel oluştur", "resmi yap") into a
   picture: a free text model writes an English prompt (`englishPrompt`), Pollinations (free, no account;
   `POLLINATIONS_BASE_URL`, `POLLINATIONS_MODEL` default flux, optional `POLLINATIONS_TOKEN`) draws 1024², returned as
   `files` (image/jpeg). Reply starts with `IMAGE_REPLY_MARK` "Görsel hazır"; the owner's follow-up "Open yapsın"
   (`imagePlan`, words open/openai/chatgpt/gpt/dall-e + yap/çiz/…) redraws the previous request with OpenAI
   (`OPENAI_IMAGE_MODEL` default gpt-image-1, `OPENAI_IMAGE_QUALITY` medium) — paid, only on that explicit word.
   Errors: 502 `image_failed`. App: `GeneratedImage` shows the picture above its file card.
   Production check 2026-11-26 (merge 93a3c65): "Basit bir araba görseli oluştur" → Pollinations answered in 9 s but
   with an off-prompt (no car), 768 px, watermarked picture (anonymous tier). So the free engine is now Cloudflare
   Workers AI `@cf/black-forest-labs/flux-1-schnell` (`CLOUDFLARE_IMAGE_MODEL`, 8 steps) on the owner's Cloudflare
   account: `CLOUDFLARE_ACCOUNT_ID` + `CLOUDFLARE_AI_TOKEN` (API token with Workers AI read/edit); Pollinations is the
   fallback when it is missing or fails. Free daily Workers AI allowance; no automatic paid usage.
   Verified in production 2026-11-26 (merge 5bf4837, token added by the owner): same order → Cloudflare Flux,
   1024² red car on-prompt, 9.6 s, 623 KB JPEG. Owner's phone sent "basit bir araba görseli olmuştur" (autocorrect)
   → no verb matched → ASCII art from FreeLLMAPI; `VERB` now also takes such slips (olmuştur, olustur, at, gönder…). "Open yapsın" (OpenAI) not yet run for real. App image preview
   not yet seen on a device.
10d. Owner feedback 2026-11-26 10:02 (screenshot + Render logs) → fixes: "Open yapsın" failed with "The model
   'gpt-image-1' does not exist" → `pickOpenAIImageModel` reads `/models` (newest gpt-image*, else dall-e-3 with
   `response_format: b64_json`) and remembers it; `wantsOpenAI` used the Turkish locale, so "OpenAI" became "openaı" and
   never matched. Flux refused "red limousine with a lion" as NSFW → Cloudflare SDXL Lightning
   (`CLOUDFLARE_IMAGE_FALLBACK_MODEL`) before Pollinations. Follow-ups after a picture ("aslan resmi olsun, teker
   sayısı fazla olsun") are edits: `imagePlan` returns the picture's whole request chain and `englishPrompt` (Groq first,
   `APEX_IMAGE_PROMPT_PROVIDER`) merges them. Stop: the composer shows ■ while a reply is pending and cancels the
   OkHttp call (`chatCall`), adding "Durduruldu." with retry. Dictation: the mic button records AAC 16 kHz mono
   (`MediaRecorder`, MIC source, max 5 min) and `POST /transcribe {audio, mimeType}` → Groq `whisper-large-v3-turbo`
   (`APEX_WHISPER_MODEL`, language tr, vocabulary prompt) → text into the composer (✓ sends it). Live voice mode
   uses Whisper too (owner: "Geçir Whisper'a onu da"): `startLive` records, a level-based VAD (0.4 s noise calibration,
   threshold max(600, 2.2×noise), turn ends after 1.1 s silence, max 30 s) → `/transcribe` → `sendChat`; no background
   barge-in any more (tap the orb to interrupt or to end a turn early); stop phrases still end voice mode.
   Production 2026-11-26 (merge 4269f6f): edit chain verified ("kırmızı limuzin, üstünde aslan" + "teker sayısı fazla
   olsun" → red multi-wheel limousine with a lion, Cloudflare Flux 3.8 s). `/transcribe` answered a plain 2 s tone with
   "Altyazı M.K." (Whisper hallucination) → `cleanTranscript` drops such lines. OpenAI image not run (paid).
   Unit tests only; APK built by CI, not yet on the device.
10b. Lost tasks (2026-11-25, Render logs): a task polled 200 until 23:55:58, then 404 — the PR #34 deploy went live
   and the new instance started with an empty SQLite file. Free-tier spin-down (15 min without inbound HTTP,
   e.g. app closed) kills tasks the same way. Mitigations: `keepalive.ts` pings `RENDER_EXTERNAL_URL/health`
   every 5 min while a task is queued/running; `GET /tasks/:id` 404 is `task_not_found`; the app restarts a
   lost order once from the beginning (`pollTask(…, instruction)`, attachments not resent). A deploy still kills
   a running task; real fix = persistent store (Render Postgres / external DB).
   Done 2026-12-12 (owner screenshot: "Sunucu yeniden başladığı için görev kaydı silindi" over and over): `server/src/taskstore.ts`
   copies every task to the blob store (R2; `stateStore()`, outside the FILMLIB byte cap): `tasks/<id>/input.json` once,
   `tasks/<id>/state.json` (row + last 300 events) on create/checkpoint and a 10 s sweep, `tasks/active.json` (unfinished ids).
   At start `restoreActiveTasks` reloads them before the worker starts (running → queued, resumes from the saved turn; the
   interrupted turn is redone); any `/tasks/:id…` request restores an unknown id first. `APEX_TASK_PERSIST=false` turns it off.
11. Dubbing/video go-live (after the media/ move): add `KAGGLE_USERNAME`/`KAGGLE_KEY`/`DUB_LLM_API_KEY`/`PIXABAY_API_KEY`
   to APEX's Actions secrets, give Render's `DUB_GITHUB_TOKEN` Actions read/write on APEX (or unset it so `GITHUB_TOKEN`
   is used), run one real dub and one video job, then archive VIDEO-OTOMASYON (after TikTok's app review: its
   Terms/Privacy URLs point at VIDEO-OTOMASYON's GitHub Pages).
12. Publishing go-live: add the TikTok (and optionally IG/YT) secrets to APEX, give `DUB_GITHUB_TOKEN` Variables
   read/write, try one video with "Yayınla"; then Başla in the app starts the autopilot (every 4 hours; Durdur stops it).
   Metricool (owner's brand guncelbilgiler_: TikTok + YouTube connected there, no Instagram) is an alternative
   publisher only with its paid API plan; not built.

## Next goals
- Streaming replies (SSE) for faster perceived response.
- Server-side conversation storage on a persistent database (Render Postgres) for multi-device sync.
- Release signing key in GitHub Secrets; Play Store-ready build.
- Cost/latency dashboard from the structured logs.

## CLAUDE – KOTA KORUMA VE VERİMLİ ÇALIŞMA PROTOKOLÜ (sahip kararı 2026-11-27)

Bundan sonra aşağıdaki kurallara kesinlikle uy:

1. Gereksiz açıklama yapma.
2. Ne yaptığını uzun uzun anlatma.
3. İşlem öncesinde uzun planlar yazma.
4. Her küçük işlem için kullanıcıdan onay isteme.
5. Uygun olduğunda birden fazla işi tek işlemde tamamla.
6. Dosyaları gereksiz yere tekrar tekrar okuma.
7. Daha önce analiz edilmiş kodları yeniden analiz etme.
8. Mevcut çalışan kodu sebepsiz yere değiştirme.
9. Sadece gerekli dosyalarda değişiklik yap.
10. Gereksiz araştırma, alternatif üretme ve tekrarlı kontrol yapma.
11. Kullanıcı istemedikçe uzun rapor hazırlama.
12. Hataları doğrudan düzelt ve devam et.
13. Görev tamamlanmadan konuşmayı bitirme.
14. İşlem sırasında açıklama yerine uygulamaya öncelik ver.
15. Token ve kullanım kotasını korumak için mümkün olan en az çıktı ve en az gereksiz işlemle çalış.

RAPOR FORMATI:

- Yapılan işlem: Tek cümle.
- Değiştirilen dosyalar: Kısa liste.
- Hata: Varsa belirt.
- Sonuç: Tamamlandı veya devam ediyor.

Kullanıcı özellikle istemediği sürece başka açıklama yapma.

ÖNCELİK: Gereksiz konuşma değil, çalışan ve tamamlanmış ürün teslim etmek.

## DOĞRUDAN UYGULAMA (sahip kararı 2026-12-02, tüm depolar için kalıcı)

- Testlerden geçen her değişiklik doğrudan varsayılan dala (`main`) birleştirilir ve gönderilir.
- "Birleştireyim mi?", "main'e alayım mı?" gibi onay soruları sorulmaz; PR açılmaz (sahip ayrıca isterse açılır).
- Testler/derleme geçmezse birleştirilmez; hata düzeltilir, tekrar test edilir.

- 2026-12-20 (owner, TikTok screenshot comparing DeepSeek V4.1 / Fable 5.2 / Muse Ember 1.1: "Fable hariç diğer ikisini ekle Apexe"):
  two pick-only rows in the model list (`pickOnly`: never in auto fallback or agent lanes), each with `routes`
  (same model, several ways in; `ProviderConfig.alternates`, tried in order on any non-timeout error; no /models swap).
  `deepseek_v41` "DeepSeek V4.1": EVREN `deepseek-v4.1-flash` (free) → OpenRouter `deepseek/deepseek-v4.1-flash` → DeepSeek
  `deepseek-flash` (newest Flash = V4.1); the last two bill per token and join only with `APEX_APPROVED_PAID_PROVIDERS=deepseek_v41`.
  `muse_ember` "Muse Ember 1.1" (Meta, 1M context, text only): OpenRouter `meta/muse-ember-1.1:free` with `OPENROUTER_API_KEY`;
  paid `meta/muse-ember-1.1` (~$0.07/$0.35 per 1M) only with `APEX_APPROVED_PAID_PROVIDERS=muse_ember`. Overrides
  `DEEPSEEK_V41_MODEL`, `MUSE_EMBER_MODEL`. App picker: after Kimi, Ergo, Claude, OpenAI. Unit tests only; not called for real.
- 2026-12-20 (owner, later: "Muse, deepseek, kimi, Openai ve Amazon Ergo hariç tüm modelleri sil. Görevleri Kimi alsın diğerlerini
  yönetsin. Patron kimi olsun."): `OWNER_ACTIVE_MODELS` (llm.ts) = kimi, openai, amazon_ergo, deepseek_v41, muse_ember; every other
  provider reads as not configured ("kaldırıldı …"), so it leaves the app's model list, auto fallback and all agent lanes. Code and
  keys stay (Groq's key still serves Whisper speech-to-text); `APEX_ACTIVE_MODELS=id,…` (or `all`, used by `npm test`) overrides.
  `deepseek_v41`/`muse_ember` are no longer pick-only: auto order openai → deepseek_v41 → muse_ember → kimi → amazon_ergo.
  Hierarchy: CEO Kimi (backup OpenAI only; Claude out), managers GPT=openai, "Muse Yöneticisi" (id gemini)=muse_ember,
  Yazılım=amazon_ergo, Sistem=deepseek_v41, Kalite=deepseek_v41/muse_ember, Güvenlik=openai/deepseek_v41; executor order
  amazon_ergo → openai → deepseek_v41 → kimi; "deepseek"/"muse" in an order name those lanes. Voice/live-dub default order
  openai → deepseek_v41 → muse_ember; screen vision openai → kimi. App picker: Kimi, Ergo, OpenAI, DeepSeek V4.1, Muse Ember 1.1.
- 2026-12-20 (owner: "Tıpkı sana eklediğimiz gibi eklentiler ekleyebilelim. İlk başta da github. Bağlı değilse. Sende ne varsa aynısı
  onda da olsun. Senin yaptığın her şeyi bi emrimle yapabilsin."): `server/src/connectors.ts` registry ("Eklentiler"):
  `GET /connectors`, `POST /connectors/:id/connect` (→ sign-in URL), `POST /connectors/:id/disconnect`. GitHub is the first real
  one (wraps the existing OAuth link; states connected / not_connected / unavailable when the OAuth app env is missing; a
  Render GITHUB_TOKEN counts as connected and cannot be unlinked from the app). Gmail, Google Takvim, Google Drive, Web araması,
  Slack are listed as "Yakında" only. `connectorsPrompt()` goes into the CEO plan and the executor prompt: connected extensions
  and their tools, which are not connected (ask the owner to connect via Eklentiler, BLOCKED), which do not exist yet.
  App: drawer row "Eklentiler • GitHub bağlı/bağlı değil" (replaces "GitHub'a Bağlan") opens `Extensions.kt` (list from the
  server, Bağlan / Bağlantıyı kes). `/providers` no longer lists removed models. Unit tests only.
- 2026-12-20 23:05 (owner screenshot: model picker still listed OpenAI, Gemini, Groq, OpenRouter; "Model seçici çalışmıyor. Belli
  belirsiz yuvarlatılmış köşeli dikdörtgen olsun model butonları."): cause = Render `apex-api` answers 503 `x-render-routing:
  suspend-by-user` ("suspended by its owner", checked via yedek-kontrol.yml), so the app was on the Cloudflare yedek Worker whose
  list was hard-coded. Fix: yedek-2 `PROVIDERS` = the same five (openai, deepseek_v41 via EVREN_API_KEY, muse_ember free via
  OpenRouter, kimi via KIMI_API_KEY, amazon_ergo via OpenRouter); seal.sh/cloudflare-yedek.yml also seal KIMI_API_KEY and
  EVREN_API_KEY (GitHub secrets, if present). The Worker code must still be uploaded to Cloudflare (no Cloudflare access from
  the sessions without the owner's token). App: picker shows only those five ids whatever the server sends, asks the server
  again on every open, rows are subtly rounded rectangles (8 dp, faint border). Render must be resumed by the owner for tasks,
  Eklentiler, dubbing etc.
- 2026-12-20 23:45 (owner: "Web araması butonu Eklentiler ve Skiller olarak yan yana iki buton olsun." / "emir verdiğim zaman görüntü de oluşacak … Sisteme bağla."): "+" sheet: the disabled Web araması row became two tiles,
  Eklentiler (Extensions.kt) and Skiller (`Skills.kt`). `server/src/skills.ts`: GET /skills (no model instructions in the list);
  an order starting "/<id>" uses the skill: task skills (yeni-uygulama, apk, hata, gelistir, incele) run as tasks and their rules
  go into the CEO plan and the executor prompt; chat skills (gorsel, belge, ozetle) shape a normal answer. "/gorsel <tarif>"
  always draws (free engine Cloudflare Flux → Pollinations; "Open yapsın" → OpenAI, paid).
- 2026-12-21 (owner: "Bunlar niye bekliyor. Onları da aç." + "Sağ üstteki 4 butonu birleştir. Tek buton olsun."): Gmail, Google
  Takvim, Google Drive, Slack (`oauthLinks.ts`: Google OAuth with offline refresh, Slack user token; sealed blobs in the app's
  `x-apex-links` header, `Links.kt`, deep link `apex://link?c=&t=`, callbacks `/auth/google/callback`, `/auth/slack/callback`) and
  Web araması (Tavily, `TAVILY_API_KEY`, 1000 free searches/month). `connectorTools.ts`: read tools + gmail_draft +
  drive_create_doc run at once; gmail_send, calendar_create, slack_post only create pending actions (`/actions`, confirm/cancel)
  shown in the app as "Onayını bekliyor" cards (`PendingActions.kt`). Chat uses the tools when something is connected and the
  message is about mail/calendar/Drive/Slack/web (`wantsConnectors`, skill `/ara`); task executors get the same tools.
  Owner setup steps: docs/EKLENTILER.md. Header: D/V/Ş/S merged into one grid button with a menu (`MediaMenuButton`).
- 2026-12-21 (owner: "Deepseek Low, Muse Max modda çalışacak. Sabit."): `FIXED_EFFORT` (llm.ts) deepseek_v41 low,
  muse_ember max; OpenAI form `reasoning_effort` (EVREN, DeepSeek + `thinking: enabled`), OpenRouter `reasoning: {effort}`; max gets ≥32768
  max_tokens. A route that answers 400 about reasoning/effort/thinking is retried without it and marked (`effortStatus`,
  `/providers` effort/effortApplied; picker shows "• Low"/"• Max"). Muse :free on OpenRouter listed no endpoints on
  2026-12-21 (paid one does; needs APEX_APPROVED_PAID_PROVIDERS=muse_ember). A picked model
  that fails gets a note at the top of the reply (`fallbackNote`): which model failed, why, who answered.
- 2026-12-21 (owner: "Sansürsüz modeli ve lebrel ile ilgili ne varsa hepsini her yerden sil."): every uncensored model and
  path removed. Providers `lebrel` and `heretic` gone from llm.ts (and the app's picker); `modal/heretic_app.py`,
  `modal/pick_model.py`, `modal/image_app.py` (unfiltered SDXL) and their workflows deleted; images.ts lost the Modal SDXL,
  AI Horde (nsfw) path and the uncensored prompt writer: a filter refusal is now final (`image_blocked`), never sent to an
  unfiltered engine. `HERETIC_API_KEY` stays only as the shared Modal auth key of APEX Ses / APEX Klon (voice_app.py,
  clone_app.py, ownvoice.ts, proclone.ts); its name is historical. Owner deletes on Render: `LEBREL_API_KEY`
  (+ `LEBREL_BASE_URL`, `LEBREL_MODEL` if set), `HERETIC_BASE_URL`, `HERETIC_MODEL`, `HERETIC_TIMEOUT_MS`, `APEX_IMAGE_URL`,
  `HORDE_API_KEY`, `HORDE_MODELS`, `HORDE_SIZE`, `HORDE_BASE_URL` (whichever exist).
- 2026-12-24 (sahip: "Ayrıca bunu Apexe bağlayalım." — Google Antigravity mobil haberi): APEX Test'e Antigravity bağlantısı
  (`server/src/ownerTest/antigravity.mjs`, `OwnerAntigravityDialog.kt`, `docs/owner-antigravity.md`). Aynı gün
  `verify/owner-antigravity-connector` dalında başlanan taslağın üstüne yapıldı: 12.000 token/günde 2 iş/24 saatlik elle doğrulama yerine
  250.000 token/günde 10 iş ve ücretsizliği doğrulanmış mevcut anahtar; herkese açık depo, devam ettirme, ZIP indirme, telefondaki
  Antigravity'ye emir kopyalama. Sahte yanıtlı testler; canlı Google isteği ve gerçek telefon denenmedi.
- 2026-12-24 akşam (sahip: "Ee" + sohbet hata ekranları; "Veri kontrollerine FK'nın içindeki ayarlara koy. Gravity'yi veri kontrollerinin
  olduğu yere koy."): Otomatik sohbet susmuştu; neden güncelleme değil: Muse Ember OpenRouter ücretsiz listesinden çıkmış, `openrouter/free`
  yanıtı 20 saniyede bitirememiş (aynı hata eski sürümde 16:50'de de var). Artık Muse → ücretsiz Gemini (`gemini-3.8-flash`,
  `gemini-3.5-flash-lite`; yalnız ücretsizliği doğrulanmış Live anahtarı, ücret 0) → OpenRouter ücretsiz (35 sn). Elle seçilen model değişmez.
  "Hangi renk ortaya çıkar" gibi sorular artık görev sayılmaz. Antigravity: son iş en üstte, düz ve kısa metin, "Dosyayı indir" sonucun
  üstünde, sohbet ekranında durum satırı; sunucu günlüğüne yalnız durum/hata/token yazılır. Çekmecede Veri kontrolleri'nin yerinde
  Antigravity var; Veri kontrolleri FK → Ayarlar'da. Sahte yanıtlı testler; telefonda denenmedi.
- 2026-12-24 gece (sahip: "Ayrıca açılışta bekletmesin, her seferinde çıplak haliyle görmek istemiyorum Apexi" ve "Bu çirkin eski görüntüsünü her
  yerden sil, bi daha asla görünmesin."): APEX Test 630. Kayıtlı oturum varsa uygulama telefondaki son sohbetle hemen açılır, sunucu arkada
  sorulur ve oturum arkada yenilenir; yalnız kesin ret (401/403) ya da süre bitimi giriş sayfasını gösterir. "Oturum doğrulanıyor" kapısı ve boş
  çekmeceli giriş ekranı yok, tek düğmeli giriş sayfası var. Sohbetler ve model listesi telefonda Keystore ile şifreli kalır
  (`OwnerWorkspaceStore.kt`, en çok 40 sohbet, yedeklenmez; çıkışta silinir). Geri tuşu önce menüyü kapatır; döndürme ekranı sıfırlamaz.
  Eski ana ekran (`ApexHome`) ve yalnız ondan açılan dublaj/video/şiir/ses/beceri ekranları `android-owner`'dan silindi (hiçbiri Test'te
  açılamıyordu; kişisel APK `android/` içinde duruyor). Tek tema `ApexTheme.kt`; `ApexLookTest` eski metin, ikinci çekmece veya mor renk
  gelirse testi düşürür. Sahibin ekran görüntüsündeki mor menü APEX Test'ten değil, ayrı "APEX" (com.fatihkoc.apexassistant, Play adayı) uygulamasından.
  Aynı sürümde "Hey APEX" satırının düğmesi kalktı: satırın kendisi açıp kapatır, açıkken simgede yalnız ses çizgileri mavi olur (`HeyApex.kt`,
  gerçek servis durumundan). Kişisel oturumda ilk kez gerçekten çalışır: uyanınca soru ücretsiz yola gider, kayıtlı ses profili varsa yalnız
  sahibin sesi kabul edilir; uygulama öne gelince son seçim geri açılır. Antigravity (sahip: "kayan ekran değil de ekranın belli yerlerinde
  butonlar olsun"): kayan pencere yerine sohbetin üstünde tam ekran (`OwnerAntigravityScreen.kt`), altta sabit "Yeni emir" / "İşlerim" ve sabit
  düğmeler, iş başına tek durum (Çalışıyor, Bitti, Hata, Durduruldu), açılmamış sonuçta "Yeni", ayrı "Ayrıntı" sayfası, kendiliğinden yenileme.
  İzin zaten verilmişse biten iş bildirilir (`OwnerAgWatch.kt`). Bu ekran oturumu hiçbir hatada kapatmaz; geri hep bir adım geri gider.
  "Antigravity'yi kapatınca APEX kapanıyor": 629 öykünücüde on bir ayrı yolla kapatıldı, çökme yok; pencereyi kapatan geri hareketinin ardından
  gelen ikinci geri uygulamadan çıkarıyordu. Artık sohbette çıkış iki geri ister.
  25 Aralık 00:25 (sahip: "Gravity dosyayı indir seçeneği olmasın. Direkt indirsin download klasörüne. Sürekli böyle olsun."): biten işin dosyası
  bir kez, uygulama kapalıyken de, doğrudan Download klasörüne işin adıyla kaydedilir (`OwnerAgFiles.kt`); başka işin ya da eski dosya
  kaydedilmez. Durum tek söz: Çalışıyor, Bitti, Yarım kaldı, Olmadı, Durduruldu.
- 2026-12-25 01:28 (sahip: "Apex sunucuyu da güncelle."): APEX Test 631 ve canlı sunucu. DERBİ emri APEX'in iş başı 250.000 token sınırında 7 dakikada
  yarım kalmıştı. Artık tur başına 1.000.000 token; sınıra takılan iş aynı çalışma alanında en çok 3 tur kendiliğinden sürer, günlük 10'dan bir
  hak sayılır. Ekranda "Devam ediyor, 2. tur"; yine yarım kalırsa tek dokunuşla "Kaldığı yerden devam". Ajan sonuc.zip'i erken hazırlar, ilk cümlede
  Bitti/Yarım kaldı/Olmadı yazar. Sahte Google yanıtlarıyla denendi.
- 2026-12-25 gece (sahip: "Hey Apex dedim. Bir kere dinliyorum dedi. O kadar, başka cevap yok... ona çek dediğim zaman ekran görüntüsü alacak... ekranın
  neresinden ne yapıyorduk... yardımcı olacak bana sesli olarak."): APEX Test 632. Suskunluğun yeri: `WakeScreenGuide.listen` her ses tanıma hatasında
  boş dönüyor, konuşma sözsüz bitiyordu; ayrıca Türkçe paketi olmasa da önce telefonun cihaz içi tanıyıcısı seçiliyordu. Artık önce normal tanıyıcı, o
  çalışmazsa uygulamadaki Türkçe Vosk modeli dinler ve her sonuç sesle söylenir. Ses profili açıkken tek hecelik "çek" yalnız sabit komut sözlüğüyle kabul edilir.
  "Çek": `ScreenEyeService` (erişilebilirlik izni, yalnız ekran resmi; Play derlemesinde bildirilmez, `src/ownerScreen`) resmi alır, soru resimle
  `POST /owner-test/screen` ucuna gider (`screen-guide.mjs`, ücretsiz Gemini, günde 80, resim saklanmaz). Sunucu güncellenmeden bu uç yoktur; uygulama bunu söyler.
- 2026-12-26 akşam (sahip: "Mevcut Apex üzerine çalış. Geliştir daha da.", "Kimi diğer 3 modeli kullansın. Süper bi sistem kur.", "Kur sistemi. Çalışsın.
  Deneme yap. Ve botlar kur. Çalışma sistemini Apex in şema ile göster."): APEX Test 670, dal `claude/apex-son-hal` (Test 663 ve
  Worker GitHub kurtarma dalı e32f73f üstünden; 655-663 öbür çalışmanındır, dosya adlarındaki 655 bizim iç adımızdır).
  **Sohbetin suskunluğu:** 637'den beri uygulama ayrı Worker'a bağlıydı, orada hiç model yoktu (`provider_not_configured`). Artık anahtarsız iki ücretsiz
  model (`free-models.mjs`, Workers AI, günlük ücretsiz payın altında durur) her zaman cevap verir; seçilen model bağlı değilse bunu söyler.
  **Bağla:** `provider-vault.mjs` + "Yapay zekâ bağlantıları" ekranı. Kimi, OpenRouter (Ergo ve Muse tek bağlantı), DeepSeek; OpenAI en altta, gerekli
  değil. Üç yol: eski sunucudaki hesap (anahtar taşınmaz), OpenRouter'ın kendi izin sayfası, güvenli anahtar alanı. Her bağlantı gerçek küçük bir soruyla
  denenir. **Değişen kural:** 653'teki "uygulama anahtar almaz" kuralı kalktı; anahtar yalnız sahibin oturumuyla TLS üzerinden gider, Worker'da şifreli
  durur, geri okunmaz, günlüğe ve cevaba yazılmaz. Kalan risk: sahibin eşleşmiş telefonunu ele geçiren biri anahtar ekleyebilir ya da kaldırabilir, okuyamaz.
  **Ekip:** Kimi böler, Ergo yazar, DeepSeek dener, Muse inceler, Kimi denetleyip bitirir; eksikse en çok üç tur geri gönderir, düşen modelin işini başkası
  devralır ve ekranda yazar. Aylık sınırı sahip seçer (başta 0 = ücretli kullanım yok). Kimi sohbette düşük, işte en yüksek düşünmeyle çalışır.
  **Botlar** (`team-bots.mjs`): Depo Nöbetçisi ve Kredi Nöbetçisi açık gelir, para harcayabilen İş Toparlayıcı kapalı gelir. **Köprü**
  (`bridge-core.mjs`, `render-bridge.mjs`): Worker, Render'daki Antigravity, "çek", GitHub ve model hesaplarına imzalı istekle ulaşır; anahtar taşınmaz.
  "Gece işi ne oldu / durdur" sohbette modelsiz cevaplanır. Canlı sesli konuşma (WebSocket) Worker'a taşınmadı. Deneme: `qa/671`.
  **662'nin doğrudan sağlayıcı profili** (`kimi-specialists-v2`: Bedrock, Meta) silinmedi; yalnız `APEX_CF_TEST_SPECIALIST_PIPELINE_APPROVED=true` olunca
  çalışır. Sahip 26 Aralık'ta Ergo ve Muse için OpenRouter'ı seçti, bu yüzden kapalıyken işi Ekibim yapar. Uykudan kalan kopuk bağlantı yüzünden
  Eklentiler'in "internetini kontrol et" yazması düzeldi (`OwnerTestApi.kt`, taze bağlantı havuzu).
- 2026-12-27 akşam (sahip: "Yeni Apex'i de güncel sürümü de karşılaştır. İkisinin doğru iyi yanlarını al, birleştir", şema resmiyle "Apex böyle
  çalışacak. Unutma. Eklentiler düzgün çalışsın. Sendeki gibi aynı bağla diyince direk bağlasın."): APEX Test 671, aynı dal. 663 ve aynı akşam çıkan 664 bütünüyle içindedir
  (664'ün Nano Banana, Tripo ve Claude Opus uzmanları doğrudan sağlayıcı profilindedir ve onun gibi kapalıdır; dosya indirme yüzeyi açıktır).
  **Kalıcı çalışma düzeni:** Sen → Kimi (patron, işi böler ve dağıtır) → Ergo (kodu yazar), DeepSeek (test eder), Muse (araştırır) → Kimi (denetler,
  eksiği geri gönderir) → sonuç (kısa cevap ve harcanan para). Şema ekranı aynı renk ve sözlerledir; kod işlerinde de Kimi eksiği artık geri gönderir.
  **Eklentiler** (`OwnerExtensions671.kt`, `mcp-connectors.mjs`): 663'ün çoğu yalnız site açan listesi kalktı. "Bağla" hizmetin kendi izin sayfasını açar
  (MCP, OAuth 2.1, PKCE, kendiliğinden uygulama kaydı), onaydan sonra `com.fatihkoc.apexassistant.test://bagli` ile uygulamaya dönülür. Yalnız APEX'i
  gerçekten kabul eden hizmet listelenir (`/health` içinde `extensions`: hazır olanlar ve reddedenler). Okuyan araç kendiliğinden çalışır, değiştiren araç
  sohbette "onayla" bekler. Takvim telefondan okunur (`READ_CALENDAR`, yalnız Test); Drive ve telefondaki belge seçiciden okunur, sorusu bir kez sorulur,
  saklanmaz; web araştırması hesapsızdır ve Muse'un araştırma adımında da kullanılır. Gmail'i okumak Google'da sahibin kendi uygulama kaydını ister.
  Deneme: `qa/671` (664'ün üstüne kurulum, her eklenti için bağlan, iş yap, kapat aç, ayır; ayrıca canlıdaki eski sunucuyla).
- **2026-12-30, yeni düzen** (sahip, dört şemayla: "Apex böyle olsun. Ya da varda başka önerin. Çok iyi incele."): APEX Test 700, öbür çalışmanın 685'inin üstüne.
  Birinci şema + ikincinin hata yakalaması: Kimi K3.1 Pro böler ve denetler, Ergo 1.0 yazar, DeepSeek V4.1 dener, Muse araştırır ve inceler, Opus 5.6 (düşük düşünme) yalnız
  aynı kod iki kez geri dönerse yazar (`stuck`, `multi-engine.mjs`), Nano Banana 3 görsel (`openrouter-image.mjs`), Tripo P2 GLB (`creative-team.mjs`). Ergo yalnız susarsa DeepSeek devralır.
  Ergo, Muse, Opus ve Nano Banana tek OpenRouter hesabından; Tripo'nun kendi hesabı var (`provider-vault.mjs`). Aylık sınırı sahip seçer, 0'dan başlar.
  Görsel/3D yalnız sahibin cümlesi isterse, birer kez; sipariş gönderilmeden yazılır, yeniden başlatmada ikinci kez ödenmez. Tripo'nun yapamadığı modelin parası sayaçtan geri düşer.
  Yardımcı adım (görsel, 3D, araştırma, inceleme, deneme) olmazsa `gap` olur, iş sürer, Kimi eksiği söyler. Kod yazma ve bağımsız inceleme atlanamaz.
  Öbür çalışmanın 672'de kapattığı "Bağla" yolu (`provider_budget_unverified`) ekip düzeninde yeniden açık; onun `kimi-specialists-v2` hattı değişmedi, kapalı durur.
  Ücretsiz modellerin 7 günlük bitiş tarihi kalktı (3 Ocak 2027'de sohbeti susturacaktı); yerel 9.000 nöron/gün sınırı her planda ücretsiz olan 10.000'in altında.
  Deneme: `cloudflare/owner-test/team-690.test.mjs`, `qa/671` "duzen" bölümü (önce 692 + canlı Worker, sonra 700). Gerçek ücretli çağrı yapılmadı.
  Aynı gün öbür çalışmanın 691 (ses yolu) ve 692'si (isteğe bağlı anonim sayım, kapalı gelir) alındı; kod 700. İlk sanal telefon koşusunda üç gerçek hata bulundu
  ve düzeltildi: mesaj isteği uyuyan eski bağlantıyı kullanıp "Görev bağlantısı doğrulanamadı" diyordu (`OwnerTestApi.ownPool`); GitHub'ın resmî izni yalnız depo
  adlarını gösterdiği için ekip hiçbir depoya kod yazamıyordu, artık izin verilen depolarda yazmayı eski sunucu yapar (`github-source.mjs`, izin yoksa hiç sorulmaz);
  "Calendly'deki randevularım" telefon takvimine gidiyordu.
- **2026-12-31, ortak sınır ve ad** (sahip: "Toplam 20 dolar olsun harcama sınırı. Ayrı ayrı değil. Hepsi aynı Kotayı ortak kullansın. Aç kapa artır, durdur
  ayarlarda olsun. Apk adı sadece APEX olsun."): APEX 701, dal `claude/apex-701` (700'ün `claude/apex-son-hal` ucundan). Harcama zaten tek defterdeydi; artık sınır 20 dolarla gelir
  (sahip kendi seçtiyse o kalır), ücretli iş yine önce sorar. Durdurunca sınır 0 olur, tutar `lastUsd` ile hatırlanır; tavan 20'den 100 dolara çıktı ki "artır" çalışsın.
  Ayarlar > Harcama sınırı: aç/durdur, −5, +5, elle tutar (`OwnerSharedBudget701`). Bu Worker canlıya alınmadan canlıda tavan 20, ilk değer 0 kalır; düğmeler eski Worker ile de çalışır.
  Uygulamanın görünen adı ve yayın dosyası APEX; güncelleyici eski sürümler için `APEX-Test.apk` adını da ister.
- **2026-12-31 öğleden sonra** (sahip: "Open Router kartında kaldır seçeneği yok ki. Yeniden bağlayayım. Ayrıca Apex'te sesli sohbette ben konuşunca susmuyor."): APEX 702.
  Hesap kartında üçüncü düğme ("Kaldır") büyük yazıda ekran dışında kalıyordu; satırda en çok iki düğme var, "Hesabıma girip yeniden bağla" eski anahtarın yerine geçer.
  Söz kesme (`BargeIn702.kt`): önceden yalnız kayıtlı ses profili + donanım yankı önleme varken ve yalnız ilk 8 saniye çalışıyordu. Artık iki uygulamada da yanıt boyunca
  dinlenir; APEX kendi sesinin yankı düzeyini öğrenir, belirgin yüksek ve süren ses gelince susar. Canlı Worker 31 Aralık 00:36 UTC'den beri 700.
