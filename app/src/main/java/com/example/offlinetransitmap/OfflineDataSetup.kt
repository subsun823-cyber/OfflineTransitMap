package com.example.offlinetransitmap

import android.content.Context
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream

internal object OfflineDataSetup {
    private val lock = Mutex()

    internal fun checkFastReadyFiles(mapFile: File, dbFile: File): Boolean {
        return mapFile.isFile && mapFile.length() >= 1024L &&
                dbFile.isFile && dbFile.length() >= 1024L &&
                !File(dbFile.path + "-wal").let { it.exists() && it.length() > 0 } &&
                !File(dbFile.path + "-journal").let { it.exists() && it.length() > 0 }
    }

    fun isFastReady(context: Context): Boolean {
        val storage = context.getSharedPreferences("data_setup", Context.MODE_PRIVATE)
        val accepted = storage.getString("accepted_notice", null) ?: return false
        val savedVersion = storage.getInt("prepared_app_version", -1)
        if (savedVersion != BuildConfig.VERSION_CODE) return false

        val mapDir = context.getExternalFilesDir("maps") ?: return false
        val dbDir = context.getExternalFilesDir("timetable") ?: return false
        val map = File(mapDir, "tokyo.pmtiles")
        val timetable = File(dbDir, "timetable.db")
        if (!checkFastReadyFiles(map, timetable)) return false
        val expectedBaseTimetableSha = runCatching {
            val files = JSONObject(context.assets.open("bootstrap/data-files.json").bufferedReader().use { it.readText() }).getJSONArray("files")
            var h: String? = null
            for (i in 0 until files.length()) {
                val obj = files.getJSONObject(i)
                if (obj.getString("id") == "timetable") {
                    h = obj.getString("sha256")
                    break
                }
            }
            h
        }.getOrNull()
        val hasRemoteUpdate = runCatching {
            !KeioDatabase.version(timetable, "transit.manifest_version").isNullOrBlank()
        }.getOrDefault(false)
        if (expectedBaseTimetableSha != null && !hasRemoteUpdate) {
            val baseMatched = runCatching {
                KeioDatabase.version(timetable, "base.timetable.asset_sha256") == expectedBaseTimetableSha
            }.getOrDefault(false)
            if (!baseMatched) return false
        }
        if (!hasRemoteUpdate) {
            for ((assetKey, _) in KeioDatabase.ALL_BUNDLES) {
                val verKey = "$assetKey.version"
                val expectedVer = runCatching {
                    JSONObject(context.assets.open("bootstrap/$assetKey-info.json").bufferedReader().use { it.readText() }).getString("sha256")
                }.getOrNull()
                if (expectedVer != null) {
                    val merged = runCatching { KeioDatabase.version(timetable, verKey) == expectedVer }.getOrDefault(false)
                    if (!merged) return false
                }
            }
        }
        return true
    }

