# Bonus release checklist

27 December 2026. Candidate changes are based on main `daa8255b8eca1bbbc7f603dd662c463ec03a639c`
and the prior Roni commit `8e9cd2899e109a260ace1a8d2774f49f496cc8a5`.
There was no other open integration PR at inspection time. Final source tree:
`463fabf93b8b4927163161a6eae4fbcb1d01843a`. Final test tree:
`ffcbca886222e839a679f2ea31ded2687d7df187`. See the desktop report for the
initial full run and post-correction rerun scope.

| Check | Status | Evidence |
| --- | --- | --- |
| B01 local/bot gameplay | PASS automated | BonusLocalFlowTest 19/19 |
| B02 online | BLOCKED physical gate | BonusOnlineFlowTest passed; two local rooms verified; physical LAN pending |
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
