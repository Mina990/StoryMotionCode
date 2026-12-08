import test from "node:test";
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  cleanupCiDebugKeystore,
  provisionCiDebugKeystore,
} from "./provision-ci-debug-keystore.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT_PATH = path.join(__dirname, "provision-ci-debug-keystore.mjs");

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

test("provisions ephemeral CI debug.keystore, validates alias via keytool -list, writes 0600 & ownership inode, and cleans up safely", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-ks-ok-"));
  try {
    const target = path.join(dir, "debug.keystore");
    const ghEnv = path.join(dir, "github.env");
    const result = provisionCiDebugKeystore({
      targetPath: target,
      githubEnvPath: ghEnv,
    });
    assert.equal(result.created, true);
    assert.equal(result.preservedExisting, false);
    assert.equal(fs.existsSync(target), true);
    assert.equal(fs.statSync(target).mode & 0o777, 0o600);
    assert.equal(
      fs.readdirSync(dir).filter((name) => name.startsWith(".ci-tmp-keystore-")).length,
      0
    );

    const listOutput = execFileSync(
      "keytool",
      ["-list", "-keystore", target, "-alias", "androiddebugkey", "-storepass", "android"],
      { encoding: "utf8" }
    );
    assert.match(listOutput, /androiddebugkey/);

    const envText = fs.readFileSync(ghEnv, "utf8");
    assert.match(envText, /CI_CREATED_DEBUG_KEYSTORE=1/);
    assert.ok(envText.includes(`CI_DEBUG_KEYSTORE_INODE=${result.inodeToken}`));

    // Refuses cleanup if ownership metadata is missing or inode does not match.
    assert.throws(
      () => cleanupCiDebugKeystore({ targetPath: target, env: {} }),
      /CI ownership metadata missing/
    );
    assert.throws(
      () =>
        cleanupCiDebugKeystore({
          targetPath: target,
          env: {
            CI_CREATED_DEBUG_KEYSTORE: "1",
            CI_DEBUG_KEYSTORE_INODE: `${result.dev}:${result.ino + 77777}`,
          },
        }),
      /does not match CI-created inode/
    );
    assert.equal(fs.existsSync(target), true);

    const cleaned = cleanupCiDebugKeystore({
      targetPath: target,
      env: {
        CI_CREATED_DEBUG_KEYSTORE: "1",
        CI_DEBUG_KEYSTORE_INODE: result.inodeToken,
      },
    });
    assert.equal(cleaned.removed, true);
    assert.equal(fs.existsSync(target), false);
    assert.deepEqual(cleanupCiDebugKeystore({ targetPath: target, env: {} }), {
      removed: false,
      reason: "absent",
    });
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("preserves pre-existing debug.keystore untouched without recording CI ownership", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-ks-existing-"));
  try {
    const target = path.join(dir, "debug.keystore");
    const ghEnv = path.join(dir, "github.env");
    fs.writeFileSync(target, "local-developer-keystore-sentinel", "utf8");
    fs.writeFileSync(ghEnv, "", "utf8");
    const beforeStat = fs.lstatSync(target);

    const result = provisionCiDebugKeystore({
      targetPath: target,
      githubEnvPath: ghEnv,
    });
    assert.equal(result.created, false);
    assert.equal(result.preservedExisting, true);
    assert.equal(fs.readFileSync(target, "utf8"), "local-developer-keystore-sentinel");
    assert.equal(fs.lstatSync(target).ino, beforeStat.ino);
    assert.equal(fs.readFileSync(ghEnv, "utf8"), "");
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("cleans temp directory and surfaces stderr cleanly on keytool failure without printing passwords", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-ks-fail-"));
  try {
    const target = path.join(dir, "debug.keystore");
    assert.throws(
      () =>
        provisionCiDebugKeystore({
          targetPath: target,
          runKeytool: () => {
            const err = new Error("keytool exited 1");
            err.stderr = Buffer.from("Keystore generation error: invalid algorithm");
            throw err;
          },
        }),
      (err) =>
        /keytool -genkeypair failed: Keystore generation error/.test(err.message) &&
        !err.message.includes("-storepass") &&
        !err.message.includes("androiddebugkey")
    );
    assert.equal(fs.existsSync(target), false);
    assert.equal(
      fs.readdirSync(dir).filter((name) => name.startsWith(".ci-tmp-keystore-")).length,
      0
    );
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("rejects concurrent pre-creation via EEXIST and rolls back if ownership persistence fails", () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-ks-race-hook-"));
  try {
    const target1 = path.join(dir, "race1", "debug.keystore");
    const ghEnv1 = path.join(dir, "race1.env");
    fs.writeFileSync(ghEnv1, "", "utf8");

    assert.throws(
      () =>
        provisionCiDebugKeystore({
          targetPath: target1,
          githubEnvPath: ghEnv1,
          hooks: {
            beforePromote: () => {
              fs.writeFileSync(target1, "concurrent-winner-bytes", "utf8");
            },
          },
        }),
      /EEXIST/
    );
    assert.equal(fs.readFileSync(target1, "utf8"), "concurrent-winner-bytes");
    assert.equal(fs.readFileSync(ghEnv1, "utf8"), "");
    assert.equal(
      fs.readdirSync(path.dirname(target1)).filter((name) => name.startsWith(".ci-tmp-keystore-")).length,
      0
    );

    const target2 = path.join(dir, "race2", "debug.keystore");
    const ghEnv2 = path.join(dir, "race2.env");
    fs.writeFileSync(ghEnv2, "", "utf8");
    assert.throws(
      () =>
        provisionCiDebugKeystore({
          targetPath: target2,
          githubEnvPath: ghEnv2,
          hooks: {
            onBeforeOwnershipRecord: () => {
              throw new Error("simulated env write failure");
            },
          },
        }),
      /simulated env write failure/
    );
    assert.equal(fs.existsSync(target2), false);
    assert.equal(fs.readFileSync(ghEnv2, "utf8"), "");
    assert.equal(
      fs.readdirSync(path.dirname(target2)).filter((name) => name.startsWith(".ci-tmp-keystore-")).length,
      0
    );
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test("real parallel child processes racing --provision-ci never overwrite existing keystore and yield a single owner", async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "sm-ks-spawn-"));
  try {
    const target = path.join(dir, "debug.keystore");
    const ghEnvA = path.join(dir, "a.env");
    const ghEnvB = path.join(dir, "b.env");
    fs.writeFileSync(ghEnvA, "", "utf8");
    fs.writeFileSync(ghEnvB, "", "utf8");

    const [resA, resB] = await Promise.all([
      runCliAsync(["--provision-ci", target], { GITHUB_ENV: ghEnvA }),
      runCliAsync(["--provision-ci", target], { GITHUB_ENV: ghEnvB }),
    ]);

    const envA = fs.readFileSync(ghEnvA, "utf8");
    const envB = fs.readFileSync(ghEnvB, "utf8");
    const owners = [envA, envB].filter((text) => text.includes("CI_CREATED_DEBUG_KEYSTORE=1"));
    assert.equal(owners.length, 1);

    const st = fs.lstatSync(target);
    assert.ok(owners[0].includes(`CI_DEBUG_KEYSTORE_INODE=${st.dev}:${st.ino}`));
    // Either loser observed EEXIST (non-zero) or skipped after winner finished (zero, preserved).
    if (resA.code !== 0 || resB.code !== 0) {
      const failed = resA.code !== 0 ? resA : resB;
      assert.match(failed.stderr, /EEXIST/);
    }
    execFileSync(
      "keytool",
      ["-list", "-keystore", target, "-alias", "androiddebugkey", "-storepass", "android"],
      { stdio: "ignore" }
    );
    assert.equal(
      fs.readdirSync(dir).filter((name) => name.startsWith(".ci-tmp-keystore-")).length,
      0
    );
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
