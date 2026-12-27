# Desktop acceptance and performance

Date: 27 December 2026. JDK 21.0.13.1 Debian, x86-64 virtual Linux environment,
Intel Xeon Platinum 8573C, 9 exposed CPUs, approximately 9.7 GiB RAM.
Display: Xvfb 1440×900×24, Java non-headless, no physical monitor or audio device.

The tested candidate included Roni's previous commit `8e9cd2899e109a260ace1a8d2774f49f496cc8a5`
plus the UI changes (initial source tree `99c0d5b55b111de73ac55dc0b4150eb0fb2b578d`).
Full run: 2,100 executed, 2,080 passed, 20 failed, zero skipped/aborted (648.588 seconds).

| Check | Observed result | Status |
| --- | --- | --- |
| PR-01 DiceDisplayPerformanceTest | 100/100 within 1s, p95 657.92 ms | PASS |
| PR-01 DiceLegalMovePerformanceTest | 100/100 within 1s, p95 666.16 ms; same-game test passed | PASS |
| PR-02 BoardDisplayPerformanceTest | 100/100 within 1s, p95 16.174 ms | PASS |
| PR-02 controller integration | 100/100 within 1s, p95 11.889 ms | PASS |
| PR-03 HistoryDisplayPerformanceTest | 1,000 rows in 53.62 ms | PASS |
| MainBonusIntegrationTest / MainExitGuardTest | 5/5 and 9/9 | PASS |
| Previously headless-only cases | Executed with a virtual display; full run had zero skips/aborts | See regression notes |

Two controller failures came from an icon-only label with null text; eighteen
landing-error checks failed because the new setup error color did not satisfy the
existing UI contract. Corrections preserve non-null label text and the existing
setup error color. No tests or thresholds were relaxed.

Final source tree `463fabf93b8b4927163161a6eae4fbcb1d01843a`,
test tree `ffcbca886222e839a679f2ea31ded2687d7df187`.
Focused non-headless rerun of GameControllerBonusTest, LandingEventsSystemTest,
LandingEventsAdditionalSystemTest, GameSetupViewTest, GameViewSnapshotTest and
UiThemeTest: 94/94 passed, zero failures (6.843 seconds).
All 20 original failing cases are covered by this rerun. The entire suite and
the performance measurements were not repeated after these two small corrections.

Before/after desktop views were captured at 1280×720 and 1024×768 for entry,
setup, profile and representative synthetic roster/podium states. Both default and
200% profiles were examined on profile and game presentation. Long ranking text
may require panel scrolling; final physical-display review and complete keyboard,
screen-reader and audio acceptance remain BLOCKED.
