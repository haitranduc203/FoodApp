import assert from "node:assert/strict";
import net from "node:net";
import test from "node:test";
import {
  DEFAULT_PROJECT_ID,
  ImportError,
  importSeedToEmulator,
  verifyFirebaseEmulator,
} from "../import-seed-emulator.mjs";
import {
  ensureEmulatorAvailable,
  TEST_EMULATOR_URL,
  withLocalHttpServer,
} from "./test-helpers.mjs";

const EMU_TEST_NAMESPACE = "demo-uilovefoodapp-test-emuverify-rtdb";
const WRITE_METHODS = new Set(["PUT", "PATCH", "POST", "DELETE"]);

test("EMU-01, EMU-02 & EMU-11: Real Firebase RTDB Emulator passes verification (initial & populated) and completes atomic import", async () => {
  await ensureEmulatorAvailable();

  // EMU-01: Verify real Emulator endpoint returns authentic Firebase RTDB headers & array schema
  const info1 = await verifyFirebaseEmulator(TEST_EMULATOR_URL, DEFAULT_PROJECT_ID);
  assert.equal(info1.verified, true);
  assert.equal(Array.isArray(info1.databases), true);
  assert.ok(info1.firebaseProjectHeader || info1.firebaseUuidHeader);

  // EMU-11: Valid atomic import succeeds on real Emulator (creates EMU_TEST_NAMESPACE if not yet created)
  const importRes = await importSeedToEmulator({
    emulatorUrl: TEST_EMULATOR_URL,
    namespace: EMU_TEST_NAMESPACE,
  });
  assert.equal(importRes.emulatorVerified, true);
  assert.equal(importRes.writeRequestCount, 1);
  assert.equal(importRes.readBackCounts.categories, 9);
  assert.equal(importRes.readBackCounts.foods, 64);

  // EMU-02: Verify real Emulator endpoint again after database namespace exists
  const info2 = await verifyFirebaseEmulator(TEST_EMULATOR_URL, DEFAULT_PROJECT_ID);
  assert.equal(info2.verified, true);
  assert.ok(info2.databases.includes(EMU_TEST_NAMESPACE));
});

