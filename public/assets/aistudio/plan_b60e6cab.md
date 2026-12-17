# StoryMotion — Controlled Remediation Execution
## FND-03, FND-04, and FND-05 Only
### Detailed Implementation, Regression Testing, Security Verification, and Independent-Review Handover

---

# 1. Mission and Execution Boundary

You are authorized to implement and locally verify exactly these three findings, in this order:

1. **FND-03 — Mandatory `--tests` Filter Enforcement for the Firebase-Free Android Unit-Test Exception**
2. **FND-04 — Independent and Fail-Resilient CI Cleanup Steps**
3. **FND-05 — Correct Firestore Authorization Documentation**

The objective is to remediate these findings with minimal, evidence-based changes, verify each one against the actual repository implementation, preserve all existing security controls, and leave a complete reviewable working-tree diff.

This is the first remediation group only.

The next group, which is explicitly outside the current authorization, will contain:

- FND-06 — Public documentation disclosures and embedded identifiers/digests.
- FND-07 — Legacy Admin prototype and localStorage GitHub PAT behavior.
- FND-08 — CDN story-bundle validation workflow installation.

**Do not begin, investigate for remediation, modify, or partially implement FND-06, FND-07, or FND-08.**

Do not treat the completion of these three findings as permission to start the next group.

The owner will independently review the complete results before authorizing the second group.

# 2. Repository and Baseline

Primary repository:

`Mina990/StoryMotionCode`

Related project configuration:

- Firebase project: `storymotion-1d8cb`
- Application ID: `com.storymotion.app`
- Namespace: `com.storymotion.app`
- Required Firestore database:
  `ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3`
- Protected Firebase GitHub Environment: `ci-firebase-config`

The latest independently observed `main` commit before this assignment was:

`972e6f7617519534da937d6a0e3d60d194fef691`

Commit message:

`feat(build): enable release minification with R8 and streamline CI/tests`

Before editing anything:

1. Inspect the actual current remote `main` HEAD.
2. Inspect the local workspace HEAD and working-tree status.
3. Verify that the local workspace contains the completed FND-01, FND-02, and R8 changes.
4. Verify whether any user changes or uncommitted modifications already exist.
5. Compare local source with the latest remote baseline.
6. Do not reset, discard, overwrite, or replace existing user changes.
7. If the current remote HEAD has changed since the expected baseline, inspect the intervening changes and adapt only if the FND-03/04/05 scope remains valid.
8. If there is a material conflict or unexplained difference, stop and report it before modifying files.

The current `main` branch has historically been used as the direct AI Studio workspace. Do not create a new branch unless explicitly instructed later.

# 3. Mandatory Global Restrictions

These restrictions apply to all three findings.

## 3.1 No GitHub or production mutations

Do not:

- Commit.
- Push.
- Merge.
- Create a Pull Request.
- Create a release.
- Trigger a GitHub Actions workflow manually.
- Change GitHub branch protection or repository settings.
- Change GitHub Environment settings, secrets, or variables.
- Modify Firebase production resources.
- Deploy Firestore rules.
- Modify Firestore database configuration.
- Modify Firebase Auth configuration.
- Modify the CDN repository.
- Modify release signing configuration or credentials.

Keep the completed implementation uncommitted and available in the current workspace for owner review.

## 3.2 Preserve completed findings and existing architecture

FND-01, FND-02, and R8 minification have already been implemented and independently reviewed to the extent documented in the conversation.

Preserve:

- The named Firestore database requirement.
- FND-01's Auth Emulator and Firestore Rules testing protections.
- Exact Firebase project and package validation.
- FND-02 JavaScript/Gradle validator parity.
- R8 Release-only minification configuration.
- Existing ProGuard/R8 configuration.
- Release signing configuration.
- The canonical Firebase configuration path.
- Existing secret-free PR CI isolation.
- The `ci-firebase-config` protected environment.
- Existing CI runtime versions and test commands.

Do not opportunistically refactor or clean up unrelated code.

Do not modify dependency versions, package-lock files, or Gradle plugin versions unless an existing authorized test genuinely cannot run without a narrowly justified change. Report such a blocker instead of expanding scope.

## 3.3 Evidence standard

A test is considered passed only when:

- The actual command was executed.
- Its process exit status is zero.
- Its output confirms the intended behavior.
- Any test-count or task-execution claim is supported by the actual reports or logs.

Do not equate:

- A successful Gradle invocation with actual test execution.
- A successful static test with live GitHub workflow execution.
- A successful R8 task with successful APK runtime behavior.
- A source-code inspection with production behavior.

Report all unperformed tests explicitly.

---

