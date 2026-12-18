import test from "node:test";
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WORKFLOW_PATH = path.resolve(__dirname, "..", ".github", "workflows", "ci.yml");

function parseScalar(raw) {
  const trimmed = raw.trim();
  if (trimmed === "true") return true;
  if (trimmed === "false") return false;
  if (trimmed === "null") return null;
  if (/^-?\d+$/.test(trimmed)) return Number(trimmed);
  if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
    const inner = trimmed.slice(1, -1).trim();
    if (!inner) return [];
    return inner.split(",").map((item) => parseScalar(item));
  }
  if (
    (trimmed.startsWith('"') && trimmed.endsWith('"')) ||
    (trimmed.startsWith("'") && trimmed.endsWith("'"))
  ) {
    return trimmed.slice(1, -1);
  }
  return trimmed;
}

function stripInlineComment(line) {
  let quote = null;
  for (let i = 0; i < line.length; i += 1) {
    const ch = line[i];
    if (quote) {
      if (ch === quote && line[i - 1] !== "\\") quote = null;
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
    } else if (ch === "#" && (i === 0 || /\s/.test(line[i - 1]))) {
      return line.slice(0, i);
    }
  }
  return line;
}

function parseWorkflowYaml(yamlText) {
  const rawLines = yamlText.split(/\r?\n/);
  const lines = [];
  for (const raw of rawLines) {
    const noComment = stripInlineComment(raw);
    if (!noComment.trim()) continue;
    const indent = noComment.match(/^ */)[0].length;
    lines.push({ indent, text: noComment.trimEnd() });
  }

  let index = 0;

  function parseBlockScalar(parentIndent, style) {
    const chunks = [];
    let baseIndent = null;
    while (index < lines.length) {
      const entry = lines[index];
      if (entry.indent <= parentIndent) break;
      if (baseIndent === null) baseIndent = entry.indent;
      chunks.push(entry.text.slice(baseIndent));
      index += 1;
    }
    return style.startsWith(">") ? chunks.join(" ") : chunks.join("\n");
  }

  function parseNode(expectedIndent) {
    if (index >= lines.length) return {};
    const first = lines[index];
    if (first.indent < expectedIndent) return {};
    if (first.text.trimStart().startsWith("- ")) {
      return parseSequence(first.indent);
    }
    return parseMapping(first.indent);
  }

  function parseSequence(seqIndent) {
    const arr = [];
    while (index < lines.length) {
      const entry = lines[index];
      if (entry.indent < seqIndent) break;
      if (entry.indent > seqIndent || !entry.text.trimStart().startsWith("- ")) break;

      const afterDash = entry.text.slice(seqIndent + 2);
      const itemContentIndent = seqIndent + 2;
      index += 1;

      if (!afterDash.trim()) {
        arr.push(parseNode(itemContentIndent));
        continue;
      }

      const colonIdx = afterDash.indexOf(":");
      if (colonIdx !== -1 && (colonIdx === afterDash.length - 1 || afterDash[colonIdx + 1] === " ")) {
        const key = afterDash.slice(0, colonIdx).trim();
        const rest = afterDash.slice(colonIdx + 1).trim();
        const obj = {};
        if (!rest) {
          obj[key] = parseNode(itemContentIndent + 1);
        } else if (rest === "|" || rest === "|-" || rest === ">" || rest === ">-") {
          obj[key] = parseBlockScalar(itemContentIndent, rest);
        } else {
          obj[key] = parseScalar(rest);
        }
        while (index < lines.length && lines[index].indent === itemContentIndent) {
          const sibling = lines[index].text.trimStart();
          if (sibling.startsWith("- ")) break;
          Object.assign(obj, parseMapping(itemContentIndent));
        }
        arr.push(obj);
      } else {
        arr.push(parseScalar(afterDash));
      }
    }
    return arr;
  }

  function parseMapping(mapIndent) {
    const obj = {};
    while (index < lines.length) {
      const entry = lines[index];
      if (entry.indent < mapIndent) break;
      if (entry.indent > mapIndent) {
        throw new Error(`Unexpected indentation near: ${entry.text}`);
      }
      const trimmed = entry.text.trimStart();
      if (trimmed.startsWith("- ")) break;
      const colonIdx = trimmed.indexOf(":");
      if (colonIdx === -1) {
        throw new Error(`Expected key:value near: ${entry.text}`);
      }
      const key = trimmed.slice(0, colonIdx).trim();
      const rest = trimmed.slice(colonIdx + 1).trim();
      index += 1;

      if (!rest) {
        if (index < lines.length && lines[index].indent > mapIndent) {
          obj[key] = parseNode(lines[index].indent);
        } else {
          obj[key] = null;
        }
      } else if (rest === "|" || rest === "|-" || rest === ">" || rest === ">-") {
        obj[key] = parseBlockScalar(mapIndent, rest);
      } else {
        obj[key] = parseScalar(rest);
      }
    }
    return obj;
  }

  return parseMapping(0);
}

