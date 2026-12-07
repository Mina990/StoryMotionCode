import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {
  EXPECTED_PACKAGE_NAME,
  EXPECTED_PROJECT_ID,
  parseAndValidateGoogleServicesText,
  provisionFirebaseConfigFromEnv,
  validateGoogleServicesJson,
} from "./validate-firebase-config.mjs";

function makeValidConfig({
  projectId = EXPECTED_PROJECT_ID,
  packageName = EXPECTED_PACKAGE_NAME,
  appId = "1:100000000000:android:0000000000000000",
  apiKey = "test-placeholder-api-key-only",
  webClientId = "100000000000-testplaceholder.apps.googleusercontent.com",
  includeWebOauth = true,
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
    ],
    configuration_version: "1",
  };
}

test("accepts valid config matching storymotion-1d8cb and com.storymotion.app", () => {
  const result = validateGoogleServicesJson(makeValidConfig());
  assert.deepEqual(result, {
    projectId: EXPECTED_PROJECT_ID,
    packageName: EXPECTED_PACKAGE_NAME,
    hasWebOauthClient: true,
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
    /not valid JSON/
  );
});

test("provisionFirebaseConfigFromEnv fails clearly when protected secrets are missing", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fb-missing-"));
  try {
    const target = path.join(dir, "app", "google-services.json");
    assert.throws(
      () => provisionFirebaseConfigFromEnv({ env: {}, targetPath: target }),
      /Missing protected Firebase secret/
    );
    assert.equal(fs.existsSync(target), false);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("provisionFirebaseConfigFromEnv supports base64 secret, validates config, and writes 0600 file", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-fb-b64-"));
  try {
    const target = path.join(dir, "app", "google-services.json");
    const raw = JSON.stringify(makeValidConfig());
    const b64 = Buffer.from(raw, "utf8").toString("base64");
    const summary = provisionFirebaseConfigFromEnv({
      env: { GOOGLE_SERVICES_JSON_BASE64: b64 },
      targetPath: target,
    });
    assert.equal(summary.projectId, EXPECTED_PROJECT_ID);
    assert.equal(summary.packageName, EXPECTED_PACKAGE_NAME);
    assert.equal(fs.existsSync(target), true);
    const mode = fs.statSync(target).mode & 0o777;
    assert.equal(mode, 0o600);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
