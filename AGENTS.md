# AGENTS.md — 階段式實作計畫與工程交接指引

本文件提供給接手實作的開發者與 AI Coding Agents，完整定義本 Android 跌倒偵測與姿態辨識 App 的架構邊界、不可違反的限制條件、介面契約與分階段實作任務。執行時請**嚴格依 Phase 順序推進**，每完成一個 Phase 必須通過該階段的驗收標準後再進入下一階段。

## 專案目標與開發紅線 (Guardrails)

接手實作前，必須遵守以下核心約束：

1. **相對地面氣壓高度變化 ($\Delta h$) 是核心判別特徵**：不可將演算法簡化為「只看加速度峰值」的跌倒偵測。所有姿態分類與跌倒判斷邏輯都必須將地面參照氣壓 $P_0$ 換算出的 $\Delta h$ 與高度變化率 $d(\Delta h)/dt$ 納入必要因子。
2. **禁止串接醫療急救單位**：不可預設或自動撥打 119、112 或任何醫療院所號碼，也不得串接醫療通報 API，避免測試或誤報浪費公共資源。緊急聯絡僅限使用者透過聯絡人權限自行指定的照顧者。
3. **警示訊息必須在專案內部以子網 IP 綁定實現**：禁止依賴外部付費 SMS API、Firebase Cloud Messaging (FCM) 或第三方雲端後端來實作跌倒文字警示。必須在區域網路內透過 IP 綁定直接進行裝置對裝置 (Device-to-Device) 通訊。
4. **必須支援預存 Pattern 的數值分析與離線重播 (Replay)**：演算法層必須與硬體 `SensorManager` 解耦，讓同一套分析管線同時接受「即時感測器串流」與「預存 Pattern CSV 重播串流」，確保可重現測試與自動化單元測試。
5. **執行緒安全**：感測器濾波、滑動視窗特徵萃取、Pattern 比對與網路 I/O 嚴禁在 Main Thread 執行，須統一使用 Kotlin Coroutines (`Dispatchers.Default` / `Dispatchers.IO`)。

## 技術選型與模組邊界

| 層級 | 建議實作方式 | 職責說明 |
| :--- | :--- | :--- |
| 語言與建置 | Kotlin + Gradle Kotlin DSL (`minSdk 26`, `targetSdk 34+`) | 確保現代權限模型與 Coroutines 支援 |
| UI 層 | Jetpack Compose + Material 3 + ViewModel | 響應式呈現即時姿態、$\Delta h$、氣壓校準與倒數警示 |
| 感測器層 | `SensorManager` (`TYPE_ACCELEROMETER`, `TYPE_GYROSCOPE`, `TYPE_PRESSURE`) | 擷取原始讀數、統一時間軸、提供 `Flow<SensorFrame>` |
| 訊號與演算法層 | Pure Kotlin 模組（無 Android Framework 依賴） | 氣壓高度換算、濾波、滑動視窗、Pattern 數值比對與狀態機，方便 JVM Unit Test |
| 本地儲存 | Jetpack DataStore (Preferences) | 儲存地面基準氣壓 $P_0$、緊急聯絡人資訊、綁定目標 IP/Port、角色模式與可調門檻 |
| 子網通訊層 | 原生 `java.net.ServerSocket` / `Socket`（或輕量 TCP JSON Line Protocol） | 實作發送端與接收端連線測試 (`PING`/`ACK`) 與跌倒警報傳送 (`FALL_ALERT`) |
| 背景服務 | `ForegroundService` | 鎖屏或切換 App 時維持感測器監測與子網監聽 |

## 共用資料模型與介面契約 (Contracts)

為了避免各階段介面不一致，請在 Phase 0–1 先確立以下核心型別：

### 1. 姿態列舉 (`PostureState`)

