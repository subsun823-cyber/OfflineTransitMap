# 新しいPC・快活クラブ等の共用PCからの開発・復旧ガイド

普段使っていない PC（快活クラブなどのネットカフェ PC や、PC 買い替え・故障後の新環境）で GitHub から `OfflineTransitMap` を取得して開発・ビルド・GitHub への保存まで行うための完全手順書です。

---

## 0. 事前にスマホやクラウドへ控えておくと便利なもの（任意）

必須ではありませんが、以下を **非公開の Google ドライブや USB メモリ** に控えておくと、別 PC からでも既存スマホへデータを消さずに上書きアップデートできます。

- **Debug 署名キー**: `C:\Users\<普段のユーザー名>\.android\debug.keystore`
  - ⚠️ **重要**: 秘密鍵なので **GitHub などの公開リポジトリには絶対にアップロードしないでください**。
  - これがない場合でもビルド・動作確認は可能ですが、別 PC で作った APK は署名が異なるため、既存アプリへの「上書きインストール」ができません（一度アンインストールして入れ直す必要があります）。
- **API キーのメモ**（必要な場合）: ODPT 標準 API キー / ODPT チャレンジ API キー / Gemini API キー

---

## 1. 必要なツールの準備（未インストールの場合）

快活クラブなどの PC では以下が入っているか確認し、なければインストールします。

1. **Git for Windows**: https://git-scm.com/download/win
2. **Android Studio**: https://developer.android.com/studio
   - Android Studio を入れると、ビルドに必要な **JDK** と **Android SDK** がまとめて揃います。
   - 初回起動時のセットアップウィザードで Android SDK をインストールしておきます。

> 💡 **快活クラブ等の共用 PC での注意**
> 共用 PC は再起動すると C ドライブの内容が自動消去されます。作業が終わったら **必ずステップ 6（GitHub へ Push）とステップ 7（ログアウト・認証削除）** を実施してください。

---

## 2. GitHub からプロジェクトをダウンロード（`git clone`）

PowerShell を開き、作業フォルダ（例：`C:\work` やデスクトップ）へ移動してクローンします。

```powershell
mkdir C:\work -Force
cd C:\work
git clone https://github.com/subsun823-cyber/OfflineTransitMap.git
cd OfflineTransitMap
```

---

## 3. Git 管理外の大容量オフラインデータ（4ファイル）を復元する

GitHub のファイルサイズ制限（100 MB）のため、以下の 4 ファイルは Git 本体に含まれておらず、**最新リリースの APK の中（`assets/bootstrap/`）** に丸ごと格納されています。

| ファイル名 | 役割 |
|---|---|
| `timetable.db` | 首都圏オフライン時刻表DB（ビルド必須） |
| `tokyo.pmtiles` | 首都圏オフライン地図タイル（ビルド必須） |
| `keio-bus.bundle` | 京王バス時刻表バンドル（ビルド必須） |
| `roads_kanto.db` | 関東広域オフライン道路ネットワークDB |

### 方法 A：自動復元スクリプトを使う（おすすめ・最速）

1. ブラウザで最新リリースページを開き、最新の `OfflineTransitMap-v*.apk` をダウンロードします（通常 `Downloads` フォルダへ保存されます）：
   - https://github.com/subsun823-cyber/OfflineTransitMap/releases/latest
2. PowerShell でリポジトリ直下（`OfflineTransitMap`）から以下を 1 行実行します：

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\restore_offline_assets_from_apk.ps1 "$env:USERPROFILE\Downloads\OfflineTransitMap-v1.2.apk"
```

> ※ APK のファイル名はダウンロードしたバージョンに合わせて書き換えてください。
> 緑色で `すべてのオフラインアセット復元が完了しました！` と表示されれば準備完了です。

### 方法 B：手動で取り出す場合

1. ダウンロードした `OfflineTransitMap-v*.apk` の拡張子を `.zip` に変更して展開します。
2. 展開した中の `assets\bootstrap\` にある上記 4 ファイルを、リポジトリ内の `app\src\main\assets\bootstrap\` へコピーします。

---

## 4. 署名キーの配置（既存スマホへ上書きインストールしたい場合のみ）

普段の PC から控えてきた `debug.keystore` がある場合は、ビルド前に以下へ配置します。

```powershell
mkdir "$env:USERPROFILE\.android" -Force
Copy-Item "E:\backup\debug.keystore" "$env:USERPROFILE\.android\debug.keystore" -Force
```

> ※ 置かずにビルドしても正常に APK は作れます（自動生成される新しい debug 署名になります）。

---

## 5. Android Studio で開く・テスト＆ビルドする

### コマンドライン（PowerShell）でビルドする場合

Android SDK の場所を `local.properties` に書きます（Android Studio でプロジェクトを一度開けば自動作成されます）。

```powershell
# Android Studio で開いていない場合のみ手動作成（パスは環境に合わせて調整）
"sdk.dir=C:\\Users\\$env:USERNAME\\AppData\\Local\\Android\\Sdk" | Set-Content -Encoding ASCII local.properties

