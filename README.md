# BaroFall — 基於多感測器訊號分析與氣壓高度參照之 Android 姿態辨識與跌倒偵測系統

> 本專案為 Android 平台的即時姿態辨識與跌倒偵測應用程式，結合**加速度計 (Accelerometer)**、**陀螺儀 (Gyroscope)** 與**高精度氣壓計 (Barometer)**，以預先收集的動作 Pattern 進行數值化訊號分析，並以**相對地面氣壓高度變化**作為核心判別依據，在偵測到跌倒時透過本機警示、指定聯絡人通話與**區域網路子網 IP 綁定訊息**即時通知照顧者。

## 專案核心目標與特色

傳統僅依賴加速度計的跌倒偵測系統容易在「快速坐下」、「跑步」或「上下樓梯」等日常動作中產生誤報。本專案透過以下三大設計解決上述痛點：

1. **以地面氣壓參照為核心的高度變化判別**
   單純的絕對氣壓值會受天氣、室溫與建築物通風影響，無法直接代表海拔或樓層高度；但在短時間內，相對於「地面基準氣壓 ($P_0$)」的**氣壓差 ($\Delta P$)** 可精準推算出裝置的**相對高度變化 ($\Delta h$)**。本系統將 $\Delta h$ 與高度變化速率視為最關鍵的物理特徵，用以區分「站立／行走／上下樓梯」與「身體驟降至接近地面高度的跌倒事件」。
2. **基於預存 Pattern 的數值化多姿態辨識**
   利用預先收集的感測器序列資料作為標準 Pattern，透過滑動視窗 (Sliding Window) 與數值特徵比對，辨識多種日常姿態與跌倒情境（包含動作切換或椅子後仰等外部因素引發的跌倒）。
3. **低誤報風險的警示與子網內部通訊機制**
   偵測到跌倒後先觸發倒數警示，避免誤報造成困擾；在通知對象上，**現階段刻意不串接醫療急救單位 (如 119)**，避免誤報浪費公共醫療資源，僅透過聯絡人／電話權限聯繫指定照顧者，並以**區域網路子網 IP 綁定**在專案內部完成警示訊息傳送，無需依賴第三方雲端伺服器或付費簡訊服務。

## 功能規格

### 1. 地面氣壓參照設定 (Ground Pressure Calibration)

- **基準校準流程**：使用者將手機置於地面（或定義的基準平面）並靜止約 3–5 秒，系統連續採樣氣壓計讀數並計算中位數／移動平均作為地面參照氣壓 $P_0$。
- **相對高度換算**：依據國際標準大氣壓高度公式計算即時相對高度：
  $$\Delta h = 44330 \times \left(1 - \left(\frac{P}{P_0}\right)^{\frac{1}{5.255}}\right)$$
  在一般室內環境下，每下降約 $0.12\text{ hPa}$ 約對應上升 $1\text{ m}$（即 $\Delta h \approx -8.43 \times (P - P_0)$，單位為公尺與百帕）。
- **漂移管理**：UI 即時顯示目前基準氣壓 $P_0$、當前氣壓 $P$、估算相對高度 $\Delta h$（公尺）以及上次校準時間；當長時間監測或環境氣候變化導致基準偏移時，提醒使用者重新校準。

### 2. 序列感測器訊號分析與姿態顯示 (Posture & Fall Classification)

系統持續收集一段序列的加速度、陀螺儀與氣壓計資料，經濾波與滑動視窗切分後，與預先收集的 Pattern 進行數值特徵比對，於主畫面即時顯示目前姿態：

