import { createServer } from "node:http";
import { pathToFileURL } from "node:url";
import { check, gateway, transactionId } from "./gateway.mjs";

// Sandbox only. Never accept a database URL, namespace or customer identity from a request.
const db =
  process.env.ZLP_EMULATOR_TEST === "1"
    ? "http://127.0.0.1:29400/"
    : "http://127.0.0.1:9000/";
const auth =
  (process.env.ZLP_EMULATOR_TEST === "1"
    ? "http://127.0.0.1:29499"
    : "http://127.0.0.1:9099") +
  "/identitytoolkit.googleapis.com/v1/accounts:lookup?key=demo";
const namespace = "demo-uilovefoodapp-default-rtdb";

async function request(path, value, etag) {
  const r = await fetch(db + path + ".json?ns=" + namespace, {
    method: value === undefined ? "GET" : "PUT",
    redirect: "error",
    signal: AbortSignal.timeout(7000),
    headers: {
      Authorization: "Bearer owner",
      "Content-Type": "application/json",
      ...(etag ? { "if-match": etag } : { "X-Firebase-ETag": "true" }),
    },
    body: JSON.stringify(value),
  });
  if (r.status === 412) throw Error("RETRY");
  check(r.ok, "DATABASE");
  return { data: await r.json(), tag: r.headers.get("etag") };
}

const read = async (path) => (await request(path)).data;

async function identity(token, requireAdmin = false) {
  check(typeof token === "string" && token.length > 0, "AUTH");
  const r = await fetch(auth, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ idToken: token }),
    signal: AbortSignal.timeout(5000),
    redirect: "error",
  });
  check(r.ok, "AUTH");
  const user = (await r.json()).users?.[0];
  check(user && !user.disabled && /^[\w-]{1,128}$/.test(user.localId), "AUTH");
  const role = await read("Roles/" + user.localId);
  if (requireAdmin) {
    check(role === "ADMIN", "AUTH");
  } else {
    check(role === null || role === "CUSTOMER", "AUTH");
  }
  return user.localId;
}

function str(v, max, optional = false) {
  check(typeof v === "string" && (optional || v.trim()) && v.length <= max);
  return v;
}

function isValidUuidV4(id) {
  return (
    typeof id === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(
      id,
    )
  );
}

export function quote(input, uid, foods, categories, s, time) {
  const hm = new Date(time + 7 * 3600000).toISOString().slice(11, 16);
  check(
    s?.isAcceptingOrders === true &&
      s.openingTime &&
      s.closingTime &&
      s.openingTime !== s.closingTime &&
      (s.openingTime < s.closingTime
        ? hm >= s.openingTime && hm < s.closingTime
        : hm >= s.openingTime || hm < s.closingTime),
    "REQUOTE",
  );
  const address = input.deliveryAddress;
  const deliveryAddress = {
    addressId: str(address.addressId, 128),
    recipientName: str(address.recipientName, 100),
    addressLine: str(address.addressLine, 500),
    phone: str(address.phone, 20),
    note: str(address.note, 300, true),
  };
  let subtotal = 0;
  const items = {};
  const n = Object.keys(input.items).length;
  check(n > 0 && n <= 100);
  for (let i = 0; i < n; i++) {
    const k = "item_" + i;
    const { foodId, quantity, note, unitPriceVnd, foodName } = input.items[k];
    const f = foods[foodId],
      cat = categories[f?.categoryId];
    check(
      f?.id === foodId &&
        f.isActive === true &&
        f.isAvailable === true &&
        cat &&
        cat.isActive !== false &&
        f.name === foodName &&
        f.priceVnd === unitPriceVnd &&
        Number.isSafeInteger(unitPriceVnd) &&
        unitPriceVnd > 0,
      "REQUOTE",
    );
    check(Number.isInteger(quantity) && quantity >= 1 && quantity <= 99);
    const lineTotalVnd = quantity * unitPriceVnd;
    items[k] = {
      foodId,
      foodName,
      imagePath: f.imagePath,
      quantity,
      note: str(note, 300, true),
      unitPriceVnd,
      lineTotalVnd,
    };
    subtotal += lineTotalVnd;
  }
  const shippingFee =
    s.freeShippingThresholdVnd > 0 && subtotal >= s.freeShippingThresholdVnd
      ? 0
      : s.shippingFeeVnd;
  const totalAmount = subtotal + shippingFee;
  check(
    Number.isSafeInteger(totalAmount) &&
      totalAmount > 0 &&
      shippingFee >= 0 &&
      subtotal >= s.minimumOrderVnd &&
      input.totalAmount === totalAmount &&
      input.shippingFee === shippingFee &&
      input.subtotal === subtotal,
    "REQUOTE",
  );
  return {
    orderId: input.orderId,
    userId: uid,
    deliveryAddress,
    note: str(input.note, 300, true),
    items,
    subtotal,
    shippingFee,
    totalAmount,
    paymentMethod: "ZALOPAY",
  };
}

