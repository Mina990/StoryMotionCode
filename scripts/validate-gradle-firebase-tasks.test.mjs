import test from "node:test";
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");

function resolveGradleCommand(projectDir) {
  const gradlewPath = path.join(projectDir, "gradlew");
  const gradleUserHome = process.env.GRADLE_USER_HOME || path.join(os.homedir(), ".gradle");
  const distDir = path.join(gradleUserHome, "wrapper", "dists");
  const hasWrapperCache = fs.existsSync(distDir) && fs.readdirSync(distDir).length > 0;
  if (fs.existsSync(gradlewPath) && (process.env.CI === "true" || hasWrapperCache)) {
    return gradlewPath;
  }
  return "gradle";
}

function makeValidFirebaseConfig({ extraClients = [] } = {}) {
  return {
    project_info: {
      project_id: "storymotion-1d8cb",
      project_number: "100000000000",
    },
    client: [
      {
        client_info: {
          mobilesdk_app_id: "1:100000000000:android:0000000000000000",
          android_client_info: {
            package_name: "com.storymotion.app",
          },
        },
        oauth_client: [
          {
            client_id: "100000000000-testplaceholder.apps.googleusercontent.com",
            client_type: 3,
          },
        ],
        api_key: [{ current_key: "test-placeholder-api-key-only" }],
      },
      ...extraClients,
    ],
    configuration_version: "1",
  };
}

function createIsolatedGradleWorkspace() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-gradle-guard-"));
  for (const rel of [
    "settings.gradle.kts",
    "build.gradle.kts",
    "gradle.properties",
    "gradlew",
    ".env.example",
  ]) {
    const src = path.join(REPO_ROOT, rel);
    if (fs.existsSync(src)) {
      fs.copyFileSync(src, path.join(dir, rel));
    }
  }
  if (fs.existsSync(path.join(dir, "gradlew"))) {
    fs.chmodSync(path.join(dir, "gradlew"), 0o755);
  }
  fs.cpSync(path.join(REPO_ROOT, "gradle"), path.join(dir, "gradle"), { recursive: true });
  fs.cpSync(path.join(REPO_ROOT, "buildSrc"), path.join(dir, "buildSrc"), { recursive: true });

  const appDir = path.join(dir, "app");
  fs.mkdirSync(appDir, { recursive: true });
  fs.copyFileSync(path.join(REPO_ROOT, "app", "build.gradle.kts"), path.join(appDir, "build.gradle.kts"));
  if (fs.existsSync(path.join(REPO_ROOT, "app", "proguard-rules.pro"))) {
    fs.copyFileSync(
      path.join(REPO_ROOT, "app", "proguard-rules.pro"),
      path.join(appDir, "proguard-rules.pro")
    );
  }

  const mainDir = path.join(appDir, "src", "main");
  fs.mkdirSync(mainDir, { recursive: true });
  fs.writeFileSync(
    path.join(mainDir, "AndroidManifest.xml"),
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n  <application />\n</manifest>\n',
    "utf8"
  );

  const testSrcDir = path.join(appDir, "src", "test", "java", "com", "storymotion", "app");
  fs.mkdirSync(testSrcDir, { recursive: true });
  fs.writeFileSync(
    path.join(testSrcDir, "GuardSmokeTest.kt"),
    [
      "package com.storymotion.app",
      "",
      "import org.junit.Assert.assertTrue",
      "import org.junit.Test",
      "",
      "class GuardSmokeTest {",
      "  @Test",
      "  fun smokePasses() {",
      "    assertTrue(true)",
      "  }",
      "}",
      "",
    ].join("\n"),
    "utf8"
  );
  fs.writeFileSync(
    path.join(testSrcDir, "SecondGuardSmokeTest.kt"),
    [
      "package com.storymotion.app",
      "",
      "import org.junit.Assert.assertTrue",
      "import org.junit.Test",
      "",
      "class SecondGuardSmokeTest {",
      "  @Test",
      "  fun secondSmokePasses() {",
      "    assertTrue(true)",
      "  }",
      "}",
      "",
    ].join("\n"),
    "utf8"
  );

  return dir;
}

function runGradle(projectDir, args) {
  const cmd = resolveGradleCommand(projectDir);
  const res = spawnSync(cmd, ["--project-dir", projectDir, ...args], {
    cwd: projectDir,
    encoding: "utf8",
    timeout: 180000,
    maxBuffer: 16 * 1024 * 1024,
  });
  return {
    status: res.status ?? 1,
    stdout: res.stdout || "",
    stderr: res.stderr || "",
    output: `${res.stdout || ""}\n${res.stderr || ""}`,
  };
}

