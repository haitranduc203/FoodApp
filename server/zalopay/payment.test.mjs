import { test } from "node:test";
import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import {
  classifyRefundResponse,
  gateway,
  refundTransactionId,
  transactionId,
} from "./gateway.mjs";
import { canTransitionRefund, quote, server } from "./server.mjs";
import { readFileSync } from "node:fs";

const seed = JSON.parse(
  readFileSync(new URL("../../docs/seed/firebase-seed.json", import.meta.url)),
);
const food = seed.Foods.food_001;
const input = {
  orderId: randomUUID(),
  deliveryAddress: {
    addressId: "a1",
    addressLine: "Test address",
    recipientName: "Test",
    phone: "0901234567",
    note: "",
  },
  note: "",
  items: {
    item_0: {
      foodId: food.id,
      foodName: food.name,
      quantity: 1,
      unitPriceVnd: 89000,
      note: "",
    },
  },
  subtotal: 89000,
  shippingFee: 15000,
  totalAmount: 104000,
};
const config = {
  ZLP_APP_ID: "2554",
  ZLP_KEY1: "test-sign",
  ZLP_KEY2: "test-callback",
};
const sign = (k, v) => createHmac("sha256", k).update(v).digest("hex");

test("VN midnight, refund ID format and recomputed quote", () => {
  const time = Date.parse("2026-12-24T17:00:00Z");
  assert.match(transactionId(time), /^261225_[a-f0-9]{32}$/);
  assert.match(refundTransactionId("2554", time), /^261225_2554_[a-f0-9]{12}$/);
  const calc = (body) =>
    quote(
      body,
      "test",
      seed.Foods,
      seed.Category,
      seed.StoreSettings,
      time + 12 * 3600000,
    );
  assert.equal(calc(input).totalAmount, 104000);
  assert.throws(() => calc({ ...input, totalAmount: 1 }));
  assert.throws(() =>
    calc({
      ...input,
      items: { item_0: { ...input.items.item_0, quantity: 1.2 } },
    }),
  );
  assert.throws(() =>
    quote(input, "test", seed.Foods, seed.Category, seed.StoreSettings, time),
  );
});

test("refund receipt is provisional and the signed description fits 100 Unicode characters", async () => {
  const prefix = "FoodApp Refund ";
  for (const reason of [
    "đ".repeat(84),
    "đ".repeat(85),
    "đ".repeat(84) + "🍕x",
    "🍕".repeat(101),
  ]) {
    const g = gateway(config, async (url, opts) => {
      const b = Object.fromEntries(opts.body);
      assert.equal(
        b.description,
        Array.from(prefix + reason)
          .slice(0, 100)
          .join(""),
      );
      assert.equal(
        b.mac,
        sign(
          config.ZLP_KEY1,
          [b.app_id, b.zp_trans_id, b.amount, b.description, b.timestamp].join(
            "|",
          ),
        ),
      );
      return Response.json({ return_code: 1, refund_id: "1234" });
    });
    assert.equal(
      (await g.refund({ order: input, reference: "1234" }, reason)).status,
      "PROCESSING",
    );
  }
});

