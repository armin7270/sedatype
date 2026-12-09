---
name: SedaType
colors:
  surface: '#06122f'
  surface-dim: '#06122f'
  surface-bright: '#2d3857'
  surface-container-lowest: '#020c29'
  surface-container-low: '#0f1a37'
  surface-container: '#131e3c'
  surface-container-high: '#1e2947'
  surface-container-highest: '#293452'
  on-surface: '#dae1ff'
  on-surface-variant: '#bfc7d4'
  inverse-surface: '#dae1ff'
  inverse-on-surface: '#252f4d'
  outline: '#89919d'
  outline-variant: '#404752'
  surface-tint: '#9ecaff'
  primary: '#9ecaff'
  on-primary: '#003258'
  primary-container: '#2196f3'
  on-primary-container: '#002c4f'
  inverse-primary: '#0061a4'
  secondary: '#cdbdff'
  on-secondary: '#370095'
  secondary-container: '#5203d5'
  on-secondary-container: '#c0acff'
  tertiary: '#01daf3'
  on-tertiary: '#00363d'
  tertiary-container: '#00a1b4'
  on-tertiary-container: '#003037'
  error: '#ffb4ab'
  on-error: '#690005'
  error-container: '#93000a'
  on-error-container: '#ffdad6'
  primary-fixed: '#d1e4ff'
  primary-fixed-dim: '#9ecaff'
  on-primary-fixed: '#001d36'
  on-primary-fixed-variant: '#00497d'
  secondary-fixed: '#e8deff'
  secondary-fixed-dim: '#cdbdff'
  on-secondary-fixed: '#20005f'
  on-secondary-fixed-variant: '#4f00d0'
  tertiary-fixed: '#9cefff'
  tertiary-fixed-dim: '#01daf3'
  on-tertiary-fixed: '#001f24'
  on-tertiary-fixed-variant: '#004f58'
  background: '#06122f'
  on-background: '#dae1ff'
  surface-variant: '#293452'
typography:
  display-lg:
    fontFamily: Rubik
    fontSize: 32px
    fontWeight: '700'
    lineHeight: 42px
    letterSpacing: -0.01em
  headline-lg:
    fontFamily: Rubik
    fontSize: 24px
    fontWeight: '600'
    lineHeight: 34px
  headline-md:
    fontFamily: Rubik
    fontSize: 20px
    fontWeight: '600'
    lineHeight: 28px
  title-lg:
    fontFamily: Rubik
    fontSize: 18px
    fontWeight: '500'
    lineHeight: 26px
  title-md:
    fontFamily: Rubik
    fontSize: 16px
    fontWeight: '500'
    lineHeight: 24px
  body-lg:
    fontFamily: Rubik
    fontSize: 16px
    fontWeight: '400'
    lineHeight: 26px
  body-md:
    fontFamily: Rubik
    fontSize: 14px
    fontWeight: '400'
    lineHeight: 22px
  label-lg:
    fontFamily: Rubik
    fontSize: 14px
    fontWeight: '500'
    lineHeight: 20px
  label-md:
    fontFamily: Rubik
    fontSize: 12px
    fontWeight: '500'
    lineHeight: 16px
  label-sm:
    fontFamily: Rubik
    fontSize: 11px
    fontWeight: '500'
    lineHeight: 14px
rounded:
  sm: 0.5rem
  DEFAULT: 1rem
  md: 1.5rem
  lg: 2rem
  xl: 3rem
  full: 9999px
spacing:
  gutter: 0.75rem
  margin: 1.25rem
  space-xs: 0.25rem
  space-sm: 0.5rem
  space-md: 1rem
  space-lg: 1.5rem
  space-xl: 2rem
---

## Brand & Style

SedaType is an offline Persian (Farsi) voice-typing Android app and keyboard built for speed, privacy, and effortless daily communication. The interface must feel weightless, responsive, and deeply trustworthy—evoking the calm precision of a native system tool combined with the tactile delight of a modern instrument.

The design system fuses **Apple Liquid Glass** with **Google Material 3**:
- **Liquid Glass:** Translucent frosted-glass panels with subtle backdrop blur, specular top-edge highlights, and soft luminous borders that catch light as surfaces layer.
- **Material 3:** Clear tonal hierarchy, generous touch targets, pill-shaped interactive controls, and fluid, physics-driven motion.
- **RTL-First Architecture:** Every layout, icon directional cue, and spacing rhythm is engineered natively for right-to-left Persian script, ensuring natural reading flow and thumb ergonomics on Android devices.

## Colors

The palette is anchored in a deep navy canvas (`#06122F`) that makes translucent glass surfaces and luminous accents feel crisp and high-contrast without harshness.

