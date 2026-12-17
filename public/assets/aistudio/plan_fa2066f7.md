# StoryMotion — Approved Sequential Remediation Scope (A–C, FND06–FND08)

## 1. Mission and Expected Outcome

You are working on the StoryMotion project. Execute the approved remediation scope below across the two relevant repositories:

**Android application repository**
- `Mina990/StoryMotionCode`

**CDN repository**
- `Mina990/storymotion-cdn`

The objective is to close the identified documentation, security-disclosure, legacy-admin, Android release-configuration, and CDN validation gaps without disrupting existing application behavior, administrator functionality, Firebase authorization, or legacy story compatibility.

This is an approved execution scope. You may inspect and modify files necessary to complete the explicitly approved work. However, do not expand the scope or make consequential security, production, infrastructure, or repository-history changes without obtaining explicit approval.

The work must be evidence-driven. Do not report an item as complete merely because a file was edited or a command was started.

## 2. Mandatory Operating Rules

### 2.1 Establish the actual baseline first

Before modifying anything:

1. Identify the current branch and exact HEAD commit in each repository.
2. Confirm that you are inspecting the intended repositories.
3. Inspect the actual current files and implementation. Do not rely on old reports or assumed file contents.
4. Identify any changes already present in the repositories that may partially satisfy a finding.
5. Record the initial working-tree state.
6. Create a concise inventory of the files you expect to modify and explain why each is necessary.

If the actual repository state differs from the assumptions in this task, report the difference and adapt only where the approved objective remains unchanged.

Do not overwrite unrelated existing work.

### 2.2 Actions that are not authorized

You must not:

- Commit, push, or merge changes.
- Modify GitHub repository settings, branch protection, Actions secrets, variables, or environment configuration.
- Modify production Firebase settings, production data, authentication configuration, or deployed security rules.
- Deploy application or CDN content.
- Rewrite Git history, force-push, or delete historical commits.
- Introduce new third-party services, paid dependencies, or unnecessary infrastructure.
- Change application identity, Firebase project identity, package name, signing configuration, or canonical database selection.
- Make unrelated refactoring or formatting changes that increase the review surface.

The user will inspect the changes and handle Git operations manually.

If you discover a problem that requires one of these actions, explain the evidence, risk, and proposed remedy, then stop that specific action and request approval.

### 2.3 Evidence and reporting requirements

For every finding:

- Identify the original condition and its actual current state.
- Identify the exact files and relevant code/configuration.
- Explain the root cause, not merely the visible symptom.
- Make the smallest safe change that achieves the approved objective.
- Add or update regression tests where appropriate.
- Run the relevant tests and validations.
- Report the exact commands, exit codes, and meaningful results.
- Distinguish tests actually executed from tests merely inspected or recommended.
- Identify skipped tests and explain why they were skipped.
- Do not claim that a security property has been proven by a documentation change alone.
- Do not claim that a Release APK was runtime-tested unless an actual runtime test was performed.

If a test cannot be run in the available environment, state the limitation explicitly and provide the exact command needed for later verification.

---

# 3. Review Point A — Investigate the Additional Public Planning Artifact

## Target file

`Mina990/StoryMotionCode`:

`public/assets/aistudio/plan_b60e6cab.md`

This file was found in the reviewed commit even though it was not included in the expected six-file change inventory. Its presence requires investigation before deciding whether it belongs in the public repository.

The user does not currently know why this file was created.

## Required investigation

Determine:

1. Why was this file created?
2. What operation, workflow, tool, or activity most likely generated it?
3. Was it intentionally added as a public project document, or was it an AI Studio/internal planning artifact?
4. Is it referenced by any current source file, page, script, workflow, documentation, or application functionality?
5. Does it contain internal implementation details, operational information, identifiers, security-sensitive material, or other information that should not be publicly exposed?
6. Does it provide a genuine public benefit to StoryMotion contributors or users?
7. Is the information duplicated or outdated elsewhere?

Inspect references and relevant content rather than assuming that a file under `public/assets` is automatically required by the application.

Perform a targeted disclosure review, including relevant project identifiers, publisher identity information, Firebase configuration references, hashes, credentials, and internal planning details.