# 4. FND-03 — Mandatory `--tests` Filter Enforcement

## 4.1 Finding and policy status

Severity: Medium.

The project has a narrowly scoped exception that permits Android unit tests to run without a local `app/google-services.json` file.

The exception is enabled through:

`-Pstorymotion.allowMissingGoogleServicesForUnitTests=true`

This exception must be restricted to the exact `:app:testDebugUnitTest` task and a valid, explicitly supplied `--tests <pattern>` pair.

This is not an unresolved policy decision.

The previously approved project plan explicitly states that `--tests <pattern>` is mandatory. Do not ask the owner to reconsider this requirement and do not reinterpret the policy as optional.

Reference:

`public/assets/aistudio/plan_6f228f19.md`

The approved requirement states:

- The exact Gradle task token must be `:app:testDebugUnitTest`.
- A paired `--tests <pattern>` argument must be present.
- The filter must be non-empty.
- The filter must not itself be another option.
- No additional task tokens are permitted.
- No abbreviated task names are permitted.
- No unqualified task aliases are permitted.
- No root-level or other-project test tasks are permitted.
- No mixed task invocation is permitted.
- Invalid or incomplete filter arguments must fail closed.

## 4.2 Current implementation discrepancy

Inspect the current implementation in:

- `app/build.gradle.kts`
- `.github/workflows/ci.yml`
- `scripts/validate-gradle-firebase-tasks.test.mjs`
- `SECURITY_REVIEW.md`
- `app/src/test/**`

The previously observed implementation contains:

```kotlin
fun isStrictAppUnitTestInvocation(tokens: List<String>): Boolean {
  if (tokens.isEmpty()) return false
  var idx = 0
  var lastWasPermittedUnitTest = false
  while (idx < tokens.size) {
    val token = tokens[idx]
    if (token == ":app:testDebugUnitTest") {
      lastWasPermittedUnitTest = true
      idx += 1
    } else if (
      token == "--tests" &&
      lastWasPermittedUnitTest &&
      idx + 1 < tokens.size &&
      tokens[idx + 1].isNotBlank() &&
      !tokens[idx + 1].startsWith("-")
    ) {
      idx += 2
    } else {
      return false
    }
  }
  return true
}
```

There are two confirmed weaknesses in this implementation:

1. It returns `true` when the exact test task appears without any `--tests` pair.
2. It does not enforce exactly one occurrence of the permitted task. Repeated occurrences can remain accepted because `lastWasPermittedUnitTest` remains true.

The protected PR workflow also currently invokes the bypass-enabled task without a filter:

```bash
./gradlew :app:testDebugUnitTest \
  -Pstorymotion.allowMissingGoogleServicesForUnitTests=true \
  --stacktrace
```

The Gradle guard regression test likewise contains bare-task success cases and warm Configuration Cache tests that reflect the incorrect policy.

These discrepancies must be corrected consistently.

## 4.3 Required implementation behavior

The Firebase-free exception must be enabled only when all required conditions are satisfied.

### Task restriction

There must be exactly one task token:

`:app:testDebugUnitTest`

Reject:

- A missing task token.
- The same task repeated more than once.
- Any abbreviated task name.
- Any unqualified task alias.
- Any task from another project.
- Any additional build, test, compile, packaging, assembly, lint, install, signing, or release task.
- Any mixed task invocation.

Examples:

```text
:app:testDebugUnitTest
:app:testDebugUnitTest :app:testDebugUnitTest
:app:testDebugUnitTest :app:assembleDebug
:app:testDebugUnitTest :app:compileDebugKotlin
:app:testDebugUnitTest :other:test
:app:testDebugUnitTest test
tDUT
testDebugUnitTest
test
:test
:other:test
```

All must be rejected when the Firebase-free property is enabled.

### Mandatory filter

At least one complete paired argument must be present:

`--tests <pattern>`

Reject:

```text
--tests
--tests ""
--tests "   "
--tests -x
--tests --stacktrace
--tests --configuration-cache
```

Do not accept `--tests=<pattern>` as an implicit substitute unless the approved specification explicitly permits it. The approved contract currently describes a paired argument, so preserve that form.

If multiple `--tests` pairs are supported by the current Gradle Test task, they may be accepted only when every pair has a valid value and all pairs belong to the single permitted task invocation. Do not allow malformed or unbound filters.

Do not silently coerce filter values or infer a filter.

### Gradle argument parsing

Inspect how the current Gradle version exposes task names and task options through the APIs used by `app/build.gradle.kts`.

Do not assume that `gradle.startParameter.taskNames` contains every command-line argument in the form you expect.

