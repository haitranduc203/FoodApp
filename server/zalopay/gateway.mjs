import { createHmac, randomBytes, randomUUID, timingSafeEqual } from "node:crypto";

export function check(ok, code = "INVALID") {
  if (!ok) throw new Error(code);
}

const mac = (key, input) =>
  createHmac("sha256", key).update(input).digest("hex");

function vietnamDatePrefix(time) {
  return new Date(time + 7 * 3600000)
    .toISOString()
    .slice(2, 10)
    .replaceAll("-", "");
}

export function transactionId(time) {
  return vietnamDatePrefix(time) + "_" + randomUUID().replaceAll("-", "");
}

export function refundTransactionId(appId, time) {
  return (
    vietnamDatePrefix(time) +
    "_" +
    String(appId) +
    "_" +
    randomBytes(6).toString("hex")
  );
}

function validateZaloPayHttpsUrl(rawUrl, required = true) {
  if (!rawUrl || typeof rawUrl !== "string") {
    check(!required, "GATEWAY");
    return null;
  }
  const url = new URL(rawUrl);
  check(
    url.protocol === "https:" &&
      url.hostname.endsWith(".zalopay.vn") &&
      !url.username &&
      !url.password,
    "GATEWAY",
  );
  return url.href;
}

export function gateway(env, send = fetch) {
  const {
    ZLP_APP_ID: id,
    ZLP_KEY1: key,
    ZLP_KEY2: key2,
    ZLP_CALLBACK_URL: callback,
    ZLP_REDIRECT_URL: redirectUrl,
    ZLP_EXPIRE_SECONDS: rawExpireSeconds,
  } = env;
  check(
    /^\d+$/.test(id) && key && key2,
    "Missing ZLP_APP_ID, ZLP_KEY1 or ZLP_KEY2",
  );
  if (callback) check(new URL(callback).protocol === "https:");
  const resolvedRedirectUrl =
    redirectUrl && typeof redirectUrl === "string" && redirectUrl.trim()
      ? redirectUrl.trim()
      : "foodapp://zalopay/return";
  const parsedExpire = Number(rawExpireSeconds || 900);
  const expireDurationSeconds =
    Number.isInteger(parsedExpire) && parsedExpire >= 60 && parsedExpire <= 900
      ? parsedExpire
      : 900;

  async function post(action, body) {
    const res = await send("https://sb-openapi.zalopay.vn/v2/" + action, {
      method: "POST",
      body: new URLSearchParams(body),
      signal: AbortSignal.timeout(10000),
      redirect: "error",
    });
    check(res.ok, "GATEWAY");
    return JSON.parse(await res.text(), (k, v, ctx) =>
      (k === "zp_trans_id" || k === "refund_id") && typeof v === "number"
        ? ctx.source
        : v,
    );
  }

  return {
    appId: id,
    expireDurationSeconds,
    async create(a) {
      const embedPayload = {
        preferred_payment_method: [],
        redirecturl: resolvedRedirectUrl,
      };
      const body = {
        app_id: id,
        app_trans_id: a.tx,
        app_user: a.tx,
        amount: a.order.totalAmount,
        app_time: a.time,
        embed_data: JSON.stringify(embedPayload),
        item: "[]",
        bank_code: "",
        expire_duration_seconds: expireDurationSeconds,
        description: "FoodApp Sandbox " + a.tx,
      };
      if (callback) body.callback_url = callback;
      body.mac = mac(
        key,
        [
          id,
          a.tx,
          body.app_user,
          body.amount,
          a.time,
          body.embed_data,
          body.item,
        ].join("|"),
      );
      const result = await post("create", body);
      // Explicitly rejected before any payment link was issued.
      if (result.return_code === 2) return null;
      check(result.return_code === 1, "GATEWAY");
      const url = validateZaloPayHttpsUrl(result.order_url, true);
      const cashierUrl = validateZaloPayHttpsUrl(
        result.cashier_order_url,
        false,
      );
      const zpTransToken =
        typeof result.zp_trans_token === "string" &&
        result.zp_trans_token.trim().length > 0
          ? result.zp_trans_token.trim()
          : null;
      return {
        url,
        cashierUrl,
        zpTransToken,
        expiresAt: a.time + expireDurationSeconds * 1000,
      };
    },
    async query(a) {
      const r = await post("query", {
        app_id: id,
        app_trans_id: a.tx,
        mac: mac(key, [id, a.tx, key].join("|")),
      });
      if (r.return_code === 1) {
        check(
          r.amount === a.order.totalAmount && /^[1-9]\d*$/.test(r.zp_trans_id),
          "MISMATCH",
        );
        return {
          paid: true,
          expired: false,
          failed: false,
          reference: String(r.zp_trans_id),
        };
      }
      const expiresAt = a.expiresAt || a.time + expireDurationSeconds * 1000;
      const pastExpiry = Date.now() > expiresAt;
      const pastGraceWindow = Date.now() > expiresAt + 5 * 60000;
      const hasZeroZpRef = !r.zp_trans_id || String(r.zp_trans_id) === "0";
      // Real ZaloPay Sandbox returns `return_code: 2, sub_return_code: -54, zp_trans_id: 0`
      // with `is_processing: true` after payment timeout; treat `-54` as terminal expired
      // once past `expiresAt` (or immediately when `is_processing === false`).
      const expired =
        r.return_code === 2 &&
        r.sub_return_code === -54 &&
        hasZeroZpRef &&
        (r.is_processing === false || pastExpiry);
      const failed =
        expired ||
        (r.return_code === 2 &&
          r.is_processing === false &&
          pastGraceWindow &&
          a.state === "CREATING" &&
          r.sub_return_code === -101);
      return {
        paid: false,
        expired,
        failed,
        returnCode: r.return_code,
        subReturnCode: r.sub_return_code,
        message: r.sub_return_message || r.return_message || "",
      };
    },
    verify({ data, mac: signature }) {
      check(
        typeof data === "string" &&
          typeof signature === "string" &&
          /^[a-f0-9]{64}$/.test(signature) &&
          timingSafeEqual(Buffer.from(signature), Buffer.from(mac(key2, data))),
      );
      const event = JSON.parse(data, (k, v, ctx) =>
        k === "zp_trans_id" && typeof v === "number" ? ctx.source : v,
      );
      check(
        String(event.app_id) === id &&
          /^\d{6}_[a-f0-9]{32}$/.test(event.app_trans_id),
      );
      return event;
    },
    async refund(a, reason = "", timestamp = Date.now()) {
      check(
        a?.reference && /^[1-9]\d*$/.test(String(a.reference)),
        "INVALID_REF",
      );
      const amount = a.order.totalAmount;
      check(Number.isSafeInteger(amount) && amount > 0, "INVALID_AMOUNT");
      const mRefundId = refundTransactionId(id, timestamp);
      const description =
        ("FoodApp Refund " + (reason || a.order.orderId)).slice(0, 256);
      const r = await post("refund", {
        app_id: id,
        m_refund_id: mRefundId,
        zp_trans_id: String(a.reference),
        amount,
        timestamp,
        description,
        mac: mac(
          key,
          [id, String(a.reference), amount, description, timestamp].join("|"),
        ),
      });
      const status =
        r.return_code === 1
          ? "REFUNDED"
          : r.return_code === 3
            ? "PROCESSING"
            : "FAILED";
      return {
        status,
        mRefundId,
        refundId: r.refund_id ? String(r.refund_id) : "",
        returnCode: Number(r.return_code ?? 2),
        subReturnCode: Number(r.sub_return_code ?? 0),
        message: String(r.sub_return_message || r.return_message || ""),
      };
    },
    async queryRefund(mRefundId, timestamp = Date.now()) {
      check(
        typeof mRefundId === "string" &&
          /^\d{6}_\d+_[a-zA-Z0-9_-]{4,40}$/.test(mRefundId),
        "INVALID_REFUND_ID",
      );
      const r = await post("query_refund", {
        app_id: id,
        m_refund_id: mRefundId,
        timestamp,
        mac: mac(key, [id, mRefundId, timestamp].join("|")),
      });
      const status =
        r.return_code === 1
          ? "REFUNDED"
          : r.return_code === 3
            ? "PROCESSING"
            : "FAILED";
      return {
        status,
        mRefundId,
        refundId: r.refund_id ? String(r.refund_id) : "",
        returnCode: Number(r.return_code ?? 2),
        subReturnCode: Number(r.sub_return_code ?? 0),
        message: String(r.sub_return_message || r.return_message || ""),
      };
    },
  };
}
