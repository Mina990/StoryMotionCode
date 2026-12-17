import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";

export const EXPECTED_PROJECT_ID = "storymotion-1d8cb";
export const EXPECTED_PACKAGE_NAME = "com.storymotion.app";

const CANONICAL_PADDED_BASE64_RE =
  /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=|[A-Za-z0-9+/]{4})$/;
const STRICT_SHA256_HEX_RE = /^[0-9a-fA-F]{64}$/;
const INODE_TOKEN_RE = /^\d+:\d+$/;

export function canonicalizeJsonValue(value) {
  if (Array.isArray(value)) {
    return value.map((item) => canonicalizeJsonValue(item));
  }
  if (value !== null && typeof value === "object") {
    const sorted = {};
    for (const key of Object.keys(value).sort()) {
      sorted[key] = canonicalizeJsonValue(value[key]);
    }
    return sorted;
  }
  return value;
}

export function computeCanonicalFirebaseSha256(parsedConfig) {
  const canonicalText = JSON.stringify(canonicalizeJsonValue(parsedConfig));
  return crypto.createHash("sha256").update(canonicalText, "utf8").digest("hex");
}

export function validateExpectedSha256Format(rawValue) {
  if (typeof rawValue !== "string" || rawValue.length === 0) {
    throw new Error(
      "Missing EXPECTED_GOOGLE_SERVICES_SHA256: protected CI requires a 64-character hexadecimal SHA-256 digest."
    );
  }
  if (!STRICT_SHA256_HEX_RE.test(rawValue)) {
    throw new Error(
      "Invalid EXPECTED_GOOGLE_SERVICES_SHA256: expected exactly 64 hexadecimal characters with no whitespace or prefixes."
    );
  }
  return rawValue.toLowerCase();
}

export function decodeStrictCanonicalBase64(rawValue) {
  if (typeof rawValue !== "string" || rawValue.length === 0) {
    throw new Error("Invalid GOOGLE_SERVICES_JSON_BASE64: value must be a non-empty Base64 string.");
  }
  if (/\s/.test(rawValue)) {
    throw new Error(
      "Invalid GOOGLE_SERVICES_JSON_BASE64: whitespace or line breaks are not permitted."
    );
  }
  if (rawValue.length % 4 !== 0 || !CANONICAL_PADDED_BASE64_RE.test(rawValue)) {
    throw new Error(
      "Invalid GOOGLE_SERVICES_JSON_BASE64: value is not canonical padded standard RFC 4648 Base64."
    );
  }
  const decodedBuffer = Buffer.from(rawValue, "base64");
  if (decodedBuffer.toString("base64") !== rawValue) {
    throw new Error(
      "Invalid GOOGLE_SERVICES_JSON_BASE64: non-canonical Base64 padding bits detected."
    );
  }
  if (decodedBuffer.length === 0) {
    throw new Error("GOOGLE_SERVICES_JSON_BASE64 decoded to an empty buffer.");
  }
  return decodedBuffer;
}

