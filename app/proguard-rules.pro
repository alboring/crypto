# =============================================================================
# CryptoRadar release hardening
# Keep only reflection/serialization boundaries. Business and UI code may shrink.
# =============================================================================

# Generic signatures and annotations are required by Retrofit, Kotlin serialization,
# Gson (when present), OkHttp callbacks and Kotlin suspend functions.
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeInvisibleAnnotations, AnnotationDefault
-keepattributes RuntimeVisibleParameterAnnotations, RuntimeInvisibleParameterAnnotations
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# -----------------------------------------------------------------------------
# Kotlinx Serialization
# -----------------------------------------------------------------------------
-dontnote kotlinx.serialization.AnnotationsKt

# Preserve annotation types used by generated serializers at runtime.
-keep @interface kotlinx.serialization.** { *; }

# Keep every app @Serializable class, constructor, property and generated serializer.
# This is intentionally stronger than the generic serializer rule to prevent JSON
# field loss when new DTOs are added outside the dto package.
-keep @kotlinx.serialization.Serializable class com.cryptoradar.app.** { *; }

# Explicit boundary for all current REST/WebSocket request and response models.
-keep class com.cryptoradar.app.data.remote.dto.** { *; }
-keep class com.cryptoradar.app.data.remote.dto.**$* { *; }

# Preserve top-score and top-distribution model fields as a named boundary parallel to
# the existing bottom-score data contract.
-keep class com.cryptoradar.app.domain.model.Top* { *; }
-keep class com.cryptoradar.app.domain.model.SymbolMarketState { *; }
-keep class com.cryptoradar.app.data.local.CryptoRadarSettings { *; }
-keep class com.cryptoradar.app.data.repository.SymbolScanOutcome$Success { *; }