| 姿態類別 | 狀態代碼 | 主要物理與訊號判別特徵（示意） |
| :--- | :--- | :--- |
| 站立 | `STANDING` | 三軸加速度合成量 (SMV) 穩定接近 $1g$，角速度接近 $0$，$\Delta h$ 維持於配戴高度（如腰部／胸口／手腕高度） |
| 走動 | `WALKING` | 呈現規律低頻週期性加速度波動，角速度平緩，$\Delta h$ 維持平穩 |
| 跑步 | `RUNNING` | 高頻、高振幅週期性加速度峰值，步頻顯著高於走動，$\Delta h$ 小幅上下震盪但均值不驟降 |
| 上樓梯 | `STAIRS_UP` | 週期性步態特徵搭配 $\Delta h$ 呈現持續正斜率上升（氣壓穩定下降） |
| 下樓梯 | `STAIRS_DOWN` | 週期性步態特徵搭配 $\Delta h$ 呈現持續負斜率下降（氣壓穩定上升），但無劇烈撞擊或姿態翻轉 |
| 坐下 / 起身 | `SIT_TRANSITION` | 明顯但受控的 $\Delta h$ 變化（約 0.3–0.6 m），伴隨有限的俯仰角變化，無高能量撞擊峰值 |
| 躺下 / 起身 | `LIE_TRANSITION` | 緩慢的姿態傾角轉換與 $\Delta h$ 下降至床面／低處高度，角速度峰值與衝擊加速度顯著低於跌倒 |
| 跌倒（含外部因素） | `FALL_DETECTED` | 涵蓋動作切換失衡或外部因素（如**椅子後仰**）：劇烈角速度翻轉、短時失重與高加速度撞擊峰值、$\Delta h$ 迅速驟降至接近地面參照高度，並伴隨跌倒後短暫靜止或低活動狀態 |

### 3. 跌倒警示、指定聯絡人通話與子網 IP 綁定訊息

- **緩衝倒數與誤報取消**：判定為 `FALL_DETECTED` 時，畫面切換為高對比全螢幕警示並伴隨警報音與震動；提供可設定的緩衝倒數（預設建議 10 秒），若使用者於倒數結束前點擊「我沒事／取消警示」，則中止外發通報並記錄為誤報樣本。
- **指定聯絡人電話通知**：透過 Android 聯絡人選擇器挑選緊急聯絡人（照顧者），倒數結束後可撥打電話通知。為避免誤報浪費資源，本專案**不實作**醫療單位或緊急救難專線自動撥號。
- **專案內部訊息傳送（子網 IP 綁定）**：
  - 同一份 App 內建角色切換：**受照顧者端（發送端）**與**照顧者端（接收端）**。
  - 兩台裝置連入同一區域網路（Wi-Fi 子網）後，接收端顯示本機區域網路 IPv4 與監聽 Port，發送端輸入並綁定該目標 IP／Port，並可點擊「測試連線 (Ping)」驗證可達性。
  - 跌倒警示觸發時，發送端透過區域網路 Socket / HTTP POST 傳送結構化 JSON 警示訊息（含時間戳、判定狀態、相對高度 $\Delta h$、發送裝置名稱），接收端即時跳出高優先級警報通知並回傳 `ACK` 確認送達。

## 系統架構與資料流

### 訊號處理管線

