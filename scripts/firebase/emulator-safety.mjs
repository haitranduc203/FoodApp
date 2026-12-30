import fs from "node:fs";
import path from "node:path";
import { DEFAULT_PROJECT_ROOT } from "./validate-seed.mjs";

export const DEFAULT_EMULATOR_URL = "http://127.0.0.1:9000";
export const DEFAULT_PROJECT_ID = "demo-uilovefoodapp";
export const DEFAULT_NAMESPACE = "demo-uilovefoodapp-default-rtdb";
export const DEFAULT_TEST_NAMESPACE = "demo-uilovefoodapp-test-default-rtdb";
export const TEST_NAMESPACE_PREFIX = "demo-uilovefoodapp-test-";
export const DEFAULT_RULES_PATH = path.join(
  DEFAULT_PROJECT_ROOT,
  "database.rules.json",
);
export const IMPORT_NODES = ["Category", "Foods", "StoreSettings"];
export const DEFAULT_REQUEST_TIMEOUT_MS = 5000;

export const ALLOWED_LOOPBACK_HOSTS = new Set([
  "127.0.0.1",
  "localhost",
  "::1",
  "[::1]",
]);
const FORBIDDEN_HOST_PATTERNS = [
  /\.firebaseio\.com$/i,
  /\.firebasedatabase\.app$/i,
  /googleapis\.com$/i,
];
const DEMO_NAMESPACE_REGEX = /^demo-[a-z0-9]+(?:-[a-z0-9]+)*$/;
const TEST_NAMESPACE_REGEX =
  /^demo-uilovefoodapp-test-[a-z0-9]+(?:-[a-z0-9]+)*$/;

/**
 * Explicit Phase 1–5 write/read policy allowlists for Firebase RTDB Security Rules.
 * - Menu/store nodes: public read, ADMIN-only write.
 * - Self-owned user nodes (`Roles/$uid` read-only self; `Users/$uid` & `Addresses/$uid` read/write self).
 * - `Roles` (and all descendants) NEVER allow client writes.
 */
export const AUTHORIZED_ADMIN_WRITE_EXPRESSIONS = new Set([
  "auth != null && root.child('Roles').child(auth.uid).val() === 'ADMIN'",
  'auth != null && root.child("Roles").child(auth.uid).val() === "ADMIN"',
  "auth != null && root.child('Roles').child(auth.uid).val() === 'ADMIN' && newData.exists()",
  'auth != null && root.child("Roles").child(auth.uid).val() === "ADMIN" && newData.exists()',
]);

export const AUTHORIZED_SELF_UID_EXPRESSIONS = new Set([
  "auth != null && auth.uid === $uid",
  "auth != null && $uid === auth.uid",
]);

export const AUTHORIZED_ORDERS_QUERY_READ_EXPRESSIONS = new Set([
  "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || (query.orderByChild === 'userId' && query.equalTo === auth.uid))",
]);

export const AUTHORIZED_ORDER_ITEM_READ_EXPRESSIONS = new Set([
  "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || !data.exists() || data.child('userId').val() === auth.uid)",
]);

export const AUTHORIZED_ORDER_REFUND_READ_EXPRESSIONS = new Set([
  "auth != null && (root.child('Roles').child(auth.uid).val() === 'ADMIN' || (root.child('Orders').child($orderId).exists() && root.child('Orders').child($orderId).child('userId').val() === auth.uid))",
]);

export const AUTHORIZED_ORDER_ITEM_WRITE_EXPRESSIONS = new Set([
  "auth != null && !data.exists() && newData.exists() && newData.child('userId').val() === auth.uid && root.child('Roles').child(auth.uid).val() !== 'ADMIN' && !root.child('OrderCancellations').child(auth.uid).child($orderId).exists() && !newData.parent().parent().child('OrderCancellations').child(auth.uid).child($orderId).exists()",
]);