Do not claim that a comprehensive secret scan was performed unless you actually performed one using an appropriate method.

## Decision criteria

Choose the appropriate outcome based on evidence:

**Option 1 — Keep after sanitization**

If the file has genuine public value, retain it only after removing inappropriate internal or sensitive information. Preserve useful public documentation.

**Option 2 — Remove from the current public repository**

If it is merely an internal working artifact and has no legitimate public use, remove it from the current repository.

**Option 3 — Retain outside the public repository**

If it is useful internally but should not be public, recommend storing it in an appropriate private workspace. Moving it to another directory within the same public repository does not make it private.

Explain the chosen outcome and its evidence.

### Git history restriction

Removing a file from the current branch does not remove its contents from earlier Git commits.

Do not rewrite history. If you find evidence of an actual exposed secret or sensitive credential in historical commits, report the exact finding, its exposure implications, and the recommended containment steps. Obtain explicit approval before any history-rewriting action.

---

# 4. FND06 — Reduce Unnecessary Public Security Disclosures

Review the existing public disclosures in `Mina990/StoryMotionCode`.

## 4.1 Firebase SHA-256 disclosure

Find public documentation or other public-facing files containing the literal Firebase configuration SHA-256 value:

`c605a9849653aeb6fcc6cce9a4b906638daebc9a10547747630ddad21fa5d29d`

Where the literal value is unnecessary for public documentation, replace it with a reference to the configuration variable:

`EXPECTED_GOOGLE_SERVICES_SHA256`

The objective is to avoid publishing an unnecessary literal configuration fingerprint while preserving the actual validation mechanism and its correctness.

Important distinctions:

- Do not describe this SHA-256 value as a credential or secret unless evidence establishes that characterization.
- Do not weaken the Firebase configuration validator.
- Do not remove the hash comparison from executable validation code.
- Do not change the expected runtime value or its source of configuration.
- Do not change GitHub environment variables or secrets.
- Do not remove documentation needed by maintainers to configure or verify the project correctly.

If a literal value is necessary in a private operational context, explain that separately rather than weakening validation.

## 4.2 Publisher UID and email review

Review public occurrences of the publisher identity:

- UID: `PHA14vbeWyQHeUWPArrnNoDTBYq1`
- Email: `dr.developer.90@gmail.com`

Classify each occurrence by purpose.

Do not indiscriminately remove these identifiers.

Some identity information may be functionally required by:

- Firebase authentication or authorization logic.
- The current administrator verification mechanism.
- Application behavior.
- Explicitly documented publisher ownership or security checks.

Preserve occurrences required for correct functionality and authorization.

Remove or replace only unnecessary public disclosures, such as redundant copies in internal planning documents or unrelated public documentation.

For each retained occurrence, explain why it is required. For each removed or replaced occurrence, explain why it was unnecessary.

## 4.3 Regression checks

Add or update appropriate tests to ensure:

- The Firebase configuration validator still enforces the expected SHA-256 value.
- Public documentation does not unnecessarily expose the literal fingerprint.
- Required publisher identity references remain intact.
- Any sanitization of the planning artifact does not remove information required by current application behavior.

Do not write tests that merely search for a string without understanding whether its presence is functionally required.

## 4.4 Acceptance criteria

FND06 is complete only when:

- The public SHA-256 disclosures have been reviewed and unnecessary literal copies have been removed or replaced.
- Required publisher identity references remain functional.
- Unnecessary public UID/email copies have been addressed.
- The additional planning artifact has a documented, evidence-based disposition.
- Relevant regression tests pass.
- No Firebase runtime validation or authorization behavior has been weakened.

---

# 5. Review Point B — `/admins` Firestore Documentation and Regression Tests

## Objective

Correct the documentation and tests so they accurately represent the current Firestore rules without restricting future trusted administrator-management capabilities.

**Do not modify `firestore.rules` or Firebase configuration as part of this finding.**

## 5.1 Actual authorization logic

Inspect the actual current `firestore.rules`.

The current `isAdmin()` authorization predicate requires all of the following:

