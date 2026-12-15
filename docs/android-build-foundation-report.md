# Báo cáo nền tảng cấu hình build Android (Tuần 1 · Task 1)

**Dự án:** `UILoveFoodApp` (`C:\BACKUP\IdeaProjects\UILoveFoodApp`)  
**Ngày thực hiện:** 11/12/2026  
**Phạm vi:** Thực hiện mục *Kiểm tra tương thích đầu giai đoạn 1* trong `docs/foodapp-development-plan.md` — đồng bộ phiên bản Kotlin tích hợp / Kotlin Compose với AGP `9.4.1`, cấu hình Hilt + Room sử dụng KSP, kiểm chứng build `debug` và `release` (gồm KSP và R8) trên Windows. Không thay đổi mã nguồn tính năng, không commit/push.

---

## 1. Kết quả build debug và release trước và sau khi chỉnh

### 1.1. Trước khi chỉnh cấu hình (Baseline)

| Biến thể / Kiểm tra | Lệnh thực tế | Mã thoát | Trạng thái | Ghi chú / Lỗi chính |
|---|---|---:|---|---|
| Debug (mặc định) | `.\gradlew.bat :app:assembleDebug` | `1` | `FAIL` | Tái sử dụng Gradle 9.6.0 daemon chạy sẵn (PID `29956`) dùng RedHat Java JRE `25.0.5.1` thiếu `jlink.exe`: `Execution failed for JdkImageTransform: ...\platforms\android-37.0\core-for-system-modules.jar > jlink executable C:\Users\hai.tran3\.antigravity-ide\extensions\redhat.java-1.59.0-win32-x64\jre\25.0.5.1-win32-x86_64\bin\jlink.exe does not exist`, kéo theo lỗi lưu configuration cache cho `:app:compileDebugJavaWithJavac`. |
| Release (mặc định) | `.\gradlew.bat :app:assembleRelease` | `1` | `FAIL` | Cùng lỗi `JdkImageTransform` thiếu `jlink.exe` trên daemon PID `29956` tại `:app:compileReleaseJavaWithJavac`. |
| Debug (đối chứng trên JBR) | `.\gradlew.bat --no-daemon :app:assembleDebug` | `0` | `PASS` | Khởi chạy single-use daemon bằng Android Studio JBR `25.0.3` (theo `gradle.properties` & `JAVA_HOME`). 38 tasks `UP-TO-DATE`, lưu configuration cache thành công (13s). |
| Release (đối chứng trên JBR) | `.\gradlew.bat --no-daemon :app:assembleRelease` | `0` | `PASS` | 48 tasks thực thi (gồm `:app:minifyReleaseWithR8`, `:app:lintVitalRelease`), xuất `app-release-unsigned.apk` (11,187,555 bytes), lưu configuration cache thành công (2m 5s). |

### 1.2. Sau khi chỉnh cấu hình

Trước khi chạy build sau chỉnh, đã thực thi `.\gradlew.bat --stop` để dừng daemon cũ dùng RedHat JRE (`PID 29956`), đảm bảo Gradle tạo daemon mới bằng Android Studio JBR `25.0.3` (`C:\Program Files\Android\Android Studio\jbr`) theo `gradle.properties`.