export const AUTHORIZED_ORDER_CANCELLATION_WRITE_EXPRESSIONS = new Set([
  "auth != null && auth.uid === $uid && !data.exists() && newData.exists() && !root.child('Orders').child($orderId).exists() && !newData.parent().parent().parent().child('Orders').child($orderId).exists() && root.child('Roles').child(auth.uid).val() !== 'ADMIN'",
]);

export const AUTHORIZED_ORDER_STATUS_WRITE_EXPRESSIONS = new Set([
  "auth != null && data.exists() && newData.exists() && ((data.parent().child('userId').val() === auth.uid && root.child('Roles').child(auth.uid).val() !== 'ADMIN' && data.val() === 'PENDING' && newData.val() === 'CANCELLED' && !data.parent().child('statusHistory').hasChild('evt_cancelled') && newData.parent().child('statusHistory').hasChild('evt_cancelled')) || (root.child('Roles').child(auth.uid).val() === 'ADMIN' && ((data.val() === 'PENDING' && newData.val() === 'CONFIRMED' && !data.parent().child('statusHistory').hasChild('evt_confirmed') && newData.parent().child('statusHistory').hasChild('evt_confirmed')) || (data.val() === 'PENDING' && newData.val() === 'REJECTED' && !data.parent().child('statusHistory').hasChild('evt_rejected') && newData.parent().child('statusHistory').hasChild('evt_rejected')) || (data.val() === 'CONFIRMED' && newData.val() === 'PREPARING' && !data.parent().child('statusHistory').hasChild('evt_preparing') && newData.parent().child('statusHistory').hasChild('evt_preparing')) || (data.val() === 'CONFIRMED' && newData.val() === 'CANCELLED' && !data.parent().child('statusHistory').hasChild('evt_cancelled') && newData.parent().child('statusHistory').hasChild('evt_cancelled')) || (data.val() === 'PREPARING' && newData.val() === 'DELIVERING' && !data.parent().child('statusHistory').hasChild('evt_delivering') && newData.parent().child('statusHistory').hasChild('evt_delivering')) || (data.val() === 'PREPARING' && newData.val() === 'CANCELLED' && !data.parent().child('statusHistory').hasChild('evt_cancelled') && newData.parent().child('statusHistory').hasChild('evt_cancelled')) || (data.val() === 'DELIVERING' && newData.val() === 'COMPLETED' && !data.parent().child('statusHistory').hasChild('evt_completed') && newData.parent().child('statusHistory').hasChild('evt_completed')) || (data.val() === 'DELIVERING' && newData.val() === 'DELIVERY_FAILED' && !data.parent().child('statusHistory').hasChild('evt_delivery_failed') && newData.parent().child('statusHistory').hasChild('evt_delivery_failed')))))",
]);

export const AUTHORIZED_ORDER_ADMIN_COMPLETION_FIELD_WRITE_EXPRESSIONS =
  new Set([
    "auth != null && data.parent().exists() && newData.exists() && root.child('Roles').child(auth.uid).val() === 'ADMIN' && data.parent().child('status').val() === 'DELIVERING' && newData.parent().child('status').val() === 'COMPLETED'",
  ]);

export const AUTHORIZED_ORDER_HISTORY_APPEND_WRITE_EXPRESSIONS = new Set([
  "auth != null && data.parent().parent().exists() && !data.exists() && newData.exists() && data.parent().parent().child('status').val() !== newData.parent().parent().child('status').val() && ((data.parent().parent().child('userId').val() === auth.uid && root.child('Roles').child(auth.uid).val() !== 'ADMIN' && data.parent().parent().child('status').val() === 'PENDING' && newData.parent().parent().child('status').val() === 'CANCELLED' && $eventId === 'evt_cancelled') || (root.child('Roles').child(auth.uid).val() === 'ADMIN' && ((newData.parent().parent().child('status').val() === 'CONFIRMED' && $eventId === 'evt_confirmed') || (newData.parent().parent().child('status').val() === 'REJECTED' && $eventId === 'evt_rejected') || (newData.parent().parent().child('status').val() === 'PREPARING' && $eventId === 'evt_preparing') || (newData.parent().parent().child('status').val() === 'DELIVERING' && $eventId === 'evt_delivering') || (newData.parent().parent().child('status').val() === 'COMPLETED' && $eventId === 'evt_completed') || (newData.parent().parent().child('status').val() === 'CANCELLED' && $eventId === 'evt_cancelled') || (newData.parent().parent().child('status').val() === 'DELIVERY_FAILED' && $eventId === 'evt_delivery_failed'))))",
]);

