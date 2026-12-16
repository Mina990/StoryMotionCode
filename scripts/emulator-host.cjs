const { URL } = require("node:url");

const ALLOWED_LOOPBACK_HOSTS = new Set(["127.0.0.1", "localhost", "::1"]);

function normalizeHostname(hostname) {
  return String(hostname || "").replace(/^\[|\]$/g, "");
}

function validateEmulatorHost(rawValue, { name = "EMULATOR_HOST", defaultHost } = {}) {
  const effective = rawValue === undefined ? defaultHost : rawValue;
  if (typeof effective !== "string" || effective.length === 0) {
    throw new Error(
      `Invalid ${name}: expected explicit loopback host:port (e.g. 127.0.0.1:8085), received empty value.`
    );
  }
  if (effective !== effective.trim() || /\s/.test(effective)) {
    throw new Error(`Invalid ${name}: whitespace is not permitted.`);
  }
  if (effective.includes("://") || /[/?#@\\%,]/.test(effective)) {
    throw new Error(
      `Invalid ${name}: URL schemes, paths, queries, fragments, and credentials are not permitted.`
    );
  }
  if (!/^[A-Za-z0-9.:\[\]-]+$/.test(effective)) {
    throw new Error(`Invalid ${name}: contains disallowed characters.`);
  }

  let hostnameRaw;
  let portStr;
  if (effective.startsWith("[")) {
    const match = /^\[([^\]]+)\]:([0-9]+)$/.exec(effective);
    if (!match) {
      throw new Error(`Invalid ${name}: malformed bracketed IPv6 host:port.`);
    }
    hostnameRaw = match[1];
    portStr = match[2];
  } else {
    const colonCount = (effective.match(/:/g) || []).length;
    if (colonCount !== 1) {
      throw new Error(`Invalid ${name}: expected explicit host:port format.`);
    }
    const idx = effective.lastIndexOf(":");
    hostnameRaw = effective.slice(0, idx);
    portStr = effective.slice(idx + 1);
  }

  if (!ALLOWED_LOOPBACK_HOSTS.has(hostnameRaw)) {
    throw new Error(
      `Invalid ${name}: '${hostnameRaw}' is not an allowed explicit loopback address (allowed: 127.0.0.1, localhost, [::1]).`
    );
  }

  if (!/^[1-9][0-9]{0,4}$/.test(portStr)) {
    throw new Error(`Invalid ${name}: invalid port '${portStr}'.`);
  }
  const port = Number(portStr);
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new Error(`Invalid ${name}: port out of range (${portStr}).`);
  }

  const hostPort = hostnameRaw === "::1" ? `[::1]:${port}` : `${hostnameRaw}:${port}`;
  const origin = `http://${hostPort}`;
  const parsed = new URL(origin);
  const parsedHost = normalizeHostname(parsed.hostname);
  if (
    parsed.protocol !== "http:" ||
    !ALLOWED_LOOPBACK_HOSTS.has(parsedHost) ||
    parsed.port !== String(port)
  ) {
    throw new Error(`Invalid ${name}: URL normalization verification failed.`);
  }

  return {
    hostname: hostnameRaw,
    port,
    hostPort,
    origin,
  };
}

function assertLoopbackHttpUrl(urlString, { expectedOrigin, label = "emulator request" } = {}) {
  let parsed;
  try {
    parsed = new URL(String(urlString));
  } catch {
    throw new Error(`SECURITY GUARD: Malformed URL in ${label}: ${String(urlString)}`);
  }
  if (parsed.protocol !== "http:") {
    throw new Error(`SECURITY GUARD: Refusing non-HTTP ${label}: ${parsed.protocol}`);
  }
  if (parsed.username !== "" || parsed.password !== "") {
    throw new Error(`SECURITY GUARD: Refusing embedded credentials in ${label}.`);
  }
  const normHost = normalizeHostname(parsed.hostname);
  if (!ALLOWED_LOOPBACK_HOSTS.has(normHost)) {
    throw new Error(`SECURITY GUARD: Refusing non-loopback host '${normHost}' in ${label}.`);
  }
  if (expectedOrigin && parsed.origin !== expectedOrigin) {
    throw new Error(
      `SECURITY GUARD: Origin '${parsed.origin}' does not match validated emulator origin '${expectedOrigin}' in ${label}.`
    );
  }
  return parsed.toString();
}

function assertNoRedirectResponse(response, label = "emulator request") {
  if (!response) {
    throw new Error(`SECURITY GUARD: Missing HTTP response in ${label}.`);
  }
  const status = Number(response.status || 0);
  if (response.redirected || response.type === "opaqueredirect" || (status >= 300 && status < 400)) {
    throw new Error(`SECURITY GUARD: Refusing HTTP redirect in ${label} (status=${status}).`);
  }
  return response;
}

async function emulatorFetch(url, options = {}, { fetchImpl = fetch, label = "emulator request" } = {}) {
  let response;
  try {
    response = await fetchImpl(url, {
      ...options,
      redirect: "error",
    });
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    const causeMsg = err && typeof err === "object" && err.cause ? String(err.cause.message || err.cause) : "";
    if (/redirect/i.test(msg) || /redirect/i.test(causeMsg)) {
      throw new Error(`SECURITY GUARD: Refusing HTTP redirect in ${label}: ${causeMsg || msg}`);
    }
    throw err;
  }
  return assertNoRedirectResponse(response, label);
}

module.exports = {
  ALLOWED_LOOPBACK_HOSTS,
  validateEmulatorHost,
  assertLoopbackHttpUrl,
  assertNoRedirectResponse,
  emulatorFetch,
};