Verify actual behavior by executing real Gradle CLI invocations and inspecting the resulting configuration.

If the existing parsing mechanism cannot reliably distinguish the exact task token from its paired test filters, implement the smallest safe alternative using supported Gradle APIs.

Do not introduce fragile parsing of undocumented internal Gradle state.

The primary decision to enable the bypass must occur early enough to be reflected correctly in Configuration Cache inputs and cached configurations.

The `gradle.taskGraph.whenReady` guard is supplemental only. It must not be treated as the primary security boundary because it may not execute when a Configuration Cache entry is reused.

### Fail-closed behavior

For every invalid invocation:

- `allowMissingConfigForUnitTestsOnly` must remain false.
- `MissingGoogleServicesStrategy.ERROR` must remain effective.
- The Firebase validation task must not silently accept a missing configuration.
- The error must be deterministic and useful without printing secrets.

Preserve all existing variant-specific `google-services.json` override rejection behavior, including under the permitted test exception.

## 4.4 Determine the actual test filter

Do not invent a filter.

Inspect the real test source tree and identify:

- All existing test classes under `app/src/test`.
- Their package names.
- The number of test classes.
- The actual test methods and suite structure.
- Any tests conditionally skipped when Firebase configuration is absent.
- Whether all intended existing JVM and Robolectric tests are matched by a common filter.

The previously suggested candidate is:

```bash
--tests 'com.storymotion.app.*'
```

Treat this only as a candidate, not as an automatically approved assumption.

Execute it using the actual repository Gradle wrapper and actual application test source set.

Confirm from Gradle reports:

1. At least one test was discovered and executed.
2. All intended test classes were included.
3. No required test class was silently excluded.
4. No unexpected zero-test success occurred.
5. Any assumption-based skip due to missing Firebase resources is explicitly identified.
6. The filter does not unexpectedly include unrelated test classes if the test tree changes.

If the candidate is not sufficient, derive a suitable exact filter or a small set of valid filters from actual class names and test reports.

Document the final filter and why it covers the intended suite.

Do not hardcode a historical test count if the current source tree differs.

## 4.5 Required CI change

Update the `android-pr-checks` job in:

`.github/workflows/ci.yml`

The configuration-free unit-test command must use the verified filter.

The resulting command should have the following general form:

```bash
./gradlew :app:testDebugUnitTest \
  --tests 'VERIFIED_PATTERN' \
  -Pstorymotion.allowMissingGoogleServicesForUnitTests=true \
  --stacktrace
```

Replace `VERIFIED_PATTERN` with the exact pattern or patterns proven against the actual source tree.

Important:

- Preserve JDK 21 for the Android CI job.
- Do not attach the Firebase Environment to the PR job.
- Do not add Firebase secrets or environment variables to the PR job.
- Do not weaken the fail-closed Debug APK check.
- Do not change the top-level workflow permissions.
- Do not introduce `pull_request_target`.
- Do not allow fork PRs to access secrets.

The protected main Android job must retain its existing intended behavior.

## 4.6 Required Gradle guard test redesign

Update:

`scripts/validate-gradle-firebase-tasks.test.mjs`

The current synthetic Gradle harness may be used for command-boundary and Configuration Cache regression tests, but do not mistake its generated `GuardSmokeTest.kt` for the real application test suite.

Retain and strengthen the real task execution.

### Positive cases

Verify that:

1. The exact permitted task with one verified `--tests` filter succeeds.
2. The actual test filter selects the intended class or classes.
3. The exact permitted task with more than one valid filter succeeds only if multiple filters are supported and intentionally permitted.
4. Configuration Cache can be stored for a valid filtered invocation.
5. A second identical valid invocation correctly reuses the Configuration Cache.
6. The Firebase-free exception remains restricted to the intended test invocation.

### Mandatory negative cases

At minimum, add cases for:

```text
:app:testDebugUnitTest
:app:testDebugUnitTest --tests
:app:testDebugUnitTest --tests ""
:app:testDebugUnitTest --tests "   "
:app:testDebugUnitTest --tests -x
:app:testDebugUnitTest --tests --stacktrace
:app:testDebugUnitTest --tests --configuration-cache
:app:testDebugUnitTest :app:testDebugUnitTest --tests com.storymotion.app.GuardSmokeTest
:app:testDebugUnitTest --tests com.storymotion.app.GuardSmokeTest :app:assembleDebug
:app:testDebugUnitTest --tests com.storymotion.app.GuardSmokeTest :app:compileDebugKotlin
:app:testDebugUnitTest --tests com.storymotion.app.GuardSmokeTest :other:test
tDUT --tests com.storymotion.app.GuardSmokeTest
testDebugUnitTest --tests com.storymotion.app.GuardSmokeTest
```