const ORDER_ADMIN_COMPLETION_WRITE_PATHS = new Set([
  "Orders/$orderId/paymentStatus",
  "Orders/$orderId/paidAt",
  "Orders/$orderId/completedAt",
]);

const ALLOWED_RULE_META_KEYS = new Set([
  ".read",
  ".write",
  ".validate",
  ".indexOn",
]);
const PUBLIC_READ_PATHS = new Set([
  "Category",
  "Foods",
  "StoreSettings",
  "PublicStats/BestSelling",
]);
const ADMIN_WRITE_ALLOWED_PATHS = new Set([
  "Category",
  "Foods",
  "StoreSettings",
  "PublicStats/BestSelling",
]);
const ADMIN_ITEM_WRITE_ALLOWED_PATHS = new Set([
  "Category/$categoryId",
  "Foods/$foodId",
]);
const SELF_READ_ALLOWED_PATHS = new Set([
  "Roles/$uid",
  "Users/$uid",
  "Addresses/$uid",
  "OrderCancellations/$uid",
  "NotificationReads/$uid",
  "Favorites/$uid",
]);
const SELF_WRITE_ALLOWED_PATHS = new Set([
  "Users/$uid",
  "Addresses/$uid",
  "NotificationReads/$uid",
  "Favorites/$uid",
]);

export class ImportError extends Error {
  constructor(code, message, details = undefined) {
    super(message);
    this.name = "ImportError";
    this.code = code;
    this.details = details;
  }
}

