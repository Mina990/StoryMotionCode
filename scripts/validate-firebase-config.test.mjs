import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  EXPECTED_PACKAGE_NAME,
  EXPECTED_PROJECT_ID,
  cleanupProvisionedFirebaseConfig,
  computeCanonicalFirebaseSha256,
  decodeStrictCanonicalBase64,
  parseAndValidateGoogleServicesText,
  provisionFirebaseConfigFromEnv,
  validateExpectedSha256Format,
  validateGoogleServicesJson,
} from "./validate-firebase-config.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT_PATH = path.join(__dirname, "validate-firebase-config.mjs");

function makeValidConfig({
  projectId = EXPECTED_PROJECT_ID,
  packageName = EXPECTED_PACKAGE_NAME,
  appId = "1:100000000000:android:0000000000000000",
  apiKey = "test-placeholder-api-key-only",
  webClientId = "100000000000-testplaceholder.apps.googleusercontent.com",
  includeWebOauth = true,
  extraClients = [],
} = {}) {
  return {
    project_info: {
      project_id: projectId,
      project_number: "100000000000",
    },
    client: [
      {
        client_info: {
          mobilesdk_app_id: appId,
          android_client_info: {
            package_name: packageName,
          },
        },
        oauth_client: includeWebOauth
          ? [{ client_id: webClientId, client_type: 3 }]
          : [{ client_id: "android-only", client_type: 1 }],
        api_key: apiKey ? [{ current_key: apiKey }] : [],
      },
      ...extraClients,
    ],
    configuration_version: "1",
  };
}

function runCliAsync(args, env) {
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [SCRIPT_PATH, ...args], {
      env: { ...process.env, ...env },
      stdio: ["ignore", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    child.stdout.on("data", (chunk) => {
      stdout += chunk.toString();
    });
    child.stderr.on("data", (chunk) => {
      stderr += chunk.toString();
    });
    child.on("error", reject);
    child.on("close", (code) => {
      resolve({ code, stdout, stderr });
    });
  });
}

test("accepts valid config matching storymotion-1d8cb and com.storymotion.app", () => {
  const config = makeValidConfig();
  const result = validateGoogleServicesJson(config);
  assert.deepEqual(result, {
    projectId: EXPECTED_PROJECT_ID,
    packageName: EXPECTED_PACKAGE_NAME,
    hasWebOauthClient: true,
    canonicalSha256: computeCanonicalFirebaseSha256(config),
  });
});

test("rejects wrong Firebase project_id", () => {
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ projectId: "other-project-999" })),
    /project mismatch: expected 'storymotion-1d8cb', found 'other-project-999'/
  );
});

test("rejects wrong Android package_name", () => {
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ packageName: "com.wrong.app" })),
    /package mismatch: expected 'com\.storymotion\.app', found \[com\.wrong\.app\]/
  );
});

test("rejects duplicate Android client entries for com.storymotion.app", () => {
  const duplicateClient = makeValidConfig().client[0];
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ extraClients: [duplicateClient] })),
    /duplicate Android client entries \(2\) found for 'com\.storymotion\.app'/
  );
});

test("rejects missing Web OAuth client (client_type 3)", () => {
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ includeWebOauth: false })),
    /missing Web OAuth client/
  );
});

test("rejects missing api_key or mobilesdk_app_id", () => {
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ apiKey: "" })),
    /missing non-empty api_key/
  );
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ appId: "" })),
    /missing client_info\.mobilesdk_app_id/
  );
});

test("rejects malformed JSON cleanly without leaking input", () => {
  assert.throws(
    () => parseAndValidateGoogleServicesText("{not-json-secret-value"),
    (err) => /not valid JSON/.test(err.message) && !err.message.includes("secret-value")
  );
});