# 単体テスト＆デバッグAPKビルド
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
```

ビルドが成功すると、以下に APK が生成されます：
- `app\build\outputs\apk\debug\app-debug.apk`

### 新バージョンとして GitHub Releases に公開する場合
1. `app/build.gradle.kts` の `versionCode`（整数・+1 ずつ増やす）と `versionName`（例：`"1.3"`）を更新。
2. `.\gradlew.bat testDebugUnitTest assembleDebug` でビルド。
3. GitHub Releases で **タグ `v1.3`（純粋な数字形式・Pre-release は OFF・Set as the latest release を ON）** として作成し、`app-debug.apk`（リネーム可）を添付して公開。

---

## 6. 作業したコードを GitHub へ保存（Commit & Push）

共用 PC の電源を切る前に、変更したコードを必ず GitHub へ保存します。

```powershell
# 1. 初回のみコミット作成者を設定（このリポジトリ内のみ有効）
git config --local user.name "hayat"
git config --local user.email "subsun823@gmail.com"
git config --local http.postBuffer 524288000

# 2. 変更ファイル確認（100MB超のゴミファイルが混ざっていないか確認）
git status

# 3. コミット＆プッシュ
git add -A
git commit -m "作業内容のメモ"
git push origin master
```

- `git push` 実行時にブラウザが開き GitHub サインインを求められるので、`subsun823-cyber` アカウントで認証してください。
- ブラウザで https://github.com/subsun823-cyber/OfflineTransitMap を再読み込みし、**最新コミットが反映されていること** を必ず目視確認してください。

---

## 7. 【超重要】快活クラブ等の共用 PC での後片付けチェックリスト

作業が終わって席を立つ前に、アカウント乗っ取りや秘密鍵流出を防ぐため **必ず以下を実行** してください。

### ① Windows に保存された GitHub 認証情報を削除する
PowerShell で以下を実行し、Git Credential Manager に記憶された GitHub トークンを消去します：

```powershell
# 保存されている GitHub 資格情報を確認
cmdkey /list | Select-String -Pattern "github"

# GitHub の資格情報を削除（上記で表示された Target 名に合わせて削除）
cmdkey /delete:git:https://github.com
```

### ② ブラウザから GitHub をログアウト＆履歴削除
- Chrome / Edge で GitHub 右上のアイコン → **Sign out**。
- 必要に応じてシークレットウィンドウで作業するか、閲覧履歴・Cookie を削除。

### ③ ローカルの作業フォルダと秘密鍵を削除する
```powershell
# 作業フォルダを削除
cd C:\
Remove-Item -LiteralPath "C:\work\OfflineTransitMap" -Recurse -Force

# もし debug.keystore をコピーしていた場合は必ず削除
Remove-Item -LiteralPath "$env:USERPROFILE\.android\debug.keystore" -Force -ErrorAction SilentlyContinue

# ダウンロードした APK も削除
Remove-Item -Path "$env:USERPROFILE\Downloads\OfflineTransitMap-*.apk" -Force -ErrorAction SilentlyContinue
```

### ④ 最終チェック
- [ ] GitHub 上に最新コミットが反映されている
- [ ] `cmdkey /list` に `github` が残っていない
- [ ] ブラウザの GitHub からログアウトした
- [ ] USB メモリ・スマホの充電ケーブルを抜き忘れていない
