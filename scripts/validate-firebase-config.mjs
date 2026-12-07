import fs from "node:fs";
import path from "node:path";

export const EXPECTED_PROJECT_ID = "storymotion-1d8cb";
export const EXPECTED_PACKAGE_NAME = "com.storymotion.app";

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
  const matchingClient = clients.find(
    (entry) =>
      entry?.client_info?.android_client_info?.package_name?.trim() ===
      expectedPackageName
  );
  if (!matchingClient) {
    const foundPackages = clients
      .map((entry) => entry?.client_info?.android_client_info?.package_name?.trim())
      .filter(Boolean);
    throw new Error(
      `Firebase configuration package mismatch: expected '${expectedPackageName}', found [${foundPackages.join(", ")}].`
    );
  }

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
  };
}

export function resolveRawConfigFromEnv(env = process.env) {
  const rawJson = typeof env.GOOGLE_SERVICES_JSON === "string"
    ? env.GOOGLE_SERVICES_JSON.trim()
    : "";
  if (rawJson.length > 0) {
    return rawJson;
  }

  const rawB64 = typeof env.GOOGLE_SERVICES_JSON_BASE64 === "string"
    ? env.GOOGLE_SERVICES_JSON_BASE64.trim()
    : "";
  if (rawB64.length > 0) {
    const decoded = Buffer.from(rawB64, "base64").toString("utf8").trim();
    if (!decoded) {
      throw new Error("GOOGLE_SERVICES_JSON_BASE64 decoded to an empty string.");
    }
    return decoded;
  }

  throw new Error(
    "Missing protected Firebase secret: set GOOGLE_SERVICES_JSON or GOOGLE_SERVICES_JSON_BASE64 in GitHub Actions Secrets for project 'storymotion-1d8cb' and package 'com.storymotion.app'."
  );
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

export function provisionFirebaseConfigFromEnv({
  env = process.env,
  targetPath = path.resolve("app/google-services.json"),
} = {}) {
  const rawText = resolveRawConfigFromEnv(env);
  const summary = parseAndValidateGoogleServicesText(rawText);
  fs.mkdirSync(path.dirname(targetPath), { recursive: true });
  fs.writeFileSync(targetPath, rawText.endsWith("\n") ? rawText : `${rawText}\n`, {
    encoding: "utf8",
    mode: 0o600,
  });
  fs.chmodSync(targetPath, 0o600);
  return summary;
}

function runCli(argv) {
  const mode = argv[0];
  if (mode === "--provision-ci") {
    const targetPath = argv[1]
      ? path.resolve(argv[1])
      : path.resolve("app/google-services.json");
    const summary = provisionFirebaseConfigFromEnv({ targetPath });
    console.log(
      `Provisioned and validated ${path.relative(process.cwd(), targetPath)} for project '${summary.projectId}' and package '${summary.packageName}'.`
    );
    return;
  }

  if (mode === "--check") {
    const targetPath = path.resolve(argv[1] || "app/google-services.json");
    if (!fs.existsSync(targetPath)) {
      throw new Error(
        `Missing ${path.relative(process.cwd(), targetPath)}. Runnable Android APKs require valid Firebase configuration for project '${EXPECTED_PROJECT_ID}' and package '${EXPECTED_PACKAGE_NAME}'.`
      );
    }
    const rawText = fs.readFileSync(targetPath, "utf8");
    const summary = parseAndValidateGoogleServicesText(rawText);
    console.log(
      `Validated ${path.relative(process.cwd(), targetPath)} for project '${summary.projectId}' and package '${summary.packageName}'.`
    );
    return;
  }

  throw new Error(
    "Usage: node scripts/validate-firebase-config.mjs [--provision-ci [path] | --check [path]]"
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
