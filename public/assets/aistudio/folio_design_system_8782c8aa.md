---
name: "Folio"
description: "Porcelain-white editorial design system for an all-format Android document viewer, editor, and book reader."
---

## Overview

Folio is an Android document viewer, editor, and digital book reader built for people who read, annotate, and edit across every file format on the go. The aesthetic is **Porcelain Editorial**: luminous white paper surfaces, generous breathing room, crisp hairline dividers, and a saturated deep-crimson primary paired with indigo accents. Rather than feeling like a utilitarian file manager, Folio treats books and documents as tactile, readable objects.

## Colors

Crisp porcelain white (`#FFFFFF`) and cool alabaster (`#FAFAFA`) form the canvas so book covers, typography, and file-type badges stand out with gallery-like clarity. Deep Editorial Crimson (`#9F1239`) anchors primary actions and active navigation, while Indigo (`#3730A3`) highlights secondary reading progress and smart-import accents.

- **Primary:** Deep Editorial Crimson (`#9F1239`) for primary CTAs, active bottom-tab indicators, and key reading actions.
- **Secondary:** Indigo (`#3730A3`) for reading progress bars, format filter highlights, and secondary interactive states.
- **Surfaces:** Pure white (`#FFFFFF`) cards on soft porcelain (`#FAFAFA`) background, stepped with cool-gray neutral containers (`#F4F4F6`, `#EBEBEF`).

```yaml
colors:
  accent: "#3730A3"
  success: "#15803D"
  warning: "#B45309"
  error: "#BA1A1A"
  light:
    primary: "#9F1239"
    on-primary: "#FFFFFF"
    primary-container: "#FFE4E9"
    on-primary-container: "#670020"
    secondary: "#3730A3"
    on-secondary: "#FFFFFF"
    secondary-container: "#E0E7FF"
    on-secondary-container: "#1E1B4B"
    tertiary: "#0F766E"
    on-tertiary: "#FFFFFF"
    background: "#FAFAFA"
    on-background: "#18181B"
    surface: "#FFFFFF"
    surface-container-lowest: "#FFFFFF"
    surface-container-low: "#F7F7F9"
    surface-container: "#F1F1F4"
    surface-container-high: "#E8E8ED"
    on-surface: "#18181B"
    on-surface-variant: "#52525B"
    outline: "#71717A"
    outline-variant: "#E4E4E7"
  dark:
    primary: "#FFB2BA"
    on-primary: "#670020"
    primary-container: "#9F1239"
    on-primary-container: "#FFE4E9"
    secondary: "#C3C0FF"
    on-secondary: "#1E1B4B"
    secondary-container: "#3730A3"
    on-secondary-container: "#E0E7FF"
    tertiary: "#5EEAD4"
    on-tertiary: "#003829"
    background: "#121215"
    on-background: "#F4F4F5"
    surface: "#18181B"
    surface-container-lowest: "#111114"
    surface-container-low: "#1F1F24"
    surface-container: "#27272D"
    surface-container-high: "#323239"
    on-surface: "#F4F4F5"
    on-surface-variant: "#A1A1AA"
    outline: "#71717A"
    outline-variant: "#2E2E36"
```

## Typography

Folio pairs **Playfair Display** for literary display titles and featured book headers with **Outfit** for clean, geometric Android UI and body copy, and **Space Mono** for crisp file-format badges (`PDF`, `EPUB`, `DOCX`, `XLSX`, `MD`) and page counts.

```yaml
typography:
  display-lg:
    fontFamily: "Playfair Display"
    fontSize: 36px
    fontWeight: 700
    lineHeight: 42px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Playfair Display"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Outfit"
    fontSize: 24px
    fontWeight: 600
    lineHeight: 30px
    letterSpacing: -0.25px
  headline-md:
    fontFamily: "Outfit"
    fontSize: 20px
    fontWeight: 600
    lineHeight: 26px
    letterSpacing: 0px
  title-md:
    fontFamily: "Outfit"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  title-sm:
    fontFamily: "Outfit"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0px
  body-md:
    fontFamily: "Outfit"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  body-sm:
    fontFamily: "Outfit"
    fontSize: 12px
    fontWeight: 400
    lineHeight: 16px
    letterSpacing: 0.1px
  label-lg:
    fontFamily: "Outfit"
    fontSize: 14px
    fontWeight: 500
    lineHeight: 20px
    letterSpacing: 0.1px
  label-sm:
    fontFamily: "Space Mono"
    fontSize: 12px
    fontWeight: 700
    lineHeight: 14px
    letterSpacing: 0.4px
```

## Layout & Spacing

Mobile-first Android layout (`390px` viewport) built on a single-column fluid grid with `16px` horizontal page margins and a strict `4px` base spacing step. Vertical rhythm alternates between `24px` section gaps and `12px` card gutters, leaving generous porcelain whitespace around featured book covers and recent document rows.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 12px
  gutter-lg: 16px
  gutter-xl: 24px
  section: 28px
  page-margin: 16px
```

## Elevation & Depth

Folio uses **tonal layering paired with crisp 1px hairline borders** (`outline-variant`) on pure white cards, plus a whisper-soft ambient shadow (`0 4px 16px rgba(24, 24, 27, 0.05)`) reserved exclusively for the floating import FAB and the sticky bottom navigation bar. Avoid heavy drop shadows on content cards.

## Shapes

**Pill & Pebble Surfaces**: Featured cards and book-reading containers use generous `24px` corners (`xl`), document rows use `16px` (`lg`), and filter chips, format pills, and action buttons use `9999px` (`full`) pill geometry. Book cover thumbnails keep a crisp `8px` (`DEFAULT`) corner radius to preserve their physical book silhouette.

```yaml
rounded:
  sm: 6px
  DEFAULT: 8px
  md: 12px
  lg: 16px
  xl: 24px
  full: 9999px
```

## Motion & Micro-interaction

Interactions feel immediate and paper-crisp. Tab switches and chip selections settle in `120ms`; sheets and floating action menus enter with a decelerating curve in `220ms`. Nothing loops or bounces.

```yaml
motion:
  state-change:
    duration: 120ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 220ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 150ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tone:** Calm, literary, and practical—never robotic or filled with cloud-storage jargon.
- **Capitalisation:** Sentence case for section headings and action labels; Title Case for book titles and file names.
- **Terminology:** Use "Books" for long-form reading, "Documents" for editable/viewable files, and explicit uppercase format tags (`PDF`, `EPUB`, `DOCX`, `XLSX`, `MD`).
- **Actions:** Verb-first labels (`Import File`, `Continue Reading`, `New Document`).

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Chip** → `@components/chip.html` — `chip-action`, `chip-input`, `chip-with-icon`
- **Tabs** → `@components/tabs.html` — `tabs-horizontal`, `tabs-with-icon`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`