Also test malformed filter pairs, duplicate or unexpected options as appropriate to the actual Gradle argument API.

Every invalid invocation must fail closed.

### Configuration Cache security tests

This area is especially important.

Use the same isolated synthetic project and the same Gradle user/cache directory for a deliberate sequence:

1. Run a valid filtered command without Configuration Cache and verify success.
2. Run a valid filtered command with Configuration Cache enabled and verify the entry is stored.
3. Run the same valid filtered command again and verify Configuration Cache reuse.
4. Now run the forbidden bare task with the bypass property still set and Configuration Cache enabled.
5. Verify that it fails closed.
6. Verify that it does not simply reuse the prior permitted configuration to bypass the required filter.
7. Test the inverse order where useful: an invalid invocation must not produce a cache entry that later makes a valid invocation incorrect.

Do not rely exclusively on `taskGraph.whenReady`.

If Gradle reuses an entry in a way that bypasses the required filter, fix the primary invocation/Configuration Cache boundary before claiming completion.

## 4.7 SECURITY_REVIEW.md update

Update the FND-03 statement in:

`SECURITY_REVIEW.md`

It must accurately state that the Firebase-free unit-test exception requires:

- The exact single task token `:app:testDebugUnitTest`.
- At least one valid paired `--tests <pattern>` argument.
- No additional task tokens.
- Correct handling under Configuration Cache.

Do not leave wording that merely describes filters as optional or ambiguous.

Do not rewrite unrelated security-review sections.

Do not alter the FND-06 digest or publisher-identity material in this task.

The approved project plan is the policy source. Keep its mandatory-filter requirement intact.

## 4.8 FND-03 acceptance criteria

FND-03 is complete only when:

- The actual implementation requires a paired filter.
- Exactly one permitted task is enforced.
- Invalid task names and additional tasks fail closed.
- The verified test filter actually runs the intended application tests.
- CI PR command uses that verified filter.
- Negative cases pass.
- Configuration Cache does not bypass the policy.
- `SECURITY_REVIEW.md` accurately describes enforcement.
- Existing FND-01 security protections remain unchanged.

---

# 5. FND-04 — Independent and Fail-Resilient CI Cleanup

## 5.1 Finding

Severity: Low.

Inspect:

`.github/workflows/ci.yml`

The current Android job combines two CI-owned cleanup commands in a single GitHub Actions step:

```yaml
- name: Clean up CI-owned temporary Firebase configuration and debug keystore
  if: always()
  run: |
    node scripts/validate-firebase-config.mjs --cleanup-ci app/google-services.json
    node scripts/provision-ci-debug-keystore.mjs --cleanup-ci debug.keystore
```

GitHub Actions executes the multiline shell script with failure-sensitive behavior. If the first cleanup command exits non-zero, the second command may never be executed.

This is the finding.

Do not modify the underlying ownership or atomic-file logic to solve a workflow sequencing issue.

## 5.2 Required implementation

Split the two cleanup commands into separate GitHub Actions steps.

Use distinct, descriptive names, for example:

```yaml
- name: Clean up CI-owned Firebase configuration
  if: always()
  run: node scripts/validate-firebase-config.mjs --cleanup-ci app/google-services.json

- name: Clean up CI-owned debug keystore
  if: always()
  run: node scripts/provision-ci-debug-keystore.mjs --cleanup-ci debug.keystore
```

Adapt the exact names and commands to the current workflow, but preserve the intended scripts and paths.

### Required semantics

Each cleanup step must:

1. Have its own independent step entry in the `android` job.
2. Use `if: always()` so it is attempted even after earlier job failures.
3. Execute only its corresponding cleanup script.
4. Preserve the script's normal exit status.
5. Avoid suppressing cleanup failures.
6. Avoid relying on the previous cleanup step's success.
7. Preserve the original ownership checks and safe deletion behavior.

If Firebase cleanup fails, the debug-keystore cleanup must still be attempted.

If debug-keystore cleanup fails, the Firebase cleanup must not be affected.

Do not use `|| true` to hide cleanup errors.

Do not use `continue-on-error` to make cleanup failures appear successful.

Do not weaken the existing inode ownership safeguards.

Do not delete files merely because they have the expected filename.

Preserve all existing rules that prevent cleanup of pre-existing user-owned files.

## 5.3 Workflow ordering

Keep cleanup after all tasks that might create or use the temporary files.

Keep artifact/report upload behavior intact.

Both cleanup steps should be placed before or otherwise correctly integrated with the existing report-upload step.

Do not remove `if: always()` from the upload step.