- **Primary (`#2196F3`):** Brand blue used for primary actions, active microphone states, and key interactive highlights.
- **Secondary (`#5203D5`):** Deep violet accent used for voice-processing gradients, secondary emphasis, and ambient glow behind active glass panels.
- **Tertiary (`#00DAF3`):** Electric cyan reserved for live audio waveform peaks, real-time transcription indicators, and specular edge highlights.
- **Neutral (`#06122F`):** Deep navy base for the dark-mode canvas, paired with semi-transparent white-tinted glass layers (`rgba(255, 255, 255, 0.08)` to `0.16`) for elevated surfaces.

### Light Theme Variant
For daytime or system-light environments, the design system supports a **crisp white-glass** variant: a cool off-white canvas (`#F4F7FC`) with frosted white-glass panels (`rgba(255, 255, 255, 0.72)`), subtle navy-tinted shadows, and the same `#2196F3` / `#5203D5` / `#00DAF3` accents tuned for accessible contrast on light backgrounds.

## Typography

**Rubik** is used across all typographic roles for its rounded geometric warmth, clean legibility at small keyboard keycap sizes, and native support for both Persian (Farsi) and Latin scripts.

- **RTL & Persian Script:** Line heights are generously proportioned (1.4x–1.6x for body text) to accommodate Persian ascenders, descenders, and diacritics without clipping.
- **Alignment:** Text defaults to right-aligned (`start`) in RTL contexts, with numeric counters and Latin technical strings isolated cleanly.
- **Hierarchy:** Weight contrast (`400` Regular, `500` Medium, `600` SemiBold, `700` Bold) replaces heavy color shifts, keeping the glassmorphic interface calm and scannable.

## Layout & Spacing

The layout uses a **fluid 4-column mobile grid** (expanding to 8 columns on tablets/foldables) with `0.75rem` (12px) gutters and `1.25rem` (20px) outer margins.

- **Breathing Room:** Glassmorphic cards and keyboard panels rely on generous internal padding (`space-md` to `space-lg`) so translucent layers never feel cramped.
- **Keyboard Surface:** Inside the Android IME (keyboard) view, keycaps and action bars use tighter `space-xs` (4px) and `space-sm` (8px) gaps to maximize tap targets while preserving distinct visual separation.
- **RTL Mirroring:** All horizontal margins, paddings, and grid flows mirror automatically for RTL layouts.

## Elevation & Depth

Depth is achieved through **layered Liquid Glass translucency** rather than heavy drop shadows:

- **Backdrop Blur:** Elevated panels use a `16px`–`24px` backdrop blur over the `#06122F` canvas (or `#F4F7FC` in light mode).
- **Specular Highlights:** Top and leading edges of glass surfaces carry a subtle `1px` inner highlight (`rgba(255, 255, 255, 0.22)` in dark mode, `rgba(255, 255, 255, 0.8)` in light mode) to simulate refracted light.
- **Ambient Glow:** Active voice-recording states emit a soft, diffused radial glow tinted with `#2196F3` and `#00DAF3` at low opacity (`0.18`–`0.28`), signaling live audio capture without harsh borders.

## Shapes

The shape language is **Pill-shaped (`3`)**, pairing fully rounded pill and circular controls with softly rounded glass containers:

- **Buttons & Chips:** Full pill radius (`9999px`) for primary actions, mode toggles, and suggestion chips; perfect circles for the central microphone trigger and quick-action icons.
- **Cards & Keyboard Panels:** Large, friendly corner radii (`1.5rem`–`2rem`) that echo Material 3's expressive container geometry and soften the frosted-glass edges.

## Components

- **Buttons:** Primary actions use pill-shaped `#2196F3` fills with a subtle top specular highlight and gentle scale-down (`0.96`) on press. Secondary actions use frosted-glass pills with `1px` luminous borders.
- **Microphone Trigger (Hero Component):** A large circular button (`64px`–`72px`) with a `#2196F3` to `#5203D5` gradient, surrounded by an animated `#00DAF3` pulsing ring during active offline voice recognition.
- **Chips:** Pill-shaped translucent chips (`space-sm` horizontal padding) for quick language/dialect switches, punctuation shortcuts, and recent voice-command suggestions.
- **Input Fields & Transcript Area:** Frosted-glass containers with `1rem`–`1.5rem` radius, subtle inner-edge highlights, and `#00DAF3` cursor/selection accents.
- **Cards & Lists:** Stacked glass panels with `space-md` internal padding and `space-sm` vertical gaps; list items use full-width touch targets (`48px` minimum height) with RTL-aligned leading icons and trailing toggles.
- **Checkboxes, Radios & Switches:** Material 3-inspired pill switches and rounded checkboxes with `#2196F3` active fills and smooth spring transitions.
- **Keyboard Surface (IME):** A floating or docked frosted-glass tray with softly rounded keycaps, clear `#00DAF3` / `#2196F3` active key feedback, and a dedicated top toolbar for voice-typing, backspace, and keyboard switching.