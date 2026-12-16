import { spawn } from "node:child_process";
import hostValidator from "./emulator-host.cjs";

const { validateEmulatorHost } = hostValidator;

const args = process.argv.slice(2);
if (args.length === 0) {
  console.error("Usage: node scripts/run-with-emulator-env.mjs <node-test-args...>");
  process.exit(1);
}

let firestoreHost;
let authHost;
try {
  firestoreHost = validateEmulatorHost(process.env.FIRESTORE_EMULATOR_HOST, {
    name: "FIRESTORE_EMULATOR_HOST",
    defaultHost: "127.0.0.1:8085",
  }).hostPort;
  authHost = validateEmulatorHost(process.env.FIREBASE_AUTH_EMULATOR_HOST, {
    name: "FIREBASE_AUTH_EMULATOR_HOST",
    defaultHost: "127.0.0.1:9099",
  }).hostPort;
} catch (err) {
  console.error(`ERROR: ${err instanceof Error ? err.message : String(err)}`);
  process.exit(1);
}

const env = {
  ...process.env,
  FIRESTORE_EMULATOR_HOST: firestoreHost,
  FIREBASE_AUTH_EMULATOR_HOST: authHost,
};

const child = spawn(process.execPath, ["--test", ...args], {
  stdio: "inherit",
  env,
});

child.on("exit", (code, signal) => {
  if (signal) {
    process.kill(process.pid, signal);
  }
  process.exit(code ?? 1);
});

child.on("error", (err) => {
  console.error("Failed to launch node test runner:", err);
  process.exit(1);
});
