import { randomUUID } from "node:crypto";
import { createServer } from "node:http";
import { pathToFileURL } from "node:url";
import {
  check,
  gateway,
  refundTransactionId,
  transactionId,
} from "./gateway.mjs";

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

const CAS_MAX_ATTEMPTS = 8;
const REQUESTING_LEASE_MS = 30_000;
const TERMINAL_NON_PAID_PAYMENT_STATES = new Set(["EXPIRED", "FAILED"]);
const ACTIVE_PAYMENT_STATES = new Set(["WAITING", "CREATING", "SETTLING"]);
const VALID_REFUND_STATUSES = new Set([
  "REQUESTING",
  "VERIFICATION_REQUIRED",
  "PROCESSING",
  "REFUNDED",
  "FAILED",
]);
const VALID_PROVIDER_REFUND_STATUSES = new Set([
  "VERIFICATION_REQUIRED",
  "PROCESSING",
  "REFUNDED",
  "FAILED",
]);
const REFUND_STATUS_RANK = {
  REQUESTING: 1,
  VERIFICATION_REQUIRED: 2,
  PROCESSING: 3,
  FAILED: 4,
  REFUNDED: 5,
};
const VALID_LATE_PAYMENT_STATUSES = new Set(["REFUND_REQUIRED", "REFUNDED"]);
const LATE_PAYMENT_STATUS_RANK = {
  REFUND_REQUIRED: 1,
  REFUNDED: 2,
};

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

function toPublicRefundRecord(record) {
  return {
    orderId: record.orderId,
    status: record.status,
    attempt: Number(record.attempt || 1),
    version: Number(record.version || 1),
    amountVnd: record.amountVnd,
    mRefundId: record.mRefundId || "",
    refundId: record.refundId || "",
    returnCode: Number(record.returnCode ?? 0),
    subReturnCode: Number(record.subReturnCode ?? 0),
    message: String(record.message || ""),
    requestedByUid: record.requestedByUid || "",
    requestedAt: Number(record.requestedAt || 0),
    updatedAt: Number(record.updatedAt || 0),
  };
}

/**
 * Enforces strict monotonic refund transitions on a single order.
 * `REFUNDED` is strictly immutable terminal; lower attempts or mismatched
 * `mRefundId` on an active attempt can never regress state.
 */
export function canTransitionRefund(current, next) {
  if (!next || typeof next.status !== "string") return false;
  if (!current) {
    return next.status === "REQUESTING";
  }
  if (current.status === "REFUNDED") {
    return false;
  }
  const curAttempt = Number(current.attempt || 1);
  const nextAttempt = Number(next.attempt || 1);
  if (nextAttempt < curAttempt) {
    return false;
  }
  if (nextAttempt > curAttempt) {
    return (
      current.status === "FAILED" &&
      next.status === "REQUESTING" &&
      nextAttempt === curAttempt + 1
    );
  }
  if (
    current.status !== "REQUESTING" &&
    current.mRefundId &&
    next.mRefundId &&
    current.mRefundId !== next.mRefundId
  ) {
    return false;
  }
  switch (current.status) {
    case "REQUESTING":
      return [
        "VERIFICATION_REQUIRED",
        "PROCESSING",
        "FAILED",
        "REFUNDED",
      ].includes(next.status);
    case "VERIFICATION_REQUIRED":
      return [
        "VERIFICATION_REQUIRED",
        "PROCESSING",
        "FAILED",
        "REFUNDED",
      ].includes(next.status);
    case "PROCESSING":
      return ["PROCESSING", "FAILED", "REFUNDED"].includes(next.status);
    case "FAILED":
      return next.status === "REFUNDED" || next.status === "PROCESSING";
    default:
      return false;
  }
}

function shouldMirrorOverwrite(currentMirror, candidatePublic) {
  if (
    !currentMirror ||
    typeof currentMirror !== "object" ||
    !VALID_REFUND_STATUSES.has(currentMirror.status)
  ) {
    return true;
  }
  if (currentMirror.status === "REFUNDED") return false;
  const curAttempt = Number(currentMirror.attempt || 1);
  const candAttempt = Number(candidatePublic.attempt || 1);
  if (candAttempt < curAttempt) return false;
  if (candAttempt > curAttempt) return true;
  const curVersion = Number(currentMirror.version || 1);
  const candVersion = Number(candidatePublic.version || 1);
  if (candVersion < curVersion) return false;
  if (candVersion > curVersion) return true;
  return (
    (REFUND_STATUS_RANK[candidatePublic.status] || 0) >
    (REFUND_STATUS_RANK[currentMirror.status] || 0)
  );
}

function toLatePaymentRecord(record) {
  return {
    orderId: record.orderId,
    tx: record.tx || "",
    userId: record.userId || "",
    amountVnd: Number(record.amountVnd || 0),
    reference: String(record.reference || ""),
    status: record.status || "REFUND_REQUIRED",
    reason: record.reason || "LATE_PAID_AFTER_CANCEL",
    refundStatus: record.refundStatus || "",
    mRefundId: record.mRefundId || "",
    refundId: record.refundId || "",
    detectedAt: Number(record.detectedAt || 0),
    updatedAt: Number(record.updatedAt || 0),
    version: Number(record.version || 1),
  };
}