Do not reorder provisioning or build steps unnecessarily.

## 5.4 Required regression tests

Inspect:

`scripts/validate-ci-workflow-security.test.mjs`

Extend the existing workflow security tests rather than creating a new duplicate testing framework.

Add explicit regression checks proving that:

- The Firebase cleanup command appears in its own step.
- The debug-keystore cleanup command appears in a different step.
- Both steps are in the intended Android job.
- Both steps use `if: always()`.
- Neither step contains the other cleanup command.
- The old combined multi-command cleanup step no longer exists.
- Neither command is silently ignored with `|| true` or `continue-on-error`.
- Both exact script paths remain correct.

Where practical, include a small isolated failure simulation demonstrating the intended sequential logic:

- Simulate Firebase cleanup returning a non-zero exit status.
- Confirm the debug-keystore cleanup attempt still occurs.
- Confirm the Firebase failure is not silently reported as success.

Clearly distinguish a local simulation/static workflow assertion from actual GitHub Actions runtime execution. Do not claim that a local test is a live workflow fault-injection test.

## 5.5 FND-04 acceptance criteria

FND-04 is complete only when:

- The cleanup commands are independent workflow steps.
- Both execute under `if: always()`.
- A failure in one does not prevent attempting the other.
- Cleanup exit failures remain visible.
- Existing atomic ownership and cleanup safeguards remain unchanged.
- Regression tests enforce the new structure.

---

# 6. FND-05 — Correct Firestore Authorization Documentation

## 6.1 Finding

Severity: Medium.

Inspect:

- `schema/README.md`
- `firestore.rules`
- Any directly relevant documentation that describes the `/admins` document as a mandatory authorization gate.

The current `schema/README.md` contains a section titled:

`Single Authorized Publisher Allowlist`

It currently states that Firestore write authorization requires all of the following:

1. An authenticated user.
2. A particular verified publisher email.
3. An existing `/admins/{uid}` document in the named Firestore database.
4. A matching email stored in that document.

It also instructs the owner to provision `/admins/{uid}` in the Firebase Console before publishing.

That third requirement contradicts the actual Firestore rules.

The authoritative implementation in `firestore.rules` explicitly says:

```javascript
// The immutable Firebase Auth UID + verified email claim are authoritative.
// /admins/{uid} may exist for Studio operational diagnostics, not as an auth gate.
```

The actual `isAdmin()` authorization function checks:

- The caller is signed in.
- The caller UID matches the configured publisher UID.
- `request.auth.token.email_verified == true`.
- `request.auth.token.email` matches the configured publisher email.

It does not require an `/admins/{uid}` document to exist.

## 6.2 Required investigation before editing

Inspect the complete current `firestore.rules`, not only its comments.

Read the actual `isSignedIn()` and `isAdmin()` functions and the write rules that call `isAdmin()`.

Determine:

- The real authorization predicates.
- Whether `/admins/{uid}` is referenced by the authorization function.
- Whether it is used only for optional operational diagnostics elsewhere.
- Whether the documentation contains other false claims about provisioning or access checks.

Treat actual Firestore rules as the authority.

Do not infer authorization from README wording or historical planning documents.

## 6.3 Required documentation correction

Update:

`schema/README.md`

The documentation must explain accurately that:

1. Publisher authorization is based on the authenticated UID and verified email claims evaluated by Firestore Security Rules.
2. `email_verified` must be true.
3. The configured publisher UID and verified email must match the fixed values used by the actual rules.
4. `/admins/{uid}` is not consulted as an authorization gate.
5. An `/admins/{uid}` document is optional and may be used for operational diagnostics only, if applicable to the current implementation.
6. Creating `/admins/{uid}` is not a prerequisite for publishing.
7. Deleting or omitting an `/admins/{uid}` diagnostic document does not itself revoke publisher authorization under the current rules.

Use wording that is precise and does not imply that the client is allowed to create or modify `/admins` records.

Do not claim that `/admins` is writable if the rules deny client writes.

Do not introduce a new authorization model.

Do not change UID/email values, authorization claims, or security-rule behavior.

## 6.4 Scope boundary: documentation only

Do not modify:

- `firestore.rules`
- Firebase production data
- The named Firestore database
- Firebase Auth users or custom claims
- Admin Studio authorization implementation
- Publisher UID or email values in code
- Firebase security configuration

Do not create or delete `/admins/{uid}` documents in any environment.

This finding is a documentation-accuracy correction, not an authorization redesign.

## 6.5 Avoid mixing FND-06

FND-06 will separately address historical/public documentation disclosures involving literal SHA-256 values and publisher identity.

