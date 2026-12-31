import {
  createHmac,
  randomBytes,
  randomUUID,
  timingSafeEqual,
} from "node:crypto";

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

// Official ZaloPay API v2 sub_return_code classification for /v2/refund and /v2/query_refund.
// -1 (REFUND_PENDING) and -16 (INSERT_REFUND_LOG_AR_FAIL) indicate pending/in-progress refunds.
// On /v2/query_refund, -401/-402 indicate a malformed/mis-signed query request rather than
// proof that the underlying refund failed, so they stay VERIFICATION_REQUIRED.
const IN_PROGRESS_REFUND_SUB_CODES = new Set([-1, -16]);
const TERMINAL_REFUND_CREATE_SUB_CODES = new Set([
  -2, -4, -13, -14, -32, -101, -401, -402,
]);
const TERMINAL_QUERY_REFUND_SUB_CODES = new Set([-2, -4, -13, -14, -32]);

export function classifyRefundResponse(r, mode = "refund") {
  const isPlainObject =
    r !== null && typeof r === "object" && !Array.isArray(r);
  if (!isPlainObject || !Number.isInteger(r.return_code)) {
    return {
      status: "VERIFICATION_REQUIRED",
      uncertain: true,
      refundId: "",
      returnCode: 0,
      subReturnCode: 0,
      notFound: false,
      message: "Phản hồi hoàn tiền không hợp lệ từ ZaloPay — cần đối soát lại",
    };
  }
  const rc = r.return_code;
  const rawSub = r.sub_return_code;
  const hasIntSub = Number.isInteger(rawSub);
  const subReturnCode = hasIntSub ? rawSub : 0;
  const rawRefundId =
    r.refund_id === undefined || r.refund_id === null
      ? ""
      : String(r.refund_id).trim();
  const refundId = rawRefundId && rawRefundId !== "0" ? rawRefundId : "";
  const message = String(r.sub_return_message || r.return_message || "");

  if (rc === 1) {
    return {
      // /refund acknowledges receipt only. Finality belongs to /query_refund.
      status: mode === "query_refund" ? "REFUNDED" : "PROCESSING",
      uncertain: false,
      refundId,
      returnCode: 1,
      subReturnCode: hasIntSub ? rawSub : 1,
      notFound: false,
      message,
    };
  }
  if (rc === 3) {
    return {
      status: "PROCESSING",
      uncertain: false,
      refundId,
      returnCode: 3,
      subReturnCode,
      notFound: false,
      message,
    };
  }
  if (rc === 2) {
    if (!hasIntSub) {
      return {
        status: "VERIFICATION_REQUIRED",
        uncertain: true,
        refundId,
        returnCode: 2,
        subReturnCode: 0,
        notFound: false,
        message:
          message || "Thiếu mã chi tiết sub_return_code — cần đối soát lại",
      };
    }
    if (IN_PROGRESS_REFUND_SUB_CODES.has(rawSub)) {
      return {
        status: "PROCESSING",
        uncertain: false,
        refundId,
        returnCode: 2,
        subReturnCode: rawSub,
        notFound: false,
        message,
      };
    }
    const terminalSet =
      mode === "query_refund"
        ? TERMINAL_QUERY_REFUND_SUB_CODES
        : TERMINAL_REFUND_CREATE_SUB_CODES;
    if (mode === "query_refund" && rawSub === -101) {
      return {
        status: "VERIFICATION_REQUIRED",
        uncertain: true,
        notFound: true,
        refundId,
        returnCode: rc,
        subReturnCode,
        message,
      };
    }
    if (terminalSet.has(rawSub)) {
      return {
        status: "FAILED",
        uncertain: false,
        refundId,
        returnCode: 2,
        subReturnCode: rawSub,
        notFound: rawSub === -101,
        message,
      };
    }
    return {
      status: "VERIFICATION_REQUIRED",
      uncertain: true,
      refundId,
      returnCode: 2,
      subReturnCode: rawSub,
      notFound: false,
      message:
        message ||
        "Phản hồi hoàn tiền chưa xác định từ ZaloPay — cần đối soát lại",
    };
  }
  return {
    status: "VERIFICATION_REQUIRED",
    uncertain: true,
    refundId,
    returnCode: rc,
    subReturnCode,
    notFound: false,
    message:
      message || "Mã return_code hoàn tiền không xác định — cần đối soát lại",
  };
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
    if (!res.ok) {
      const err = new Error("GATEWAY");
      err.httpStatus = res.status;
      // 4xx (such as Sandbox App ID 2554 HTTP 403 ACL) deterministically rejects
      // before executing a refund, EXCEPT 408 (Request Timeout) and 429 (Rate Limit),
      // which remain uncertain alongside 5xx and network faults.
      err.deterministic =
        res.status >= 400 &&
        res.status < 500 &&
        res.status !== 408 &&
        res.status !== 429;
      throw err;
    }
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
          /^\d{6}_[a-f0-9]{32}$/.test(event.app_trans_id) &&
          typeof event.zp_trans_id === "string" &&
          /^[1-9]\d*$/.test(event.zp_trans_id),
      );
      return event;
    },
    async refund(
      a,
      reason = "",
      timestamp = Date.now(),
      presetMRefundId = null,
    ) {
      check(
        a?.reference && /^[1-9]\d*$/.test(String(a.reference)),
        "INVALID_REF",
      );
      const amount = a.order.totalAmount;
      check(Number.isSafeInteger(amount) && amount > 0, "INVALID_AMOUNT");
      const mRefundId = presetMRefundId
        ? String(presetMRefundId)
        : refundTransactionId(id, timestamp);
      check(
        /^\d{6}_\d+_[a-zA-Z0-9_-]{4,40}$/.test(mRefundId),
        "INVALID_REFUND_ID",
      );
      // Limit the signed value including the prefix. Never split a surrogate pair.
      const description = Array.from(
        "FoodApp Refund " + (reason || a.order.orderId),
      )
        .slice(0, 100)
        .join("");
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
      const classified = classifyRefundResponse(r, "refund");
      return {
        ...classified,
        mRefundId,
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
      const classified = classifyRefundResponse(r, "query_refund");
      return {
        ...classified,
        mRefundId,
      };
    },
  };
}
