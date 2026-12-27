# LAN and accessibility acceptance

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