test("signed create/query/callback/refund/query_refund, gateway domain, expiry and int64", async () => {
  const now = Date.now();
  const a = { time: now, tx: transactionId(now), order: input };
  let response = {
    return_code: 1,
    order_url: "https://sbgateway.zalopay.vn/pay",
    zp_trans_token: "261230_TOKEN_ABC",
    cashier_order_url: "https://sbgateway.zalopay.vn/cashier",
  };
  const provider = gateway(config, async (url, opts) => {
    const b = Object.fromEntries(opts.body);
    let expected;
    if (url.endsWith("/create")) {
      const embed = JSON.parse(b.embed_data);
      assert.equal(embed.redirecturl, "foodapp://zalopay/return");
      expected = ["2554", a.tx, a.tx, 104000, a.time, b.embed_data, "[]"];
    } else if (url.endsWith("/query")) {
      expected = ["2554", a.tx, config.ZLP_KEY1];
    } else if (url.endsWith("/refund")) {
      expected = ["2554", b.zp_trans_id, b.amount, b.description, b.timestamp];
    } else if (url.endsWith("/query_refund")) {
      expected = ["2554", b.m_refund_id, b.timestamp];
    }
    assert.equal(b.mac, sign(config.ZLP_KEY1, expected.join("|")));
    return new Response(
      typeof response === "string" ? response : JSON.stringify(response),
    );
  });

  const created = await provider.create(a);
  assert.equal(created.url, "https://sbgateway.zalopay.vn/pay");
  assert.equal(created.zpTransToken, "261230_TOKEN_ABC");
  assert.equal(created.cashierUrl, "https://sbgateway.zalopay.vn/cashier");
  assert.equal(created.expiresAt, a.time + 900_000);

  response.order_url = "https://zalopay.vn.example.org/";
  await assert.rejects(provider.create(a));

  response = { return_code: 1, amount: 1, zp_trans_id: 42 };
  await assert.rejects(provider.query(a));

  response =
    '{"amount":104000,"return_code":1,"zp_trans_id":1234567890123456789}';
  const paidRes = await provider.query(a);
  assert.equal(paidRes.paid, true);
  assert.equal(paidRes.reference, "1234567890123456789");

  const old = {
    ...a,
    time: now - 25 * 60000,
    expiresAt: now - 10 * 60000,
  };
  response = { return_code: 2, sub_return_code: -402, is_processing: false };
  const nonTerminal = await provider.query(old);
  assert.equal(nonTerminal.failed, false);
  assert.equal(nonTerminal.expired, false);

  response = { return_code: 2, sub_return_code: -54, is_processing: false };
  const expiredRes = await provider.query(old);
  assert.equal(expiredRes.expired, true);
  assert.equal(expiredRes.failed, true);

  // Real ZaloPay Sandbox quirk: expired -54 can return is_processing: true with zp_trans_id: 0
  response = {
    return_code: 2,
    sub_return_code: -54,
    is_processing: true,
    zp_trans_id: 0,
  };
  const expiredProcessingFlagRes = await provider.query(old);
  assert.equal(expiredProcessingFlagRes.expired, true);
  assert.equal(expiredProcessingFlagRes.failed, true);

  // Callback verification (raw JSON string with int64 zp_trans_id > MAX_SAFE_INTEGER)
  const data =
    '{"app_id":2554,"app_trans_id":' +
    JSON.stringify(a.tx) +
    ',"zp_trans_id":1234567890123456789,"amount":104000}';
  assert.throws(() => provider.verify({ data, mac: "0".repeat(64) }));
  const verified = provider.verify({ data, mac: sign(config.ZLP_KEY2, data) });
  assert.equal(verified.app_trans_id, a.tx);
  assert.equal(verified.zp_trans_id, "1234567890123456789");

  // Refund & query_refund MAC and truthful status mapping (never fake REFUNDED)
  response =
    '{"return_code":3,"sub_return_code":0,"return_message":"Processing","refund_id":9876543210987654321}';
  const refundProc = await provider.refund(
    { ...a, reference: "1234567890123456789" },
    "Quan het nguyen lieu",
    now,
  );
  assert.equal(refundProc.status, "PROCESSING");
  assert.equal(refundProc.refundId, "9876543210987654321");

  response = { return_code: 1, sub_return_code: 1, return_message: "Success" };
  const refundDone = await provider.queryRefund(
    refundProc.mRefundId,
    now + 5000,
  );
  assert.equal(refundDone.status, "REFUNDED");

  response = {
    return_code: 2,
    sub_return_code: -13,
    return_message: "Rejected",
  };
  const refundFailed = await provider.queryRefund(
    refundProc.mRefundId,
    now + 6000,
  );
  assert.equal(refundFailed.status, "FAILED");
  assert.equal(refundFailed.notFound, false);

  // queryRefund flags explicit -101 notFound
  response = {
    return_code: 2,
    sub_return_code: -101,
    return_message: "Refund not found",
  };
  const refundNotFound = await provider.queryRefund(
    refundProc.mRefundId,
    now + 7000,
  );
  assert.equal(refundNotFound.status, "VERIFICATION_REQUIRED");
  assert.equal(refundNotFound.notFound, true);

  // refund honors pre-persisted mRefundId verbatim
  const presetId = refundTransactionId("2554", now);
  response = {
    return_code: 3,
    sub_return_code: 0,
    return_message: "Processing",
  };
  const presetRes = await provider.refund(
    { ...a, reference: "1234567890123456789" },
    "Pre-persisted ID",
    now,
    presetId,
  );
  assert.equal(presetRes.mRefundId, presetId);

  // HTTP 4xx is deterministic failure EXCEPT 408/429; HTTP 5xx is uncertain
  const gw403 = gateway(
    config,
    async () => new Response("Forbidden", { status: 403 }),
  );
  await assert.rejects(
    gw403.refund(
      { ...a, reference: "1234567890123456789" },
      "ACL",
      now,
      presetId,
    ),
    (err) => err.httpStatus === 403 && err.deterministic === true,
  );
  for (const status of [408, 429, 503]) {
    const gwUncertain = gateway(
      config,
      async () => new Response("Retry later", { status }),
    );
    await assert.rejects(
      gwUncertain.refund(
        { ...a, reference: "1234567890123456789" },
        String(status),
        now,
        presetId,
      ),
      (err) => err.httpStatus === status && err.deterministic === false,
    );
  }

  // P1-02: Official ZaloPay /v2/refund and /v2/query_refund response classification
  assert.equal(
    classifyRefundResponse({}, "query_refund").status,
    "VERIFICATION_REQUIRED",
  );
  assert.equal(
    classifyRefundResponse(null, "refund").status,
    "VERIFICATION_REQUIRED",
  );
  assert.equal(
    classifyRefundResponse({ return_code: "1" }, "refund").status,
    "VERIFICATION_REQUIRED",
  );
  assert.equal(
    classifyRefundResponse({ return_code: 99 }, "query_refund").status,
    "VERIFICATION_REQUIRED",
  );
  assert.equal(
    classifyRefundResponse({ return_code: 2 }, "query_refund").status,
    "VERIFICATION_REQUIRED",
  );
  assert.equal(
    classifyRefundResponse(
      { return_code: 2, sub_return_code: -1 },
      "query_refund",
    ).status,
    "PROCESSING",
  );
  assert.equal(
    classifyRefundResponse(
      { return_code: 2, sub_return_code: -16 },
      "query_refund",
    ).status,
    "PROCESSING",
  );
  assert.equal(
    classifyRefundResponse({ return_code: 2, sub_return_code: -1 }, "refund")
      .status,
    "PROCESSING",
  );
  assert.equal(
    classifyRefundResponse({ return_code: 2, sub_return_code: -16 }, "refund")
      .status,
    "PROCESSING",
  );
  for (const sub of [0, -429, -500, -999, -777]) {
    assert.equal(
      classifyRefundResponse({ return_code: 2, sub_return_code: sub }, "refund")
        .status,
      "VERIFICATION_REQUIRED",
    );
    assert.equal(
      classifyRefundResponse(
        { return_code: 2, sub_return_code: sub },
        "query_refund",
      ).status,
      "VERIFICATION_REQUIRED",
    );
  }
  // -401/-402 are deterministic rejections on /v2/refund, but uncertain query errors on /v2/query_refund
  for (const sub of [-401, -402]) {
    assert.equal(
      classifyRefundResponse({ return_code: 2, sub_return_code: sub }, "refund")
        .status,
      "FAILED",
    );
    assert.equal(
      classifyRefundResponse(
        { return_code: 2, sub_return_code: sub },
        "query_refund",
      ).status,
      "VERIFICATION_REQUIRED",
    );
  }
  for (const sub of [-2, -4, -13, -14, -32, -101]) {
    const res = classifyRefundResponse(
      { return_code: 2, sub_return_code: sub },
      "query_refund",
    );
    assert.equal(res.status, sub === -101 ? "VERIFICATION_REQUIRED" : "FAILED");
    assert.equal(res.notFound, sub === -101);
  }

  // Monotonic refund transition guard
  const baseRef = { status: "REFUNDED", attempt: 1, mRefundId: presetId };
  assert.equal(
    canTransitionRefund(baseRef, {
      status: "PROCESSING",
      attempt: 1,
      mRefundId: presetId,
    }),
    false,
  );
  assert.equal(
    canTransitionRefund(baseRef, {
      status: "FAILED",
      attempt: 1,
      mRefundId: presetId,
    }),
    false,
  );
  assert.equal(
    canTransitionRefund(baseRef, {
      status: "REQUESTING",
      attempt: 2,
      mRefundId: refundTransactionId("2554", now + 1000),
    }),
    false,
  );
  assert.equal(
    canTransitionRefund(
      { status: "REQUESTING", attempt: 1, mRefundId: presetId },
      { status: "VERIFICATION_REQUIRED", attempt: 1, mRefundId: presetId },
    ),
    true,
  );
  assert.equal(
    canTransitionRefund(
      { status: "FAILED", attempt: 1, mRefundId: presetId },
      {
        status: "REQUESTING",
        attempt: 2,
        mRefundId: refundTransactionId("2554", now + 1000),
      },
    ),
    true,
  );
});