| Biến thể / Kiểm tra | Lệnh thực tế | Mã thoát | Trạng thái | Ghi chú / Kết quả |
|---|---|---:|---|---|
| Debug + Release (đầy đủ sau chỉnh) | `.\gradlew.bat :app:assembleDebug :app:assembleRelease` | `0` | `PASS` | 92 tasks thực thi (`3m 13s`), gồm `:app:kspDebugKotlin`, `:app:kspReleaseKotlin`, `:app:hiltSync{Debug,Release}`, `:app:hiltAggregateDeps{Debug,Release}`, `:app:transform{Debug,Release}ClassesWithAsm`, `:app:minifyReleaseWithR8`, `:app:lintVitalRelease`. Lưu configuration cache thành công. |
| Debug (riêng lẻ) | `.\gradlew.bat :app:assembleDebug` | `0` | `PASS` | 41 tasks (`5s`), xuất `app/build/outputs/apk/debug/app-debug.apk` (24,372,736 bytes), lưu configuration cache thành công. |
| Release (riêng lẻ) | `.\gradlew.bat :app:assembleRelease` | `0` | `PASS` | 51 tasks (`3s`, 1 executed `:app:lintVitalRelease`, 50 up-to-date), xuất `app/build/outputs/apk/release/app-release-unsigned.apk` (11,226,675 bytes), lưu configuration cache thành công. |
| Debug + Release (xác nhận cuối cùng) | `.\gradlew.bat :app:assembleDebug :app:assembleRelease` | `0` | `PASS` | `1s`, `Reusing configuration cache`, 92 tasks (1 executed, 91 up-to-date). |
| Kiểm tra cấu hình Gradle (`agp-9-upgrade`) | `.\gradlew.bat help` | `0` | `PASS` | `6s`, xác nhận Gradle `9.6.0` cấu hình sạch, lưu configuration cache thành công. |

---

## 2. Công cụ đã dùng: CodeGraph, Android Skill và Android CLI

### 2.1. CodeGraph (theo `AGENTS.md`)

Thư mục `.codegraph/` tồn tại tại root dự án. Đã chạy CodeGraph với đường dẫn tuyệt đối trước khi đọc và phân tích mã nguồn:

- `codegraph status "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → `Files: 35`, `Nodes: 609`, `Edges: 704`, `[OK] Index is up to date`.
- `codegraph files -p "C:\BACKUP\IdeaProjects\UILoveFoodApp"` → xác nhận cấu trúc 1 module `:app`, chưa có tầng `di/` hay Room entity/DAO/database.
- `codegraph explore -p "C:\BACKUP\IdeaProjects\UILoveFoodApp" "MainActivity Application MainViewModel MainRepository"` → xác nhận chưa có lớp `Application` tùy biến hay annotation Hilt/Room trong mã nguồn.

### 2.2. Android Skill đã nạp

- **Kiểm tra tên `androidskill`:** Đã tìm trong thư mục skill của Antigravity (`C:\Users\hai.tran3\.gemini\config\skills\`) và qua lệnh `android skills list`. **Không tồn tại** skill nào có tên chính xác là `androidskill`.
- **Android Skill chính thức đã nạp và tuân thủ:**
  1. `android-cli` (`C:\Users\hai.tran3\.gemini\config\skills\android-cli\SKILL.md`) — dùng để chạy các lệnh `android` kiểm tra môi trường, SDK, tài liệu chính thức (Knowledge Base), Android Studio và phân tích APK release.
  2. `agp-9-upgrade` (`C:\Users\hai.tran3\.gemini\config\skills\agp-9-upgrade\SKILL.md`, cùng các tài liệu tham chiếu `references/ksp-kapt.md`, `references/android/build/migrate-to-built-in-kotlin.md`, `references/android/build/releases/agp-9-0-0-release-notes.md`) — đối chiếu yêu cầu tối thiểu của AGP 9 (Hilt `>= 2.59.2`, KSP `>= 2.3.6`, built-in Kotlin, tránh `clean` không cần thiết, xác minh `gradlew help`).

### 2.3. Android CLI đã chạy

- **Kiểm tra tên lệnh `androidcli`:** `Get-Command androidcli` không tìm thấy lệnh tên `androidcli` trong `PATH`.
- **Công cụ đã cài đặt và sử dụng thực tế:** `android.exe` tại `C:\Users\hai.tran3\AppData\AndroidCLI\android.exe`.

| Lệnh Android CLI đã chạy | Kết quả liên quan |
|---|---|
| `android --version` | `1.1.17123800` |
| `android info` | `sdk: C:\Users\hai.tran3\AppData\Local\Android\Sdk`, `version: 1.1.17123800`, `launcher_version: 1.0.16625370` |
| `android skills list` | Xác nhận các skill chính thức đã cài cho `antigravity`, `antigravity-cli`, `antigravity-ide` (bao gồm `android-cli`, `agp-9-upgrade`; không có `androidskill`). |
| `android sdk list` | Xác nhận các thành phần SDK đã cài đáp ứng `compileSdk = 37` và AGP `9.4.1`: `platforms/android-37.0` (`2.0.0`), `sources/android-37.0` (`2.0.0`), `platforms/android-36` (`2.0.0`), `build-tools/36.0.0`, `build-tools/35.0.0`, `platform-tools` (`37.0.1`, bản mới `37.0.3`), `cmdline-tools/latest` (`23.0.0`, bản mới `24.0.0`), `emulator` (`37.2.12`). |
| `android docs search` & `android docs fetch` | Tra cứu trực tiếp Android Knowledge Base chính thức: `kb://android/build/releases/agp-9-4-0-release-notes`, `kb://android/build/releases/agp-9-6-0-release-notes`, `kb://android/build/migrate-to-ksp`, `kb://android/build/kotlin-support`, `kb://android/training/dependency-injection/hilt-android`, `kb://android/training/data-storage/room/index`, `kb://android/training/data-storage/room/v2/index`, `kb://android/training/data-storage/room/migration-2-to-3`, `kb://android/topic/performance/app-optimization/optimize-specified-packages`, `kb://android/agents/skills/migration/ios-to-android/references/dependency-injection-hilt`. |
| `android studio check` | Phát hiện Android Studio `Rabbit 1 \| 2026.2.1` (PID `4464`), trạng thái `READY` cho project `FoodApp` tại `C:/BACKUP/IdeaProjects/UILoveFoodApp`. |
| `android analyze --analysis=basic,optimization "app\build\outputs\apk\release\app-release-unsigned.apk"` | Chạy cho cả bản baseline và bản sau chỉnh. Sau chỉnh: `Package Name: com.example.foodapp`, `AGP Version: 9.4.1`, `Uncompressed Dex Size: 6,096,888 bytes (5.81 MB)` (baseline: `5,985,440 bytes` / `5.71 MB`), `Dex Heuristic Obfuscation: 64.81%` (baseline: `67.59%`), `Dex Marker Metadata: R8 Enabled=false, D8 Enabled=false, Full Mode=false`. |