    suspend fun prepare(context: Context, allowDownloads: Boolean = true, progress: (String) -> Unit): List<String> = lock.withLock {
        withContext(Dispatchers.IO) {
            val task = currentCoroutineContext()
            val warnings = mutableListOf<String>()
            val mapDir = requireNotNull(context.getExternalFilesDir("maps")) { "地図の保存先を開けません" }
            val dbDir = requireNotNull(context.getExternalFilesDir("timetable")) { "時刻表の保存先を開けません" }
            mapDir.mkdirs()
            dbDir.mkdirs()
            runCatching {
                mapDir.setWritable(true, false)
                dbDir.setWritable(true, false)
            }
            val targets = mapOf("map" to File(mapDir, "tokyo.pmtiles"), "timetable" to File(dbDir, "timetable.db"))
            val config = JSONObject(context.assets.open("bootstrap/data-files.json").bufferedReader().use { it.readText() }).getJSONArray("files")
            val ids = mutableSetOf<String>()
            var timetableSpec: JSONObject? = null
            for (i in 0 until config.length()) {
                val spec = config.getJSONObject(i)
                val id = spec.getString("id")
                require(ids.add(id)) { "配布設定が重複しています" }
                if (id == "timetable") timetableSpec = spec
                val target = requireNotNull(targets[id]) { "配布設定のファイル種別が不正です" }
                val size = spec.getLong("size")
                val hash = spec.getString("sha256")
                // 既存のDBが有効かつ、同梱されているベースDB（data-files.jsonのsha256）と一致する場合は上書きをスキップ
                if (target.isFile && target.length() > 0) {
                    if (id == "timetable") KeioDatabase.checkpointWalIfNeeded(target)
                    val valid = runCatching { if (id == "map") validateMap(target) else KeioDatabase.validate(target, quickCheck = false) }.isSuccess
                    if (!valid && id == "timetable") {
                        deleteDatabaseAndAux(target)
                    }
                    val bootstrapOnly = id == "timetable" && valid && runCatching { KeioDatabase.isBootstrapOnly(target) }.getOrDefault(true)
                    val assetUpToDate = if (id == "timetable" && valid) {
                        runCatching {
                            KeioDatabase.version(target, "base.timetable.asset_sha256") == hash ||
                                !KeioDatabase.version(target, "transit.manifest_version").isNullOrBlank()
                        }.getOrDefault(false)
                    } else true
                    if (valid && !bootstrapOnly && assetUpToDate) continue
                }
                extractOrDownloadSpec(context, spec, id, target, allowDownloads, warnings, progress) { task.ensureActive() }
            }
            progress("地下鉄・私鉄・バスの駅・バス停・時刻表を準備中…")
            val target = targets.getValue("timetable")

            val bundleNotes = try {
                mergeAllMissingBundles(context, dbDir, target, progress) { task.ensureActive() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 既存の timetable.db の内部ページが破損していた場合、クリーンな同梱ベースDBから自動修復して再実行する
                val spec = timetableSpec ?: throw e
                progress("既存の時刻表データを修復しています…")
                deleteDatabaseAndAux(target)
                extractOrDownloadSpec(context, spec, "timetable", target, allowDownloads, warnings, progress) { task.ensureActive() }
                mergeAllMissingBundles(context, dbDir, target, progress) { task.ensureActive() }
            }
            warnings.addAll(bundleNotes)

            val map = targets.getValue("map")
            if (map.isFile) validateMap(map) else warnings.add("地図データが未準備です。配布元が設定されるまで、背景地図なしで駅を表示します。")
            // データの範囲を端末ごとに確認可能にする。
            if (runCatching { KeioDatabase.isBootstrapOnly(target) }.getOrDefault(false)) warnings.add("この端末には京王・小田急・JR中央本線などの初期シードのみ収録されています。JR全線・西東京バス入り時刻表の配布設定が必要です。")
            warnings
        }
    }

    private fun extractOrDownloadSpec(
        context: Context,
        spec: JSONObject,
        id: String,
        target: File,
        allowDownloads: Boolean,
        warnings: MutableList<String>,
        progress: (String) -> Unit,
        checkActive: () -> Unit
    ) {
        val size = spec.getLong("size")
        val hash = spec.getString("sha256")
        val label = if (id == "map") "地図" else "時刻表"
        var lastPercent = -1
        val report: (Long) -> Unit = { bytes ->
            checkActive()
            val percent = (bytes * 100.0 / size).toInt()
            if (percent != lastPercent) {
                progress("$label を準備中 $percent%")
                lastPercent = percent
            }
        }
        val asset = spec.optString("asset")
        val url = spec.optString("url")
        require(asset.isNotBlank() xor url.isNotBlank()) { "同梱ファイルまたは配布URLを指定してください" }
        if (url.isNotBlank() && !allowDownloads) {
            warnings.add("$label のダウンロードを省略しました。次回の起動時に再度取得します。")
            return
        }
        val part = if (asset.isNotBlank()) {
            DataFileIO.stage(context.assets.open(asset), target, size, hash, report)
        } else DataFileIO.download(url, target, size, hash, report)
        try {
            if (id == "map") {
                validateMap(part)
            } else {
                KeioDatabase.validate(part, quickCheck = false)
                KeioDatabase.setAppDataValue(part, "base.timetable.asset_sha256", hash)
                KeioDatabase.checkpointWalIfNeeded(part)
                KeioDatabase.checkpointWalIfNeeded(target)
                TimetableDb.closeAndInvalidateAll()
            }
            if (id == "timetable") checkNoWal(target)
            checkActive()
            DataFileIO.commit(part, target)
        } finally {
            deleteDatabaseAndAux(part, closeGlobal = false)
        }
    }

    private fun mergeAllMissingBundles(
        context: Context,
        dbDir: File,
        target: File,
        progress: (String) -> Unit,
        checkActive: () -> Unit
    ): List<String> {
        val notes = mutableListOf<String>()
        val existingVersions = if (target.exists() && target.length() > 0) {
            runCatching { KeioDatabase.getAllVersions(target) }.getOrDefault(emptyMap())
        } else emptyMap()

        data class BundleTask(val assetName: String, val prefix: String, val version: String, val size: Long)
        val pending = mutableListOf<BundleTask>()

        for ((assetName, prefix) in KeioDatabase.ALL_BUNDLES) {
            val info = runCatching {
                JSONObject(context.assets.open("bootstrap/$assetName-info.json").bufferedReader().use { it.readText() })
            }.getOrNull() ?: continue
            val version = info.getString("sha256")
            val size = info.getLong("size")
            if (!target.exists() || target.length() == 0L || existingVersions["$assetName.version"] != version) {
                pending.add(BundleTask(assetName, prefix, version, size))
            }
            notes.add(info.getString("note"))
        }

        if (pending.isEmpty()) return notes

        KeioDatabase.checkpointWalIfNeeded(target)
        checkNoWal(target)
        val staged = File(dbDir, "timetable.new.db")
        try {
            clearStaging(staged)
            var stagedInitialized = if (target.exists() && target.length() > 0L) {
                target.copyTo(staged, overwrite = true)
                true
            } else {
                false
            }
            val wasFresh = !stagedInitialized

            pending.forEachIndexed { index, bundle ->
                checkActive()
                val opLabel = KeioDatabase.operatorDisplayNameForPrefix(bundle.prefix, bundle.assetName)
                progress("時刻表データを統合中 ($opLabel ${index + 1}/${pending.size})…")
                val seedName = File(dbDir, "${bundle.assetName}-seed.db")
                val seed = DataFileIO.stage(
                    GZIPInputStream(context.assets.open("bootstrap/${bundle.assetName}.bundle")),
                    seedName,
                    bundle.size,
                    bundle.version
                )
                try {
                    KeioDatabase.validate(seed, quickCheck = false)
                    if (!stagedInitialized) {
                        seed.copyTo(staged, overwrite = true)
                        stagedInitialized = true
                    }
                    KeioDatabase.merge(staged, seed, bundle.version, bundle.prefix, "${bundle.assetName}.version")
                } finally {
                    deleteDatabaseAndAux(seed, closeGlobal = false)
                    deleteDatabaseAndAux(seedName, closeGlobal = false)
                }
            }

            if (wasFresh && stagedInitialized) {
                KeioDatabase.markBootstrapOnly(staged)
            }
            checkActive()
            KeioDatabase.checkpointWalIfNeeded(staged)
            TimetableDb.closeAndInvalidateAll()
            DataFileIO.commit(staged, target)
        } finally {
            clearStaging(staged)
        }
        return notes
    }

    private fun deleteDatabaseAndAux(file: File, closeGlobal: Boolean = true) {
        if (closeGlobal) {
            TimetableDb.closeAndInvalidateAll()
        }
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            runCatching { File(file.path + suffix).delete() }
        }
    }

