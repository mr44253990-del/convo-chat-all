# Convo Glass — Design Language v7

One design language across Convo Chat. One token set, six themes, one set of
shared states. This doc is the contract; the code lives in
`app/src/main/java/com/ebchat/ui/ConvoGlass.kt` and `ui/theme/`.

## Tokens (`ConvoGlassTokens`, `ui/ConvoGlass.kt`)

| Token | Value |
|---|---|
| Corner radii | Small 12dp · Medium 18dp · Large 24dp |
| Spacing | XS 4dp · SM 8dp · MD 16dp · LG 24dp |
| Glass surface (light) | White @ 72% over the theme background |
| Glass surface (dark) | `#151824` @ 78% |
| Glass surface (AMOLED) | `#090A0F` @ 82% (near-black, OLED pixels stay off) |
| Glass border (light) | White @ 88% · (dark) White @ 13% |
| Accent | Aurora violet `#7C5CFC` (decorative / large text only — see Contrast) |
| Min touch target | 48dp for every interactive element |

Rules:

- Neutral surfaces always come from `MaterialTheme.colorScheme` or the glass
  tokens above. **No hardcoded white/black backgrounds for neutral UI.**
- `GlassCard` for frosted panels, `GlassButton` for actions (primary = theme
  primary, secondary = outlined). Never build a one-off card/button again.
- Shapes use the token radii (`PremiumShapes` in `theme/Theme.kt` already
  maps 12/16/22/28/32dp; prefer the Convo Glass tokens for new UI).

## The 6 themes (`ui/theme/Theme.kt`, `CURATED_THEMES`)

Exactly six themes are supported and shown in the picker, in this order:

1. **Aurora** (`"aurora"`, light) — violet flagship
2. **Midnight** (`"midnight"`, dark) — deep violet on near-black
3. **AMOLED Black** (`"amoled black"`, dark) — pure-black background
4. **Sakura** (`"sakura"`, dark) — soft pink on plum-black
5. **Ocean** (`"ocean"`, dark) — bright cyan on deep sea
6. **Forest** (`"forest"`, dark) — fresh green on deep moss

`CURATED_THEMES` (list of `CuratedTheme(key, displayName, isDark, description)`),
`CURATED_THEME_KEYS`, `isCuratedTheme(themeType)` and `themePreview(themeKey)`
live in `theme/Theme.kt`. `ThemePreview` is the preview-lab holder: a sample
incoming/outgoing chat bubble, a sample call tile and a sample profile row per
theme, so the picker can render a realistic preview without real user data.

**Legacy themes:** every other `themeType` branch in `MyApplicationTheme`
(~60 keys: chocolate, neon pulse, matrix, galaxy, …) still works — users who
already selected one keep it — but is hidden from the picker. Do not add new
theme keys, and do not surface a legacy key in any picker UI. Legacy aliases
kept working: `"amoled"` → AMOLED Black, `"sakura night"` → Sakura,
`"aurora light"` → Aurora.