1. The request is authenticated: `request.auth != null`.
2. The authenticated UID matches the configured publisher UID:
   `PHA14vbeWyQHeUWPArrnNoDTBYq1`
3. The email verification claim is true:
   `request.auth.token.email_verified == true`
4. The authenticated email matches:
   `dr.developer.90@gmail.com`

The current `/admins/{adminUid}` document-read rule is:

```javascript
allow get: if isAdmin() && isValidId(adminUid) && request.auth.uid == adminUid;
```

The current collection-level restrictions are:

```javascript
allow list: if false;
allow create: if false;
allow update: if false;
allow delete: if false;
```

Verify these statements against the actual current rules before making changes. If the rules have changed, report the discrepancy and document the actual implementation rather than copying stale assumptions.

## 5.2 Correct the documentation

Review:

`schema/README.md`

Correct any description of `/admins/{adminUid}` that omits one of the three read conditions:

- `isAdmin()`
- `isValidId(adminUid)`
- `request.auth.uid == adminUid`

The documentation must clearly distinguish:

**Application authorization**

The `/admins` collection is not the authorization source used by `isAdmin()` if the actual implementation does not consult it.

**Optional diagnostic read**

A permitted `get` operation is an optional diagnostic capability, not a prerequisite for publishing stories or using the application's administrator authorization mechanism.

**Client-side write restrictions**

The current Firestore rules deny client-side `list`, `create`, `update`, and `delete` operations on `/admins`.

## 5.3 Preserve future trusted administrator management

This distinction is essential.

The current denial of client-side writes must not be documented as a permanent prohibition on administrator-record management throughout the entire system.

A future implementation may need to create or update administrator records through an appropriately trusted server-side mechanism, such as a controlled backend using Firebase Admin SDK, if that mechanism is later designed and authorized.

However:

- Do not assume such a mechanism currently exists.
- Do not introduce one as part of this task.
- Do not weaken client-side Firestore restrictions.
- Do not imply that a trusted server-side operation bypasses all authorization, audit, or operational safeguards.
- Do not make future administrator management dependent on enabling untrusted client writes.

The documentation should accurately describe current behavior while remaining neutral about future trusted implementation choices.

## 5.4 Strengthen regression tests

Review the existing FND05 tests and improve them as necessary.

Tests should verify the actual rules, not merely compare a few documentation strings.

At minimum, verify:

1. The actual `isAdmin()` predicate contains the expected authentication and publisher identity requirements.
2. `/admins` is not accidentally introduced as a dependency inside `isAdmin()`.
3. The `/admins/{adminUid}` `get` rule includes all three required conditions.
4. The documentation accurately describes those conditions.
5. `list`, `create`, `update`, and `delete` remain denied for the client.
6. The documentation does not incorrectly claim that administrator records must be manually provisioned before publishing.
7. The documentation does not imply that future trusted server-side administrator management is prohibited.

Prefer structural inspection or robust parsing of the rules over brittle tests that only search for isolated text fragments.

Do not modify the actual rules to make the tests pass.

## 5.5 Acceptance criteria

FND05/B is complete only when:

- Documentation accurately reflects the current rules.
- All three read conditions are covered by regression tests.
- All four client-side prohibited operations remain covered.
- Future trusted administrator-management capabilities are not incorrectly ruled out.
- `firestore.rules` remains unchanged.
- Firebase configuration remains unchanged.
- Relevant tests pass.

---

# 6. Review Point C — R8, ProGuard, and Release Configuration Accuracy

## Objective

Correct the security documentation and verify the actual Android Release minification configuration.

The user explicitly requires:

**Every actual Release configuration must have `isMinifyEnabled = true`.**

This requirement applies to all Release build types and Release variants/flavors that actually exist in the project.

It does not require enabling minification in Debug.

## 6.1 Inspect every relevant Android build configuration

Inspect the complete relevant configuration, including:

- `app/build.gradle.kts`
- All product flavors, if any.
- All build types, if any.
- Variant-specific configuration.
- Any convention plugins or Gradle logic that can override minification.
- The effective configuration for each generated Release variant.

Do not inspect only one occurrence of `isMinifyEnabled`.

Produce an inventory of all actual Release variants and their effective minification settings.

