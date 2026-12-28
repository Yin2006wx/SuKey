<!--
SPDX-FileCopyrightText: 2015 - 2026 Rime community & SuKey contributors

SPDX-License-Identifier: GPL-3.0-or-later
-->

# 素鍵 (SuKey)

[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3-blue.svg)](https://www.gnu.org/licenses/gpl-3.0)

**素鍵（SuKey）** 是一款基於 [RIME（中州韻）](https://rime.im) 與 [Trime（同文輸入法）](https://github.com/osfans/trime) 深度重構與優化的極簡、高流暢度、**Material 3** Android 輸入法（獨立套件名 `com.sukey.ime`），兼顧原生極速響應、自然碼／魔然雙拼體驗、完全離線中文語音輸入與嚴格的隱私安全防護。

---

## 核心特性 / Highlights

### 1. Material 3 與極簡鍵盤設計
- **Google Material 3 / Material You 介面**：導入動態色彩（Dynamic Colors）、卡片式主頁儀表板（即時顯示啟用／選中狀態、當前輸入方案與快速測試面板）、全新 Material 3 引導流程與統一設定介面。
- **緊湊現代鍵盤主題 (`modern.trime.yaml`)**：內建淺色與深色雙配色方案（支援自動跟隨系統深淺模式），緊湊鍵高與俐落按鍵間距，單色向量工具列圖示，並提供完整雙拼鍵位提示。
- **重構快捷設定面板**：卡片式選單、清楚顯示當前與目標切換狀態、啟用指示點與多選項彈窗提示。
- **自然碼／魔然雙拼友善**：內建自然碼雙拼方案（`double_pinyin.schema.yaml`），並自動為 `double_pinyin*` 與 `moran*`（魔然）方案匹配雙拼鍵位佈局。

### 2. 框架與核心效能深度優化
- **零開銷按鍵容器 (`KeyContainerView`)**：將原 `ConstraintLayout` 鍵盤按鍵樹替換為 $O(N)$ 絕對座標自定義 `ViewGroup`（`setWillNotDraw(true)`），大幅降低量測與佈局耗時。
- **零主執行緒 JNI 阻塞繪製**：引入 `RimeApi.getCachedRuntimeOption()` 與無阻塞 `RimeConnection.runDirect()`，移除 `KeyView.onDraw()`、狀態廣播與快捷設定開關載入中的主執行緒 `runBlocking` 呼叫。
- **熱路徑零例外與零冗餘排版**：
  - 修復按鍵色票解析空字串觸發數十次 `IllegalArgumentException` 的熱路徑瓶頸；
  - 停靠模式下不再因每次按鍵彈窗觸發整樹 `InputView.requestLayout()`；
  - `SwitchOptionEntryUi`、`ClipboardEntityUi`、`LiquidItemUi` 依據色票代號（`colorGeneration`）快取背景 Drawable，消除滾動與綁定時的重複分配；
  - 修復 `CompactCandidateDelegate` 在 Release R8 下設定監聽器被誤裁剪的問題，以及候選列表更新的高亮索引順序問題。
- **原生機器碼與 16KB 頁對齊**：
  - 支援 Android 15+/16/17 所需的 **16KB ELF 記憶體頁對齊**（`-z,max-page-size=16384`）；
  - Release 建置啟用 R8 最佳化與語系裁剪，安裝後可編譯為完整 ART `speed` 原生機器碼。

### 3. 100% 本地離線語音輸入
- 整合 [Vosk](https://alphacephei.com/vosk/) 離線中文語音識別引擎（`vosk-model-small-cn-0.22`），**全程無需聯網**。
- 鍵盤隱藏、按返回鍵、鎖屏或切入密碼欄位時立即釋放麥克風並停止錄音，防止麥克風殘留。

### 4. 安全與隱私硬化
- **零網路權限**：合併後 Release Manifest 不含 `INTERNET`、移除未使用的 `FOREGROUND_SERVICE` 與 `FileProvider`，並設定 `android:allowBackup="false"` 防止個人詞庫／剪貼簿被雲端或 ADB 備份。
- **敏感剪貼簿與密碼欄位隔離**：
  - 系統標記為敏感的剪貼簿內容（如密碼、驗證碼）僅暫存於記憶體並遮罩顯示，**絕不寫入 SQLite `clip.db`**，且封鎖編輯、分享、分詞、收藏與置頂操作；
  - 密碼輸入欄位自動禁用離線語音、禁止記錄 `lastCommittedText` 與按鍵／上屏語音朗讀；
  - `ClipEditActivity` 加上 `FLAG_SECURE` 與 `IME_FLAG_NO_PERSONALIZED_LEARNING` 並設為 `exported="false"`。
- **SAF 與 Intent 安全**：`RimeDataProvider` 加入標準化路徑（`canonicalPath`）越界與檔名校驗，防範路徑遍歷；外部指令啟動 Intent 移除 URI 權限授予旗標與 selector，且禁止拉起同套件內部 Activity。
- **JNI C++ 記憶體與 UTF-8 安全**：以嚴格校驗的 UTF-8 → UTF-16 `utf8ToJString()` 取代不安全的 `NewStringUTF`（防範 4 位元組 Emoji／擴展區漢字觸發 ART CheckJNI `SIGABRT`），修復越界字元計數、非執行緒安全的 `setenv()` 呼叫與原生指標重複釋放風險。

---

## 下載安裝 / Download

請前往 [Releases](https://github.com/Yin2006wx/SuKey/releases) 下載最新已簽章的 `SuKey-*-arm64-v8a-release.apk`（已內建離線中文語音模型，開箱即用）。

> 安裝後可選擇性執行一次 ART 預編譯以取得最佳冷啟動與按鍵延遲：
> ```bash
> adb shell cmd package compile -m speed -f com.sukey.ime
> ```

---

## 從原始碼建置 / Build from Source

### 環境需求
- JDK 17
- Android SDK & Android NDK / CMake
- Python 3（用於建置 OpenCC 詞典）

### 步驟

1. **複製倉庫與子模組**：
   ```bash
   git clone https://github.com/Yin2006wx/SuKey.git
   cd SuKey
   git submodule update --init --recursive
   ```

2. **下載離線中文語音模型**（不納入 Git 版本庫以保持倉庫輕量）：
   ```powershell
   # Windows (PowerShell)
   .\scripts\download-voice-model.ps1
   ```
   ```bash
   # Linux / macOS
   ./scripts/download-voice-model.sh
   ```

3. **設定 Release 簽章（選填，僅 Release 建置需要）**：
   在專案根目錄建立 `keystore.properties`（已被 `.gitignore` 忽略，請勿提交）：
   ```properties
   storeFile=/path/to/your-release.jks
   storePassword=yourStorePassword
   keyAlias=yourKeyAlias
   keyPassword=yourKeyPassword
   ```

4. **執行測試與建置**：
   ```powershell
   # 單元測試
   .\gradlew.bat :app:testDebugUnitTest

   # 建置 arm64-v8a Release APK
   .\gradlew.bat :app:assembleRelease -PbuildABI=arm64-v8a
   ```

---

## 致謝與授權 / Acknowledgments & License

本專案基於 [osfans/trime](https://github.com/osfans/trime) 衍生開發，遵循 **GNU General Public License v3.0 or later (GPL-3.0-or-later)** 授權條款（詳見 [LICENSE](LICENSE)）。

特別鳴謝以下上游專案與開源社群：
- [Trime (同文輸入法)](https://github.com/osfans/trime) 及其全體貢獻者
- [RIME / librime](https://github.com/rime/librime)
- [Vosk Speech Recognition Toolkit](https://alphacephei.com/vosk/)
- [OpenCC](https://github.com/BYVoid/OpenCC)、[librime-lua](https://github.com/hchunhui/librime-lua)、[librime-octagram](https://github.com/lotem/librime-octagram)、[librime-predict](https://github.com/rime/librime-predict)
- Boost、LevelDB、yaml-cpp、marisa-trie、darts-clone、utfcpp、Material Components for Android
