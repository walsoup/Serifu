# Serifu UX confusion report

Baseline: `feat/ui-rebuild` after the 1.0.0 pass (Bergamot-first, Bergamot Full-only,
per-source pair list in Languages). Intended input for a UX-flow redesign: each
item names what the user sees (verbatim copy), where it lives in code, the
mechanics underneath, and why it confuses. Nothing below has been redesigned yet.

## 0. The engine model (what the UI is trying to say)

Three translators, picked through two different settings that the UI presents as one row:

- `Settings.quality` (`FAST` / `BEST_ONLY` / `BEST_PROGRESSIVE`) and
  `Settings.onDeviceEngine` (`MLKIT` / `BERGAMOT`) combine into `ActiveEngine`
  (`app/src/main/java/app/walsoup/serifu/settings/Settings.kt`, `ActiveEngine.from`):
  `ML_KIT`, `BERGAMOT`, `API_ONLY`, `API_PROGRESSIVE`.
- Fresh-install defaults are now Bergamot + Full
  (`Settings.kt`: `onDeviceEngine = BERGAMOT`, `bergamotVariant = FULL`).
  Stored `LITE` values migrate to `FULL` on read (`SettingsCodec.kt`); the
  DataStore keys are preserved and must stay preserved (no reset for installed users).
- Bergamot Full resolves Mozilla arches `base-memory` then `base`
  (`BergamotCatalog.resolveArchitecture`, `FULL` branch). Old `tiny` (Lite)
  downloads on disk are now orphaned: still listed under Installed models,
  still deletable, never used again.
- Fallback chain at runtime (`OnDeviceTranslationEngine`): Bergamot when
  selected *and* its route files are on disk *and* the JNI lib loaded;
  otherwise silent ML Kit. Cancellation propagates; timeouts and other
  throwables fall back to ML Kit.
- Mozilla's catalog (`translations-models-v2`, 115 pairs at time of writing)
  only contains `xx→en` and `en→xx` pairs. Any non-English target is a
  two-model English pivot (`ModelRoute.Pivot`), downloaded as one route.

## 1. Two different "MB" numbers, same unit, never labeled

This is the single most confusing mechanic, and it underlies most Engine-screen complaints.

- **Download size (compressed).** `ModelRoute.sizeMb` / `ModelFiles.sizeMb` sums
  `transferBytes`, which is the zstd `compressedSize` from Mozilla's catalog
  (`BergamotCatalog.kt`, `ModelFile.transferBytes`). Shown in:
  Engine "Full model · %1$d MB" (`engine_bergamot_model_line`),
  Languages active card and pair rows (`lang_bergamot_pair_size`, "%1$d MB"),
  home download CTA (`home_download_pack_cta`, "Download offline pack (~%1$d MB)"),
  status card ("Bergamot · %1$d MB").
- **On-disk size (decompressed).** `BergamotInstalledModel.sizeMb` sums
  `File.length()` of the unpacked files (`BergamotModelManager.refreshInstalled`).
  Shown in Installed-models rows on both Languages and Engine
  (`bergamot_model_row`, "%1$s → %2$s · %3$s · %4$d MB", subtitle `pack_on_phone`
  "On the phone"). The `.zst` is deleted after unpacking (`ensureFile`), so this
  is the steady-state footprint — typically several times the download number.
