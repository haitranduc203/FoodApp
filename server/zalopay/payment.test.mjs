import { test } from "node:test";
import assert from "node:assert/strict";
import { createHmac, randomUUID } from "node:crypto";
import { gateway, refundTransactionId, transactionId } from "./gateway.mjs";
import { quote, server } from "./server.mjs";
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
      expected = [
        "2554",
        b.zp_trans_id,
        b.amount,
        b.description,
        b.timestamp,
      ];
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
  const refundDone = await provider.queryRefund(refundProc.mRefundId, now + 5000);
  assert.equal(refundDone.status, "REFUNDED");

  response = { return_code: 2, sub_return_code: -13, return_message: "Rejected" };
  const refundFailed = await provider.queryRefund(refundProc.mRefundId, now + 6000);
  assert.equal(refundFailed.status, "FAILED");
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
    assert.ok(old);
    t.after(async () => {
      await db("StoreSettings", "PUT", old);
    });
    await db("StoreSettings", "PUT", {
      ...old,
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
        await fetch(
          "http://127.0.0.1:" + http.address().port + "/" + action,
          {
            method: "POST",
            headers: token ? { Authorization: "Bearer " + token } : {},
            body: JSON.stringify(body),
          },
        )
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
