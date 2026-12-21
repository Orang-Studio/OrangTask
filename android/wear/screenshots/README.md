# Wear OS visual verification

Captured on a circular Wear OS 5 / Android 14 (API 34) x86_64 emulator.
The display is 384 × 384 pixels: 320 dpi gives a 192 dp watch; a temporary
270 dpi override gives approximately 228 dp. Density and font scale were
restored after verification.

`auth-small-round.png` and `pairing-*.png` show the phone-only pairing
screen from the real application. The watch waits for the phone and has
no password, email-code, magic-link or PIN form. The initial state, Retry action
and rotary scrolling were exercised at 192 dp, font scale 1.3 and approximately
228 dp. The application remained resumed and its process log contained no
fatal exception, missing-class or initializer errors. The emulator was not
paired with an authenticated phone; these captures verify the waiting UI,
not successful background authentication delivery.

Task, detail and menu screenshots use the debug-only `WearPreviewActivity`,
which renders the production `WearTheme`, `WearPage`, `WearAction` and
`WearTaskRow` with local sample data. Completing or adding a fixture task
changes memory only. No account was signed in, no authentication form was
submitted, and no server account/task data was written.

| Captures | What was checked |
| --- | --- |
| `auth-small-round.png` | Current phone-only waiting screen at 192 dp |
| `pairing-actions-small-round.png` | Retry and Open phone app actions reachable by rotary scrolling |
| `pairing-font-1.3-small-round.png`, `pairing-font-1.3-actions-small-round.png` | Current waiting screen and actions at font scale 1.3 |
| `pairing-large-round-228dp.png` | Current waiting screen at approximately 228 dp |
| `auth-release-small-round.png` | Signed, minified release startup with phone-only pairing at 192 dp |
| `tasks-top-small-round.png`, `tasks-rotary-small-round.png` | Initial list, long titles, priority, crown scrolling and clock scrolling away |
| `tasks-completed-small-round.png` | Touch checkbox completion using the production split task row |
| `task-details-small-round.png`, `task-details-bottom-small-round.png` | Title ellipsis, detail navigation and the final Back action remaining reachable |
| `tasks-font-1.3-small-round.png`, `task-details-font-1.3-small-round.png` | Task and detail controls at font scale 1.3 |
| `menu-small-round.png` | Watch navigation actions at 192 dp |
| `menu-large-round-228dp.png`, `tasks-large-round-228dp.png` | Larger round layout using the density override |

Build/install the debug APK, then launch the fixture explicitly:

```bash
adb -s emulator-5554 shell am start \
  -n lt.oranges.orangtask.debug/lt.oranges.orangtask.wear.WearPreviewActivity \
  --es screen tasks
```

`screen` accepts `tasks`, `details` or `menu`. This activity has no launcher
entry and is excluded from release builds. Real rotary events were injected
with `adb shell input rotaryencoder scroll --axis SCROLL,-3`; touch swipes,
the checkbox and task title were also exercised. Every final capture was
visually inspected. These checks cover presentation and local interactions;
they do not establish authenticated server behavior or notification delivery.

The final signed watch release APK was installed and its real `MainActivity`
launched. It remained resumed with the phone pairing screen visible, with no
fatal exception, missing-class or initializer errors. The matching signed
phone release was also installed on an isolated Android 15 / API 35 Pixel 2
emulator: its real login screen remained resumed without startup errors.
Both APK signatures were verified and use the same signing certificate.
These are release startup smoke checks; successful background authentication
still needs a paired phone and a live test account.

The final verification also passed 43 shared phone/session unit tests, 5 watch
unit tests, and watch lint with the existing shared-resource baseline. Backend
companion-session integration tests passed separately (27 tests).
