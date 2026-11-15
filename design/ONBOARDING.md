# Onboarding references and assets

> Historical design notes. The November 2026 workspace redesign preserves these
> screens and source assets. Local transcription is now implemented as documented
> in `../README.md`; statements below describing it as planned reflect the earlier
> onboarding revision, not the current engine status.

## Bottom-anchored layout correction

Actually downloaded and inspected three additional public Pinterest previews:

- [Fashion Store onboarding / Kabir Anifowose](https://www.pinterest.com/pin/onboarding-screens-for-a-fashion-store-app--81416705758687526/), `references/pinterest-fashion-onboarding.jpg`: chosen structural reference. A large image occupies the upper area; left-aligned copy sits below; back/progress/next share a bottom-anchored row. Borrowed the zoning, not the product images, palette or rounded device-card shape.
- [Habit Tracker / Selen Yılmaz](https://www.pinterest.com/pin/504403227039667703/), `references/pinterest-habit-onboarding.jpg`: illustration plus lower text/actions; not copying the pill button or centered typography.
- [Flip onboarding concept](https://www.pinterest.com/pin/520939881893625399/), `references/pinterest-flip-onboarding.jpg`: inspected preview is a phone-number entry, so it is not used as an illustration-onboarding layout reference.

Current implementation anchors the borderless navigation at the bottom safe area. A weighted image stage absorbs additional height *above* the lower copy block, with a minimum stage height to preserve scrolling at large fonts. Copy has a 64dp minimum body region for stable normal-size title placement. There is no expandable spacer below the controls, and no full-width CTA plate.

Previous compact revision removed the outlined/full-width CTA entirely but centered the whole group, leaving unused space below. Superseded by the bottom-anchored layout above. Native button hit areas remain at least 52dp and the content scrolls at large font scales.

Viewed the public Pinterest preview for [3D Onboarding Screens / ARKI Studio](https://www.pinterest.com/pin/onboarding-screens-with-3d-animations--653584964671884185/), saved as `references/pinterest-3d-onboarding.jpg`. Observable structure: one large floating 3D subject, generous negative space, short centered heading, a pagination row, skip and forward actions. Used this composition, not its artwork or exact styling.

## Current artwork: dark studio renders

Latest anti-template pass: removed all-caps benefit tags, marketing slogans, centered body text, gold color accents and object halos. Render materials are displayed in monochrome (a view color filter, source files unchanged). Body copy uses Matter Regular, headings Medium, aligned to a shared left edge. The intro aurora is reduced to 16% opacity; login retains its previous brighter treatment. A stable full-width CTA and small segmented progress replace the changing button widths and dot/pill treatment. Claims remain explicit about what is in development.

User rejected the original Fluent Emoji illustrations as too emoji-like and requested black banner-style 3D objects. Replaced all three active illustrations with matching graphite/gold Blender renders from **3dicons**, by Vijay Verma (@realvjy). These are downloaded original images, not locally recolored emoji or generated substitutes.

- Project and license: https://github.com/realvjy/3dicons (CC0), https://3dicons.co
- Lock: https://3dicons.sgp1.cdn.digitaloceanspaces.com/v1/dynamic/premium/lock-dynamic-premium.png
- Gift: https://3dicons.sgp1.cdn.digitaloceanspaces.com/v1/dynamic/premium/gift-dynamic-premium.png
- Computer: https://3dicons.sgp1.cdn.digitaloceanspaces.com/v1/dynamic/premium/computer-dynamic-premium.png

Transparent PNG renders are used deliberately: true modeled surfaces, perspective, studio highlights and cast shading; they are not SVG paths. Source files retained in `design/assets/*-premium.png`. CC0 text bundled under `app/src/main/assets/licenses/3dicons-CC0.txt`.

## Superseded initial artwork

Initially downloaded transparent PNG 3D assets from Microsoft's Fluent Emoji repository:

- https://github.com/microsoft/fluentui-emoji/blob/main/assets/Shield/3D/shield_3d.png
- https://github.com/microsoft/fluentui-emoji/blob/main/assets/Wrapped%20gift/3D/wrapped_gift_3d.png
- https://github.com/microsoft/fluentui-emoji/blob/main/assets/Laptop/3D/laptop_3d.png

Copyright Microsoft Corporation, MIT License. Full license retained in `assets/fluent-emoji-LICENSE.txt` and bundled with the app under `assets/licenses/`.

Three skippable pages before login, shown once; saved current page on recreation. Native buttons, scrollable large-font content, reduced-motion-aware transitions, safe system insets. Charcoal, Matter headings, icy blue accents and the existing aurora are preserved. No card stack, particles, faux ratings or claims of certification.

Copy is deliberately honest: local voice processing and non-Android platforms are plans, not implemented capabilities. The current project only has Android and server-based account login. No payment-card information is collected. Revise promises once the actual processing engine and other clients exist.
