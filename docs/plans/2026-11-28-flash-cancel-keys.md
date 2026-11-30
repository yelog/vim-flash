# Flash cancellation keys implementation plan

**Goal:** Pressing plain Esc or Backspace once in the active Flash editor cancels the session without executing a Vim command or changing the selection.

**Architecture:** Intercept the two key presses in the IntelliJ event queue before keymap dispatch. Install the dispatcher for the session only. Keep the editor actions as a fallback for explicitly mapped shortcuts, delegate other editors to their original handlers, and leave Enter confirmation independent.

**Tech stack:** Kotlin, IntelliJ Platform 231+, IdeaVim, `BasePlatformTestCase`.

## Implementation and validation

1. In `SearchSessionTest.kt`, dispatch key events through `IdeEventQueue` with a competing dispatcher. Check that cancellation consumes the press, preserves the caret and selection, clears the canvas, and restores the typed handler. Check that other focus owners, modified keys, and events after cancellation pass through.
2. In `JumpHandler.kt`, register the scoped dispatcher in `start()` and remove it in `stop()`. The Swing focus manager alone runs after IntelliJ has already dispatched IdeaVim shortcuts. Keep existing Enter arming and cleanup behavior.
3. Run `./gradlew test --tests '*SearchSessionTest'`, then `./gradlew test buildPlugin verifyPlugin`.
4. In the isolated macOS IDEA `IU-263.7307.353` + IdeaVim `2.49.1` instance, replace only Flash with the built ZIP. From Normal and Visual, start search both by Vim mapping and IDE Keymap. Test Esc and Backspace immediately and after a query with multiple matches. In Visual the first key must preserve the selection; in all cases it must leave the document and caret unchanged. Confirm ordinary Vim handling resumes after Flash exits.

## Results

- `./gradlew --offline test buildPlugin verifyPlugin`: 29 tests passed, including three new regressions for keyboard dispatch, focus/modifier filtering, and delegation/cleanup when the active editor closes.
- On the macOS reproduction build, all 24 native cancellation trials and all 8 editor-action controls passed. Caret, text, and Visual selection were preserved. After cancellation, the next Esc exited Visual, Backspace moved left, and Esc cancelled ordinary `/` search normally.
- The reporter's Arch Linux/KDE Wayland session was not tested.
