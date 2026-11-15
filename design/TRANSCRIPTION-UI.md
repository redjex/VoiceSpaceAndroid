# VoiceSpace — transcription workspace

Design recommendation, researched 2026-11-14. Scope: first screen after successful login, capture/import flow, and transcript detail. This is a specification, not an implemented feature or a promise of backend capabilities.

## Direction and platform decision

Use a quiet, dark, tool-like workspace: near-black canvas, opaque charcoal surfaces, strong typography, thin separators, one off-white primary action. **No glass, blur, aurora, gradients, decorative glow, or dashboard statistics.** Keep existing brand typography where licensed; do not carry the login glow into the workspace.

The current app uses native Java Android Views (`MainActivity.java`, Java 17 in `app/build.gradle`), not React. Treat shadcn/ui as a **design-system reference**, not an Android dependency: its TSX, CSS variables, Tailwind classes, and web primitives cannot be pasted into Java Views. Recreate semantic tokens, action hierarchy, tab states, and empty-state structure in Android resources and native controls.

Tradeoff: native adaptation preserves platform permissions, file picking, lifecycle integration, and TalkBack behavior without adding a web runtime; it requires manually maintaining visual/state parity. A React/WebView rewrite would permit reuse of web components but adds runtime, accessibility, media bridging, and navigation work. Do not migrate frameworks just for this screen. Material/AndroidX controls are possible future dependencies, not assumed present in the current Gradle file.

## Public Pinterest references

These are actual public URLs fetched during research, not invented pin IDs. **Access limitation:** Pinterest returned titles only to the text fetcher; images, spacing, colors, interactions, and original authorship were not visually verified. The ideas below are proposed adaptations prompted by the titles, not claims about unseen images. Pinterest is inspiration, not an asset license.

