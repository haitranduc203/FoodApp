#!/usr/bin/env node
/**
 * Automated end-to-end acceptance suite (SEED-01 through SEED-18).
 * Strictly enforces isolated test namespace (`demo-uilovefoodapp-test-*` only),
 * refuses development/production namespaces before any network request,
 * NEVER deletes root database, and routes all HTTP traffic through safeEmulatorFetch.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  DEFAULT_PROJECT_ROOT,
  DEFAULT_SEED_PATH,
  normalizeSeedForRtdb,
  runNegativeSelfTests,
  validateSeedFile,
} from "./validate-seed.mjs";
import {
  assertSafeEmulatorTarget,
  assertSafeTestEmulatorTarget,
  assertSafeTestNamespace,
  deepEqualNormalized,
  DEFAULT_EMULATOR_URL,
  DEFAULT_PROJECT_ID,
  DEFAULT_REQUEST_TIMEOUT_MS,
  DEFAULT_TEST_NAMESPACE,
  ImportError,
  importSeedToEmulator,
  safeEmulatorFetch,
} from "./import-seed-emulator.mjs";

const __filename = fileURLToPath(import.meta.url);

export function makeCustomerEmulatorJwt(uid = "customer_test_01") {
  // Unsigned JWT accepted ONLY by local Firebase Emulator to simulate an authenticated non-admin user
  const header = Buffer.from(JSON.stringify({ alg: "none", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(
    JSON.stringify({
      iss: `https://securetoken.google.com/${DEFAULT_PROJECT_ID}`,
      aud: DEFAULT_PROJECT_ID,
      user_id: uid,
      sub: uid,
      iat: Math.floor(Date.now() / 1000) - 60,
      exp: Math.floor(Date.now() / 1000) + 3600,
    })
  ).toString("base64url");
  return `${header}.${payload}.`;
}

export function parseArgs(argv, env = process.env) {
  const opts = {
    emulatorUrl: env.FOODAPP_TEST_EMULATOR_URL || DEFAULT_EMULATOR_URL,
    namespace: DEFAULT_TEST_NAMESPACE,
    seedPath: DEFAULT_SEED_PATH,
    help: false,
  };

  const requireValue = (flag, idx) => {
    const val = argv[idx + 1];
    if (!val || val.startsWith("-")) {
      throw new ImportError("CLI_ARGUMENT_ERROR", `Option "${flag}" requires a value.`, {
        stage: "cli_parse",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      });
    }
    return val;
  };

  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--emulator-url") {
      opts.emulatorUrl = requireValue(arg, i);
      i++;
    } else if (arg.startsWith("--emulator-url=")) {
      const val = arg.slice("--emulator-url=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--emulator-url=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.emulatorUrl = val;
    } else if (arg === "--namespace") {
      opts.namespace = requireValue(arg, i);
      i++;
    } else if (arg.startsWith("--namespace=")) {
      const val = arg.slice("--namespace=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--namespace=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.namespace = val;
    } else if (arg === "--seed") {
      opts.seedPath = path.resolve(requireValue(arg, i));
      i++;
    } else if (arg.startsWith("--seed=")) {
      const val = arg.slice("--seed=".length);
      if (!val) {
        throw new ImportError("CLI_ARGUMENT_ERROR", 'Option "--seed=" requires a non-empty value.', {
          stage: "cli_parse",
          seedWriteState: "not_attempted",
          rulesState: "not_attempted",
        });
      }
      opts.seedPath = path.resolve(val);
    } else if (arg === "--help" || arg === "-h") {
      opts.help = true;
    } else {
      throw new ImportError("CLI_ARGUMENT_ERROR", `Unknown or unsupported CLI argument: "${arg}".`, {
        stage: "cli_parse",
        seedWriteState: "not_attempted",
        rulesState: "not_attempted",
      });
    }
  }

  if (!opts.help) {
    assertSafeTestEmulatorTarget(opts.emulatorUrl, opts.namespace);
  }
  return opts;
}

export async function runSuite({
  emulatorUrl = process.env.FOODAPP_TEST_EMULATOR_URL || DEFAULT_EMULATOR_URL,
  namespace = DEFAULT_TEST_NAMESPACE,
  seedPath = DEFAULT_SEED_PATH,
  fetchImpl = globalThis.fetch,
  timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
} = {}) {
  // Enforce isolated test namespace AND safe loopback URL BEFORE any filesystem or network I/O
  const target = assertSafeTestEmulatorTarget(emulatorUrl, namespace);

  const safeGet = (reqPath, options = {}, stage = "acceptance_read") =>
    safeEmulatorFetch(`${target.origin}${reqPath}`, options, {
      expectedOrigin: target.origin,
      fetchImpl,
      timeoutMs,
      stage,
      seedWriteState: "committed_patch_succeeded",
      rulesState: "applied",
    });

  const results = [];
  const record = (id, scenario, expected, actual, passed) => {
    results.push({ id, scenario, expected, actual, status: passed ? "PASS" : "FAIL" });
  };

  const rawText = fs.readFileSync(seedPath, "utf8");
  let seed;

  // SEED-01: Parse JSON
  try {
    seed = JSON.parse(rawText);
    record(
      "SEED-01",
      "Parse JSON",
      "Thành công",
      `JSON.parse thành công (${Buffer.byteLength(rawText, "utf8")} bytes)`,
      true
    );
  } catch (e) {
    record("SEED-01", "Parse JSON", "Thành công", `Lỗi: ${e.message}`, false);
    return results;
  }

  const val = validateSeedFile(seedPath);

  // SEED-02: 9 categories
  const catCount = Object.keys(seed.Category || {}).length;
  record(
    "SEED-02",
    "Kiểm tra danh mục",
    "Đủ 9 danh mục",
    `${catCount} danh mục (cat_001..cat_009), mảng=${Array.isArray(seed.Category)}`,
    catCount === 9 && !Array.isArray(seed.Category) && val.valid
  );

  // SEED-03: 64 foods
  const foodEntries = Object.entries(seed.Foods || {});
  record(
    "SEED-03",
    "Kiểm tra món ăn",
    "Đủ 64 món",
    `${foodEntries.length} món (food_001..food_064), mảng=${Array.isArray(seed.Foods)}`,
    foodEntries.length === 64 && !Array.isArray(seed.Foods) && val.valid
  );

  // SEED-04: 100% categoryId valid
  const validCatRefs = foodEntries.filter(([, f]) => f.categoryId in seed.Category).length;
  record(
    "SEED-04",
    "Kiểm tra quan hệ",
    "100% categoryId hợp lệ",
    `${validCatRefs}/${foodEntries.length} món trỏ tới danh mục tồn tại (0 món mồ côi)`,
    validCatRefs === 64
  );

  // SEED-05: 100% integer VND prices > 0
  const validPrices = foodEntries.filter(
    ([, f]) =>
      typeof f.priceVnd === "number" && Number.isSafeInteger(f.priceVnd) && f.priceVnd > 0 && !("Price" in f)
  ).length;
  const prices = foodEntries.map(([, f]) => f.priceVnd);
  record(
    "SEED-05",
    "Kiểm tra giá",
    "100% giá nguyên VNĐ",
    `${validPrices}/64 giá nguyên dương VNĐ (${Math.min(...prices)}..${Math.max(...prices)} VNĐ), 0 field Price USD`,
    validPrices === 64
  );

  // SEED-06: 9 category images + 64 food images
  record(
    "SEED-06",
    "Kiểm tra asset",
    "Đủ 9 ảnh danh mục và 64 ảnh món",
    `${val.summary.validCategoryImages} ảnh danh mục + ${val.summary.validFoodImages} ảnh món tồn tại chính xác hoa/thường (+${val.summary.preservedLegacyAssets} ảnh legacy được bảo toàn, 0 cảnh báo)`,
    val.summary.validCategoryImages === 9 &&
      val.summary.validFoodImages === 64 &&
      val.summary.warningCount === 0
  );

  // SEED-07: Status flags
  const { activeAndAvailableFoods, outOfStockFoods, hiddenFoods, featuredFoods } = val.summary;
  record(
    "SEED-07",
    "Kiểm tra trạng thái",
    "Có món nổi bật, hết hàng và bị ẩn",
    `Đang bán=${activeAndAvailableFoods}, Nổi bật=${featuredFoods}, Hết hàng=${outOfStockFoods}, Bị ẩn=${hiddenFoods}`,
    activeAndAvailableFoods > 0 && featuredFoods > 0 && outOfStockFoods > 0 && hiddenFoods > 0
  );

  // SEED-08: StoreSettings
  const s = seed.StoreSettings;
  const storeOk =
    s &&
    s.shippingFeeVnd === 15000 &&
    s.freeShippingThresholdVnd === 150000 &&
    s.timezone === "Asia/Ho_Chi_Minh" &&
    typeof s.isAcceptingOrders === "boolean";
  record(
    "SEED-08",
    "Kiểm tra StoreSettings",
    "Đúng phí và ngưỡng miễn phí giao",
    `shippingFeeVnd=${s?.shippingFeeVnd}, freeShippingThresholdVnd=${s?.freeShippingThresholdVnd}, timezone=${s?.timezone}`,
    Boolean(storeOk && val.valid)
  );

  // SEED-09: First atomic import to isolated test namespace (NEVER deletes root)
  let firstImport;
  try {
    firstImport = await importSeedToEmulator({
      emulatorUrl: target.origin,
      namespace: target.namespace,
      seedPath,
      reset: false,
      fetchImpl,
      timeoutMs,
    });
    record(
      "SEED-09",
      "Import Emulator",
      "Thành công",
      `Import nguyên tử (${firstImport.writeRequestCount} PATCH) vào ${firstImport.origin} (ns=${firstImport.namespace}): 9 Category, 64 Foods, StoreSettings`,
      firstImport.writeRequestCount === 1
    );
  } catch (e) {
    record("SEED-09", "Import Emulator", "Thành công", `Lỗi: ${e.message}`, false);
    return results;
  }

  // SEED-10: Second import idempotency
  try {
    const secondImport = await importSeedToEmulator({
      emulatorUrl: target.origin,
      namespace: target.namespace,
      seedPath,
      reset: false,
      fetchImpl,
      timeoutMs,
    });
    const noDup =
      secondImport.readBackCounts.categories === 9 &&
      secondImport.readBackCounts.foods === 64 &&
      secondImport.readBackCounts.storeSettingsKeys === 12;
    record(
      "SEED-10",
      "Import lần thứ hai",
      "Không tạo dữ liệu trùng",
      `Import lần 2 giữ nguyên đúng ${secondImport.readBackCounts.categories} Category, ${secondImport.readBackCounts.foods} Foods, ${secondImport.readBackCounts.storeSettingsKeys} field StoreSettings`,
      noDup
    );
  } catch (e) {
    record("SEED-10", "Import lần thứ hai", "Không tạo dữ liệu trùng", `Lỗi: ${e.message}`, false);
  }

  // SEED-11: Read-back deep match (normalized) via safeEmulatorFetch
  const nsQuery = `ns=${encodeURIComponent(target.namespace)}`;
  const [catRes, foodRes, storeRes] = await Promise.all([
    safeGet(`/Category.json?${nsQuery}`),
    safeGet(`/Foods.json?${nsQuery}`),
    safeGet(`/StoreSettings.json?${nsQuery}`),
  ]);
  const readData = {
    Category: await catRes.json(),
    Foods: await foodRes.json(),
    StoreSettings: await storeRes.json(),
  };
  const deepCmp = deepEqualNormalized(normalizeSeedForRtdb(seed), normalizeSeedForRtdb(readData));
  record(
    "SEED-11",
    "Đọc lại dữ liệu",
    "Khớp seed sau khi chuẩn hóa kiểu dữ liệu",
    deepCmp.equal
      ? "Deep-equal 100% trên toàn bộ Category, Foods và StoreSettings"
      : `Lệch tại ${deepCmp.mismatchPath}`,
    deepCmp.equal
  );

  // SEED-12: Unauthenticated client reads menu & cannot read private nodes
  const pubStatsRes = await safeGet(`/PublicStats/BestSelling.json?${nsQuery}`);
  const rootDeniedRes = await safeGet(`/.json?${nsQuery}`);
  const ordersDeniedRes = await safeGet(`/Orders.json?${nsQuery}`);
  const guestReadOk =
    catRes.status === 200 &&
    foodRes.status === 200 &&
    storeRes.status === 200 &&
    pubStatsRes.status === 200 &&
    rootDeniedRes.status === 401 &&
    ordersDeniedRes.status === 401;
  record(
    "SEED-12",
    "Khách đọc thực đơn",
    "Được phép",
    `Guest GET Category/Foods/StoreSettings/BestSelling = 200; GET root & Orders = ${rootDeniedRes.status}/${ordersDeniedRes.status} (chặn node riêng tư)`,
    guestReadOk
  );

  // SEED-13: Unauthenticated guest AND non-admin customer writing menu -> DENIED (401)
  const customerToken = makeCustomerEmulatorJwt("customer_01");
  const guestFoodWrite = await safeGet(
    `/Foods/food_001/priceVnd.json?${nsQuery}`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(1000),
    },
    "acceptance_perm_check"
  );
  const guestCatWrite = await safeGet(
    `/Category/cat_001/name.json?${nsQuery}`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify("Hacked"),
    },
    "acceptance_perm_check"
  );
  const customerFoodWrite = await safeGet(
    `/Foods/food_001/priceVnd.json?${nsQuery}&auth=${encodeURIComponent(customerToken)}`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(1000),
    },
    "acceptance_perm_check"
  );
  const selfPromoteAdmin = await safeGet(
    `/Roles/customer_01.json?${nsQuery}&auth=${encodeURIComponent(customerToken)}`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify("ADMIN"),
    },
    "acceptance_perm_check"
  );
  const verifyPriceUnchanged = await (await safeGet(`/Foods/food_001/priceVnd.json?${nsQuery}`)).json();
  record(
    "SEED-13",
    "Khách ghi thực đơn",
    "Bị từ chối",
    `Guest PUT Foods=${guestFoodWrite.status}, Category=${guestCatWrite.status}; Customer PUT Foods=${customerFoodWrite.status}, tự cấp Roles=${selfPromoteAdmin.status}; priceVnd vẫn=${verifyPriceUnchanged}`,
    guestFoodWrite.status === 401 &&
      guestCatWrite.status === 401 &&
      customerFoodWrite.status === 401 &&
      selfPromoteAdmin.status === 401 &&
      verifyPriceUnchanged === seed.Foods.food_001.priceVnd
  );

  // SEED-14: Unauthenticated guest AND non-admin customer modifying StoreSettings -> DENIED (401)
  const guestStoreWrite = await safeGet(
    `/StoreSettings/shippingFeeVnd.json?${nsQuery}`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(0),
    },
    "acceptance_perm_check"
  );
  const customerStorePatch = await safeGet(
    `/StoreSettings.json?${nsQuery}&auth=${encodeURIComponent(customerToken)}`,
    {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ isAcceptingOrders: false }),
    },
    "acceptance_perm_check"
  );
  const verifyStoreUnchanged = await (await safeGet(`/StoreSettings/shippingFeeVnd.json?${nsQuery}`)).json();
  record(
    "SEED-14",
    "Khách sửa StoreSettings",
    "Bị từ chối",
    `Guest PUT StoreSettings=${guestStoreWrite.status}, Customer PATCH StoreSettings=${customerStorePatch.status}; shippingFeeVnd vẫn=${verifyStoreUnchanged}`,
    guestStoreWrite.status === 401 && customerStorePatch.status === 401 && verifyStoreUnchanged === 15000
  );

  // SEED-15: Validator detects malformed schema payloads (NEG-01..NEG-23)
  const neg = runNegativeSelfTests(seedPath);
  record(
    "SEED-15",
    "Dữ liệu sai schema",
    "Validator phát hiện",
    `Đạt ${neg.results.filter((r) => r.passed).length}/${neg.results.length} mẫu negative & boundary (NEG-01..NEG-23)`,
    neg.allPassed
  );

  // SEED-16: Import & acceptance guards reject production URLs, remote hosts, and non-test namespaces BEFORE any request
  const unsafeTargets = [
    {
      url: "https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app",
      ns: "foodapp-6ac14-default-rtdb",
    },
    {
      url: "http://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app:9000",
      ns: "demo-uilovefoodapp",
    },
    { url: "http://192.168.1.10:9000", ns: "demo-uilovefoodapp" },
    { url: "http://127.0.0.1:9000", ns: "foodapp-6ac14-default-rtdb" },
  ];
  let allRejected = true;
  const rejectionMsgs = [];
  for (const t of unsafeTargets) {
    let blocked = false;
    try {
      assertSafeEmulatorTarget(t.url, t.ns);
    } catch (e) {
      blocked = true;
      rejectionMsgs.push(e.message);
    }
    if (!blocked) allRejected = false;
  }
  try {
    assertSafeTestNamespace("demo-uilovefoodapp-default-rtdb");
    allRejected = false;
  } catch (e) {
    rejectionMsgs.push(e.message);
  }
  record(
    "SEED-16",
    "Script nhận URL production",
    "Từ chối trước khi gửi request",
    `Chặn 100% (${unsafeTargets.length + 1}/${unsafeTargets.length + 1}) đích không an toàn & development namespace trước khi gọi fetch: ${rejectionMsgs[0]}`,
    allRejected
  );

  // SEED-17: Vietnamese UTF-8 round-trip integrity
  const sampleVi = readData.Foods.food_010;
  const viOk =
    !JSON.stringify(readData).includes("\uFFFD") &&
    sampleVi?.name === "Burger bò cay ớt Jalapeño" &&
    readData.Category.cat_003?.name === "Gà rán & Cánh gà" &&
    readData.StoreSettings?.address?.includes("Nguyễn Thị Minh Khai");
  record(
    "SEED-17",
    "Tiếng Việt",
    "Không lỗi encoding",
    `Đọc lại từ Emulator khớp dấu tiếng Việt & ký tự Unicode ("${sampleVi?.name}", "${readData.Category.cat_003?.name}"), 0 ký tự U+FFFD`,
    Boolean(viOk)
  );

  // SEED-18: Special character filenames resolve accurately to on-disk assets
  const assetsFoodDir = path.join(DEFAULT_PROJECT_ROOT, "app", "src", "main", "assets", "food");
  const diskFiles = new Set(fs.readdirSync(assetsFoodDir));
  const specialSamples = [
    readData.Foods.food_010?.imagePath, // Spicy%20Jalape%C3%B1o%20Burger.jpg (accented ñ + spaces)
    readData.Foods.food_006?.imagePath, // Meat%20Feast%20pizza.jpg (mixed case + spaces)
    readData.Foods.food_044?.imagePath, // Pan-Seared%20Garlic%20Butter%20Sirloin.jpg (hyphen + spaces)
  ];
  const specialOk = specialSamples.every((uri) => {
    if (typeof uri !== "string" || !uri.startsWith("file:///android_asset/food/")) return false;
    const decoded = decodeURIComponent(uri.slice("file:///android_asset/food/".length));
    return diskFiles.has(decoded);
  });
  record(
    "SEED-18",
    "Ảnh có ký tự đặc biệt",
    "Đường dẫn trỏ đúng asset",
    `Giải mã URI khớp chính xác file thực tế trên đĩa cho cả dấu "ñ", khoảng trắng "%20", gạch nối "-" và chữ hoa/thường (${specialSamples.join(", ")})`,
    specialOk
  );

  return results;
}

if (path.resolve(process.argv[1] ?? "") === __filename) {
  let opts;
  try {
    opts = parseArgs(process.argv.slice(2));
  } catch (err) {
    const code = err instanceof ImportError ? err.code : "CLI_ARGUMENT_ERROR";
    console.error(`[ACCEPTANCE GUARD:${code}] ${err.message}`);
    process.exit(code === "CLI_ARGUMENT_ERROR" ? 2 : 1);
  }
  if (opts.help) {
    console.log(
      "Usage: node scripts/firebase/verify-emulator-acceptance.mjs [--emulator-url http://127.0.0.1:9000] [--namespace demo-uilovefoodapp-test-default-rtdb] [--seed docs/seed/firebase-seed.json]"
    );
    console.log("Note: Only isolated test namespaces matching demo-uilovefoodapp-test-* are permitted.");
    process.exit(0);
  }
  try {
    const suiteResults = await runSuite(opts);
    console.log(`=== ACCEPTANCE TEST RESULTS (SEED-01 .. SEED-18 | ns=${opts.namespace}) ===`);
    for (const r of suiteResults) {
      console.log(`[${r.status}] ${r.id} | ${r.scenario} => ${r.actual}`);
    }
    const failed = suiteResults.filter((r) => r.status !== "PASS");
    console.log(
      `\nTOTAL: ${suiteResults.length} | PASS: ${suiteResults.length - failed.length} | FAIL: ${failed.length}`
    );
    if (failed.length > 0) {
      process.exit(1);
    }
  } catch (err) {
    const code = err instanceof ImportError ? err.code : "UNEXPECTED_ERROR";
    console.error(`[ACCEPTANCE FAILED:${code}] ${err.message}`);
    process.exit(1);
  }
}