function normalizeCreateResult(created, attemptTime) {
  if (!created) return null;
  if (typeof created === "string") {
    return {
      url: created,
      cashierUrl: null,
      zpTransToken: null,
      expiresAt: attemptTime + 900 * 1000,
    };
  }
  return {
    url: created.url,
    cashierUrl: created.cashierUrl || null,
    zpTransToken: created.zpTransToken || null,
    expiresAt: created.expiresAt || attemptTime + 900 * 1000,
  };
}

export function service(provider) {
  const path = (id) => "SandboxPayments/" + id;
  const refundPath = (id) => "OrderRefunds/" + id;

  async function settle(a) {
    const id = a.order.orderId;
    if (a.state === "PAID" || a.state === "CANCELLED") {
      return { state: a.state };
    }
    const result =
      a.state === "SETTLING"
        ? { paid: true, reference: a.reference }
        : await provider.query(a);
    if (!result.paid) {
      if (result.expired) {
        return {
          state: "EXPIRED",
          expiresAt: a.expiresAt || null,
          message: result.message || "",
        };
      }
      if (result.failed) {
        return {
          state: "FAILED",
          expiresAt: a.expiresAt || null,
          message: result.message || "",
        };
      }
      return {
        state: "WAITING",
        url: a.url || undefined,
        zpTransToken: a.zpTransToken || undefined,
        cashierUrl: a.cashierUrl || undefined,
        expiresAt: a.expiresAt || null,
      };
    }

    // Claim the paid state before creating the order (ETag retry loop handles concurrent
    // callback + client check safely without duplicate commits or lost transitions).
    let claimed = null;
    for (let attempt = 0; attempt < 3; attempt++) {
      const latest = await request(path(id));
      if (latest.data?.state === "PAID") return { state: "PAID" };
      check(latest.data?.tx === a.tx && latest.data.state !== "CANCELLED");
      if (latest.data.state === "SETTLING") {
        claimed = latest.data;
        break;
      }
      const next = {
        ...latest.data,
        state: "SETTLING",
        reference: result.reference,
        url: null,
        zpTransToken: null,
        cashierUrl: null,
      };
      try {
        await request(path(id), next, latest.tag);
        claimed = next;
        break;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === 2) throw e;
      }
    }
    check(claimed, "RETRY");

    const now = Date.now();
    const order = {
      ...claimed.order,
      createdAt: now,
      paidAt: now,
      status: "PENDING",
      paymentStatus: "PAID",
      statusHistory: {
        evt_created: {
          eventId: "evt_created",
          status: "PENDING",
          timestamp: now,
          actorUid: claimed.order.userId,
          actorRole: "CUSTOMER",
          reason: "",
        },
      },
    };
    // Conditional creation makes retries safe even after an acknowledged order has progressed.
    try {
      await request("Orders/" + id, order, "null_etag");
    } catch (e) {
      if (e.message !== "RETRY") throw e;
      const current = await read("Orders/" + id);
      check(
        current?.userId === claimed.order.userId &&
          current.paymentMethod === "ZALOPAY" &&
          current.paymentStatus === "PAID" &&
          current.totalAmount === order.totalAmount,
      );
    }

    for (let attempt = 0; attempt < 3; attempt++) {
      const latest = await request(path(id));
      if (latest.data?.state === "PAID") return { state: "PAID" };
      try {
        await request(
          path(id),
          {
            ...latest.data,
            state: "PAID",
            url: null,
            zpTransToken: null,
            cashierUrl: null,
            reference: result.reference,
          },
          latest.tag,
        );
        return { state: "PAID" };
      } catch (e) {
        if (e.message !== "RETRY" || attempt === 2) throw e;
      }
    }
    return { state: "PAID" };
  }

  async function handle(action, uid, input) {
    const id = input.orderId;
    check(isValidUuidV4(id));
    const p = path(id);
    const { data: a, tag } = await request(p);
    if (a) {
      check(a.order.userId === uid, "AUTH");
      const result = await settle(a);
      if (
        action === "cancel" &&
        (result.state === "FAILED" || result.state === "EXPIRED") &&
        a.state !== "SETTLING"
      ) {
        await request(
          p,
          {
            ...a,
            state: "CANCELLED",
            url: null,
            zpTransToken: null,
            cashierUrl: null,
          },
          tag,
        );
        return { state: "CANCELLED" };
      }
      return result;
    }
    if (action === "check") return { state: "NEW" };
    if (action === "cancel") {
      await request(
        p,
        { state: "CANCELLED", order: { orderId: id, userId: uid } },
        "null_etag",
      );
      return { state: "CANCELLED" };
    }
    const [foods, cats, settings] = await Promise.all(
      ["Foods", "Category", "StoreSettings"].map(read),
    );
    const time = Date.now();
    const order = quote(input, uid, foods, cats, settings, time);
    const attempt = { order, tx: transactionId(time), time, state: "CREATING" };
    try {
      await request(p, attempt, "null_etag");
    } catch (e) {
      if (e.message !== "RETRY") throw e;
      // Concurrent /pay for the exact same orderId collided on null_etag: re-read & return
      // authoritative single attempt instead of creating a duplicate ZaloPay transaction.
      const existing = await read(p);
      check(existing && existing.order.userId === uid, "AUTH");
      return await settle(existing);
    }
    if (
      (await read("Orders/" + id)) ||
      (await read("OrderCancellations/" + uid + "/" + id))
    ) {
      await request(p, { ...attempt, state: "CANCELLED" });
      return { state: "CANCELLED" };
    }
    await request("SandboxTransactions/" + attempt.tx, id, "null_etag");
    const created = normalizeCreateResult(await provider.create(attempt), time);
    const current = await request(p);
    if (current.data.state !== "CREATING") return { state: current.data.state };
    if (!created) {
      await request(p, { ...attempt, state: "CANCELLED" }, current.tag);
      return { state: "CANCELLED" };
    }
    const waiting = {
      ...attempt,
      state: "WAITING",
      url: created.url,
      zpTransToken: created.zpTransToken,
      cashierUrl: created.cashierUrl,
      expiresAt: created.expiresAt,
    };
    await request(p, waiting, current.tag);
    return {
      state: "WAITING",
      url: waiting.url,
      zpTransToken: waiting.zpTransToken || undefined,
      cashierUrl: waiting.cashierUrl || undefined,
      expiresAt: waiting.expiresAt,
    };
  }

  async function persistRefundMirror(id, record) {
    await request(refundPath(id), record);
    const latest = await request(path(id));
    if (latest.data) {
      await request(
        path(id),
        { ...latest.data, refund: record },
        latest.tag,
      );
    }
  }

  async function handleRefund(action, adminUid, input) {
    const id = input.orderId;
    check(isValidUuidV4(id));
    const [order, payment, existingRefund] = await Promise.all([
      read("Orders/" + id),
      read(path(id)),
      read(refundPath(id)),
    ]);
    check(order && payment, "NOT_FOUND");
    check(
      order.paymentMethod === "ZALOPAY" &&
        order.paymentStatus === "PAID" &&
        ["CANCELLED", "REJECTED", "DELIVERY_FAILED"].includes(order.status) &&
        payment.state === "PAID" &&
        payment.reference,
      "INVALID_REFUND_STATE",
    );

    if (existingRefund?.status === "REFUNDED") {
      return existingRefund;
    }

    if (action === "query-refund" || existingRefund?.status === "PROCESSING") {
      check(existingRefund?.mRefundId, "NO_REFUND_REQUEST");
      check(typeof provider.queryRefund === "function", "REFUND_UNSUPPORTED");
      const now = Date.now();
      const q = await provider.queryRefund(existingRefund.mRefundId, now);
      const updated = {
        ...existingRefund,
        status: q.status,
        refundId: q.refundId || existingRefund.refundId || "",
        returnCode: q.returnCode,
        subReturnCode: q.subReturnCode,
        message: q.message,
        updatedAt: now,
      };
      await persistRefundMirror(id, updated);
      return updated;
    }

    check(typeof provider.refund === "function", "REFUND_UNSUPPORTED");
    const reason =
      typeof input.reason === "string" ? input.reason.trim().slice(0, 200) : "";
    const now = Date.now();
    const r = await provider.refund(payment, reason, now);
    const record = {
      orderId: id,
      status: r.status,
      amountVnd: order.totalAmount,
      mRefundId: r.mRefundId,
      refundId: r.refundId,
      returnCode: r.returnCode,
      subReturnCode: r.subReturnCode,
      message: r.message,
      requestedByUid: adminUid,
      requestedAt: existingRefund?.requestedAt || now,
      updatedAt: now,
    };
    await persistRefundMirror(id, record);
    return record;
  }

  async function callback(body) {
    const event = provider.verify(body);
    const id = await read("SandboxTransactions/" + event.app_trans_id);
    check(id);
    const a = await read(path(id));
    check(a?.tx === event.app_trans_id && a.order.totalAmount === event.amount);
    check((await settle(a)).state === "PAID");
  }

  return {
    handle,
    handleRefund,
    callback,
    async reconcile() {
      const attempts = await read("SandboxPayments");
      for (const a of Object.values(attempts || {})) {
        if (["WAITING", "CREATING", "SETTLING"].includes(a.state)) {
          try {
            await settle(a);
          } catch {
            /* Leave pending until another authenticated query succeeds. */
          }
        } else if (
          a.state === "PAID" &&
          a.refund?.status === "PROCESSING" &&
          a.refund.mRefundId &&
          typeof provider.queryRefund === "function"
        ) {
          try {
            const now = Date.now();
            const q = await provider.queryRefund(a.refund.mRefundId, now);
            const updated = {
              ...a.refund,
              status: q.status,
              refundId: q.refundId || a.refund.refundId || "",
              returnCode: q.returnCode,
              subReturnCode: q.subReturnCode,
              message: q.message,
              updatedAt: now,
            };
            await persistRefundMirror(a.order.orderId, updated);
          } catch {
            /* Retry on next reconcile cycle. */
          }
        }
      }
    },
  };
}