Therefore:

- Do not conduct a broad publisher-identity cleanup now.
- Do not remove all publisher UID/email references from the repository.
- Do not alter the canonical digest in this task.
- Do not rewrite historical AI Studio reports.
- Do not edit `public/assets/aistudio/*.md` as part of FND-05 unless a directly contradictory authorization statement requires correction and is explicitly reported.

Keep this finding limited to correcting the false `/admins` authorization requirement and directly related current documentation.

## 6.6 Required documentation regression test

Add a targeted regression test to an existing suitable Node test suite.

Prefer:

`scripts/validate-ci-workflow-security.test.mjs`

This file already participates in `npm run test:ci`, and is appropriate for a lightweight static consistency check.

The test should inspect the actual `firestore.rules` and `schema/README.md`.

Verify that:

- The rules contain the actual fixed-UID and verified-email authorization checks.
- The documentation describes those authorization requirements accurately.
- The documentation explicitly states that `/admins/{uid}` is not an authorization gate.
- The documentation no longer instructs the owner to create `/admins/{uid}` as a publishing prerequisite.
- The test does not depend exclusively on a copied hardcoded description of the rules.
- No production rules or Firebase data are changed by this test.

Use targeted assertions. Avoid an overly fragile exact whole-file snapshot.

If an existing test already covers this exact consistency contract, extend it rather than adding duplicate coverage.

## 6.7 FND-05 acceptance criteria

FND-05 is complete only when:

- `schema/README.md` reflects actual Firestore authorization behavior.
- No mandatory `/admins/{uid}` authorization requirement remains in the current documentation.
- The optional diagnostic role is accurately described.
- A regression test prevents this contradiction from silently returning.
- `firestore.rules` is unchanged.
- Firebase production configuration and data are untouched.

---

# 7. Required Change Scope

Keep the working-tree diff limited to these findings.

Expected files, subject to actual necessity:

| File | Finding | Expected purpose |
|---|---|---|
| `app/build.gradle.kts` | FND-03 | Strict mandatory filter enforcement |
| `.github/workflows/ci.yml` | FND-03 / FND-04 | Verified PR filter and independent cleanup steps |
| `scripts/validate-gradle-firebase-tasks.test.mjs` | FND-03 | Positive, negative, and Configuration Cache regression tests |
| `scripts/validate-ci-workflow-security.test.mjs` | FND-04 / FND-05 | Workflow cleanup structure and documentation/rules consistency |
| `SECURITY_REVIEW.md` | FND-03 | Accurate mandatory-filter security statement |
| `schema/README.md` | FND-05 | Correct publisher authorization documentation |

Do not modify a file simply because it is listed here. Make only the changes justified by the findings.

Do not modify:

- `firestore.rules`
- Firebase configuration files
- `package.json` or `package-lock.json` unless genuinely required by an existing test integration
- R8 or ProGuard files
- Firebase Emulator implementation
- CDN repository files
- FND-06, FND-07, or FND-08 files or content

If the actual source requires an additional file, list it and explain why before proceeding with that change.

---

# 8. Execution Sequence

Execute the three findings in the following order. Do not skip ahead.

## Stage 1 — FND-03

1. Inspect current source and policy.
2. Verify the Gradle task/filter argument behavior.
3. Inventory actual unit-test classes.
4. Determine and verify the exact CI filter.
5. Implement strict enforcement.
6. Update the protected PR CI command.
7. Update Gradle regression tests.
8. Test Configuration Cache behavior.
9. Update `SECURITY_REVIEW.md`.
10. Run the dedicated FND-03 tests and relevant Android tests.
11. Review the FND-03 diff before proceeding.

Do not proceed to FND-04 if FND-03 has an unresolved blocker or failing test.

## Stage 2 — FND-04

1. Inspect the complete Android job cleanup section.
2. Confirm the current coupled-command failure mode.
3. Split Firebase and Keystore cleanup into independent `if: always()` steps.
4. Extend workflow security regression tests.
5. Verify failure independence using a suitable isolated simulation or structural test.
6. Run the workflow security test suite.
7. Review the FND-04 diff before proceeding.

Do not proceed to FND-05 if FND-04 introduces a workflow regression.

## Stage 3 — FND-05

1. Inspect complete Firestore rules and actual authorization call sites.
2. Inspect `schema/README.md` and directly relevant current documentation.
3. Correct only the false authorization prerequisite.
4. Add a targeted documentation/rules consistency regression test.
5. Run the test suite containing that regression.
6. Confirm `firestore.rules` is unchanged.
7. Review the FND-05 diff.

Do not begin FND-06, FND-07, or FND-08.