test(
  "Auth and RTDB emulator: idempotent concurrent pay, cross-user isolation, duplicate callback, expiry, completion and Admin refund",
  { skip: process.env.ZLP_EMULATOR_TEST !== "1" },
  async (t) => {
    const base = "http://127.0.0.1:29400/";
    async function db(path, method = "GET", value, token = "owner") {
      const r = await fetch(
        base +
          path +
          ".json?ns=demo-uilovefoodapp-default-rtdb" +
          (token === "owner" ? "" : "&auth=" + token),
        {
          method,
          headers: token === "owner" ? { Authorization: "Bearer owner" } : {},
          body: JSON.stringify(value),
        },
      );
      return { code: r.status, data: await r.json() };
    }
    const register = async () =>
      await (
        await fetch(
          "http://127.0.0.1:29499/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo",
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              email: randomUUID() + "@example.test",
              password: randomUUID(),
              returnSecureToken: true,
            }),
          },
        )
      ).json();
    const customer = await register(),
      customerB = await register(),
      admin = await register();
    assert.ok(customer.idToken && customerB.idToken && admin.idToken);
    assert.equal(
      (await db("Roles/" + admin.localId, "PUT", "ADMIN")).code,
      200,
    );
    const old = (await db("StoreSettings")).data;
    const oldFoods = (await db("Foods")).data;
    const oldCategories = (await db("Category")).data;
    const effectiveSettings = old || seed.StoreSettings;
    if (!oldFoods) {
      await db("Foods", "PUT", seed.Foods);
    }
    if (!oldCategories) {
      await db("Category", "PUT", seed.Category);
    }
    t.after(async () => {
      await db("StoreSettings", "PUT", old ?? null);
      if (!oldFoods) await db("Foods", "DELETE");
      if (!oldCategories) await db("Category", "DELETE");
    });
    await db("StoreSettings", "PUT", {
      ...effectiveSettings,
      openingTime: "00:00",
      closingTime: "24:00",
    });

    let paid = false,
      expired = false,
      creates = 0,
      refundCalls = 0,
      refundState = "PROCESSING";
    const txByOrder = new Map();
    const { http, api } = server({
      create: async (a) => {
        creates++;
        txByOrder.set(a.order.orderId, a.tx);
        return {
          url: "https://sbgateway.zalopay.vn/pay",
          zpTransToken: "tok_" + creates,
          expiresAt: a.time + 900_000,
        };
      },
      query: async () => ({
        paid,
        expired,
        failed: expired,
        reference: "900123456789",
      }),
      verify: (body) => body.parsed,
      refund: async (a) => {
        refundCalls++;
        return {
          status: refundState,
          mRefundId: "261230_2554_abc123456789",
          refundId: "ref_777",
          returnCode: refundState === "REFUNDED" ? 1 : 3,
          subReturnCode: 0,
          message: refundState,
        };
      },
      queryRefund: async (mRefundId) => ({
        status: refundState,
        mRefundId,
        refundId: "ref_777",
        returnCode: refundState === "REFUNDED" ? 1 : 3,
        subReturnCode: 0,
        message: refundState,
      }),
    });
    await new Promise((resolve) => http.listen(0, "127.0.0.1", resolve));
    t.after(() => http.close());
    const callJson = async (action, token = customer.idToken, body = input) =>
      await (
        await fetch("http://127.0.0.1:" + http.address().port + "/" + action, {
          method: "POST",
          headers: token ? { Authorization: "Bearer " + token } : {},
          body: JSON.stringify(body),
        })
      ).json();
    const call = async (action, token = customer.idToken, body = input) =>
      (await callJson(action, token, body)).state;

    // Health endpoint returns ok without secrets
    const health = await (
      await fetch("http://127.0.0.1:" + http.address().port + "/health")
    ).json();
    assert.deepEqual(health, { ok: true, sandbox: true });

    const path = "Orders/" + input.orderId;
    assert.equal(await call("pay", admin.idToken), "UNKNOWN");
    assert.equal(
      await call("pay", customer.idToken, { ...input, totalAmount: 1 }),
      "REQUOTE",
    );

    // Concurrent rapid /pay calls create strictly ONE transaction
    const [r1, r2, r3] = await Promise.all([
      callJson("pay"),
      callJson("pay"),
      callJson("pay"),
    ]);
    assert.equal(r1.state, "WAITING");
    assert.equal(r2.state, "WAITING");
    assert.equal(r3.state, "WAITING");
    assert.equal(creates, 1);

    // Customer B cannot access, continue, or cancel Customer A's payment
    assert.equal(await call("pay", customerB.idToken), "UNKNOWN");
    assert.equal(await call("check", customerB.idToken), "UNKNOWN");
    assert.equal(await call("cancel", customerB.idToken), "UNKNOWN");

    // Cannot cancel while still WAITING
    assert.equal(await call("cancel"), "WAITING");
    const tombstone = {
      orderId: input.orderId,
      userId: customer.localId,
      cancelledAt: Date.now(),
    };
    assert.equal(
      (
        await db(
          "OrderCancellations/" + customer.localId + "/" + input.orderId,
          "PUT",
          tombstone,
          customer.idToken,
        )
      ).code,
      401,
    );

    // Duplicate/late callbacks after PAID are idempotent and never corrupt order
    paid = true;
    const tx = txByOrder.get(input.orderId);
    const cb1 = await callJson("callback", null, {
      parsed: { app_trans_id: tx, amount: 104000 },
    });
    assert.equal(cb1.return_code, 1);
    const cb2 = await callJson("callback", null, {
      parsed: { app_trans_id: tx, amount: 104000 },
    });
    assert.equal(cb2.return_code, 1);
    const order = (await db(path)).data;
    assert.equal(order.paymentStatus, "PAID");
    assert.equal(order.paymentMethod, "ZALOPAY");
    assert.equal(await call("pay"), "PAID");

    // Customer cannot forge ZALOPAY order or write SandboxPayments/OrderRefunds
    const forgedId = randomUUID();
    assert.equal(
      (
        await db(
          "Orders/" + forgedId,
          "PUT",
          { ...order, orderId: forgedId, createdAt: { ".sv": "timestamp" } },
          customer.idToken,
        )
      ).code,
      401,
    );
    assert.equal(
      (
        await db(
          "SandboxPayments/" + input.orderId,
          "GET",
          undefined,
          customer.idToken,
        )
      ).code,
      401,
    );
    assert.equal(
      (
        await db(
          "OrderRefunds/" + input.orderId,
          "PUT",
          { status: "REFUNDED" },
          admin.idToken,
        )
      ).code,
      401,
    );

    // Admin completes paid order without modifying paidAt
    let fromStatus = "PENDING";
    for (const status of [
      "CONFIRMED",
      "PREPARING",
      "DELIVERING",
      "COMPLETED",
    ]) {
      const eventId = "evt_" + status.toLowerCase();
      const patch = {
        status,
        ["statusHistory/" + eventId]: {
          eventId,
          status,
          fromStatus,
          timestamp: { ".sv": "timestamp" },
          actorUid: admin.localId,
          actorRole: "ADMIN",
          reason: "",
        },
      };
      if (status === "COMPLETED") patch.completedAt = { ".sv": "timestamp" };
      assert.equal(
        (await db(path, "PATCH", patch, admin.idToken)).code,
        200,
        status,
      );
      fromStatus = status;
    }
    assert.equal((await db(path)).data.paidAt, order.paidAt);

    // Order #2: Expired payment can be cancelled safely
    paid = false;
    expired = false;
    const expInput = { ...input, orderId: randomUUID() };
    assert.equal(await call("pay", customer.idToken, expInput), "WAITING");
    expired = true;
    assert.equal(await call("check", customer.idToken, expInput), "EXPIRED");
    assert.equal(await call("cancel", customer.idToken, expInput), "CANCELLED");

    // Order #3: Paid ZALOPAY order rejected by Admin -> truthful Refund PROCESSING -> REFUNDED
    expired = false;
    paid = false;
    const refInput = { ...input, orderId: randomUUID() };
    assert.equal(await call("pay", customer.idToken, refInput), "WAITING");
    paid = true;
    assert.equal(await call("check", customer.idToken, refInput), "PAID");
    // Cannot refund while still PENDING
    assert.equal(
      (await callJson("refund", admin.idToken, { orderId: refInput.orderId }))
        .status,
      "ERROR",
    );
    // Customer cannot invoke /refund
    assert.equal(
      (
        await callJson("refund", customer.idToken, {
          orderId: refInput.orderId,
        })
      ).status,
      "ERROR",
    );
    // Admin rejects order
    assert.equal(
      (
        await db(
          "Orders/" + refInput.orderId,
          "PATCH",
          {
            status: "REJECTED",
            "statusHistory/evt_rejected": {
              eventId: "evt_rejected",
              status: "REJECTED",
              fromStatus: "PENDING",
              timestamp: { ".sv": "timestamp" },
              actorUid: admin.localId,
              actorRole: "ADMIN",
              reason: "Het nguyen lieu",
            },
          },
          admin.idToken,
        )
      ).code,
      200,
    );
    // Admin initiates refund -> PROCESSING (never faked as REFUNDED!)
    const refStart = await callJson("refund", admin.idToken, {
      orderId: refInput.orderId,
      reason: "Het nguyen lieu",
    });
    assert.equal(refStart.status, "PROCESSING");
    assert.equal(refundCalls, 1);
    // Customer owner & Admin can read OrderRefunds/{orderId}; Customer B cannot
    assert.equal(
      (
        await db(
          "OrderRefunds/" + refInput.orderId,
          "GET",
          undefined,
          customer.idToken,
        )
      ).data.status,
      "PROCESSING",
    );
    assert.equal(
      (
        await db(
          "OrderRefunds/" + refInput.orderId,
          "GET",
          undefined,
          customerB.idToken,
        )
      ).code,
      401,
    );
    // Reconcile queries ZaloPay -> transitions to REFUNDED only after gateway confirms 1
    refundState = "REFUNDED";
    await api.reconcile();
    assert.equal(
      (
        await db(
          "OrderRefunds/" + refInput.orderId,
          "GET",
          undefined,
          customer.idToken,
        )
      ).data.status,
      "REFUNDED",
    );
    // Repeated /refund call returns existing REFUNDED idempotently without calling gateway again
    const refAgain = await callJson("refund", admin.idToken, {
      orderId: refInput.orderId,
    });
    assert.equal(refAgain.status, "REFUNDED");
    assert.equal(refundCalls, 1);
  },
);