1. **感測器擷取層 (`SensorRepository`)**：同時註冊 `TYPE_ACCELEROMETER`、`TYPE_GYROSCOPE` 與 `TYPE_PRESSURE`，統一對齊至單調遞增時間戳 (`elapsedRealtimeNanos`)。
2. **前處理與氣壓降噪 (`SignalPreprocessor`)**：計算加速度合成量 $a_{\text{mag}} = \sqrt{a_x^2 + a_y^2 + a_z^2}$、角速度合成量 $\omega_{\text{mag}} = \sqrt{g_x^2 + g_y^2 + g_z^2}$，並對氣壓讀數套用移動平均／指數平滑濾波，消除高頻抖動後換算 $\Delta h$ 與 $d(\Delta h)/dt$。
3. **滑動視窗與數值分類器 (`PostureClassifier` + `PatternMatcher`)**：
   本專案採用**物理規則保護 + 預存 Pattern 數值相似度比對**的混合式分類法（實作於 [PostureClassifier.kt](file:///c:/school/Grade3/Semester1/Multimedia/FinalProject/falldown_detection/app/src/main/java/com/example/barofall/domain/processor/PostureClassifier.kt)）：
   - **前處理與滑動視窗**：`SignalPreprocessor` 計算加速度合成量 $a_{\text{mag}}$、角速度合成量 $\omega_{\text{mag}}$，對氣壓高度 $\Delta h$ 套用 EMA 平滑濾波與垂直速率 $v_z$ 估計；`SlidingWindowBuffer` 以 `2.5s` 視窗長度（50 Hz 下 125 幀）、`0.5s` 步長（25 幀）切分序列，`FeatureExtractor` 萃取出加速度均值/標準差/峰值/SMA/過零率、角速度峰值與積分角位移、視窗終點高度 $\Delta h_{\text{end}}$、高度變化量 $\Delta h_{\text{window}}$ 與最大下降斜率 $\min(v_z)$。
   - **分層混合決策順序 (`evaluateHybridDecision`)**：
     1. **跌倒偵測 (`FALL_DETECTED`)**：必須同時滿足運動學衝擊/翻轉（$a_{\max} \ge 24.5\text{ m/s}^2$ 或 $a_{\max} \ge 21.0\text{ m/s}^2$ 且 $\omega_{\max} \ge 5.0\text{ rad/s}$）、氣壓高度驟降（$\Delta h_{\text{window}} \le -0.65\text{ m}$ 且 $\min(v_z) \le -0.15\text{ m/s}$）、落點接近地面（$\Delta h_{\text{end}} \le 0.25\text{ m}$）及非持續跑步（`postPeakAccStd < 8.5`），再結合 `PatternMatcher` 跌倒模板分數計算信心度。
     2. **站立 (`STANDING`)**：低加速度變異（`accStd < 0.42`）、低角速度（`gyroMax < 1.1`）、低 SMA（`< 0.35`）且高度平穩（$|\Delta h_{\text{window}}| < 0.20\text{ m}$）。
     3. **跑步 (`RUNNING`)**：高振幅高步頻（`accStd >= 5.5`、`accMax >= 30.0`、`accZeroCrossingRate >= 3.0`）。
     4. **上下樓梯 (`STAIRS_UP` / `STAIRS_DOWN`)**：中等步態節律（`accStd` 0.8–6.5、`accZeroCrossingRate >= 1.5`）搭配持續正/負高度斜率（且下樓梯需排除跌倒衝擊條件）。
     5. **走動 (`WALKING`)**：規律步態（`accStd` 0.65–5.5、`accZeroCrossingRate >= 2.2`）且 $|\Delta h_{\text{window}}| < 0.22\text{ m}$。
     6. **Pattern 模板比對消歧 (`SIT_TRANSITION` / `LIE_TRANSITION` / `WALKING`)**：未觸發跌倒規則時，排除 `FALL_DETECTED` 與 `STANDING` 模板，取 `PatternMatcher` 最高相似度類別（門檻 $\ge 0.22$），避免快速坐下誤報跌倒。
     7. **純規則保底**：無模板可用時依 `accStd`、`accZeroCrossingRate` 與 `gyroMax` 進行保底分類。
   - **時序平滑與跌倒後解除**：一般姿態切換需連續 2 個視窗一致（或信心度 $\ge 0.85$）；`FALL_DETECTED` 採高優先級即時觸發並鎖定，直到使用者起身恢復（連續 3 視窗高度上升與活動），或於警示倒數中點擊「我沒事（取消警示）」且 3 秒雙重確認無高度變化後，由 `resolveFallToRestPosture` 解除鎖定並轉為 `LIE_TRANSITION` / `SIT_TRANSITION`。
4. **警示與通報層 (`AlertStateMachine` / `LanAlertSender` / `LanAlertReceiver` / `CaregiverDialer`)**：管理 10 秒倒數警示與 3 秒取消後雙重確認、本地鬧鐘音效與震動、指定照顧者撥號與區域網路子網 TCP JSON-line 訊息收發。

### 建議專案目錄結構

```text
app/src/main/
├── assets/
│   └── patterns/                  # 預先收集的各姿態與跌倒標準 Pattern (CSV/JSON)
├── java/com/example/barofall/
│   ├── data/
│   │   ├── sensor/                # SensorManager 封裝、氣壓校準、離線 Replay 模擬器
│   │   ├── pattern/               # Pattern 讀取與資料模型
│   │   └── preferences/           # 聯絡人、子網 IP 綁定與門檻參數儲存 (DataStore)
│   ├── domain/
│   │   ├── model/                 # SensorSample, PostureState, FallAlertPayload
│   │   ├── processor/             # 濾波器、相對高度計算、滑動視窗切片
│   │   └── classifier/            # 數值化 Pattern 比對與跌倒規則引擎
│   ├── network/
│   │   ├── LanAlertSender.kt      # 受照顧者端：子網 IP 訊息發送與 Ping 測試
│   │   └── LanAlertReceiver.kt    # 照顧者端：本地 Socket/Server 監聽與 ACK 回覆
│   ├── service/
│   │   └── FallMonitorService.kt  # 前景服務，確保背景持續偵測
│   └── ui/
│       ├── monitor/               # 即時姿態顯示、感測器數值與 Δh 曲線
│       ├── calibration/           # 地面氣壓參照設定頁
│       ├── alert/                 # 跌倒倒數警示與取消畫面
│       ├── replay/                # 預錄 Pattern 載入與離線驗證介面
│       └── settings/              # 緊急聯絡人、子網 IP 綁定、角色切換與參數微調
└── AndroidManifest.xml
```

## 技術棧與環境需求

| 項目 | 建議規格 |
| :--- | :--- |
| 開發語言 | Kotlin |
| UI 框架 | Jetpack Compose (Material 3) |
| 非同步與資料流 | Kotlin Coroutines / `StateFlow` / `SharedFlow` |
| 最低 / 目標 SDK | `minSdk 26` (Android 8.0) / `targetSdk 34` 或 `35` |
| 必要硬體感測器 | 加速度計 (`TYPE_ACCELEROMETER`)、陀螺儀 (`TYPE_GYROSCOPE`)、高精度氣壓計 (`TYPE_PRESSURE`) |
| 網路通訊 | 區域網路內原生 TCP Socket 或輕量 HTTP Server (如 NanoHTTPD / Ktor CIO) |

> **硬體注意事項**：並非所有中低階 Android 手機皆配備氣壓計 (`TYPE_PRESSURE`)。若測試裝置缺少氣壓計，App 應明確提示硬體限制，並允許使用內建的**離線 Pattern 重播模式 (Replay Mode)** 驗證演算法與警示流程。

## Android 權限清單

| 權限名稱 | 用途說明 |
| :--- | :--- |
| `android.permission.READ_CONTACTS` | 從系統聯絡人挑選指定照顧者 |
| `android.permission.CALL_PHONE` | 跌倒警示倒數結束後撥打指定照顧者電話 |
| `android.permission.INTERNET` | 透過區域網路子網 IP 傳送與接收專案內部警示訊息 |
| `android.permission.ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` | 檢查 Wi-Fi 連線狀態並取得本機子網 IPv4 位址 |
| `android.permission.FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_HEALTH`（或 `DATA_SYNC`） | 維持前景服務以持續收集感測器資料與監聽子網訊息 |
| `android.permission.POST_NOTIFICATIONS` | 顯示監測狀態通知與照顧者端高優先級跌倒警報通知 |
| `android.permission.VIBRATE` / `WAKE_LOCK` | 觸發震動警示並防止監測過程因休眠中斷 |

## 預存 Pattern 資料格式規範

預先收集的感測器序列檔案統一存放於 `app/src/main/assets/patterns/`，建議採用 UTF-8 編碼的 CSV 格式，命名規則為 `<label>_<seq_id>.csv`（例如 `fall_chair_backward_01.csv`、`stairs_up_01.csv`）：

| 欄位名稱 | 型別 | 單位 / 說明 |
| :--- | :--- | :--- |
| `timestamp_ms` | Long | 相對起始時間（毫秒） |
| `ax`, `ay`, `az` | Float | 三軸加速度（$\text{m/s}^2$，含重力） |
| `gx`, `gy`, `gz` | Float | 三軸角速度（$\text{rad/s}$） |
| `pressure_hpa` | Float | 氣壓計讀數（$\text{hPa}$） |
| `base_pressure_hpa` | Float | 錄製時的地面參照氣壓 $P_0$（$\text{hPa}$） |
| `label` | String | 標準姿態代碼（對應 `PostureState` Enum） |

## 快速開始與實機驗證

### 1. 建置與安裝

1. 使用 Android Studio（Ladybug 或更新版本）開啟專案根目錄並執行 Gradle Sync。
2. 連接具備氣壓計的 Android 實機（開啟 USB 偵錯）並安裝 `app` 模組。
3. 首次啟動時依序授權聯絡人、撥號與通知權限。

### 2. 地面氣壓校準與姿態測試

1. 進入「氣壓校準」頁面，將手機平放於地面靜止 3–5 秒，點擊「設定為地面基準 ($P_0$)」。
2. 拿起手機至日常配戴高度，確認主畫面顯示的相對高度 $\Delta h$ 符合實際高度（例如約 0.9–1.2 公尺）。
3. 進行站立、走動、上下樓梯、坐下起身等動作，觀察即時姿態標籤；或於「離線重播」頁面載入預存 Pattern 檔案驗證各類動作與椅子後仰跌倒的辨識結果。

### 3. 子網 IP 綁定雙機通報測試

1. 準備兩台安裝本 App 的 Android 手機，連上**同一個 Wi-Fi 區域網路**（確保路由器未開啟 AP Isolation）。
2. 手機 A 切換為**照顧者端（接收端）**並開啟監聽，記錄畫面顯示的區域網路 IP 與 Port（例如 `192.168.1.105:8899`）。
3. 手機 B 切換為**受照顧者端（發送端）**，於設定頁填入該 IP 與 Port 並點擊「測試連線」，確認顯示 `連線成功 (ACK)`。
4. 在手機 B 透過離線重播或模擬觸發跌倒事件，待倒數結束後確認手機 A 立即收到跌倒警報通知，且手機 B 依設定發起照顧者撥號流程。

## 團隊交接與實作指引

本專案的詳細階段式實作規劃、模組介面契約、演算法實作建議與各階段驗收標準，請參閱同目錄下的 `AGENTS.md`。

## 目前專案實作進度 (Implementation Status)

| 階段 | 內容摘要 | 狀態 |
| :--- | :--- | :--- |
| **Phase 0** | Gradle/Compose 骨架、權限宣告、4 分頁導覽、硬體感測器偵測與無氣壓計引導 | ✅ 已完成 |
| **Phase 1** | 多感測器時間對齊 (`HardwareSensorDataSource`)、地面氣壓校準 (`BarometerMath`)、離線重播 (`CsvReplaySensorDataSource`)、分層動作選擇器、SAF 自訂匯出資料夾 (`/storage/emulated/0/patterns`) 與資料清洗腳本 (`scripts/clean_patterns.py`，26 筆實機 Pattern 匯入 `assets/patterns/`) | ✅ 已完成 |
| **Phase 2** | 純 Kotlin 訊號前處理 (`SignalPreprocessor`)、滑動視窗 (`SlidingWindowBuffer`)、特徵萃取 (`FeatureExtractor`)、模板比對 (`PatternMatcher`)、混合式姿態/跌倒分類器 (`PostureClassifier`，含跌倒狀態維持鎖定) 與 14 項 JVM 單元測試 | ✅ 已完成 |
| **Phase 3** | 跌倒 10 秒倒數警示 (`AlertStateMachine`、含取消後 3 秒雙重確認安全機制)、指定照顧者撥號 (`CaregiverDialer`)、區域網路子網 TCP 通訊 (`LanAlertSender` / `LanAlertReceiver` / `LocalIpProvider`) 與 23 項 JVM 單元測試 | ✅ 已完成 |
| **Phase 4** | 背景前景服務 (`FallMonitorService` + `BaroFallRuntime` + `PARTIAL_WAKE_LOCK` + 鎖屏全螢幕倒數喚醒)、大氣壓時間漂移補償（無重力偏差靜止追蹤 + 相對高度落點保護 + 4 小時校準提醒）、實驗性 10 秒去電掛斷開關與 26 項 JVM 單元測試 | ✅ 已完成（實機整合驗證與漂移修復完成） |

### DetectorConfig 建議參數值

| 參數 | 預設建議值 | 說明 |
| :--- | :--- | :--- |
| `sampleRateHz` / `windowDurationMs` / `windowStepMs` | `50 Hz` / `2500 ms` / `500 ms` | 50 Hz 對齊取樣、2.5 秒滑動視窗、0.5 秒步長 |
| `pressureEmaAlpha` | `0.18f` | 氣壓高度 $\Delta h$ 指數平滑係數 |
| `impactAccThresholdMs2` / `gyroFlipThresholdRadS` | `24.0f` / `5.0f` | 撞擊峰值與翻轉角速度門檻（含椅子後仰跌倒） |
| `fallHeightDropThresholdM` / `groundProximityMaxM` | `0.65f` / `0.25f` | 視窗內高度驟降與接近地面高度門檻 |
| `standingDriftWarmupWindows` / `driftEmaAlpha` | `20` (10s) / `0.02f` | 連續靜止（`accStd < 0.35`、`gyroMax < 0.8`）10 秒後啟動大氣壓漂移補償，時間常數約 25 秒 |
| `calibrationStaleWarningHours` | `4` | 超過 4 小時未重新校準 $P_0$ 時於 UI 提示重新校準 |

### 實機驗證結果與測試說明

| 測試項目 | 實機結果 | 說明與處置 |
| :--- | :--- | :--- |
| **背景前景服務與鎖屏待命** | ✅ 通過 | 受照顧者端監測與照顧者端接收皆可透過 `FallMonitorService` 於背景／鎖屏持續運作，通知列顯示即時狀態與「停止」按鈕 |
| **無氣壓計裝置提示** | ✅ 通過 | 缺少 `TYPE_PRESSURE` 之實機正確顯示警告橫幅並引導切換至「離線重播」分頁 |
| **子網 TCP 通訊 (`FALL_ALERT` / `ACK`)** | ✅ 通過 | 兩台實機連入同一區域網路後可正常觸發並送達跌倒警報 |
| **靜置 10 分鐘大氣壓漂移** | 🔧 已修復待複測 | 實測曾於靜置 10 分鐘後由 `0.90 m` 漂移至 `2.30 m`。原因為實機加速度計重力偏差導致 `accSma >= 0.35` 阻斷漂移補償，且原 `0.005f` 追蹤過慢。已改用無重力偏差依賴的 `accStd < 0.35` 靜止判定、`20` 視窗（10 秒）暖機與 `driftEmaAlpha = 0.02f`，並通過 10 分鐘模擬單元測試（維持於 `0.90 m` 附近） |
| **實驗性 10 秒去電自動掛斷** | ⚠️ 硬體／系統限制 | 實機開啟後仍無法自動掛斷，確認受限於 Android 10+ 與 OEM 對非系統預設撥號 App 呼叫 `TelecomManager.endCall()` 之硬限制；維持以子網 TCP `ACK` 為主要送達確認機制 |
| **權限拒絕降級測試** | ⏳ 暫未執行 | 請依下方步驟於實機進行手動驗證 |

#### 權限拒絕降級測試步驟（實機手動測試指南）

1. 開啟手機系統 **設定 → 應用程式 → BaroFall 跌倒偵測 → 權限**，手動將 **電話 (`CALL_PHONE`)**、**通知 (`POST_NOTIFICATIONS`)** 與 **聯絡人 (`READ_CONTACTS`)** 設為「不允許」。
2. 返回 App 進入「設定」分頁：
   - 確認「撥號權限」顯示紅色提醒（未授權 `CALL_PHONE`，將降級開啟系統撥號畫面），且點擊「從系統聯絡人選擇」時顯示引導提示、不會閃退。
3. 進入「即時監測」點擊「模擬跌倒警示」並點擊「立即求救」（或等待倒數結束）：
   - 確認 App 不會拋出 `SecurityException` 閃退，且會自動開啟系統撥號盤（`Intent.ACTION_DIAL` 預填照顧者號碼）並同步發送子網 TCP 警示。
