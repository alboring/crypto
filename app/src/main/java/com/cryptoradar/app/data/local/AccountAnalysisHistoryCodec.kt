package com.cryptoradar.app.data.local

import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountHistoryData
import com.cryptoradar.app.domain.model.AiKeyFindingV2
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisEvidenceItem
import com.cryptoradar.app.domain.model.AnalysisSeverity
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.CompactAssetSnapshot
import com.cryptoradar.app.domain.model.PortfolioReadthroughV2
import com.cryptoradar.app.domain.model.StoredAccountAnalysis
import java.util.Locale
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** Bounded local history policy shared by store and tests. */
object AccountHistoryPolicy {
    const val MIN_SNAPSHOT_INTERVAL_MILLIS = 15L * 60L * 1_000L
    const val MIN_CHANGE_FORCE_INTERVAL_MILLIS = 60L * 1_000L
    const val SIGNIFICANT_CHANGE_RATIO = 0.005
    const val MAX_SNAPSHOTS = 720
    const val MAX_ANALYSES = 10

    fun shouldRecordSnapshot(
        existing: List<CompactAccountSnapshot>,
        candidate: CompactAccountSnapshot,
    ): Boolean {
        if (candidate.receivedAtMillis <= 0L) return false
        // App 2.31: the trajectory must never absorb quote-aged/partial valuations.
        // Only a fully priced snapshot (unpriced count known to be 0, finite equity) is eligible.
        if (candidate.unpricedAssetCount != 0) return false
        val after = candidate.pricedEquityUsdt?.takeIf { it.isFinite() && it >= 0.0 } ?: return false
        val last = existing.maxByOrNull { it.receivedAtMillis } ?: return true
        if (candidate.snapshotId == last.snapshotId) return false
        if (candidate.receivedAtMillis < last.receivedAtMillis) return false
        val elapsed = candidate.receivedAtMillis - last.receivedAtMillis
        // Legacy unpriced last point: allow a complete snapshot to resume the series at
        // normal cadence instead of being blocked forever by the old partial endpoint.
        if (last.unpricedAssetCount != 0) return elapsed >= MIN_CHANGE_FORCE_INTERVAL_MILLIS
        val before = last.pricedEquityUsdt?.takeIf { it.isFinite() && it >= 0.0 }
            ?: return elapsed >= MIN_SNAPSHOT_INTERVAL_MILLIS
        // Zero -> zero is not a new event; it must not keep writing every interval.
        if (before <= 0.0) return after > 0.0
        if (elapsed >= MIN_SNAPSHOT_INTERVAL_MILLIS) return true
        if (elapsed < MIN_CHANGE_FORCE_INTERVAL_MILLIS) return false
        return abs(after - before) / before >= SIGNIFICANT_CHANGE_RATIO
    }

    fun appendSnapshot(
        existing: List<CompactAccountSnapshot>,
        candidate: CompactAccountSnapshot,
    ): List<CompactAccountSnapshot> {
        val merged = (existing + candidate)
            .distinctBy { it.snapshotId }
            .sortedBy { it.receivedAtMillis }
        return if (merged.size <= MAX_SNAPSHOTS) merged else merged.takeLast(MAX_SNAPSHOTS)
    }

    fun appendAnalysis(
        existing: List<StoredAccountAnalysis>,
        analysis: StoredAccountAnalysis,
    ): List<StoredAccountAnalysis> =
        (existing + analysis).distinctBy { it.analysisId }
            .sortedBy { it.generatedAtMillis }
            .takeLast(MAX_ANALYSES)
}

/** Pure JSON codec for local history (no alias, credentials, UID or order IDs are encoded). */
object AccountAnalysisHistoryCodec {

    private const val VERSION = 1

    fun encode(data: AccountHistoryData): String = JSONObject()
        .put("version", VERSION)
        .put("snapshots", JSONArray().apply { data.snapshots.forEach { put(encodeSnapshot(it)) } })
        .put("analyses", JSONArray().apply { data.analyses.forEach { put(encodeAnalysis(it)) } })
        .toString()

    fun decode(raw: String?): AccountHistoryData {
        if (raw.isNullOrBlank()) return AccountHistoryData()
        return runCatching {
            val root = JSONObject(raw)
            if (root.optInt("version", 0) != VERSION) return AccountHistoryData()
            val snapshots = root.optJSONArray("snapshots").mapObjects(::decodeSnapshot)
                .filterNotNull().sortedBy { it.receivedAtMillis }.takeLast(AccountHistoryPolicy.MAX_SNAPSHOTS)
            val analyses = root.optJSONArray("analyses").mapObjects(::decodeAnalysis)
                .filterNotNull().sortedBy { it.generatedAtMillis }.takeLast(AccountHistoryPolicy.MAX_ANALYSES)
            AccountHistoryData(snapshots, analyses)
        }.getOrDefault(AccountHistoryData())
    }