function evaluateJobIf(expr, ctx) {
  if (!expr) return true;
  let jsExpr = String(expr)
    .replace(/github\.event_name/g, JSON.stringify(ctx.event_name))
    .replace(/github\.ref/g, JSON.stringify(ctx.ref));
  // Strict safety check: allow only literals, parens, &&, ||, ==, !=, spaces.
  if (!/^[\s()&|=!'"A-Za-z0-9_./-]+$/.test(jsExpr)) {
    throw new Error(`Unsupported workflow expression: ${expr}`);
  }
  return Boolean(Function(`"use strict"; return (${jsExpr});`)());
}

test("ci.yml enforces strict least-privilege permissions, zero pull_request_target, and branch triggers", () => {
  const yamlText = fs.readFileSync(WORKFLOW_PATH, "utf8");
  const workflow = parseWorkflowYaml(yamlText);

  assert.deepEqual(workflow.permissions, { contents: "read" });
  assert.equal("pull_request_target" in workflow.on, false);
  assert.deepEqual(workflow.on.push.branches, ["main"]);
  assert.equal("pull_request" in workflow.on, true);
  assert.equal("workflow_dispatch" in workflow.on, true);
});

test("ci.yml event and ref matrix strictly isolates untrusted PRs and non-main refs from protected Firebase secrets", () => {
  const workflow = parseWorkflowYaml(fs.readFileSync(WORKFLOW_PATH, "utf8"));
  const { jobs } = workflow;

  assert.ok(jobs["android-pr-checks"]);
  assert.ok(jobs["workflow-dispatch-ref-guard"]);
  assert.ok(jobs.android);

  const scenarios = [
    {
      name: "fork pull_request",
      ctx: { event_name: "pull_request", ref: "refs/pull/15/merge" },
      expectPrChecks: true,
      expectDispatchGuard: false,
      expectProtectedAndroid: false,
    },
    {
      name: "same-repo branch pull_request",
      ctx: { event_name: "pull_request", ref: "refs/pull/16/merge" },
      expectPrChecks: true,
      expectDispatchGuard: false,
      expectProtectedAndroid: false,
    },
    {
      name: "non-main push",
      ctx: { event_name: "push", ref: "refs/heads/feature/security-test" },
      expectPrChecks: false,
      expectDispatchGuard: false,
      expectProtectedAndroid: false,
    },
    {
      name: "non-main workflow_dispatch",
      ctx: { event_name: "workflow_dispatch", ref: "refs/heads/feature/security-test" },
      expectPrChecks: false,
      expectDispatchGuard: true,
      expectProtectedAndroid: false,
    },
    {
      name: "main push",
      ctx: { event_name: "push", ref: "refs/heads/main" },
      expectPrChecks: false,
      expectDispatchGuard: false,
      expectProtectedAndroid: true,
    },
    {
      name: "main workflow_dispatch",
      ctx: { event_name: "workflow_dispatch", ref: "refs/heads/main" },
      expectPrChecks: false,
      expectDispatchGuard: false,
      expectProtectedAndroid: true,
    },
  ];

  for (const scenario of scenarios) {
    assert.equal(
      evaluateJobIf(jobs["android-pr-checks"].if, scenario.ctx),
      scenario.expectPrChecks,
      `android-pr-checks mismatch for ${scenario.name}`
    );
    assert.equal(
      evaluateJobIf(jobs["workflow-dispatch-ref-guard"].if, scenario.ctx),
      scenario.expectDispatchGuard,
      `workflow-dispatch-ref-guard mismatch for ${scenario.name}`
    );
    assert.equal(
      evaluateJobIf(jobs.android.if, scenario.ctx),
      scenario.expectProtectedAndroid,
      `android mismatch for ${scenario.name}`
    );
  }
});

test("secret-free PR and auxiliary jobs contain zero environments or Firebase secret references", () => {
  const workflow = parseWorkflowYaml(fs.readFileSync(WORKFLOW_PATH, "utf8"));

  for (const jobName of ["android-pr-checks", "workflow-dispatch-ref-guard", "schema", "firestore-emulator"]) {
    const job = workflow.jobs[jobName];
    assert.ok(job, `Missing job ${jobName}`);
    assert.equal(job.environment, undefined, `Job ${jobName} must not attach any environment`);
    const serialized = JSON.stringify(job);
    assert.equal(/GOOGLE_SERVICES_JSON/.test(serialized), false, `Job ${jobName} references Firebase secrets`);
    assert.equal(/EXPECTED_GOOGLE_SERVICES_SHA256/.test(serialized), false, `Job ${jobName} references SHA var`);
    assert.equal(/ci-firebase-config/.test(serialized), false, `Job ${jobName} references protected environment`);
  }

  const prSerialized = JSON.stringify(workflow.jobs["android-pr-checks"]);
  assert.match(prSerialized, /:app:assembleDebug/);
  assert.match(prSerialized, /Missing app\/google-services\.json/);
  assert.match(prSerialized, /npm run test:gradle-guard/);
  assert.match(
    prSerialized,
    /:app:testDebugUnitTest --tests 'com\.storymotion\.app\.\*' -Pstorymotion\.allowMissingGoogleServicesForUnitTests=true/
  );
});

test("protected android job enforces ci-firebase-config, runtime ref guard, SHA-256 enforcement, Release pre-checks without signing secrets, and always cleanup", () => {
  const workflow = parseWorkflowYaml(fs.readFileSync(WORKFLOW_PATH, "utf8"));
  const androidJob = workflow.jobs.android;

  assert.equal(androidJob.environment, "ci-firebase-config");
  assert.ok(Array.isArray(androidJob.steps));

  const runtimeGuardStep = androidJob.steps.find(
    (s) => typeof s.run === "string" && s.run.includes("GITHUB_REF") && s.run.includes("refs/heads/main")
  );
  assert.ok(runtimeGuardStep, "Missing explicit runtime GITHUB_REF/GITHUB_EVENT_NAME guard step");

  const provisionFirebaseStep = androidJob.steps.find(
    (s) =>
      typeof s.run === "string" &&
      s.run.includes("scripts/validate-firebase-config.mjs --provision-ci app/google-services.json --require-expected-sha256")
  );
  assert.ok(provisionFirebaseStep, "Missing mandatory --require-expected-sha256 Firebase provision step");
  assert.equal(
    provisionFirebaseStep.env?.GOOGLE_SERVICES_JSON,
    "${{ secrets.GOOGLE_SERVICES_JSON }}"
  );
  assert.equal(
    provisionFirebaseStep.env?.GOOGLE_SERVICES_JSON_BASE64,
    "${{ secrets.GOOGLE_SERVICES_JSON_BASE64 }}"
  );
  assert.equal(
    provisionFirebaseStep.env?.EXPECTED_GOOGLE_SERVICES_SHA256,
    "${{ vars.EXPECTED_GOOGLE_SERVICES_SHA256 }}"
  );

  const keystoreStep = androidJob.steps.find(
    (s) =>
      typeof s.run === "string" &&
      s.run.includes("scripts/provision-ci-debug-keystore.mjs --provision-ci debug.keystore")
  );
  assert.ok(keystoreStep, "Missing ephemeral CI debug keystore provision step");

  const releaseStep = androidJob.steps.find(
    (s) => typeof s.run === "string" && s.run.includes(":app:processReleaseGoogleServices")
  );
  assert.ok(releaseStep, "Missing Release signing-secret-free verification step");
  for (const task of [
    ":app:processReleaseGoogleServices",
    ":app:compileReleaseKotlin",
    ":app:compileReleaseJavaWithJavac",
    ":app:minifyReleaseWithR8",
    ":app:bundleReleaseResources",
    ":app:lintVitalRelease",
  ]) {
    assert.ok(releaseStep.run.includes(task), `Missing Release verification task ${task}`);
  }
  // Ensure signed Release APK/AAB packaging is not invoked without upload keystore secrets.
  assert.equal(/assembleRelease|bundleRelease(?![A-Za-z])|packageRelease/.test(releaseStep.run), false);

  const firebaseCleanupCmd = "node scripts/validate-firebase-config.mjs --cleanup-ci app/google-services.json";
  const keystoreCleanupCmd = "node scripts/provision-ci-debug-keystore.mjs --cleanup-ci debug.keystore";

  // Ensure the old combined multi-command cleanup step no longer exists.
  const combinedCleanupStep = androidJob.steps.find(
    (s) =>
      typeof s.run === "string" &&
      s.run.includes("validate-firebase-config.mjs --cleanup-ci") &&
      s.run.includes("provision-ci-debug-keystore.mjs --cleanup-ci")
  );
  assert.equal(combinedCleanupStep, undefined, "Cleanup commands must not share a single step");

  const firebaseCleanupSteps = androidJob.steps.filter(
    (s) => typeof s.run === "string" && s.run.includes("validate-firebase-config.mjs --cleanup-ci")
  );
  assert.equal(firebaseCleanupSteps.length, 1, "Expected exactly one Firebase cleanup step");
  const firebaseCleanupStep = firebaseCleanupSteps[0];
  assert.equal(firebaseCleanupStep.if, "always()");
  assert.equal(firebaseCleanupStep.run.trim(), firebaseCleanupCmd);
  assert.equal(firebaseCleanupStep["continue-on-error"], undefined);
  assert.equal(/\|\|\s*true\b/.test(firebaseCleanupStep.run), false);

  const keystoreCleanupSteps = androidJob.steps.filter(
    (s) => typeof s.run === "string" && s.run.includes("provision-ci-debug-keystore.mjs --cleanup-ci")
  );
  assert.equal(keystoreCleanupSteps.length, 1, "Expected exactly one debug keystore cleanup step");
  const keystoreCleanupStep = keystoreCleanupSteps[0];
  assert.equal(keystoreCleanupStep.if, "always()");
  assert.equal(keystoreCleanupStep.run.trim(), keystoreCleanupCmd);
  assert.equal(keystoreCleanupStep["continue-on-error"], undefined);
  assert.equal(/\|\|\s*true\b/.test(keystoreCleanupStep.run), false);

  const firebaseIdx = androidJob.steps.indexOf(firebaseCleanupStep);
  const keystoreIdx = androidJob.steps.indexOf(keystoreCleanupStep);
  const gradleGuardIdx = androidJob.steps.findIndex(
    (s) => typeof s.run === "string" && s.run.includes("npm run test:gradle-guard")
  );
  const uploadIdx = androidJob.steps.findIndex(
    (s) => typeof s.uses === "string" && s.uses.startsWith("actions/upload-artifact@")
  );
  assert.ok(gradleGuardIdx !== -1 && firebaseIdx > gradleGuardIdx && keystoreIdx > gradleGuardIdx);
  assert.ok(uploadIdx !== -1 && firebaseIdx < uploadIdx && keystoreIdx < uploadIdx);
  assert.equal(androidJob.steps[uploadIdx].if, "always()");
});

test("FND-04 local simulation: independent cleanup attempt still removes CI-owned keystore when Firebase cleanup fails visibly", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fnd04-cleanup-"));
  const validateScript = path.resolve(__dirname, "validate-firebase-config.mjs");
  const keystoreScript = path.resolve(__dirname, "provision-ci-debug-keystore.mjs");
  try {
    // Seed an unowned google-services file (no CI ownership env -> cleanup must refuse & exit non-zero)
    const configPath = path.join(tmpDir, "google-services.json");
    fs.writeFileSync(configPath, '{"preExisting":true}\n', "utf8");

    // Seed a CI-owned debug keystore with valid ownership metadata via GITHUB_ENV
    const keystorePath = path.join(tmpDir, "debug.keystore");
    const githubEnvFile = path.join(tmpDir, "github.env");
    fs.writeFileSync(githubEnvFile, "", "utf8");
    execFileSync(process.execPath, [keystoreScript, "--provision-ci", keystorePath], {
      env: { ...process.env, GITHUB_ENV: githubEnvFile },
      encoding: "utf8",
    });
    assert.ok(fs.existsSync(keystorePath), "Expected ephemeral keystore to be provisioned");

    const parsedEnv = { ...process.env };
    for (const line of fs.readFileSync(githubEnvFile, "utf8").split(/\r?\n/)) {
      if (!line) continue;
      const eq = line.indexOf("=");
      if (eq > 0) {
        parsedEnv[line.slice(0, eq)] = line.slice(eq + 1);
      }
    }

    // Step 1 (simulated if: always() step): Firebase cleanup fails closed (non-zero, not suppressed)
    const step1 = spawnSync(process.execPath, [validateScript, "--cleanup-ci", configPath], {
      env: parsedEnv,
      encoding: "utf8",
    });
    assert.notEqual(step1.status, 0, "Expected Firebase cleanup to fail closed when ownership metadata is missing");
    assert.match(step1.stderr, /CI ownership metadata missing/);
    assert.equal(fs.existsSync(configPath), true, "Pre-existing unowned config must remain untouched");

    // Step 2 (simulated independent if: always() step): keystore cleanup still executes and succeeds
    const step2 = spawnSync(process.execPath, [keystoreScript, "--cleanup-ci", keystorePath], {
      env: parsedEnv,
      encoding: "utf8",
    });
    assert.equal(step2.status, 0, `Expected keystore cleanup to succeed independently:\n${step2.stderr}`);
    assert.equal(fs.existsSync(keystorePath), false, "CI-owned keystore should still be removed");
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("firestore-emulator job pins firebase-tools@16.0.0 with JDK 25 and Node 22 while Android jobs remain on JDK 21", () => {
  const workflow = parseWorkflowYaml(fs.readFileSync(WORKFLOW_PATH, "utf8"));

  // Ensure Android build and PR jobs stay strictly isolated on JDK 21
  for (const androidJobName of ["android-pr-checks", "android"]) {
    const androidJob = workflow.jobs[androidJobName];
    assert.ok(androidJob, `Missing job ${androidJobName}`);
    const androidJavaStep = androidJob.steps.find((s) => s.uses && s.uses.startsWith("actions/setup-java@"));
    assert.equal(androidJavaStep?.with?.["java-version"], "21", `${androidJobName} must remain on JDK 21`);
  }

  const emuJob = workflow.jobs["firestore-emulator"];
  assert.ok(emuJob, "Missing firestore-emulator job");

  const javaStep = emuJob.steps.find((s) => s.uses && s.uses.startsWith("actions/setup-java@"));
  assert.equal(javaStep?.with?.["java-version"], "25");
  assert.equal(javaStep?.with?.distribution, "temurin");

  const nodeStep = emuJob.steps.find((s) => s.uses && s.uses.startsWith("actions/setup-node@"));
  assert.equal(nodeStep?.with?.["node-version"], "22");

  const serialized = JSON.stringify(emuJob);
  assert.match(serialized, /npm install -g firebase-tools@16\.0\.0\b/);
  assert.doesNotMatch(serialized, /npm install -g firebase-tools(?!@\d+\.\d+\.\d+)/);

  const preflightStep = emuJob.steps.find(
    (s) =>
      typeof s.run === "string" &&
      s.run.includes("firebase --version") &&
      s.run.includes("java -version") &&
      s.run.includes("node -v")
  );
  assert.ok(preflightStep, "Missing runtime version preflight step before emulator execution");
  assert.match(preflightStep.run, /16\.0\.0/);
  assert.match(preflightStep.run, /-lt 25/);

  const execStep = emuJob.steps.find(
    (s) =>
      typeof s.run === "string" &&
      s.run.includes("firebase emulators:exec") &&
      s.run.includes("--only auth,firestore") &&
      s.run.includes("--project storymotion-1d8cb") &&
      s.run.includes("npm run test:rules && npm run test:studio")
  );
  assert.ok(execStep, "Missing firebase emulators:exec step running test:rules and test:studio");
});

function extractBraceBlock(source, headerRegex) {
  const match = headerRegex.exec(source);
  if (!match) return null;
  const openBraceIdx = match.index + match[0].length - 1;
  if (source[openBraceIdx] !== "{") return null;
  let depth = 0;
  let inSingle = false;
  let inDouble = false;
  for (let i = openBraceIdx; i < source.length; i += 1) {
    const ch = source[i];
    const prev = source[i - 1];
    if (inSingle) {
      if (ch === "'" && prev !== "\\") inSingle = false;
      continue;
    }
    if (inDouble) {
      if (ch === '"' && prev !== "\\") inDouble = false;
      continue;
    }
    if (ch === "'") {
      inSingle = true;
      continue;
    }
    if (ch === '"') {
      inDouble = true;
      continue;
    }
    if (ch === "{") depth += 1;
    if (ch === "}") {
      depth -= 1;
      if (depth === 0) {
        return source.slice(openBraceIdx + 1, i);
      }
    }
  }
  return null;
}

test("FND-05 / Point B: schema/README.md accurately reflects firestore.rules isAdmin(), all 3 /admins get conditions, and client-vs-server neutrality", () => {
  const rulesPath = path.resolve(__dirname, "..", "firestore.rules");
  const schemaReadmePath = path.resolve(__dirname, "..", "schema", "README.md");

  const rulesText = fs.readFileSync(rulesPath, "utf8");
  const readmeText = fs.readFileSync(schemaReadmePath, "utf8");

  const isAdminBody = extractBraceBlock(rulesText, /function\s+isAdmin\(\)\s*\{/);
  assert.ok(isAdminBody, "Expected brace-balanced isAdmin() function in firestore.rules");

  const uidMatch = isAdminBody.match(/request\.auth\.uid\s*==\s*['"]([A-Za-z0-9]+)['"]/);
  const emailMatch = isAdminBody.match(/request\.auth\.token\.email\s*==\s*['"]([^'"]+)['"]/);
  assert.ok(uidMatch, "Expected fixed request.auth.uid predicate in isAdmin()");
  assert.ok(emailMatch, "Expected fixed request.auth.token.email predicate in isAdmin()");
  assert.match(isAdminBody, /isSignedIn\(\)/);
  assert.match(isAdminBody, /request\.auth\.token\.email_verified\s*==\s*true/);
  assert.equal(/exists\(|get\(|\/admins/.test(isAdminBody), false, "isAdmin() must not consult /admins");

  const adminsBody = extractBraceBlock(rulesText, /match\s+\/admins\/\{adminUid\}\s*\{/);
  assert.ok(adminsBody, "Expected brace-balanced /admins/{adminUid} match block in firestore.rules");

  const allowGetMatch = adminsBody.match(/allow\s+get\s*:\s*if\s+([^;]+);/);
  assert.ok(allowGetMatch, "Expected allow get rule in /admins/{adminUid}");
  const getCondition = allowGetMatch[1];
  assert.match(getCondition, /\bisAdmin\(\)/);
  assert.match(getCondition, /\bisValidId\(adminUid\)/);
  assert.match(getCondition, /\brequest\.auth\.uid\s*==\s*adminUid\b/);

  // Verify every client-side operation list/create/update/delete is explicitly denied.
  const denyMatch = adminsBody.match(/allow\s+([^:]+):\s*if\s+false;/);
  assert.ok(denyMatch, "Expected explicit deny rule in /admins/{adminUid}");
  const deniedOps = denyMatch[1].split(",").map((op) => op.trim());
  for (const op of ["list", "create", "update", "delete"]) {
    assert.ok(deniedOps.includes(op), `Expected /admins/{adminUid} to deny client '${op}'`);
  }

  // Verify schema/README.md matches all actual predicates and conditions.
  assert.ok(readmeText.includes(uidMatch[1]), "schema/README.md must state actual fixed publisher UID");
  assert.ok(readmeText.includes(emailMatch[1]), "schema/README.md must state actual fixed publisher email");
  assert.match(readmeText, /email_verified\s*==\s*true/);
  assert.match(readmeText, /isAdmin\(\)/);
  assert.match(readmeText, /isValidId\(adminUid\)/);
  assert.match(readmeText, /request\.auth\.uid\s*==\s*adminUid/);
  assert.match(readmeText, /\/admins\/\{uid\}[^\n]*not[^\n]*authorization gate/i);
  assert.match(readmeText, /not[^\n]*prerequisite for publishing/i);
  assert.match(readmeText, /Omitting or deleting[^\n]*\/admins\/\{uid\}[^\n]*does not revoke/i);
  assert.match(readmeText, /optional[^\n]*diagnostics/i);
  assert.match(readmeText, /allow list,\s*create,\s*update,\s*delete:\s*if false/);
  assert.match(readmeText, /do not prohibit[^\n]*server-side mechanism/i);

  // Ensure the historical false prerequisite wording is gone.
  assert.equal(
    /Provision the \/admins\/\{uid\} document once via the Firebase Console/i.test(readmeText),
    false
  );
  assert.equal(/3\.\s*`?\/admins\/\{uid\}`?\s+exists in named database/i.test(readmeText), false);
});

test("Group 0 & FND-06: exact .gitignore attachment pattern, 11 historical docs preserved, zero filename blind spots, and zero real credentials in public docs", () => {
  const repoRoot = path.resolve(__dirname, "..");
  const historicalDocs = [
    "public/assets/aistudio/plan_1d7d9707.md",
    "public/assets/aistudio/plan_361abb9a.md",
    "public/assets/aistudio/plan_42b74630.md",
    "public/assets/aistudio/plan_4a8dbeed.md",
    "public/assets/aistudio/plan_4d158533.md",
    "public/assets/aistudio/plan_6f228f19.md",
    "public/assets/aistudio/plan_7453f090.md",
    "public/assets/aistudio/plan_7827c63e.md",
    "public/assets/aistudio/plan_a70c9b20.md",
    "public/assets/aistudio/plan_ba8575c8.md",
    "public/assets/aistudio/plan_dcec9f61.md",
  ];

  // Intentionally excluded internal attachment must stay removed from the workspace.
  assert.equal(
    fs.existsSync(path.join(repoRoot, "public", "assets", "aistudio", "plan_fa2066f7.md")),
    false,
    "Disclosed internal artifact public/assets/aistudio/plan_fa2066f7.md must remain removed"
  );

  // All 11 verified historical planning docs must exist locally so they are not lost from main.
  for (const rel of historicalDocs) {
    assert.equal(fs.existsSync(path.join(repoRoot, rel)), true, `Expected audited historical doc ${rel} to remain present`);
  }

  // Verify exact 8-hex-character .gitignore pattern (no trailing wildcard) and explicit historical un-ignore entries.
  const gitignorePath = path.join(repoRoot, ".gitignore");
  const gitignoreText = fs.readFileSync(gitignorePath, "utf8");
  const exactPattern =
    "public/assets/aistudio/plan_[0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f].md";
  assert.equal(
    gitignoreText.split(/\r?\n/).some((line) => line.trim() === exactPattern),
    true,
    "Expected exact 8-hex attachment ignore rule without trailing wildcard"
  );
  assert.equal(/plan_.*\*\.md/m.test(gitignoreText), false, "Must not use trailing wildcard on plan_<8hex> pattern");
  assert.equal(/^\s*public\/assets\/aistudio\/\*\.md\s*$/m.test(gitignoreText), false);
  assert.equal(/^\s*public\/assets\/aistudio\/?\*?\s*$/m.test(gitignoreText), false);
  for (const rel of historicalDocs) {
    assert.equal(
      gitignoreText.split(/\r?\n/).some((line) => line.trim() === `!${rel}`),
      true,
      `Expected explicit un-ignore rule !${rel}`
    );
  }

  // Prove git check-ignore behavior across ignored untracked attachments, >8 hex non-matches,
  // trackable historical/spec docs, and tracked-vs-untracked semantics in a real git repo.
  const gitTmp = fs.mkdtempSync(path.join(os.tmpdir(), "sm-gitignore-check-"));
  try {
    execFileSync("git", ["init", "-q"], { cwd: gitTmp });
    execFileSync("git", ["config", "user.name", "StoryMotion Test"], { cwd: gitTmp });
    execFileSync("git", ["config", "user.email", "test@example.invalid"], { cwd: gitTmp });
    fs.copyFileSync(gitignorePath, path.join(gitTmp, ".gitignore"));
    fs.mkdirSync(path.join(gitTmp, "public", "assets", "aistudio"), { recursive: true });
    for (const rel of [
      "public/assets/aistudio/plan_deadbeef.md",
      "public/assets/aistudio/plan_cafebabe.md",
      "public/assets/aistudio/plan_97f3a4aa.md",
      "public/assets/aistudio/plan_35910c40.md",
      "public/assets/aistudio/plan_1234567890.md",
      "public/assets/aistudio/plan_deadbeef_extra.md",
      "public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md",
      "public/assets/aistudio/public-architecture-guide.md",
      ...historicalDocs,
    ]) {
      fs.writeFileSync(path.join(gitTmp, rel), "# test\n", "utf8");
    }

    // Track one historical doc + an explicitly forced committed file before testing .gitignore semantics.
    execFileSync(
      "git",
      ["add", ".gitignore", "public/assets/aistudio/plan_1d7d9707.md", "public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md"],
      { cwd: gitTmp }
    );
    execFileSync("git", ["add", "-f", "public/assets/aistudio/plan_cafebabe.md"], { cwd: gitTmp });
    execFileSync("git", ["commit", "-q", "-m", "seed"], { cwd: gitTmp });

    const trackedStillTracked = execFileSync("git", ["ls-files", "public/assets/aistudio/plan_cafebabe.md"], {
      cwd: gitTmp,
      encoding: "utf8",
    }).trim();
    assert.equal(
      trackedStillTracked,
      "public/assets/aistudio/plan_cafebabe.md",
      ".gitignore must not automatically untrack an already-committed file"
    );
    const trackedCheckIgnoreNoFlag = spawnSync("git", ["check-ignore", "-q", "public/assets/aistudio/plan_cafebabe.md"], {
      cwd: gitTmp,
    });
    assert.equal(trackedCheckIgnoreNoFlag.status, 1, "git check-ignore skips already-tracked files unless --no-index is specified");
    const trackedCheckIgnoreNoIndex = spawnSync(
      "git",
      ["check-ignore", "--no-index", "-q", "public/assets/aistudio/plan_cafebabe.md"],
      { cwd: gitTmp }
    );
    assert.equal(trackedCheckIgnoreNoIndex.status, 0, "git check-ignore --no-index confirms path pattern match");

    for (const ignoredRel of [
      "public/assets/aistudio/plan_97f3a4aa.md",
      "public/assets/aistudio/plan_35910c40.md",
      "public/assets/aistudio/plan_deadbeef.md",
    ]) {
      const res = spawnSync("git", ["check-ignore", "-q", ignoredRel], { cwd: gitTmp });
      assert.equal(res.status, 0, `Expected untracked ${ignoredRel} to match exact 8-hex ignore rule`);
    }

    for (const trackableRel of [
      "public/assets/aistudio/plan_1234567890.md",
      "public/assets/aistudio/plan_deadbeef_extra.md",
      "public/assets/aistudio/StoryMotion-Technical-Specification_7fc01d07.md",
      "public/assets/aistudio/public-architecture-guide.md",
      ...historicalDocs,
    ]) {
      const res = spawnSync("git", ["check-ignore", "-q", trackableRel], { cwd: gitTmp });
      assert.equal(res.status, 1, `Expected ${trackableRel} NOT to be ignored by .gitignore`);
    }
  } finally {
    fs.rmSync(gitTmp, { recursive: true, force: true });
  }

  // Enforce that Firebase SHA-256 integrity validation remains active in runtime CI tooling
  // (noting SHA-256 hashes are integrity digests rather than secret credentials).
  const validatorScript = fs.readFileSync(path.join(repoRoot, "scripts", "validate-firebase-config.mjs"), "utf8");
  assert.match(validatorScript, /EXPECTED_GOOGLE_SERVICES_SHA256/);
  assert.match(validatorScript, /--require-expected-sha256/);
  assert.match(validatorScript, /SHA-256 mismatch/);

  // Functionally required publisher identity references must remain intact.
  const publisherUid = ["PHA14vbeWyQ", "HeUWPArrnNoDTBYq1"].join("");
  const publisherEmail = ["dr.developer.90", "gmail.com"].join("@");
  for (const rel of ["firestore.rules", "admin.html", "schema/README.md"]) {
    const content = fs.readFileSync(path.join(repoRoot, rel), "utf8");
    assert.ok(content.includes(publisherUid), `${rel} must retain functionally required publisher UID`);
    assert.ok(content.includes(publisherEmail), `${rel} must retain functionally required publisher email`);
  }

  // Scan ALL public Markdown files (zero filename exemptions), fixtures, and test files for
  // unintended UID/email/SHA-256 copies and real credential shapes (never printing secret values).
  const expectedDigestHex = ["c605a9849653aeb6fcc6cce9a4b90663", "8daebc9a10547747630ddad21fa5d29d"].join("");
  const realSecretPatterns = [
    /\bgh[pousr]_[A-Za-z0-9]{20,}\b/,
    /\bgithub_pat_[A-Za-z0-9_]{20,}\b/,
    /\bAIza[0-9A-Za-z_-]{20,}\b/,
    /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----/,
  ];
  const skipWalkDirs = new Set([".aistudio", ".git", ".gradle", ".kotlin", "build", "node_modules"]);
  const auditedRelativePaths = new Set([
    "scripts/validate-firebase-config.test.mjs",
    "schema/validate-story-bundle.test.mjs",
    "app/src/test/java/com/storymotion/app/StoryManifestV2Test.kt",
  ]);
  function collectPublicAuditTargets(dir) {
    for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
      if (skipWalkDirs.has(ent.name)) continue;
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) {
        collectPublicAuditTargets(full);
      } else if (ent.name.endsWith(".md") || (full.includes(`${path.sep}schema${path.sep}fixtures${path.sep}`) && ent.name.endsWith(".json"))) {
        const rel = path.relative(repoRoot, full).split(path.sep).join("/");
        auditedRelativePaths.add(rel);
      }
    }
  }
  collectPublicAuditTargets(repoRoot);

  for (const rel of [...auditedRelativePaths].sort()) {
    const content = fs.readFileSync(path.join(repoRoot, rel), "utf8");
    assert.equal(content.includes(expectedDigestHex), false, `${rel} must not contain unnecessary literal Firebase config SHA-256 digest`);
    for (const pat of realSecretPatterns) {
      assert.equal(pat.test(content), false, `${rel} matched a credential-shaped pattern (${pat})`);
    }
    if (rel !== "schema/README.md") {
      assert.equal(content.includes(publisherUid), false, `${rel} must not contain unnecessary literal publisher UID`);
      assert.equal(content.includes(publisherEmail), false, `${rel} must not contain unnecessary literal publisher email`);
    }
  }
});

test("Group 1: ci.yml and schema/github-validate-stories.yml use verified Node 24 full-SHA pinned actions without deprecation opt-outs", () => {
  const repoRoot = path.resolve(__dirname, "..");
  const expectedPins = {
    "actions/checkout": "3d3c42e5aac5ba805825da76410c181273ba90b1",
    "actions/setup-java": "d1374f8ac74474200d16ef8ecee22c7ae7a51880",
    "actions/setup-node": "8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce",
    "actions/upload-artifact": "cf430e030ddbb5b0abf93d22962f4752f3646cd9",
    "gradle/actions/setup-gradle": "e8fca55a592a1b6a1217db26eec54c8faaf5aceb",
  };

  for (const rel of [".github/workflows/ci.yml", "schema/github-validate-stories.yml"]) {
    const raw = fs.readFileSync(path.join(repoRoot, rel), "utf8");
    assert.equal(/@v[1-4]\b/.test(raw), false, `${rel} must not reference deprecated pre-Node24 action versions`);
    assert.equal(raw.includes("ACTIONS_ALLOW_USE_UNSECURE_NODE_VERSION"), false, `${rel} must not suppress Node deprecation warnings`);

    const usesMatches = [...raw.matchAll(/^\s*-?\s*uses:\s*([^\s#]+)/gm)].map((m) => m[1]);
    assert.ok(usesMatches.length > 0, `Expected uses directives in ${rel}`);
    for (const ref of usesMatches) {
      const atIdx = ref.indexOf("@");
      assert.ok(atIdx > 0, `Malformed uses directive in ${rel}: ${ref}`);
      const actionName = ref.slice(0, atIdx);
      const pinnedRef = ref.slice(atIdx + 1);
      assert.match(pinnedRef, /^[0-9a-f]{40}$/, `${rel} action ${actionName} must be pinned to a 40-char immutable commit SHA`);
      assert.equal(pinnedRef, expectedPins[actionName], `${rel} action ${actionName} must match verified Node 24 release SHA`);
    }
  }

  const workflow = parseWorkflowYaml(fs.readFileSync(WORKFLOW_PATH, "utf8"));
  for (const gradleJobName of ["android-pr-checks", "android"]) {
    const gradleStep = workflow.jobs[gradleJobName].steps.find(
      (s) => typeof s.uses === "string" && s.uses.startsWith("gradle/actions/setup-gradle@")
    );
    assert.ok(gradleStep, `Missing setup-gradle step in ${gradleJobName}`);
    assert.equal(gradleStep.with?.["cache-provider"], "basic", `${gradleJobName} setup-gradle must use open-source basic cache provider`);
  }

  for (const javaJobName of ["android-pr-checks", "android", "firestore-emulator"]) {
    const javaStep = workflow.jobs[javaJobName].steps.find(
      (s) => typeof s.uses === "string" && s.uses.startsWith("actions/setup-java@")
    );
    assert.ok(javaStep, `Missing setup-java step in ${javaJobName}`);
    assert.equal(javaStep.with?.["problem-matcher"], undefined, `${javaJobName} relies on setup-java v6.3.0 default problem-matcher (false)`);
  }

  const prUpload = workflow.jobs["android-pr-checks"].steps.find(
    (s) => typeof s.uses === "string" && s.uses.startsWith("actions/upload-artifact@")
  );
  assert.equal(prUpload?.if, "always()");
  assert.equal(prUpload?.with?.name, "android-pr-reports");
  assert.equal(prUpload?.with?.["if-no-files-found"], "ignore");
  assert.equal(prUpload?.with?.archive, undefined);

  const mainUpload = workflow.jobs.android.steps.find(
    (s) => typeof s.uses === "string" && s.uses.startsWith("actions/upload-artifact@")
  );
  assert.equal(mainUpload?.if, "always()");
  assert.equal(mainUpload?.with?.name, "android-reports");
  assert.equal(mainUpload?.with?.["if-no-files-found"], "ignore");
  assert.equal(mainUpload?.with?.archive, undefined);
});

test("Point C: every actual Release build variant enforces isMinifyEnabled = true and SECURITY_REVIEW.md accurately reflects R8 configuration and evidence boundaries", () => {
  const repoRoot = path.resolve(__dirname, "..");
  const appGradle = fs.readFileSync(path.join(repoRoot, "app", "build.gradle.kts"), "utf8");
  const proguardRules = fs.readFileSync(path.join(repoRoot, "app", "proguard-rules.pro"), "utf8");
  const securityReview = fs.readFileSync(path.join(repoRoot, "SECURITY_REVIEW.md"), "utf8");

  assert.equal(/\bproductFlavors\s*\{/.test(appGradle), false, "Unexpected productFlavors found; update Release variant inventory check");
  const buildTypesBody = extractBraceBlock(appGradle, /\bbuildTypes\s*\{/);
  assert.ok(buildTypesBody, "Expected buildTypes block in app/build.gradle.kts");
  const releaseBody = extractBraceBlock(buildTypesBody, /\brelease\s*\{/);
  assert.ok(releaseBody, "Expected release buildType block in app/build.gradle.kts");
  assert.match(releaseBody, /\bisMinifyEnabled\s*=\s*true\b/);

  assert.equal(proguardRules.includes("com.storymotion.app.model.**"), false, "Broad model keep rule does not exist");
  assert.match(proguardRules, /-keep\s+@androidx\.annotation\.Keep\s+class\s+\*/);

  assert.equal(securityReview.includes("isMinifyEnabled = false"), false);
  assert.match(securityReview, /isMinifyEnabled = true/);
  assert.match(securityReview, /does \*\*not\*\* define a broad `com\.storymotion\.app\.model\.\*\*` keep rule/);
  assert.match(securityReview, /:app:minifyReleaseWithR8/);
  assert.equal(securityReview.includes("dexBuilderRelease"), false);
  assert.match(securityReview, /have \*\*not\*\* been performed inside the headless cloud container/);
});

test("FND-07: legacy admin_01653fc0.html has zero active sm_gh_token persistence/read paths while modern admin.html stays memory-only", () => {
  const repoRoot = path.resolve(__dirname, "..");
  const legacyHtml = fs.readFileSync(path.join(repoRoot, "public", "assets", "aistudio", "admin_01653fc0.html"), "utf8");
  const modernHtml = fs.readFileSync(path.join(repoRoot, "admin.html"), "utf8");

  assert.doesNotMatch(legacyHtml, /id=["']ghToken["']/);
  assert.doesNotMatch(legacyHtml, /localStorage\.setItem\(["']sm_gh_token["']/);
  assert.doesNotMatch(legacyHtml, /localStorage\.getItem\(["']sm_gh_token["']/);
  assert.doesNotMatch(legacyHtml, /Authorization["']?\s*:\s*`Bearer/);
  assert.match(legacyHtml, /localStorage\.removeItem\(["']sm_gh_token["']\)/);

  assert.doesNotMatch(modernHtml, /localStorage\.setItem\(["']sm_gh_token["']/);
  assert.match(modernHtml, /localStorage\.removeItem\(["']sm_gh_token["']\)/);
});

test("Stage C Finding B & C: ci.yml schema job invokes npm run test:immutability and CDN workflow omits restrictive path filters", () => {
  const repoRoot = path.resolve(__dirname, "..");

  // Finding C: Android CI schema job executes test:schema, test:immutability, and test:ci using existing Node 22 setup.
  const ciWorkflow = parseWorkflowYaml(fs.readFileSync(WORKFLOW_PATH, "utf8"));
  const schemaJob = ciWorkflow.jobs?.schema;
  assert.ok(schemaJob, "Expected schema job in .github/workflows/ci.yml");
  assert.equal(schemaJob.environment, undefined, "schema job must stay environment/secret-free");

  const nodeSetupSteps = schemaJob.steps.filter(
    (s) => typeof s.uses === "string" && s.uses.startsWith("actions/setup-node@")
  );
  assert.equal(nodeSetupSteps.length, 1, "schema job must reuse a single Node.js setup");
  assert.equal(nodeSetupSteps[0].with?.["node-version"], "22");

  const runCommands = schemaJob.steps.map((s) => (typeof s.run === "string" ? s.run.trim() : "")).filter(Boolean);
  const schemaIdx = runCommands.findIndex((cmd) => cmd.includes("npm run test:schema"));
  const immutIdx = runCommands.findIndex((cmd) => cmd.includes("npm run test:immutability"));
  const ciIdx = runCommands.findIndex((cmd) => cmd.includes("npm run test:ci"));
  assert.ok(schemaIdx !== -1, "Expected npm run test:schema in ci.yml schema job");
  assert.ok(immutIdx !== -1, "Expected npm run test:immutability in ci.yml schema job");
  assert.ok(ciIdx !== -1, "Expected npm run test:ci in ci.yml schema job");
  assert.ok(schemaIdx < immutIdx && immutIdx < ciIdx, "Expected schema -> immutability -> ci execution order in schema job");

  // Finding B: CDN workflow template runs on all main push/PR events without restrictive paths filters.
  const cdnWorkflowPath = path.join(repoRoot, "schema", "github-validate-stories.yml");
  const cdnWorkflow = parseWorkflowYaml(fs.readFileSync(cdnWorkflowPath, "utf8"));
  assert.deepEqual(cdnWorkflow.permissions, { contents: "read" });
  assert.equal("pull_request_target" in cdnWorkflow.on, false);
  assert.deepEqual(cdnWorkflow.on.push.branches, ["main"]);
  assert.deepEqual(cdnWorkflow.on.pull_request.branches, ["main"]);
  assert.equal(cdnWorkflow.on.push.paths, undefined, "CDN push trigger must not use restrictive paths filters");
  assert.equal(cdnWorkflow.on.push["paths-ignore"], undefined);
  assert.equal(cdnWorkflow.on.pull_request.paths, undefined, "CDN pull_request trigger must not leave required checks pending via paths filters");
  assert.equal(cdnWorkflow.on.pull_request["paths-ignore"], undefined);
  assert.ok(cdnWorkflow.on.workflow_dispatch?.inputs?.base_sha, "Expected optional base_sha input on workflow_dispatch");
});