export function server(provider) {
  const api = service(provider);
  const http = createServer(async (req, res) => {
    const cb = req.url === "/callback";
    const reply = (status, json) => {
      res.writeHead(status, {
        "Content-Type": "application/json",
        "Cache-Control": "no-store",
      });
      res.end(JSON.stringify(json));
    };
    try {
      if (req.method === "GET" && req.url === "/health") {
        return reply(200, { ok: true, sandbox: true });
      }
      check(
        req.method === "POST" &&
          [
            "/pay",
            "/check",
            "/cancel",
            "/callback",
            "/refund",
            "/query-refund",
          ].includes(req.url),
      );
      let raw = "";
      for await (const chunk of req.setEncoding("utf8")) {
        raw += chunk;
        check(raw.length < 256000);
      }
      const input = JSON.parse(raw);
      if (cb) {
        await api.callback(input);
        return reply(200, { return_code: 1, return_message: "success" });
      }
      const token = req.headers.authorization?.match(/^Bearer (\S+)$/)?.[1];
      if (req.url === "/refund" || req.url === "/query-refund") {
        const adminUid = await identity(token, true);
        return reply(200, await api.handleRefund(req.url.slice(1), adminUid, input));
      }
      const uid = await identity(token, false);
      reply(200, await api.handle(req.url.slice(1), uid, input));
    } catch (e) {
      if (cb) {
        return reply(200, { return_code: 0, return_message: "unverified" });
      }
      if (req.url === "/refund" || req.url === "/query-refund") {
        return reply(400, {
          status: "ERROR",
          code: e.message || "UNKNOWN",
        });
      }
      reply(400, { state: e.message === "REQUOTE" ? "REQUOTE" : "UNKNOWN" });
    }
  });
  return { http, api };
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const { http, api } = server(gateway(process.env));
  http.listen(8787, "127.0.0.1", () =>
    console.info("ZaloPay Sandbox on localhost:8787"),
  );
  async function poll() {
    try {
      await api.reconcile();
    } catch {
      console.warn("Emulator unavailable");
    } finally {
      setTimeout(poll, 30000);
    }
  }
  poll();
}
