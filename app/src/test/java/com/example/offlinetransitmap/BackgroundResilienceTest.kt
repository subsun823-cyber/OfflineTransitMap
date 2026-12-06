package com.example.offlinetransitmap

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class BackgroundResilienceTest {

    @Test
    fun mapViewLifecycleState_keepsBalancedTransitionsAndDetectsBackgroundReturn() {
        val log = ArrayList<String>()
        val state = MapViewLifecycleState()

        // 初回起動: ON_CREATE -> ON_START -> ON_RESUME
        state.handleCreate { log.add("create") }
        state.handleStart({ log.add("create") }, { log.add("start") })
        val firstReturn = state.handleResume({ log.add("create") }, { log.add("start") }, { log.add("resume") })
        assertFalse(firstReturn)
        assertEquals(listOf("create", "start", "resume"), log)

        // 重複 ON_RESUME / ON_START は冪等で二重呼び出しされない
        val dupResume = state.handleResume({ log.add("create") }, { log.add("start") }, { log.add("resume") })
        assertFalse(dupResume)
        assertEquals(listOf("create", "start", "resume"), log)

        // バックグラウンド移行: ON_PAUSE -> ON_STOP
        state.handlePause { log.add("pause") }
        state.handleStop({ log.add("pause") }, { log.add("stop") })
        assertTrue(state.wasEverStopped)
        assertEquals(listOf("create", "start", "resume", "pause", "stop"), log)

        // フォアグラウンド復帰: ON_START -> ON_RESUME（復帰フラグ = true）
        state.handleStart({ log.add("create") }, { log.add("start") })
        val bgReturn = state.handleResume({ log.add("create") }, { log.add("start") }, { log.add("resume") })
        assertTrue(bgReturn)
        assertEquals(listOf("create", "start", "resume", "pause", "stop", "start", "resume"), log)

        // 破棄時は自動で pause -> stop -> destroy を安全に補完
        state.handleDestroy({ log.add("pause") }, { log.add("stop") }, { log.add("destroy") })
        assertEquals(listOf("create", "start", "resume", "pause", "stop", "start", "resume", "pause", "stop", "destroy"), log)

        // 破棄後のイベントはすべて無視される
        state.handleResume({ log.add("create") }, { log.add("start") }, { log.add("resume") })
        assertEquals(10, log.size)
    }

    @Test
    fun mapViewLifecycleState_lateAttachWhenAlreadyResumedAutoSynthesizesCreateAndStart() {
        val log = ArrayList<String>()
        val state = MapViewLifecycleState()

        // 既に Activity が RESUMED 状態で MapView が生成された場合でも create -> start -> resume 順で初期化される
        val returning = state.handleResume({ log.add("create") }, { log.add("start") }, { log.add("resume") })
        assertFalse(returning)
        assertEquals(listOf("create", "start", "resume"), log)
        assertTrue(state.isCreated && state.isStarted && state.isResumed)
    }

    @Test
    fun geminiRetryClassifier_retriesTransientNetworkErrorsOnly() {
        assertTrue(isRetryableGeminiException(SocketException("Software caused connection abort")))
        assertTrue(isRetryableGeminiException(SocketTimeoutException("Read timed out")))
        assertTrue(isRetryableGeminiException(EOFException("Unexpected end of stream")))
        assertTrue(isRetryableGeminiException(ConnectException("Failed to connect")))
        assertTrue(isRetryableGeminiException(UnknownHostException("Unable to resolve host")))
        assertTrue(isRetryableGeminiException(SSLException("Connection closed by peer")))
        assertTrue(isRetryableGeminiException(RuntimeException("wrapped", SocketException("reset"))))

        // キャンセル・プログラミングエラー等はリトライしない
        assertFalse(isRetryableGeminiException(CancellationException("user cancelled")))
        assertFalse(isRetryableGeminiException(IllegalArgumentException("bad payload")))
        assertFalse(isRetryableGeminiException(IllegalStateException("invalid state")))

        assertEquals(1_400L, computeGeminiRetryDelayMs(0))
        assertEquals(2_800L, computeGeminiRetryDelayMs(1))
        assertEquals(4_000L, computeGeminiRetryDelayMs(2))
    }
}
