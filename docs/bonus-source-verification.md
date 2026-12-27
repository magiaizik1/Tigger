# Bonus course-source verification (B05)

Verified 27 December 2026 against the supplied course material.
Base main: `daa8255b8eca1bbbc7f603dd662c463ec03a639c`.
Previous fix commit: `8e9cd2899e109a260ace1a8d2774f49f496cc8a5`.

| Item | Result |
| --- | --- |
| Source | Lecture09-SoftwareQualityInfrastructureComponents(1).pdf, PDF page 47 (slide 47), Change Management and Agile Methods |
| SHA-256 of source | `fc4ac115d2f362733eeceed0415506d1fc1062023dab561d948fd2bc9a766346` |
| Question 19 | PASS. Slide 47 explains how Scrum change requests become backlog items prioritized by the Product Owner. The future-Sprint customer request belongs in the Product Backlog. |
| Explanation / passage q19-1 | PASS. The passage's new board theme example is consistent with the slide; it is illustrative rather than a verbatim quotation. |
| Bank integrity | 42 questions, 42 explanations and 46 passages. No bank/corpus modification necessary. |

BundledTutorTest, DefaultQuestionMetadataTest and BonusLearningFlowTest passed in the focused Java run (47/47 including the other selected UI and server tests). The private course PDF is excluded from Git.
