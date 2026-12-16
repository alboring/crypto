package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.repository.DeepSeekCallResult
import com.cryptoradar.app.data.repository.DeepSeekRepository
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live DeepSeek smoke test: executes the real production prompt, request client and local
 * validator against the public API, using only synthetic account data from the test fixtures.
 *
 * Skipped unless `DEEPSEEK_API_KEY` or `DEEPSEEK_KEY_FILE` (path to a local file containing the
 * key) is provided. The key is never printed. Optional environment variables:
 *  - `DEEPSEEK_BASE_URL` (default https://api.deepseek.com)
 *  - `DEEPSEEK_MODEL` (default deepseek-chat)
 */
class DeepSeekLiveSmokeTest {

    @Test
    fun liveAccountAnalysisReturnsLocallyValidResult() {
        val key = resolveKey()
        assumeTrue("DEEPSEEK_API_KEY / DEEPSEEK_KEY_FILE not configured; live DeepSeek test skipped", !key.isNullOrBlank())
        val baseUrl = System.getenv("DEEPSEEK_BASE_URL")?.trim()?.takeIf { it.isNotEmpty() } ?: "https://api.deepseek.com"
        val model = System.getenv("DEEPSEEK_MODEL")?.trim()?.takeIf { it.isNotEmpty() } ?: "deepseek-chat"

        val input = AccountAnalysisFixtures.input(
            markets = listOf(
                AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles(count = 60)),
                AccountAnalysisFixtures.market("ETH", AccountAnalysisFixtures.dailyCandles(count = 60)),
            ),
        )!!
        val repo = DeepSeekRepository(
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build(),
        )
        val started = System.currentTimeMillis()
        val result = runBlocking {
            repo.portfolioOpinionV2(
                baseUrl = baseUrl,
                apiKey = key!!,
                model = model,
                snapshotJson = input.payloadJson,
            )
        }
        val elapsed = System.currentTimeMillis() - started
        when (result) {
            is DeepSeekCallResult.Failure -> {
                println("[LIVE] model=$model transport=FAILED elapsedMs=$elapsed reason=${result.message}")
                assertTrue("live DeepSeek call failed: ${result.message}", false)
            }
            is DeepSeekCallResult.Success -> {
                val validation = PortfolioAiResponseValidator.validate(
                    raw = result.text,
                    input = input,
                    model = model,
                    generatedAtMillis = System.currentTimeMillis(),
                )
                when (validation) {
                    is AnalysisValidationResult.Invalid -> {
                        println("[LIVE] model=$model transport=OK elapsedMs=$elapsed validation=INVALID reason=${validation.reason}")
                        assertTrue("live DeepSeek output rejected locally: ${validation.reason}", false)
                    }
                    is AnalysisValidationResult.Valid -> {
                        val v = validation.validated
                        println(
                            "[LIVE] model=$model transport=OK elapsedMs=$elapsed validation=VALID " +
                                "overall=${v.opinion.overallStatus.name} findings=${v.opinion.keyFindings.size} " +
                                "confidence=${v.opinion.keyFindings.joinToString(",") { it.confidence.name }} " +
                                "corrections=${v.correctionNotes.size} summary=${v.opinion.executiveSummary}",
                        )
                        assertTrue(v.opinion.keyFindings.isNotEmpty() || v.input.dataQuality.status.name == "HOLD")
                        assertTrue(v.opinion.executiveSummary.isNotBlank())
                    }
                }
            }
        }
        assertTrue(key == null || !result.toString().contains(key!!))
    }

    private fun resolveKey(): String? {
        System.getenv("DEEPSEEK_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val file = System.getenv("DEEPSEEK_KEY_FILE")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { File(file).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
