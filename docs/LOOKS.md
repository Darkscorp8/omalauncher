# Launcher looks

Keep the palette fixed when comparing the built-in looks. Open Appearance and
then the look editor. The preview uses the same navigation rows, buttons,
fields and menu components as the launcher. The switch in the preview only
changes the sample.

## Choosing a layout

The `ui.layout` setting in the look editor controls settings navigation.
Choose `list` for plain text, `tiles` for grouped shortcuts, `pixel` for a
console menu or `metro` for a large label alongside a square icon. With
`auto`, glass panels use circular icon wells, line groups use plain text,
card groups allow tiles and the remaining groups use classic rows.

- **Soft** groups related destinations, following the principle of visual
  grouping in [Google's design research](https://design.google/library/expressive-material-design-google-research).
  Theme and home screen get full rows so the current theme has room. Our
  choice for the four short appearance shortcuts is a centered two-by-two
  grid. The entire group switches to a list if the widest translated label
  cannot fit. Menus, details and unpaired items stay in lists. See
  [Android's common layouts](https://developer.android.com/design/ui/mobile/guides/layout-and-content/common-layouts) for the underlying distinction.
- **Pixel** takes the selection cue from [pixel art game menus](https://pixelart.school/learn/pixel-art-game-ui).
  A stepped frame and a solid cursor mark the focused or pressed row.
  A hollow cursor marks a destination. Icons, raised keys and menu edges
  share the pixel motif. System monospace keeps translated labels legible.
- **Glass** uses the separation of controls and content described in
  [Apple's Meet Liquid Glass](https://developer.apple.com/videos/play/wwdc2025/219/).
  The launcher samples a blurred wallpaper through a curved edge, tints the
  reading area and lights the point of contact. An opaque base isolates each
  panel from previous pages. Without an available wallpaper the tint and
  rim remain. Lower effect tiers and reduced motion skip refraction and
  touch lighting. This Android implementation does not sample live views or
  morph neighboring controls together.
- **Metro** takes its type hierarchy and flat layout from
  [Microsoft's Windows Phone design guide](https://learn.microsoft.com/en-us/archive/msdn-magazine/2011/december/windows-phone-how-to-translate-common-design-principles-to-the-windows-phone).
  A large heading anchors the page. Square accent tiles mark destinations
  and the accompanying labels can wrap. No surrounding cards or trailing
  arrows compete with those labels.
- **Minimal** applies [Nielsen Norman Group's guidance on visual competition](https://www.nngroup.com/articles/aesthetic-minimalist-design/).
  Text, separators and spacing carry the hierarchy. Navigation drops leading
  icons while retaining disclosure cues and descriptions.
- **Omarchy** preserves the launcher's original outlined groups, monospace
  text and bracket actions. Keep keyboard focus visible and allow a palette
  change independently of the layout, in the spirit of the
  [Omarchy manual](https://learn.omacom.io/books/2/pages/51) and its
  [theme system](https://learn.omacom.io/2/the-omarchy-manual/52/themes).

## Device checks

1. Compare all six looks with the same light and dark palettes. Try Russian
   at 320 dp and 400 dp, then increase system text size and try Arabic.
   Check that shortcuts switch as a group, labels stay readable and menu
   choices remain reachable by scrolling.
2. In Pixel move keyboard focus between rows and open a menu. Check that
   the current choice is distinct from a possible destination.
3. In Glass open two nested pages over a detailed wallpaper. The previous
   page's text must be invisible. Compare normal and reduced motion and
   repeat with a solid background.
4. Open search with the keyboard visible. Select a destination on the left,
   enter a multiword query and press Enter. Drag an app to the home screen
   and check that only its icon follows the finger.