test("decodeStrictCanonicalBase64 accepts canonical padded Base64 and rejects whitespace/non-canonical variants", () => {
  const raw = JSON.stringify(makeValidConfig());
  const canonicalB64 = Buffer.from(raw, "utf8").toString("base64");
  assert.equal(decodeStrictCanonicalBase64(canonicalB64).toString("utf8"), raw);

  assert.throws(() => decodeStrictCanonicalBase64(""), /non-empty Base64/);
  assert.throws(() => decodeStrictCanonicalBase64(` ${canonicalB64}`), /whitespace or line breaks/);
  assert.throws(() => decodeStrictCanonicalBase64(`${canonicalB64}\n`), /whitespace or line breaks/);
  assert.throws(
    () => decodeStrictCanonicalBase64(`${canonicalB64.slice(0, 12)} ${canonicalB64.slice(12)}`),
    /whitespace or line breaks/
  );
  // Missing padding on single byte 'A' ("QQ==" vs "QQ")
  assert.throws(() => decodeStrictCanonicalBase64("QQ"), /not canonical padded/);
  // Non-canonical unused trailing bits for byte 'A' (0x41 -> 'QR==' instead of 'QQ==')
  assert.throws(() => decodeStrictCanonicalBase64("QR=="), /non-canonical Base64 padding bits/);
  // URL-safe alphabet rejected
  assert.throws(() => decodeStrictCanonicalBase64("ab-_"), /not canonical padded/);
});

test("validateExpectedSha256Format enforces strict 64-hex input without trimming", () => {
  const validLower = "c605a9849653aeb6fcc6cce9a4b906638daebc9a10547747630ddad21fa5d29d";
  const validUpper = validLower.toUpperCase();
  assert.equal(validateExpectedSha256Format(validLower), validLower);
  assert.equal(validateExpectedSha256Format(validUpper), validLower);

  assert.throws(() => validateExpectedSha256Format(""), /Missing EXPECTED_GOOGLE_SERVICES_SHA256/);
  assert.throws(() => validateExpectedSha256Format(` ${validLower}`), /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/);
  assert.throws(() => validateExpectedSha256Format(`${validLower} `), /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/);
  assert.throws(
    () => validateExpectedSha256Format(`${validLower.slice(0, 32)} ${validLower.slice(32)}`),
    /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/
  );
  assert.throws(
    () => validateExpectedSha256Format(`sha256:${validLower}`),
    /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/
  );
  assert.throws(
    () => validateExpectedSha256Format(validLower.slice(0, 63)),
    /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/
  );
  assert.throws(
    () => validateExpectedSha256Format(`${validLower}0`),
    /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/
  );
  assert.throws(
    () => validateExpectedSha256Format(`g${validLower.slice(1)}`),
    /Invalid EXPECTED_GOOGLE_SERVICES_SHA256/
  );
});

test("canonical SHA-256 ignores JSON key ordering/whitespace and detects meaningful changes", () => {
  const configA = makeValidConfig();
  const reordered = {
    configuration_version: configA.configuration_version,
    client: [
      {
        api_key: configA.client[0].api_key,
        oauth_client: configA.client[0].oauth_client,
        client_info: {
          android_client_info: { package_name: EXPECTED_PACKAGE_NAME },
          mobilesdk_app_id: configA.client[0].client_info.mobilesdk_app_id,
        },
      },
    ],
    project_info: {
      project_number: configA.project_info.project_number,
      project_id: configA.project_info.project_id,
    },
  };
  const shaA = computeCanonicalFirebaseSha256(configA);
  const shaReordered = computeCanonicalFirebaseSha256(reordered);
  assert.equal(shaA, shaReordered);

  const modified = makeValidConfig({ apiKey: "different-api-key-value" });
  assert.notEqual(computeCanonicalFirebaseSha256(modified), shaA);
});