- Neither number says "download" or "on phone" next to the digits (only the
  installed row's caption hints it). A user who downloads "24 MB" then sees
  "~70 MB on the phone" reasonably concludes something is wrong.
- ML Kit adds a third convention: static "~30 MB per language" estimates
  (`engine_mlkit_desc`, `LanguagePack.sizeMb`, `home_download_pack_cta` reuses
  the same CTA string with summed static sizes).

## 2. Engine screen (`EngineScreen`, `SettingsScreens.kt`)

Order top→bottom: title + `engine_body`, mode pills (Bergamot / ML Kit / API),
one caption for the selected mode, then a per-mode section.

### 2a. The mode row mixes two dimensions

- Tapping Bergamot/ML Kit writes `quality = FAST` + `onDeviceEngine`.
  Tapping API writes `quality = BEST_ONLY` (or keeps `BEST_PROGRESSIVE`) and
  leaves `onDeviceEngine` untouched — so "API" is a quality mode wearing an
  engine pill. Switching API → Bergamot silently drops the user from BEST to FAST.
- The API pill then opens a *second* pill row (API-only vs progressive,
  `engine_api_only_pill` / `engine_api_progressive_pill`), so the screen has two
  pill rows that both claim to pick "the engine".
- Home summarizes the result with four different labels
  (`engineSummaryLabel` in `ui/design/Labels.kt`): "On-device (Bergamot)",
  "On-device (ML Kit)", "Instant + AI", "API". "Instant + AI" never appears on
  the Engine screen itself, so the Home row and the Engine screen use different
  names for the same state.

### 2b. Bergamot section: size line + status card + delete + wifi + installed list

Top→bottom: `engine_bergamot_model_line` ("Full model · %1$d MB"),
`ActiveModelStatusCard`, a ghost Delete button (only when ready),
a Wi-Fi-only switch, then Installed models.

- The size line duplicates the status card below it (which also shows MB and a
  download action). When the route is unresolvable it prints "Full model · 1 MB"
  (`sizeMb.coerceAtLeast(1)` on a null route) — a fabricated number.
- The status card (`ActiveModelStatusCard`, `ui/components/ModelUi.kt`) has ~10
  branches: API unconfigured/ready, Bergamot downloading (with file counter
  `model_progress_file` "%1$d/%2$d", byte counter `model_progress_bytes`,
  stage captions for CATALOG/DOWNLOADING/VERIFYING), Bergamot error (with a
  "use mobile data" bypass), Bergamot missing (fallback notice
  `engine_bergamot_fallback`, "Using ML Kit until the Bergamot model is
  downloaded"), Bergamot ready, ML Kit states. Same component renders on Home
  (no action button, no ready state) and Engine (full) with slightly different
  props, so the "same" card looks and behaves differently per host.
- The ghost Delete (`engine_bergamot_delete`) deletes the whole active route
  behind a confirm dialog — while the identical action on the Languages active
  card deletes *immediately* with no dialog (see §6).
- The Wi-Fi-only switch (`wifi_only`, subtitle `wifi_subtitle`: "Only download
  offline models (ML Kit and Bergamot) over unmetered Wi-Fi") lives ONLY here,
  but every download button lives on Languages or Home. A user staring at a
  stuck download on Languages has no visible path to the switch that gates it;
  the failure surfaces as a per-row error label (`routeError.label()`).

### 2c. API section: presets + progressive disclosure + three text fields

(`EngineScreen`, `if (usingApi)` block; strings in `strings.xml`.)

- Mode pills first ("API-only": `engine_api_only_desc`, "Waits for the API
  response before drawing bubbles"; progressive: `engine_api_progressive_desc`,
  "Shows fast on-device translation immediately, then upgrades bubbles with AI")
  — then endpoint presets (OpenAI / Gemini / OpenRouter / Ollama-localhost),
  a "custom endpoint" disclosure row, API key field, model field. Five concepts
  (mode, preset, endpoint, key, model) in one scroll with no stated order of
  operations; the progressive mode additionally depends on whichever on-device
  engine is selected, which is not shown or changeable in this section.
- "Configured" = key OR endpoint non-blank (`Settings.apiConfigured`), so a
  pasted endpoint with no key counts as set up; failures then surface at
  translate time, not on this screen.

### 2d. ML Kit section

Status card + Wi-Fi switch + ghost "Manage all language packs"
(`engine_manage_all_packs`) that jumps to Languages. The ML Kit section never
shows its own packs — it is a pointer to another screen, while the Bergamot
section duplicates Languages' content inline. The two engines get opposite
treatments on the same screen.

## 3. Languages screen (`LanguagesScreen`, `SettingsScreens.kt`)

Order top→bottom: From source pills (9 entries in `SourceLanguage`: JA/ZH/KO/
FR/ES/DE/IT/PT/EN), "Translate to" row (opens `TargetLanguageSheet`, ~57
languages in `TargetLanguage.all`), Engine row (navigates to Engine), "Offline
models" tabs (Bergamot / ML Kit).

### 3a. Bergamot tab: active card + ~50 pair rows + installed list

- The active card shows `source → target` with an "Active" badge
  (`lang_active_badge`), subtitle states (resolving / unsupported
  `engine_bergamot_unsupported` "No Bergamot model for %1$s → %2$s" /
  downloading / error / "Installed · %1$d MB" / "%1$d MB"), one action Pill
  (Download / Cancel / Remove / Retry), and a progress bar. So far so good.
- Below it, "Other %1$s pairs" (`lang_bergamot_other_pairs`) lists EVERY other
  downloadable route out of the source (~47 rows for Japanese→English active:
  all English pivots, since the one direct pair is the active card above),
  each a full `BergamotPairRow` with its own state, action pill, and progress
  bar. It excludes the active target (shown above),
  which is inconsistent with the ML Kit tab, where needed packs appear inline
  in the one list. A pivot row downloads two models but the row never says so;
  the only hint is the shared caption `languages_pivot` ("Targets other than
  English pass through English inside the on-device translator").
- Below that, "Installed models" (`lang_bergamot_installed`) lists raw
  `from → to · arch · MB` rows with Remove pills. Installed pivot halves appear
  as separate rows with no link to the route rows above; a user who downloaded
  Japanese→French sees `ja→en` and `en→fr` and must infer the pairing.
- Net: three Bergamot model lists on one tab (active card, all-pairs, installed)
  with overlapping membership and three different row layouts.

### 3b. ML Kit tab: one list, different rules

Summary (`lang_mlkit_summary`, "%1$d of %2$d installed · %3$d MB"), a "Download
%1$s → %2$s" button for missing *needed* packs, then per-pack rows
(`LanguagePackRow`: name · native name, Needed/Downloaded states, Download /
  Remove / Cancel). Packs are per-language, not per-pair, so the mental model
  flips between tabs (Bergamot: pairs; ML Kit: languages) with no explanation.
  `POPULAR_TARGET_PACKS` shortcuts exist only in the target sheet, not here.

### 3c. The target sheet (`TargetLanguageSheet`) doesn't know about Bergamot

- All ~57 targets are offered equally, but ~9 have no Mozilla `en→T` pair
  (Esperanto, Georgian, Haitian Creole, Irish, Macedonian, Maltese,
  Norwegian, Swahili, Welsh — verified against the live catalog), plus
  Norwegian (`no`) fails while Norwegian Bokmål (`nb`) would work. Picking one
  only reveals "No Bergamot model" after the fact, on a different screen area.
- The sheet's quick-pick row reuses ML Kit's `POPULAR_TARGET_PACKS`, so the
  shortcuts reflect ML Kit availability, not the active engine's.

## 4. Home (`HomeScreen.kt`)

### 4a. The thumb-zone CTA is a 10-branch state machine

(`HomeScreen`, bottom `when`:) Begin setup → Open accessibility settings →
  Turn on Auto mode → Finish engine setup (`home_configure_api_cta`, shown when
  `needsApiKey`, navigates to Engine) → Download offline pack (~X MB, ML Kit
  variant sums static pack sizes; Bergamot variant uses compressed route MB —
  same string, different arithmetic) → Open engine settings (Bergamot route
  unresolvable) → Select reader apps → Open <reader> → Open a reader app
  (picker dialog) → Read a sample page (tonal fallback). Exactly one shows at a
  time, so the button's meaning jumps between "fix a problem" and "go read"
  with no continuity, and while a download is in flight the CTA silently
  degrades to the next branch (the `!mlKitDownloading` / `!bergamotDownloading`
  guards skip the download branch rather than showing progress — progress lives
  only on Languages/Engine).
- `home_configure_api_cta` ("Finish engine setup") fires for BOTH API-only and
  progressive-without-key, which need different fixes.

### 4b. Status card + rows duplicate Engine/Languages state

- `ActiveModelStatusCard` renders with `showReadyState = false, showAction = false`,
  i.e. it can only show problems, never confirmation or actions; every problem
  routes to Engine or Languages via tiny links.
- The Languages row warns (`home_pack_missing_short`, "Needs a download") only
  for ML Kit (`showMlKitWarning = active.usingMlKit && ...`); the Engine row
  warns for Bergamot-not-ready and missing API key (`engineNeedsAttention`).
  So the same underlying condition (offline model missing) warns on different
  rows depending on engine.
- Engine row value when Bergamot is selected but not yet downloaded:
  `engine_on_device_bergamot_fallback` ("Bergamot (using ML Kit)") — the
  fallback is disclosed in parentheses on a summary row the user may never
  expand, while translation silently uses the other engine.

## 5. Behaviour (`BehaviourScreen`)

Improved since the audit (plain summaries: `behaviour_settle_summary`
"Letters %1$d ms after you stop scrolling"), but still three unrelated groups
under one title: scroll-settle timer (`settle_title` + `settle_debounce` +
`settle_subtitle`), translation/haptic rules (`rules_title`: honorifics,
skip-Latin, haptics), and pill placement (`pill_panel`: edge + opacity). The
screen title answers "when / what / where" simultaneously; haptics in
particular belongs to no group (it's neither a rule nor placement).

## 6. Delete confirmations are inconsistent

- Languages active Bergamot card: deletes the route (both pivot halves)
  immediately, no dialog (`BergamotPairRow` and the active card call
  `deletePair` directly in a launched coroutine).
- Engine active route: `SerifuConfirmDialog` (`confirmDeleteActiveRoute`,
  `bergamot_delete_title` "Delete %1$s → %2$s?" + `bergamot_delete_body`
  "Removes the offline Bergamot model from this phone.").
- Installed-model rows (both screens): same confirm dialog via
  `pendingBergamotDelete`.
- ML Kit packs: confirm dialog (`delete_pack_title`/`delete_pack_body`).
- Wording differs too: Bergamot rows say "Remove" (`packs_delete_action`)
  while dialogs and the Engine button say "Delete" (`delete`,
  `engine_bergamot_delete`).

## 7. Naming soup (engines, models, packs, pairs)

- The product calls the same Mozilla artifacts "Bergamot", "pair models"
  (`packs_overview_note`), "models" ("Installed models", "Full model"),
  "offline pack" (home CTA for a Bergamot route), and "route" (code-only,
  thankfully). ML Kit artifacts are "packs" per language — except the home CTA
  calls a Bergamot route an "offline pack" too.
- `engine_bergamot_desc` still promises "Downloads about 20–55 MB per pair",
  a static range that disagrees with both live MB numbers on the same screen.
- `wifi_subtitle` lists "(ML Kit and Bergamot)" in the old order (only leftover;
  verified: onboarding and About name no engine).
- Dead strings still in `strings.xml`: `model_bergamot_missing_detail`
  ("Download %1$s → %2$s (%3$s, ~%4$d MB) for Bergamot, or keep using ML Kit.")
  has no callers (its `_short` sibling is live in `ModelUi.kt`).

## 8. Mechanics the redesign must preserve

- DataStore keys and schema in `SettingsCodec.kt` — no reset for installed users.
- Offline-first: translation never opens a socket (`allowFetch = false` path in
  `BergamotModelManager.catalog`); the catalog is cached on disk; `localRoute`
  rebuilds routes from filenames so downloaded models work with no network.
- No new network calls in the default on-device path; privacy copy in
  onboarding/About must stay true.
- Design tokens only (`Serifu.colors` / `Serifu.type`, Linen components), no
  ad-hoc colors; British "Licences" stays; copy tone short/plain/confident.
- Every touched screen must render in the JVM screenshot harness (light + dark)
  and be listed in `.github/screenshots/expected.txt`; the gallery job must
  stay green.
- Overlay views stay classic Views (not Compose); the pill gestures are now
  tap = translate, touch-and-hold = HUD, drag = move, double-tap = reserved
  no-op (`FloatingControlPillView.dispatchGestureEvents`, covered by
  `OverlayUiTest`, strings in `strings.xml` + onboarding).

## 9. Suggested questions for the redesign model

1. Should Engine be one screen with three modes, or should API become its own
   destination so "engine" means on-device only?
2. One downloads surface or two? Languages and Engine both download/delete the
   same Bergamot bytes today; Home links to both.
3. How should the UI express compressed-download MB vs on-disk MB vs RAM
   (never shown)? Is one number enough, and which one?
4. Should the ~47-row "other pairs" list exist, or downloads for exactly the
   active direction plus a search/browse for the rest?
5. How is the Bergamot→ML Kit fallback disclosed at translate time, not just
   in settings parentheses?
6. Where does the Wi-Fi-only gate live so the user meets it at the moment of
   download?
7. Pivot routes: one row hiding two models, or two visible halves?