    private fun checkNoWal(file: File) {
        check(!File(file.path + "-wal").let { it.exists() && it.length() > 0 }) { "時刻表データの更新が完了していません。アプリを終了してから再度お試しください" }
    }

    private fun clearStaging(file: File) {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val temporary = File(file.path + suffix)
            check(!temporary.exists() || temporary.delete()) { "準備中ファイルを整理できません。空き容量・保存先を確認してください" }
        }
    }

    private fun validateMap(file: File) {
        check(file.length() >= 127) { "地図ファイルが不完全です" }
        file.inputStream().use { input ->
            val header = ByteArray(8)
            check(input.read(header) == 8 && header.copyOfRange(0,7).toString(Charsets.US_ASCII) == "PMTiles" && header[7].toInt() == 3) { "PMTiles v3 の地図ファイルではありません" }
        }
    }
}

@Composable
internal fun PreparedOfflineApp(content: @Composable (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val storage = remember { context.getSharedPreferences("data_setup", Context.MODE_PRIVATE) }
    val initialCachedNotice = remember { storage.getString("accepted_notice", null) }
    val initiallyReady = remember { initialCachedNotice != null && OfflineDataSetup.isFastReady(context) }

    if (initiallyReady) {
        // すでに準備完了済みなら、待ち時間ゼロで即座にアプリを開始
        content(initialCachedNotice.orEmpty())
        return
    }

    var attempt by remember { mutableIntStateOf(0) }
    var allowDownloads by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf("オフラインデータを確認中…") }
    var failure by remember { mutableStateOf<String?>(null) }
    var notes by remember { mutableStateOf<List<String>?>(null) }
    var accepted by remember { mutableStateOf(false) }

    LaunchedEffect(attempt) {
        failure = null
        try {
            val result = OfflineDataSetup.prepare(context, allowDownloads) { progress = it }
            notes = result
            val noticeStr = result.joinToString("\n")
            val isNoticeAccepted = storage.getString("accepted_notice", null) == noticeStr
            if (isNoticeAccepted) {
                storage.edit().putInt("prepared_app_version", BuildConfig.VERSION_CODE).apply()
            }
            accepted = isNoticeAccepted
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            android.util.Log.e("PreparedOfflineApp", "prepare failed", e)
            failure = "データを準備できませんでした。通信と空き容量を確認してください。\n${e.message.orEmpty()}"
        }
    }
    val ready = notes
    if (ready != null && accepted) {
        content(ready.joinToString("\n"))
    } else {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("オフラインデータの準備", style = MaterialTheme.typography.headlineSmall)
                if (failure != null) {
                    Text(requireNotNull(failure))
                    Button(onClick = { allowDownloads = true; attempt++ }) { Text("再試行") }
                    Button(onClick = { allowDownloads = false; attempt++ }) { Text("同梱・保存済みデータで開始") }
                } else if (ready != null) {
                    ready.forEach { Text(it) }
                    Text("取得済みのデータは、次回から通信なしで利用できます。")
                    Button(onClick = {
                        val noticeStr = ready.joinToString("\n")
                        storage.edit()
                            .putString("accepted_notice", noticeStr)
                            .putInt("prepared_app_version", BuildConfig.VERSION_CODE)
                            .apply()
                        accepted = true
                    }) { Text("開始") }
                } else {
                    CircularProgressIndicator()
                    Text(progress)
                    Text("初回起動時に収録データを展開します。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
