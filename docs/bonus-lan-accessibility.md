# LAN and accessibility acceptance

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

| Check | Evidence/status on this candidate |
| --- | --- |
| Full JavaScript Web regression suite | PASS: 181/181, zero failures and skipped tests (6.424 s) |
| M1/M2 regression files and game recovery | Included in the current 181-test suite at merged PR #108 |
| Packaged WebLauncher on loopback | PASS: started from a directory with spaces; GET / returned HTTP 200 (1,678 bytes) |
| Physical LAN with two devices, measured propagation | BLOCKED: no second physical device or actual LAN measurement |
| Full online game with human/bot, reconnect and restart | BLOCKED: manual end-to-end acceptance pending |
| Five color modes, 100/150/200%, visible keyboard focus and zoom | BLOCKED: no graphical display in this run |
| Speech, sound, reduced motion, real screen reader | BLOCKED: physical sound and accessibility review pending |
| Four-player tournament, restart and final ranking | BLOCKED: physical acceptance flow pending |

## Remaining acceptance procedure

1. On two physical devices on the same authorized local network, start
   WebLauncher using the README, connect using the first machine's LAN
   address and create at least two separate rooms. Verify room isolation,
   human and bot play, seat/turn permissions, pause/resume, reconnect after
   network interruption, reload/recovery after restart and event propagation.
   Record timings according to the SRS, hardware, OS, versions and final SHA.
2. In Swing and the browser, exercise all screens with 100%, 150%, 200%,
   board zoom, high contrast and five color modes. Check Tab/Shift+Tab,
   Enter/Space and arrows, visible focus, keyboard-only play and practice,
   reduced motion, actual narration and sound. A waiting player must not
   receive an unavailable command instruction.
3. Finish local and online games naturally. Verify podium, durable final
   save, history, learning report, achievements and replay. Finish a four
   player tournament naturally, including restart before a match starts,
   round advancement, final ranking and achievements.
4. Record each result with the device, test steps, observed outcome, time,
   tester and final SHA. Mark missing execution BLOCKED, not PASS. Use clean
   test profiles; exclude credentials, private learner data and databases.

The loopback and automated checks do not establish physical LAN or manual
accessibility acceptance.

---

## Historical evidence (previous candidate; not final)

Date: 27 December 2026. Local WebLauncher on loopback, Chromium browser.
Two independent rooms, two separate browser contexts per room on one machine.
This simulates separate clients but does not establish two-device physical LAN acceptance.

| Check | Result |
| --- | --- |
| Create/join and distinct room contexts | PASS |
| Turn permission and room isolation | PASS; second room unchanged after roll in first |
| Roll propagation | 227.6 ms from click to other browser's displayed die in one local measurement |
| Pause / resume voting | PASS |
| Save and reload reconnect | PASS; Game saved and reloaded the saved seat |
| Temporary failure and recovery, stale receipts, report/replay guards | PASS in automated Web and Java integration tests |
| Avatar previews | All eight images loaded; keyboard navigation of the existing selector exercised |
| Web responsive check | Actual browser at 1280×720, 1024×768, 390×844 and 320×568; game across 100%, 150% and 200% and all five color modes |
| High contrast and reduced motion | Exercised in browser; settings overflow at 320px fixed and checked again |
| Desktop visual check | Virtual GUI with profile, setup, player roster and podium; 200% inspection |
| Two physical devices over LAN, actual LAN latency, network interruption on physical device, real screen reader, audible narration/sound | BLOCKED (no physical second device or audio hardware) |

The Web automated suite passed 151/151, and BonusOnlineFlowTest and
BonusAccessibilityFlowTest passed in the graphical full Java run.
Manual visual acceptance of every screen and every accessibility permutation
remains pending. No credentials, private database or actual learner data are in this report.