export function validateGoogleServicesJson(
  config,
  {
    expectedProjectId = EXPECTED_PROJECT_ID,
    expectedPackageName = EXPECTED_PACKAGE_NAME,
  } = {}
) {
  if (!config || typeof config !== "object" || Array.isArray(config)) {
    throw new Error("Invalid Firebase configuration: expected a JSON object.");
  }

  const projectId =
    typeof config.project_info?.project_id === "string"
      ? config.project_info.project_id.trim()
      : "";
  if (!projectId) {
    throw new Error("Invalid Firebase configuration: missing project_info.project_id.");
  }
  if (projectId !== expectedProjectId) {
    throw new Error(
      `Firebase configuration project mismatch: expected '${expectedProjectId}', found '${projectId}'.`
    );
  }

  const clients = Array.isArray(config.client) ? config.client : [];
  const matchingClients = clients.filter((entry) => {
    const rawPkg = entry?.client_info?.android_client_info?.package_name;
    return typeof rawPkg === "string" && rawPkg.trim() === expectedPackageName;
  });
  if (matchingClients.length === 0) {
    const foundPackages = clients
      .map((entry) => {
        const rawPkg = entry?.client_info?.android_client_info?.package_name;
        return typeof rawPkg === "string" ? rawPkg.trim() : "";
      })
      .filter(Boolean);
    throw new Error(
      `Firebase configuration package mismatch: expected '${expectedPackageName}', found [${foundPackages.join(", ")}].`
    );
  }
  if (matchingClients.length > 1) {
    throw new Error(
      `Invalid Firebase configuration: duplicate Android client entries (${matchingClients.length}) found for '${expectedPackageName}'.`
    );
  }

  const matchingClient = matchingClients[0];

  const appId =
    typeof matchingClient.client_info?.mobilesdk_app_id === "string"
      ? matchingClient.client_info.mobilesdk_app_id.trim()
      : "";
  if (!appId) {
    throw new Error(
      `Invalid Firebase configuration for '${expectedPackageName}': missing client_info.mobilesdk_app_id.`
    );
  }

  const apiKeys = Array.isArray(matchingClient.api_key) ? matchingClient.api_key : [];
  const hasApiKey = apiKeys.some(
    (entry) => typeof entry?.current_key === "string" && entry.current_key.trim().length > 0
  );
  if (!hasApiKey) {
    throw new Error(
      `Invalid Firebase configuration for '${expectedPackageName}': missing non-empty api_key.`
    );
  }

  const directOauth = Array.isArray(matchingClient.oauth_client)
    ? matchingClient.oauth_client
    : [];
  const inviteOauth = Array.isArray(
    matchingClient.services?.appinvite_service?.other_platform_oauth_client
  )
    ? matchingClient.services.appinvite_service.other_platform_oauth_client
    : [];
  const hasWebOauthClient = [...directOauth, ...inviteOauth].some(
    (entry) =>
      entry?.client_type === 3 &&
      typeof entry?.client_id === "string" &&
      entry.client_id.trim().length > 0
  );
  if (!hasWebOauthClient) {
    throw new Error(
      `Invalid Firebase configuration for '${expectedPackageName}': missing Web OAuth client (client_type 3) needed for Google Sign-In.`
    );
  }

  return {
    projectId,
    packageName: expectedPackageName,
    hasWebOauthClient: true,
    canonicalSha256: computeCanonicalFirebaseSha256(config),
  };
}

export function parseAndValidateGoogleServicesText(rawText) {
  let parsed;
  try {
    parsed = JSON.parse(rawText);
  } catch {
    throw new Error("Invalid Firebase configuration: content is not valid JSON.");
  }
  return validateGoogleServicesJson(parsed);
}

export function resolveValidatedConfigFromEnv(env = process.env) {
  const hasRaw = typeof env.GOOGLE_SERVICES_JSON === "string" && env.GOOGLE_SERVICES_JSON.length > 0;
  const hasB64 =
    typeof env.GOOGLE_SERVICES_JSON_BASE64 === "string" &&
    env.GOOGLE_SERVICES_JSON_BASE64.length > 0;

  if (!hasRaw && !hasB64) {
    throw new Error(
      "Missing protected Firebase secret: set GOOGLE_SERVICES_JSON or GOOGLE_SERVICES_JSON_BASE64 in protected CI Environment 'ci-firebase-config'."
    );
  }

  let rawBuffer = null;
  let rawSummary = null;
  if (hasRaw) {
    rawBuffer = Buffer.from(env.GOOGLE_SERVICES_JSON, "utf8");
    rawSummary = parseAndValidateGoogleServicesText(env.GOOGLE_SERVICES_JSON);
  }

  let b64Buffer = null;
  let b64Summary = null;
  if (hasB64) {
    b64Buffer = decodeStrictCanonicalBase64(env.GOOGLE_SERVICES_JSON_BASE64);
    b64Summary = parseAndValidateGoogleServicesText(b64Buffer.toString("utf8"));
  }

  if (hasRaw && hasB64) {
    if (!rawBuffer.equals(b64Buffer) || rawSummary.canonicalSha256 !== b64Summary.canonicalSha256) {
      throw new Error(
        "Conflicting Firebase secrets: GOOGLE_SERVICES_JSON and GOOGLE_SERVICES_JSON_BASE64 do not resolve to identical valid configuration bytes."
      );
    }
    return {
      source: "GOOGLE_SERVICES_JSON + GOOGLE_SERVICES_JSON_BASE64 (identical)",
      configBytes: rawBuffer,
      summary: rawSummary,
    };
  }

  if (hasRaw) {
    return {
      source: "GOOGLE_SERVICES_JSON",
      configBytes: rawBuffer,
      summary: rawSummary,
    };
  }

  return {
    source: "GOOGLE_SERVICES_JSON_BASE64",
    configBytes: b64Buffer,
    summary: b64Summary,
  };
}

