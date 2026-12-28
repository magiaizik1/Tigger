# Bonus release checklist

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

**Release status: BLOCKED pending final graphical and physical acceptance,
a clean final main checkout, and completion of PR #111.** The historical
results below remain useful but are not final candidate evidence.

| Requirement | Current evidence / remaining gate |
| --- | --- |
| B01 local/bot gameplay | Full physical end-to-end game pending |
| B02 online | Web suite passed; shared HTTPS deployment provision prepared; physical LAN / two-network internet game and complete live game pending |
| B03 accessibility | Web regression suite passed; physical keyboard, screen reader, narration and audio pending |
| B04 dice, cards, podium | Graphical review and performance measurement pending |
| B05 tutor and source | Final acceptance of tutor interactions and historical source evidence pending review |
| B06 admin suggestions | Final functional acceptance pending |
| B07/B08 adaptation/report | Focused LearningAnalyticsService regression passed as part of the 43-test A1/A2 run; final game/report acceptance pending |
| B09 practice | Web regression suite passed; manual keyboard focus and learning flow pending |
| B10 profile and achievements | Web regression suite passed; physical profile switching and achievements pending |
| B11 tutorial | Complete visual and keyboard review pending |
| B12/B13 persistence/replay | Web recovery regressions passed; restart, final save and full replay on physical devices pending |
| B14 tournament | Complete real four-player tournament with restart and ranking pending |
| B15 admin analytics | Final report and role-based access acceptance pending |
| B16 release | Candidate JAR compilation, packaging and WebLauncher loopback verified; final clean release and two-computer launch pending |

- Node Web: 181 found, 181 passed, 0 failed, 0 skipped (8 test files).
- Java 21: successful fresh compilation of production and test sources.
- Focused A1/A2 Java tests: 43 found, 43 started, 43 passed, 0 failed,
  0 aborted, 0 skipped.
- Full headless JUnit scan was stopped before a completed summary; no full-suite PASS is claimed. The required graphical suite remains pending.
- Candidate JAR: 23/23 non-Java production resources present.
  WebLauncher started from a directory containing a space; HTTP GET / returned 200.
  SHA-256: `85026cbcd685900cae460c60128859e0d955283b23227ae0ef9366c45231c182`.
  Desktop startup and launch on two independent computers remain unverified.
- Full graphical JUnit run, PR-01/02/03 metrics, physical LAN, real audio,
  manual accessibility and complete local/online/tournament flows must still
  be recorded on the final merged version.
- Do not ship the provisional JAR or label the release PASS until the
  outstanding gates are executed and evidence is recorded. Do not include
  credentials, test databases or learner data.

See `bonus-desktop-acceptance.md` and `bonus-lan-accessibility.md`
for the remaining acceptance instructions.

---

## Historical evidence (previous candidate; not final)

27 December 2026. Candidate changes are based on main `daa8255b8eca1bbbc7f603dd662c463ec03a639c`
and the prior Roni commit `8e9cd2899e109a260ace1a8d2774f49f496cc8a5`.
There was no other open integration PR at inspection time. Final source tree:
`463fabf93b8b4927163161a6eae4fbcb1d01843a`. Final test tree:
`ffcbca886222e839a679f2ea31ded2687d7df187`. See the desktop report for the
initial full run and post-correction rerun scope.

| Check | Status | Evidence |
| --- | --- | --- |
| B01 local/bot gameplay | PASS automated | BonusLocalFlowTest 19/19 |
| B02 online | BLOCKED deployment and physical gate | BonusOnlineFlowTest passed; two local rooms verified; deploy and run the two-network test in [cloud deployment](cloud-deployment.md) |
| B03 accessibility | BLOCKED manual gate | BonusAccessibilityFlowTest passed; actual browser and virtual desktop checks; audio and physical keyboard/screen-reader acceptance pending |
| B04 dice, cards and podium | BLOCKED final visual gate | UI regressions, browser layout and virtual desktop checks; complete manual review pending |
| B05 tutor and source | PASS automated/source | Course slide 47 verified; focused tutor/metadata run passed |
| B06 admin suggestions | PASS automated | Existing regression suite |
| B07/B08 adaptation/report | PASS automated | BonusLearningFlowTest, report/save guards |
| B09 practice | PASS automated | Existing learning flow and Web tests |
| B10 profile and achievements | PASS automated | AvatarAssetsTest, ProfilePanelTest, Web asset and selection regressions |
| B11 tutorial | PASS automated | Existing tutorial flow tests |
| B12/B13 persistence and replay | PASS automated | BonusSaveReplayFlowTest 21/21, BonusContractIntegrationTest |
| B14 tournament | PASS automated | BonusTournamentFlowTest 6/6 |
| B15 admin analytics | PASS automated | Existing regression suite |
| B16 release | BLOCKED final gate | JAR launch and resource checks pass; complete clean final regression and remaining manual tests pending |

Java: full non-headless execution 2,100 tests, 2,080 passing and 20 failing
initially. After fixes 94/94 selected tests passed, including all previously
failing cases. No ignored failure or intentional test skip. Web 151/151 passing.
These are combined verification results; they are not a single clean full-suite
run of the final source tree.

Packaging: JDK 21 Bash build using README section 7. Windows resource list
updated for avatar.js and all eight PNGs. The manifest identifies Controller.Main
and the three bundled library JARs. The output includes questions.tsv, all corpus
TSVs, start artwork and Web/static resources, including all avatars.
Both standalone Swing startup and local WebLauncher startup were verified.
Exact final JAR SHA-256:
`ec0caf12e763c831b414471afef116587083c32c109241315a0de6ca85a1efa2`.
Binary release, test databases and screenshots are excluded from this commit.
The final release must be revalidated before merge. No automatic merge.
