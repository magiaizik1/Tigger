# Desktop acceptance and performance

## A3 acceptance verification — provisional record

Evidence date: 27 December 2026 (Asia/Jerusalem).
Candidate: the supplied `tigger7(20261227-180748).zip` plus the five
Web source/test files fetched from merged PR #108 at main
`3aa7772be771ef26a485208bd4eaf778d34b4c4d`. At inspection, PR #111
(README only) was still open. The archive predates the PR #108 merge;
the complete candidate tree was not independently verified byte-for-byte
against a fresh checkout of main.

Candidate source SHA-256: `377ed5be72f800a75aefaca862f2aad6eb6d40d04577e3efe3692a384f5a67e9`.
Candidate test SHA-256: `bf07c01445abd8ffd397c73883022cf34e31e8369f1918c1c3f963c935229a67`.
These are reproducibility identifiers for the local candidate, not Git tree IDs.
They digest the sorted project-relative paths (UTF-8, NUL separator) and
binary SHA-256 of each file in the respective directory.

Environment: Debian GNU/Linux 13 (x86-64), OpenJDK 21.0.13.1,
AMD EPYC 9V74, 9 logical CPUs exposed, 9.7 GiB RAM. Node 24.24.0.
The JDK compiler module is available, but the javac launcher and release
signature would not support `--release 21` in this runtime; fresh compilation
therefore used the Java 21 compiler with `-source 21 -target 21`.
An attempt to start a virtual X11 server failed because local display socket
creation was not permitted; no graphical or physical display was available.

| Check | Observed result | Status |
| --- | --- | --- |
| Fresh Java production/test compile | Exit 0 | PASS |
| Focused A1/A2 JUnit | 43 found, 43 started, 43 passed; 0 failed/aborted/skipped (13.799 s) | PASS scoped |
| Full Java JUnit | Full headless JUnit scan was stopped before a completed summary; no full-suite PASS is claimed. The required graphical suite remains pending. | NOT FINAL |
| PR-01 dice display and legal-move availability | Not measured with a graphical display on this candidate | BLOCKED |
| PR-02 legal movement display and controller integration | Not measured with a graphical display on this candidate | BLOCKED |
| PR-03 history display (1,000 records) | Not measured with a graphical display on this candidate | BLOCKED |
| Candidate JAR | 23 production resource files verified; WebLauncher started in path with spaces | PASS scoped |
| Desktop JAR launch and manual presentation | Not exercised on two physical computers | BLOCKED |

From the candidate project root, the actual compiler and test commands
(the absolute local JUnit path is represented below as JUNIT):

```sh
find src Test -name '*.java' -print > sources.txt
java -m jdk.compiler/com.sun.tools.javac.Main -source 21 -target 21   -encoding UTF-8 -cp "lib/*:$JUNIT" -d build @sources.txt
# Copy all non-Java production resources from src into matching build paths.
java -Djava.awt.headless=true -cp "build:lib/*:$JUNIT"   org.junit.platform.console.ConsoleLauncher execute   --scan-class-path=build --details=summary
node --test Test/Web/*.test.mjs
```

The final desktop run must be performed in Eclipse using Java 21 and a
graphical desktop: right-click the entire Test source folder, then Run As >
JUnit Test. Record found/started/passed/failed/aborted/skipped, elapsed time,
OS, hardware, date and final commit SHA. A passing headless run is not a
substitute for the graphical run.

Run these classes with a visible desktop and record the actual measured
figures (do not reuse historical numbers):

- `DiceDisplayPerformanceTest` and `DiceLegalMovePerformanceTest`: PR-01,
  at least 95/100 within 1,000 ms.
- `BoardDisplayPerformanceTest`: PR-02, at least 95/100 within 1,000 ms,
  including controller integration.
- `HistoryDisplayPerformanceTest`: PR-03, 1,000 rows within 2,000 ms.

For the final release, rebuild production-only JAR by README section 7
using the supported Java 21 JDK. Test outside Eclipse in clean directories
on two different computers (one path with spaces); record JAR SHA-256,
start screen, sample question seed, assets, tutor corpus, and WebLauncher.
Perform full local gameplay to victory and verify podium, final save,
history, report, achievements and replay. Record actual observations.

---

## Historical evidence (previous candidate; not final)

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
