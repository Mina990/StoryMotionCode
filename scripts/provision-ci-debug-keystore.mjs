import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const DEBUG_KEYSTORE_ALIAS = "androiddebugkey";
const DEBUG_KEYSTORE_PASS = "android";
const INODE_TOKEN_RE = /^\d+:\d+$/;

function defaultKeytoolRunner(args) {
  execFileSync("keytool", args, {
    stdio: ["ignore", "pipe", "pipe"],
  });
}

function unlinkIfMatchesIdentity(targetPath, expectedDev, expectedIno) {
  let stat;
  try {
    stat = fs.lstatSync(targetPath);
  } catch (err) {
    if (err && err.code === "ENOENT") return false;
    throw err;
  }
  if (!stat.isFile() || stat.dev !== expectedDev || stat.ino !== expectedIno) {
    return false;
  }
  fs.unlinkSync(targetPath);
  return true;
}

export function provisionCiDebugKeystore({
  targetPath = path.resolve("debug.keystore"),
  githubEnvPath = process.env.GITHUB_ENV,
  runKeytool = defaultKeytoolRunner,
  hooks = {},
} = {}) {
  if (fs.existsSync(targetPath)) {
    return {
      created: false,
      preservedExisting: true,
      targetPath,
    };
  }

  const targetDir = path.dirname(targetPath);
  fs.mkdirSync(targetDir, { recursive: true });
  const tempDir = fs.mkdtempSync(path.join(targetDir, ".ci-tmp-keystore-"));
  fs.chmodSync(tempDir, 0o700);
  const tempKeystorePath = path.join(tempDir, "debug.keystore");

  let promotedIdentity = null;
  try {
    try {
      runKeytool([
        "-genkeypair",
        "-noprompt",
        "-keystore",
        tempKeystorePath,
        "-alias",
        DEBUG_KEYSTORE_ALIAS,
        "-storepass",
        DEBUG_KEYSTORE_PASS,
        "-keypass",
        DEBUG_KEYSTORE_PASS,
        "-keyalg",
        "RSA",
        "-keysize",
        "2048",
        "-validity",
        "365",
        "-dname",
        "CN=Android Debug,O=Android,C=US",
      ]);
    } catch (err) {
      const stderr = err?.stderr ? String(err.stderr).trim() : "";
      throw new Error(
        stderr
          ? `keytool -genkeypair failed: ${stderr}`
          : `keytool -genkeypair failed: ${err instanceof Error ? err.message : String(err)}`
      );
    }

    try {
      runKeytool([
        "-list",
        "-keystore",
        tempKeystorePath,
        "-alias",
        DEBUG_KEYSTORE_ALIAS,
        "-storepass",
        DEBUG_KEYSTORE_PASS,
      ]);
    } catch (err) {
      const stderr = err?.stderr ? String(err.stderr).trim() : "";
      throw new Error(
        stderr
          ? `Generated CI debug keystore validation failed: ${stderr}`
          : `Generated CI debug keystore validation failed: ${err instanceof Error ? err.message : String(err)}`
      );
    }

    fs.chmodSync(tempKeystorePath, 0o600);
    hooks.beforePromote?.(tempKeystorePath, targetPath);

    const stagedStat = fs.lstatSync(tempKeystorePath);
    if (!stagedStat.isFile() || stagedStat.size <= 0) {
      throw new Error("Generated temporary debug keystore is empty or invalid.");
    }

    try {
      fs.linkSync(tempKeystorePath, targetPath);
    } catch (err) {
      if (err && err.code === "EEXIST") {
        throw new Error(
          `Refusing to overwrite or claim concurrently created ${path.basename(targetPath)} (EEXIST).`
        );
      }
      throw err;
    }
    promotedIdentity = { dev: stagedStat.dev, ino: stagedStat.ino };

    const destStat = fs.lstatSync(targetPath);
    if (!destStat.isFile() || destStat.dev !== stagedStat.dev || destStat.ino !== stagedStat.ino) {
      throw new Error("Promoted debug keystore identity verification failed.");
    }

    const inodeToken = `${destStat.dev}:${destStat.ino}`;
    hooks.onBeforeOwnershipRecord?.(targetPath, inodeToken);
    if (githubEnvPath) {
      fs.appendFileSync(
        githubEnvPath,
        `CI_CREATED_DEBUG_KEYSTORE=1\nCI_DEBUG_KEYSTORE_INODE=${inodeToken}\n`,
        { encoding: "utf8" }
      );
    }

    return {
      created: true,
      preservedExisting: false,
      targetPath,
      inodeToken,
      dev: destStat.dev,
      ino: destStat.ino,
    };
  } catch (err) {
    if (promotedIdentity) {
      try {
        unlinkIfMatchesIdentity(targetPath, promotedIdentity.dev, promotedIdentity.ino);
      } catch {
        // Best-effort rollback only when inode matches promoted file.
      }
    }
    throw err;
  } finally {
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
}

/**
 * Removes targetPath only when CI_CREATED_DEBUG_KEYSTORE === "1" and the
 * destination file's (dev, ino) matches CI_DEBUG_KEYSTORE_INODE.
 * Note: POSIX lstat() followed by unlink() is not single-syscall atomic; safe
 * in isolated per-job CI workspaces, whereas shared mutable workspaces require
 * an external exclusive workspace lock.
 */
export function cleanupCiDebugKeystore({
  targetPath = path.resolve("debug.keystore"),
  env = process.env,
} = {}) {
  let stat;
  try {
    stat = fs.lstatSync(targetPath);
  } catch (err) {
    if (err && err.code === "ENOENT") {
      return { removed: false, reason: "absent" };
    }
    throw err;
  }

  if (env.CI_CREATED_DEBUG_KEYSTORE !== "1" || !INODE_TOKEN_RE.test(env.CI_DEBUG_KEYSTORE_INODE || "")) {
    throw new Error(
      `Refusing to remove ${path.basename(targetPath)}: CI ownership metadata missing.`
    );
  }

  const [expectedDevStr, expectedInoStr] = env.CI_DEBUG_KEYSTORE_INODE.split(":");
  const expectedDev = Number(expectedDevStr);
  const expectedIno = Number(expectedInoStr);

  if (!stat.isFile() || stat.dev !== expectedDev || stat.ino !== expectedIno) {
    throw new Error(
      `Refusing to remove ${path.basename(targetPath)}: file identity does not match CI-created inode.`
    );
  }

  fs.unlinkSync(targetPath);
  return { removed: true, inodeToken: env.CI_DEBUG_KEYSTORE_INODE };
}

function runCli(argv) {
  const mode = argv[0];
  if (mode === "--provision-ci") {
    const targetPath = path.resolve(argv[1] || "debug.keystore");
    const res = provisionCiDebugKeystore({ targetPath });
    console.log(
      res.created
        ? `Provisioned ephemeral CI-only ${path.relative(process.cwd(), targetPath)}.`
        : `Preserved pre-existing ${path.relative(process.cwd(), targetPath)} (skipped CI generation).`
    );
    return;
  }

  if (mode === "--cleanup-ci") {
    const targetPath = path.resolve(argv[1] || "debug.keystore");
    const res = cleanupCiDebugKeystore({ targetPath });
    console.log(
      res.removed
        ? `Removed CI-owned ${path.relative(process.cwd(), targetPath)}.`
        : `Skipped cleanup for ${path.relative(process.cwd(), targetPath)} (${res.reason}).`
    );
    return;
  }

  throw new Error(
    "Usage: node scripts/provision-ci-debug-keystore.mjs [--provision-ci [path] | --cleanup-ci [path]]"
  );
}

if (import.meta.url === `file://${process.argv[1]}`) {
  try {
    runCli(process.argv.slice(2));
  } catch (err) {
    console.error(`ERROR: ${err instanceof Error ? err.message : String(err)}`);
    process.exit(1);
  }
}