## Stage 4 — Combined Final Verification

After all three stages pass independently:

1. Run the complete authorized local test suite.
2. Review the combined diff.
3. Check for whitespace errors and accidental changes.
4. Confirm no unrelated file modifications.
5. Confirm FND-01, FND-02, and R8 protections remain intact.
6. Produce the complete final evidence report.
7. Stop and leave the working tree uncommitted.

---

# 9. Required Verification Commands

Use the actual repository scripts and Gradle wrapper.

At minimum, run:

```bash
npm run test:schema
npm run test:ci
npm run test:gradle-guard
```

Run the actual Android test task with the verified filter:

```bash
./gradlew :app:testDebugUnitTest \
  --tests 'VERIFIED_PATTERN' \
  -Pstorymotion.allowMissingGoogleServicesForUnitTests=true \
  --stacktrace
```

Also run its Configuration Cache variants and negative cases as defined in the FND-03 test plan.

Use the exact filter proven against the real application source tree. Do not leave the literal `VERIFIED_PATTERN` in an executed command.

For the existing Auth and Firestore Emulator regressions, use the repository's established local setup and supported versions:

- JDK 25 for Firebase CLI 16.0.0 Emulator execution.
- Node.js 22.
- Firebase CLI 16.0.0.

Execute:

```bash
firebase emulators:exec --only auth,firestore --project storymotion-1d8cb "npm run test:rules && npm run test:studio"
```

Do not authenticate against or modify production Firebase.

Do not add Firebase credentials to the local emulator test environment.

The emulator tests must continue targeting the named Firestore database and preserve the FND-01 protections.

Also perform:

```bash
git diff --check
git status --short
git diff --stat
git diff
```

Use the available equivalent if the execution environment does not expose Git directly, but provide the complete final changed-file list and full diff.

## 9.1 Test results must distinguish execution from caching

For each Gradle command, report:

- Actual exit code.
- Whether the target task executed, was up-to-date, or came from cache.
- Whether tests were discovered.
- Number of tests passed, failed, and skipped.
- Relevant test report location.
- Whether the expected security condition was directly verified.

A `FROM-CACHE` result must not be reported as a freshly rerun test suite.

When the objective is fresh execution, use the appropriate `--rerun-tasks` or isolated cache strategy and report it.

Do not confuse the synthetic Gradle harness with the real Android application test suite.

---

# 10. Preservation and Regression Audit

Before declaring completion, verify the following invariants.

## 10.1 FND-01 preservation

Confirm:

- Firestore tests continue targeting the exact named database.
- No test silently touches `(default)` as a positive control.
- Auth Emulator ownership verification remains intact.
- No fake JWT authorization assertions were introduced.
- No Admin SDK bypass was introduced into ordinary authorization tests.
- Emulator CI remains isolated from production resources.
- Existing security test counts and outcomes are recorded.

Do not modify FND-01 implementation.

## 10.2 FND-02 preservation

Confirm:

- JavaScript `package_name` non-string guards remain.
- Both matching and diagnostic paths remain type-safe.
- JavaScript and Gradle `client_type` exact numeric behavior remains aligned.
- The raw JSON regression matrix remains intact.
- Real Gradle task parity tests remain intact.

Do not rewrite FND-02 implementation.

## 10.3 R8 preservation

Confirm:

- `isMinifyEnabled = true` remains Release-only.
- Debug configuration remains unchanged.
- Existing ProGuard/R8 rules remain unchanged.
- `isShrinkResources` remains disabled unless it was already intentionally configured.
- Release signing configuration remains exactly unchanged.
- CI Release minification task remains present.
- No R8 regression is introduced by workflow or documentation changes.

Do not modify R8 implementation in this assignment.

## 10.4 PR secret isolation

Confirm:

- Top-level workflow permissions remain least privilege.
- PR workflow does not use `ci-firebase-config`.
- PR workflow does not reference Firebase secrets or variables.
- PR workflow still verifies missing Firebase configuration fails closed for APK assembly.
- No `pull_request_target` trigger is introduced.
- No environment or secret exposure is added.

## 10.5 Firebase production isolation

Confirm:

- No Firestore rules deployment.
- No Firestore production writes.
- No Firebase Auth production changes.
- No named database changes.
- No Firebase project changes.
- No API key or configuration changes.

---

# 11. Final Diff Review Requirements

Before producing the final report, inspect the complete diff, not only the changed-file summary.

For every changed file, explain:

- What exact defect it fixes.
- Why the change is necessary.
- What behavior changes.
- Which regression test proves that behavior.
- Whether the file overlaps more than one finding.
- Why the change does not broaden the authorized scope.