---

## 3. Bảng phiên bản và nguồn xác minh tương thích

| Thành phần | Phiên bản trước | Phiên bản sau | Nguồn xác minh & Lý do lựa chọn |
|---|---|---|---|
| **AGP** (`com.android.application`) | `9.4.1` | `9.4.1` *(giữ nguyên)* | Yêu cầu giữ phiên bản AGP hiện tại. Xác minh qua `gradle/libs.versions.toml`, `.\gradlew.bat buildEnvironment`, `kb://android/build/releases/agp-9-4-0-release-notes` (hỗ trợ tối đa API 37, yêu cầu Gradle `>= 9.6.0`, Build Tools `>= 36.0.0`, JDK `>= 17`). |
| **Kotlin tích hợp (KGP của AGP 9.4.1)** | `2.2.10` | `2.2.10` | Xác minh trực tiếp từ 3 nguồn: (1) `https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/9.4.1/gradle-9.4.1.module` khai báo `org.jetbrains.kotlin:kotlin-gradle-plugin` `requires: "2.2.10"`; (2) `.\gradlew.bat buildEnvironment` hiển thị `com.android.tools.build:gradle:9.4.1 -> org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.10`; (3) `kb://android/build/migrate-to-built-in-kotlin` & `kb://android/build/releases/agp-9-6-0-release-notes` xác nhận AGP `9.0`–`9.5` dùng KGP mặc định và tối thiểu `2.2.10` (chỉ từ AGP `9.6` trở đi mặc định mới đổi sang `2.4.20`). |
| **Kotlin Compose plugin** (`org.jetbrains.kotlin.plugin.compose`) | `2.2.10` | `2.2.10` *(đã đồng bộ)* | Đã khớp chính xác với KGP tích hợp `2.2.10` của AGP `9.4.1` nên không cần đổi `kotlin = "2.2.10"` trong `gradle/libs.versions.toml`. Xác minh `compose-compiler-gradle-plugin:2.2.10` trong `.\gradlew.bat buildEnvironment`. |
| **Hilt** (`com.google.dagger.hilt.android`, `hilt-android`, `hilt-compiler`) | *(chưa cấu hình)* | `2.59.2` | Đạt chuẩn plan (`>= 2.59.2`) và skill `agp-9-upgrade`. Xác minh qua GitHub Releases `google/dagger` (`2.59.2` hỗ trợ AGP 9 + sửa `#5116`, `#5099`, `#5122`) và Maven Central POM: `hilt-android:2.59.2` & `hilt-compiler:2.59.2` dùng `kotlin-stdlib:2.2.20` và `kotlin-metadata-jvm:2.2.20` (cùng nhánh Kotlin `2.2.x` với KGP `2.2.10`). Các bản mới hơn (`2.60.1`, `2.61`) kéo `kotlin-stdlib:2.3.21` vượt minor của compiler `2.2.10`, nên chốt `2.59.2` để đồng nhất nhánh Kotlin `2.2.x`. |
| **KSP** (`com.google.devtools.ksp`) | *(chưa cấu hình)* | `2.3.15` | Đạt chuẩn plan (`>= 2.3.6`) và skill `agp-9-upgrade`. Xác minh qua `kb://android/build/migrate-to-ksp` (từ KSP `2.3.0+` không còn gắn prefix Kotlin và tự thỏa constraint `2.2.10-2.0.2` của AGP `9.4.1`), GitHub Releases `google/ksp` (`2.3.6` sửa lỗi build lại trên Windows `#2774`; `2.3.10` sửa resolve lớp `R` với AGP 9 built-in Kotlin `#2857`, chuẩn hóa đường dẫn cache KSP2 trên Windows `#2854`, sửa OOM `#2817`; `2.3.15` ngày 03/12/2026 là bản ổn định mới nhất, hỗ trợ tường minh Gradle `8.13+` và KGP `2.2.10+` `#3311`), và thực nghiệm `.\gradlew.bat buildEnvironment` (`2.2.10-2.0.2 -> 2.3.15`). |
| **Room** (`androidx.room:room-runtime`, `room-ktx`, `room-compiler`) | *(chưa cấu hình)* | `2.8.5` | Xác minh qua Google Maven (`dl.google.com/dl/android/maven2/androidx/room/...`): `2.8.5` (09/09/2026) là bản ổn định mới nhất của dòng `androidx.room` 2.x; `room-runtime-2.8.5.module` dùng `kotlin-stdlib:2.1.20` và `room-compiler-2.8.5.pom` dùng `kotlin-stdlib:2.2.0` + hỗ trợ KSP. Phù hợp dự án Android Native thuần dùng API `androidx.room.*` quen thuộc với Hilt (xem thêm mục 6 về lựa chọn Room 3 `androidx.room3:3.0.3`). |
| **Gradle** | `9.6.0` | `9.6.0` *(giữ nguyên)* | Xác minh qua `gradle/wrapper/gradle-wrapper.properties` và `.\gradlew.bat --version`. Khớp yêu cầu tối thiểu Gradle `9.6.0` của AGP `9.4.x` (`kb://android/build/releases/agp-9-4-0-release-notes`). *(Lưu ý: `Kotlin: 2.3.21` trong `gradlew --version` là Kotlin nội bộ của Gradle DSL, không phải KGP biên dịch mã app.)* |
| **JDK** | Launcher `25.0.3` / Daemon cũ `25.0.5.1` (JRE) | Launcher & Daemon `25.0.3` (JetBrains JBR) | Xác minh qua `.\gradlew.bat --version`, `.\gradlew.bat -q javaToolchains`, `.\gradlew.bat buildEnvironment` và `gradle/gradle-daemon-jvm.properties` (`toolchainVersion=25`) + `gradle.properties` (`org.gradle.java.installations.paths=C:/Program Files/Android/Android Studio/jbr`). `C:\Program Files\Android\Android Studio\jbr\bin\jlink.exe` tồn tại (`True`), đáp ứng `JdkImageTransform` của AGP `9.4.1` và yêu cầu tối thiểu JDK 17. |