test("EMU-03..EMU-10: Non-Emulator local HTTP servers (HTML 200, plain text 200, wrong JSON schema, malformed JSON, 404/500, 301/302/307/308 redirects, connection refused, timeout) are rejected BEFORE any write request", async () => {
  let cumulativeWriteRequests = 0;

  // EMU-03: HTTP 200 returning HTML
  await withLocalHttpServer(
    (_req, res) => {
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<!doctype html><html><body><h1>Not Firebase</h1></body></html>");
    },
    async ({ origin, requests }) => {
      await assert.rejects(
        () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE }),
        (err) => err instanceof ImportError && err.code === "EMULATOR_VERIFICATION_ERROR"
      );
      const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
      cumulativeWriteRequests += writes.length;
      assert.equal(writes.length, 0, "EMU-03 HTML 200 server must receive 0 write requests");
      assert.equal(requests.length, 1);
      assert.equal(requests[0].method, "GET");
    }
  );

  // EMU-04: HTTP 200 returning plain text
  await withLocalHttpServer(
    (_req, res) => {
      res.writeHead(200, { "Content-Type": "text/plain" });
      res.end("OK");
    },
    async ({ origin, requests }) => {
      await assert.rejects(
        () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE }),
        (err) => err instanceof ImportError && err.code === "EMULATOR_VERIFICATION_ERROR"
      );
      const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
      cumulativeWriteRequests += writes.length;
      assert.equal(writes.length, 0, "EMU-04 plain text 200 server must receive 0 write requests");
    }
  );

  // EMU-05: HTTP 200 returning JSON with wrong schema or missing Firebase Emulator headers
  const wrongJsonCases = [
    { label: "object JSON with firebase header", headers: { "Content-Type": "application/json", "x-firebase-project-id": "fake-server" }, body: JSON.stringify({ status: "ok" }) },
    { label: "primitive array with firebase header", headers: { "Content-Type": "application/json", "x-firebase-project-id": "fake-server" }, body: JSON.stringify(["db1", "db2"]) },
    { label: "invalid entry object with firebase header", headers: { "Content-Type": "application/json", "x-firebase-project-id": "fake-server" }, body: JSON.stringify([{ id: 1 }]) },
    { label: "valid array shape WITHOUT firebase headers", headers: { "Content-Type": "application/json" }, body: JSON.stringify([{ name: "other-app" }]) },
  ];
  for (const c of wrongJsonCases) {
    await withLocalHttpServer(
      (_req, res) => {
        res.writeHead(200, c.headers);
        res.end(c.body);
      },
      async ({ origin, requests }) => {
        await assert.rejects(
          () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE }),
          (err) => err instanceof ImportError && err.code === "EMULATOR_VERIFICATION_ERROR",
          `Expected EMULATOR_VERIFICATION_ERROR for ${c.label}`
        );
        const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
        cumulativeWriteRequests += writes.length;
        assert.equal(writes.length, 0, `EMU-05 (${c.label}) must receive 0 write requests`);
      }
    );
  }

  // EMU-06: HTTP 200 with application/json + Firebase header but malformed JSON
  await withLocalHttpServer(
    (_req, res) => {
      res.writeHead(200, { "Content-Type": "application/json", "x-firebase-project-id": "fake-server" });
      res.end('[{"name": broken');
    },
    async ({ origin, requests }) => {
      await assert.rejects(
        () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE }),
        (err) => err instanceof ImportError && err.code === "EMULATOR_VERIFICATION_ERROR"
      );
      const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
      cumulativeWriteRequests += writes.length;
      assert.equal(writes.length, 0, "EMU-06 malformed JSON must receive 0 write requests");
    }
  );

  // EMU-07: HTTP 404 and HTTP 500
  for (const statusCode of [404, 500]) {
    await withLocalHttpServer(
      (_req, res) => {
        res.writeHead(statusCode, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ error: `HTTP ${statusCode}` }));
      },
      async ({ origin, requests }) => {
        await assert.rejects(
          () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE }),
          (err) => err instanceof ImportError && err.code === "EMULATOR_VERIFICATION_ERROR"
        );
        const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
        cumulativeWriteRequests += writes.length;
        assert.equal(writes.length, 0, `EMU-07 HTTP ${statusCode} must receive 0 write requests`);
      }
    );
  }

  // EMU-08: HTTP 301, 302, 307, 308 redirects
  for (const redirectCode of [301, 302, 307, 308]) {
    await withLocalHttpServer(
      (_req, res) => {
        res.writeHead(redirectCode, { Location: "http://127.0.0.1:9000/.inspect/databases.json" });
        res.end();
      },
      async ({ origin, requests }) => {
        await assert.rejects(
          () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE }),
          (err) => err instanceof ImportError && err.code === "REDIRECT_BLOCKED_ERROR"
        );
        const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
        cumulativeWriteRequests += writes.length;
        assert.equal(writes.length, 0, `EMU-08 HTTP ${redirectCode} redirect must receive 0 write requests`);
      }
    );
  }

  // EMU-09a: Connection refused (find a closed ephemeral port)
  const closedPort = await new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.listen(0, "127.0.0.1", () => {
      const p = srv.address().port;
      srv.close(() => resolve(p));
    });
    srv.once("error", reject);
  });
  await assert.rejects(
    () => importSeedToEmulator({ emulatorUrl: `http://127.0.0.1:${closedPort}`, namespace: EMU_TEST_NAMESPACE }),
    (err) =>
      err instanceof ImportError &&
      err.code === "CONNECTION_ERROR" &&
      err.details?.seedWriteState === "not_attempted"
  );

  // EMU-09b: Timeout against a hanging server
  await withLocalHttpServer(
    (_req, _res) => {
      // Intentionally never respond so AbortSignal.timeout triggers
    },
    async ({ origin, requests }) => {
      await assert.rejects(
        () => importSeedToEmulator({ emulatorUrl: origin, namespace: EMU_TEST_NAMESPACE, timeoutMs: 250 }),
        (err) =>
          err instanceof ImportError &&
          err.code === "CONNECTION_ERROR" &&
          err.details?.seedWriteState === "not_attempted"
      );
      const writes = requests.filter((r) => WRITE_METHODS.has(r.method));
      cumulativeWriteRequests += writes.length;
      assert.equal(writes.length, 0, "EMU-09 timeout must receive 0 write requests");
    }
  );

  // EMU-10: Cumulative write requests across ALL failed verification scenarios MUST be strictly 0
  assert.equal(cumulativeWriteRequests, 0, "All failed verification cases must perform zero write requests");
});