test("dual-secret policy accepts byte-identical JSON & Base64 secrets and rejects mismatches without leaking secrets", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fb-dual-"));
  try {
    const config = makeValidConfig();
    const raw = JSON.stringify(config);
    const b64 = Buffer.from(raw, "utf8").toString("base64");
    const expectedSha = computeCanonicalFirebaseSha256(config);
    const ghEnv = path.join(dir, "github.env");

    const targetOk = path.join(dir, "app", "google-services.json");
    const summary = provisionFirebaseConfigFromEnv({
      env: {
        GOOGLE_SERVICES_JSON: raw,
        GOOGLE_SERVICES_JSON_BASE64: b64,
        EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
        GITHUB_ENV: ghEnv,
      },
      targetPath: targetOk,
    });
    assert.equal(summary.actualSha256, expectedSha);
    assert.equal(fs.readFileSync(targetOk, "utf8"), raw);

    // Formatting difference in JSON bytes vs Base64 must still be rejected deterministically.
    const prettyRaw = JSON.stringify(config, null, 2);
    const targetConflict = path.join(dir, "app2", "google-services.json");
    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: {
            GOOGLE_SERVICES_JSON: prettyRaw,
            GOOGLE_SERVICES_JSON_BASE64: b64,
            EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
          },
          targetPath: targetConflict,
        }),
      (err) =>
        /Conflicting Firebase secrets/.test(err.message) &&
        !err.message.includes("test-placeholder-api-key-only")
    );
    assert.equal(fs.existsSync(targetConflict), false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("provisionFirebaseConfigFromEnv fails closed when protected secrets or expected SHA-256 are missing or mismatched", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fb-missing-"));
  try {
    const config = makeValidConfig();
    const raw = JSON.stringify(config);
    const actualSha = computeCanonicalFirebaseSha256(config);
    const target = path.join(dir, "app", "google-services.json");

    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: { EXPECTED_GOOGLE_SERVICES_SHA256: actualSha },
          targetPath: target,
        }),
      /Missing protected Firebase secret/
    );

    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: { GOOGLE_SERVICES_JSON: raw },
          targetPath: target,
        }),
      /Missing EXPECTED_GOOGLE_SERVICES_SHA256/
    );

    const wrongSha = "0".repeat(64);
    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: {
            GOOGLE_SERVICES_JSON: raw,
            EXPECTED_GOOGLE_SERVICES_SHA256: wrongSha,
          },
          targetPath: target,
        }),
      (err) =>
        /canonical SHA-256 mismatch/.test(err.message) &&
        err.message.includes(wrongSha) &&
        err.message.includes(actualSha) &&
        !err.message.includes("test-placeholder-api-key-only")
    );
    assert.equal(fs.existsSync(target), false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("provisionFirebaseConfigFromEnv enforces atomic no-replace promotion, rollback, and inode-verified cleanup", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fb-atomic-"));
  try {
    const config = makeValidConfig();
    const raw = JSON.stringify(config);
    const b64 = Buffer.from(raw, "utf8").toString("base64");
    const expectedSha = computeCanonicalFirebaseSha256(config);

    // 1. Pre-existing destination is never overwritten or deleted.
    const appDir1 = path.join(dir, "case1", "app");
    fs.mkdirSync(appDir1, { recursive: true });
    const target1 = path.join(appDir1, "google-services.json");
    fs.writeFileSync(target1, '{"sentinel":"local-owner-file"}', "utf8");
    const origStat = fs.lstatSync(target1);
    const ghEnv1 = path.join(dir, "case1", "github.env");
    fs.writeFileSync(ghEnv1, "", "utf8");
    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: {
            GOOGLE_SERVICES_JSON_BASE64: b64,
            EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
            GITHUB_ENV: ghEnv1,
          },
          targetPath: target1,
        }),
      /Refusing to overwrite pre-existing Firebase configuration/
    );
    assert.equal(fs.readFileSync(target1, "utf8"), '{"sentinel":"local-owner-file"}');
    assert.equal(fs.lstatSync(target1).ino, origStat.ino);
    assert.equal(fs.readFileSync(ghEnv1, "utf8"), "");

    // 2. Concurrent creation between staging and promotion triggers EEXIST refusal and preserves winner.
    const appDir2 = path.join(dir, "case2", "app");
    const target2 = path.join(appDir2, "google-services.json");
    const ghEnv2 = path.join(dir, "case2", "github.env");
    fs.mkdirSync(path.dirname(ghEnv2), { recursive: true });
    fs.writeFileSync(ghEnv2, "", "utf8");
    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: {
            GOOGLE_SERVICES_JSON_BASE64: b64,
            EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
            GITHUB_ENV: ghEnv2,
          },
          targetPath: target2,
          hooks: {
            beforePromote: () => {
              fs.writeFileSync(target2, '{"winner":"concurrent-process"}', "utf8");
            },
          },
        }),
      /EEXIST/
    );
    assert.equal(fs.readFileSync(target2, "utf8"), '{"winner":"concurrent-process"}');
    assert.equal(fs.readFileSync(ghEnv2, "utf8"), "");
    assert.equal(fs.readdirSync(appDir2).filter((name) => name.includes(".tmp.")).length, 0);

    // 3. Failure after stage write cleans temp file with no destination created.
    const appDir3 = path.join(dir, "case3", "app");
    const target3 = path.join(appDir3, "google-services.json");
    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: {
            GOOGLE_SERVICES_JSON_BASE64: b64,
            EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
          },
          targetPath: target3,
          hooks: {
            afterStageWrite: () => {
              throw new Error("simulated stage failure");
            },
          },
        }),
      /simulated stage failure/
    );
    assert.equal(fs.existsSync(target3), false);
    assert.equal(fs.readdirSync(appDir3).length, 0);

    // 4. Failure after promotion but before GITHUB_ENV write rolls back promoted file automatically.
    const appDir4 = path.join(dir, "case4", "app");
    const target4 = path.join(appDir4, "google-services.json");
    const ghEnv4 = path.join(dir, "case4", "github.env");
    fs.mkdirSync(path.dirname(ghEnv4), { recursive: true });
    fs.writeFileSync(ghEnv4, "", "utf8");
    assert.throws(
      () =>
        provisionFirebaseConfigFromEnv({
          env: {
            GOOGLE_SERVICES_JSON_BASE64: b64,
            EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
            GITHUB_ENV: ghEnv4,
          },
          targetPath: target4,
          hooks: {
            onBeforeOwnershipRecord: () => {
              throw new Error("simulated github_env failure");
            },
          },
        }),
      /simulated github_env failure/
    );
    assert.equal(fs.existsSync(target4), false);
    assert.equal(fs.readFileSync(ghEnv4, "utf8"), "");
    assert.equal(fs.readdirSync(appDir4).length, 0);

    // 5. Full provision + 0600 permissions + inode mismatch refusal + matching inode cleanup.
    const appDir5 = path.join(dir, "case5", "app");
    const target5 = path.join(appDir5, "google-services.json");
    const ghEnv5 = path.join(dir, "case5", "github.env");
    fs.mkdirSync(path.dirname(ghEnv5), { recursive: true });
    const summary = provisionFirebaseConfigFromEnv({
      env: {
        GOOGLE_SERVICES_JSON_BASE64: b64,
        EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha.toUpperCase(),
        GITHUB_ENV: ghEnv5,
      },
      targetPath: target5,
    });
    assert.equal(fs.statSync(target5).mode & 0o777, 0o600);
    const ghEnvText = fs.readFileSync(ghEnv5, "utf8");
    assert.match(ghEnvText, /CI_CREATED_GOOGLE_SERVICES_JSON=1/);
    assert.ok(ghEnvText.includes(`CI_GOOGLE_SERVICES_INODE=${summary.inodeToken}`));

    assert.throws(
      () =>
        cleanupProvisionedFirebaseConfig({
          targetPath: target5,
          env: {
            CI_CREATED_GOOGLE_SERVICES_JSON: "1",
            CI_GOOGLE_SERVICES_INODE: `${summary.dev}:${summary.ino + 999999}`,
          },
        }),
      /does not match CI-created inode/
    );
    assert.equal(fs.existsSync(target5), true);

    const removed = cleanupProvisionedFirebaseConfig({
      targetPath: target5,
      env: {
        CI_CREATED_GOOGLE_SERVICES_JSON: "1",
        CI_GOOGLE_SERVICES_INODE: summary.inodeToken,
      },
    });
    assert.equal(removed.removed, true);
    assert.equal(fs.existsSync(target5), false);
    assert.deepEqual(cleanupProvisionedFirebaseConfig({ targetPath: target5, env: {} }), {
      removed: false,
      reason: "absent",
    });
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("real concurrent child processes racing --provision-ci never overwrite the winner", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fb-race-"));
  try {
    const config = makeValidConfig();
    const raw = JSON.stringify(config);
    const b64 = Buffer.from(raw, "utf8").toString("base64");
    const expectedSha = computeCanonicalFirebaseSha256(config);
    const target = path.join(dir, "app", "google-services.json");
    const ghEnvA = path.join(dir, "a.env");
    const ghEnvB = path.join(dir, "b.env");
    fs.writeFileSync(ghEnvA, "", "utf8");
    fs.writeFileSync(ghEnvB, "", "utf8");

    const [resA, resB] = await Promise.all([
      runCliAsync(["--provision-ci", target, "--require-expected-sha256"], {
        GOOGLE_SERVICES_JSON_BASE64: b64,
        EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
        GITHUB_ENV: ghEnvA,
      }),
      runCliAsync(["--provision-ci", target, "--require-expected-sha256"], {
        GOOGLE_SERVICES_JSON_BASE64: b64,
        EXPECTED_GOOGLE_SERVICES_SHA256: expectedSha,
        GITHUB_ENV: ghEnvB,
      }),
    ]);

    const exitCodes = [resA.code, resB.code].sort();
    assert.equal(exitCodes.filter((c) => c === 0).length, 1);
    assert.equal(exitCodes.filter((c) => c !== 0).length, 1);

    const loser = resA.code !== 0 ? resA : resB;
    assert.match(loser.stderr, /EEXIST|Refusing to overwrite/);

    const envA = fs.readFileSync(ghEnvA, "utf8");
    const envB = fs.readFileSync(ghEnvB, "utf8");
    const winnerEnv = resA.code === 0 ? envA : envB;
    const loserEnv = resA.code === 0 ? envB : envA;
    assert.equal(loserEnv, "");
    const st = fs.lstatSync(target);
    assert.ok(winnerEnv.includes(`CI_GOOGLE_SERVICES_INODE=${st.dev}:${st.ino}`));
    assert.equal(fs.readFileSync(target, "utf8"), raw);
    assert.equal(fs.readdirSync(path.dirname(target)).filter((n) => n.includes(".tmp.")).length, 0);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("FND-02a: handles non-string, null, missing, whitespace, and mixed-client package_name safely without TypeError", () => {
  // Expected valid string & trimmed string succeed
  assert.equal(
    validateGoogleServicesJson(makeValidConfig({ packageName: EXPECTED_PACKAGE_NAME })).packageName,
    EXPECTED_PACKAGE_NAME
  );
  assert.equal(
    validateGoogleServicesJson(makeValidConfig({ packageName: `  ${EXPECTED_PACKAGE_NAME}\t ` })).packageName,
    EXPECTED_PACKAGE_NAME
  );

  // Whitespace-only or wrong string fails cleanly
  assert.throws(
    () => validateGoogleServicesJson(makeValidConfig({ packageName: "   " })),
    /Firebase configuration package mismatch/
  );

  // Non-string, null, and missing package_name values when no valid client exists fail with controlled validation error (never TypeError)
  const malformedPackageCases = [
    { label: "numeric", pkg: 12345 },
    { label: "boolean true", pkg: true },
    { label: "boolean false", pkg: false },
    { label: "null", pkg: null },
    { label: "array", pkg: [EXPECTED_PACKAGE_NAME] },
    { label: "object", pkg: { value: EXPECTED_PACKAGE_NAME } },
  ];

  for (const { label, pkg } of malformedPackageCases) {
    assert.throws(
      () => validateGoogleServicesJson(makeValidConfig({ packageName: pkg })),
      (err) =>
        !(err instanceof TypeError) &&
        /Firebase configuration package mismatch: expected 'com\.storymotion\.app', found \[\]\./.test(
          err.message
        ),
      `Expected controlled package mismatch error for ${label} package_name`
    );

    // Malformed extra client alongside valid expected client must NOT crash validation
    const malformedExtra = {
      client_info: {
        mobilesdk_app_id: "1:100000000000:android:9999999999999999",
        android_client_info: { package_name: pkg },
      },
      oauth_client: [{ client_id: "other", client_type: 1 }],
      api_key: [{ current_key: "other-key" }],
    };
    const res = validateGoogleServicesJson(makeValidConfig({ extraClients: [malformedExtra] }));
    assert.equal(res.packageName, EXPECTED_PACKAGE_NAME);
  }

  // Missing package_name property altogether
  const missingPkgConfig = makeValidConfig();
  delete missingPkgConfig.client[0].client_info.android_client_info.package_name;
  assert.throws(
    () => validateGoogleServicesJson(missingPkgConfig),
    (err) =>
      !(err instanceof TypeError) &&
      /Firebase configuration package mismatch: expected 'com\.storymotion\.app', found \[\]\./.test(
        err.message
      )
  );
});

test("FND-02b: enforces exact numeric client_type === 3 across both oauth_client and other_platform_oauth_client", () => {
  function rawConfigWithClientType(rawTypeToken, location) {
    const clientEntry =
      rawTypeToken === undefined
        ? `{ "client_id": "100000000000-web.apps.googleusercontent.com" }`
        : `{ "client_id": "100000000000-web.apps.googleusercontent.com", "client_type": ${rawTypeToken} }`;
    const oauthBlock =
      location === "oauth_client"
        ? `"oauth_client": [${clientEntry}]`
        : `"oauth_client": [], "services": { "appinvite_service": { "other_platform_oauth_client": [${clientEntry}] } }`;

    return `{
      "project_info": {
        "project_id": "${EXPECTED_PROJECT_ID}",
        "project_number": "100000000000"
      },
      "client": [
        {
          "client_info": {
            "mobilesdk_app_id": "1:100000000000:android:0000000000000000",
            "android_client_info": { "package_name": "${EXPECTED_PACKAGE_NAME}" }
          },
          ${oauthBlock},
          "api_key": [{ "current_key": "test-placeholder-api-key-only" }]
        }
      ],
      "configuration_version": "1"
    }`;
  }

  const cases = [
    { raw: "3", accept: true },
    { raw: "3.0", accept: true },
    { raw: "3.5", accept: false },
    { raw: "3.1", accept: false },
    { raw: "2.9", accept: false },
    { raw: "4294967299", accept: false },
    { raw: "-4294967293", accept: false },
    { raw: '"3"', accept: false },
    { raw: "true", accept: false },
    { raw: "false", accept: false },
    { raw: "null", accept: false },
    { raw: undefined, accept: false },
  ];

  for (const location of ["oauth_client", "other_platform_oauth_client"]) {
    for (const { raw, accept } of cases) {
      const jsonText = rawConfigWithClientType(raw, location);
      if (accept) {
        const res = parseAndValidateGoogleServicesText(jsonText);
        assert.equal(res.hasWebOauthClient, true, `Expected accept for ${raw} in ${location}`);
      } else {
        assert.throws(
          () => parseAndValidateGoogleServicesText(jsonText),
          /missing Web OAuth client/,
          `Expected reject for ${String(raw)} in ${location}`
        );
      }
    }
  }
});