test(
  "Task 10.5.1 regressions: atomic refund claim, lost response & restart recovery, monotonic REFUNDED, terminal EXPIRED and late verified callback",
  { skip: process.env.ZLP_EMULATOR_TEST !== "1" },
  async (t) => {
    const base = "http://127.0.0.1:29400/";
    async function db(path, method = "GET", value) {
      const r = await fetch(
        base + path + ".json?ns=demo-uilovefoodapp-default-rtdb",
        {
          method,
          headers: { Authorization: "Bearer owner" },
          body: value === undefined ? undefined : JSON.stringify(value),
        },
      );
      return { code: r.status, data: await r.json() };
    }
    const register = async () =>
      await (
        await fetch(
          "http://127.0.0.1:29499/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo",
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              email: randomUUID() + "@example.test",
              password: randomUUID(),
              returnSecureToken: true,
            }),
          },
        )
      ).json();

    const oldSettings = (await db("StoreSettings")).data;
    const oldFoods = (await db("Foods")).data;
    const oldCategories = (await db("Category")).data;
    if (!oldFoods) await db("Foods", "PUT", seed.Foods);
    if (!oldCategories) await db("Category", "PUT", seed.Category);
    await db("StoreSettings", "PUT", {
      ...(oldSettings || seed.StoreSettings),
      openingTime: "00:00",
      closingTime: "24:00",
    });
    t.after(async () => {
      await db("StoreSettings", "PUT", oldSettings ?? null);
      if (!oldFoods) await db("Foods", "DELETE");
      if (!oldCategories) await db("Category", "DELETE");
    });

    const customer = await register();
    const adminA = await register();
    const adminB = await register();
    await db("Roles/" + adminA.localId, "PUT", "ADMIN");
    await db("Roles/" + adminB.localId, "PUT", "ADMIN");

    async function seedPaidCancelledOrder(orderId) {
      const now = Date.now();
      await db("Orders/" + orderId, "PUT", {
        ...input,
        orderId,
        userId: customer.localId,
        paymentMethod: "ZALOPAY",
        paymentStatus: "PAID",
        status: "CANCELLED",
        createdAt: now - 10000,
        paidAt: now - 9000,
      });
      await db("SandboxPayments/" + orderId, "PUT", {
        order: { ...input, orderId, userId: customer.localId },
        tx: transactionId(now),
        time: now - 10000,
        state: "PAID",
        reference: "900123456789",
      });
    }

    // 1) P1-01: 5 concurrent Admin /refund requests hit provider strictly ONCE with pre-persisted mRefundId
    {
      const orderId = randomUUID();
      await seedPaidCancelledOrder(orderId);
      const seenIds = [];
      const { api } = server({
        appId: "2554",
        refund: async (_p, _reason, _ts, presetId) => {
          seenIds.push(presetId);
          // Verify mRefundId was ALREADY durably persisted in RTDB before provider call
          const persisted = (await db("SandboxPayments/" + orderId)).data;
          assert.equal(persisted.refund.status, "REQUESTING");
          assert.equal(persisted.refund.mRefundId, presetId);
          await new Promise((r) => setTimeout(r, 90));
          return {
            status: "PROCESSING",
            mRefundId: presetId,
            refundId: "zp_conc_1",
            returnCode: 3,
            subReturnCode: 0,
            message: "processing",
          };
        },
      });
      const results = await Promise.all([
        api.handleRefund("refund", adminA.localId, { orderId, reason: "a1" }),
        api.handleRefund("refund", adminB.localId, { orderId, reason: "b1" }),
        api.handleRefund("refund", adminA.localId, { orderId, reason: "a2" }),
        api.handleRefund("refund", adminB.localId, { orderId, reason: "b2" }),
        api.handleRefund("refund", adminA.localId, { orderId, reason: "a3" }),
      ]);
      assert.equal(seenIds.length, 1);
      assert.ok(results.every((r) => r.mRefundId === seenIds[0]));
      assert.equal(
        (await db("OrderRefunds/" + orderId)).data.status,
        "PROCESSING",
      );
    }

    // 2) P1-01: Lost response -> VERIFICATION_REQUIRED -> backend restart reconciles same mRefundId without duplicate
    {
      const orderId = randomUUID();
      await seedPaidCancelledOrder(orderId);
      let refundCalls = 0;
      let queryCalls = 0;
      let capturedId = null;

      const s1 = server({
        appId: "2554",
        refund: async (_p, _reason, _ts, presetId) => {
          refundCalls++;
          capturedId = presetId;
          throw new Error("socket hang up");
        },
      });
      await new Promise((resolve) => s1.http.listen(0, "127.0.0.1", resolve));
      t.after(() => s1.http.close());
      const resp1 = await fetch(
        "http://127.0.0.1:" + s1.http.address().port + "/refund",
        {
          method: "POST",
          headers: { Authorization: "Bearer " + adminA.idToken },
          body: JSON.stringify({ orderId, reason: "lost" }),
        },
      );
      assert.equal(resp1.status, 502);
      const body1 = await resp1.json();
      assert.equal(body1.status, "VERIFICATION_REQUIRED");
      assert.equal(body1.mRefundId, capturedId);
      assert.equal(
        (await db("OrderRefunds/" + orderId)).data.status,
        "VERIFICATION_REQUIRED",
      );

      // Simulate fresh backend instance after restart
      const s2 = server({
        appId: "2554",
        refund: async () => {
          refundCalls++;
          throw new Error("MUST NOT CREATE SECOND REFUND");
        },
        queryRefund: async (mRefundId) => {
          queryCalls++;
          assert.equal(mRefundId, capturedId);
          return {
            status: "REFUNDED",
            mRefundId,
            refundId: "zp_recovered_99",
            returnCode: 1,
            subReturnCode: 1,
            message: "recovered",
          };
        },
      });
      const recovered = await s2.api.handleRefund("refund", adminB.localId, {
        orderId,
        reason: "retry-after-restart",
      });
      assert.equal(refundCalls, 1);
      assert.equal(queryCalls, 1);
      assert.equal(recovered.status, "REFUNDED");
      assert.equal(recovered.mRefundId, capturedId);
      assert.equal(
        (await db("OrderRefunds/" + orderId)).data.status,
        "REFUNDED",
      );
    }

    // 3) P1-01: Deterministic HTTP 403 stores FAILED; explicit retry then claims attempt 2
    {
      const orderId = randomUUID();
      await seedPaidCancelledOrder(orderId);
      const ids = [];
      let callNo = 0;
      const { api } = server({
        appId: "2554",
        refund: async (_p, _reason, _ts, presetId) => {
          ids.push(presetId);
          callNo++;
          if (callNo === 1) {
            const err = new Error("GATEWAY");
            err.httpStatus = 403;
            err.deterministic = true;
            throw err;
          }
          return {
            status: "PROCESSING",
            mRefundId: presetId,
            refundId: "zp_retry_2",
            returnCode: 3,
            subReturnCode: 0,
            message: "accepted on retry",
          };
        },
      });
      const first = await api.handleRefund("refund", adminA.localId, {
        orderId,
        reason: "acl-test",
      });
      assert.equal(first.status, "FAILED");
      assert.equal(first.attempt, 1);
      const second = await api.handleRefund("refund", adminA.localId, {
        orderId,
        reason: "retry",
      });
      assert.equal(second.status, "PROCESSING");
      assert.equal(second.attempt, 2);
      assert.notEqual(ids[0], ids[1]);
    }

    // 4) P2-01: Out-of-order query-refund and reconcile can never regress REFUNDED -> PROCESSING
    {
      const orderId = randomUUID();
      await seedPaidCancelledOrder(orderId);
      let qCount = 0;
      const { api } = server({
        appId: "2554",
        refund: async (_p, _r, _t, presetId) => ({
          status: "PROCESSING",
          mRefundId: presetId,
          refundId: "",
          returnCode: 3,
          subReturnCode: 0,
          message: "p",
        }),
        queryRefund: async (mRefundId) => {
          const n = ++qCount;
          if (n === 1 || n === 3) {
            await new Promise((r) => setTimeout(r, 120));
            return {
              status: "PROCESSING",
              mRefundId,
              refundId: "",
              returnCode: 3,
              subReturnCode: 0,
              message: "late-processing",
            };
          }
          return {
            status: "REFUNDED",
            mRefundId,
            refundId: "zp_done",
            returnCode: 1,
            subReturnCode: 1,
            message: "done",
          };
        },
      });
      await api.handleRefund("refund", adminA.localId, {
        orderId,
        reason: "r",
      });
      await Promise.all([
        api.handleRefund("query-refund", adminA.localId, { orderId }),
        (async () => {
          await new Promise((r) => setTimeout(r, 15));
          await api.handleRefund("query-refund", adminB.localId, { orderId });
        })(),
        (async () => {
          await new Promise((r) => setTimeout(r, 25));
          await api.reconcile();
        })(),
      ]);
      assert.equal(
        (await db("OrderRefunds/" + orderId)).data.status,
        "REFUNDED",
      );
      assert.equal(
        (await db("SandboxPayments/" + orderId)).data.refund.status,
        "REFUNDED",
      );
    }

    // 5) P3-01: Terminal EXPIRED persists & clears URL, stops polling, and late verified callback still settles PAID once
    {
      const orderId = randomUUID();
      const body = { ...input, orderId };
      let queryCalls = 0;
      let paid = false;
      let txId = null;
      const { api } = server({
        create: async (a) => {
          txId = a.tx;
          return {
            url: "https://sbgateway.zalopay.vn/pay",
            zpTransToken: "tok_exp",
            cashierUrl: "https://sbgateway.zalopay.vn/cashier",
            expiresAt: a.time - 1000,
          };
        },
        query: async () => {
          queryCalls++;
          if (paid) {
            return {
              paid: true,
              expired: false,
              failed: false,
              reference: "900888777666",
            };
          }
          return {
            paid: false,
            expired: true,
            failed: true,
            message: "expired",
          };
        },
        verify: (cb) => cb.parsed,
      });

      const created = await api.handle("pay", customer.localId, body);
      assert.equal(created.state, "WAITING");
      assert.ok(created.url);

      // First reconcile transitions WAITING -> EXPIRED and clears link fields
      await api.reconcile();
      const afterFirst = (await db("SandboxPayments/" + orderId)).data;
      assert.equal(afterFirst.state, "EXPIRED");
      assert.equal(afterFirst.url ?? null, null);
      assert.equal(afterFirst.zpTransToken ?? null, null);
      assert.equal(queryCalls, 1);

      // Second & third reconcile and client /check do NOT re-poll provider
      await api.reconcile();
      await api.reconcile();
      const checkRes = await api.handle("check", customer.localId, body);
      assert.equal(checkRes.state, "EXPIRED");
      assert.equal(checkRes.url ?? null, null);
      assert.equal(queryCalls, 1);

      // Verified late callback still settles PAID cleanly without duplicate order
      paid = true;
      await api.callback({
        parsed: { app_trans_id: txId, amount: input.totalAmount },
      });
      await api.callback({
        parsed: { app_trans_id: txId, amount: input.totalAmount },
      });
      const finalPayment = (await db("SandboxPayments/" + orderId)).data;
      const finalOrder = (await db("Orders/" + orderId)).data;
      assert.equal(finalPayment.state, "PAID");
      assert.equal(finalOrder.paymentStatus, "PAID");
      assert.equal(finalOrder.totalAmount, input.totalAmount);
    }
  },
);