---

## 4. Danh sách file đã chỉnh và phân biệt trạng thái working tree

### 4.1. Trạng thái working tree trước khi bắt đầu

Kiểm tra `git status`, `git diff`, `git diff --cached` trước khi sửa cho thấy working tree **hoàn toàn sạch** (`On branch main`, đồng bộ `origin/main` tại commit `0fc547f`, không có thay đổi chưa commit nào trước đó của người dùng). Các cấu hình người dùng đã commit sẵn (ví dụ `gradle.properties` ở commit `b0f649f`, bỏ `runtime-livedata` ở `1097fa3`, `app/build.gradle.kts` `optimization { packageScope = ... }`, `app/src/main/keepRules/rules.keep`) đều được giữ nguyên.

### 4.2. Các thay đổi do task này thực hiện (hiện nằm trong working tree để review)

| File | Vị trí dòng | Lý do chỉnh sửa |
|---|---|---|
| [gradle/libs.versions.toml](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/gradle/libs.versions.toml#L17-L19), [L45-L49](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/gradle/libs.versions.toml#L45-L49), [L55-L56](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/gradle/libs.versions.toml#L55-L56) | `L17-L19` (`[versions]`), `L45-L49` (`[libraries]`), `L55-L56` (`[plugins]`) | Ghi cố định phiên bản đã kiểm chứng `hilt = "2.59.2"`, `ksp = "2.3.15"`, `room = "2.8.5"`; khai báo thư viện `hilt-android`, `hilt-compiler`, `androidx-room-runtime`, `androidx-room-ktx`, `androidx-room-compiler` và plugin `hilt-android`, `ksp`. Giữ nguyên `agp = "9.4.1"` và `kotlin = "2.2.10"`. |
| [build.gradle.kts](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/build.gradle.kts#L6-L7) | `L6-L7` | Khai báo plugin `alias(libs.plugins.ksp) apply false` và `alias(libs.plugins.hilt.android) apply false` ở root project. |
| [app/build.gradle.kts](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/build.gradle.kts#L5-L6), [L60-L64](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/build.gradle.kts#L60-L64) | `L5-L6` (`plugins`), `L60-L64` (`dependencies`) | Áp dụng plugin `ksp` và `hilt.android` cho module `:app`; khai báo `implementation(libs.hilt.android)`, `ksp(libs.hilt.compiler)`, `implementation(libs.androidx.room.runtime)`, `implementation(libs.androidx.room.ktx)`, `ksp(libs.androidx.room.compiler)`. |
| [docs/android-build-foundation-report.md](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/docs/android-build-foundation-report.md) | *(tạo mới)* | Báo cáo bàn giao kết quả cấu hình nền tảng build tuần 1. |

---

## 5. Bằng chứng về KSP và R8

### 5.1. Bằng chứng KSP cho Hilt và Room

1. **Resolve dependency trên cấu hình KSP và app classpath:**
   - `.\gradlew.bat :app:dependencies --configuration ksp` xác nhận khai báo:
     - `com.google.dagger:hilt-compiler:2.59.2`
     - `androidx.room:room-compiler:2.8.5`
   - `.\gradlew.bat :app:dependencies --configuration kspDebugKotlinProcessorClasspath` xác nhận cả hai compiler resolve sạch không xung đột (`symbol-processing-api` thống nhất tại `2.2.20-2.0.3`, `kotlin-stdlib` thống nhất tại `2.2.20`).
   - `.\gradlew.bat :app:dependencies --configuration debugCompileClasspath` xác nhận resolve thành công `com.google.dagger:hilt-android:2.59.2`, `androidx.room:room-runtime:2.8.5`, `androidx.room:room-ktx:2.8.5`, và `org.jetbrains.kotlin:kotlin-stdlib:2.2.10 -> 2.2.20`.
2. **Thực thi task KSP và nạp processor (`--rerun-tasks --info`):**
   - Cả `:app:kspDebugKotlin` và `:app:kspReleaseKotlin` đều thực thi thành công trong cả debug và release.
   - Log `i: [ksp] loaded provider(s)` ở cả hai biến thể xác nhận KSP đã nạp đủ **15 `SymbolProcessorProvider`**:
     - **Hilt / Dagger (14 provider từ `com.google.dagger:hilt-compiler:2.59.2`):** `KspUninstallModulesProcessor$Provider`, `KspViewModelProcessor$Provider`, `KspEarlyEntryPointProcessor$Provider`, `KspAndroidEntryPointProcessor$Provider`, `KspDefineComponentProcessor$Provider`, `KspOriginatingElementProcessor$Provider`, `KspBindValueProcessor$Provider`, `KspComponentTreeDepsProcessor$Provider`, `KspRootProcessor$Provider`, `KspAliasOfProcessor$Provider`, `KspAggregatedDepsProcessor$Provider`, `KspGeneratesRootInputProcessor$Provider`, `KspCustomTestApplicationProcessor$Provider`, `dagger.internal.codegen.KspComponentProcessor$Provider`.
     - **Room (1 provider từ `androidx.room:room-compiler:2.8.5`):** `androidx.room.RoomKspProcessor$Provider`.
3. **Trạng thái sinh mã của từng compiler:**

| Compiler | Cấu hình & Resolve dependency | Nạp vào KSP (`:app:ksp*Kotlin`) | Đã sinh mã nguồn? | Giải thích cụ thể |
|---|---|---|---|---|
| **Hilt** (`com.google.dagger:hilt-compiler:2.59.2` + plugin `2.59.2`) | **Đã xác minh** | **Đã xác minh** (14 provider được nạp ở cả debug & release; các task `:app:hiltSync*`, `:app:hiltAggregateDeps*`, `:app:transform*ClassesWithAsm` đều thực thi) | **Chưa sinh mã** (`0` file trong `app/build/generated/ksp` và `app/build/generated/hilt/component_trees/{debug,release}`; `:app:hiltJavaCompile{Debug,Release}` là `NO-SOURCE`) | Mã nguồn hiện chưa có `@HiltAndroidApp`, `@AndroidEntryPoint`, `@HiltViewModel` hay `@Module` vì phạm vi task dừng ở cấu hình build. |
| **Room** (`androidx.room:room-compiler:2.8.5`) | **Đã xác minh** | **Đã xác minh** (`androidx.room.RoomKspProcessor$Provider` được nạp ở cả debug & release) | **Chưa sinh mã** (`0` file trong `app/build/generated/ksp`) | Mã nguồn hiện chưa có `@Entity`, `@Dao`, `@Database` vì giỏ hàng Room thuộc các task sau. |

### 5.2. Bằng chứng trạng thái R8 của bản release

- **Cấu hình dự án hiện tại** ([app/build.gradle.kts](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/build.gradle.kts#L25-L32)):
  ```kotlin
  buildTypes {
      release {
          optimization {
              enable = true
              packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
          }
      }
  }
  ```
  File rules cục bộ nằm tại [app/src/main/keepRules/rules.keep](file:///C:/BACKUP/IdeaProjects/UILoveFoodApp/app/src/main/keepRules/rules.keep) (chưa khai báo custom keep rule).
- **Task R8 đã chạy:** `:app:mergeReleaseGeneratedProguardFiles`, `:app:minifyReleaseWithR8`, `:app:convertShrunkResourcesToBinaryRelease`, `:app:optimizeReleaseResources` đều `PASS`.
- **Đầu ra R8 tại `app/build/outputs/mapping/release/`:**
  - `configuration.txt`: `67,915` bytes — đã hợp nhất `proguard-android-optimize.txt-9.4.1`, `app/src/main/keepRules/rules.keep`, cùng consumer rules của các thư viện vừa thêm gồm `com.google.dagger:hilt-android:2.59.2`, `com.google.dagger:dagger:2.59.2`, `androidx.room:room-runtime-android:2.8.5`, `androidx.room:room-ktx:2.8.5`. Kiểm tra chuỗi `# REMOVED CONSUMER RULE`: **`0`** kết quả (không có consumer rule nào bị AGP 9 loại bỏ).
  - `mapping.txt`: `33,758,248` bytes (`mapping.prt`: `3,896,268` bytes).
  - `usage.txt`: `3,826,177` bytes; `seeds.txt`: `208,860` bytes; `resources.txt`: `32,799` bytes.
- **Xác minh phạm vi `packageScope`:**
  - Trong `mapping.txt`, có **3,587** class thuộc `androidx.*` và **587** class thuộc `kotlin.*` / `kotlinx.*` được R8 ánh xạ/rút gọn.
  - Có **0** class thuộc `com.example.foodapp.*` trong `mapping.txt`, `seeds.txt` và `usage.txt`.
  - Kết quả khớp chính xác với `packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")`: R8 đang bật ở chế độ tối ưu từng phần (gradual R8) cho `androidx`, `kotlin`, `kotlinx`, còn mã ứng dụng `com.example.foodapp.*` và các thư viện bên ngoài phạm vi đó (Firebase, Gson, Coil, Hilt/Dagger) đang được giữ nguyên chưa obfuscate/shrink.
- **Phân tích APK bằng Android CLI (`android analyze --analysis=basic,optimization`):**
  - `app-release-unsigned.apk`: `11,226,675` bytes (nhỏ hơn nhiều so với `app-debug.apk`: `24,372,736` bytes), `Uncompressed Dex Size: 6,096,888 bytes (5.81 MB)`, `Dex Heuristic Obfuscation: 64.81%`.
  - **Ghi nhận sự khác biệt về metadata R8 (đã điều chỉnh theo review P3-02):** Task `:app:minifyReleaseWithR8` đã chạy thành công và `mapping.txt` (`33,758,248` bytes, ánh xạ 3,587 class `androidx.*` và 587 class `kotlin.*`/`kotlinx.*`) xác nhận R8 thực sự được sử dụng, với phạm vi tối ưu đang bị giới hạn bởi cấu hình `packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")`. Tuy nhiên, `android analyze` vẫn báo `Dex Marker Metadata: R8 Enabled=false, D8 Enabled=false, Full Mode=false`. Nguyên nhân chính xác của sự khác biệt này **chưa được xác minh**; việc liên hệ với chế độ `packageScope` trên AGP `9.4.1` hiện chỉ là **một giả thuyết cần kiểm chứng thêm**, chưa đủ bằng chứng để kết luận.

---

## 6. Lỗi/cảnh báo còn lại, phần chưa kiểm chứng và điểm người review cần xem

### 6.1. Lỗi và cảnh báo còn lại

- **Không có bước hoặc lệnh nào bị chặn ở trạng thái cuối cùng** (tất cả build sau chỉnh đều `PASS` với mã thoát `0`).
- **Xung đột Gradle daemon trên Windows (đáng lưu ý):** Nếu IDE / extension `redhat.java` khởi chạy trước một Gradle `9.6.0` daemon bằng JRE nhúng `25.0.5.1` (thiếu `jlink.exe`), các lệnh `.\gradlew.bat` sau đó sẽ tái sử dụng daemon đó vì `gradle/gradle-daemon-jvm.properties` chỉ đặt `toolchainVersion=25` (không ràng buộc vendor) và gây lỗi `JdkImageTransform`. Khắc phục tức thời bằng `.\gradlew.bat --stop` để Gradle tạo lại daemon từ Android Studio JBR `25.0.3` theo `gradle.properties`.
- **Cảnh báo `strip{Debug,Release}DebugSymbols`:** `Unable to strip the following libraries, packaging them as they are: libandroidx.graphics.path.so, libdatastore_shared_counter.so` (không làm lỗi build; thường xuất hiện khi chưa cài NDK).
- **Cảnh báo `javac` cũ:** `TinyDB.java` dùng API deprecated và unchecked operations (mã kế thừa, sẽ bị xóa ở giai đoạn chuyển giỏ hàng sang Room).
- **Thông điệp info từ KSP `2.3.15` (chỉ thấy khi chạy `--info`):** `RoomKspProcessor` (`2.8.5`) và các processor của Hilt (`2.59.2`) chưa opt-in `enableBackingFields` / `enableContextParameters` của KSP API mới; không gây cảnh báo mặc định hay lỗi biên dịch.
- **Cảnh báo line ending Git:** Git trên Windows cảnh báo `LF will be replaced by CRLF` đối với 3 file Gradle đã sửa.

### 6.2. Phần chưa kiểm chứng trong task này

- Sinh mã thực tế của Hilt (`@HiltAndroidApp`, `@AndroidEntryPoint`, `@HiltViewModel`, `@Module`) và Room (`@Entity`, `@Dao`, `@Database`, kiểm thử migration/schema).
- Chạy và cài đặt APK release đã ký trên thiết bị/emulator (`app-release-unsigned.apk` chưa cấu hình `signingConfig`), cũng như chạy `testDebugUnitTest` / `connectedDebugAndroidTest`.

### 6.3. Các điểm người review cần xem trước khi merge hoặc chuyển sang task kế tiếp

1. **Lựa chọn Room `2.8.5` (`androidx.room`) so với Room 3 (`androidx.room3:3.0.3`):** Tài liệu Android KB hiện đã có Room 3 (`3.0.3`, hướng KMP, đổi package sang `androidx.room3.*`, bắt buộc `SQLiteDriver` và đổi `@TypeConverter` → `@ColumnTypeConverter`, đồng thời gắn nhãn Room 2.x là deprecated). Task này chọn `androidx.room:2.8.5` (ổn định mới nhất dòng 2.x, ra mắt 09/09/2026) để giữ đơn giản và tương thích chuẩn Android Native; nếu bạn muốn dùng `androidx.room3:3.0.3`, nên quyết định trước khi viết Entity/DAO ở tuần 4.
2. **Lựa chọn Hilt `2.59.2` so với `2.60.1` / `2.61`:** Hilt `2.59.2` giữ `kotlin-stdlib` ở nhánh `2.2.x` (`2.2.20`) đồng bộ với KGP `2.2.10` của AGP `9.4.1`. Khi nâng AGP lên `9.6+` (mặc định KGP `2.4.20`) hoặc nâng KGP lên `2.3+`, có thể nâng Hilt lên `2.61+` (có thêm bản vá R8 `#4739` cho `@HiltViewModel`).
3. **`compileOptions` đang ở `JavaVersion.VERSION_11`:** Bản build hiện đã `PASS`, nhưng tài liệu chính thức của Hilt (`kb://android/training/dependency-injection/hilt-android`) khuyến nghị `JavaVersion.VERSION_17` cho Compose + Hilt. Nên cân nhắc nâng lên `VERSION_17` khi bắt đầu cấu trúc DI và Room.
4. **Cấu hình xuất schema Room:** Khi tạo `@Database` ở tuần 4, nên bổ sung cấu hình `ksp { arg("room.schemaLocation", ...) }` hoặc Room Gradle plugin để lưu schema phục vụ migration và test.
5. **Mở rộng R8 về sau:** Hiện `packageScope` chỉ tối ưu `androidx.**`, `kotlin.**`, `kotlinx.**`. Khi mở rộng R8 cho `com.example.foodapp.**` và Firebase/Gson ở giai đoạn sau, cần bổ sung keep rules cho DTO Firebase/Gson trong `app/src/main/keepRules/rules.keep` và kiểm thử bản release thực tế trên thiết bị.
