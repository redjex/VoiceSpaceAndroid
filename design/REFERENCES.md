# VoiceSpace · reference-led design pass

## Sources actually consulted

- [Linear signup, Screenrove](https://screenrove.com/login-pages/linear-signup). Viewed `references/linear-signup.jpg`: compact brand and provider group, ample surrounding whitespace, no enclosing card. Borrow composition restraint, not the purple palette, extra auth methods or legal copy.
- [Notion Android welcome, Mobbin](https://mobbin.com/explore/screens/cb375f32-d9ec-4d70-b410-09557f578fbe). Viewed the public social preview in `references/notion-welcome.png`: direct provider choices, shared widths and restrained hierarchy. No attempt to bypass gallery sign-in. This is a historical reference, not a claim about Notion's current app.
- [Linear mobile welcome, Mobbin](https://mobbin.com/explore/screens/2853f9ac-f8e7-4971-beda-5e641ccff6c4): public description used for discovery only; no full screen inspection claimed.
- [Pinterest onboarding, Page Flows](https://pageflows.com/post/ios/onboarding/pinterest/): discovery reference, not a pixel-copy source. Actual product flows preferred over speculative Pinterest concepts.
- [Google sign-in branding](https://developers.google.com/identity/branding-guidelines): official asset, provider label, logo proportions, neutral surface. Google logo from `https://developers.google.com/static/identity/images/g-logo.png`.
- [Telegram official logos](https://telegram.org/tour/screenshots): official logo archive, `Logo.png`, used without redrawing the plane. Source archive retained under `assets/` for attribution.

Reference screenshots are research material only. They are not bundled into the Android application.

## Design decisions

- Preserve the user's #1D1D1D, #3AA8FD palette and aurora lift. Latest user steering requests a larger, more dynamic treatment: it now occupies approximately the lower half with higher, brighter folds and a 60-second cycle, while control surfaces stay opaque and readable.
- Only VoiceSpace and two provider choices. No slogan, email fields, glass card, badge, feature list, fake legal links or ornamental arrows.
- Brand above; authentication lower in the reachable area. 28dp side margins, max 360dp action width, 12dp vertical separation, minimum 56dp action height.
- Shared label centering and a fixed start icon column. Native Button semantics, visible focus ring, no forced single-line text, scalable button height.
- Visible Android system navigation and safe-area insets. No immersive-mode trap on an authentication screen.
- Pause animation at Activity onPause, honor disabled animations, limit idle redraws to about 30fps, shade only the lower 52% of the screen. Reuse wave terms and use rational light falloffs instead of repeated powers/exponentials.

## Independent review

Two agents were asked for reference research and a read-only audit. Findings incorporated: replace hand-drawn provider marks, test large fonts and narrow screens, restore navigation affordances, use proper button roles, reduce full-screen shader work, align controls, and avoid increasing decorative content.

## Anti-slop acceptance checks

1. Exactly two primary choices, no invented product promises or filler copy.
2. Official provider marks, no approximate logos.
3. Same outer edges and icon columns, consistent spacing.
4. Text remains readable at narrow widths and 200% font scaling.
5. Aurora remains below the brand and secondary to controls; no particles, neon borders or random blobs.
6. No simulated successful login: provider buttons explicitly disclose missing auth configuration.
7. Verify actual screenshots, Android lint, on-device UI checks, and frame timings; do not equate emulator profiling with real-device performance certification.
