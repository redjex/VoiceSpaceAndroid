# VoiceSpace: mobile design research

Research date: 2026-11-15. Scope: recommendations only; no application code changed.

## Product and preservation constraints

Read `README.md`, `design/ONBOARDING.md`, and `design/MATERIAL-UI.md`. VoiceSpace is an Android recorder/importer with local transcription, timestamp and speaker views, playback, downloadable speech models, and Google/Telegram account access. It is not a voice-chat social network.

Preserve all three existing onboarding stickers (lock, gift, computer), their sequence, skip/back/completion behavior, and registration/sign-in. Preserve the existing logo and provider flows. These are explicit constraints, even when general visual-cleanup advice would suggest changing illustration style. No new artwork is necessary.

Documentation has historical contradictions: the README describes a dark workspace, while the latest section of MATERIAL-UI describes a light workspace. ONBOARDING describes local transcription as planned; the newer README documents working local engines. Confirm runtime/code before implementing or changing claims. This research did not run or visually inspect the current app.

## Recommended direction

- **Product:** a personal audio notebook for recording conversations and reading their words on Android.
- **Character:** quiet, precise, conversational.
- **World:** a recorder beside a readable interview transcript; white paper and graphite instrument markings.
- **Moments:** the three preserved onboarding stickers; real transcript content and the active playback/recording state.
- **Signature:** a consistent timestamp gutter that makes spoken content easy to scan, paired with a restrained active-time marker.

Retain the documented light working-screen direction. Use an almost-white canvas and dark ink, native Material components, clear typographic hierarchy, and one cool-blue interaction accent that relates to the existing identity. Keep preserved onboarding/auth identity intact; do not spread its aurora across working screens. Avoid decorative waveforms, glowing microphone orbs, artificial dashboard metrics, greeting banners, and cards inside cards. A waveform is appropriate only when it represents actual audio.

## Sources and access record

The following URLs were actually requested with web tools during this research. “Fetched” means readable page text, not a browser screenshot or a claim to have inspected all images.