# DeepSeek requests use org.json rather than reflected serializers; keep the explicitly mapped
# prompt snapshot and result boundary stable for release diagnostics and future integrations.
-keep class com.cryptoradar.app.data.repository.DeepSeekRepository { *; }
-keep class com.cryptoradar.app.data.repository.DeepSeekAuditSnapshot { *; }
-keep class com.cryptoradar.app.data.repository.AiContextBuilder { *; }
-keep class com.cryptoradar.app.data.repository.DeepSeekCallResult$* { *; }
-keep class com.cryptoradar.app.data.local.AlertHistoryRecord { *; }
-keep class com.cryptoradar.app.data.local.AlertHistoryType { *; }
-keep class com.cryptoradar.app.domain.model.Ai* { *; }
-keep class com.cryptoradar.app.domain.model.BatchPlanAudit* { *; }
-keep class com.cryptoradar.app.domain.model.BatchCalculatorMode { *; }
-keep class com.cryptoradar.app.domain.model.StructuredRiskAudit { *; }
-keep class com.cryptoradar.app.domain.model.TrendVolPositionCap { *; }
-keep class com.cryptoradar.app.domain.model.S1PlusPersistedState { *; }
-keep class com.cryptoradar.app.domain.model.S1PlusCalculationOutput { *; }
-keep class com.cryptoradar.app.domain.model.CapBindReason { *; }
-keep class com.cryptoradar.app.domain.engine.UnifiedTrendVolEngine { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioRiskPlanner { *; }
-keep class com.cryptoradar.app.domain.engine.CostAwareExecutionOverlay { *; }
-keep class com.cryptoradar.app.domain.engine.AdmissionGateEngine { *; }
-keep class com.cryptoradar.app.domain.engine.PitMarketNormalizer { *; }
-keep class com.cryptoradar.app.domain.model.Portfolio* { *; }
-keep class com.cryptoradar.app.domain.model.CostAware* { *; }
-keep class com.cryptoradar.app.domain.model.AlignedCostTier { *; }
-keep class com.cryptoradar.app.domain.model.RebalanceAdvice { *; }
-keep class com.cryptoradar.app.domain.model.PositionCapAssessment { *; }
-keep class com.cryptoradar.app.domain.model.Admission* { *; }
-keep class com.cryptoradar.app.domain.model.ResearchObservationStatus { *; }
-keep class com.cryptoradar.app.domain.model.SystemSafetyMode { *; }
-keep class com.cryptoradar.app.domain.model.BundleHealthAssessment { *; }
-keep class com.cryptoradar.app.domain.model.TaskAdmissionAssessment { *; }
-keep class com.cryptoradar.app.domain.model.SafetyEvaluation { *; }
-keep class com.cryptoradar.app.domain.model.PitMarket* { *; }
-keep class com.cryptoradar.app.domain.model.InstrumentMeta { *; }
-keep class com.cryptoradar.app.domain.model.FundingNormalizedDetail { *; }
-keep class com.cryptoradar.app.domain.model.TelemetryDisclosure { *; }
-keep class com.cryptoradar.app.domain.model.Execution* { *; }
-keep class com.cryptoradar.app.domain.model.OkxAccountRegion { *; }
-keep class com.cryptoradar.app.domain.model.AssetLiquidityTier { *; }
-keep class com.cryptoradar.app.domain.engine.TrendVolPositionCalculator { *; }
-keep class com.cryptoradar.app.domain.engine.CockpitStatusComposer { *; }
-keep class com.cryptoradar.app.domain.engine.CockpitStatusBrief { *; }
-keep class com.cryptoradar.app.domain.engine.PositionCapLinker { *; }
-keep class com.cryptoradar.app.domain.engine.PositionCapLink { *; }
-keep class com.cryptoradar.app.domain.engine.AiVerdictParser { *; }
-keep class com.cryptoradar.app.domain.engine.AiVerdict { *; }
-keep class com.cryptoradar.app.domain.engine.AiVerdictTone { *; }
-keep class com.cryptoradar.app.domain.engine.HistoricalOddsLookup { *; }
-keep class com.cryptoradar.app.domain.engine.HistoricalOdds { *; }
-keep class com.cryptoradar.app.domain.engine.OddsBucketMatch { *; }

# Room reflection/schema boundaries for local signal history. Keep entity field names stable and
# preserve generated DAO/database entry points under release shrinking and obfuscation.
-keep class com.cryptoradar.app.data.local.room.** { *; }
-keep interface com.cryptoradar.app.data.local.room.** { *; }

# Keep serializer companions and factory methods used by the converter.
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.cryptoradar.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# -----------------------------------------------------------------------------
# Retrofit 2
# -----------------------------------------------------------------------------
# Keep project service interfaces and their annotated suspend methods unchanged.
-keep interface com.cryptoradar.app.data.remote.api.** { *; }
-keep @interface retrofit2.http.** { *; }

# Keep annotated methods for any additional Retrofit service added later.
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface <1>
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface * extends <1>

-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.**
-dontwarn kotlin.Unit
-dontwarn retrofit2.KotlinExtensions
-dontwarn retrofit2.KotlinExtensions$*

# -----------------------------------------------------------------------------
# OkHttp callbacks
# -----------------------------------------------------------------------------
# WebSocketListener and Callback subclasses are invoked by OkHttp through virtual
# dispatch. Keep app callback classes and overrides intact.
-keep class com.cryptoradar.app.** extends okhttp3.WebSocketListener { *; }
-keep class com.cryptoradar.app.** implements okhttp3.Callback { *; }

# -----------------------------------------------------------------------------
# Gson compatibility (inactive while com.google.gson.Gson is absent)
# -----------------------------------------------------------------------------
-if class com.google.gson.Gson
-keep @interface com.google.gson.annotations.** { *; }

-if class com.google.gson.Gson
-keepclassmembers class com.cryptoradar.app.** {
    @com.google.gson.annotations.SerializedName <fields>;
    @com.google.gson.annotations.Expose <fields>;
}

# -----------------------------------------------------------------------------
# WorkManager entry point
# -----------------------------------------------------------------------------
# WorkManager instantiates Worker subclasses by class name and constructor.
-keep class com.cryptoradar.app.worker.BottomMonitorWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# CryptoRadar 2.0 research bundle (read-only MVP). The bundle is parsed with
# org.json, so no reflective DTOs exist; these keeps document the model
# boundary that must survive R8 shrinking.
-keep class com.cryptoradar.app.data.local.ResearchBundle { *; }
-keep class com.cryptoradar.app.data.local.ResearchSymbolEntry { *; }
-keep class com.cryptoradar.app.data.local.ResearchHorizon { *; }
-keep class com.cryptoradar.app.data.local.ResearchConfidence { *; }
-keep class com.cryptoradar.app.data.local.ResearchTask { *; }
-keep class com.cryptoradar.app.data.local.ResearchHistoryRow { *; }
-keep class com.cryptoradar.app.data.local.ResearchConflictRow { *; }
-keep class com.cryptoradar.app.data.local.ResearchDecisionRow { *; }
-keep class com.cryptoradar.app.data.local.ResearchStrategyRow { *; }
-keep class com.cryptoradar.app.domain.model.ResearchContextPayload { *; }
-keep class com.cryptoradar.app.domain.model.HoldRiskContext { *; }

# -----------------------------------------------------------------------------
# App 2.3 read-only account / credentials / portfolio AI boundaries
# -----------------------------------------------------------------------------
-keep class com.cryptoradar.app.domain.model.Account* { *; }
-keep class com.cryptoradar.app.domain.model.RawAccountSnapshot { *; }
-keep class com.cryptoradar.app.domain.model.BalanceEntry { *; }
-keep class com.cryptoradar.app.domain.model.ExchangeCredentials { *; }
-keep class com.cryptoradar.app.domain.model.SpotPriceQuote { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioAi* { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioOpinionState { *; }
-keep class com.cryptoradar.app.domain.model.Valuation* { *; }
-keep class com.cryptoradar.app.domain.engine.AccountValuationEngine { *; }
-keep class com.cryptoradar.app.domain.engine.AccountRiskBridge { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioAiContextBuilder { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioAiContractParser { *; }
-keep class com.cryptoradar.app.data.exchange.** { *; }
-keep class com.cryptoradar.app.data.secure.** { *; }
-keep class com.cryptoradar.app.data.repository.AccountRepository* { *; }

# -----------------------------------------------------------------------------
# App 2.3 AI v2 account analysis boundaries (version unchanged)
# -----------------------------------------------------------------------------
-keep class com.cryptoradar.app.domain.model.AccountAnalysis* { *; }
-keep class com.cryptoradar.app.domain.model.Analysis* { *; }
-keep class com.cryptoradar.app.domain.model.AiKeyFindingV2 { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2 { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioAnalysisComparison { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioAiOpinionV2 { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioReadthroughV2 { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioStructureMetrics { *; }
-keep class com.cryptoradar.app.domain.model.AccountHistoryContext { *; }
-keep class com.cryptoradar.app.domain.model.AssetCorrelationContext { *; }
-keep class com.cryptoradar.app.domain.model.MarketRegimeContext { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioStressContext { *; }
-keep class com.cryptoradar.app.domain.model.AccountDataQualityContext { *; }
-keep class com.cryptoradar.app.domain.model.PortfolioRiskEngineContext { *; }
-keep class com.cryptoradar.app.domain.model.EvidenceRegistry { *; }
-keep class com.cryptoradar.app.domain.model.StoredAccountAnalysis { *; }
-keep class com.cryptoradar.app.domain.model.AccountHistoryData { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioStructureAnalyzer { *; }
-keep class com.cryptoradar.app.domain.engine.AccountDataQualityAnalyzer { *; }
-keep class com.cryptoradar.app.domain.engine.AccountHistoryAnalyzer { *; }
-keep class com.cryptoradar.app.domain.engine.AssetCorrelationAnalyzer { *; }
-keep class com.cryptoradar.app.domain.engine.MarketRegimeContextBuilder { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioStressAnalyzer { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioEvidenceRegistry { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioAiContextV2Builder { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioAiContractParserV2 { *; }
-keep class com.cryptoradar.app.domain.engine.PortfolioAiResponseValidator { *; }
-keep class com.cryptoradar.app.domain.engine.AccountSnapshotId { *; }
-keep class com.cryptoradar.app.data.local.AccountAnalysisHistoryCodec { *; }
-keep class com.cryptoradar.app.data.local.AccountAnalysisHistoryStore { *; }
# App 2.31 local account trajectory + AI v2 snapshot/attribution DTO boundaries.
-keep class com.cryptoradar.app.domain.model.CompactAccountSnapshot { *; }
-keep class com.cryptoradar.app.domain.model.CompactAssetSnapshot { *; }
-keep class com.cryptoradar.app.domain.model.AssetChangeAttribution { *; }
-keep class com.cryptoradar.app.domain.model.PairCorrelation { *; }
-keep class com.cryptoradar.app.domain.model.MarketAssetRegime { *; }
-keep class com.cryptoradar.app.domain.model.StressScenarioResult { *; }
-keep class com.cryptoradar.app.domain.model.StructureAssetRow { *; }
-keep class com.cryptoradar.app.domain.model.UserDisciplineContext { *; }
-keep class com.cryptoradar.app.domain.model.ValidatedAccountOpinionV2 { *; }
-keep class com.cryptoradar.app.domain.model.AccountHistoryRange { *; }
-keep class com.cryptoradar.app.domain.model.AccountHistoryDeltaStatus { *; }
-keep class com.cryptoradar.app.domain.model.AccountHistoryPoint { *; }
-keep class com.cryptoradar.app.domain.model.AccountHistoryView { *; }
-keep class com.cryptoradar.app.domain.engine.AccountEquityHistoryAnalyzer { *; }
