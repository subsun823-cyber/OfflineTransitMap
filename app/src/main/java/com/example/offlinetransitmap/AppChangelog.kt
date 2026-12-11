package com.example.offlinetransitmap

enum class ChangeCategory(val label: String, val badgeColorArgb: Long) {
    FEATURE("新機能", 0xFF1A73E8),
    UI("UI・デザイン", 0xFF00897B),
    FIX("不具合修正", 0xFFD93025),
    MAP("地図・経路", 0xFF5E35B1)
}

data class AppChangeEntry(
    val id: String,
    val date: String,
    val category: ChangeCategory,
    val title: String,
    val summary: String,
    val modifiedFiles: List<String>
)

/**
 * アプリ内の設定画面から確認できる変更ログ・修正箇所レジストリ（新しい順）。
 * 今後アプリを改修した際は先頭へエントリを追記してください。
 */
object AppChangelog {

    val entries: List<AppChangeEntry> = listOf(
        AppChangeEntry(
            id = "2026-12-11-strict-notification-deduplication",
            date = "2026/12/11",
            category = ChangeCategory.FIX,
            title = "同じ内容の遅延・運行情報通知が繰り返し届く問題を見直し（多層重複抑止を導入）",
            summary = "①遅延通知のクールダウンが30分かつ本文一致チェックなしだったため、同じ遅延が継続している間に30分ごと・表記揺れや分数変化のたびに何度も再通知されていた問題を修正しました。②路線名（末尾「電車」や括弧除去）と本文（時刻表記・遅れ分数を除外）から事象フィンガープリントを生成し、同一事象は6時間・同一路線同種別は2時間再通知しない設計へ改めました。③すでに運転再開済みの残遅延を新規アラート対象から除外し、運転見合わせ以外の遅延通知には全体45分スロットルと直近本文シグネチャ照合・排他ロックを追加しました。④常駐クイック通知も内容無変化時の不要な再投稿を抑止しました。",
            modifiedFiles = listOf(
                "QuickStatusNotificationManager.kt",
                "SettingsScreen.kt",
                "NotificationAndWidgetEnhancementTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-11-background-jobscheduler-notifications-and-widgets",
            date = "2026/12/11",
            category = ChangeCategory.FEATURE,
            title = "アプリ終了中でも遅延通知・常駐クイック通知・ウィジェットを自動更新するバックグラウンド定期チェックを実装",
            summary = "①Android標準の JobScheduler を用いた TransitBackgroundCheckJobService / TransitBackgroundScheduler を新設し、アプリを完全に閉じていても約15分ごと（省電力モード時は約30分ごと・深夜1:00〜4:29は自動休止）に軽量運行情報を確認して遅延・運転見合わせ通知および常駐クイック通知・ホーム画面ウィジェットを自動更新できるようにしました。②遅延通知のクールダウン履歴を SharedPreferences へ永続化し、プロセス再起動後も同一路線の重複通知を30分間抑止します。③端末再起動・アップデート後にスケジュールと常駐通知を自動復元する TransitBootReceiver を追加しました。",
            modifiedFiles = listOf(
                "QuickStatusNotificationManager.kt",
                "AndroidManifest.xml",
                "MainActivity.kt",
                "SettingsScreen.kt",
                "NotificationAndWidgetEnhancementTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-11-fix-resumed-service-misclassified-as-suspended",
            date = "2026/12/11",
            category = ChangeCategory.FIX,
            title = "「〇〇時ごろに再開いたしました」等の運転再開済み情報が「運転見合わせ」と誤判定される不具合を修正",
            summary = "運行情報本文に過去の「運転を見合わせていましたが」「運転見合わせとなっていましたが」等の語が含まれる場合、後ろに「〇〇時ごろに再開いたしました」「運転を再開しました」と明記されていても見合わせ判定（suspend）に引っ張られていた不具合を修正しました。共通分類器 ServiceStatusTextClassifier を新設し、JR東日本・JR東海（在来線／東海道新幹線）・ODPT私鉄のすべてで、再開済みは残遅延の有無に応じて「遅延／運転再開／平常運転」へ正しく分類し、「再開見込み／再開予定」や「引き続き運転を見合わせています」等の未再開ケースのみ見合わせ維持とするよう厳密化しました。",
            modifiedFiles = listOf(
                "ServiceStatusBoard.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "JrEastRealtimeManager.kt",
                "JrCentralRealtimeManager.kt",
                "ServiceStatusResumptionTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-11-rich-notifications-and-dual-widgets",
            date = "2026/12/11",
            category = ChangeCategory.FEATURE,
            title = "通知・ホーム画面ウィジェットでできること・確認できる情報を大幅拡充",
            summary = "①マイ駅ウィジェットを強化し、複数マイ駅の ◀/▶ 切替・次発3本（遅延分数・番線表示）・運行情報サマリー・終電カウントダウン・ナビ中のライブ案内バナー表示・「時刻表／自宅へ／運行情報／検索」1タップ起動に対応しました。②2つ目のホーム画面ウィジェット「運行情報・クイック出発」（ServiceStatusWidgetProvider）を新設し、JR東日本・JR東海・私鉄の遅延／見合わせ最大3路線と「運行一覧／自宅へ／職場へ／検索」ボタンを配置しました。③ナビ常駐通知へ進捗バー・到着予定時刻・乗車路線／番線／次ステップ展開表示と「運行情報」「アラート消音／ON」「ナビ終了」の3アクションを追加しました。④設定画面からON/OFFできる「通知バー常駐クイック確認（マイ駅次発・終電・運行情報＋更新／自宅／運行情報ボタン）」と「遅延・運転見合わせ検知通知」を新設し、各ボタンからアプリ内の該当画面へ直接遷移するディープリンクを統合しました。",
            modifiedFiles = listOf(
                "QuickStatusNotificationManager.kt",
                "TransitStatusWidgetProvider.kt",
                "ServiceStatusWidgetProvider.kt",
                "Navigation.kt",
                "MainActivity.kt",
                "SettingsScreen.kt",
                "AppSettings.kt",
                "DailyOfflineHub.kt",
                "AndroidManifest.xml",
                "widget_transit_status.xml",
                "widget_service_status.xml",
                "NotificationAndWidgetEnhancementTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-11-smooth-train-nav-c1-cruise-tracking",
            date = "2026/12/11",
            category = ChangeCategory.FIX,
            title = "電車ナビ中の現在地追従の1秒ごとのカクつき（0.5秒停止→急発進）を解消し滑らか追従化",
            summary = "①SmoothMapNavTracker でGPS測位間の先読みを「最大0.50秒×75%速度」で頭打ちにしていたため、80km/h台の電車走行時に毎秒0.5秒間フリーズ→次GPSで急発進を繰り返していた根本原因を解消しました。測位間隔に合わせて100%巡航速度でC1連続に予測補間し、±数mのGPS揺らぎも穏やかな位相同期速度制御（PLL）で無感吸収する方式へ刷新しました。②車内での座標差分ノイズに影響されにくいGPSドップラー速度を優先加重し、VSYNCフレームクロック（frameNs）と統一しました。③電車ナビ時のルート青線GeoJSONトリミング間隔を180msに最適化し、UIスレッドのマイクロヒッチも低減しました。",
            modifiedFiles = listOf(
                "MapLibreMapView.kt",
                "PowerOptimizationPolicyTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-10-fix-false-departed-status-before-selected-stop",
            date = "2026/12/10",
            category = ChangeCategory.FIX,
            title = "未発車の経由駅・バス停が開いた駅より手前という理由だけで「出発済み」になる不具合を修正",
            summary = "便詳細タイムライン（前の経由地を表示）で、開いた駅・バス停より手前の停車地（stop.seq < departure.seq）を一律で「定刻に出発済み」と表示していた不具合を修正しました。リアルタイム在線位置（vehicleSeq）がある場合は通過済み停車地のみ、ない場合は現在時刻と予定時刻（遅延反映済み）の比較で実際に発車・到着を過ぎた停車地のみ「出発済み／到着済み」とするよう改めました。",
            modifiedFiles = listOf(
                "DepartureSheet.kt",
                "TripStopDepartureStatusTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-10-dokotrain-realtime-position-suburban-jr",
            date = "2026/12/10",
            category = ChangeCategory.FEATURE,
            title = "JR東日本「どこトレ」のリアルタイム列車位置・便別遅延に本格対応（八高線・相模線など30線区）",
            summary = "①APIキー不要で首都圏郊外・房総・北関東・甲信接続の30線区（八高線・相模線・青梅線・伊東線・中央本線・鶴見線・南武線浜川崎支線・総武本線・外房線・内房線・成田線・鹿島線・東金線・久留里線・高崎線・両毛線・吾妻線・上越線・信越本線・烏山線・日光線・水戸線・水郡線・常磐線）のリアルタイム列車位置と遅延分数を取得する DokoTrainRealtimeManager を新設しました。②lines_status.json（約6.8KB）で在線中の路線のみ判定して {lineId}.json をETag/304付き取得し、全1,447駅の座標マスタ（dokotrain_stations.json・約65KB）を同梱することで通信量を最小化しました。③ODPTに列車位置が出ない郊外路線を地図上の列車レーダーへ重複なく自動補完し、発車標（定刻在線位置・便別遅れ）および運行情報ボードにも連携しました。",
            modifiedFiles = listOf(
                "DokoTrainRealtimeManager.kt",
                "JrEastRealtimeManager.kt",
                "MainActivity.kt",
                "dokotrain_stations.json",
                "DokoTrainRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-10-refine-onboarding-copy-and-visuals",
            date = "2026/12/10",
            category = ChangeCategory.UI,
            title = "初回機能紹介画面の文章と図解を落ち着いた自然な表現へ刷新",
            summary = "初回起動時の機能紹介画面について、英語バッジ・背景グラデーション円・宣伝調のキャッチコピーやチェックリスト枠といった過度な装飾を廃止しました。文章を実用品らしい簡潔で素直な日本語に改め、地図（公園・川・線路の破線表現）・駅時刻表・車内LCD・運行情報一覧・日常機能の5つの図解も実際のアプリ画面に即した落ち着いた配色とレイアウトに統一しました。",
            modifiedFiles = listOf(
                "OnboardingScreen.kt",
                "OnboardingScreenTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-10-first-launch-feature-onboarding",
            date = "2026/12/10",
            category = ChangeCategory.FEATURE,
            title = "初回起動時の機能紹介（オンボーディング）画面を新設",
            summary = "①初回起動時にアプリ主要5機能（オフライン地図＆乗換案内、実車再現の車内LCD＆60fps追従ナビ、駅時刻表＆発車案内、JR東日本・JR東海・私鉄・バスのリアルタイム運行情報、AI旅行プランナー・制覇トラッカー・防災／趣味ツール）をスワイプ式スライドとミニプレビュー付きで紹介する OnboardingScreen を新設しました。②完了状態（has_completed_onboarding）を永続化し、初回完了後は次回以降スキップされ、位置情報権限ダイアログも機能紹介の後に自然に表示されるよう制御しました。③設定画面から「アプリの機能紹介をもう一度見る」でいつでも再表示できるようにしました。",
            modifiedFiles = listOf(
                "OnboardingScreen.kt",
                "AppSettings.kt",
                "MainActivity.kt",
                "SettingsScreen.kt",
                "OnboardingScreenTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-10-fix-keio-sagamihara-misclassified-as-sagami",
            date = "2026/12/10",
            category = ChangeCategory.FIX,
            title = "京王相模原線の一部列車がJR相模線と誤判定される不具合を修正",
            summary = "路線名「相模原線」「京王相模原線」が部分一致「相模」にヒットし、特に橋本発着便などでJR相模線（4両編成・E131系背景写真・ティール色・JRリアルタイム相模線キー）へ誤判定されていた箇所を全6モジュール横断で修正しました（PlatformAndCarResolver / TrainWatermark / TrainLcdMonitor / JrEastRealtimeManager / TrainLcdIntroAnimation / TrainFrontIconResolver）。",
            modifiedFiles = listOf(
                "PlatformAndCarResolver.kt",
                "TrainWatermark.kt",
                "TrainLcdMonitor.kt",
                "JrEastRealtimeManager.kt",
                "TrainLcdIntroAnimation.kt",
                "TrainFrontIconResolver.kt",
                "ShizuokaAndPrivateRailCarFormationTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-09-jr-central-service-status-feed",
            date = "2026/12/09",
            category = ChangeCategory.FEATURE,
            title = "JR東海（在来線全線・東海道新幹線）の公式リアルタイム運行情報取得に対応",
            summary = "①JR東海公式サイト（traininfo.jr-central.co.jp）の軽量公開JSON（在来線 unkou.json＋東海道新幹線 service_status.json / ti01_ja.json・認証不要・約6KB）をETag/304キャッシュ付きで取得・解析する JrCentralRealtimeManager を新設しました。②運行情報ボードへ「JR東海」タブ・東海道本線（熱海〜豊橋／豊橋〜米原）・御殿場線・身延線・飯田線・中央本線（名古屋〜塩尻）・東海道新幹線等の全線ステータスと地図フォーカス座標を統合し、手動更新・バックグラウンド定期更新の双方に対応しました。③車内LCDモニター（315系風LCD含む）の運行情報画面にもJR東海の遅延・運転見合わせを連携し、JR東海乗車時は対象路線を最優先表示するようにしました。",
            modifiedFiles = listOf(
                "JrCentralRealtimeManager.kt",
                "ServiceStatusBoard.kt",
                "MainActivity.kt",
                "TrainLcdMonitor.kt",
                "JrCentralRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-09-nav-map-smooth-60fps-and-no-route-overshoot",
            date = "2026/12/09",
            category = ChangeCategory.FIX,
            title = "ナビ中の下部地図の安定化・60fps滑らか追従化およびルート青線の通り越しバグを修正",
            summary = "①ナビ中（特に電車・バス乗車時）にGPS測位間隔（3秒）より自律航法の発動閾値（2.5秒）が短く3秒ごとに推測航法が誤発動→引き戻しを繰り返していた不安定要因を解消し、フォアグラウンド走行中のGPS間隔を1秒、自律航法閾値を4.5秒へ整合させました。②SmoothMapNavTracker で目標距離を超過しても巡航速度の55%で前進し続けていたバグと過剰外挿を撤廃し、局所連続ウィンドウ射影・指数平滑減速・ハードガードにより現在地がルートの青線を通り越したり角で飛び出す現象を根絶しました。③青いルート線の先端トリミングを電車・バス含む全モード＆900頂点超の長距離路線へ拡大し、常に補間後の現在地アイコン座標と同期更新するよう改善しました。④ナビ走行時の描画ループを従来の20〜30fps＋不等間隔sleepから真の60fps VSYNC（サブピクセルカメラ追従＋フレームレート非依存指数補間）へ刷新し、カクつきを解消しました。",
            modifiedFiles = listOf(
                "MapLibreMapView.kt",
                "Navigation.kt",
                "TransitDeadReckoningEngine.kt",
                "PowerOptimizationPolicyTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-jr315-lcd-minutes-and-transfers",
            date = "2026/12/08",
            category = ChangeCategory.UI,
            title = "JR東海315系風LCDへ所要時間（分/min）表示を追加し、松田・草薙などの乗換案内漏れを修正",
            summary = "①JR東海315系風LCDの8駅拡大路線図（停車白四角枠内＋右矢印先端「分/min」）および全区間俯瞰路線バー（バー直下の各駅所要分数＋「分/min」）へ所要時間表示を追加しました（文字切替アニメーションは既存のまま維持）。②御殿場線「松田」（小田急小田原線・新松田接続）をはじめ、新松田・草薙・東静岡（静岡鉄道）・伊東（伊豆急行線）・藤沢（小田急江ノ島線/江ノ電）・茅ヶ崎・海老名・厚木・箱根湯本などの乗換路線データおよびバー直下の短縮乗換表記・新幹線優先配置を補完しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "JrCentralTokaidoTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-jr-central-315-lcd-prototype",
            date = "2026/12/08",
            category = ChangeCategory.FEATURE,
            title = "JR東海区間（東海道本線・御殿場線・身延線等）向けに315系風の車内LCDモニターを試作実装",
            summary = "①現在の埼京線LCDの言語切替アニメーション（LcdLangCrossfade / LcdStationCylinderRoll）には一切手を加えずそのまま継承し、JR東海在来線区間（CA 東海道本線・CB 御殿場線・CC 身延線・CD 飯田線・ホームライナー等）で自動切替される315系風LCDを実装しました。②淡いブルーグレー液晶地・上下端のJR東海ラインカラー帯・黒光沢「普通 / Local」種別バッジ・漢字/ひらがな/英語（「Bound for ...」）行先・右上「[3] 号車 / Car No. [3]」・右側2色ナンバリング枠（CA / 08 等）を実車資料準拠で再現しました。③下段は左→右進行の8駅拡大路線図（白四角停車枠・赤/青白縁シェブロン・ミニCA枠・駅直下の新幹線/CC身延線乗換表示）と、最大15駅＋波線省略「〜」＋終点駅を表示する全区間俯瞰路線バー（白丸ドット＋CA-xx＋青シェブロン）の2画面を巡回・タップ切替でき、設定のLCDテストプレビューにも東海道本線（富士→浜松）・御殿場線（国府津→沼津）プリセットを追加しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "JrCentralTokaidoTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-departure-sheet-two-layer-and-ui-polish",
            date = "2026/12/08",
            category = ChangeCategory.UI,
            title = "時刻表シートを二層式レイアウト（地図＋シート自動最適化・固定ヘッダー層＆固定ボトムバー層）へ整理",
            summary = "①便詳細の残り停車駅が少なく全画面だと大きな余白が出る場合（6駅以下）に、自動で上半分クリアな地図＋下半分タイムラインの二層式（ハーフ表示）へ整えるスマート制御を導入し、前の経由地を展開した際は全画面へ滑らかに広がるよう改善しました。②二層式（ハーフ表示）時の背面暗転スクリムを0%にして地図をGoogleマップ同様に鮮明表示し、シート内部も「固定ヘッダー層（ドラッグバー・駅名/行先・時刻タブ）」「電車写真ウォーターマーク＋可読性スクリム付き本体層」「固定ボトムアクションバー層（発車一覧／地図と並べる⇄全画面で見る／経路）」の明快な層構造に整理しました。③長すぎる路線フィルターチップ名（「御殿場線特急（ふじ...」→「特急ふじさん」等）の自動短縮にも対応しました。",
            modifiedFiles = listOf(
                "DepartureSheet.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-google-maps-scale-departure-sheet-ui",
            date = "2026/12/08",
            category = ChangeCategory.UI,
            title = "時刻表シート・便詳細タイムラインをGoogleマップ準拠のゆったりサイズ感＆発車時刻切替タブUIへ全面刷新",
            summary = "①便詳細ビュー（TripDetailContent / StopRow）をGoogleマップ準拠のサイズ感・デザインへ全面刷新しました。上部ヘッダーに大きめ路線記号バッジ（御殿場線CB・身延線CC・静岡各私鉄記号にも対応）＋角丸路線ピル＋21sp行先＋丸型×ボタンを配置し、同一路線・同行先の直近便をワンタップ切替できる発車時刻タブバー（22:57 | 5:43 | 6:06 ...）を新設。②停車駅タイムラインを従来の細い3dp線・詰まった行間から、太め16dpカプセル路線バー＋白ドット＋最小高さ78dpのゆったり行構成（駅名17.5sp・定刻/番線サブテキスト13.5sp・発着駅22sp時刻・バーをまたがない駅間区切り線・中央揃え事業者フッター）へ刷新しました。③発車一覧ビューの各便行も縦余白・文字サイズ・路線ピルをGoogleマップ準拠のゆとりある比率へ見直しました。",
            modifiedFiles = listOf(
                "DepartureSheet.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-gotemba-315-4car-fujisan-6car-and-private-rail-formations",
            date = "2026/12/08",
            category = ChangeCategory.UI,
            title = "御殿場線（315系4両・特急ふじさん6両）および静岡・関東私鉄各線の編成両数・背景車両写真・アイコンを実車準拠へ刷新",
            summary = "①御殿場線の普通列車を来年の315系投入に合わせて「4両編成」・実写背景写真（jr_central_315.jpg）・専用正面アイコン（jr_central_315.png）・LCDイントロ「315系」表記へ更新し、御殿場線特急ふじさん（小田急60000形MSE）を「6両編成」・実写背景写真（odakyu_mse.jpg）・ロマンスカーアイコンへ修正しました。②静岡＆周辺接続10私鉄（駿豆線3両/踊り子5両・静岡鉄道2両・岳南電車1両・大井川鐵道2両・天竜浜名湖鉄道1両・遠州鉄道2両・富士急行3両・箱根登山電車3/4両・大雄山線3両・伊豆急行3/9両）および身延線（普通2両/ふじかわ3両）の実写背景写真11枚・編成両数・LCDイントロ表記をすべて整備しました。③関東私鉄各線（京王競馬場2両・動物園4両・本線各停8両、東急東横各停8両、西武多摩湖4両、京急大師4両・普通6両、京成金町4両・普通6両、東武特急6両/リバティ3両、小田急江ノ島/多摩各停6両・えのしま6両、メトロ南北6両等）も総点検・統一しました。",
            modifiedFiles = listOf(
                "PlatformAndCarResolver.kt",
                "TrainLcdMonitor.kt",
                "TrainWatermark.kt",
                "TrainLcdIntroAnimation.kt",
                "TrainFrontIconResolver.kt",
                "assets/train_photos/jr_central_315.jpg (+10枚)",
                "assets/train_front_icons/jr_central_315.png",
                "ShizuokaAndPrivateRailCarFormationTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-shizuoka-rail-12-lines-and-railways-db-expansion",
            date = "2026/12/08",
            category = ChangeCategory.FEATURE,
            title = "静岡県＆周辺接続12路線（3,024便・230駅）の実ダイヤ収録＋railways.db 静岡・山梨・伊豆線路データを完全拡充",
            summary = "①従来は東海道本線（熱海〜豊橋）と伊東線のみだった静岡エリアに、未収録だった12路線（JR御殿場線・JR身延線・伊豆急行線・伊豆箱根鉄道駿豆線・静岡鉄道静岡清水線・岳南電車・大井川鐵道大井川本線・天竜浜名湖鉄道・遠州鉄道・富士急行線・箱根登山電車・伊豆箱根鉄道大雄山線）の平日／土休日実ダイヤ・230駅・3,024便・39,396停車時刻・運賃テーブルを収録したオフラインバンドル（shizuoka_rail.bundle / 616KB）を新規追加しました。特急ふじさん・ふじかわ・踊り子・富士回遊の有料特急判定および祝日ダイヤ自動同期にも対応しています。②従来静岡駅以西と伊豆半島南半・身延線が欠落していた線路DB（railways.db）へ OpenStreetMap の静岡・山梨・伊豆・箱根線路ジオメトリ（+24,720ノード・+28,588エッジ）を統合し、熱海〜豊橋および新設12路線すべてが実線路沿いに描画されるようにしました。",
            modifiedFiles = listOf(
                "shizuoka_rail.bundle",
                "shizuoka_rail-info.json",
                "railways.db",
                "KeioDatabase.kt",
                "GtfsImporter.kt",
                "RouteSearch.kt",
                "TimetableDb.kt",
                "TransitUpdateManager.kt",
                "RailRouter.kt",
                "tools/build_shizuoka_rail_data.py"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-rebuild-bus-roads-db-and-bus-router",
            date = "2026/12/08",
            category = ChangeCategory.MAP,
            title = "バス専用道路データ（bus_roads.db）をOpenStreetMapから完全再構築＋西東京バス全1,944区間100%道なり化",
            summary = "①Geofabrik 関東 OpenStreetMap データ（kanto-latest.osm.pbf）および山梨県境補完から、西東京バス全エリア（八王子・高尾・恩方・陣馬・あきる野・五日市・日の出・檜原・数馬・福生・羽村・瑞穂・青梅・奥多摩・丹波山・小菅等）の全車両通行可能道路・駅前ロータリー・関東全域のOSMバス路線（relation[route=bus] 7,949路線・222,369エッジ）を収録したバス専用道路DB（bus_roads.db / 790,297ノード・895,265エッジ）を新規構築しました。②専用ルーター BusRouter.kt を新設し、OSMバス路線優先・一方通行緩やか優先・高速道路高架（圏央道等）への誤スナップ防止・山間ヘアピン許容A*を実装。西東京バス全962停留所の最大スナップ距離40.3m（中央値9.0m）・全1,944隣接停留所ペアで100.00%の道なり探索成功を確認しました。③RouteSearch.kt の14区間補間上限を撤廃し、「はむらん」「ぐるりーんひのでちゃん」等のコミュニティバスも確実にバス道なり補間対象としました。",
            modifiedFiles = listOf(
                "bus_roads.db",
                "BusRouter.kt",
                "RoadRouter.kt",
                "RouteSearch.kt",
                "tools/build_bus_roads_db.py",
                "BusRouterTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-train-nav-puck-icon-and-phantom-drift-fix",
            date = "2026/12/08",
            category = ChangeCategory.FIX,
            title = "電車ナビ中の現在地アイコンが車両表示にならない不具合＋徒歩→電車ナビ静止時の勝手な座標移動を修正",
            summary = "①MapLibreMapView の SmoothNavPuckOverlay で列車アイコン解決の remember キーに isTrainNav が抜けていたため、ナビ開始直後に null が固定キャッシュされて電車アイコンへ切り替わらない不具合を修正し、乗換時の現在レグ追従・バス車両アイコン解決にも対応しました。②NavigationService の定期タイマーが徒歩・待機レグ中でも後続電車レグに対してトンネル自律航法（TransitDeadReckoningEngine）を発動していた不具合を修正し、乗車中（GuidanceKind.RIDE）かつ発車時刻以降・走行中・線路上近傍の条件を満たさない限り自律移動しないようにしました。あわせて地図スムージング処理の静止時GPSブレ抑制を強化しました。",
            modifiedFiles = listOf(
                "MapLibreMapView.kt",
                "Navigation.kt",
                "TransitDeadReckoningEngine.kt",
                "TransitDeadReckoningTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-08-lcd-delay-reason-priority-toei-negation-and-jp-line-names",
            date = "2026/12/08",
            category = ChangeCategory.FIX,
            title = "LCD/運行情報ボードで理由あり遅延を優先表示＋都営「遅延なし」誤判定修正＋相鉄直通・東武の英語路線名を日本語化",
            summary = "①LCD運行情報および首都圏運行情報ボードの並び順を見直し、理由の記載がない「一部列車に最大約○分の遅れ」よりも、安全確認・人身事故・車両点検など明確な理由が記載された遅延路線（南武線・中央線等）を優先表示するようにしました。②都営交通などの「現在、１５分以上の遅延はありません。」が「遅延」の文字を含んでいたことで誤って遅延扱いになっていた不具合を修正し、平常運転へ正しく分類するようにしました。③英語表記になっていた相鉄直通線（SotetsuDirect → 相鉄線直通）・東武各支線（Sano / Koizumi / Kiryu / Utsunomiya / TobuSkytreeBranch 等）・JR東日本各支線の日本語路線名マッピングを追加しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "ServiceStatusBoard.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "JrEastRealtimeManager.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-release-v1-2-1-and-prepare-script",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "アプリバージョンを v1.2.1（versionCode 4）へ更新＋ワンコマンドリリース準備スクリプト同梱",
            summary = "アップデータ強化とダウンロード進捗UI刷新を配信するため versionCode を 3 → 4、versionName を 1.2 → 1.2.1 へ引き上げました。あわせて今後の細かなパッチ配信を1行で行える PowerShell スクリプト（tools/prepare_release.ps1）を同梱しました。",
            modifiedFiles = listOf(
                "app/build.gradle.kts",
                "tools/prepare_release.ps1"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-animated-download-progress-card-and-speed-eta",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "ダウンロード・更新処理の視覚的進捗表示（シマー進捗バー・速度・残り時間・中止ボタン）を大幅強化",
            summary = "アプリ更新APKダウンロード、都道府県地図・道路ダウンロード、時刻表自動更新、ホーム画面のクイック地図ダウンロードのすべてで処理進行が一目でわかるよう改善しました。①接続中（0%）や検証中も静止して見えない常時回転スピナー＆不定アニメーションバー、および確定進捗時の光沢シマー走査付き太め進捗バー（DownloadProgressCard）を新設。②アプリ更新では処理フェーズ（サーバー接続中→ダウンロード中→APK整合性検証中）、実測速度（MB/s・KB/s）、残り推定時間（ETA）、および「中止」ボタンを追加しました。",
            modifiedFiles = listOf(
                "AppUpdateManager.kt",
                "SettingsScreen.kt",
                "MainActivity.kt",
                "AppUpdateManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-app-update-manager-fallback-cache-auto-resume",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "アプリ内アップデート機能を強化（APK付きリリース自動探索・キャッシュ再利用・権限許可後の自動再開・MB進捗表示）",
            summary = "GitHub Releases 経由のアプリ更新をさらに確実・快適にしました。①時刻表データ用リリースがLatestになった場合でも、リリース一覧（/releases）からドラフト・プレリリースを除外して「APK添付済みの最新正式リリース」を自動探索するよう改善。②ダウンロード済みAPKのサイズ＆ZIPヘッダを検証してキャッシュ再利用（690MBの再ダウンロードを防止）し、古いAPKキャッシュを自動掃除。③ダウンロード中に「〇〇.〇 MB / 〇〇.〇 MB (%)」の詳細進捗を表示。④初回「不明なアプリのインストール」権限設定から戻った際に、もう一度押さなくても自動でパッケージインストーラーを起動するよう改善しました。",
            modifiedFiles = listOf(
                "AppUpdateManager.kt",
                "SettingsScreen.kt",
                "AppUpdateManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-new-pc-and-shared-pc-setup-guide",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "別PC・快活クラブ等の共用PC向けセットアップ復旧ガイドとアセット自動復元スクリプトを同梱",
            summary = "新しいPCや快活クラブ等の共用PCでGitHubからリポジトリを取得し、最新Release APKから大容量オフラインデータ4ファイル（timetable.db / tokyo.pmtiles / keio-bus.bundle / roads_kanto.db）を1コマンドで自動展開・ビルド・プッシュ・認証消去まで完了できる手順書（docs/NEW_PC_SETUP_GUIDE.md, README.md）とPowerShell自動復元スクリプト（tools/restore_offline_assets_from_apk.ps1）を同梱しました。",
            modifiedFiles = listOf(
                "README.md",
                "docs/NEW_PC_SETUP_GUIDE.md",
                "tools/restore_offline_assets_from_apk.ps1"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-release-v1-2-version-bump",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "アプリバージョンを v1.2（versionCode 3）へ更新",
            summary = "GitHub Releases 経由のアプリ内アップデート（v1.1 → v1.2）に対応するため、versionCode を 2 → 3、versionName を 1.1 → 1.2 へ引き上げました。",
            modifiedFiles = listOf(
                "app/build.gradle.kts"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-keio-bus-icon-route-name-fix-and-bus-filter",
            date = "2026/12/06",
            category = ChangeCategory.FIX,
            title = "京王・神奈中バス地図アイコン欠落修正＋京王バス系統名表示＋表示バス会社選択ダイアログ追加",
            summary = "①PoiMapIconsで西東京バスアイコンのみ先に登録されていたためMapLibreMapView側で京王バス（青）・神奈中バス（オレンジ）アイコンの追加がスキップされていた不具合を修正し、3社すべてのバスアイコンが確実に地図へ描画されるようにしました。②京王バスGTFS-RTのVehiclePositionでroute_idが空の便でもtrip_id（完全一致・日付除去・末尾6桁の系統パターン抽出）およびTripUpdateから正確な系統番号（西55・調39・高23・日50深夜等）と行先を解決・半角正規化して表示するよう改善しました。③ホーム画面の「🚌 表示設定」チップおよび設定画面から、地図上に表示・受信するバス会社（西東京バス・京王バス・神奈中バス）やリアルタイム列車・施設アイコンを個別にON/OFFできる機能（MapRealtimeFilterDialog）を追加しました（OFFの会社は通信も停止）。",
            modifiedFiles = listOf(
                "PoiMapIcons.kt",
                "MapLibreMapView.kt",
                "MultiBusRealtimeManager.kt",
                "AppSettings.kt",
                "HobbyModeUi.kt",
                "MainActivity.kt",
                "SettingsScreen.kt",
                "MultiBusAndLowBandwidthTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-keio-kanachu-bus-5-private-rails-and-128kbps-opt",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "京王バス・神奈中バス＆私鉄5社リアルタイム追加＋128kbps高速受信最適化",
            summary = "リアルタイム位置・運行情報の対応路線を大幅拡充し、同時に128kbps低速回線でも軽快に受信できるよう通信エンジンを最適化しました。①京王バス（GTFS-RT）と神奈中バス（ODPTバスロケーション）のライブ車両表示に対応し、西東京バスと共通の電車カード統一ボトムシート＋専用の京王バス（keio_bus.png）・神奈中バス（kanachu_bus.png）正面ドット絵アイコン・事業者色マップマーカー・運行情報ボード表示を追加。②私鉄リアルタイム対象を8社→13社へ拡大（多摩都市モノレール・つくばエクスプレス・りんかい線・京成電鉄・相模鉄道を追加）。③128kbps高速化として、全13社の運行情報(odpt:TrainInformation)を最大2回の超軽量一括gzipリクエスト（数KB）へ統合、バス・JR・私鉄のトップレベル並列取得、成功エンドポイントキャッシュ、128kbps時の表示エリア連動バス絞り込み・列車位置(odpt:Train)オンデマンド取得＋周辺事業者優先ローテーションを実装しました。",
            modifiedFiles = listOf(
                "MultiBusRealtimeManager.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "NishiTokyoBusRealtimeManager.kt",
                "LowBandwidthHttpHelper.kt",
                "HobbyModeUi.kt",
                "ServiceStatusBoard.kt",
                "MapLibreMapView.kt",
                "RealtimeBusMarkerHelper.kt",
                "TrainFrontIconResolver.kt",
                "MainActivity.kt",
                "SettingsScreen.kt",
                "TimetableDb.kt",
                "keio_bus.png",
                "kanachu_bus.png",
                "MultiBusAndLowBandwidthTest.kt",
                "TrainFrontIconResolverTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-realtime-nishitokyo-bus-detail-card-and-icon",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "西東京バスのリアルタイム位置確認画面を電車カード統一デザイン＆専用バス正面アイコンへ刷新",
            summary = "地図上で西東京バスのリアルタイム車両をタップした際の表示を、従来の簡易ダイアログから電車位置確認画面（RealtimeJrTrainDetailCard）と統一されたスタイリッシュなボトム詳細カード（RealtimeNishiTokyoBusDetailCard）へ全面刷新しました。列車アイコンと同じ82×98pxドット絵テイストの西東京バス正面アイコン（nishitokyo_bus.png：赤・青帯・オレンジLED行先・ノンステップ標識・緑ナンバー再現）を新規制作して搭載し、系統番号バッジ・遅延ステータス・ダーク調の停留所間プログレスバー・「次の停留所の時刻表を見る」・地図追従ボタンを備えました。",
            modifiedFiles = listOf(
                "nishitokyo_bus.png",
                "HobbyModeUi.kt",
                "MainActivity.kt",
                "TrainFrontIconResolver.kt",
                "TrainFrontIconResolverTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-offline-wiki-tokai-and-chuo-main-expansion",
            date = "2026/12/06",
            category = ChangeCategory.MAP,
            title = "JR東海（熱海〜静岡〜浜松〜豊橋）および中央本線（相模湖〜大月〜甲府〜小淵沢）へオフラインWikipedia解説を大幅拡充",
            summary = "同梱のオフラインWikipedia解説DB（wiki_spots.db）に、JR東海 東海道本線沿線（熱海〜豊橋の全43駅、熱海城・三嶋大社・沼津港・三保の松原・久能山東照宮・駿府城・掛川城・浜松城・浜名湖・吉田城等）およびJR東日本 中央本線・富士五湖沿線（相模湖〜大月〜甲府〜小淵沢の全駅、富士山・武田神社・昇仙峡・恵林寺・石和温泉・河口湖・富士急ハイランド・忍野八海・新倉山浅間公園等）の公式日本語Wikipedia要約を2,682件追加し、計9,876スポットへ拡充しました。バンドルバージョンを更新し既存端末でも自動反映されるようにするとともに、JR東海・山梨県立・静岡県立・愛知県立等の接頭辞照合にも対応しました。",
            modifiedFiles = listOf(
                "wiki_spots.db",
                "OfflineWikiRepository.kt",
                "build_wiki_spots_db.py",
                "OfflineWikiRepositoryTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-jr-central-313-icon-and-car-count-fix",
            date = "2026/12/06",
            category = ChangeCategory.FIX,
            title = "JR東海 東海道本線の編成両数（313系3両/6両）および現在地アイコン（313系・373系・285系）を修正",
            summary = "JR東海区間（熱海〜静岡〜浜松〜豊橋）の東海道本線で、JR東日本と同じ15両編成・E231/E233系アイコンになっていた不具合を修正しました。①Train Front View準拠のJR東海313系（jr_central_313.png）・373系ホームライナー（jr_central_373.png）・285系サンライズ（sunrise_285.png）正面アイコンを追加し、JR東海区間・御殿場線・身延線・飯田線で自動的に313系等を表示。②resolveRealisticCarCountでJR東海区間をJR東日本（15両）より優先判定し、普通列車は313系準拠の3両（朝夕ラッシュ時6両）、ホームライナーは3両、サンライズは14両に修正しました。",
            modifiedFiles = listOf(
                "TrainFrontIconResolver.kt",
                "TrainLcdMonitor.kt",
                "jr_central_313.png",
                "jr_central_373.png",
                "sunrise_285.png",
                "TrainFrontIconResolverTest.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-jr-central-and-chuo-main-numbering-transfers",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "LCDのJR東海（CA・CB・CC）および中央本線（CO）ナンバリング・乗換案内・通過駅表示に完全対応",
            summary = "これまでLCD上でナンバリングや乗換案内が表示されなかったJR東海区間（東海道本線 CA00熱海〜CA42豊橋・ホームライナー・サンライズ・御殿場線 CB・身延線 CC）およびJR東日本 中央本線区間（CO32大月〜CO51小淵沢）へ全面対応しました。①路線テーマ判定でJR東海をJR東日本(JT)より優先判定し、直通・会社境界（JC⇄CO、JT⇄CA）を駅単位で自動切替。②中央本線 CO32〜CO51・御殿場線 CB00〜CB18・身延線 CC00〜CC07 の公式駅番号辞書、通過駅展開コリドー、熱海〜豊橋全43駅のひらがな・ローマ字辞書を追加。③熱海・三島・沼津・吉原・富士・清水・静岡・金谷・掛川・浜松・新所原・豊橋・国府津・小田原・高尾・大月・甲府（身延線を公式CCへ修正）・小淵沢の乗換案内を整備しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-service-info-full-pages-and-cursor",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "LCD運行情報の表示時間を全ページ対応へ改善し、3/n枚目以降も確実に閲覧可能に",
            summary = "運行情報が3件以上ある場合に表示枠が2ページ分で固定されてしまい 2/n 枚目までしか表示されなかった問題を修正しました。1枚あたり5秒×全ページ数（3枚なら15秒）の表示枠を動的に確保するとともに、駅到着等で途中中断しても次回は続きのページから再開するカーソル保持と、運行情報表示中のタップによる次ページ送りに対応しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-transfer-unnumbered-line-color-square",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "LCD乗換案内のナンバリング非導入路線を路線カラー塗りつぶし正方形（■）表示に修正",
            summary = "LCDの乗換駅案内（のりかえ / Transfer）で、八高線・相模線・川越線・水戸線・水郡線・総武本線・新幹線など駅ナンバリングがない路線が細い縦棒（6dp幅）や誤記号で崩れて表示されていた不具合を修正しました。ナンバリング枠と同一サイズ・角丸の路線カラー塗りつぶし正方形（■）を表示するように統一し、1列・2列レイアウトの文字揃えも完全に揃えました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "ServiceStatusBoard.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-background-resilience-gemini-fgs-and-map-blackscreen-fix",
            date = "2026/12/06",
            category = ChangeCategory.FIX,
            title = "バックグラウンド処理を抜本強化（お出かけプランGemini継続実行＆ナビ中地図真っ黒不具合を修正）",
            summary = "アプリを閉じたり他アプリへ切り替えた際に発生していた2つのバックグラウンド不具合を根本修正しました。①お出かけプランのGemini通信を画面依存のコルーチンからプロセス共有の TripPlannerSessionManager＋Android shortService フォアグラウンドサービス（TripPlannerBackgroundService）へ移行し、アプリを閉じてもソケット切断・会話消失せず作成を継続（完了時は通知＆ホーム画面チップから即復帰）。さらに読取タイムアウトを75秒へ延長し、電波切替・一時切断時の自動リトライも実装しました。②ナビ中のバックグラウンド復帰時に地図が真っ黒になる問題に対し、MapLibreを TextureView モード（textureMode=true）へ切替＋厳密なライフサイクル状態管理＋ComponentCallbacks2メモリ対応＋復帰時のスタイル検証・強制再描画・カメラキャッシュ無効化を実装し、MainActivity へ singleTop / configChanges 設定とナビ経路自動復元を追加しました。",
            modifiedFiles = listOf(
                "TripPlannerBackgroundService.kt",
                "OfflineTripPlanner.kt",
                "MapLibreMapView.kt",
                "MainActivity.kt",
                "AndroidManifest.xml",
                "BackgroundResilienceTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-commuter-stops-recovery-service-board",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "途中停車駅展開＆推奨号車・ナビ中リカバリー再検索・首都圏リアルタイム運行情報ボードを実装",
            summary = "日々の通勤・通学と遅延時の対応力を大幅に高める3つの実用機能を追加しました。①経路詳細タイムラインの各乗車カードに、次の乗換路線・ホーム設備に基づく「乗換推奨／降車推奨号車」バッジと、ワンタップで全途中停車駅・停留所および各駅到着時刻を確認できる折りたたみドロワーを搭載。②電車・バスナビ画面の下部ダッシュボードに「再検索」ボタンを追加し、ナビを終了せずに現在地または次停車駅から「今すぐ／5分後／10分後」の代替ルートを自動検索してワンタップ切替可能にしました。③ホーム上部ヘッダーに首都圏リアルタイム運行情報チップ（平常／遅延件数／見合わせ件数）と一覧ボードを新設し、JR東日本・私鉄・地下鉄・西東京バスの最新状況（米坂線等の長期被災路線は自動除外）を重大度順で確認し、地図フォーカスや迂回検索へ直結できるようにしました。",
            modifiedFiles = listOf(
                "RoutePanel.kt",
                "ServiceStatusBoard.kt",
                "NavigationScreen.kt",
                "MainActivity.kt",
                "CommuterFeaturesTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-bus-nav-and-lecip-lcd-overhaul",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "バスナビ進行判定と車内LECIP風LCDモニター（運賃表・とまりますランプ・全停留所・乗換接続）を全面改良",
            summary = "路線バスのナビゲーションと車内LCD表示を実車LECIP OBV準拠かつ実用重視で全面刷新しました。①GPSポリライン正射影と停留所別時刻表分数により通過済み停留所へ逆戻りしない正確な次停留所・実距離・残り停留所数判定を実装し、1つ前の停留所通過直後に「次で降車！降車ボタンを押してください」アラートを発火。②事業者別カラー（西東京・京王・都営・東急・小田急・神奈中・立川・西武等）・固定fontScale・BIZ UDPゴシック/Helvetica統一・点滅時計・リアルタイム遅延表示に対応。③「次停留所/路線図」「整理券・均一運賃表」「系統・経由・行先＋降車後の電車乗換接続」の3画面切替に加え、光る「つぎ とまります」ランプとワンタップ展開の「全停留所一覧」ドロワーを搭載しました。",
            modifiedFiles = listOf(
                "BusLcdMonitor.kt",
                "NavigationScreen.kt",
                "Navigation.kt",
                "TrainLcdMonitor.kt",
                "BusLcdMonitorTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-route-detail-panel-unified-scroll-and-expandable-sheet",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "経路詳細パネルを一体スクロール＆3段階ドラッグ拡大対応へ改善しルート閲覧領域を大幅拡張",
            summary = "経路検索結果パネルで発着ボックス・日時バー・並び替え・候補タブ・サマリーカードが上部固定されてタイムライン閲覧領域が極端に狭くなっていた問題を解消しました。すべてのヘッダー要素をタイムラインと同一の LazyColumn へ統合して一体スクロール化するとともに、上部ドラッグバーのドラッグおよびワンタップ拡大/縮小ボタンで3段階（地図優先42% ⇄ 標準76% ⇄ 全画面92%）にスムーズ切替可能にしました。スクロール時も最上段へ時刻・運賃サマリーと「ナビ開始」ボタンを自動表示します。",
            modifiedFiles = listOf(
                "RoutePanel.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-route-diagram-synced-linear-crossfade",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "車内LCD路線図の日本語⇔英語切替を種別・行先と完全同期した同時等速クロスフェードへ統一",
            summary = "路線図（1段・2段とも）の駅名切替で使っていた一度消えてから現れる独立フェードを廃止し、上段の種別・行先・号車と完全に同じ sharedLangProgress（520ms・LinearEasing）による同時等速クロスフェードへ統一しました。あわせて進行バーの「分 / min」ラベルや下部注記テキストも同一タイミングで滑らかにクロスフェードするようにしています。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-phase-reset-route-first-and-route-diagram-headroom",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "車内LCDフェーズ切替直後は必ず路線図から開始＋路線図下部乗換を整理し駅名の上端見切れを解消",
            summary = "「次は」「まもなく」「この電車は」や次駅へ切り替わった瞬間を0ms基準にリセットし、切替直後は必ず最初に路線図（次は6秒・まもなく4.5秒）を表示するよう改善しました。また路線図下段の乗換バッジ帯を専用の「のりかえ / Transfer」画面へ集約して削除し、進行バーを下寄りに再配置することで駅名エリアの高さを約98dpから約120dpへ拡張。縦書き長文駅名や斜め英語駅名の上端見切れ・窮屈さを解消しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-shorter-cycles-and-transfer-priority",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "車内LCDの運行情報・ご案内周期を短縮し、乗換駅では乗換案内を最優先表示へ調整",
            summary = "駅間走行中（次は）および停車中（ただいま）の画面切替周期を短く軽快に調整しました。乗換駅接近時は運行情報よりも先に「のりかえ / Transfer」を最優先表示（路線図6秒→のりかえ6秒→路線図5秒→運行情報）し、非乗換駅も全約20.5〜22秒周期（平常運行情報4.5秒・遅延1路線6秒・車内ご案内5秒）へ短縮。乗換駅停車中も「のりかえ / Transfer」を優先時間（6〜6.5秒）で表示するようにしました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-header-numbering-spacing-tuning",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "車内LCD上部の駅ナンバリングと状態文字・駅名・時計の余白バランスを微調整",
            summary = "車内LCD中段ヘッダーで「ただいま／まもなく／この電車は」と駅ナンバリングバッジ、および駅ナンバリングと中央の駅名・右端の時計が近接して窮屈に見えていたため、状態ラベル幅と文字サイズ（4〜5文字時）を微調整し、状態ラベル⇔ナンバリング間に6dp・ナンバリング⇔駅名間に8dp・駅名⇔時計間に6dpのすっきりした余白を設けました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-header-clock-layout-fix",
            date = "2026/12/06",
            category = ChangeCategory.FIX,
            title = "車内LCD右上の現在時刻（時計）が折り返されて崩れる不具合を修正",
            summary = "車内LCDヘッダー右端の現在時刻（HH:mm）表示について、枠幅（46dp）に対して18spの時刻数字が収まらず折り返されていたため、枠幅を50dp・文字サイズを実車同様の16spへ調整し、全パーツに maxLines=1 / softWrap=false を指定して常に1行で整然と表示されるようにしました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-service-info-pacing-font-clip-and-longterm-filter",
            date = "2026/12/06",
            category = ChangeCategory.FIX,
            title = "車内LCD運行情報の切替速度・フォント統一・文字見切れ修正＋米坂線など長期被災情報の除外",
            summary = "車内LCDの運行情報・乗換案内画面について4点を修正・統一しました。①遅延情報のページ切替を表示開始同期の8秒固定（複数路線時は運行情報枠を16秒へ拡張、乗換一覧・停車中切替も7秒）に緩和し、表示直後に1〜2秒で切り替わる現象を解消。②運行情報・車内案内が3秒ごとの英語サイクルで欧文フォントへ化ける不具合を修正し、日本語は BIZ UDPゴシック・英数字は Helvetica に完全統一。③LCD筐体内を fontScale=1f 固定＋運行情報本文の文字数連動サイズ/行数調整と乗換一覧の幅制約により文字見切れを防止。④米坂線の豪雨被災・バス代行輸送など長期運休や遠方ローカル線の運行情報を自動除外するようにしました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-saikyo-e233-service-info-and-transfer-list",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "車内LCDの運行情報と乗換駅案内を実車埼京線E233-7000形式（運行情報 / Train Information・のりかえ / Transfer）へ刷新",
            summary = "埼京線E233-7000（三菱セサミクロ）実車の表示様式に合わせ、白地オープンレイアウト＋左右フェードのグレー見出しリボンを採用しました。運行情報画面は「運行情報 / Train Information」リボン下に墨字ゴシックの「【路線名　遅延】」＋本文＋右下「1/2」ページ表示で再現。さらに乗換駅では停車中（ただいま）および接近中（次は）に「のりかえ / Transfer」画面を自動表示し、公式路線記号（JY・JS等）＋日本語路線名＋英語路線名を中央揃えで案内（経路上の乗換路線は赤文字で強調）します。あわせて大崎・恵比寿・渋谷・新宿・池袋で埼京線（JA）と湘南新宿ライン（JS）を分離し、埼京線乗車時にも湘南新宿ラインが正しく乗換案内されるようにしました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-authentic-jr-vis-service-info-and-jis-pictograms",
            date = "2026/12/06",
            category = ChangeCategory.UI,
            title = "駅間LCDの運行情報・車内ご案内を実車JR東日本VIS／セサミクロ準拠デザインへ刷新",
            summary = "駅間走行中に表示される運行情報・乗換/マナー画面からスマホカード調の角丸枠や「タップで切替」フッターを撤廃し、実車のJR東日本VIS／三菱セサミクロそのままのデザインへ刷新しました。運行情報画面は上半分ガラス光沢メタリック見出しバー＋遅延・見合わせ時の1路線スポットライト表示（公式路線記号・特大路線名・3D立体ステータススタンプ・太い路線色帯・本文・他路線ティッカーの自動ローテーション）と平常運転時のシャープな格子ステータス表を実装。車内ご案内画面も実車風の「のりかえのご案内」スキーマと、大型JIS鉄道ベクターピクトグラム（携帯電話電源OFF禁止円／閉まるドア＆黄色警戒帯／リュック前抱え）付きマナー画面へ刷新しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-06-lcd-between-station-service-info-and-onboard-guide",
            date = "2026/12/06",
            category = ChangeCategory.FEATURE,
            title = "駅間走行中の車内LCDに実車風の「運行情報」「乗換・車内ご案内」自動切替表示を追加",
            summary = "駅間走行中（NEXT_STATION）の下段LCDエリアで、路線進行バーに加えて実車VIS/セサミクロ準拠の「運行情報（Service Information）」および「乗換・降車ご案内＆車内マナー（Onboard Information）」を自動で巡回表示するようにしました。JR東日本公式運行情報・ODPT・どこトレ・私鉄/地下鉄運行情報とリアルタイム連動し、遅延・運転見合わせ時は乗車路線・乗換路線を最優先でアラート表示、平常運転時は接続路線の平常運転ボード、オフライン時は定刻ダイヤ案内へ自然に適応します。下段LCDタップで任意に即座のページ切替も可能です。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "JrEastRealtimeManager.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-lcd-remove-alight-badges-and-enlarge-long-station-names",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "車内LCDの降車駅バッジ装飾を廃止して赤文字強調へ統一＋上部画面の長い駅名を実車準拠の大型表示へ改善",
            summary = "車内LCD上部の「降車駅 / Alight / 構内図」バッジ、下段路線図の「降車 / Alight」バッジ・オレンジ枠線、所要時間カプセルの黄色強調装飾をすべて廃止し、降車駅はすっきりした赤文字（#DC2626）のみで強調するよう統一しました。また上部ヘッダーはバッジ領域を解放しつつ左右余白を詰め、長い駅名（武蔵小金井・にしはちおうじ・せいせきさくらがおか・Seiseki-Sakuragaoka 等）でも縦サイズを小さくしすぎず実車LCD同様の長体（scaleX）を優先して大きく見やすく表示するよう調整しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-timetable-stationary-screen-coords-and-map-pause",
            date = "2026/12/05",
            category = ChangeCategory.FIX,
            title = "時刻表スワイプの1フレームおき振動（座標フィードバック）と背面地図の120ms列車/コンパス描画競合を根本解消",
            summary = "移動するSurface内にnestedScroll/draggableを置いたことでローカル座標がズレて1フレームおきにdelta=0のガクツキが発生していた問題を、静止した外側Boxのスクリーン絶対座標（PointerEventPass.Initial）による直接1:1トラッキング＋Spline慣性引き継ぎへ置換して根本解消しました。さらに、時刻表表示中は背面MapLibreの600列車120ms毎GeoJSONメインスレッド更新ループと60Hzコンパス描画を一時停止し、シートの動的シャドウ再描画も廃止して120Hzスワイプに専念できるようにしています。",
            modifiedFiles = listOf(
                "DepartureSheet.kt",
                "MapLibreMapView.kt",
                "MainActivity.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-timetable-google-maps-3stage-inwindow-sheet",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "時刻表シートをGoogleマップ同等の同一ウィンドウ3段階シート（ハーフ⇄全画面⇄閉じる）＋120fps同期スワイプへ刷新",
            summary = "別Dialogウィンドウで固定58%表示だったModalBottomSheetを廃止し、Activity同一ウィンドウ内で120Hz VSync完全同期するGoogleマップ方式の3段階ボトムシート（ハーフ表示⇄全画面展開⇄閉じる）へ刷新しました。リスト上スワイプで全画面へ滑らかに展開してそのままシームレスにスクロールでき、先頭からの下ドラッグでハーフ／閉じへ自然に遷移します。同期Float state＋graphicsLayer移動によりスワイプ中の再コンポーズ・再レイアウトを0回にし、不透明サーフェス化（背面GLSurfaceViewとの毎フレーム合成を排除）・2行目の単一AnnotatedString化・電波アイコンのdrawWithCache化も合わせて実施しました。",
            modifiedFiles = listOf(
                "DepartureSheet.kt",
                "TimetableSwipeOptimizationTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-timetable-swipe-smoothness-120hz",
            date = "2026/12/05",
            category = ChangeCategory.FIX,
            title = "時刻表シートのスワイプ・スクロール挙動のカクツキと不安定さを全面改善",
            summary = "120Hz端末でも時刻表スワイプ時に挙動が不安定・カクツク根本原因をすべて解消しました。(1) 全時間帯時刻表で1時間あたり50〜120便を単一FlowRow＋Material3 Surfaceで一括生成していた構造を、事前計算済みの固定列チャンク行＋軽量セルへ刷新、(2) 発車一覧・停車駅詳細・路線/方面フィルターの全LazyColumn/LazyRowへ一意key・contentType・固定ビューポート高さ・事前解決済みUIモデルを導入し、停車駅行のIntrinsicSize.Min二重計測をdrawBehind 1パス描画へ置換、(3) MainActivityからStationTimetableOverlayを分離して地図方位・GPS・リアルタイム更新によるスワイプ中の割り込み再コンポーズおよび全時間帯クエリ再実行を遮断、(4) 背景の電車透かし画像をIOスレッド非同期デコード＋RGB_565縮小＋Image(alpha)直接描画へ変更してオフスクリーンsaveLayerを排除、(5) ヘッダー専用graphicsLayer下スワイプ閉じを追加しました。",
            modifiedFiles = listOf(
                "DepartureSheet.kt",
                "TrainWatermark.kt",
                "MainActivity.kt",
                "TimetableSwipeOptimizationTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-compact-place-sheet-google-maps-style",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "地名・駅検索時の詳細シートをGoogleマップ風のコンパクトなUIへ刷新（Wikipedia解説維持）",
            summary = "検索結果やスポット表示時のボトムシートで移動手段・出発地・距離・下部ボタンが縦に大きく展開されていた構成を見直し、ドラッグハンドル＋タイトル・1行サブタイトル＋丸型ボタン（★・×）＋横スクロールのアクションピル列（経路 / ナビ開始 / 時刻表 / 移動手段切替 / 出発地変更）へコンパクトに整理しました。Wikipedia解説カードはそのまま維持し、移動手段や日時・出発地クイック選択はタップで展開する折りたたみパネルへ集約しています。また2km超の遠方検索時は自動的に電車・バスを初期選択し、地図上の駅を直接タップして時刻表を開く動作は従来通り維持しています。",
            modifiedFiles = listOf(
                "RoutePanel.kt",
                "MainActivity.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-multi-operator-route-search-and-sort-modes",
            date = "2026/12/05",
            category = ChangeCategory.FEATURE,
            title = "別会社ルート自動探索（高尾〜新宿の京王線等）＋「早い順 / 安い順 / 乗換少」切替・早安楽バッジ追加",
            summary = "所要時間最速の路線（JR中央線など）だけで候補が独占されていた経路探索エンジンを多経路・別事業者探索対応へ強化しました。高尾〜新宿で北野を経由指定しなくてもJR中央線と京王線ルートが自動で両方候補に挙がり、同一私鉄内の乗換通し運賃（例: 京王高尾線＋京王線＝410円通算）も正確化しています。経路パネルには「早い順 / 安い順 / 乗換少」切替バーと、路線名・運賃・乗換回数・「早 / 安 / 楽」バッジ付き候補タブを追加し、「1本前」探索も直前便を正確に拾うよう改善しました。",
            modifiedFiles = listOf(
                "RouteSearch.kt",
                "RoutePanel.kt",
                "MainActivity.kt",
                "MultiCorridorRouteRankingTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-yamanote-loop-aspect-headsigns",
            date = "2026/12/05",
            category = ChangeCategory.FIX,
            title = "山手線の行先を「大崎行き」ではなく駅別の「〇〇・〇〇方面」表記へ修正",
            summary = "GTFS/ODPTデータ上で大崎終点として収録されている山手線環状列車について、現在駅と次停車駅（および列車番号）から外回り／内回りを正確に判定し、「渋谷・新宿方面」「池袋・上野方面」「品川・東京方面」などのJR東日本公式2駅方面表記へ自動解決する YamanoteHeadsignResolver を追加しました。発車標・全日時刻表・経路検索・ナビ案内・車内LCD・列車レーダーへ全面反映し、「方面行き」の二重表記も防止したほか、山手線外回り／内回りの出発番線判定も連動して正確化しています。",
            modifiedFiles = listOf(
                "YamanoteHeadsignResolver.kt",
                "TimetableDb.kt",
                "RouteSearch.kt",
                "DepartureSheet.kt",
                "RoutePanel.kt",
                "Navigation.kt",
                "NavigationScreen.kt",
                "TrainLcdMonitor.kt",
                "JrEastRealtimeManager.kt",
                "YamanoteHeadsignResolverTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-settings-concise-descriptions",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "設定画面や各種機能の紹介文を簡潔で読みやすい表現に整理",
            summary = "設定画面（検索アシスト・ナビ/車内LCD・省電力モード・趣味モード・地図/道路管理・時刻表/GTFS更新・リアルタイム運行情報・各種ダイアログ）およびマイ駅・制覇マップ・行程プランナーの機能説明文を、一目で内容が伝わる簡潔な表現へ統一しました。",
            modifiedFiles = listOf(
                "SettingsScreen.kt",
                "LiveTimetableAutoUpdater.kt",
                "DailyOfflineHub.kt",
                "ConquestTracker.kt",
                "OfflineTripPlanner.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-map-heading-beam-tracking-and-compass-placement",
            date = "2026/12/05",
            category = ChangeCategory.MAP,
            title = "通常地図に向いている方向ビーム＋ヘディングアップ追従を追加＆コンパス重なりを解消",
            summary = "ナビ未起動で地図を見ながら歩く際に向きがわかるよう、通常地図の現在地アイコンにGoogleマップ風の青い扇形ビーム＋方向ポインタ（RenderMode.COMPASS）を追加し、現在地ボタンの2段階タップで「現在地追従（北上）」⇄「向いている方向を上にするヘディングアップ追従」を切り替えられるようにしました（目的地カード・経路プレビュー表示中も右端ボタンから利用可能）。また、ホーム上部検索バーやナビ中の3D切替ボタンと重なっていたコンパス位置を実測高さベースで重ならない配置へ移動しました。",
            modifiedFiles = listOf(
                "ic_map_location_heading_beam.xml",
                "MapLibreMapView.kt",
                "MainActivity.kt",
                "PowerOptimizationPolicyTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-battery-power-optimization-nav-gps-odpt",
            date = "2026/12/05",
            category = ChangeCategory.FIX,
            title = "ナビ・経路検索時の大幅な省電力化（CPU・GPU・GPS・通信量の全面最適化）",
            summary = "外出時の長時間利用での電池消費を抑えるため、①ナビ地図の無条件60〜120fps描画・毎フレームflatMap/投影・無条件moveCamera・MapLibreMapView全体再コンポーズを廃止し、走行30fps（電車20fps）・停車時0fpsスリープ・Canvas描画フェーズ限定化へ改修、②GPSの3重稼働（常時GPS制覇リスナー・常時コンパスセンサー・一律1HzナビGPS）を解消しPASSIVE共用・設定/検索画面裏のGPS自動停止・徒歩/自転車/乗車待ち/電車/静止に応じた適応型GPS制御へ移行、③ODPTリアルタイム通信の15秒連打・バックグラウンド継続・304時ディスク再パースを解消し60〜180秒のフォアグラウンド限定差分更新へ最適化、④車内LCDのシェブロン・強調号車点滅の不要な毎フレーム再コンポーズを撤廃し、設定に「省電力モード」を追加しました。",
            modifiedFiles = listOf(
                "MapLibreMapView.kt",
                "Navigation.kt",
                "MainActivity.kt",
                "LowBandwidthHttpHelper.kt",
                "JrEastRealtimeManager.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "NishiTokyoBusRealtimeManager.kt",
                "TrainLcdMonitor.kt",
                "AppSettings.kt",
                "SettingsScreen.kt",
                "PowerOptimizationPolicyTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-lcd-station-roll-compact-vertical-travel",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "車内LCD駅名ロールの上下移動幅をコンパクト化（±0.67H → ±0.42H）",
            summary = "等速520msの線形つぶれロールのキレと動き方はそのまま維持しつつ、切替時に文字が上下端へ行き過ぎていた移動幅（LCD_STATION_ROLL_PIVOT_RATIO）を 0.67f から 0.42f へ縮小しました。旧・新駅名が重ならず、かつ中段ヘッダー枠の内側でコンパクトに収まって入れ替わります。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-lcd-saikyo-pixel-measured-linear-squash-roll",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "埼京線LCD駅名つぶれロールを1920x1080実車動画の33msピクセル実測値へ完全一致化",
            summary = "埼京線LCD実車動画（北与野→Kita-Yono→きたよの）を33ms刻みでピクセル計測し、中央駅名の潰れ動作を実測値（誤差0.5px未満）へ完全再現しました。等速520ms (LinearEasing) で、ヘッダー高さH基準の対称消失点（±0.67H）へ向かって旧駅名が scaleY 1→0・y 0→+0.67H で下端緑ライン際へ潰れ込みつつフェードアウトし、同時に新駅名が上端から scaleY 0→1・y -0.67H→0 で縦に伸びながら降りてくる実車特有のキレと余白を再現しています。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-lcd-saikyo-cylinder-roll-and-synced-crossfade",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "埼京線LCD実車動画準拠の3D円筒ロール駅名切替＋500ms同期クロスフェードへ改修",
            summary = "埼京線LCD実車動画の50msコマ解析に基づき、中央の特大駅名（北与野→Kita-Yono→きたよの）を3D縦円筒ロール＋同時クロスフェード（LcdStationCylinderRoll: 上端から新駅名がsin(θ)で起き上がりつつ降りてきて、旧駅名がcos(θ)で下端へ潰れながら消える500ms ease-in-out）へ刷新しました。同時に種別・行先・「次は/Next」・号車表示は枠を一切動かさず同一500ms進捗で同時クロスフェードさせ、言語順も実車通りの「漢字(3秒)→英語(3秒)→ひらがな(3秒)」へ統一しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-05-lcd-lang-crossfade-300ms-ease-in-out",
            date = "2026/12/05",
            category = ChangeCategory.UI,
            title = "車内LCDの言語切替アニメーションを300ms ease-in-out同期クロスフェードへ刷新",
            summary = "従来の縦押しつぶしロール（VisVerticalSquashRoll）を廃止し、旧テキスト（opacity 1→0、translateY 0→+文字高さ15%）と新テキスト（opacity 0→1、translateY −文字高さ15%→0）を同一位置で同時駆動する300ms ease-in-outクロスフェード（LcdLangCrossfade）へ作り直しました。種別バッジ枠・号車プレート枠・駅ナンバリング・路線カラー線は一切動かさず、種別・行先・駅名・「次は/Next」・号車表示のテキストのみを単一の共有Animatableで完全同期し、graphicsLayerのみで描画してレイアウト再計算をゼロにしています。表示保持時間と切替時間も定数で分離しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-station-platform-directory-all-db-lines",
            date = "2026/12/04",
            category = ChangeCategory.FEATURE,
            title = "DB収録全路線の単式・島式・相対式など出発番線固定駅の番線データを大幅拡充（高尾駅は変更なし）",
            summary = "高尾駅の専用解決ロジックには一切触れず、DBに収録されている各鉄道事業者（JR東日本：山手・京浜東北・中央線快速・中央総武各駅停車・青梅・五日市・南武・横浜・武蔵野・埼京・横須賀線、JR東海：東海道本線、東京メトロ全9路線、都営地下鉄4線＆日暮里・舎人ライナー、京王、小田急、東急、京急、西武、東武、つくばエクスプレス）の単式・島式・相対式・複々線方向別ホームなど行先ごとに出発番線が確定している450駅以上の番線ディレクトリ（StationPlatformDirectory）を追加しました。複数路線乗換駅は路線名で厳密に区別し、直通運転の行先でも正確に番線解決され、待避線等で変動する駅では誤った番線を出さない設計です。",
            modifiedFiles = listOf(
                "StationPlatformDirectory.kt",
                "PlatformAndCarResolver.kt",
                "TimetableDb.kt",
                "StationPlatformDirectoryTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-timetable-ultra-fast-loading",
            date = "2026/12/04",
            category = ChangeCategory.FIX,
            title = "駅・バス停の時刻表表示を劇的に高速化（N+1全件スキャン・30万行バス集計・UI待機を解消）",
            summary = "急いでいるときに駅・バス停の時刻表が開くまで数秒〜数十秒かかっていた根本原因5点を特定し全面高速化しました。(1) 当駅始発判定の1便あたり190万行スキャンを廃止し、最終表示便のみへインデックス活用の一括バッチ照合へ置換、(2) 西東京バスリアルタイム照会時の30万行全便ロードをライブ配信時かつ対象便のみに限定（オフライン時は即時0ms返却）、(3) 新宿・渋谷等の大規模複数ID駅で2時間ウィンドウ先読み＋駅ID別インデックス直読によりTEMP B-TREE全時間帯ソートを排除、(4) 遅延フィード非アクティブ時の350行過去ルックバックとtrips全件キャッシュ読込をスキップ、(5) 直近の発車便を最優先で即時表示し路線一覧や折りたたみ済みの過去便を後から非同期補完＋駅グループ・サービス・路線キャッシュ＆SQLite mmap/キャッシュPRAGMAを適用しました。",
            modifiedFiles = listOf(
                "TimetableDb.kt",
                "NishiTokyoBusRealtimeManager.kt",
                "JrEastRealtimeManager.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "KeioDatabase.kt",
                "MainActivity.kt",
                "OdptPrivateRailRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-lcd-intro-3d-curved-e233-face",
            date = "2026/12/04",
            category = ChangeCategory.UI,
            title = "LCD導入アニメのE233-0前面を実車同様の3D弓なり曲面・立体陰影へ強化",
            summary = "前面を平面クワッドから3D弓なり曲面（中央前方張り出し＋裾絞り＋多分割曲面パス）へ刷新し、円筒シェーディングの白FRP前面・凹みベベル付きブラックマスク・横長カプセル型HID前照灯＆尾灯・運転席＆TIMS計器盤・白FRP顎とバンパーの立体段差影・手前突出3D密着連結器＆右側面厚み付き強化スカート・前面(明)と側面(一段落ち着いたステンレス陰影)の指向性ライティングコントラストを実装しました。",
            modifiedFiles = listOf(
                "TrainLcdIntroAnimation.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-lcd-intro-vrm5-high-detail-e233",
            date = "2026/12/04",
            category = ChangeCategory.UI,
            title = "LCD導入アニメのE233-0クハをVRM5本家準拠の細部ディテールへ徹底リアル化",
            summary = "好評だったワイド低重心プロポーションを維持しつつ細部を大幅にリアル化しました。丸角FRP前面（ツインHID前照灯＋赤色LED尾灯・実テキスト入り前面LED［運番/種別/行先］・運転室内仕切り＆グラスコックピットTIMS微光・ダブルパンタグラフワイパー・JRロゴ・バンパー足掛け凹み・ジャンパ栓＆ブレーキホース・2段電気連結器付き密着連結器）、歩み板＆FRP端カバー＆上面ファン影付きAU726B冷房、2トーンSUS301Lステンレス質感・車側灯・ドア上水切り・空気配管＆冷却ルーバー付き床下機器・フランジ光沢＆ダンパ付きTR255台車、砕石バラスト＆接地影付き軌道を実装しました。",
            modifiedFiles = listOf(
                "TrainLcdIntroAnimation.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-lcd-intro-vrm5-e233-proportions",
            date = "2026/12/04",
            category = ChangeCategory.UI,
            title = "LCD導入アニメのE233-0クハをVRM5実車比率（ワイド低重心＆2点透視斜め軌道）へ調整",
            summary = "縦長に見えていた車体高をカード高さ依存から前面幅基準（高さ＝前面幅×0.86のワイドボディ比率）へ改め、参照モデルのクハE233-50左斜め3/4構図に忠実な低重心プロポーションへ修正しました。左下から右奥へ斜めに伸びる枕木＋鋼鉄レールと2点透視の車体勾配を完全に一致させ、低床AU726B冷房・屋根上アンテナ・コンパクトなTR255台車・太い腰部オレンジ帯のバランスを整えています。",
            modifiedFiles = listOf(
                "TrainLcdIntroAnimation.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-lcd-intro-closeup-unified-kuha-e233",
            date = "2026/12/04",
            category = ChangeCategory.UI,
            title = "LCD導入アニメの車両を合成感ゼロの綿密なクハ前半部クローズアップ図へ刷新",
            summary = "1両全体が細長く詰まっていた構図と前面ビットマップの合成感を解消し、先頭顔〜運転台・乗務員室扉〜第1ドア〜大型2連窓の前半部のみを実車プロポーション（高さ十分）で一貫ベクター描画しました。中央線E233-0特有の「白FRP前面＋左右コーナー帯回り込み」、運転台仕切り・コンソール・ダブルワイパー・柴田式密着連結器＆電気連結器・スプリット強化スカート・半自動ドア開閉ボタン（開/閉）・窓越しのつり革＆座席・TR255ボルスタレス台車＆空気ばねまで緻密に再現しています。",
            modifiedFiles = listOf(
                "TrainLcdIntroAnimation.kt",
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-lcd-intro-authentic-front-icon-and-kuha-side",
            date = "2026/12/04",
            category = ChangeCategory.UI,
            title = "LCD導入アニメの車両を実車正面アイコン(Train Front View)透視合成＋精密クハ側面図へ刷新",
            summary = "導入アニメーションの車両前面にアプリ収録の実車正面アイコン（Train Front View 全74種：E233-0・E353・E233-7000・E235・京王・東急・東武等）を Matrix.setPolyToPoly で斜め前面ポリゴンへピクセル単位で正確に透視投影し、帯位置・屋根・スカート高さを完全に一致させました。側面図も中央線E233-0クハの拡幅車体裾絞り・半自動ドア開閉ボタン・6:4非対称2連下降窓・AU726B冷房ルーバー・TR255ボルスタレス台車＆空気ばね・床下機器箱・Train Front View準拠の黒輪郭線まで精密に実車準拠化しました。",
            modifiedFiles = listOf(
                "TrainLcdIntroAnimation.kt",
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-lcd-train-sideview-intro-anim",
            date = "2026/12/04",
            category = ChangeCategory.FEATURE,
            title = "ナビ開始時の車両斜め側面図（中央線E233-0クハ等）→車内LCD導入アニメーション（テスト実装）",
            summary = "ナビ開始時に上部LCDカード枠内だけで完結する2.5D導入アニメーションをテスト実装しました。中央線ではJR東日本E233系0番台（クハE233-0）の斜め側面図（FRP白前面・上部ツインLED前照灯・オレンジバーミリオン太帯・屋根肩帯・AU726B冷房・台車・側面LED）から第2ドアへ回り込んで開扉し、車内の鴨居2画面トレインビジョン右画面へズームして本物のLCDへシームレスに着地します（埼京線E233-7000・横浜線・南武線・京王・東急・東武等も路線別塗装で対応）。設定画面およびLCDテスト画面からON/OFF切替・再生・タップスキップが可能です。",
            modifiedFiles = listOf(
                "TrainLcdIntroAnimation.kt",
                "TrainLcdMonitor.kt",
                "NavigationScreen.kt",
                "MainActivity.kt",
                "AppSettings.kt",
                "SettingsScreen.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-04-home-settings-maps-style",
            date = "2026/12/04",
            category = ChangeCategory.UI,
            title = "ホーム・設定画面をGoogleマップ風のマップアプリらしいデザインへ調整",
            summary = "ホームの検索バーを大きなピル型＋しっかりした影にし、右端に丸い設定ボタンを配置。クイックチップは白いピル型にカテゴリ色（ブルー・レッド・グリーン等）のアイコンを組み合わせました。設定画面はGoogleマップの設定のように白い面を全幅で並べ、ブルーのセクション見出し・太めの区切り・丸アイコン付きのデータ概要に変更し、上部バーも影付きの白バーにしました。",
            modifiedFiles = listOf(
                "AppUiKit.kt",
                "SettingsScreen.kt",
                "MainActivity.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-03-home-settings-calm-ui",
            date = "2026/12/03",
            category = ChangeCategory.UI,
            title = "ホーム画面・設定画面を装飾控えめの実用的なデザインへ刷新",
            summary = "ホーム上部の検索バーを、グラデーションの丸バッジや色付きアイコンをやめ、検索・踏切・設定を1枚の面にまとめたフラットな構成に変更し、クイックチップも単色アイコン＋細い境界線に統一しました。設定画面はグラデーションのヒーローカードと色付きアイコンタイルを廃止し、「この端末のデータ」の数値サマリーと、見出しを外に置いたフラットなセクション面に整理。上部バーも通常の面色にし、設定内のステータス表示の絵文字も取り除きました。",
            modifiedFiles = listOf(
                "AppUiKit.kt",
                "SettingsScreen.kt",
                "MainActivity.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-01-subminute-delay-strikethrough-fix",
            date = "2026/12/01",
            category = ChangeCategory.FIX,
            title = "定刻運行中なのに同一時刻へ打ち消し線・赤字表示（例: 22:50→22:50）が出る不具合を修正",
            summary = "西東京バス・JR・私鉄のリアルタイム遅延が60秒未満（30〜59秒）のとき、四捨五入で delayMinutes=1 になる一方で HH:mm 表示は変化せず「定刻通り運行中」バナーと矛盾したまま同一時刻へ打ち消し線＋赤文字が出ていた不具合を修正しました。共通関数 normalizeRealtimeDelay により±59秒以内の微小ズレを定刻(0分・0秒)に正規化し、UI側でも予定時刻と表示時刻が同一の場合は打ち消し線を出さないよう防御し、詳細バナーと停車時刻の遅延分数を同期しました。",
            modifiedFiles = listOf(
                "TimetableDb.kt",
                "NishiTokyoBusRealtimeManager.kt",
                "JrEastRealtimeManager.kt",
                "OdptPrivateRailRealtimeManager.kt",
                "DepartureSheet.kt",
                "OdptPrivateRailRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-01-departed-train-stuck-now-fix",
            date = "2026/12/01",
            category = ChangeCategory.FIX,
            title = "定刻発車済みの列車がリアルタイム位置の遅れで「今すぐ」表示のまま残る不具合を修正",
            summary = "ODPT・GTFS-RTのポーリング遅延により「当該駅停車中（currentStopSeq <= seq）」や発車後2分以内の判定が働き、定刻ダイヤで既に発車した列車が最大3分間「今すぐ」として発車一覧に残り続けていた問題を修正しました。鉄道は発車予定時刻（遅延時は遅延反映後時刻）の分を過ぎた時点で即座に出発済みへ移行させ、発車時刻表シート表示中の分跨ぎでも自動的に「前に出発した便」へ切り替わるようにしました。",
            modifiedFiles = listOf(
                "TimetableDb.kt",
                "DepartureSheet.kt",
                "OdptPrivateRailRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-12-01-lcd-door-arrow-and-terminus-bar-fix",
            date = "2026/12/01",
            category = ChangeCategory.FIX,
            title = "車内LCDドア開扉の二重矢印・終点路線バー丸先端・英語ヘッダー見切れを修正",
            summary = "ドア開閉ビュー左右壁面の開扉方向オレンジ矢印が二重に重なって見えていた補助ゴースト矢印を削除して1本の自然なグラデーション矢印に戻し、上部「進行方向 〜側のドアが開きます / Doors on the ... side will open.」の英語末尾見切れも調整しました。また、終点駅接近・停車時に8駅路線進捗バーの左先端が丸く切り替わっていた処理を廃止し、常に実車通りの左向き矢印先端（分 / min）を維持するよう修正しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-30-lcd-sesami-cro-authentic-overhaul",
            date = "2026/11/30",
            category = ChangeCategory.UI,
            title = "車内LCDを三菱電機セサミクロ（埼京線E233-7000・東急・東武）実車準拠へ全面刷新",
            summary = "埼京線E233系7000番台・東急5050/2020系・東武60000/70000系等で採用される三菱電機セサミクロ（SESAMI-cro）仕様を徹底再現しました。事業者・路線別の正確な種別カラー（埼京線快速青・通勤快速ピンク／東急各停青・急行赤・特急橙／東武普通黒・準急緑・快急青／京王・横浜線・南武線・中央線・小田急・西武・京急）、上半分ガラス光沢ベベル＆3D円柱メタリック帯、JR東日本スリーレターコード黒帯ナンバリング（SJK/IKB/SBY/OMY等）＆東急ベタ塗り白文字ナンバリング、3.5秒/2.5秒/3.5秒の日・かな・英ローテーション、右→左へ波打つ3連シェブロン矢印と終点ラウンドエンドキャップ、各駅直下の乗換路線ミニカラーチップ、JISベクターピクトグラム・先頭車流線形ノーズ・終点感謝案内バー、ドア開閉予告赤色LED点滅ランプ＆戸挟み注意黄色ラインを実装しました。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-lcd-terminus-one-stop-before",
            date = "2026/11/29",
            category = ChangeCategory.UI,
            title = "車内LCDの終点1駅前リアル再現（種別・行先消去＆「次は終点」「まもなく終点」表示）",
            summary = "実車の車内LCD（トレインビジョン）と同様に、終点1駅前発車後から最上段の種別バッジおよび「〇〇行 / for ...」表記を非表示にし、中段左のステータスを「次は終点 / つぎは しゅうてん / Next Terminus」「まもなく終点 / まもなく しゅうてん / Arriving at Terminus」へ切り替えるようにしました（途中降車駅では通常表示を維持）。",
            modifiedFiles = listOf(
                "TrainLcdMonitor.kt",
                "TrainLcdPassingStationsTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-odpt-private-rail-realtime",
            date = "2026/11/29",
            category = ChangeCategory.FEATURE,
            title = "私鉄・地下鉄共通 ODPT リアルタイム列車位置・運行情報エンジン対応（京王高尾線含む全8社）",
            summary = "ODPT の odpt:Train / odpt:TrainInformation を利用し、京王電鉄（高尾線含む全7路線）・東京メトロ・都営交通・小田急・東急・西武・東武・京急のリアルタイム列車位置・遅延・運行情報を統合取得する OdptPrivateRailRealtimeManager を追加しました。非公式時刻表（keio.bundle 等）でも路線・種別・行先・在線駅＆遅延補正時刻の4要素照合により発車標・停車駅詳細・経路検索・趣味モード地図へ正確に反映します。",
            modifiedFiles = listOf(
                "OdptPrivateRailRealtimeManager.kt",
                "TimetableDb.kt",
                "RouteSearch.kt",
                "MainActivity.kt",
                "SettingsScreen.kt",
                "OdptPrivateRailRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-pmtiles-road-extract-10pct-fix",
            date = "2026/11/29",
            category = ChangeCategory.FIX,
            title = "地図(PMTiles)からの道路データ抽出失敗＆10%停止バグの修正",
            summary = "Android上でSQLite生成時に db.execSQL(\"PRAGMA journal_mode = OFF\") が SQLiteException で必ず失敗し、そのまま Overpass API フォールバックへ落ちて10%で長時間停止していた不具合を修正しました。PRAGMA を rawQuery で安全に実行するよう改め、保存済みPMTilesがある場合は通信せず即座に端末上で抽出するよう改善しました。また OpenMapTiles（transportation層）対応・空白タイルの重複展開スキップ・Overpassフォールバックの軽量化も実施しました。",
            modifiedFiles = listOf(
                "PmtilesRoadDbBuilder.kt",
                "RoadDownloadManager.kt",
                "PmtilesRoadDbBuilderTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-jreast-realtime-strict-matching-fix",
            date = "2026/11/29",
            category = ChangeCategory.FIX,
            title = "JRリアルタイム運行情報の他路線誤取得・存在しない遅延（偽遅延）の根絶修正",
            summary = "列車番号・数字のみでの他路線フォールバック照合（横浜線847Kが他路線の847便を拾う等）を廃止し、GTFS-RTのtrip_id完全一致および正規化路線キーによる厳密照合に統一しました。また異なるstop_sequenceの時刻差分や通過済み駅のポーリング誤差から存在しない遅れが生成される不具合、発車標と停車駅詳細の遅延秒数不整合（9:50打消・9:50赤表示）、オフライン時の疑似リアルタイム表示、JR東海路線の誤対象化、および列車番号への「号車」表記をまとめて修正しました。",
            modifiedFiles = listOf(
                "JrEastRealtimeManager.kt",
                "TimetableDb.kt",
                "DepartureSheet.kt",
                "JrEastRealtimeManagerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-kikukawa-fix-tokaido-ltd-and-photos",
            date = "2026/11/29",
            category = ChangeCategory.FIX,
            title = "同名異駅（菊川駅）の時刻表混同修正・東海道本線特急統合・伊東線/サンライズ写真追加",
            summary = "駅時刻表取得時の同名駅統合に1km以内の近接座標チェックを追加し、都営新宿線「菊川」とJR東海道本線「菊川」が混同する不具合を修正しました。また「東海道本線特急」表記を廃止して「東海道本線」（種別：特急）へ統合し、伊東線（伊豆急8000系）・寝台特急サンライズ（285系）・特急踊り子（E257系）の車両写真を追加しました。",
            modifiedFiles = listOf(
                "TimetableDb.kt",
                "tools/build_jr_central_tokaido.py",
                "assets/bootstrap/jr_central_tokaido.bundle",
                "assets/bootstrap/jr_central_tokaido-info.json",
                "assets/train_photos/sunrise_285.jpg",
                "assets/train_photos/ito_line.jpg",
                "assets/train_photos/odoriko_e257.jpg",
                "TrainWatermark.kt",
                "PlatformAndCarResolver.kt",
                "JrCentralTokaidoTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-jr-central-photos-sunrise",
            date = "2026/11/29",
            category = ChangeCategory.UI,
            title = "JR東海 313系・373系車両写真の適用＆サンライズ出雲・瀬戸（寝台）表記化",
            summary = "東海道本線（JR東海）の背景車両写真に313系、特急ふじかわ・ホームライナーに373系（ふじかわ）の実写画像を適用しました。また、サンライズ号の路線名を「サンライズ出雲・瀬戸」、種別を「寝台」として専用路線化しました。",
            modifiedFiles = listOf(
                "assets/train_photos/jr_central_313.jpg",
                "assets/train_photos/jr_central_373.jpg",
                "TrainWatermark.kt",
                "tools/build_jr_central_tokaido.py",
                "assets/bootstrap/jr_central_tokaido.bundle",
                "assets/bootstrap/jr_central_tokaido-info.json",
                "DepartureSheet.kt",
                "RouteSearch.kt",
                "JrCentralTokaidoTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-jr-central-coords-icons-cars",
            date = "2026/11/29",
            category = ChangeCategory.FIX,
            title = "JR東海駅の座標精度・オレンジ東海アイコン・両数表記を修正",
            summary = "熱海〜豊橋の全43駅座標をOpenStreetMap公式駅ノードへ精密化し、地図上の駅アイコンと時刻表JRマークをオレンジ色のJR東海仕様（熱海駅はJR東日本＋JR東海の2社併記アイコン）へ修正しました。また静岡地区の普通列車が誤って15両表記になる問題を解消し、特急ふじかわ(3両)・ホームライナー(3両)・サンライズ瀬戸/出雲(14両)の両数表記を正確化しました。",
            modifiedFiles = listOf(
                "tools/build_jr_central_tokaido.py",
                "assets/bootstrap/jr_central_tokaido.bundle",
                "assets/bootstrap/jr_central_tokaido-info.json",
                "res/drawable-xxxhdpi/map_station_jr_central.png",
                "res/drawable-xxxhdpi/map_station_jr_east_central.png",
                "res/drawable-xxxhdpi/ic_jr_central_mark.png",
                "TimetableDb.kt",
                "RailStationIcons.kt",
                "PoiMapIcons.kt",
                "MapLibreMapView.kt",
                "DepartureSheet.kt",
                "PlatformAndCarResolver.kt",
                "JrCentralTokaidoTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-29-jr-central-tokaido",
            date = "2026/11/29",
            category = ChangeCategory.FEATURE,
            title = "JR東海 東海道本線（熱海〜豊橋・全43駅）の在来線実ダイヤを追加",
            summary = "非GTFS路線向けの汎用ビルダーを作成し、JR東海 東海道本線（CA00 熱海〜CA42 豊橋、普通・快速・ホームライナー・特急ふじかわ等865便）のオフライン時刻表バンドルを収録しました。熱海駅でのJR東日本との自動乗換リンク、路線記号「CA」（オレンジ）、営業キロ運賃計算・祝日ダイヤ同期にも対応しています。",
            modifiedFiles = listOf(
                "tools/build_jr_central_tokaido.py",
                "assets/bootstrap/jr_central_tokaido.bundle",
                "assets/bootstrap/jr_central_tokaido-info.json",
                "KeioDatabase.kt",
                "GtfsImporter.kt",
                "TransitUpdateManager.kt",
                "TimetableDb.kt",
                "RouteSearch.kt",
                "DepartureSheet.kt",
                "TrainLcdMonitor.kt",
                "JrFareCalculator.kt",
                "JrCentralTokaidoTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-changelog-settings",
            date = "2026/11/28",
            category = ChangeCategory.FEATURE,
            title = "設定画面に「変更ログ・修正履歴」項目を追加",
            summary = "アプリの変更内容や修正箇所（対象ファイル・カテゴリ別絞り込み・クリップボードコピー対応）を設定画面からいつでも確認できるようにしました。",
            modifiedFiles = listOf(
                "AppChangelog.kt",
                "SettingsScreen.kt",
                "AppChangelogTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-pin-camera-offset",
            date = "2026/11/28",
            category = ChangeCategory.MAP,
            title = "ピン留め・スポット選択時に下部カードと被らない自動カメラ移動",
            summary = "地図長押しピン留め・POI／踏切／列車タップ・検索結果選択時に、下部カードの実測高さを考慮してカードより上の可視エリア中央へ滑らかに移動するようにしました。カード閉じ時のガクつき防止や手動ドラッグ尊重にも対応しています。",
            modifiedFiles = listOf(
                "MapLibreMapView.kt",
                "MainActivity.kt",
                "MapStyleValidationTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-trip-planner-origin",
            date = "2026/11/28",
            category = ChangeCategory.FIX,
            title = "おでかけ行程表で指定した出発地・時刻を正しく反映",
            summary = "「新宿を９時に出発」などの全角数字・助詞「に」・各種出発地指定を正確に抽出し、現在地（GPS）へ戻らず指定駅・指定時刻を起点に行程・経路を作成するように修正しました。Gemini連携時にも指定出発地を厳守します。",
            modifiedFiles = listOf(
                "OfflineTripPlanner.kt",
                "OfflineTripPlannerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-trip-planner-history",
            date = "2026/11/28",
            category = ChangeCategory.FEATURE,
            title = "おでかけ行程表の提案履歴（最大30件）＆「〇時間〇分」表記",
            summary = "AIに相談した過去の提案を最大30件まで自動保存する「履歴」タブを追加し、再閲覧・再相談・削除に対応しました。また、60分以上の移動時間表記を「〇時間〇分」形式へ統一しました。",
            modifiedFiles = listOf(
                "OfflineTripPlanner.kt",
                "OfflineTripPlannerTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-offline-wiki",
            date = "2026/11/28",
            category = ChangeCategory.FEATURE,
            title = "オフライン Wikipedia スポット解説（Appleマップ風）を実装",
            summary = "関東圏7,194スポットの軽量Wikipedia要約DB（wiki_spots.db）を同梱し、オフライン時でもスポット選択カードに概要を表示できるようにしました。オンライン時の自動キャッシュと地図上POIピンの直接タップにも対応しています。",
            modifiedFiles = listOf(
                "OfflineWikiRepository.kt",
                "RoutePanel.kt",
                "MapLibreMapView.kt",
                "MainActivity.kt",
                "assets/bootstrap/wiki_spots.db",
                "OfflineWikiRepositoryTest.kt"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-timetable-redesign",
            date = "2026/11/28",
            category = ChangeCategory.UI,
            title = "駅時刻表シート刷新＆大型駅の発車漏れ不具合を修正",
            summary = "駅発車時刻表をGoogleマップ風のティールヘッダー・コンパクト行・見やすい発車カウントダウン（「今すぐ」統一）・Helvetica系路線記号・透過JRマークへ刷新しました。また、大型駅で当日便が途中で切れて翌朝便が出るSQLクエリ不具合を修正し、26本先まで正確に表示します。",
            modifiedFiles = listOf(
                "DepartureSheet.kt",
                "TimetableDb.kt",
                "res/drawable-xxxhdpi/ic_jr_east_mark.png"
            )
        ),
        AppChangeEntry(
            id = "2026-11-28-map-style-font-pins",
            date = "2026/11/28",
            category = ChangeCategory.MAP,
            title = "地図フォント Noto Sans JP 化・Google風POIピン・鉄道路線描画修正",
            summary = "地図ラベルを同梱 Noto Sans JP グリフへ統一し、影付きティアドロップ型POIピン・赤い目的地ピンを導入しました。また Protomaps v3/v4 の線路レイヤー両対応と落ち着いたJR・私鉄配色へ調整しました。",
            modifiedFiles = listOf(
                "MapLibreMapView.kt",
                "PoiMapIcons.kt",
                "MapAppearance.kt",
                "assets/NotoSansRegular/*.pbf",
                "MapStyleValidationTest.kt"
            )
        )
    )

    fun filterByCategory(category: ChangeCategory?): List<AppChangeEntry> {
        return if (category == null) entries else entries.filter { it.category == category }
    }

    fun formatAsPlainText(items: List<AppChangeEntry> = entries): String {
        return buildString {
            appendLine("=== OfflineTransitMap 変更ログ・修正履歴 (${items.size}件) ===")
            items.forEachIndexed { idx, e ->
                appendLine()
                appendLine("${idx + 1}. [${e.date}] [${e.category.label}] ${e.title}")
                appendLine("   ${e.summary}")
                appendLine("   修正箇所: ${e.modifiedFiles.joinToString(", ")}")
            }
        }.trim()
    }
}