| Source | Actual access | Evidence and application |
| --- | --- | --- |
| [Android accessibility](https://developer.android.com/design/ui/mobile/guides/foundations/accessibility) | Full article text fetched | Android specifies text in sp, at least 4.5:1 text contrast, 3:1 non-text contrast, minimum 48dp touch targets, descriptive semantics, and non-gesture alternatives. These rules override desktop-oriented compact-control advice. |
| [Android edge-to-edge](https://developer.android.com/design/ui/mobile/guides/layout-and-content/edge-to-edge) | Full article text fetched | Background/scrolling content may extend under system bars; critical controls must respect system, gesture, and cutout insets. Bottom recording/playback actions should sit above the navigation inset. |
| [Google Pixel Recorder](https://support.google.com/pixelphone/answer/9516618?hl=en) | Help index fetched | A shipped Android product organizes recording, library management, transcripts, sharing, and speaker labeling as related tasks. Stronger functional reference than speculative social-audio mockups. |
| [Pixel: Create, edit & manage transcriptions](https://support.google.com/pixelphone/answer/16267698?hl=en) | Full article text fetched | Documents moving between Audio and Transcript, opening a recording to read its transcript, and timestamp-related retrieval. Borrow task hierarchy and relationship to playback; do not imply VoiceSpace has Pixel search, editing, summaries, real-time transcription, or its language support. |
| [Pinterest: Voice Recording UI](https://www.pinterest.com/ideas/voice-recording-ui/907694983398/) | Search result discovered; direct fetch returned title only | Relevant moodboard entry, but individual designs/images were not available in the fetched content. No visual claims based on it. |
| [Pinterest: Fashion Store onboarding](https://www.pinterest.com/pin/onboarding-screens-for-a-fashion-store-app--81416705758687526/) | Direct fetch returned title only | Existing project ONBOARDING.md says a preview was inspected in prior work. This session did not reverify the image. The recorded large-art/lower-copy/bottom-actions zoning is a useful historical reference, not newly observed evidence. |
| [Mobbin: Audio & Video Recorder screens](https://mobbin.com/explore/mobile/screens/audio-video-recorder) | Public listing text, image URLs, and screen metadata fetched | Listing includes Otter transcript, Spotify for Creators recording timer, and stoic recording progress. Many listed entries are explicitly iOS. Use as a pattern discovery index, not proof of Android implementations or visually inspected layouts. Save/copy links route to signup; full authenticated flows were not accessed. |
| [Android navigation URL attempted](https://developer.android.com/design/ui/mobile/guides/patterns/navigation) | 404 | Not a usable citation; no recommendations attributed to this URL. |

Additional Pinterest URLs found in actual web-search results, not opened or visually inspected:

- https://www.pinterest.com/ideas/how-to-design-a-recording-app/952287860829/
- https://www.pinterest.com/ideas/recording-app-design/908845332397/
- https://in.pinterest.com/stylitein/speech-recognition/
- https://in.pinterest.com/pin/voice-chat-app-ui--241435230015255838/ (initial search; weaker fit because VoiceSpace is not voice chat)

Pinterest was genuinely researched, but its direct text responses were too limited for a new visual audit. Do not describe these references as downloaded or viewed images. No paywalls or login restrictions were bypassed.

Parent-session follow-up: visually opened the existing local file
`design/references/pinterest-fashion-onboarding.jpg`. It shows three fashion
onboarding phone layouts with dominant imagery, short copy and bottom-anchored
actions. This confirms the historical reference's composition from the cached
image; it is not a newly downloaded Pinterest image or a recorder-screen reference.
Also opened cached `design/references/pinterest-habit-onboarding.jpg`: illustrated
three-page onboarding, centered explanatory copy and persistent next action.
Its cartoon artwork and pink controls were not adopted; the relevant quality is
clear separation between illustration, explanation and the next step.

## Concrete screen recommendations

### 1. Library: an audio notebook, not a dashboard

- Title `Записи`, followed by actual recordings in a single column. Preserve existing ordering and available actions.
- Prefer quiet rows with a title, date/time, duration, and real transcription status. Start around 80–88dp minimum row height, 16dp horizontal padding, and 8dp between title and metadata; allow growth for font scaling and long filenames.
- Use one shared left edge. Keep duration and status predictable; avoid separate icon tiles, decorative waveform thumbnails, and badges for every field.
- Empty state: `Пока нет записей` plus one short actionable sentence if needed. Recording/import controls already explain the task; no promotional illustration competing with them.
- Keep recording and import readily reachable at the bottom. Visually prioritize `Записать`, with `Импорт` secondary. Treat these as actions, not fake selected navigation destinations. Preserve access to the list and all existing behavior if retaining the current bottom bar.
- Account/local-library distinction must remain clear where relevant. Do not imply that local files are backed up or synchronized.

### 2. Recording: make the state unmistakable

- Clear `Идёт запись`, elapsed time with tabular numerals, and a labeled stop/save control. A restrained red indicator is semantic, not a decorative brand accent.
- Timer may be 40–48sp; the action target remains at least 56dp high. Avoid a giant glowing central microphone consuming the whole viewport.
- Use an actual input level only if available. Do not create animated bars that falsely suggest microphone activity.
- Show existing permission, interruption, and saving states in plain language. Only expose pause/resume if implemented.

### 3. Transcript: reading comes first

- Header: recording title and compact factual metadata. Retain existing `По времени` / `По спикерам` tabs using native TabLayout.
- Body: 16–18sp, comfortable approximately 24–28sp line height, regular weight. Keep transcripts selectable.
- Timestamp gutter: approximately 48–56dp at normal font scale, using tabular figures; move timestamp above the paragraph at narrow widths or large type rather than squeezing text.
- Keep speaker identity explicit (`Спикер 1`) and stable. Neutral surface differences or a small marker may supplement the label, never replace it. Avoid implying message ownership through arbitrary alternating left/right chat alignment.
- If preserving the existing speaker-message cards, reduce chrome: low-contrast surface, no heavy shadows, 12–16dp corners and 16dp padding. Let paragraph text dominate.
- Playback controls belong in a compact, inset-safe bottom area with clear play/pause and progress. Do not invent precise word-level highlighting: README says timestamps are approximate ASR emissions.

### 4. Model setup: a real utility state

- Show a compact setup row when required: `Модели для расшифровки` and an actual download size, approximately `353 МБ` for the documented package.
- Keep explicit consent before downloading. Show real downloaded bytes/progress and existing retry/resume behavior; retain actual free-space/error details.
- Move detailed model names, versions and licenses into existing settings/details. Hide the installation prompt after success, while keeping model management discoverable.
- State the documented 10-minute transcription limit when it matters, rather than implying that every imported one-hour file can be fully transcribed.

### 5. Onboarding and registration: preserve, refine only around them

- Keep exactly three existing stickers and their order. Use a flexible upper illustration stage, lower left-aligned copy, and bottom-safe navigation. Never crop a sticker to fit a fixed mockup ratio.
- Maintain skip/back and restoration across recreation. At 200% text scaling, permit vertical scrolling rather than shrinking text or overlapping art/actions.
- Registration retains logo and Google/Telegram options with recognizable provider identity. Keep browser authentication, cancellation, unavailable-configuration messaging and session behavior intact.
- Do not convert registration to an invented email/password flow or remove it because local access currently defaults to bypassing sign-in.

## Proposed implementation tokens (recommendations, not source quotations)

| Role | Starting value |
| --- | --- |
| Canvas / raised surface | `#FAFAF8` / `#FFFFFF` |
| Primary / secondary text | `#202323` / `#5D6264` |
| Accent | `#245F85` for selected controls and links |
| Decorative separator | `#E2E5E4`; do not rely on it alone to identify interactive controls |
| Page horizontal inset | 20dp; 16dp on very narrow screens |
| Spacing rhythm | 4, 8, 12, 16, 24, 32dp |
| Title / body / metadata | 28sp / 16sp / 13–14sp, scaled by system settings |
| Icon / touch target | 24dp icon inside at least 48dp target |
| Main action | 56dp minimum height, grows with text |
| Corners | 12dp controls, 16dp meaningful cards; avoid making every element a pill |
| Motion | Short 150–220ms state transitions; honor reduced motion; no idle looping decoration in workspace |

Use the existing typeface if its Cyrillic coverage is sound; otherwise platform Roboto is a sensible Android fallback. Do not introduce a display font solely to look distinctive. Verify actual contrast after integrating tokens, including pressed, disabled, selected and error states.

## Acceptance criteria for the implementation agent

1. Three original onboarding stickers, registration providers, logo, and existing flow behavior remain present.
2. Library, active recording, transcript in both modes, empty library, model download/error, and auth-unavailable states have intentional layouts.
3. Check 320dp width, 200% font scale, long Cyrillic titles, long transcript paragraphs, gesture and three-button navigation, and display cutouts.
4. TalkBack labels distinguish recording/import/playback actions; focus order follows reading order; state is not communicated by color alone.
5. Actual data drives progress, timers, statuses and any waveform. Demo content remains explicitly marked as fixture data.
6. No invented search, summary, cloud sync, exact word alignment, or additional platforms.
7. Compare runtime screenshots with current runtime before/after, not old design-document screenshots.

Method credit: informed by Unslop by Damir Sokolovsky (@heydamir), CC BY 4.0. Android-specific official guidance takes precedence over generic web/desktop sizing examples.
