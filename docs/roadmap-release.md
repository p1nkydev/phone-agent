# Roadmap release and owner UAT checklist

Applies to the [Personal Agent expansion roadmap #29](https://github.com/p1nkydev/phone-agent/issues/29) and issues #30–#50.

## Before merge

- Use an isolated branch and a small PR. Link roadmap and issue using `Refs #29, #N` in the PR description; do not use GitHub issue-closing keywords in the title, body or commit messages. Issue closure is reserved for explicit owner PASS.
- Make synthetic fixtures only. Do not put real phone numbers, credentials, signing material, bank data, receipts, VINs, addresses, or personal history in GitHub.
- Check dependencies against merged contracts in main, not issue closure. Keep independent changes isolated and review the diff; do not merge with failing or missing CI.
- The Android workflow runs `:domain:test :data:testDebugUnitTest :telephony:testDebugUnitTest :voice:testDebugUnitTest :shell-runtime:testDebugUnitTest :diagnostics:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest`. Update this explicit list when adding modules. Instrumentation APK assembly checks compilation, **not** emulator or physical-phone test execution.
- Verify the workflow's APK signing and package identity check. PRs use a disposable CI signing key; they never publish the installable artifact. Do not share a PR APK as an upgrade.

## After merge, before handoff

1. Find the **push** workflow for the exact merged main SHA under [Android debug build](https://github.com/p1nkydev/phone-agent/actions/workflows/android.yml). Require all executed jobs green; if any check fails, do not hand off that build.
2. On main the persistent signing key is restored from the repository secret only; the workflow compares the APK signing certificate to it, checks application ID `dev.phoneagent.lab`, and removes signing material. Do not rotate or expose the key, or change the application ID. The APK identity and SHA-256 are recorded in the workflow's step summary. Matching the established key enables an in-place update; the owner verifies it on the actual phone.
3. Read the exact version name, version code, commit and APK checksum from that run's summary. Check main artifact `phone-agent-lab-debug` exists and has not expired (14-day retention). Always send the run URL and direct artifact URL from the summary, not merely a latest-build link. Sign in to GitHub to download the archive, unzip it and install its APK. Do not uninstall or clear data to repair an upgrade.
4. Keep CI/automated checks and owner acceptance separate. CI cannot establish actual device integration, Android permissions, data retained after a real upgrade, or behavior on physical home devices. Do not perform calls or home-device actions as part of CI. Never mark an issue as owner PASS until the owner explicitly confirms it.

## Issue handoff comment template

```markdown
Ready for owner UAT
- PR: <exact URL>
- Commit: <main merge SHA>
- Version: <version name> (code <version code>)
- Android Actions run: <exact successful push run URL>
- Signed APK: <exact artifact URL>
- CI: <executed automated checks and results; distinguish test APK assembly from executed tests>
- Changes: <brief summary>
- Owner manual test:
  1. Download and install the signed APK over the existing app (do not uninstall or clear data).
  2. Verify version, saved settings and connections, and launch existing main screens.
  3. <Issue-specific step and expected result>
  4. <Issue-specific step and expected result>
- Remaining real-device checks / known limitations: <what CI did not verify; blockers>
- Owner acceptance: pending. Please reply PASS/FAIL for this issue.
```

Use 2–6 specific owner steps with expected results for each issue. A single APK may cover multiple issues, but each needs its own checklist and explicit acceptance. If a physical test fails, keep the issue open, report the defect, and fix it with a separate PR. Block dependent releases when the defect affects their contract; independent PRs can continue.