function digestsEqualConstantTime(expectedLowerHex, actualLowerHex) {
  const expectedBuf = Buffer.from(expectedLowerHex, "hex");
  const actualBuf = Buffer.from(actualLowerHex, "hex");
  return expectedBuf.length === 32 && actualBuf.length === 32 && crypto.timingSafeEqual(expectedBuf, actualBuf);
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

export function provisionFirebaseConfigFromEnv({
  env = process.env,
  targetPath = path.resolve("app/google-services.json"),
  githubEnvPath = env.GITHUB_ENV,
  requireExpectedSha256 = true,
  expectedSha256Override = undefined,
  hooks = {},
} = {}) {
  const rawExpected =
    expectedSha256Override !== undefined ? expectedSha256Override : env.EXPECTED_GOOGLE_SERVICES_SHA256;

  let expectedSha256 = null;
  if (requireExpectedSha256 || (typeof rawExpected === "string" && rawExpected.length > 0)) {
    expectedSha256 = validateExpectedSha256Format(rawExpected);
  }

  const resolved = resolveValidatedConfigFromEnv(env);
  const actualSha256 = resolved.summary.canonicalSha256;

  if (expectedSha256 !== null && !digestsEqualConstantTime(expectedSha256, actualSha256)) {
    throw new Error(
      `Firebase configuration canonical SHA-256 mismatch (source: ${resolved.source}, expected_sha256: ${expectedSha256}, actual_sha256: ${actualSha256}).`
    );
  }

  if (fs.existsSync(targetPath)) {
    throw new Error(
      `Refusing to overwrite pre-existing Firebase configuration at ${path.basename(targetPath)}.`
    );
  }

  const targetDir = path.dirname(targetPath);
  fs.mkdirSync(targetDir, { recursive: true });
  const tmpPath = path.join(
    targetDir,
    `.${path.basename(targetPath)}.tmp.${process.pid}.${crypto.randomBytes(6).toString("hex")}`
  );

  let fd = null;
  let promotedIdentity = null;
  let tmpUnlinked = false;
  try {
    fd = fs.openSync(tmpPath, fs.constants.O_WRONLY | fs.constants.O_CREAT | fs.constants.O_EXCL, 0o600);
    fs.writeFileSync(fd, resolved.configBytes);
    hooks.afterStageWrite?.(tmpPath);
    fs.fsyncSync(fd);
    fs.closeSync(fd);
    fd = null;
    fs.chmodSync(tmpPath, 0o600);

    hooks.beforePromote?.(tmpPath, targetPath);
    const stagedStat = fs.lstatSync(tmpPath);
    try {
      fs.linkSync(tmpPath, targetPath);
    } catch (err) {
      if (err && err.code === "EEXIST") {
        throw new Error(
          `Refusing to overwrite concurrently created Firebase configuration at ${path.basename(targetPath)} (EEXIST).`
        );
      }
      throw err;
    }
    promotedIdentity = { dev: stagedStat.dev, ino: stagedStat.ino };

    const destStat = fs.lstatSync(targetPath);
    if (!destStat.isFile() || destStat.dev !== stagedStat.dev || destStat.ino !== stagedStat.ino) {
      throw new Error("Promoted Firebase configuration identity verification failed.");
    }

    fs.unlinkSync(tmpPath);
    tmpUnlinked = true;

    const inodeToken = `${destStat.dev}:${destStat.ino}`;
    hooks.onBeforeOwnershipRecord?.(targetPath, inodeToken);
    if (githubEnvPath) {
      fs.appendFileSync(
        githubEnvPath,
        `CI_CREATED_GOOGLE_SERVICES_JSON=1\nCI_GOOGLE_SERVICES_INODE=${inodeToken}\n`,
        { encoding: "utf8" }
      );
    }

    return {
      ...resolved.summary,
      source: resolved.source,
      expectedSha256,
      actualSha256,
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
    if (fd !== null) {
      try {
        fs.closeSync(fd);
      } catch {
        // Ignore close error on cleanup path.
      }
    }
    if (!tmpUnlinked) {
      try {
        fs.unlinkSync(tmpPath);
      } catch {
        // Ignore missing temp file on cleanup path.
      }
    }
  }
}

/**
 * Removes targetPath only when CI_CREATED_GOOGLE_SERVICES_JSON === "1" and the
 * destination file's (dev, ino) matches CI_GOOGLE_SERVICES_INODE.
 * Note: POSIX lstat() followed by unlink() is not single-syscall atomic; safe
 * in isolated per-job CI workspaces, whereas shared mutable workspaces require
 * an external exclusive workspace lock.
 */
export function cleanupProvisionedFirebaseConfig({
  targetPath = path.resolve("app/google-services.json"),
  env = process.env,
} = {}) {
  let exists = false;
  let stat;
  try {
    stat = fs.lstatSync(targetPath);
    exists = true;
  } catch (err) {
    if (err && err.code === "ENOENT") {
      return { removed: false, reason: "absent" };
    }
    throw err;
  }

  if (env.CI_CREATED_GOOGLE_SERVICES_JSON !== "1" || !INODE_TOKEN_RE.test(env.CI_GOOGLE_SERVICES_INODE || "")) {
    if (exists) {
      throw new Error(
        `Refusing to remove ${path.basename(targetPath)}: CI ownership metadata missing.`
      );
    }
    return { removed: false, reason: "no_ownership" };
  }

  const [expectedDevStr, expectedInoStr] = env.CI_GOOGLE_SERVICES_INODE.split(":");
  const expectedDev = Number(expectedDevStr);
  const expectedIno = Number(expectedInoStr);

  if (!stat.isFile() || stat.dev !== expectedDev || stat.ino !== expectedIno) {
    throw new Error(
      `Refusing to remove ${path.basename(targetPath)}: file identity does not match CI-created inode.`
    );
  }

  fs.unlinkSync(targetPath);
  return { removed: true, inodeToken: env.CI_GOOGLE_SERVICES_INODE };
}

function runCli(argv) {
  const mode = argv[0];
  if (mode === "--provision-ci") {
    let targetArg = "app/google-services.json";
    let expectedArg;
    for (let i = 1; i < argv.length; i += 1) {
      const arg = argv[i];
      if (arg === "--require-expected-sha256") {
        continue;
      } else if (arg === "--expected-sha256" && i + 1 < argv.length) {
        expectedArg = argv[++i];
      } else if (!arg.startsWith("-")) {
        targetArg = arg;
      } else {
        throw new Error(`Unknown option: ${arg}`);
      }
    }
    const targetPath = path.resolve(targetArg);
    const result = provisionFirebaseConfigFromEnv({
      targetPath,
      requireExpectedSha256: true,
      expectedSha256Override: expectedArg,
    });
    console.log(
      `Provisioned and validated ${path.relative(process.cwd(), targetPath)} (source: ${result.source}, project: '${result.projectId}', package: '${result.packageName}', expected_sha256: ${result.expectedSha256}, actual_sha256: ${result.actualSha256}).`
    );
    return;
  }

  if (mode === "--cleanup-ci") {
    const targetPath = path.resolve(argv[1] || "app/google-services.json");
    const result = cleanupProvisionedFirebaseConfig({ targetPath });
    console.log(
      result.removed
        ? `Removed CI-owned ${path.relative(process.cwd(), targetPath)}.`
        : `Skipped cleanup for ${path.relative(process.cwd(), targetPath)} (${result.reason}).`
    );
    return;
  }

  if (mode === "--check") {
    let targetArg = "app/google-services.json";
    let expectedArg;
    for (let i = 1; i < argv.length; i += 1) {
      const arg = argv[i];
      if (arg === "--expected-sha256" && i + 1 < argv.length) {
        expectedArg = argv[++i];
      } else if (!arg.startsWith("-")) {
        targetArg = arg;
      } else {
        throw new Error(`Unknown option: ${arg}`);
      }
    }
    const targetPath = path.resolve(targetArg);
    if (!fs.existsSync(targetPath)) {
      throw new Error(
        `Missing ${path.relative(process.cwd(), targetPath)}. Runnable Android APKs require valid Firebase configuration for project '${EXPECTED_PROJECT_ID}' and package '${EXPECTED_PACKAGE_NAME}'.`
      );
    }
    const rawText = fs.readFileSync(targetPath, "utf8");
    const summary = parseAndValidateGoogleServicesText(rawText);
    const optionalExpected =
      expectedArg !== undefined ? expectedArg : process.env.EXPECTED_GOOGLE_SERVICES_SHA256;
    if (typeof optionalExpected === "string" && optionalExpected.length > 0) {
      const expectedSha256 = validateExpectedSha256Format(optionalExpected);
      if (!digestsEqualConstantTime(expectedSha256, summary.canonicalSha256)) {
        throw new Error(
          `Local Firebase configuration canonical SHA-256 mismatch (expected_sha256: ${expectedSha256}, actual_sha256: ${summary.canonicalSha256}).`
        );
      }
    }
    console.log(
      `Validated ${path.relative(process.cwd(), targetPath)} for project '${summary.projectId}' and package '${summary.packageName}' (canonical_sha256: ${summary.canonicalSha256}).`
    );
    return;
  }

  throw new Error(
    "Usage: node scripts/validate-firebase-config.mjs [--provision-ci [path] [--require-expected-sha256] | --cleanup-ci [path] | --check [path] [--expected-sha256 <hex>]]"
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