function isPlainObject(value) {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function normalizeRuleExpression(expr) {
  return expr.trim().replace(/\s+/g, " ");
}

function isAuthorizedAdminWriteRule(ruleValue) {
  if (ruleValue === false) return true;
  if (typeof ruleValue === "string") {
    return AUTHORIZED_ADMIN_WRITE_EXPRESSIONS.has(
      normalizeRuleExpression(ruleValue),
    );
  }
  return false;
}

function isAuthorizedSelfUidRule(ruleValue) {
  if (ruleValue === false) return true;
  if (typeof ruleValue === "string") {
    return AUTHORIZED_SELF_UID_EXPRESSIONS.has(
      normalizeRuleExpression(ruleValue),
    );
  }
  return false;
}

function isAuthorizedOrderRule(ruleValue, allowlist) {
  if (ruleValue === false) return true;
  if (typeof ruleValue === "string") {
    return allowlist.has(normalizeRuleExpression(ruleValue));
  }
  return false;
}

/**
 * Strictly enforces that an Emulator target uses plain local HTTP on a loopback host,
 * includes an explicit port, rejects production domains, and uses a valid `demo-*` namespace.
 */
export function assertSafeEmulatorTarget(rawUrl, namespace) {
  if (typeof rawUrl !== "string" || rawUrl.trim().length === 0) {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      "TargetGuard: Emulator URL must be a non-empty string.",
      {
        stage: "target_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `TargetGuard: Invalid URL "${rawUrl}".`,
      {
        stage: "target_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  if (parsed.protocol !== "http:") {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `TargetGuard REJECTED: Only plain local HTTP protocol ("http:") is allowed for Emulator import (received "${parsed.protocol}").`,
      {
        stage: "target_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  const host = parsed.hostname.toLowerCase();
  for (const forbidden of FORBIDDEN_HOST_PATTERNS) {
    if (forbidden.test(host)) {
      throw new ImportError(
        "TARGET_GUARD_ERROR",
        `TargetGuard REJECTED: Production Firebase domain "${host}" is strictly forbidden!`,
        {
          stage: "target_guard",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        },
      );
    }
  }

  if (!ALLOWED_LOOPBACK_HOSTS.has(host)) {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `TargetGuard REJECTED: Host "${host}" is not a local loopback address (allowed: 127.0.0.1, localhost, ::1).`,
      {
        stage: "target_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  if (!parsed.port) {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      "TargetGuard REJECTED: Explicit local Emulator port (e.g. 9000) is required.",
      {
        stage: "target_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  if (typeof namespace !== "string" || !DEMO_NAMESPACE_REGEX.test(namespace)) {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `TargetGuard REJECTED: Namespace "${namespace}" must match "${DEMO_NAMESPACE_REGEX}" (e.g. "${DEFAULT_NAMESPACE}").`,
      {
        stage: "target_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  return {
    origin: `${parsed.protocol}//${parsed.host}`,
    namespace,
  };
}

/**
 * Dedicated namespace guard for acceptance suites and automated test write helpers.
 * Strictly accepts ONLY isolated test namespaces matching `demo-uilovefoodapp-test-*`
 * and explicitly blocks the development namespace (`demo-uilovefoodapp-default-rtdb`),
 * other demo namespaces, production namespaces, empty/malformed values, and prefix spoofing.
 */
export function assertSafeTestNamespace(namespace) {
  if (typeof namespace !== "string" || namespace.trim().length === 0) {
    throw new ImportError(
      "TEST_NAMESPACE_GUARD_ERROR",
      "TestNamespaceGuard REJECTED: Test namespace must be a non-empty string.",
      {
        stage: "test_namespace_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }
  if (namespace === DEFAULT_NAMESPACE) {
    throw new ImportError(
      "TEST_NAMESPACE_GUARD_ERROR",
      `TestNamespaceGuard REJECTED: Development namespace "${DEFAULT_NAMESPACE}" is strictly forbidden for acceptance or automated tests. Use a "${TEST_NAMESPACE_PREFIX}*" namespace instead.`,
      {
        stage: "test_namespace_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }
  if (!TEST_NAMESPACE_REGEX.test(namespace)) {
    throw new ImportError(
      "TEST_NAMESPACE_GUARD_ERROR",
      `TestNamespaceGuard REJECTED: Namespace "${namespace}" is outside allowed isolated test scope "${TEST_NAMESPACE_PREFIX}*" (must match ${TEST_NAMESPACE_REGEX}).`,
      {
        stage: "test_namespace_guard",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }
  return namespace;
}

/**
 * Combined guard for test runners and acceptance suites: validates BOTH isolated test namespace
 * AND safe loopback HTTP Emulator URL before any filesystem or network I/O.
 */
export function assertSafeTestEmulatorTarget(rawUrl, namespace) {
  assertSafeTestNamespace(namespace);
  return assertSafeEmulatorTarget(rawUrl, namespace);
}

/**
 * Loopback-only HTTP fetch wrapper that re-validates the verified Emulator origin,
 * enforces timeout, and strictly blocks any HTTP 3xx redirect while preserving exact stage state.
 */
export async function safeEmulatorFetch(
  url,
  options = {},
  {
    expectedOrigin,
    fetchImpl = globalThis.fetch,
    timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
    stage = "unknown",
    seedWriteState = "not_attempted",
    rulesState = "not_attempted",
  } = {},
) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `SafeFetch REJECTED: Malformed request URL "${url}".`,
      {
        stage,
        seedWriteState,
        rulesState,
      },
    );
  }
  if (
    parsed.protocol !== "http:" ||
    !ALLOWED_LOOPBACK_HOSTS.has(parsed.hostname.toLowerCase())
  ) {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `SafeFetch REJECTED: Non-loopback or non-HTTP URL "${url}".`,
      {
        stage,
        seedWriteState,
        rulesState,
      },
    );
  }
  if (expectedOrigin && parsed.origin !== expectedOrigin) {
    throw new ImportError(
      "TARGET_GUARD_ERROR",
      `SafeFetch REJECTED: URL origin "${parsed.origin}" differs from verified Emulator origin "${expectedOrigin}".`,
      { stage, seedWriteState, rulesState },
    );
  }

  const fetchOptions = { ...options, redirect: "manual" };
  if (
    !fetchOptions.signal &&
    typeof timeoutMs === "number" &&
    timeoutMs > 0 &&
    typeof AbortSignal?.timeout === "function"
  ) {
    fetchOptions.signal = AbortSignal.timeout(timeoutMs);
  }

  const res = await fetchImpl(url, fetchOptions);
  if (res.status >= 300 && res.status < 400) {
    const location = res.headers?.get?.("location") ?? "(unknown)";
    const writeNote =
      seedWriteState === "committed_patch_succeeded"
        ? " Note: Atomic PATCH already succeeded; database data may already be updated and must be verified."
        : "";
    throw new ImportError(
      "REDIRECT_BLOCKED_ERROR",
      `SafeFetch REJECTED during "${stage}": HTTP redirect (${res.status} -> ${location}) is blocked.${writeNote}`,
      { stage, seedWriteState, rulesState, status: res.status, location },
    );
  }
  return res;
}

/**
 * Audits a parsed Firebase RTDB Security Rules document against the project's
 * strict Phase 1–3.1 default-deny + admin-only-write policy (no `eval()`).
 *
 * Policy enforced:
 *  - Root must explicitly set `.read: false` and `.write: false`.
 *  - Required menu/config nodes (`Category`, `Foods`, `StoreSettings`) must exist.
 *  - Only explicitly allowlisted public-read paths (`Category`, `Foods`, `StoreSettings`,
 *    `PublicStats/BestSelling`) may set `.read: true`. Any other node or `$wildcard`
 *    (including `Roles`, `Orders`, `Users`, `$other`) must NOT grant public or non-false `.read`.
 *  - `.write` on allowlisted admin-managed paths may ONLY be `false` or the exact
 *    authorized admin expression (`auth != null && root.child('Roles').child(auth.uid).val() === 'ADMIN'`).
 *    Boolean `true`, string `"true"`, parenthesized/spaced tautologies, logic expressions (`1 == 1`, `|| true`),
 *    and child/wildcard `.write` overrides anywhere in the tree are strictly rejected.
 *  - `Roles` (and any descendant under `Roles`) must NEVER permit client writes (`.write` must be `false` or omitted).
 */
export function validateRulesPolicy(parsed, sourceLabel = DEFAULT_RULES_PATH) {
  const fail = (reason) => {
    throw new ImportError(
      "RULES_ERROR",
      `Security Rules policy violation (${sourceLabel}): ${reason}`,
      {
        stage: "rules_validation",
        seedWriteState: "not_attempted",
        rulesState: "rejected_local_policy",
      },
    );
  };

  if (!isPlainObject(parsed)) {
    fail("Rules root document must be a JSON object.");
  }
  const rules = parsed.rules;
  if (!isPlainObject(rules)) {
    fail('Document must contain a top-level "rules" object.');
  }
  if (rules[".read"] !== false || rules[".write"] !== false) {
    fail(
      'Root "rules" must explicitly enforce default-deny (".read": false and ".write": false).',
    );
  }

  for (const requiredNode of IMPORT_NODES) {
    if (!isPlainObject(rules[requiredNode])) {
      fail(`Missing required node configuration for "${requiredNode}".`);
    }
  }

  const auditNode = (nodeObj, pathSegments) => {
    const nodePath = pathSegments.join("/");
    const isRoot = pathSegments.length === 0;
    const isUnderRoles = pathSegments[0] === "Roles";
    const hasWildcardInPath = pathSegments.some((seg) => seg.startsWith("$"));

    if (!isRoot) {
      // Audit .read
      if (".read" in nodeObj) {
        const readVal = nodeObj[".read"];
        const isPublicReadPath = PUBLIC_READ_PATHS.has(nodePath);
        const isSelfReadPath = SELF_READ_ALLOWED_PATHS.has(nodePath);
        if (isPublicReadPath) {
          if (readVal !== true && readVal !== false) {
            fail(
              `"${nodePath}" has unsupported ".read" value (${JSON.stringify(readVal)}); expected boolean true or false.`,
            );
          }
        } else if (isSelfReadPath) {
          if (!isAuthorizedSelfUidRule(readVal)) {
            fail(
              `Self-owned node "${nodePath}" has unsafe ".read" rule (${JSON.stringify(readVal)}). Only boolean false or "auth != null && auth.uid === $uid" is permitted.`,
            );
          }
        } else if (nodePath === "Orders") {
          if (
            !isAuthorizedOrderRule(
              readVal,
              AUTHORIZED_ORDERS_QUERY_READ_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "Orders" has unsafe ".read" rule (${JSON.stringify(readVal)}). Only query-scoped userId or ADMIN read is permitted.`,
            );
          }
        } else if (nodePath === "Orders/$orderId") {
          if (
            !isAuthorizedOrderRule(
              readVal,
              AUTHORIZED_ORDER_ITEM_READ_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "Orders/$orderId" has unsafe ".read" rule (${JSON.stringify(readVal)}). Only owner/ADMIN/non-existent lookup rule is permitted.`,
            );
          }
        } else if (nodePath === "OrderRefunds/$orderId") {
          if (
            !isAuthorizedOrderRule(
              readVal,
              AUTHORIZED_ORDER_REFUND_READ_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "OrderRefunds/$orderId" has unsafe ".read" rule (${JSON.stringify(readVal)}). Only order owner or ADMIN read is permitted.`,
            );
          }
        } else if (readVal !== false) {
          fail(
            `Node "${nodePath}" is not in the public-read allowlist and must not open ".read" (got ${JSON.stringify(readVal)}).`,
          );
        }
      }

      // Audit .write
      if (".write" in nodeObj) {
        const writeVal = nodeObj[".write"];
        if (isUnderRoles) {
          if (writeVal !== false) {
            fail(
              `Node "${nodePath}" under "Roles" must never allow client writes (got ${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (SELF_WRITE_ALLOWED_PATHS.has(nodePath)) {
          if (!isAuthorizedSelfUidRule(writeVal)) {
            fail(
              `Self-owned node "${nodePath}" has unsafe ".write" rule (${JSON.stringify(writeVal)}). Only boolean false or "auth != null && auth.uid === $uid" is permitted.`,
            );
          }
        } else if (nodePath === "Orders/$orderId") {
          if (
            !isAuthorizedOrderRule(
              writeVal,
              AUTHORIZED_ORDER_ITEM_WRITE_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "Orders/$orderId" has unsafe ".write" rule (${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (nodePath === "Orders/$orderId/status") {
          if (
            !isAuthorizedOrderRule(
              writeVal,
              AUTHORIZED_ORDER_STATUS_WRITE_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "Orders/$orderId/status" has unsafe ".write" rule (${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (ORDER_ADMIN_COMPLETION_WRITE_PATHS.has(nodePath)) {
          if (
            !isAuthorizedOrderRule(
              writeVal,
              AUTHORIZED_ORDER_ADMIN_COMPLETION_FIELD_WRITE_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "${nodePath}" has unsafe ".write" rule (${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (nodePath === "Orders/$orderId/statusHistory/$eventId") {
          if (
            !isAuthorizedOrderRule(
              writeVal,
              AUTHORIZED_ORDER_HISTORY_APPEND_WRITE_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "Orders/$orderId/statusHistory/$eventId" has unsafe ".write" rule (${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (nodePath === "OrderCancellations/$uid/$orderId") {
          if (
            !isAuthorizedOrderRule(
              writeVal,
              AUTHORIZED_ORDER_CANCELLATION_WRITE_EXPRESSIONS,
            )
          ) {
            fail(
              `Node "OrderCancellations/$uid/$orderId" has unsafe ".write" rule (${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (ADMIN_ITEM_WRITE_ALLOWED_PATHS.has(nodePath)) {
          if (!isAuthorizedAdminWriteRule(writeVal)) {
            fail(
              `Admin item node "${nodePath}" has unsafe or non-allowlisted ".write" rule (${JSON.stringify(writeVal)}). Only boolean false or the exact admin-role check is permitted.`,
            );
          }
        } else if (
          hasWildcardInPath ||
          !ADMIN_WRITE_ALLOWED_PATHS.has(nodePath)
        ) {
          if (writeVal !== false) {
            fail(
              `Child/wildcard or unauthorized node "${nodePath}" must not open ".write" (got ${JSON.stringify(writeVal)}).`,
            );
          }
        } else if (!isAuthorizedAdminWriteRule(writeVal)) {
          fail(
            `Node "${nodePath}" has unsafe or non-allowlisted ".write" rule (${JSON.stringify(writeVal)}). Only boolean false or the exact admin-role check is permitted.`,
          );
        }
      }
    }

    // Recursively inspect every child key (including $wildcards)
    for (const [key, val] of Object.entries(nodeObj)) {
      if (key.startsWith(".")) {
        if (!ALLOWED_RULE_META_KEYS.has(key)) {
          fail(
            `Unknown Firebase rule directive "${key}" at "${nodePath || "rules"}".`,
          );
        }
        continue;
      }

      if (!isPlainObject(val)) {
        fail(
          `Child entry "${nodePath ? `${nodePath}/${key}` : key}" must be a JSON object.`,
        );
      }

      if (key.startsWith("$")) {
        // Any $wildcard anywhere in the rules tree is recursively audited and blocked from opening read/write
        auditNode(val, [...pathSegments, key]);
        continue;
      }

      // Allow only known top-level / nested structure for Phase 1–3.1 or strict deny-only nodes
      auditNode(val, [...pathSegments, key]);
    }
  };

  auditNode(rules, []);

  // Ensure the 3 core seed nodes explicitly restrict writes (either false or authorized admin guard)
  for (const node of IMPORT_NODES) {
    const nodeRule = rules[node];
    if (
      !(".write" in nodeRule) ||
      !isAuthorizedAdminWriteRule(nodeRule[".write"])
    ) {
      fail(`Node "${node}" must explicitly declare a safe ".write" policy.`);
    }
  }
}

export function loadAndValidateRulesFile(rulesPath = DEFAULT_RULES_PATH) {
  if (!rulesPath || !fs.existsSync(rulesPath)) {
    throw new ImportError(
      "RULES_ERROR",
      `Security Rules file not found: "${rulesPath}". Import aborted before touching Emulator.`,
      {
        stage: "rules_validation",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }
  let rawText;
  try {
    rawText = fs.readFileSync(rulesPath, "utf8");
  } catch (err) {
    throw new ImportError(
      "RULES_ERROR",
      `Unable to read Security Rules file "${rulesPath}": ${err.message}`,
      {
        stage: "rules_validation",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }
  let parsed;
  try {
    parsed = JSON.parse(rawText);
  } catch (err) {
    throw new ImportError(
      "RULES_ERROR",
      `Invalid JSON syntax in Security Rules file "${rulesPath}": ${err.message}`,
      {
        stage: "rules_validation",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  validateRulesPolicy(parsed, rulesPath);
  return { rawText, parsed };
}

/**
 * Verifies that the target local HTTP endpoint is genuinely a Firebase Realtime Database Emulator
 * BEFORE any Security Rules PUT or seed data PATCH is issued.
 *
 * Uses read-only `GET /.inspect/databases.json` (which has zero namespace-creation side effects)
 * and verifies:
 *  1. HTTP status is strictly 200 (redirects blocked via safeEmulatorFetch).
 *  2. `Content-Type` media type is `application/json`.
 *  3. Response carries Firebase RTDB Emulator fingerprint header (`x-firebase-project-id` or `x-firebase-uuid`).
 *  4. Body parses as valid JSON and is an Array of `{ name: "<non-empty string>" }` objects
 *     (supports both freshly booted Emulator with default/empty list and populated Emulator).
 */
export async function verifyFirebaseEmulator(
  origin,
  projectId = DEFAULT_PROJECT_ID,
  { fetchImpl = globalThis.fetch, timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS } = {},
) {
  const probeUrl = `${origin}/.inspect/databases.json`;
  let res;
  try {
    res = await safeEmulatorFetch(
      probeUrl,
      {
        method: "GET",
        headers: {
          Authorization: "Bearer owner",
          Accept: "application/json",
        },
      },
      {
        expectedOrigin: origin,
        fetchImpl,
        timeoutMs,
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  } catch (err) {
    if (err instanceof ImportError) throw err;
    throw new ImportError(
      "CONNECTION_ERROR",
      `Cannot connect to Firebase RTDB Emulator at ${origin} (${err.message}). Start it first with: firebase emulators:start --only database --project ${projectId}`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  if (res.status !== 200) {
    throw new ImportError(
      "EMULATOR_VERIFICATION_ERROR",
      `Endpoint ${probeUrl} returned HTTP ${res.status} (expected HTTP 200 from Firebase RTDB Emulator).`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
        status: res.status,
      },
    );
  }

  const contentType = res.headers?.get?.("content-type") ?? "";
  if (!/^application\/json(?:\s*;|$)/i.test(contentType.trim())) {
    throw new ImportError(
      "EMULATOR_VERIFICATION_ERROR",
      `Endpoint ${probeUrl} returned non-JSON Content-Type "${contentType || "(missing)"}" — target is not a verified Firebase RTDB Emulator.`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
        contentType,
      },
    );
  }

  const firebaseProjectHeader = res.headers?.get?.("x-firebase-project-id");
  const firebaseUuidHeader = res.headers?.get?.("x-firebase-uuid");
  if (!firebaseProjectHeader && !firebaseUuidHeader) {
    throw new ImportError(
      "EMULATOR_VERIFICATION_ERROR",
      `Endpoint ${probeUrl} is missing Firebase RTDB Emulator headers ("x-firebase-project-id" / "x-firebase-uuid"). Refusing to send write requests.`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  let rawBody;
  try {
    rawBody = await res.text();
  } catch (err) {
    throw new ImportError(
      "CONNECTION_ERROR",
      `Connection interrupted while reading Emulator probe response from ${probeUrl}: ${err.message}`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  let parsed;
  try {
    parsed = JSON.parse(rawBody);
  } catch (err) {
    throw new ImportError(
      "EMULATOR_VERIFICATION_ERROR",
      `Endpoint ${probeUrl} returned malformed JSON (${err.message}) — cannot verify Firebase RTDB Emulator.`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  if (!Array.isArray(parsed)) {
    throw new ImportError(
      "EMULATOR_VERIFICATION_ERROR",
      `Endpoint ${probeUrl} returned unexpected JSON shape (expected Array of { name: string }, got ${parsed === null ? "null" : typeof parsed}).`,
      {
        stage: "emulator_probe",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      },
    );
  }

  const databases = [];
  for (let i = 0; i < parsed.length; i++) {
    const item = parsed[i];
    if (
      !isPlainObject(item) ||
      typeof item.name !== "string" ||
      item.name.trim().length === 0
    ) {
      throw new ImportError(
        "EMULATOR_VERIFICATION_ERROR",
        `Endpoint ${probeUrl} returned invalid database entry at index ${i} (expected object with non-empty string "name").`,
        {
          stage: "emulator_probe",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        },
      );
    }
    databases.push(item.name);
  }

  return {
    verified: true,
    databases,
    firebaseProjectHeader: firebaseProjectHeader ?? null,
    firebaseUuidHeader: firebaseUuidHeader ?? null,
  };
}
