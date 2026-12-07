package com.cryptoradar.app.data.local

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression gate for the NaN incident: the shipped research bundle must be
 * strict RFC 8259 JSON.
 *
 * Android's org.json rejects the bare NaN / Infinity tokens that Python's
 * json.dump writes by default, and the loader used to swallow the exception,
 * so the whole research page silently degraded to "unavailable".  This test
 * reads the real repository asset so the failure is caught in the unit test
 * phase instead of on a device.
 */
class ResearchBundleJsonStrictTest {

    @Test
    fun shippedBundleContainsNoNonFiniteTokens() {
        val text = bundleFile().readText()
        val offending = findBareNonFiniteTokens(text)
        assertTrue(
            "research_bundle.json contains non-RFC 8259 tokens: $offending",
            offending.isEmpty(),
        )
    }

    @Test
    fun shippedBundleParsesWithStrictOrgJson() {
        val text = bundleFile().readText()
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw AssertionError("research_bundle.json is not strict JSON: ${e.message}", e)
        }
        assertEquals(
            "RESEARCH_OBSERVATION",
            root.getJSONObject("meta").getString("research_status"),
        )
        assertTrue(root.getJSONArray("symbols").length() > 0)
    }

    @Test
    fun assetAndReleaseCopiesAreIdentical() {
        val asset = bundleFile().readBytes()
        val release = releaseBundleFile().readBytes()
        assertTrue(
            "app asset and RELEASE/app_research_bundle.json differ",
            asset.contentEquals(release),
        )
    }

    // ------------------------------------------------------------------

    private fun bundleFile(): File {
        val starts = listOfNotNull(
            System.getProperty("user.dir")?.let { File(it) },
            File("").absoluteFile,
        )
        for (start in starts) {
            var dir: File? = start.absoluteFile
            while (dir != null) {
                val nested = File(dir, "app/src/main/assets/research_bundle.json")
                if (nested.isFile) return nested
                val moduleRelative = File(dir, "src/main/assets/research_bundle.json")
                if (moduleRelative.isFile) return moduleRelative
                dir = dir.parentFile
            }
        }
        throw AssertionError(
            "cannot locate research_bundle.json from " + starts.joinToString { it.path },
        )
    }

    private fun releaseBundleFile(): File {
        var dir: File? = bundleFile().absoluteFile.parentFile
        while (dir != null) {
            val candidate = File(dir, "CryptoRadar_2.0/RELEASE/app_research_bundle.json")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        throw AssertionError("cannot locate RELEASE/app_research_bundle.json")
    }

    /**
     * Finds NaN / Infinity / -Infinity tokens that appear outside string
     * literals (the bare tokens Python emits; a string value may contain them).
     */
    private fun findBareNonFiniteTokens(text: String): List<String> {
        val found = mutableListOf<String>()
        var index = 0
        var inString = false
        while (index < text.length) {
            val ch = text[index]
            if (inString) {
                if (ch == '\\') {
                    index += 2
                    continue
                }
                if (ch == '"') inString = false
                index++
                continue
            }
            if (ch == '"') {
                inString = true
                index++
                continue
            }
            if (ch.isLetter() || ch == '-') {
                var end = index
                if (ch == '-') end++
                while (end < text.length && text[end].isLetter()) end++
                val token = text.substring(index, end)
                if (token == "NaN" || token == "Infinity" || token == "-Infinity") {
                    found += token
                }
                index = end
                continue
            }
            index++
        }
        return found
    }
}