Verify that every Release variant has minification enabled.

If a Release variant is found with minification disabled, do not silently change it. Report the exact variant, configuration source, and impact, then request approval before changing build behavior.

## 6.2 Inspect the actual ProGuard/R8 rules

Review the real ProGuard/R8 configuration and any generated consumer rules.

The currently observed rules include:

```proguard
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep @androidx.annotation.Keep class * { *; }
```

The previous security documentation also claimed broad retention of:

`com.storymotion.app.model.**`

and described Moshi adapters and DTO retention in a way that may not match the actual configuration.

Verify every claim against the actual files and generated rules.

Specifically:

1. Determine whether a broad `com.storymotion.app.model.**` keep rule actually exists.
2. Inspect the use of `@Keep`.
3. Inspect Moshi code generation/KSP configuration.
4. Identify whether generated Moshi adapters supply targeted consumer rules.
5. Distinguish explicit project ProGuard rules from generated dependency/consumer rules.
6. Avoid claiming that every DTO or adapter is retained unless the effective rules establish that.

Do not add broad keep rules merely to make documentation match an old claim.

## 6.3 Correct `SECURITY_REVIEW.md` comprehensively

Review the entire file, not just the previously identified lines.

Correct every stale statement about:

- `isMinifyEnabled`.
- Release obfuscation or minification status.
- Broad model-package keep rules.
- Moshi adapter retention.
- R8 configuration.
- Release validation evidence.

The updated report must distinguish:

**Configuration evidence**

What the Gradle configuration and effective Release variants actually establish.

**Build evidence**

Whether a Release build was successfully produced with the relevant configuration.

**Runtime evidence**

Whether the resulting minified Release APK was actually installed and exercised.

A successful Gradle build is not proof of successful runtime behavior after R8 optimization.

Do not claim runtime smoke testing unless it was actually performed.

## 6.4 Scope restriction

This task is a documentation and verification correction.

Do not change:

- R8 settings.
- ProGuard rules.
- Moshi/KSP configuration.
- Release signing configuration.
- Application package identity.
- Build variant behavior.

If the investigation reveals a genuine defect requiring one of these changes, report it separately with evidence and request approval.

## 6.5 Acceptance criteria

Point C is complete only when:

- Every actual Release variant is inventoried.
- Every Release variant is verified to use `isMinifyEnabled = true`.
- Debug is not unnecessarily changed.
- Actual ProGuard/R8 and generated Moshi rules are correctly understood.
- All stale R8 claims throughout `SECURITY_REVIEW.md` are corrected.
- Build and runtime evidence are clearly distinguished.
- No unapproved build configuration or signing changes are made.

---

# 7. FND07 — Legacy Admin Panel Personal Access Token Handling

## Target repository

`Mina990/StoryMotionCode`

## Target file

`public/assets/aistudio/admin_01653fc0.html`

## Objective

Investigate and eliminate the legacy GitHub Personal Access Token (`sm_gh_token`) storage path without breaking the current administrator panel.

The current modern administrator panel, including:

`admin.html`

must remain unaffected.

## 7.1 Required investigation

Inspect all uses and references of:

`sm_gh_token`

Determine:

1. Whether the legacy token path is still used by the current administrator interface.
2. Whether the legacy HTML file is still reachable or referenced.
3. Whether the token is stored in `localStorage`.
4. Whether any code reads the token and uses it for GitHub API requests.
5. Whether any workflow or documentation encourages users to paste or store a personal access token in browser storage.
6. Whether removing the legacy path could break a currently supported workflow.

Do not assume that the file is unused merely because its name appears old.

Trace its references and actual execution paths.

## 7.2 Required remediation

If the legacy path is not required by the current supported administrator interface:

- Remove or disable the legacy PAT storage behavior.
- Eliminate code paths that encourage storing `sm_gh_token` in `localStorage`.
- Remove obsolete UI instructions that tell users to paste a personal token into the browser.
- Remove obsolete token-reading behavior that is no longer needed.
- Preserve unrelated functionality and useful documentation.

If the legacy file has a legitimate remaining use, explain it and choose the smallest safe remediation that prevents insecure PAT storage without breaking that use.