    private fun encodeSnapshot(s: CompactAccountSnapshot): JSONObject = JSONObject()
        .put("id", s.snapshotId)
        .put("at", s.receivedAtMillis)
        .put("src", s.sourceTimeMillis ?: JSONObject.NULL)
        .put("eq", s.pricedEquityUsdt ?: JSONObject.NULL)
        .put("unp", s.unpricedAssetCount ?: JSONObject.NULL)
        .put("cov", s.valuationCoverage ?: JSONObject.NULL)
        .put("cash", s.cashWeight ?: JSONObject.NULL)
        .put("top1", s.maxAssetWeight ?: JSONObject.NULL)
        .put("top3", s.top3Weight ?: JSONObject.NULL)
        .put("hhi", s.hhi ?: JSONObject.NULL)
        .put("risk", s.riskState ?: JSONObject.NULL)
        .put("quality", s.dataQualityStatus ?: JSONObject.NULL)
        .put("assets", JSONArray().apply {
            s.assets.forEach { a ->
                put(
                    JSONObject().put("s", a.symbol)
                        .put("q", a.quantity ?: JSONObject.NULL)
                        .put("p", a.priceUsdt ?: JSONObject.NULL)
                        .put("v", a.valueUsdt ?: JSONObject.NULL)
                        .put("st", a.status.name),
                )
            }
        })

    private fun decodeSnapshot(o: JSONObject): CompactAccountSnapshot? {
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
        val at = o.optLong("at")
        val assets = o.optJSONArray("assets").mapObjects { a ->
            val symbol = a.optString("s").takeIf { it.isNotBlank() } ?: return@mapObjects null
            CompactAssetSnapshot(
                symbol = symbol,
                quantity = a.optNullableDouble("q"),
                priceUsdt = a.optNullableDouble("p"),
                valueUsdt = a.optNullableDouble("v"),
                status = enumOrDefault(a.optString("st"), AnalysisValueStatus.UNPRICED),
            )
        }.filterNotNull()
        return CompactAccountSnapshot(
            snapshotId = id,
            receivedAtMillis = at,
            sourceTimeMillis = o.optNullableLong("src"),
            pricedEquityUsdt = o.optNullableDouble("eq"),
            unpricedAssetCount = o.optNullableInt("unp"),
            valuationCoverage = o.optNullableDouble("cov"),
            cashWeight = o.optNullableDouble("cash"),
            maxAssetWeight = o.optNullableDouble("top1"),
            top3Weight = o.optNullableDouble("top3"),
            hhi = o.optNullableDouble("hhi"),
            riskState = o.optNullableString("risk"),
            dataQualityStatus = o.optNullableString("quality"),
            assets = assets,
        )
    }

    private fun encodeAnalysis(a: StoredAccountAnalysis): JSONObject = JSONObject()
        .put("id", a.analysisId)
        .put("snapshotId", a.inputSnapshotId)
        .put("snapshotAt", a.snapshotAtMillis)
        .put("generatedAt", a.generatedAtMillis)
        .put("model", a.model)
        .put("promptVersion", a.promptVersion)
        .put("contractVersion", a.contractVersion)
        .put("status", a.overallStatus.name)
        .put("summary", a.executiveSummary)
        .put("findings", JSONArray().apply {
            a.keyFindings.forEach { f ->
                put(
                    JSONObject().put("findingId", f.findingId).put("title", f.title)
                        .put("severity", f.severity.name).put("confidence", f.confidence.name)
                        .put("claim", f.claim).put("evidenceIds", JSONArray(f.evidenceIds))
                        .put("riskPath", f.riskPath)
                        .put("counterEvidenceIds", JSONArray(f.counterEvidenceIds))
                        .put("whatToWatch", f.whatToWatch).put("invalidatedIf", f.invalidatedIf),
                )
            }
        })
        .put("readthrough", JSONObject()
            .put("structure", a.readthrough.structure)
            .put("history", a.readthrough.history)
            .put("correlation", a.readthrough.correlation)
            .put("market", a.readthrough.market)
            .put("stress", a.readthrough.stress))
        .put("blindSpots", JSONArray(a.blindSpots))
        .put("dataLimitations", JSONArray(a.dataLimitations))
        .put("corrections", JSONArray(a.correctionNotes))
        .put("quality", a.dataQualityStatus.name)
        .put("evidence", JSONArray().apply {
            a.evidenceItems.forEach { e ->
                put(
                    JSONObject().put("id", e.id).put("fieldPath", e.fieldPath).put("label", e.label)
                        .put("valueDisplay", e.valueDisplay)
                        .put("numericValue", e.numericValue ?: JSONObject.NULL)
                        .put("unit", e.unit).put("status", e.status.name)
                        .put("asOfMillis", e.asOfMillis ?: JSONObject.NULL)
                        .put("source", e.source).put("method", e.method).put("module", e.module),
                )
            }
        })