function shouldLatePaymentMirrorOverwrite(currentMirror, candidate) {
  if (
    !currentMirror ||
    typeof currentMirror !== "object" ||
    !VALID_LATE_PAYMENT_STATUSES.has(currentMirror.status)
  ) {
    return true;
  }
  if (currentMirror.status === "REFUNDED") {
    return (
      candidate.status === "REFUNDED" &&
      Number(candidate.version || 1) > Number(currentMirror.version || 1)
    );
  }
  const curVersion = Number(currentMirror.version || 1);
  const candVersion = Number(candidate.version || 1);
  if (candVersion < curVersion) return false;
  if (candVersion > curVersion) return true;
  return (
    (LATE_PAYMENT_STATUS_RANK[candidate.status] || 0) >
    (LATE_PAYMENT_STATUS_RANK[currentMirror.status] || 0)
  );
}

function syncLatePaymentWithRefund(liveLate, nextRefund, now) {
  if (!liveLate) return undefined;
  const isAlreadyRefunded = liveLate.status === "REFUNDED";
  const nextStatus =
    isAlreadyRefunded || nextRefund.status === "REFUNDED"
      ? "REFUNDED"
      : "REFUND_REQUIRED";
  return {
    ...liveLate,
    status: nextStatus,
    refundStatus: isAlreadyRefunded ? "REFUNDED" : nextRefund.status,
    mRefundId: nextRefund.mRefundId || liveLate.mRefundId || "",
    refundId: nextRefund.refundId || liveLate.refundId || "",
    updatedAt: now,
    version: Number(liveLate.version || 1) + 1,
  };
}