test(
  "Task 10.5.2 regressions: P1-01 REQUESTING lease guard, P1-02 uncertain responses, P2-01 mirror healing, P2-02 late PAID callback after cancel",
  { skip: process.env.ZLP_EMULATOR_TEST !== "1" },
  async (t) => {
    const base = "http://127.0.0.1:29400/";
    async function db(path, method = "GET", value) {
      const r = await fetch(
        base + path + ".json?ns=demo-uilovefoodapp-default-rtdb",
        {
          method,
          headers: { Authorization: "Bearer owner" },
          body: value === undefined ? undefined : JSON.stringify(value),
        },
      );
      return { code: r.status, data: await r.json() };
    }
    const register = async () =>
      await (
        await fetch(
          "http://127.0.0.1:29499/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo",
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              email: randomUUID() + "@example.test",
              password: randomUUID(),
              returnSecureToken: true,
            }),
          },
        )
      ).json();

    const oldSettings = (await db("StoreSettings")).data;
    const oldFoods = (await db("Foods")).data;
    const oldCategories = (await db("Category")).data;
    if (!oldFoods) await db("Foods", "PUT", seed.Foods);
    if (!oldCategories) await db("Category", "PUT", seed.Category);
    await db("StoreSettings", "PUT", {
      ...(oldSettings || seed.StoreSettings),
      openingTime: "00:00",
      closingTime: "24:00",
    });
    t.after(async () => {
      await db("StoreSettings", "PUT", oldSettings ?? null);
      if (!oldFoods) await db("Foods", "DELETE");
      if (!oldCategories) await db("Category", "DELETE");
    });

    const customer = await register();
    const adminA = await register();
    const adminB = await register();
    await db("Roles/" + adminA.localId, "PUT", "ADMIN");
    await db("Roles/" + adminB.localId, "PUT", "ADMIN");

    async function seedPaidRejectedOrder(orderId) {
      const now = Date.now();
      const order = {
        ...input,
        orderId,
        userId: customer.localId,
        paymentMethod: "ZALOPAY",
        paymentStatus: "PAID",
        status: "REJECTED",
        createdAt: now - 10000,
        paidAt: now - 9000,
      };
      await db("Orders/" + orderId, "PUT", order);
      await db("SandboxPayments/" + orderId, "PUT", {
        order,
        tx: transactionId(now),
        time: now - 10000,
        state: "PAID",
        reference: "900555666777",
      });
      return order;
    }

    // 1) P1-01: Concurrent /query-refund during active REQUESTING must NOT query provider or unlock duplicate mRefundId
    {
      const orderId = randomUUID();
      await seedPaidRejectedOrder(orderId);
      const refundIds = [];
      let queryCalls = 0;
      let releaseFirst;
      let enteredFirst;
      const started = new Promise((r) => (enteredFirst = r));
      const gate = new Promise((r) => (releaseFirst = r));
      const { api } = server({
        appId: "2554",
        refund: async (_p, _r, _t, presetId) => {
          refundIds.push(presetId);
          enteredFirst();
          await gate;
          return {
            status: "REFUNDED",
            mRefundId: presetId,
            refundId: "zp_p101_ok",
            returnCode: 1,
            subReturnCode: 1,
            message: "ok",
          };
        },
        queryRefund: async () => {
          queryCalls++;
          return {
            status: "FAILED",
            notFound: true,
            returnCode: 2,
            subReturnCode: -101,
            message: "not found yet",
          };
        },
      });
      const inFlight = api.handleRefund("refund", adminA.localId, {
        orderId,
        reason: "p101",
      });
      await started;
      const qRes = await api.handleRefund("query-refund", adminB.localId, {
        orderId,
      });
      const r2Res = await api.handleRefund("refund", adminB.localId, {
        orderId,
        reason: "p101-b",
      });
      assert.equal(qRes.status, "REQUESTING");
      assert.equal(r2Res.status, "REQUESTING");
      assert.equal(queryCalls, 0);
      releaseFirst();
      const finalRes = await inFlight;
      assert.equal(finalRes.status, "PROCESSING");
      assert.equal(new Set(refundIds).size, 1);
      assert.equal(
        (await db("OrderRefunds/" + orderId)).data.status,
        "PROCESSING",
      );
    }

    // Recovery may release only a claim provably fenced before dispatch.
    for (const unsent of [true, false]) {
      const orderId = randomUUID();
      const order = await seedPaidRejectedOrder(orderId);
      const path = "SandboxPayments/" + orderId;
      const payment = (await db(path)).data;
      const mRefundId = refundTransactionId("2554", Date.now());
      await db(path, "PUT", {
        ...payment,
        refund: {
          orderId,
          mRefundId,
          attempt: 1,
          version: 1,
          status: "REQUESTING",
          claimToken: randomUUID(),
          updatedAt: Date.now() - 60000,
          amountVnd: order.totalAmount,
          ...(unsent ? { awaitingDispatch: true } : {}),
        },
      });
      let sends = 0;
      const { api } = server(
        gateway(config, async (url) => {
          if (url.endsWith("/query_refund"))
            return Response.json({ return_code: 2, sub_return_code: -101 });
          sends++;
          return Response.json({ return_code: 1 });
        }),
      );
      const verified = await api.handleRefund("query-refund", adminA.localId, {
        orderId,
      });
      assert.equal(
        verified.status,
        unsent ? "FAILED" : "VERIFICATION_REQUIRED",
      );
      const retried = await api.handleRefund("refund", adminB.localId, {
        orderId,
      });
      assert.equal(sends, unsent ? 1 : 0);
      if (!unsent) assert.equal(retried.mRefundId, mRefundId);
    }

    // 2) P1-01 + P1-02: Confirmed PROCESSING never regresses to FAILED on transient -101 or uncertain query responses
    {
      const orderId = randomUUID();
      await seedPaidRejectedOrder(orderId);
      const refundIds = [];
      const queryPayloads = [
        {},
        { return_code: 2, sub_return_code: -1 },
        { return_code: 2, sub_return_code: -16 },
        { return_code: 2, sub_return_code: -500 },
        { return_code: 2, sub_return_code: -402 },
        { return_code: 2, sub_return_code: -101 },
      ];
      let qIdx = 0;
      const g = gateway(config, async (url, opts) => {
        if (url.endsWith("/query_refund")) {
          return Response.json(queryPayloads[qIdx++] ?? {});
        }
        refundIds.push(opts.body.get("m_refund_id"));
        return Response.json({ return_code: 3 });
      });
      const { api } = server(g);
      const first = await api.handleRefund("refund", adminA.localId, {
        orderId,
      });
      assert.equal(first.status, "PROCESSING");
      for (let i = 0; i < queryPayloads.length; i++) {
        const res = await api.handleRefund("query-refund", adminB.localId, {
          orderId,
        });
        assert.equal(res.status, "PROCESSING");
      }
      await api.handleRefund("refund", adminA.localId, { orderId });
      assert.equal(new Set(refundIds).size, 1);
    }

    // 3) P1-02 on /v2/refund itself: uncertain response ({} or -500) locks VERIFICATION_REQUIRED with same mRefundId
    {
      const orderId = randomUUID();
      await seedPaidRejectedOrder(orderId);
      const refundIds = [];
      let querySeen = [];
      const g = gateway(config, async (url, opts) => {
        if (url.endsWith("/refund")) {
          refundIds.push(opts.body.get("m_refund_id"));
          return Response.json({ return_code: 2, sub_return_code: -500 });
        }
        querySeen.push(opts.body.get("m_refund_id"));
        return Response.json({ return_code: 2, sub_return_code: -101 });
      });
      const { api } = server(g);
      const first = await api.handleRefund("refund", adminA.localId, {
        orderId,
      });
      assert.equal(first.status, "VERIFICATION_REQUIRED");
      assert.equal(refundIds.length, 1);
      // Next /refund MUST query the existing mRefundId (not mint a new one yet!)
      const verified = await api.handleRefund("refund", adminB.localId, {
        orderId,
      });
      assert.equal(verified.status, "VERIFICATION_REQUIRED");
      await api.handleRefund("refund", adminB.localId, { orderId });
      assert.equal(refundIds.length, 1);
      assert.deepEqual(querySeen, [refundIds[0], refundIds[0]]);
    }

    // 4) P2-01: Crash after private REFUNDED & FAILED commits -> reconcile repairs missing/stale OrderRefunds without redundant provider calls or writes
    {
      const oidRef = randomUUID();
      const oidFail = randomUUID();
      const oidMissing = randomUUID();
      await seedPaidRejectedOrder(oidRef);
      await seedPaidRejectedOrder(oidFail);
      await seedPaidRejectedOrder(oidMissing);

      const baseRec = {
        mRefundId: "261231_2554_aabbccddeeff",
        attempt: 1,
        amountVnd: 104000,
        requestedAt: 1000,
        updatedAt: 1000,
      };
      const terminalIds = new Set([
        "261231_2554_healref00001",
        "261231_2554_healfail0002",
        "261231_2554_healmiss0003",
      ]);
      // Stale REQUESTING mirror while private is REFUNDED
      await db("OrderRefunds/" + oidRef, "PUT", {
        ...baseRec,
        mRefundId: "261231_2554_healref00001",
        orderId: oidRef,
        status: "REQUESTING",
        version: 1,
      });
      await db("SandboxPayments/" + oidRef, "PUT", {
        ...(await db("SandboxPayments/" + oidRef)).data,
        refund: {
          ...baseRec,
          mRefundId: "261231_2554_healref00001",
          orderId: oidRef,
          status: "REFUNDED",
          refundId: "zp_heal_1",
          returnCode: 1,
          subReturnCode: 1,
          version: 2,
        },
      });
      // Stale REQUESTING mirror while private is FAILED
      await db("OrderRefunds/" + oidFail, "PUT", {
        ...baseRec,
        mRefundId: "261231_2554_healfail0002",
        orderId: oidFail,
        status: "REQUESTING",
        version: 1,
      });
      await db("SandboxPayments/" + oidFail, "PUT", {
        ...(await db("SandboxPayments/" + oidFail)).data,
        refund: {
          ...baseRec,
          mRefundId: "261231_2554_healfail0002",
          orderId: oidFail,
          status: "FAILED",
          returnCode: 2,
          subReturnCode: -13,
          version: 2,
        },
      });
      // Missing mirror completely while private is REFUNDED
      await db("SandboxPayments/" + oidMissing, "PUT", {
        ...(await db("SandboxPayments/" + oidMissing)).data,
        refund: {
          ...baseRec,
          mRefundId: "261231_2554_healmiss0003",
          orderId: oidMissing,
          status: "REFUNDED",
          refundId: "zp_heal_2",
          returnCode: 1,
          subReturnCode: 1,
          version: 2,
        },
      });

      let refundCalls = 0;
      let terminalQueryCalls = 0;
      const { api } = server({
        refund: async () => {
          refundCalls++;
          throw new Error("MUST NOT CALL REFUND");
        },
        queryRefund: async (mRefundId) => {
          if (terminalIds.has(mRefundId)) {
            terminalQueryCalls++;
            throw new Error("MUST NOT CALL QUERY_REFUND FOR TERMINAL STATES");
          }
          return {
            status: "PROCESSING",
            mRefundId,
            refundId: "",
            returnCode: 3,
            subReturnCode: 0,
            message: "unrelated prior order",
          };
        },
      });
      await api.reconcile();
      assert.equal(refundCalls, 0);
      assert.equal(terminalQueryCalls, 0);
      assert.equal(
        (await db("OrderRefunds/" + oidRef)).data.status,
        "REFUNDED",
      );
      assert.equal((await db("OrderRefunds/" + oidFail)).data.status, "FAILED");
      assert.equal(
        (await db("OrderRefunds/" + oidMissing)).data.status,
        "REFUNDED",
      );

      // Verify zero redundant Firebase writes on 2nd reconcile pass via global fetch spy
      let mirrorWriteCount = 0;
      const origFetch = globalThis.fetch;
      globalThis.fetch = async (url, opts) => {
        if (
          opts?.method === "PUT" &&
          String(url).includes("/OrderRefunds/") &&
          (String(url).includes(oidRef) ||
            String(url).includes(oidFail) ||
            String(url).includes(oidMissing))
        ) {
          mirrorWriteCount++;
        }
        return origFetch(url, opts);
      };
      try {
        await api.reconcile();
      } finally {
        globalThis.fetch = origFetch;
      }
      assert.equal(refundCalls, 0);
      assert.equal(terminalQueryCalls, 0);
      assert.equal(mirrorWriteCount, 0);
      assert.equal((await db("OrderRefunds/" + oidRef)).data.version, 2);
      assert.equal((await db("OrderRefunds/" + oidFail)).data.version, 2);
    }

    // 5) P2-02: EXPIRED -> CANCELLED -> late verified PAID callback (repeated, concurrent, restart mirror heal, compensation refund without resurrecting order)
    {
      const orderId = randomUUID();
      const tx = transactionId(Date.now());
      const amount = input.totalAmount;
      const order = {
        ...input,
        orderId,
        userId: customer.localId,
        paymentMethod: "ZALOPAY",
      };
      await db("SandboxPayments/" + orderId, "PUT", {
        order,
        state: "EXPIRED",
        tx,
        time: Date.now() - 1000000,
      });
      await db("SandboxTransactions/" + tx, "PUT", orderId);

      let queryCalls = 0;
      let refundCalls = 0;
      const g = gateway(config, async (url) => {
        if (url.endsWith("/query")) {
          queryCalls++;
          return Response.json({
            return_code: 1,
            amount,
            zp_trans_id: "900777888999",
          });
        }
        if (url.endsWith("/refund")) {
          refundCalls++;
          return Response.json({
            return_code: 1,
            sub_return_code: 1,
            refund_id: "zp_comp_1",
          });
        }
        if (url.endsWith("/query_refund"))
          return Response.json({ return_code: 1, refund_id: "zp_comp_1" });
        throw new Error("Unexpected URL: " + url);
      });
      const { api } = server(g);

      // Customer cancels expired payment
      assert.equal(
        (await api.handle("cancel", customer.localId, { orderId })).state,
        "CANCELLED",
      );

      // Signed late PAID callback arrives concurrently & repeatedly
      const data = JSON.stringify({
        app_id: 2554,
        app_trans_id: tx,
        amount,
        zp_trans_id: "900777888999",
      });
      const payload = {
        data,
        mac: sign(config.ZLP_KEY2, data),
      };
      await Promise.all([api.callback(payload), api.callback(payload)]);
      // Subsequent repeated callback is strictly idempotent (0 extra provider query!)
      const queriesAfterConcurrent = queryCalls;
      await api.callback(payload);
      assert.equal(queryCalls, queriesAfterConcurrent);
      assert.ok(queryCalls >= 1);

      // Order MUST NOT be resurrected; durable compensation record MUST exist on both nodes
      assert.equal((await db("Orders/" + orderId)).data, null);
      const savedPayment = (await db("SandboxPayments/" + orderId)).data;
      assert.equal(savedPayment.state, "CANCELLED");
      assert.equal(savedPayment.reference, "900777888999");
      assert.equal(savedPayment.latePayment.status, "REFUND_REQUIRED");
      assert.equal(savedPayment.latePayment.reference, "900777888999");
      assert.equal(
        (await db("SandboxLatePayments/" + orderId)).data.status,
        "REFUND_REQUIRED",
      );

      // Simulate mirror loss before restart -> reconcile restores SandboxLatePayments/{orderId}
      await db("SandboxLatePayments/" + orderId, "DELETE");
      assert.equal((await db("SandboxLatePayments/" + orderId)).data, null);
      await api.reconcile();
      assert.equal(
        (await db("SandboxLatePayments/" + orderId)).data.status,
        "REFUND_REQUIRED",
      );

      // Admin executes compensation refund ONCE -> marks latePayment REFUNDED without creating Orders/{orderId}
      const compRes = await api.handleRefund("refund", adminA.localId, {
        orderId,
        reason: "Boi hoan giao dich thanh toan muon sau huy",
      });
      assert.equal(compRes.status, "PROCESSING");
      const verified = await api.handleRefund("query-refund", adminA.localId, {
        orderId,
      });
      assert.equal(verified.status, "REFUNDED");
      assert.equal(refundCalls, 1);
      assert.equal((await db("Orders/" + orderId)).data, null);
      assert.equal(
        (await db("SandboxPayments/" + orderId)).data.latePayment.status,
        "REFUNDED",
      );
      assert.equal(
        (await db("SandboxLatePayments/" + orderId)).data.status,
        "REFUNDED",
      );

      // Repeated /refund and repeated late callback can NEVER duplicate refund or regress REFUNDED
      const compAgain = await api.handleRefund("refund", adminB.localId, {
        orderId,
      });
      assert.equal(compAgain.status, "REFUNDED");
      assert.equal(refundCalls, 1);
      await api.callback(payload);
      assert.equal(
        (await db("SandboxPayments/" + orderId)).data.latePayment.status,
        "REFUNDED",
      );
      assert.equal((await db("Orders/" + orderId)).data, null);
    }

    // 6) P2-02 race: /cancel commits while callback settle() is awaiting provider.query()
    {
      const orderId = randomUUID();
      const tx = transactionId(Date.now());
      const amount = input.totalAmount;
      const order = {
        ...input,
        orderId,
        userId: customer.localId,
        paymentMethod: "ZALOPAY",
      };
      await db("SandboxPayments/" + orderId, "PUT", {
        order,
        state: "EXPIRED",
        tx,
        time: Date.now() - 1000000,
      });
      await db("SandboxTransactions/" + tx, "PUT", orderId);

      let enteredQuery;
      let releaseQuery;
      const queryStarted = new Promise((r) => (enteredQuery = r));
      const queryGate = new Promise((r) => (releaseQuery = r));
      const g = gateway(config, async (url) => {
        assert.ok(url.endsWith("/query"));
        enteredQuery();
        await queryGate;
        return Response.json({
          return_code: 1,
          amount,
          zp_trans_id: "900111222333",
        });
      });
      const { api } = server(g);
      const data = JSON.stringify({
        app_id: 2554,
        app_trans_id: tx,
        amount,
        zp_trans_id: "900111222333",
      });
      const payload = { data, mac: sign(config.ZLP_KEY2, data) };

      const cbPromise = api.callback(payload);
      await queryStarted;
      assert.equal(
        (await api.handle("cancel", customer.localId, { orderId })).state,
        "CANCELLED",
      );
      releaseQuery();
      await cbPromise;

      assert.equal((await db("Orders/" + orderId)).data, null);
      const saved = (await db("SandboxPayments/" + orderId)).data;
      assert.equal(saved.state, "CANCELLED");
      assert.equal(saved.latePayment.status, "REFUND_REQUIRED");
      assert.equal(saved.latePayment.reference, "900111222333");
      assert.equal(
        (await db("SandboxLatePayments/" + orderId)).data.status,
        "REFUND_REQUIRED",
      );
    }

    // A fresh process must retry a verified notification without another callback.
    {
      const orderId = randomUUID(),
        tx = transactionId(Date.now()),
        amount = input.totalAmount;
      const path = "SandboxPayments/" + orderId;
      const order = {
        ...input,
        orderId,
        userId: customer.localId,
        paymentMethod: "ZALOPAY",
      };
      await db(path, "PUT", { order, state: "CANCELLED", tx });
      await db("SandboxTransactions/" + tx, "PUT", orderId);
      const data = JSON.stringify({
        app_id: 2554,
        app_trans_id: tx,
        amount,
        zp_trans_id: "912345",
      });
      const payload = { data, mac: sign(config.ZLP_KEY2, data) };
      let online = false;
      const provider = gateway(config, async (url, opts) => {
        if (
          !online ||
          !url.endsWith("/query") ||
          opts.body.get("app_trans_id") !== tx
        )
          throw Error("offline");
        return Response.json({ return_code: 1, amount, zp_trans_id: "912345" });
      });
      await assert.rejects(server(provider).api.callback(payload), /offline/);
      const pending = (await db(path)).data;
      assert.equal(pending.pendingConfirmation.reference, "912345");
      assert.equal(pending.latePayment, undefined);
      online = true;
      await server(provider).api.reconcile();
      const recovered = (await db(path)).data;
      assert.equal(recovered.pendingConfirmation, undefined);
      assert.equal(recovered.latePayment.status, "REFUND_REQUIRED");
      assert.equal((await db("Orders/" + orderId)).data, null);
    }
  },
);
