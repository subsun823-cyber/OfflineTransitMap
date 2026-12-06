# OfflineTransitMap プロジェクトルール

## アプリ内変更ログの自動記録
- このワークスペースで機能追加・UI改善・不具合修正・地図／経路改修などのコード変更を実施した際は、完了前に `app/src/main/java/com/example/offlinetransitmap/AppChangelog.kt` の `AppChangelog.entries` **先頭**へ新しい `AppChangeEntry` を必ず追記すること。
- 各エントリには以下を漏れなく記載する：
  - `id`: 一意な識別子（例: `"YYYY-MM-DD-short-slug"`）
  - `date`: 実施日（`"YYYY/MM/DD"`）
  - `category`: `ChangeCategory.FEATURE` / `UI` / `FIX` / `MAP` のいずれか
  - `title`: 変更内容の簡潔な日本語タイトル
  - `summary`: 何をどう変更・修正したかの簡潔な日本語説明
  - `modifiedFiles`: 変更・追加した主なファイル一覧
- これにより、アプリ内の「設定 → 変更ログ・修正履歴」が常に最新状態に保たれるようにする。