export function service(provider, options = {}) {
  const requestingLeaseMs = Number(
    options.requestingLeaseMs ?? REQUESTING_LEASE_MS,
  );
  const path = (id) => "SandboxPayments/" + id;
  const refundPath = (id) => "OrderRefunds/" + id;
  const latePaymentPath = (id) => "SandboxLatePayments/" + id;

  async function mirrorOrderRefundCas(id, record) {
    const pub = toPublicRefundRecord(record);
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(refundPath(id));
      if (!shouldMirrorOverwrite(latest.data, pub)) {
        return latest.data;
      }
      try {
        await request(
          refundPath(id),
          pub,
          latest.data ? latest.tag : "null_etag",
        );
        return pub;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    return pub;
  }

  async function mirrorLatePaymentCas(id, record) {
    const pub = toLatePaymentRecord(record);
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(latePaymentPath(id));
      if (!shouldLatePaymentMirrorOverwrite(latest.data, pub)) {
        return latest.data;
      }
      try {
        await request(
          latePaymentPath(id),
          pub,
          latest.data ? latest.tag : "null_etag",
        );
        return pub;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    return pub;
  }

  async function recordLatePaidAfterCancelCas(
    id,
    tx,
    result,
    reason = "LATE_PAID_AFTER_CANCEL",
  ) {
    check(result?.paid === true && result.reference, "UNVERIFIED");
    const ref = String(result.reference);
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      const cur = latest.data;
      check(cur && cur.tx === tx, "INVALID");
      if (cur.state === "PAID" || cur.state === "SETTLING") {
        return { state: cur.state, latePaymentRecorded: false };
      }
      if (cur.latePayment) {
        if (
          cur.latePayment.reference &&
          String(cur.latePayment.reference) !== ref
        ) {
          throw Error("MISMATCH");
        }
        await mirrorLatePaymentCas(id, cur.latePayment);
        return {
          state: "CANCELLED",
          latePayment: toLatePaymentRecord(cur.latePayment),
          latePaymentRecorded: true,
        };
      }
      const now = Date.now();
      const alreadyRefunded = cur.refund?.status === "REFUNDED";
      const latePayment = {
        orderId: id,
        tx: cur.tx,
        userId: cur.order?.userId || "",
        amountVnd: Number(cur.order?.totalAmount || 0),
        reference: ref,
        status: alreadyRefunded ? "REFUNDED" : "REFUND_REQUIRED",
        reason,
        refundStatus: cur.refund?.status || "",
        mRefundId: cur.refund?.mRefundId || "",
        refundId: cur.refund?.refundId || "",
        detectedAt: now,
        updatedAt: now,
        version: 1,
      };
      const updated = {
        ...cur,
        state: "CANCELLED",
        reference: cur.reference || ref,
        pendingConfirmation: null,
        url: null,
        zpTransToken: null,
        cashierUrl: null,
        latePayment,
        updatedAt: now,
      };
      try {
        await request(path(id), updated, latest.tag);
        await mirrorLatePaymentCas(id, latePayment);
        return {
          state: "CANCELLED",
          latePayment: toLatePaymentRecord(latePayment),
          latePaymentRecorded: true,
        };
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    throw Error("RETRY");
  }

  async function persistTerminalPaymentCas(id, tx, nextState, message) {
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      const cur = latest.data;
      if (!cur || cur.tx !== tx) {
        return cur?.state || nextState;
      }
      if (
        cur.state === "PAID" ||
        cur.state === "SETTLING" ||
        cur.state === "CANCELLED"
      ) {
        return cur.state;
      }
      if (
        cur.state === nextState &&
        !cur.url &&
        !cur.zpTransToken &&
        !cur.cashierUrl
      ) {
        return nextState;
      }
      const updated = {
        ...cur,
        state: nextState,
        url: null,
        zpTransToken: null,
        cashierUrl: null,
        lastMessage: message || cur.lastMessage || "",
        updatedAt: Date.now(),
      };
      try {
        await request(path(id), updated, latest.tag);
        return nextState;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    return nextState;
  }

  async function cancelTerminalPaymentCas(id, uid, tx) {
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      const cur = latest.data;
      check(cur && cur.order?.userId === uid, "AUTH");
      if (cur.state === "PAID" || cur.state === "CANCELLED") {
        return { state: cur.state };
      }
      if (cur.state === "SETTLING") {
        return await settle(cur);
      }
      if (cur.tx !== tx || !TERMINAL_NON_PAID_PAYMENT_STATES.has(cur.state)) {
        return {
          state: cur.state,
          url: cur.url || undefined,
          zpTransToken: cur.zpTransToken || undefined,
          cashierUrl: cur.cashierUrl || undefined,
          expiresAt: cur.expiresAt || null,
          message: cur.lastMessage || "",
        };
      }
      const cancelled = {
        ...cur,
        state: "CANCELLED",
        url: null,
        zpTransToken: null,
        cashierUrl: null,
        updatedAt: Date.now(),
      };
      try {
        await request(path(id), cancelled, latest.tag);
        return { state: "CANCELLED" };
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    throw Error("RETRY");
  }

  async function settle(a, opts = {}) {
    const allowQueryFromTerminal = opts.allowQueryFromTerminal === true;
    const id = a.order.orderId;
    if (a.state === "PAID" || a.state === "CANCELLED") {
      return { state: a.state };
    }
    if (
      TERMINAL_NON_PAID_PAYMENT_STATES.has(a.state) &&
      !allowQueryFromTerminal
    ) {
      return {
        state: a.state,
        expiresAt: a.expiresAt || null,
        message: a.lastMessage || "",
      };
    }
    const result =
      a.state === "SETTLING"
        ? { paid: true, reference: a.reference }
        : await provider.query(a);
    if (!result.paid) {
      if (result.expired || result.failed) {
        const nextState = result.expired ? "EXPIRED" : "FAILED";
        const persisted = await persistTerminalPaymentCas(
          id,
          a.tx,
          nextState,
          result.message || "",
        );
        if (persisted === "PAID" || persisted === "CANCELLED") {
          return { state: persisted };
        }
        return {
          state: persisted,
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

    if (a.pendingConfirmation?.reference) {
      check(
        String(result.reference) === a.pendingConfirmation.reference,
        "MISMATCH",
      );
    }
    // Never resurrect an order if customer already cancelled via OrderCancellations tombstone
    // or if a concurrent /cancel flipped SandboxPayments/{id} to CANCELLED while provider.query ran.
    const hasCancellationTombstone = Boolean(
      a.order?.userId &&
        (await read("OrderCancellations/" + a.order.userId + "/" + id)),
    );

    // Claim the paid state before creating the order (ETag retry loop handles concurrent
    // callback + client check safely without duplicate commits or lost transitions).
    let claimed = null;
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      if (latest.data?.state === "PAID") return { state: "PAID" };
      check(latest.data?.tx === a.tx);
      if (latest.data.state === "CANCELLED" || hasCancellationTombstone) {
        return await recordLatePaidAfterCancelCas(
          id,
          a.tx,
          result,
          "LATE_PAID_AFTER_CANCEL",
        );
      }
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
        updatedAt: Date.now(),
      };
      try {
        await request(path(id), next, latest.tag);
        claimed = next;
        break;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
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

    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      if (latest.data?.state === "PAID") return { state: "PAID" };
      try {
        await request(
          path(id),
          {
            ...latest.data,
            state: "PAID",
            pendingConfirmation: null,
            url: null,
            zpTransToken: null,
            cashierUrl: null,
            reference: result.reference,
            paidAt: latest.data.paidAt || now,
            updatedAt: Date.now(),
          },
          latest.tag,
        );
        return { state: "PAID" };
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    return { state: "PAID" };
  }

  async function handle(action, uid, input) {
    const id = input.orderId;
    check(isValidUuidV4(id));
    const p = path(id);
    const { data: a } = await request(p);
    if (a) {
      check(a.order.userId === uid, "AUTH");
      const result = await settle(a);
      if (
        action === "cancel" &&
        TERMINAL_NON_PAID_PAYMENT_STATES.has(result.state) &&
        a.state !== "SETTLING"
      ) {
        return await cancelTerminalPaymentCas(id, uid, a.tx);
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
      updatedAt: Date.now(),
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

  async function commitClaimedRefundCas(id, claimed, nextFields) {
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      check(latest.data, "NOT_FOUND");
      const live = latest.data.refund;
      if (
        !live ||
        live.status === "REFUNDED" ||
        Number(live.attempt || 1) !== claimed.attempt ||
        (live.mRefundId && live.mRefundId !== claimed.mRefundId)
      ) {
        if (live) {
          await mirrorOrderRefundCas(id, live);
          return toPublicRefundRecord(live);
        }
        throw Error("INVALID_REFUND_STATE");
      }
      if (live.status === "REQUESTING") {
        if (
          live.claimToken !== claimed.claimToken ||
          Number(live.version || 1) !== Number(claimed.version || 1)
        ) {
          await mirrorOrderRefundCas(id, live);
          return toPublicRefundRecord(live);
        }
      } else if (live.status === "PROCESSING") {
        // Lease expired while worker was slow and reconcile already confirmed PROCESSING:
        // only an authoritative REFUNDED result may advance state further.
        if (nextFields.status !== "REFUNDED") {
          await mirrorOrderRefundCas(id, live);
          return toPublicRefundRecord(live);
        }
      } else if (
        live.status === "VERIFICATION_REQUIRED" &&
        nextFields.status === "VERIFICATION_REQUIRED"
      ) {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      const now = Date.now();
      const next = {
        ...live,
        status: nextFields.status,
        mRefundId: nextFields.mRefundId || live.mRefundId,
        refundId: nextFields.refundId || live.refundId || "",
        returnCode: Number(nextFields.returnCode ?? live.returnCode ?? 0),
        subReturnCode: Number(
          nextFields.subReturnCode ?? live.subReturnCode ?? 0,
        ),
        message: String(nextFields.message ?? live.message ?? ""),
        version: Number(live.version || 1) + 1,
        updatedAt: now,
      };
      delete next.claimToken;
      if (!canTransitionRefund(live, next)) {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      const nextLate = syncLatePaymentWithRefund(
        latest.data.latePayment,
        next,
        now,
      );
      try {
        await request(
          path(id),
          {
            ...latest.data,
            refund: next,
            ...(nextLate ? { latePayment: nextLate } : {}),
          },
          latest.tag,
        );
        await mirrorOrderRefundCas(id, next);
        if (nextLate) await mirrorLatePaymentCas(id, nextLate);
        return toPublicRefundRecord(next);
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    throw Error("RETRY");
  }

  async function applyQueryRefundResultCas(
    id,
    targetAttempt,
    targetVersion,
    targetMRefundId,
    q,
  ) {
    check(
      q && VALID_PROVIDER_REFUND_STATUSES.has(q.status),
      "INVALID_REFUND_STATE",
    );
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      check(latest.data, "NOT_FOUND");
      const live = latest.data.refund;
      if (!live) {
        return null;
      }
      if (live.status === "REFUNDED") {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      // P1-01 hard invariant: a query result may NEVER mutate or invalidate an active REQUESTING claim.
      if (live.status === "REQUESTING") {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      if (Number(live.attempt || 1) !== targetAttempt) {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      if (live.mRefundId && live.mRefundId !== targetMRefundId) {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      // P1-02 fail-closed: uncertain / malformed query responses NEVER unlock FAILED or downgrade PROCESSING.
      if (q.status === "VERIFICATION_REQUIRED" || q.uncertain === true) {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      // A lookup miss cannot establish that an earlier submission failed.
      if (q.status === "FAILED") {
        if (Number(live.version || 1) !== targetVersion) {
          await mirrorOrderRefundCas(id, live);
          return toPublicRefundRecord(live);
        }
        if (q.notFound === true || q.subReturnCode === -101) {
          await mirrorOrderRefundCas(id, live);
          return toPublicRefundRecord(live);
        }
      }
      const now = Date.now();
      const next = {
        ...live,
        status: q.status,
        refundId: q.refundId || live.refundId || "",
        returnCode: Number(q.returnCode ?? 0),
        subReturnCode: Number(q.subReturnCode ?? 0),
        message: String(q.message || ""),
        version: Number(live.version || 1) + 1,
        updatedAt: now,
      };
      delete next.claimToken;
      if (!canTransitionRefund(live, next)) {
        await mirrorOrderRefundCas(id, live);
        return toPublicRefundRecord(live);
      }
      const nextLate = syncLatePaymentWithRefund(
        latest.data.latePayment,
        next,
        now,
      );
      try {
        await request(
          path(id),
          {
            ...latest.data,
            refund: next,
            ...(nextLate ? { latePayment: nextLate } : {}),
          },
          latest.tag,
        );
        await mirrorOrderRefundCas(id, next);
        if (nextLate) await mirrorLatePaymentCas(id, nextLate);
        return toPublicRefundRecord(next);
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    throw Error("RETRY");
  }

  async function reconcileExistingRefund(id, currentRecord) {
    if (currentRecord.status === "REFUNDED") {
      await mirrorOrderRefundCas(id, currentRecord);
      return toPublicRefundRecord(currentRecord);
    }
    if (currentRecord.status === "REQUESTING") {
      await mirrorOrderRefundCas(id, currentRecord);
      return toPublicRefundRecord(currentRecord);
    }
    check(currentRecord.mRefundId, "NO_REFUND_REQUEST");
    check(typeof provider.queryRefund === "function", "REFUND_UNSUPPORTED");
    const targetAttempt = Number(currentRecord.attempt || 1);
    const targetVersion = Number(currentRecord.version || 1);
    const targetMRefundId = currentRecord.mRefundId;
    const q = await provider.queryRefund(targetMRefundId, Date.now());
    const committed = await applyQueryRefundResultCas(
      id,
      targetAttempt,
      targetVersion,
      targetMRefundId,
      q,
    );
    return committed || toPublicRefundRecord(currentRecord);
  }

  async function markStaleRequestingVerificationRequiredCas(id, staleRecord) {
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      const live = latest.data?.refund;
      if (
        !live ||
        live.status !== "REQUESTING" ||
        Number(live.attempt || 1) !== Number(staleRecord.attempt || 1) ||
        Number(live.version || 1) !== Number(staleRecord.version || 1) ||
        (live.claimToken || "") !== (staleRecord.claimToken || "") ||
        Date.now() - Number(live.updatedAt || 0) < requestingLeaseMs
      ) {
        return live || null;
      }
      const now = Date.now();
      const next = {
        ...live,
        // Only the new, explicit pre-dispatch marker proves no send was possible.
        // Legacy claims without it may have reached the provider.
        status:
          live.awaitingDispatch === true ? "FAILED" : "VERIFICATION_REQUIRED",
        awaitingDispatch: null,
        message:
          live.awaitingDispatch === true
            ? "Yêu cầu hết hạn trước khi gửi. Có thể thử lại."
            : "Yêu cầu hoàn tiền trước bị gián đoạn — cần đối soát mã hoàn tiền trước khi thử lại",
        version: Number(live.version || 1) + 1,
        updatedAt: now,
      };
      delete next.claimToken;
      const nextLate = syncLatePaymentWithRefund(
        latest.data.latePayment,
        next,
        now,
      );
      try {
        await request(
          path(id),
          {
            ...latest.data,
            refund: next,
            ...(nextLate ? { latePayment: nextLate } : {}),
          },
          latest.tag,
        );
        await mirrorOrderRefundCas(id, next);
        if (nextLate) await mirrorLatePaymentCas(id, nextLate);
        return next;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    return staleRecord;
  }

  function resolveRefundEligibility(order, payment) {
    check(payment, "NOT_FOUND");
    if (order) {
      check(
        order.paymentMethod === "ZALOPAY" &&
          order.paymentStatus === "PAID" &&
          ["CANCELLED", "REJECTED", "DELIVERY_FAILED"].includes(order.status),
        "INVALID_REFUND_STATE",
      );
      check(
        payment.state === "PAID" && payment.reference,
        "INVALID_REFUND_STATE",
      );
      return Number(order.totalAmount);
    }
    // Compensation refund for a late verified PAID transaction after customer cancellation
    // (Orders/{id} intentionally does NOT exist).
    check(
      payment.state === "CANCELLED" &&
        payment.latePayment &&
        payment.reference &&
        Number.isSafeInteger(payment.order?.totalAmount) &&
        payment.order.totalAmount > 0,
      "NOT_FOUND",
    );
    return Number(payment.order.totalAmount);
  }

  async function handleRefund(action, adminUid, input) {
    const id = input.orderId;
    check(isValidUuidV4(id));
    const [order, initialMirror] = await Promise.all([
      read("Orders/" + id),
      read(refundPath(id)),
    ]);

    if (action === "query-refund") {
      const latestPayment = await request(path(id));
      const payment = latestPayment.data;
      resolveRefundEligibility(order, payment);
      const cur = payment.refund || initialMirror;
      check(cur, "NO_REFUND_REQUEST");
      if (cur.status === "REFUNDED") {
        await mirrorOrderRefundCas(id, cur);
        return toPublicRefundRecord(cur);
      }
      // P1-01: Protect active REQUESTING lease on /query-refund identically to /refund.
      if (cur.status === "REQUESTING") {
        const ageMs = Date.now() - Number(cur.updatedAt || 0);
        if (ageMs < requestingLeaseMs) {
          await mirrorOrderRefundCas(id, cur);
          return toPublicRefundRecord(cur);
        }
        const recovered = await markStaleRequestingVerificationRequiredCas(
          id,
          cur,
        );
        if (!recovered) throw Error("NO_REFUND_REQUEST");
        if (
          recovered.status === "FAILED" ||
          recovered.status === "REFUNDED" ||
          recovered.status === "REQUESTING"
        ) {
          await mirrorOrderRefundCas(id, recovered);
          return toPublicRefundRecord(recovered);
        }
        return await reconcileExistingRefund(id, recovered);
      }
      return await reconcileExistingRefund(id, cur);
    }

    const reason =
      typeof input.reason === "string" ? input.reason.trim().slice(0, 200) : "";

    // Atomic ETag CAS claim on SandboxPayments/{orderId} BEFORE calling provider.refund.
    let claimed = null;
    let claimedPayment = null;
    for (let attempt = 0; attempt < CAS_MAX_ATTEMPTS; attempt++) {
      const latest = await request(path(id));
      const payment = latest.data;
      const refundAmountVnd = resolveRefundEligibility(order, payment);
      const cur =
        payment.refund ||
        (initialMirror?.status === "REFUNDED" ? initialMirror : null);

      if (cur?.status === "REFUNDED") {
        await mirrorOrderRefundCas(id, cur);
        return toPublicRefundRecord(cur);
      }
      if (cur?.status === "PROCESSING") {
        if (typeof provider.queryRefund === "function" && cur.mRefundId) {
          return await reconcileExistingRefund(id, cur);
        }
        await mirrorOrderRefundCas(id, cur);
        return toPublicRefundRecord(cur);
      }
      if (cur?.status === "REQUESTING") {
        const ageMs = Date.now() - Number(cur.updatedAt || 0);
        if (ageMs < requestingLeaseMs) {
          // Another worker holds the active claim: NEVER trigger a second provider call.
          await mirrorOrderRefundCas(id, cur);
          return toPublicRefundRecord(cur);
        }
        const recovered = await markStaleRequestingVerificationRequiredCas(
          id,
          cur,
        );
        if (recovered?.status === "VERIFICATION_REQUIRED") {
          if (
            typeof provider.queryRefund === "function" &&
            recovered.mRefundId
          ) {
            try {
              return await reconcileExistingRefund(id, recovered);
            } catch {
              return toPublicRefundRecord(recovered);
            }
          }
          return toPublicRefundRecord(recovered);
        }
        continue;
      }
      if (
        cur?.status === "VERIFICATION_REQUIRED" ||
        (cur?.status === "FAILED" && cur.subReturnCode === -101)
      ) {
        // Uncertain prior attempt MUST be verified via queryRefund; NEVER blindly
        // generate a second m_refund_id.
        if (typeof provider.queryRefund === "function" && cur.mRefundId) {
          try {
            return await reconcileExistingRefund(id, cur);
          } catch {
            await mirrorOrderRefundCas(id, cur);
            return toPublicRefundRecord(cur);
          }
        }
        await mirrorOrderRefundCas(id, cur);
        return toPublicRefundRecord(cur);
      }

      // Only `cur == null` or deterministic `cur.status === "FAILED"` may claim a new attempt.
      check(!cur || cur.status === "FAILED", "INVALID_REFUND_STATE");
      check(typeof provider.refund === "function", "REFUND_UNSUPPORTED");
      const now = Date.now();
      const nextAttempt = Number(cur?.attempt || 0) + 1;
      const nextVersion = Number(cur?.version || 0) + 1;
      const mRefundId = refundTransactionId(provider.appId || "0", now);
      const claimToken = randomUUID();
      const pendingClaim = {
        orderId: id,
        status: "REQUESTING",
        attempt: nextAttempt,
        version: nextVersion,
        amountVnd: refundAmountVnd,
        mRefundId,
        refundId: "",
        reason,
        returnCode: 0,
        subReturnCode: 0,
        message: "Đang gửi yêu cầu hoàn tiền tới ZaloPay",
        requestedByUid: adminUid,
        requestedAt: cur?.requestedAt || now,
        updatedAt: now,
        claimToken,
        awaitingDispatch: true,
      };
      const nextLate = syncLatePaymentWithRefund(
        payment.latePayment,
        pendingClaim,
        now,
      );
      try {
        await request(
          path(id),
          {
            ...payment,
            refund: pendingClaim,
            ...(nextLate ? { latePayment: nextLate } : {}),
          },
          latest.tag,
        );
        claimed = pendingClaim;
        claimedPayment = payment;
        if (nextLate) await mirrorLatePaymentCas(id, nextLate);
        break;
      } catch (e) {
        if (e.message !== "RETRY" || attempt === CAS_MAX_ATTEMPTS - 1) throw e;
      }
    }
    check(claimed && claimedPayment, "RETRY");

    await mirrorOrderRefundCas(id, claimed);

    // Dispatch competes with lease recovery on the same ETag. After this CAS
    // a crash is indistinguishable from a lost response, so never resend blindly.
    const latest = await request(path(id));
    const active = latest.data?.refund;
    check(active, "INVALID_REFUND_STATE");
    if (
      active.status !== "REQUESTING" ||
      active.awaitingDispatch !== true ||
      active.claimToken !== claimed.claimToken ||
      active.attempt !== claimed.attempt ||
      active.version !== claimed.version ||
      active.mRefundId !== claimed.mRefundId
    ) {
      return toPublicRefundRecord(active);
    }
    if (Date.now() - active.updatedAt >= requestingLeaseMs) {
      return toPublicRefundRecord(
        await markStaleRequestingVerificationRequiredCas(id, active),
      );
    }
    const sending = {
      ...active,
      awaitingDispatch: null,
      updatedAt: Date.now(),
    };
    await request(path(id), { ...latest.data, refund: sending }, latest.tag);
    if (Date.now() - sending.updatedAt >= requestingLeaseMs) {
      return toPublicRefundRecord(
        await markStaleRequestingVerificationRequiredCas(id, sending),
      );
    }
    try {
      const r = await provider.refund(
        claimedPayment,
        reason,
        sending.updatedAt,
        claimed.mRefundId,
      );
      check(
        r && VALID_PROVIDER_REFUND_STATUSES.has(r.status),
        "UNCERTAIN_REFUND_RESPONSE",
      );
      return await commitClaimedRefundCas(id, claimed, {
        // Even if an adapter reports final success, only a query can confirm it.
        status: r.status === "REFUNDED" ? "PROCESSING" : r.status,
        mRefundId: claimed.mRefundId,
        refundId: r.refundId || "",
        returnCode: Number(r.returnCode ?? 0),
        subReturnCode: Number(r.subReturnCode ?? 0),
        message: String(r.message || ""),
      });
    } catch (err) {
      if (err?.deterministic === true) {
        const httpCode = Number(err.httpStatus || 0);
        return await commitClaimedRefundCas(id, claimed, {
          status: "FAILED",
          mRefundId: claimed.mRefundId,
          refundId: "",
          returnCode: 0,
          subReturnCode: httpCode,
          message: httpCode
            ? "ZaloPay Sandbox từ chối yêu cầu hoàn tiền (HTTP " +
              httpCode +
              ")"
            : String(err.message || "GATEWAY"),
        });
      }
      const uncertainRecord = await commitClaimedRefundCas(id, claimed, {
        status: "VERIFICATION_REQUIRED",
        mRefundId: claimed.mRefundId,
        refundId: "",
        returnCode: 0,
        subReturnCode: Number(err?.httpStatus || 0),
        message:
          "Chưa nhận được phản hồi hoàn tiền từ ZaloPay — cần đối soát mã hoàn tiền trước khi thử lại",
      });
      if (err && typeof err === "object") {
        err.refundRecord = uncertainRecord;
      }
      throw err;
    }
  }

  async function handleLateCallbackAfterCancel(a, event) {
    const id = a.order.orderId;
    if (a.latePayment?.reference) {
      if (
        event.zp_trans_id &&
        String(event.zp_trans_id) !== String(a.latePayment.reference)
      ) {
        throw Error("MISMATCH");
      }
      await mirrorLatePaymentCas(id, a.latePayment);
      return {
        state: "CANCELLED",
        latePayment: toLatePaymentRecord(a.latePayment),
        latePaymentRecorded: true,
      };
    }
    const result = await provider.query(a);
    check(result?.paid === true && result.reference, "UNVERIFIED");
    if (
      event.zp_trans_id &&
      String(event.zp_trans_id) !== String(result.reference)
    ) {
      throw Error("MISMATCH");
    }
    return await recordLatePaidAfterCancelCas(
      id,
      a.tx,
      result,
      "LATE_PAID_AFTER_CANCEL",
    );
  }

  // Persist only validated identifiers, never the raw callback. This marker is
  // not proof of payment. Only a successful provider query can settle it.
  async function rememberConfirmation(id, event) {
    const reference = String(event.zp_trans_id ?? "");
    for (let i = 0; i < CAS_MAX_ATTEMPTS; i++) {
      const { data: a, tag } = await request(path(id));
      check(
        a?.tx === event.app_trans_id && a.order.totalAmount === event.amount,
      );
      if (
        a.pendingConfirmation?.reference &&
        a.pendingConfirmation.reference !== reference
      )
        throw Error("MISMATCH");
      if (a.state === "PAID" || a.latePayment || a.pendingConfirmation)
        return a;
      const next = {
        ...a,
        pendingConfirmation: {
          reference,
          receivedAt: Date.now(),
          retries: 0,
          nextAt: 0,
        },
      };
      try {
        await request(path(id), next, tag);
        return next;
      } catch (e) {
        if (e.message !== "RETRY") throw e;
      }
    }
    throw Error("RETRY");
  }

  async function confirmPayment(a) {
    if (a.state === "CANCELLED") {
      const handled = await handleLateCallbackAfterCancel(a, {
        zp_trans_id: a.pendingConfirmation.reference,
      });
      check(handled.latePaymentRecorded === true || handled.state === "PAID");
      return;
    }
    const settled = await settle(a, { allowQueryFromTerminal: true });
    check(settled.state === "PAID" || settled.latePaymentRecorded === true);
  }

  async function callback(body) {
    const event = provider.verify(body);
    const id = await read("SandboxTransactions/" + event.app_trans_id);
    check(id);
    const a = await rememberConfirmation(id, event);
    if (a.latePayment) return handleLateCallbackAfterCancel(a, event);
    return confirmPayment(a);
  }

  async function retryConfirmation(id) {
    const { data: a, tag } = await request(path(id));
    const pending = a?.pendingConfirmation;
    if (!pending || pending.nextAt > Date.now()) return;
    // Reserve a retry before issuing the query so restarts and other workers
    // respect the same backoff. Never overwrite a concurrent cancel or success.
    const delay = Math.min(900000, 30000 * 2 ** pending.retries);
    const next = {
      ...a,
      pendingConfirmation: {
        ...pending,
        retries: pending.retries + 1,
        nextAt: Date.now() + delay,
      },
    };
    await request(path(id), next, tag);
    await confirmPayment(next);
  }

  return {
    handle,
    handleRefund,
    callback,
    async reconcile() {
      const [attempts, publicRefunds, publicLatePayments] = await Promise.all([
        read("SandboxPayments"),
        read("OrderRefunds"),
        read("SandboxLatePayments"),
      ]);
      for (const [key, a] of Object.entries(attempts || {})) {
        if (!a || typeof a !== "object") continue;
        const orderId =
          a.order?.orderId ||
          a.refund?.orderId ||
          a.latePayment?.orderId ||
          key;
        if (a.pendingConfirmation) {
          try {
            await retryConfirmation(orderId);
          } catch {
            /* Retry after the persisted deadline. */
          }
          continue;
        }
        if (ACTIVE_PAYMENT_STATES.has(a.state)) {
          try {
            await settle(a);
          } catch {
            /* Leave pending until another authenticated query succeeds. */
          }
          continue;
        }
        // P2-02: Heal missing/stale SandboxLatePayments mirror without redundant writes.
        if (a.latePayment) {
          const existingLate = publicLatePayments?.[orderId] ?? null;
          if (
            shouldLatePaymentMirrorOverwrite(
              existingLate,
              toLatePaymentRecord(a.latePayment),
            )
          ) {
            try {
              await mirrorLatePaymentCas(orderId, a.latePayment);
            } catch {
              /* Retry on next reconcile cycle. */
            }
          }
        }
        const canHaveRefund =
          a.state === "PAID" ||
          (a.state === "CANCELLED" && Boolean(a.latePayment));
        if (canHaveRefund && a.refund) {
          // P2-01: Heal missing/stale OrderRefunds mirror for ALL statuses (including REFUNDED
          // and FAILED) with zero redundant writes when already up-to-date.
          const existingMirror = publicRefunds?.[orderId] ?? null;
          if (
            shouldMirrorOverwrite(
              existingMirror,
              toPublicRefundRecord(a.refund),
            )
          ) {
            try {
              await mirrorOrderRefundCas(orderId, a.refund);
            } catch {
              /* Retry on next reconcile cycle. */
            }
          }
          if (
            a.refund.mRefundId &&
            typeof provider.queryRefund === "function"
          ) {
            const rStatus = a.refund.status;
            const isStaleRequesting =
              rStatus === "REQUESTING" &&
              Date.now() - Number(a.refund.updatedAt || 0) >= requestingLeaseMs;
            if (
              rStatus === "PROCESSING" ||
              rStatus === "VERIFICATION_REQUIRED" ||
              isStaleRequesting
            ) {
              try {
                const target = isStaleRequesting
                  ? await markStaleRequestingVerificationRequiredCas(
                      orderId,
                      a.refund,
                    )
                  : a.refund;
                if (
                  target &&
                  (target.status === "PROCESSING" ||
                    target.status === "VERIFICATION_REQUIRED")
                ) {
                  await reconcileExistingRefund(orderId, target);
                }
              } catch {
                /* Retry on next reconcile cycle. */
              }
            }
          }
        }
      }
    },
  };
}

export function server(provider, options = {}) {
  const api = service(provider, options);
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
        return reply(
          200,
          await api.handleRefund(req.url.slice(1), adminUid, input),
        );
      }
      const uid = await identity(token, false);
      reply(200, await api.handle(req.url.slice(1), uid, input));
    } catch (e) {
      if (cb) {
        return reply(200, { return_code: 0, return_message: "unverified" });
      }
      if (req.url === "/refund" || req.url === "/query-refund") {
        if (e?.refundRecord) {
          return reply(502, {
            ...e.refundRecord,
            code: "REFUND_VERIFICATION_REQUIRED",
          });
        }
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