Do not introduce a replacement token-storage mechanism.

Do not embed any real PAT, GitHub credential, or other secret in source code.

Do not change `admin.html` behavior or its supported authentication flow.

## 7.3 Regression tests

Add or update tests to verify:

- No active legacy code path encourages PAT storage in `localStorage`.
- No obsolete `sm_gh_token` read/write path remains active.
- The current `admin.html` is not accidentally modified or broken.
- Relevant administrator-panel validation continues to pass.

A raw string search alone is insufficient if the identifier remains in a harmless migration note or historical explanation. Classify actual executable uses separately from harmless references.

## 7.4 Acceptance criteria

FND07 is complete only when:

- The legacy token flow has been traced and documented.
- Insecure legacy PAT storage is removed or safely disabled.
- No current supported workflow is broken.
- `admin.html` remains unaffected.
- Relevant tests pass.

---

# 8. FND08 — CDN Story Validation Workflow

## Target repository

`Mina990/storymotion-cdn`

This finding concerns the CDN repository, not the Android application repository.

## Objective

Ensure that changes to story manifests and schema-relevant files trigger actual automated validation in the CDN repository.

The intended workflow file is:

`.github/workflows/validate-stories.yml`

## 8.1 Inspect the existing CDN architecture first

Before implementing the workflow, inspect:

- Current story directory structure.
- Existing story manifests.
- Schema versions and compatibility requirements.
- Existing validation scripts.
- Existing GitHub Actions workflows.
- Existing workflow triggers and permissions.
- Existing hash/checksum validation logic.
- Legacy stories and their manifest formats.
- How Android currently consumes CDN story data.

Identify the canonical validation command and its actual behavior.

Do not create a second competing validator if a suitable validator already exists.

Do not assume that every legacy story must be migrated to a newer schema.

## 8.2 Schema compatibility

The validation must correctly account for the project's supported schema versions, including Schema v2 and v3 where applicable.

Verify:

- Valid current-schema stories remain accepted.
- Valid legacy stories remain compatible.
- Incomplete manifests are rejected when required fields are missing.
- Hash mismatches are detected.
- Unsupported schema versions are handled explicitly.
- Optional fields remain optional where the schema defines them as optional.

Do not silently weaken validation to preserve invalid stories.

Do not silently migrate or rewrite existing story content.

If an existing legacy story fails because of a genuine compatibility issue, report the exact story and failure. Do not modify its content without authorization unless the approved remediation clearly requires and permits that specific correction.

## 8.3 Implement or repair the workflow

Install or correct:

`.github/workflows/validate-stories.yml`

The workflow must:

1. Trigger on the relevant pull request and push events.
2. Trigger when story manifests, story assets relevant to validation, schemas, or validation scripts change.
3. Include appropriate manual execution support if consistent with the repository's existing workflow conventions.
4. Invoke the repository's canonical validator.
5. Fail the workflow when validation fails.
6. Avoid requiring unnecessary secrets.
7. Use least-privilege GitHub Actions permissions.
8. Avoid unnecessary write permissions.
9. Avoid broad path filters that cause validation to be skipped when a relevant schema or validator file changes.
10. Avoid unrelated workflows or deployment behavior.

Inspect the actual GitHub Actions workflow syntax and ensure the workflow is valid.

If the validator needs additional dependencies, install only what is necessary and pin versions appropriately where feasible.

## 8.4 Required validation scenarios

Demonstrate the validator's behavior against controlled test fixtures or safe temporary copies.

At minimum, test:

| Scenario | Expected result |
|---|---|
| Valid supported-schema story | Pass |
| Valid legacy story | Pass |
| Incomplete manifest | Fail |
| Hash mismatch | Fail |
| Unsupported schema version | Fail or produce the explicitly defined unsupported-version result |

Do not corrupt or overwrite production story content to perform negative tests.

Use temporary fixtures or isolated copies.

Verify that the workflow actually invokes the validator when relevant files change. A YAML file existing in the repository is not sufficient proof.

## 8.5 Acceptance criteria

FND08 is complete only when:

