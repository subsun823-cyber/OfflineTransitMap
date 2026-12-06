# OfflineTransitMap

完全オフライン対応の首都圏・東海エリア乗換案内＆リアルタイム鉄道・バス運行マップ Android アプリです。

## 新しいPC・快活クラブ等の共用PCから開発・復旧する手順

初めてこのリポジトリを別 PC にダウンロードしてビルド・開発・GitHub 保存する際は、以下のガイドを参照してください。

👉 **[新しいPC・共用PC向けセットアップ＆復旧ガイド (`docs/NEW_PC_SETUP_GUIDE.md`)](docs/NEW_PC_SETUP_GUIDE.md)**

### クイックスタート（Windows PowerShell）

```powershell
# 1. リポジトリ取得
git clone https://github.com/subsun823-cyber/OfflineTransitMap.git
cd OfflineTransitMap

# 2. 最新 Release の APK をダウンロードし、大容量オフラインアセット（4ファイル）を自動復元
powershell -ExecutionPolicy Bypass -File .\tools\restore_offline_assets_from_apk.ps1 "$env:USERPROFILE\Downloads\OfflineTransitMap-v1.2.apk"

# 3. テスト＆デバッグAPKビルド
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
```

> ⚠️ 共用 PC（ネットカフェ等）で作業した場合は、必ず [`docs/NEW_PC_SETUP_GUIDE.md`](docs/NEW_PC_SETUP_GUIDE.md) の「後片付けチェックリスト（GitHub 認証削除・ログアウト・ファイル削除）」を実施してください。

## 関連ドキュメント
- [新しいPC・共用PC向けセットアップ＆復旧ガイド](docs/NEW_PC_SETUP_GUIDE.md)
- [オフラインデータ配布仕様 (`docs/DATA_DISTRIBUTION.md`)](docs/DATA_DISTRIBUTION.md)