function assertFailsClosed(projectDir, args, expectedPattern) {
  const res = runGradle(projectDir, args);
  assert.notEqual(res.status, 0, `Expected failure for gradle ${args.join(" ")}, got 0.\n${res.output}`);
  if (expectedPattern) {
    assert.match(
      res.output,
      expectedPattern,
      `Output mismatch for gradle ${args.join(" ")}:\n${res.output}`
    );
  }
  return res;
}

test("Gradle Firebase guard enforces exact unit-test allowlist, mandatory --tests filters, Configuration Cache reuse/rejection, and variant hardening", { timeout: 600000 }, () => {
  const workspace = createIsolatedGradleWorkspace();
  try {
    // 1. Default fail-closed Debug APK assembly without app/google-services.json
    assertFailsClosed(workspace, [":app:assembleDebug", "--no-configuration-cache"], /Missing app\/google-services\.json/);

    // 2a. Inverse CC order check: bare task failure first must fail closed and not poison valid filtered invocations
    assertFailsClosed(workspace, [
      ":app:testDebugUnitTest",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--configuration-cache",
    ]);

    // 2b. Single valid --tests filter succeeds with Configuration Cache disabled and selects only matching class
    const ccDisabled = runGradle(workspace, [
      ":app:testDebugUnitTest",
      "--tests",
      "com.storymotion.app.GuardSmokeTest",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--no-configuration-cache",
    ]);
    assert.equal(ccDisabled.status, 0, ccDisabled.output);
    const guardXml = path.join(
      workspace,
      "app",
      "build",
      "test-results",
      "testDebugUnitTest",
      "TEST-com.storymotion.app.GuardSmokeTest.xml"
    );
    const secondXml = path.join(
      workspace,
      "app",
      "build",
      "test-results",
      "testDebugUnitTest",
      "TEST-com.storymotion.app.SecondGuardSmokeTest.xml"
    );
    assert.ok(fs.existsSync(guardXml), "Expected GuardSmokeTest XML report");
    assert.equal(fs.existsSync(secondXml), false, "Single-class filter must not run SecondGuardSmokeTest");

    // 2c. Verified wildcard pattern runs both synthetic classes; multiple valid --tests pairs also succeed
    const wildcardOk = runGradle(workspace, [
      ":app:testDebugUnitTest",
      "--tests",
      "com.storymotion.app.*",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--configuration-cache",
    ]);
    assert.equal(wildcardOk.status, 0, wildcardOk.output);
    assert.ok(fs.existsSync(guardXml), "Wildcard filter must execute GuardSmokeTest");
    assert.ok(fs.existsSync(secondXml), "Wildcard filter must execute SecondGuardSmokeTest");

    const multiFilterOk = runGradle(workspace, [
      ":app:testDebugUnitTest",
      "--tests",
      "com.storymotion.app.GuardSmokeTest",
      "--tests",
      "com.storymotion.app.SecondGuardSmokeTest",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--no-configuration-cache",
    ]);
    assert.equal(multiFilterOk.status, 0, multiFilterOk.output);

    // 2d. Configuration Cache store + exact reuse with single valid --tests pair
    const ccFirst = runGradle(workspace, [
      ":app:testDebugUnitTest",
      "--tests",
      "com.storymotion.app.GuardSmokeTest",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--configuration-cache",
    ]);
    assert.equal(ccFirst.status, 0, ccFirst.output);

    const ccSecond = runGradle(workspace, [
      ":app:testDebugUnitTest",
      "--tests",
      "com.storymotion.app.GuardSmokeTest",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--configuration-cache",
    ]);
    assert.equal(ccSecond.status, 0, ccSecond.output);
    assert.match(ccSecond.output, /Configuration cache entry reused\./);

    // 2e. Warm Configuration Cache security check: bare task and mixed task with CC enabled MUST NOT reuse permitted CC entry
    assertFailsClosed(workspace, [
      ":app:testDebugUnitTest",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--configuration-cache",
    ]);
    assertFailsClosed(workspace, [
      ":app:testDebugUnitTest",
      "--tests",
      "com.storymotion.app.GuardSmokeTest",
      ":app:assembleDebug",
      "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
      "--configuration-cache",
    ]);

    // 3. Even with CC warm and property=true, all disallowed CLI forms fail closed
    const rejectedCommands = [
      [":app:testDebugUnitTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "   ", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "-x", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "--stacktrace", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "--configuration-cache", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests=com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", ":app:assembleDebug", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "--tests", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "--tests", "", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", ":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", ":app:assembleDebug", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", ":app:compileDebugKotlin", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", ":other:test", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "test", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "-x", ":app:validateFirebaseConfig", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      ["tDUT", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      ["testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      ["aD", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true", "--configuration-cache"],
      ["tDUT", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      ["testDebugUnitTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      ["test", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":test", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      [":other:test", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
      ["aD", ":app:testDebugUnitTest", "--tests", "com.storymotion.app.GuardSmokeTest", "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true"],
    ];
    for (const cmdArgs of rejectedCommands) {
      assertFailsClosed(workspace, cmdArgs);
    }

    // 4. storymotion.googleServicesConfigPath works ONLY for :app:validateFirebaseConfig, never for :app:assembleDebug
    const altConfigPath = path.join(workspace, "app", "test-only-config.json");
    fs.writeFileSync(altConfigPath, JSON.stringify(makeValidFirebaseConfig()), "utf8");
    const validateOk = runGradle(workspace, [
      ":app:validateFirebaseConfig",
      "-Pstorymotion.googleServicesConfigPath=test-only-config.json",
    ]);
    assert.equal(validateOk.status, 0, validateOk.output);

    assertFailsClosed(
      workspace,
      [":app:assembleDebug", "-Pstorymotion.googleServicesConfigPath=test-only-config.json"],
      /Missing app\/google-services\.json/
    );

    // 5. Reject duplicate Android clients in config
    const dupConfigPath = path.join(workspace, "app", "dup-config.json");
    const validSample = makeValidFirebaseConfig();
    fs.writeFileSync(
      dupConfigPath,
      JSON.stringify(makeValidFirebaseConfig({ extraClients: [validSample.client[0]] })),
      "utf8"
    );
    assertFailsClosed(
      workspace,
      [":app:validateFirebaseConfig", "-Pstorymotion.googleServicesConfigPath=dup-config.json"],
      /duplicate Android client entries \(2\)/
    );

    // 6. Reject variant-specific overrides under app/src/**/google-services.json (even when unit-test bypass is set)
    for (const variantRel of [
      path.join("app", "src", "debug", "google-services.json"),
      path.join("app", "src", "release", "google-services.json"),
      path.join("app", "src", "freeDebug", "google-services.json"),
    ]) {
      const variantFile = path.join(workspace, variantRel);
      fs.mkdirSync(path.dirname(variantFile), { recursive: true });
      fs.writeFileSync(variantFile, JSON.stringify(makeValidFirebaseConfig()), "utf8");
      try {
        assertFailsClosed(
          workspace,
          [
            ":app:testDebugUnitTest",
            "--tests",
            "com.storymotion.app.GuardSmokeTest",
            "-Pstorymotion.allowMissingGoogleServicesForUnitTests=true",
          ],
          /Variant-specific Firebase overrides are prohibited/
        );
      } finally {
        fs.rmSync(variantFile, { force: true });
      }
    }

    // 7. With temporary synthetic test config + temp debug keystore inside tmpdir, Release signing-secret-free verification succeeds
    const canonicalConfig = path.join(workspace, "app", "google-services.json");
    fs.writeFileSync(canonicalConfig, JSON.stringify(makeValidFirebaseConfig()), "utf8");
    const tempKeystore = path.join(workspace, "debug.keystore");
    execFileSync(
      "keytool",
      [
        "-genkeypair",
        "-noprompt",
        "-keystore",
        tempKeystore,
        "-alias",
        "androiddebugkey",
        "-storepass",
        "android",
        "-keypass",
        "android",
        "-keyalg",
        "RSA",
        "-keysize",
        "2048",
        "-validity",
        "30",
        "-dname",
        "CN=Test,O=Test,C=US",
      ],
      { stdio: "ignore" }
    );
    const releaseCheck = runGradle(workspace, [
      ":app:processReleaseGoogleServices",
      ":app:compileReleaseKotlin",
      ":app:compileReleaseJavaWithJavac",
      ":app:minifyReleaseWithR8",
      ":app:bundleReleaseResources",
      ":app:lintVitalRelease",
    ]);
    assert.equal(releaseCheck.status, 0, releaseCheck.output);
    assert.match(releaseCheck.output, /> Task :app:minifyReleaseWithR8/);
  } finally {
    fs.rmSync(workspace, { recursive: true, force: true });
  }
});

test("FND-02b: real :app:validateFirebaseConfig task matches JS validator parity for numeric client_type and non-string package_name", { timeout: 600000 }, async () => {
  const { parseAndValidateGoogleServicesText } = await import("./validate-firebase-config.mjs");
  const workspace = createIsolatedGradleWorkspace();
  try {
    function buildRawConfig(rawTypeToken, location, rawPackageToken = '"com.storymotion.app"') {
      const clientEntry =
        rawTypeToken === undefined
          ? `{ "client_id": "100000000000-testplaceholder.apps.googleusercontent.com" }`
          : `{ "client_id": "100000000000-testplaceholder.apps.googleusercontent.com", "client_type": ${rawTypeToken} }`;
      const oauthBlock =
        location === "oauth_client"
          ? `"oauth_client": [${clientEntry}]`
          : `"oauth_client": [], "services": { "appinvite_service": { "other_platform_oauth_client": [${clientEntry}] } }`;

      return `{
        "project_info": {
          "project_id": "storymotion-1d8cb",
          "project_number": "100000000000"
        },
        "client": [
          {
            "client_info": {
              "mobilesdk_app_id": "1:100000000000:android:0000000000000000",
              "android_client_info": { "package_name": ${rawPackageToken} }
            },
            ${oauthBlock},
            "api_key": [{ "current_key": "test-placeholder-api-key-only" }]
          }
        ],
        "configuration_version": "1"
      }`;
    }

    const matrix = [
      { label: "int_3", raw: "3", accept: true },
      { label: "decimal_3_0", raw: "3.0", accept: true },
      { label: "decimal_3_5", raw: "3.5", accept: false },
      { label: "decimal_3_1", raw: "3.1", accept: false },
      { label: "decimal_2_9", raw: "2.9", accept: false },
      { label: "u32_overflow_3", raw: "4294967299", accept: false },
      { label: "neg_i32_wrap_3", raw: "-4294967293", accept: false },
      { label: "string_3", raw: '"3"', accept: false },
      { label: "bool_true", raw: "true", accept: false },
      { label: "bool_false", raw: "false", accept: false },
      { label: "null_type", raw: "null", accept: false },
      { label: "missing_type", raw: undefined, accept: false },
    ];

    let idx = 0;
    for (const location of ["oauth_client", "other_platform_oauth_client"]) {
      for (const entry of matrix) {
        idx += 1;
        const jsonText = buildRawConfig(entry.raw, location);
        const relFile = `fnd02b-${idx}-${location}-${entry.label}.json`;
        const fullPath = path.join(workspace, "app", relFile);
        fs.writeFileSync(fullPath, jsonText, "utf8");

        let jsAccepted = false;
        try {
          parseAndValidateGoogleServicesText(jsonText);
          jsAccepted = true;
        } catch {
          jsAccepted = false;
        }
        assert.equal(
          jsAccepted,
          entry.accept,
          `JS validator unexpected result for ${location} ${entry.label}`
        );

        const gradleArgs = [
          ":app:validateFirebaseConfig",
          `-Pstorymotion.googleServicesConfigPath=${relFile}`,
        ];
        if (entry.accept) {
          const res = runGradle(workspace, gradleArgs);
          assert.equal(
            res.status,
            0,
            `Expected Gradle accept for ${location} ${entry.label}, got:\n${res.output}`
          );
        } else {
          assertFailsClosed(workspace, gradleArgs, /missing Web OAuth client/);
        }
      }
    }

    // Also verify Gradle & JS parity on non-string package_name rejection (controlled error, no crash)
    for (const rawPkg of ["12345", "true", "null", '["com.storymotion.app"]', '{"v":"com.storymotion.app"}']) {
      idx += 1;
      const jsonText = buildRawConfig("3", "oauth_client", rawPkg);
      const relFile = `fnd02a-pkg-${idx}.json`;
      fs.writeFileSync(path.join(workspace, "app", relFile), jsonText, "utf8");
      assert.throws(() => parseAndValidateGoogleServicesText(jsonText), /package mismatch/);
      assertFailsClosed(
        workspace,
        [":app:validateFirebaseConfig", `-Pstorymotion.googleServicesConfigPath=${relFile}`],
        /package mismatch/
      );
    }
  } finally {
    fs.rmSync(workspace, { recursive: true, force: true });
  }
});