| Reference accessed | Returned title / evidence | Proposed use in VoiceSpace |
| --- | --- | --- |
| [Recorder pin](https://www.pinterest.com/pin/838865868070845713/) | “Sound Recorder App Screen with Audio Waves Displayed on iPhone”; sound-wave visualization / modern recorder UI | A small, functional waveform and clear recording controls during capture; no decorative waveform on an empty home. Do not copy iPhone chrome. |
| [Transcription page pin](https://www.pinterest.com/pin/986147649681209066/) | “Transcription page design”; transcribe page / student apps / web UI | Make readable transcript text the dominant detail-screen content; reduce desktop-style panels to a single mobile column. |
| [Parrot transcription-service pin](https://es.pinterest.com/pin/648729521351760426/) | “Parrot Website for Audio Transcription Service”; blue website layout | Borrow the clear audio-to-text product framing, not a marketing-page layout or its title-described blue palette. |
| [Transcription UI discovery page](https://www.pinterest.com/ideas/transcription-ui/935252184280/) | “Transcription Ui”; search results also surfaced live transcription references | Optional discovery starting point, not a specific inspected design. |

## Tokens and layout

These hex values are proposed native tokens, **not exact conversions of shadcn's OKLCH defaults**.

| Semantic role | Proposed value |
| --- | --- |
| Background / foreground | `#101012` / `#F5F5F5` |
| Card / secondary surface | `#19191D` / `#242429` |
| Muted foreground | `#B0B0BA` |
| Primary / primary foreground | `#F5F5F5` / `#101012` |
| Decorative border | `#33333A` |
| Interactive outline / focus | `#85858F` / `#C4B5FD` |
| Error | `#FF9B9B` plus text/icon |
| Speaker markers | `#C4B5FD`, `#86D6C4`, `#F2C98A`; always paired with names |

- 20dp horizontal gutters; 8dp spacing rhythm; 24–32dp between sections; cards 16dp padding and 12dp corners; buttons 10dp corners.
- Title 28sp medium; section title 18sp medium; body/transcript 16sp with ~24sp line height; metadata 14sp. Use system sans if the Matter embedding license is unresolved (see `FONTS.md`). Use tabular/monospace numerals for timing only.
- Buttons at least 52dp high; all interactive targets at least 48×48dp. Avoid densely packed icon-only actions.
- Respect status/navigation insets. At compact widths use one column and stacked actions; scale text without fixed-height clipping. On tablets cap the reading column around 720dp.

## Home: first post-login screen

Order matters: **identity → next action → recent work**. Do not show an account-success screen as the destination.

1. Compact top bar: `VoiceSpace` left; account icon right, accessible label “Account”. No large avatar or greeting block.
2. Heading: **“Turn audio into text”**. One-line helper: “Record or import audio to get a timed transcript with speaker labels.” Localize all copy to the app language; English here is specification copy.
3. Main action card: full-width filled **“Record audio”** with microphone icon; beneath it outlined **“Import audio”** with file icon. One primary action, not two equally bright tiles. Brief helper: “Speaker count is estimated automatically.”
4. **Recent transcripts** heading, then a flat vertical list. Each row: title (primary), date and duration (secondary), textual status (`Ready`, `Processing`, `Failed`). Show `3 speakers · estimated` only when inferred. Entire row opens details; overflow is a separate accessible target.
5. First use: small document/audio icon, **“No transcripts yet”**, “Your recordings and imported audio will appear here.” Do not duplicate the two large actions in the empty state; they are already above it. No fake examples or statistics presented as real data.

No bottom navigation until there are genuine peer destinations. Recent-work rows replace the empty state, not the capture/import actions. Preserve list position when returning from a transcript.

## Capture, import, and processing states

- **Record:** request microphone permission only after the user taps Record. Explain denial with “Microphone access is needed to record” and a retry/settings path; import remains available. Active capture uses elapsed `mm:ss`, an explicit “Recording” label, a restrained real-level waveform if available, Pause/Resume, and a prominent **Stop**. Stopping opens review with Play, title, **Transcribe**, and Discard (confirm discard). Never suggest audio is saved if persistence is not implemented.
- **Import:** launch the system document picker for supported audio types; avoid broad storage permission. On selection show actual filename, measured duration if available, and **Transcribe**. Show supported formats/limits only after verifying backend support. Cancellation returns unchanged to home.
- **Before upload:** disclose server processing when applicable and provide an explicit Transcribe action; do not imply all processing is on-device. Permission to record is not consent to upload.
- **Processing:** show honest stages when known (`Uploading`, `Transcribing`, `Identifying speakers`); otherwise use “Processing audio…” and indeterminate progress. Never animate fabricated percentages or an invented speaker count. Retry errors without silently duplicating uploads. Retain access to the source where supported.
- **Failure / no speech:** distinguish unreadable file, network failure, transcription failure, and “No speech detected”. Offer a relevant recovery action; do not fill a failure with a sample transcript. Product/storage/backend behavior must be agreed before implementation.

## Transcript detail: seconds and speakers

Hierarchy: **recording title → source/player → reading mode → timestamped speech**.

```text
‹  Interview with Alex                         ⋮
   02:34 · 3 speakers (estimated)

   ▶   00:12 / 02:34        [seek control]

   [ Timeline ] [ Speakers ]

   00:12–00:18   Speaker 1
   We should review the first draft tomorrow.

   00:18–00:24   Speaker 2
   Yes, I can send my notes this afternoon.
```

- **Timeline** is the default chronological transcript. Each utterance has `mm:ss–mm:ss`, explicit `Speaker N`, and readable text. For audio over an hour use `h:mm:ss`. Times are second-resolution display values; preserve finer source timing internally if provided. Do not split prose into one row per second or fabricate alignment finer than the engine supplies.
- Tapping a timestamp seeks playback when a playable source and valid timing exist. Otherwise render timestamps as noninteractive metadata. Active playback highlights a row with an opaque surface and visible marker, not color alone. Follow playback only while enabled; manual scrolling disengages auto-follow without stealing focus.
- **Speakers** displays the inferred count and labeled speakers with their utterances, still retaining timestamps and chronological order within each group. It is another view of the same data, not invented identity recognition. Preserve playback and each mode's scroll state on tab changes.
- Speaker count derives from distinct valid diarization labels, not the number of transcript rows. Use **“3 speakers (estimated)”**; use **“Speakers not identified”** when unavailable, never `0 speakers` as a placeholder. Missing labels use `Unknown speaker`. Overlap/noise can cause incorrect splits or merges; do not claim verified people or demographic identities. Renaming, merging, or overriding speakers is future scope unless supported.
- Timestamp ranges and speaker IDs must come from transcription/diarization output. If unavailable, show plain text with “Timing unavailable” / “Speaker labels unavailable”; do not invent plausible seconds or alternating speakers.
- Keep a compact player above the reading content; do not obscure the final utterance with a floating overlay. Do not expose nonfunctional export/search/edit buttons in an initial build.

## shadcn patterns → Android behavior

| Accessed documentation | Design pattern adopted | Native adaptation |
| --- | --- | --- |
| [llms.txt](https://ui.shadcn.com/llms.txt) | Component/documentation index; web technology context | Reference only; no npm/React installation in this app. |
| [Theming](https://ui.shadcn.com/docs/theming) | Semantic surface/foreground pairs, muted text, primary/secondary, border/ring and shared radius scale | Named Android color/dimension resources and state lists; no copied CSS. |
| [Button](https://ui.shadcn.com/docs/components/button) | Default, outline, secondary, ghost, destructive variants and loading state | Native buttons with ripple, clear pressed/disabled/focused states; Record filled, Import outlined, overflow ghost, Discard destructive only at confirmation. Enlarge web-sized targets to Android dimensions. |
| [Tabs](https://ui.shadcn.com/docs/components/tabs) | One panel shown at a time, explicit selected state; line variant supported | Two labeled selectable tabs with underline/selected semantics; restore state. Use a native accessible implementation, not a decorative pair of TextViews without roles. |
| [Empty](https://ui.shadcn.com/docs/components/empty) | Media → title → description → optional action composition | Small native icon/title/body block below Recent transcripts. No gradient despite documentation allowing backgrounds. |

The fetched component pages expose Base UI / React Aria / Radix choices; that does not make them native Java components. Their web accessibility behavior is **not automatically inherited** by a visual recreation.

## Accessibility and acceptance checks

- Verify actual rendered contrast: at least 4.5:1 for normal text, 3:1 for large text and meaningful control boundaries/focus indicators. Decorative low-contrast separators must not be the only affordance; use the stronger interactive outline token for actionable boundaries.
- Test TalkBack reading order: title, metadata, player, selected tab, utterances. A timestamp action should announce e.g. “Play from 12 seconds, Speaker 1”; avoid duplicate icon announcements. Expose heading/selected/button semantics with the appropriate native APIs.
- Speak processing stage changes politely; never announce elapsed recording time every second. Provide textual Recording/Paused state and optional haptics, not just a red dot or moving waveform.
- Support 200% font scaling, long filenames, long translated labels, RTL layout, keyboard/D-pad focus, and reduced animation. Seek controls need accessible range values and non-drag adjustment paths.
- Validate empty, populated, denied-permission, canceled-picker, processing, error/retry, no-speech, one-speaker, unknown-speaker, multi-speaker, and hour-long audio cases. Include a small-screen/large-font check and confirm controls remain above system insets.
- This research inspected public page text, not a live native prototype; no screenshot comparison, screen-reader test, format-limit verification, transcription accuracy assessment, or backend contract validation was performed. Pinterest visual confirmation and asset/author license checks remain outstanding.