- The actual CDN schema and validation architecture have been inspected.
- The workflow exists and has correct triggers.
- Relevant manifest, schema, and validator changes trigger validation.
- Valid legacy stories remain compatible.
- Invalid/incomplete stories and hash mismatches are detected.
- GitHub Actions permissions follow least privilege.
- Relevant tests pass.
- No CDN deployment or production content modification has occurred.

---

# 9. Cross-Finding Integration and Regression Review

After completing the individual findings, perform a cross-finding review.

Check for conflicts between:

- FND06 public disclosure cleanup and required Firebase/publisher identity behavior.
- Point A planning-artifact disposition and any FND06 documentation changes.
- Point B documentation and the actual Firestore authorization implementation.
- Point C documentation and effective Release build configuration.
- FND07 legacy admin cleanup and current `admin.html` behavior.
- FND08 workflow triggers and existing CDN validation/deployment workflows.

Verify that the combined changes do not introduce:

- Weaker Firebase validation.
- Weaker Firestore authorization.
- Client-side administrator write permissions.
- Unintended R8 configuration changes.
- New public secrets or credentials.
- Broken administrator authentication.
- Broken legacy story compatibility.
- Unintended CDN deployment triggers.
- Unnecessary GitHub Actions permissions.

Run the relevant existing test suites, not only the new tests.

Do not delete existing tests simply because they fail after a change. Investigate the failure and determine whether the implementation or the test is incorrect.

---

# 10. Final Evidence Package

Provide a structured final report with the following sections.

## A. Executive summary

For each item, state one of:

- Completed and verified.
- Implemented but partially verified.
- Blocked.
- Not changed — approval required.

Do not use a generic "all done" statement if any item remains unverified.

## B. Baseline and repository identity

For each repository, report:

- Repository name.
- Initial branch.
- Initial HEAD commit.
- Final branch.
- Final HEAD commit.
- Whether any unrelated working-tree changes were present.
- Confirmation that no commit or push was performed.

## C. Finding-by-finding evidence

For A, FND06, B, C, FND07, and FND08, report:

1. Original finding.
2. Actual evidence found.
3. Root cause.
4. Files changed.
5. Exact change made.
6. Tests added or updated.
7. Exact commands executed.
8. Test results and exit codes.
9. Remaining risks or limitations.
10. Acceptance criteria status.

## D. File change inventory

List every modified, added, or deleted file, grouped by repository.

For each file, explain:

- Why it changed.
- Which finding it addresses.
- Whether it affects runtime behavior, documentation, tests, or CI.

Highlight any file that was not in the initial expected change inventory.

Do not conceal incidental changes.

## E. Security and compatibility confirmation

Explicitly confirm, based on inspection and evidence:

- Firebase rules were not modified.
- Firebase production configuration was not modified.
- No production data was modified.
- Release signing configuration was not modified.
- Application identity was not changed.
- No unapproved R8/ProGuard changes were made.
- Current administrator functionality remains intact.
- No active legacy PAT storage path remains, if FND07 is declared complete.
- CDN legacy story compatibility was tested.
- No deployment occurred.
- No commit, push, or merge occurred.

If any statement is not true, disclose it prominently and explain why.

## F. Remaining decisions for the user

List only decisions that genuinely require user approval.

For each decision, explain:

- What was discovered.
- Why it cannot safely be decided within the approved scope.
- Available options.
- Your evidence-based recommendation.
- The consequence of each option.

Do not ask the user to approve routine changes already explicitly authorized by this task.

## G. Final readiness assessment

Conclude with a precise assessment of whether the approved scope is ready for user review.

Do not claim that a GitHub PR check passed if no PR check actually ran.

Do not claim that a CDN workflow was validated on GitHub merely because its YAML was inspected or a local validator passed.

Separate local test evidence from actual GitHub Actions execution evidence.

---

# 11. Final Instruction

Proceed systematically and preserve the existing project architecture.

The priority is not to maximize the number of modified files. The priority is to close the approved findings with the smallest safe changes and strong regression evidence.

When a finding reveals a larger architectural issue, document it separately instead of silently expanding the task.

Do not make irreversible or production-impacting decisions on the user's behalf.

Complete the approved work, provide the full evidence package, and leave all Git operations to the user.