Look specifically for:

- A parser change that accidentally accepts extra task tokens.
- A filter pattern that executes zero or only some intended tests.
- A Configuration Cache test that reuses a prior allowed invocation for an invalid command.
- A CI PR command that still omits `--tests`.
- Cleanup steps that still share one `run: |` block.
- Cleanup failure suppression through `|| true` or `continue-on-error`.
- Documentation that still claims `/admins/{uid}` is a publishing prerequisite.
- Any change to `firestore.rules`.
- Any change to Firebase identifiers, release signing, R8, or FND-01/FND-02 logic.
- Any accidental FND-06/FND-07/FND-08 work.

If you discover unrelated problems, document them separately. Do not fix them in this assignment.

---

# 12. Required Final Report

Return a detailed report with these sections.

## A. Executive Summary

For each finding, select one:

- `FND-03 COMPLETE`
- `FND-03 PARTIALLY COMPLETE`
- `FND-03 BLOCKED`

- `FND-04 COMPLETE`
- `FND-04 PARTIALLY COMPLETE`
- `FND-04 BLOCKED`

- `FND-05 COMPLETE`
- `FND-05 PARTIALLY COMPLETE`
- `FND-05 BLOCKED`

Do not declare completion when any required test is missing or failed.

## B. FND-03 — Mandatory Test Filter

Include:

1. Root cause.
2. Exact original behavior.
3. Exact corrected behavior.
4. Gradle argument-parsing mechanism used.
5. Why it is reliable with the current Gradle version.
6. Actual test classes discovered.
7. Verified filter or filters.
8. Test count and report evidence.
9. CI PR command after the change.
10. Full list of positive and negative test cases.
11. Configuration Cache store/reuse/rejection results.
12. `SECURITY_REVIEW.md` changes.
13. Remaining limitations.

## C. FND-04 — CI Cleanup Independence

Include:

1. Original failure mode.
2. Workflow changes.
3. Exact two cleanup step definitions.
4. Confirmation of `if: always()` on both.
5. Failure-independence regression tests.
6. Whether errors remain visible.
7. Confirmation that cleanup scripts and inode ownership safeguards were not changed.
8. Remaining limitations.

## D. FND-05 — Firestore Documentation Accuracy

Include:

1. Exact incorrect original statement.
2. Actual `isAdmin()` authorization conditions.
3. Whether `/admins/{uid}` participates in authorization.
4. New documentation wording and location.
5. Regression test details.
6. Confirmation that `firestore.rules` is unchanged.
7. Remaining limitations.

## E. Verification Matrix

Provide a table:

| Command/Test | Exit Status | Actual Executed Work | Result | Evidence |
|---|---:|---|---|---|

Include every command executed and every test not run.

## F. Complete Changed-File Inventory

For each modified file include:

- Path.
- Finding.
- Reason.
- Summary of modifications.

Also list files inspected but deliberately left unchanged where that is important to demonstrate preservation.

## G. Security and Scope Review

Explicitly confirm:

- FND-01 preserved.
- FND-02 preserved.
- R8 configuration preserved.
- Release signing unchanged.
- Named Firestore database unchanged.
- Firebase production untouched.
- No secrets exposed.
- PR secret isolation preserved.
- FND-06 not started.
- FND-07 not started.
- FND-08 not started.
- No Git commit.
- No push.
- No Pull Request.
- No merge.
- No GitHub settings or secret modifications.

## H. Residual Risks and Manual Verification

List any issues that require owner attention or a future live GitHub execution.

Do not conceal limitations.

## I. Final Status

Use one of:

`FND-03, FND-04, FND-05 COMPLETE — AWAITING INDEPENDENT OWNER REVIEW`

or:

`FND-03/04/05 PARTIALLY COMPLETE — REVIEW REQUIRED`

or:

`FND-03/04/05 BLOCKED — SPECIFIC BLOCKERS LISTED`

Do not state that these findings are independently approved. Only the owner can make that decision.

---

# 13. Final Stop Condition

After completing the three findings and producing the final report:

STOP.

Leave the workspace changes uncommitted and unpushed.

Do not start the next remediation group.

Do not implement FND-06, FND-07, or FND-08.

Do not create a separate cleanup commit.

Do not attempt to publish or deploy anything.

The next action is an independent review of:

1. The complete source diff.
2. The exact Gradle filter enforcement.
3. The real test reports.
4. Configuration Cache behavior.
5. The two independent cleanup workflow steps.
6. Documentation consistency against the actual Firestore rules.
7. Preservation of all earlier security controls.

Only after the owner has reviewed and explicitly approved this first group may the second group be considered.