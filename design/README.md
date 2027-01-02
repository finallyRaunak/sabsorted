# Design

Design source for SabSorted. The Compose code is built from what is in this folder.

## Stack

Plain HTML and CSS. No build step, no CSS framework, no JavaScript framework. A few lines of plain JavaScript are fine for switching theme and language in a mockup.

## Folders

| Path | Contents |
|------|----------|
| `icon/` | App icon: source SVG, adaptive foreground and background, monochrome layer |
| `tokens/tokens.css` | Every colour, type, shape, spacing and motion value, as CSS custom properties named by role, for light and dark |
| `mockups/components.html` | Every component in every state. The reference the app's Compose components are built from. |
| `mockups/components.css` | Styles for the components. `frame.css` styles only the page around the phones, and `demo.js` makes the mockups tappable. |
| `mockups/<screen>.html` | One file per designed screen, for example `thread-list.html` |
| `fonts/` | Font files and their licences |
| `handoff.md` | Notes for turning the mockups into Compose |

## Rules

- Mockups use only values from `tokens/tokens.css`. No one-off colours or sizes.
- A screen is assembled from components that exist in `components.html`. A new pattern goes into `components.html` first.
- The design must be buildable with Jetpack Compose and Material 3 components under a custom theme.
- Frame: 360 × 800 dp. Touch targets at least 48 dp.
- Every screen in light and dark. English and Hindi, and large text, for at least the main screens. Hindi runs taller and longer.
- Every state a screen can be in: empty, loading, error, and each dialog or sheet it opens.
- Only made-up messages, names, numbers and amounts.
- Interface icons from Lucide, as inline SVG. The SIM card is Lucide's outline with a simpler, solid chip, so that it stays clear at 16 dp.
- Fonts must be openly licensed, cover Latin and Devanagari, and be stored in `fonts/`, not loaded from the internet.
- Never colour alone to carry meaning. Respect reduced motion.

## In the app

- Values are in `app/src/main/kotlin/com/itoolverse/sabsorted/ui/theme`, components in `ui/components`. Change a value in `tokens.css` and in the theme together: a test compares them, and the fonts too.
- The debug build has a gallery with the sections of `components.html` in the same order, to compare the two side by side.