    private fun decodeAnalysis(o: JSONObject): StoredAccountAnalysis? {
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
        val status = runCatching { AccountAnalysisOverallStatus.valueOf(o.optString("status")) }.getOrNull()
            ?: return null
        val quality = runCatching { AccountDataQualityStatus.valueOf(o.optString("quality")) }.getOrNull()
            ?: AccountDataQualityStatus.PARTIAL
        val findings = o.optJSONArray("findings").mapObjects { f ->
            val fid = f.optString("findingId").takeIf { it.isNotBlank() } ?: return@mapObjects null
            val sev = runCatching { AnalysisSeverity.valueOf(f.optString("severity")) }.getOrNull() ?: return@mapObjects null
            val conf = runCatching { AnalysisConfidence.valueOf(f.optString("confidence")) }.getOrNull() ?: return@mapObjects null
            val ids = f.optJSONArray("evidenceIds").stringList() ?: return@mapObjects null
            val cids = f.optJSONArray("counterEvidenceIds").stringList() ?: return@mapObjects null
            AiKeyFindingV2(
                findingId = fid,
                title = f.optString("title"),
                severity = sev,
                confidence = conf,
                claim = f.optString("claim"),
                evidenceIds = ids,
                riskPath = f.optString("riskPath"),
                counterEvidenceIds = cids,
                whatToWatch = f.optString("whatToWatch"),
                invalidatedIf = f.optString("invalidatedIf"),
            )
        }.filterNotNull()
        val rt = o.optJSONObject("readthrough") ?: return null
        val evidence = o.optJSONArray("evidence").mapObjects { e ->
            val eid = e.optString("id").takeIf { it.isNotBlank() } ?: return@mapObjects null
            AnalysisEvidenceItem(
                id = eid,
                fieldPath = e.optString("fieldPath"),
                label = e.optString("label"),
                valueDisplay = e.optString("valueDisplay"),
                numericValue = e.optNullableDouble("numericValue"),
                unit = e.optString("unit"),
                status = enumOrDefault(e.optString("status"), AnalysisValueStatus.UNKNOWN),
                asOfMillis = e.optNullableLong("asOfMillis"),
                source = e.optString("source"),
                method = e.optString("method"),
                module = e.optString("module"),
            )
        }.filterNotNull()
        return StoredAccountAnalysis(
            analysisId = id,
            inputSnapshotId = o.optString("snapshotId"),
            snapshotAtMillis = o.optLong("snapshotAt"),
            generatedAtMillis = o.optLong("generatedAt"),
            model = o.optString("model"),
            promptVersion = o.optString("promptVersion"),
            contractVersion = o.optString("contractVersion"),
            overallStatus = status,
            executiveSummary = o.optString("summary"),
            keyFindings = findings,
            readthrough = PortfolioReadthroughV2(
                structure = rt.optString("structure"),
                history = rt.optString("history"),
                correlation = rt.optString("correlation"),
                market = rt.optString("market"),
                stress = rt.optString("stress"),
            ),
            blindSpots = o.optJSONArray("blindSpots").stringList().orEmpty(),
            dataLimitations = o.optJSONArray("dataLimitations").stringList().orEmpty(),
            correctionNotes = o.optJSONArray("corrections").stringList().orEmpty(),
            dataQualityStatus = quality,
            evidenceItems = evidence,
        )
    }

    private fun <T> JSONArray?.mapObjects(transform: (JSONObject) -> T?): List<T> {
        if (this == null) return emptyList()
        val out = mutableListOf<T>()
        for (i in 0 until length()) {
            val obj = optJSONObject(i) ?: continue
            transform(obj)?.let { out += it }
        }
        return out
    }

    private fun JSONArray?.stringList(): List<String>? {
        if (this == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until length()) {
            val value = opt(i)
            if (value !is String) return null
            out += value
        }
        return out
    }

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).takeIf { it.isFinite() }

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key).takeIf { it > 0L }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (!has(key) || isNull(key)) null else optInt(key)

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: default
}
