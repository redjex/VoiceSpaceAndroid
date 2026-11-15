# VoiceSpace logo

Use the user-supplied orbital mark, not a substitute illustration.

- Original: `design/assets/Logo.svg`.
- Transparent web SVG: `server/src/logo.svg` (black background rectangle removed).
- Native equivalent: `app/src/main/res/drawable/voice_mark.xml`.
- Keep original path geometry and white → `#3AA8FD` linear gradient.
- Shared Android drawable is used on login, onboarding and recordings headers.
- Android launcher uses a charcoal adaptive background, inset transparent foreground and an Android 13 themed-icon mask.
- Website uses the same SVG for its header, provider-confirmation animation and favicon.

The charcoal launcher tile is separate from the transparent logo itself; Android controls the final tile shape.
