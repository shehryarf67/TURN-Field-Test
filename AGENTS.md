# TURN repository workflow

**Start here:** read `progress.md` (repo root). It has the current state, build and CI commands, the code map, invariants, known limitations and next steps. Update it whenever you ship something significant.

- For every change you make in this repository, verify the change, commit the task's files, and push the commit to GitHub before handing back to the user.
- Use the current task branch. For work on main, push to origin/main. Follow branch protection and any explicit branch instructions from the user.
- Stage only files that belong to the task. Keep private reports, signatures, credentials, and local build outputs out of commits.
- Verify the remote branch contains the commit. If a push is blocked, report the blocker and the local commit.

## Repository guardrails

- Commit directly on `main` and push every commit, unless the user says otherwise.
- Never commit: `.claude/`, `install-qr.png`, `previews/`, `screenshots-premium/`, `local.properties`, `build/`, `docs/CODEX_FINAL_REPORT_BRIEF.md`, `docs/CODEX_REPORT_FIXES.md` or `docs/FYP1_REPORT_REVIEW_SF.md`.
- Do not edit `mapper/ar/ArScanView.kt` or `CaptureGuard.kt`.
- Before shipping, run the unit tests and lint locally with JDK 17 from `.tooling/jdk17` (commands in `progress.md`).
- After pushing, check BOTH CI workflows ("Android verification" and "On-phone tests (emulator)"), and check that the `latest-debug` release now points at your commit.
- Room schema changes must be additive, with a migration and an updated `ChainedMigrationTest`.
- The final report must not mention Supabase or AR.