```kotlin
enum class PostureState {
    UNKNOWN,
    STANDING,          // 站立
    WALKING,           // 走動
    RUNNING,           // 跑步
    STAIRS_UP,         // 上樓梯
    STAIRS_DOWN,       // 下樓梯
    SIT_TRANSITION,    // 坐下 / 起身
    LIE_TRANSITION,    // 躺下 / 起身
    FALL_DETECTED      // 跌倒（含動作切換失衡與椅子後仰等外部因素）
}
```

### 2. 對齊後的感測器幀 (`SensorFrame`)

```kotlin
data class SensorFrame(
    val timestampMs: Long,
    val ax: Float,
    val ay: Float,
    val az: Float,
    val gx: Float,
    val gy: Float,
    val gz: Float,
    val pressureHpa: Float
)
```

### 3. 子網 IP 綁定訊息協定 (JSON over TCP，每筆以 `\n` 結尾，預設 Port `8899`)

| 訊息類型 | 方向 | JSON Payload 範例 |
| :--- | :--- | :--- |
| 連線測試 | 發送端 -> 接收端 | `{"type":"PING","senderName":"UserPhone","timestampMs":1734000000000}` |
| 跌倒警示 | 發送端 -> 接收端 | `{"type":"FALL_ALERT","senderName":"UserPhone","posture":"FALL_DETECTED","relativeAltitudeM":0.12,"confidence":0.91,"timestampMs":1734000005000}` |
| 確認回覆 | 接收端 -> 發送端 | `{"type":"ACK","refType":"FALL_ALERT","receiverName":"CaregiverPhone","timestampMs":1734000005120}` |

## 階段式實作計畫 (Phased Implementation Plan)

> **目前進度快照（2026-12-16）**：**Phase 0–4 已實作完成並通過 JVM 單元測試（26/26）與 `assembleDebug`**。
> - `DetectorConfig` 目前預設：`gyroFlipThresholdRadS = 5.0f`、`fallHeightDropThresholdM = 0.65f`、`groundProximityMaxM = 0.25f`、`standingDriftWarmupWindows = 20`（10s）、`driftEmaAlpha = 0.02f`、`calibrationStaleWarningHours = 4`。
> - 實機驗證回饋：後台前景服務與鎖屏待命可用、無氣壓計實機提示可用、子網 TCP 警報正常觸發；實驗性去電自動掛斷受限於 Android 10+／OEM 硬限制無法生效；靜置 10 分鐘漂移問題（`0.90m -> 2.30m`）已定位為加速度計重力偏差阻斷補償且追蹤過慢，已於 `PostureClassifier` 與 `DetectorConfig` 修復。

### Phase 0：專案骨架、權限管理與基礎 UI 導覽（✅ 已完成）

**目標**：建立可編譯執行的 Android 專案基礎架構、導覽介面與完整權限／硬體檢查流程。