**Chat backgrounds** (`ui/ChatThemes.kt`): `CURATED_THEMES` there mirrors the
six app themes; `CURATED_CHAT_THEMES` is the matching background specs
(AMOLED Black has no separate chat art and reuses Midnight's). The gallery
(`ChatThemeGallery`) shows curated themes first; all other backgrounds live
under a collapsed **"Legacy themes"** section. Admin photo backgrounds are not
themes and stay visible.

## Shared states (`ui/ConvoGlass.kt`)

- `LoadingSkeleton(rows = 5)` — pulsing shimmer rows. Use while a list or
  screen loads instead of a bare spinner, so layout does not jump.
- `EmptyState(icon, title, message, actionLabel?, onAction?)` — one look for
  every empty list (no chats, no calls, no results, no media).
- `ErrorState(reason, onRetry, title = "Something went wrong")` — a short
  human reason plus Retry. Pass plain language, never a raw exception or
  status code.

## Screen chrome (`ui/LiquidGlass.kt`)

Existing kit (`LiquidGlassBackground`, `liquidGlass`, `LiquidLogoTile`,
`LiquidWordmark`, `LiquidWaveform`) is unchanged. v7 adds three reusable
pieces — Home, chat, settings, profile and admin screens should use these
instead of drawing their own background/top bar:

- `GlassBackground(animated = true)` — dark themes get the animated
  liquid-glass canvas; light themes get a soft tinted gradient. Pass
  `animated = false` for reduced-motion / low-power callers.
- `FrostedTopBar(title, actions)` — translucent theme-surface header with a
  hairline border; title + trailing actions.
- `LiquidBackdrop(animated, content)` — the standard screen root:
  `GlassBackground` + content. One call replaces per-screen background code.

## Bengali typography (`ui/theme/Type.kt`)

- Bengali-first: `BengaliFontFamily` is the first family in every text style,
  with system sans-serif as the Latin fallback. Android resolves Bengali
  glyphs through the system **Noto Sans Bengali** font.
- **No bundled font file exists yet** (`res/font/` is empty). Do not reference
  `R.font.*` until a Noto Sans Bengali TTF is actually added; when it is,
  point `BengaliFontFamily` at the bundled font and keep the system fallback.
- Bengali glyphs are tall (matras above, conjuncts below), so line heights are
  generous — ~1.4–1.5x font size for body text, never below 1.35x anywhere —
  and `PlatformTextStyle(includeFontPadding = true)` stays on, so glyphs are
  not clipped at large system font scales.
- Styles: display / headline / title / body / label, all defined in
  `Typography` (unchanged name/signature, so existing callers keep working).

## Contrast (measured, WCAG AA — normal text 4.5:1, large text 3:1)

| Pair | Ratio | Verdict |
|---|---|---|
| Light body `#171823` on `#F8F9FF` | 16.78:1 | PASS |
| Dark body `#F2F1FA` on `#0C0E15` | 17.20:1 | PASS |
| AMOLED body `#F2F1FA` on `#090A0F` | 17.65:1 | PASS |
| Light secondary `Mist700 #555C70` on white | 6.66:1 | PASS |
| Dark secondary `#C8C9D5` on `#141720` | 10.89:1 | PASS |
| White on light primary `#6A45F5` | 5.55:1 | PASS |
| Dark primaries on dark (`#BEADFF`, `#FF9EC4`, `#83E6F2`, `#A7E3AE`, `#E3B9FF` on `#111218`) | 7.96–12.96:1 | PASS |

**Adjusted:** Aurora violet could not meet AA as a text/button colour —
`#7C5CFC` with white text is **4.38:1** and `#765BFF` is **4.46:1**, both just
under 4.5:1. `AuroraViolet` is therefore kept only for large text, icons and
decorative gradients. Buttons and normal-size primary text on light use
`AuroraPrimaryLight #6A45F5` (5.55:1) and `AuroraVioletText #5A32E8` (6.87:1).
`LightColors.primary` and the `"aurora light"` branch were changed to
`AuroraPrimaryLight` accordingly. No palette was left failing AA without an
adjustment.

## Splash & onboarding

- **Splash** (`ui/SplashScreen.kt`, signature unchanged): one animation,
  ~1.0s max — a single `Animatable` drives the logo fade/scale-in and the
  progress bar. No looping shimmer, no stage card, no rotating tips. The
  session/2FA `work` still runs when online (MainActivity's MFA gate needs
  its result). **Offline:** the network check is skipped and the splash shows
  **"Offline — opening with saved chats"** instead of hanging on a spinner.
- **Onboarding** (`ui/OnboardingScreen.kt`, signature unchanged): 3 pages —
  Chat, Calls, Privacy. **Skip is always visible**, including on the last page.

## Accessibility rules

- 48dp minimum touch targets (`ConvoGlassTokens.MinTouchTarget`); `GlassButton`
  enforces this.
- Body text meets WCAG AA 4.5:1 in all six themes (table above); never put
  normal-size text in `AuroraViolet #7C5CFC` on a light background — use
  `AuroraVioletText`.
- TalkBack: every icon-only control needs a `contentDescription`; `GlassButton`
  sets its label as the description, and `ErrorState`'s Retry announces its
  reason. Decorative icons use `contentDescription = null`.
- Reduced motion: `GlassBackground(animated = false)` / `LiquidBackdrop`
  render a static gradient; the splash is a single gentle ~1s fade, and the
  skeleton is a slow alpha pulse, not a fast sweep.
- Bengali text must use the `Typography` styles (generous line heights) — do
  not set a custom tight `lineHeight` on Bengali strings.

## Adoption steps (for the coordinator — not done here)

Screens were deliberately **not** edited in this pass. To adopt Convo Glass
screen by screen:

1. Wrap each screen root in `LiquidBackdrop` (or `GlassBackground` + content).
2. Replace each screen's top bar with `FrostedTopBar`.
3. Replace ad-hoc cards/buttons with `GlassCard` / `GlassButton`, and ad-hoc
   empty/loading/error views with `EmptyState` / `LoadingSkeleton` /
   `ErrorState`.
4. Point the app-theme picker (currently a hardcoded preview list in
   `HomeScreen.kt`) at `theme.CURATED_THEMES` + `themePreview()`; point the
   chat-background picker at `ChatThemes.CURATED_THEMES` (already done in
   `ChatThemeGallery`).
5. Verify on a real device: each of the 6 themes, light/dark glass, Bengali
   text at the largest font scale, TalkBack traversal, and the offline splash.

## Wiring status — 2026-11-29

Done (commits `0bbca54`, `0d05060`, `f91553d`): the app-theme picker shows
exactly the 6 `CURATED_THEMES` with `themePreview()` display names and tile
colours from the matching `MyApplicationTheme` schemes (the unqualified name
first resolved to `ChatThemes.kt`'s same-named `List<String>` — now fully
qualified as `com.ebchat.ui.theme.CURATED_THEMES`); Smart settings cards use
`GlassCard`, Storage buttons use `GlassButton`, the empty chat list uses
`EmptyState`. Deliberately NOT done: wrapping screen roots in
`LiquidBackdrop` and replacing top bars with `FrostedTopBar` — those need
per-screen layout rework and real-device checking. CI green on the wiring
commits; NOT tested on a real phone (step 5 above still open).
