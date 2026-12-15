# Task 4.0 — Bảng Đối Chiếu Thay Đổi & SHA-256 (Trước vs Sau Task 4.0)

- **Git HEAD:** `0fc547ff8dbd4750ad060224cbd7d36773a8521c`
- **Tổng file được tạo mới / chỉnh sửa trong riêng Task 4.0 (code, test, schema, config):** **29** file (8 chỉnh sửa + 21 tạo mới; chưa tính 20 ảnh chụp + 2 file đối chiếu tại `docs/asset-review/task-04-0/` và báo cáo chính).

| Trạng thái Task 4.0 | Git status | Đường dẫn | SHA-256 trước Task 4.0 | SHA-256 sau Task 4.0 |
|---|---|---|---|---|
| MODIFIED (Task 4.0) | `M` | `app/build.gradle.kts` | `627E32EA077515E34743C792FF2B95853830CFE94DD6154BD2D4E30EFED79DF6` | `F6672BB576F150400375CFBA217387AFA882BB21FE2193B259D4E70C145C532E` |
| ADDED (Task 4.0) | `??` | `app/schemas/com.example.foodapp.data.local.AppDatabase/1.json` | — | `59CC3C12D41CA1EB95F59EBF48ECD5DE645D35ACBEBC102964F4FFBA236DC19F` |
| MODIFIED (Task 4.0) | `??` | `app/src/androidTest/java/com/example/foodapp/data/FirebaseSdkEmulatorIntegrationTest.kt` | `601CDDFD4D91C5BD321DD123DD15EE45E79539529853D4029F10A9303BD2DA03` | `99B3FA317390D8C830471C018193212269F9832F4ADF63EA415E28DEDB1FAB69` |
| ADDED (Task 4.0) | `??` | `app/src/androidTest/java/com/example/foodapp/data/local/RoomCartInstrumentedTest.kt` | — | `EBBA41602993C4A6A591FE642B45874457B079B7409B9CBE1FCB1529610AF0B9` |
| ADDED (Task 4.0) | `??` | `app/src/androidTest/java/com/example/foodapp/data/SnapshotAwaitHelper.kt` | — | `A26F83F17355DDCBA7BBC1935DDF187149926F12B05C473C0CC843F5724F2CD9` |
| ADDED (Task 4.0) | `??` | `app/src/androidTest/java/com/example/foodapp/data/SnapshotAwaitHelperTest.kt` | — | `2B52B3A50F29B3539ACEBB011283250D3A802FF0307B19D9BC4AA6E4A977F452` |
| ADDED (Task 4.0) | `??` | `app/src/debug/java/com/example/foodapp/di/CartFoundationDebugEntryPoint.kt` | — | `2F74F6D9F0EE94E69AD7A957E4A1F3323A8055B27258D8A215FE2B8A1FAC00CE` |
| MODIFIED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/core/ui/components/FoodAsyncImage.kt` | `DA381C434C1FD268FC2D80BF07CF348EA9EBD19D1E90D8C4B64915BB4B2FFA90` | `A3140F9A00F398DE11BF607C37D79EF2D416AA1D0356E66D751AE06107F07C67` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/data/local/AppDatabase.kt` | — | `BCFEC28DB1ABF57926199E43585AFFCD65EB27F2757F9AE28E5F96129DA9C38B` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/data/local/dao/CartDao.kt` | — | `BF56EE5A5D6E72DE9844FC158FBEF076AF71A29076215FC776442DB7839E417B` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/data/local/entity/CartEntity.kt` | — | `A066ED5A71451513EB41DF6244BE18962C5A0A6491026DA216CB60509A5FF5AB` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/data/local/entity/GuestCartMergeEntity.kt` | — | `5B4D77ADE34140B8DCE0C2F57A52A8B1CF8A769A0D725EF2B22C1B0171985531` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/data/mapper/CartEntityMapper.kt` | — | `91617CC8310DDC281E7FCC56E65378B2AA14C2019F2E3F7E0610D31E92B987C7` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/data/repository/CartRepositoryImpl.kt` | — | `01AAD88E0F1A1317A5F4FDA04B45EFBDCD80B26186F490476AB61DF845E48189` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/di/DatabaseModule.kt` | — | `99F5AA6DDC2C50E0F2BD9245FCFD06901378C30EC5091070B377766FBAF18B84` |
| MODIFIED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/di/RepositoryModule.kt` | `C6DBAB2C884EBDB47186007C44F321BAE4436A6C79AB5EC77C22C4061BDEE3BB` | `FC0C0F8080A1E85E39DDEAEC2987050BD8D9AF75E35F386399E7325C5DA98C25` |
| MODIFIED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartItem.kt` | `8F884913A2256831A5166C41EA5C1AD9AB16DC68BAD3B2B7677A8196F9DA15B6` | `F866319B429329D83D7273D44C8F8380D26AB08554FC675EB7B3A4A3B4469CDC` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartOperationResult.kt` | — | `CC53B713AE8B3D04E63407D5C5AE0215D5DACBCF0CB58471C5B7AB5EC93E0202` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartOwner.kt` | — | `8F09226B3B598327F5DA5F1A743DB4FC4211FBB66C724F4BDB8F7E499F6866DF` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartRules.kt` | — | `28F76387666FACB986F07AE3F0943E9256CDBB3DD8869733458344EC229E822D` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/model/CartTotal.kt` | — | `540016ABFFC177E7226EBB21778C00D194985A4484B6A9C3700EA051195B12C8` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/repository/CartRepository.kt` | — | `1EDFC7297AB9A25F39F8A6324D690DFA5655578691C03D34ED026E260C254BC4` |
| ADDED (Task 4.0) | `??` | `app/src/main/java/com/example/foodapp/domain/usecase/CalculateCartTotalUseCase.kt` | — | `F4F8A41E8B47BBDF4170C78D6EA22CA33231578943C2C025A3090AD38648B9BF` |
| ADDED (Task 4.0) | `??` | `app/src/test/java/com/example/foodapp/data/repository/CartRepositoryImplTest.kt` | — | `B170249B0990B4E1818C75D5DA58FAFEB219E6009352466730F749049FF3BB3D` |
| ADDED (Task 4.0) | `??` | `app/src/test/java/com/example/foodapp/domain/model/CartRulesAndOwnerTest.kt` | — | `9004A52D908007147C2424A2417AC6EB9EA249EC6E7C0575153381E7DA8CFD39` |
| ADDED (Task 4.0) | `??` | `app/src/test/java/com/example/foodapp/domain/usecase/CalculateCartTotalUseCaseTest.kt` | — | `199EAF5661EE3065D14EDACB35150463D3AD2A0ADB71D458227C97A75D56522C` |
| MODIFIED (Task 4.0) | `M` | `gradle/libs.versions.toml` | `98D6D50C9CD35E334EF0B827DF21A0B1CB1F90D79196837BFFDBFBBA923791E0` | `8016C5C7E7BB4801128189EEE7D277826FC144D8E46CB8DA0BD8682E07AA21B2` |
| MODIFIED (Task 4.0) | `??` | `scripts/firebase/harness-lifecycle.mjs` | `9A7C4A50563BCCD3640E9B4A6F2102993BFB23595088B136A0C1E97BF3A8186A` | `4D7A01421F4EA0C14EB33C66FB6DC6C178BAC1485B45628766075F0C758362F5` |
| MODIFIED (Task 4.0) | `??` | `scripts/firebase/tests/harness-isolation.test.mjs` | `24AACD590912CD69080076F232C5489A1D932B85122075AFC9115A41C2584030` | `5BEABFFC55AE13AEA11E29295AED5EF5D641525524540267E4B061CEF1B1BD02` |