**實作任務**：
1. 建立 Gradle 專案並設定依賴（Compose Material 3、Navigation Compose、Coroutines、DataStore、Kotlinx Serialization、JUnit 5 / MockK）。
2. 在 `AndroidManifest.xml` 宣告必要權限：`READ_CONTACTS`、`CALL_PHONE`、`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`FOREGROUND_SERVICE`、`POST_NOTIFICATIONS`、`VIBRATE`、`WAKE_LOCK`。
3. 建立 4 個主要分頁導覽：
   - **即時監測 (Monitor)**：顯示目前姿態、相對高度 $\Delta h$、感測器狀態與開始／停止監測按鈕。
   - **氣壓校準 (Calibration)**：地面氣壓基準 $P_0$ 設定與校準狀態。
   - **離線重播 (Replay)**：載入 `assets/patterns/` 內的測試序列進行驗證。
   - **設定 (Settings)**：角色切換（受照顧者端／照顧者端）、緊急聯絡人設定、子網 IP 綁定與門檻參數調整。
4. 實作啟動時硬體偵測：檢查裝置是否具備 `TYPE_ACCELEROMETER`、`TYPE_GYROSCOPE`、`TYPE_PRESSURE`；若缺少氣壓計，顯示清楚提示banner，並引導使用離線重播模式。

**驗收標準**：
- `./gradlew assembleDebug` 編譯成功無錯誤。
- 四個分頁可正常切換，權限請求與拒絕後的引導文案皆正確運作。

### Phase 1：感測器擷取管線、地面氣壓校準與離線重播引擎（✅ 已完成）

**目標**：完成穩定的多感測器同步擷取、精準的地面氣壓參照校準，以及可餵入預存 Pattern 的重播模擬器。

**實作任務**：
1. 定義 `SensorDataSource` 介面，輸出 `Flow<SensorFrame>`，並實作兩個來源：
   - `HardwareSensorDataSource`：註冊加速度計與陀螺儀（建議 `SENSOR_DELAY_GAME`，約 50 Hz）以及氣壓計（依硬體支援最高頻率，約 5–25 Hz）。因三者回報頻率不同，使用最新值保持 (Zero-Order Hold) 或線性插值以固定週期（例如 20 ms / 50 Hz）對齊成 `SensorFrame`。
   - `CsvReplaySensorDataSource`：讀取 `assets/patterns/*.csv`，支援原速重播 (1x) 與快速重播，用於開發除錯與展示。
2. 實作**地面氣壓校準模組 (`BarometerCalibrator`)**：
   - 使用者點擊「開始地面校準」後，收集 3–5 秒內的氣壓樣本，去除頭尾極端值（Trimmed Mean 或 Median）得出 $P_0$ 並持久化至 DataStore。
   - 實作相對高度轉換函式：
     $$\Delta h(P, P_0) = 44330 \times \left(1 - \left(\frac{P}{P_0}\right)^{\frac{1}{5.255}}\right)$$
   - 在校準畫面即時顯示當前氣壓、基準氣壓 $P_0$、當前估算 $\Delta h$（精確至小數點後兩位）與上次校準時間；若未曾校準，主畫面顯示提醒並鎖定（或警告）即時偵測準確度。
3. （選配但強烈建議）在離線重播頁新增簡易「錄製並匯出 CSV」按鈕，方便團隊直接用實機補錄新動作 Pattern（如椅子後仰跌倒）。

**驗收標準**：
- 將手機置於地面校準後，舉高至桌面（約 0.7–0.8 m）與胸口（約 1.2–1.3 m），$\Delta h$ 讀數穩定且誤差在氣壓計物理容許範圍內（約 $\pm 0.15\text{ m}$）。
- 可成功載入範例 CSV 並於 Monitor 畫面即時觀察到重播的數值變化。
- 撰寫 JVM 單元測試驗證氣壓轉高度公式與 CSV 解析器。

### Phase 2：數值化訊號前處理與 Pattern 姿態／跌倒辨識引擎（✅ 已完成）

**目標**：在純 Kotlin Domain 層實作可測試、可調參的訊號分析與多姿態分類引擎，準確輸出所有指定姿態與跌倒狀態。

**實作任務**：
1. **訊號前處理 (`SignalPreprocessor`)**：
   - 計算加速度合成量 $a_{\text{mag}}$ 與去重力線性加速度估計。
   - 計算角速度合成量 $\omega_{\text{mag}}$。
   - 對氣壓高度 $\Delta h$ 套用平滑濾波（如 Exponential Moving Average, $\alpha \in [0.1, 0.25]$，或移動中位數濾波），並計算視窗內高度變化量 $\Delta h_{\text{window}} = \Delta h_{\text{end}} - \Delta h_{\text{start}}$ 與垂直速率 $v_z = d(\Delta h)/dt$。
2. **滑動視窗切分 (`SlidingWindowBuffer`)**：
   - 預設視窗長度 `2.5s`（50 Hz 下為 125 幀），步長 `0.5s`（25 幀），參數集中於 `DetectorConfig` 以便日後微調。
3. **特徵萃取與 Pattern 數值比對 (`PatternMatcher` + `PostureClassifier`)**：
   - 萃取每個視窗的數值特徵向量：
     - 加速度特徵：$a_{\text{mag}}$ 均值、標準差、最大值 (Impact Peak)、最小值 (Free-fall Dip)、能量 (SMA) 與主頻／過零率。
     - 陀螺儀特徵：$\omega_{\text{mag}}$ 峰值、積分角位移（偵測身體翻轉，對**椅子後仰**與側翻跌倒極為關鍵）。
     - 氣壓高度特徵：視窗終點相對地面高度 $\Delta h_{\text{end}}$、視窗高度差 $\Delta h_{\text{window}}$、最大下降斜率 $\min(v_z)$。
   - 載入 `assets/patterns/` 中預先收集的標準 Pattern 計算標準化特徵模板（或 Z-normalized 序列），透過加權歐氏距離 / Cosine Similarity / DTW 計算與各姿態模板的相似度分數。
   - 建立**混合式決策層（Pattern 相似度 + 物理規則保護）**：
     - **跌倒判別 (`FALL_DETECTED`)**：需同時滿足（或高信心符合跌倒 Pattern）：(a) 明顯姿態翻轉或撞擊峰值（涵蓋椅子後仰時的角速度突變 + 撞擊）；(b) 相對高度顯著下降（$\Delta h_{\text{window}} < -\theta_{\text{drop}}$）且落點接近地面基準高度（$\Delta h_{\text{end}} < \theta_{\text{ground}}$）；(c) 撞擊後短暫靜止或低活動確認（Post-fall Inactivity，約 1–2 秒），藉此大幅降低跑步、跳躍或快速坐下的誤報。
     - **上下樓梯判別 (`STAIRS_UP` / `STAIRS_DOWN`)**：結合步態週期性與持續的 $\Delta h$ 正／負斜率。
     - **坐下／躺下切換 (`SIT_TRANSITION` / `LIE_TRANSITION`)**：高度下降但無高撞擊峰值與劇烈角速度失控。
   - 加入狀態平滑器（例如連續 2 個視窗一致才切換一般姿態；但 `FALL_DETECTED` 採高優先級即時觸發）。
4. **Monitor UI 整合**：即時顯示辨識結果大標籤、信心分數、$\Delta h$ 高度條與最近 5 筆姿態變化紀錄。

**驗收標準**：
- 撰寫自動化 JVM 單元測試，載入各類別（站立、走動、跑步、上下樓梯、坐下起身、躺下起身、一般跌倒、椅子後仰跌倒）的預存 Pattern，驗證輸出之 `PostureState` 符合預期。
- 確認「快速坐下」與「下樓梯」不會誤觸 `FALL_DETECTED`。
- 所有演算法門檻參數皆集中於 `DetectorConfig`，無散落於程式碼中的 Magic Numbers。

### Phase 3：跌倒警示流程、聯絡人通話與子網 IP 綁定訊息系統（✅ 已完成）

**目標**：完成完整的跌倒應變閉環（警示倒數 -> 誤報取消 -> 撥打指定照顧者電話 + 區域網路訊息推播）。

**實作任務**：
1. **跌倒警示狀態機 (`AlertStateMachine`)**：
   - 狀態流轉：`IDLE` -> `MONITORING` -> `FALL_COUNTDOWN`（預設 10 秒倒數）-> `ALERT_DISPATCHED`。
   - 進入 `FALL_COUNTDOWN` 時：顯示全螢幕高對比警示畫面、播放本地警報音效 (`AudioManager` / `MediaPlayer`) 並持續震動 (`Vibrator`)。
   - 使用者點擊「取消警示（誤報）」立即回到 `MONITORING` 並停止音效震動；點擊「立即求救」則跳過倒數直接進入 `ALERT_DISPATCHED`。
2. **緊急聯絡人與電話撥號**：
   - 於設定頁整合 `ActivityResultContracts.PickContact()`（搭配 `READ_CONTACTS`）讓使用者挑選照顧者，儲存姓名與電話號碼至 DataStore。
   - 進入 `ALERT_DISPATCHED` 時，若已授權 `CALL_PHONE` 且開啟自動撥號開關，發起 `Intent.ACTION_CALL` 撥打指定照顧者（若未授權 `CALL_PHONE`，降級為 `Intent.ACTION_DIAL` 並於畫面顯示大按鈕）。
   - **再次檢查**：不得內建或呼叫任何醫療單位號碼。
3. **子網 IP 綁定內部訊息模組 (`LanAlertSender` & `LanAlertReceiver`)**：
   - 實作本機區域網路 IPv4 偵測工具（優先過濾出 `wlan0` 的非 loopback IPv4 位址）並顯示於設定頁。
   - **照顧者端（接收端）**：啟動背景 TCP `ServerSocket` 監聽指定 Port（預設 `8899`），解析進來的 JSON 行：
     - 收到 `PING`：立即回覆 `ACK`。
     - 收到 `FALL_ALERT`：立即回覆 `ACK`，並發送高優先級 Android 通知（含音效、震動、受照顧者名稱、時間與 $\Delta h$），同時在 App 內顯示警報對話框。
   - **受照顧者端（發送端）**：允許輸入目標 IP 與 Port 並驗證格式（IPv4 + 1024–65535），提供「測試連線 (Ping)」按鈕顯示 RTT 與連線結果；跌倒觸發時發送 `FALL_ALERT`，設定 3 秒連線逾時並最多重試 3 次，記錄送達狀態（已收到 `ACK` / 傳送失敗）。

**驗收標準**：
- 觸發跌倒後 10 秒倒數內點擊取消，不撥打電話也不發送子網訊息。
- 兩台實機連同一 Wi-Fi，設定子網 IP 綁定後，「測試連線」顯示成功；觸發跌倒待倒數結束後，照顧者端於 2 秒內收到警報通知並回傳 `ACK`，受照顧者端同步執行指定聯絡人撥號流程。
- 目標 IP 離線或錯誤時，App 不可崩潰，須優雅顯示傳送失敗並繼續執行本機警示與電話撥號。

### Phase 4：背景持續監測、參數微調與整合驗證

**目標**：確保 App 在螢幕關閉或退至背景時仍可穩定運作，並完成實機壓力測試與文件同步。

**實作任務**：
1. 實作 `FallMonitorService` (`ForegroundService`)：
   - 受照顧者端開啟監測時啟動前景服務，持有 `PARTIAL_WAKE_LOCK`（僅於監測開啟時），避免螢幕休眠後感測器停止回報。
   - 照顧者端開啟接收待命時，亦以前景服務維持 `LanAlertReceiver` 監聽，避免系統回收 Socket。
2. **實機門檻微調與已知實測問題解法**：
   - **大氣壓時間漂移補償（1m 放置一段時間漂移成 4m）**：
     - **成因**：室內空調開關、天氣變化或氣壓計溫漂會造成 $P$ 緩慢偏移（僅 $0.36\text{ hPa}$ 即可造成約 $3\text{ m}$ 的高度估算誤差）。
     - **可行解法**：(a) 在 `PostureClassifier` 確認連續處於平穩 `STANDING`（低加速度變異、低角速度、$\min/\max$ 高度差極小）超過 30–60 秒時，以極低權重 EMA（如 $\alpha = 0.005$）或視窗中位數緩慢追蹤更新動態基準氣壓 $P_{\text{baseline}}$，或將「地面參照」換算為相對當前站立高度的偏移；(b) 將跌倒判別的「落點接近地面」改為結合**短視窗淨下降量 $\Delta h_{\text{window}}$** 與**近期穩態基準**，降低長時大氣壓漂移對 `isNearGround` 門檻的影響；(c) 同時保留 UI 提醒長時間未校準時建議重新校準 $P_0$。
   - **自動撥號 10 秒無人接聽自動掛斷（平台限制與可行解法）**：
     - **平台限制**：Android 10+（API 29+）對非系統預設撥號 App 限制嚴格；`TelecomManager.endCall()` 需 `ANSWER_PHONE_CALLS` 權限且在部分 OEM 機型對去電無效；此外，標準 `TelephonyManager` 對去電響鈴與對方已接聽皆回報 `CALL_STATE_OFFHOOK`，無法僅靠公開狀態分辨「無人接聽」與「已通話中」，若盲目在 10 秒後掛斷恐誤掛正在通話的求救電話。
     - **可行解法**：若要實作此功能，須 (a) 申請 `ANSWER_PHONE_CALLS` + `READ_PHONE_STATE` 並實作實驗性可選開關（僅在支援 `TelecomManager.endCall()` 且未進入通話時嘗試掛斷），或 (b) 透過 `RoleManager.ROLE_DIALER` / `InCallService` 取得精確去電狀態（`Call.STATE_DIALING` / `STATE_ACTIVE`）後再安全執行 10 秒逾時掛斷；一般模式下建議維持以子網 TCP `FALL_ALERT` + `ACK` 作為主要可程式化送達確認機制。
   - 使用團隊預先收集的完整 Pattern 集與實機測試，微調 `DetectorConfig` 中的高度驟降門檻、撞擊門檻與靜止時間，並記錄最終建議值於程式註解與 `README.md`。
3. **端對端回歸測試清單**：
   - [x] 無氣壓計實機／模擬測試：顯示提示且離線重播可用（實機已驗證）。
   - [x] 地面氣壓校準後重新啟動 App：基準值 $P_0$ 正確保留。
   - [x] 連續執行 8 種姿態與椅子後仰跌倒 Pattern：分類與跌倒觸發正確（26 項 JVM 單元測試通過）。
   - [x] 螢幕關閉狀態下（前景服務運行中）觸發跌倒／待命：可正常維持背景監測／接收並發送子網訊息（實機已驗證）。
   - [ ] 靜置 10 分鐘大氣壓漂移修復實機複測：確認修復後估算高度維持於基準附近（單元測試已通過，待實機複測）。
   - [ ] 撥號與子網訊息權限被拒時：於系統設定撤銷 `CALL_PHONE`／`POST_NOTIFICATIONS`／`READ_CONTACTS` 後觸發警示，確認顯示清楚引導並降級為 `ACTION_DIAL`，不發生 `SecurityException` 閃退（步驟已補充於 `README.md`）。

## 常見實作陷阱與除錯建議 (Known Pitfalls)

- **氣壓計高頻雜訊與冷氣／開關門干擾**：單筆氣壓讀數常見 $\pm 0.05\text{ hPa}$（約 $\pm 0.4\text{ m}$）抖動，務必先做滑動中位數或 EMA 平滑，並以「一段時間視窗的淨高度變化」搭配加速度與陀螺儀共同判定，切勿用單幀氣壓跳動觸發跌倒。
- **Android 14+ 前景服務類型宣告**：`targetSdk 34+` 必須在 `AndroidManifest.xml` 明確宣告 `android:foregroundServiceType` 並搭配對應權限，否則啟動服務會拋出 `MissingForegroundServiceTypeException`。
- **子網通訊失敗排查**：校園 Wi-Fi 或公共熱點常開啟 **AP Isolation（用戶端隔離）**，導致同一子網內的兩台手機無法互通。展示與實機測試時，建議使用**一台手機開啟行動熱點（或自備小型路由器）**讓兩台測試機連入同一子網，確保 Socket 連線穩定。
- **背景啟動 Activity 限制**：Android 10+ 限制背景直接啟動全螢幕 Activity，實作前景服務觸發跌倒警示畫面時，請透過高優先級通知的 `setFullScreenIntent(...)`（並視需要宣告 `USE_FULL_SCREEN_INTENT`）確保鎖屏時能正常跳出倒數取消介面。
