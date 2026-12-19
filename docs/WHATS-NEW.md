# What's New screen

Asked for by Mike on 19 December 2026: "a What's New pop-up that appears after a user updates, so when they open Pocket
XR after it updates they know what was added".

## When it opens

- **After an update, once.** The trackpad decides as it opens on the phone's main screen (`WhatsNewActivity.offer`,
  core's `WhatsNew.decide`). It lists every release since the last one whose notes were seen, newest first, up to three.
- **Never on a new install.** A new install remembers its version quietly; the tour does the welcoming.
- **Never over something else.** Not on the cover screen, not over a trackpad that opened by itself (glasses plugged in),
  not when Settings opened the trackpad for its Menu or the glasses check, and not when the tour is shown or offered.
  In those cases nothing is remembered, so it waits for the next ordinary open.
- **A copy from before this screen existed** counts as an update when Android's update time is later than its install
  time, or the trackpad had already run. It then sees the newest releases in the catalogue.
- Going back to an older version shows nothing. A release with no entry shows nothing and is remembered.
- Settings ("What's new", under the tour) and the trackpad's Menu (under Help and more) open it at any time.

## Adding a release

1. Add a `Release` at the top of `WhatsNew.RELEASES` in core, with one `Note` per change people would notice:
   a `Topic`, its `Kind` (New, Better, Fixed) and `Tried` (on glasses, or not yet). Set `headline` to the topic that
   should get the big card and the picture; without one the newest note leads.
2. Add three strings per topic to `values/whats_new_strings.xml`: `whats_new_<topic>_title`, `_body` and `_tried`.
   Keep them short: a title, one or two sentences, and how it was tried (device and glasses, or "Not tried yet").
3. Add the topic to `words()` in `ui/whatsnew/WhatsNewScreen.kt`.
4. Translate the three strings into every `values-*/whats_new_strings.xml` (`WhatsNewTranslationsTest` checks).
5. Run `WhatsNewShotsTest` and look at `app/build/outputs/whats-new-shots`.

Say only what was observed, as the changelog does: "Tried on ..." only when it ran on real glasses.

## Look

"Light on glass" (docs/VISUAL-DIRECTION.md), like the tour: the dark page with a faint pool of the accent, a picture of
the headline (for the anchor button: XREAL glasses from their right side as XREAL's guides draw them, a fingertip
pressing the orange X button under the right arm just behind the hinge, a ring of light, and the windows holding still), the headline as a glass card, then a row per change with its sign (spark, rising arrow, tick),
its label and version, and how it was tried (a small pair of glasses in the accent when tried on glasses, a hollow ring
when not). Everything rises in one after another; with "Remove animations" on, the screen is a still.
