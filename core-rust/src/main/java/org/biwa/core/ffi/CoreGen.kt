/*
 * Copyright (C) 2026 Biwa Browser contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// devtools/codegen/gen_core_bridge.py が作る（手で直さない）。Rust の BiwaRustCore を呼ぶ Kotlin の入口と、受け渡しの型。
// 手書きの部分（呼び出しの取り消し・コールバック）は CoreRuntime.kt。
@file:Suppress("unused", "RedundantVisibilityModifier")

package org.biwa.core.ffi

import com.google.flatbuffers.FlatBufferBuilder
import org.biwa.core.NativeCleaner
import java.nio.ByteBuffer

enum class AiApprovalDecision {
    ALLOW,
    ALLOW_ONCE,
    CANCEL,
}

data class AiActionInfo(
    var id: String,
    var label: String,
    var icon: String,
    var kind: String,
    var outputMode: String,
    var initialState: String?,
    var allowFollowup: Boolean,
    var successText: String?,
    var requiresSelection: Boolean,
    var usesSelection: Boolean,
    var usesPage: Boolean,
    var tabsMax: UInt,
    var usesLocalRag: Boolean,
    var confirms: Boolean,
    var enabled: Boolean,
    var ready: Boolean,
)

data class AiPresetInfo(
    var id: String,
    var name: String,
    var description: String,
    var uiMode: String,
    var enabledActionIds: List<String>,
    var gestureSensitivity: Float,
    var quickControl: Boolean?,
    var flick: Boolean?,
    var multiFingerGesture: Boolean?,
    var toolbarBottom: Boolean?,
)

data class AiLlmProfile(
    var id: String,
    var name: String?,
    var provider: String,
    var endpoint: String,
    var model: String,
    var secretRef: String?,
    var fallbackProfileId: String?,
    var timeoutMs: UInt,
    var configured: Boolean,
)

data class AiMcpServer(
    var id: String,
    var name: String?,
    var endpoint: String,
    var secretRef: String?,
    var allowedTools: List<String>,
    var timeoutMs: UInt,
    var configured: Boolean,
)

data class AiTriggerLayout(
    var qcColumns: List<List<String>>,
    var buttonTap: String?,
    var buttonLongPress: String?,
    var buttonSwipes: Map<String, String>,
)

data class AiConfigSummary(
    var activePresetId: String,
    var defaultLlmProfileId: String?,
    var presets: List<AiPresetInfo>,
    var actions: List<AiActionInfo>,
    var llmProfiles: List<AiLlmProfile>,
    var mcpServers: List<AiMcpServer>,
    var triggers: AiTriggerLayout,
    var grantCount: UInt,
)

data class AiImportReport(
    var added: UInt,
    var replaced: UInt,
    var skipped: UInt,
    var warnings: List<String>,
    var secretRefs: List<String>,
    var summary: AiConfigSummary,
)

data class AiTabInput(
    var title: String,
    var url: String,
    var markdown: String,
)

data class AiRunInput(
    var actionId: String,
    var pageUrl: String,
    var pageTitle: String,
    var selection: String?,
    var pageMarkdown: String,
    var tabs: List<AiTabInput>,
    var secrets: Map<String, String>,
    var embedding: EmbeddingSettings?,
)

data class AiRunResult(
    var text: String,
    var outputMode: String,
    var successText: String?,
    var followupReady: Boolean,
)

data class AiApprovalRequest(
    var requestId: String,
    var actionId: String,
    var title: String,
    var message: String,
    var target: String,
    var details: String,
    var risk: String,
)

data class AgentSessionInfo(
    var sessionId: String,
    var origin: String,
    var maxSteps: UInt,
    var sample: Boolean,
    var secretRefs: List<String>,
)

data class AgentStepResult(
    var stepIndex: UInt,
    var maxSteps: UInt,
    var status: String,
    var kind: String,
    var elementId: UInt?,
    var text: String?,
    var enter: Boolean,
    var scrollDown: Boolean,
    var url: String?,
    var toolName: String?,
    var toolArgsJson: String?,
    var thought: String,
    var description: String,
    var message: String,
    var approvedRisk: String?,
)

data class AiMcpTool(
    var name: String,
    var title: String,
    var description: String,
    var readOnly: Boolean,
    var allowed: Boolean,
)

data class CustomizeCode(
    var title: String,
    var language: String,
    var code: String,
)

data class CustomizePreview(
    var proposalId: String,
    var summaryJa: String,
    var risk: String,
    var riskLabel: String,
    var needsDoubleCheck: Boolean,
    var reasons: List<String>,
    var changes: List<String>,
    var warnings: List<String>,
    var code: List<CustomizeCode>,
)

data class CustomizePromptText(
    var system: String,
    var user: String,
)

data class CustomizeHistoryItem(
    var id: String,
    var summaryJa: String,
    var appliedAt: ULong,
    var risk: String,
)

data class SiteRuleInfo(
    var id: String,
    var label: String,
    var kind: String,
    var matches: List<String>,
    var runAt: String,
    var enabled: Boolean,
    var code: String,
    var addedAt: ULong,
)

data class SiteInjectionJs(
    var startJs: List<String>,
    var endJs: List<String>,
)

data class ExtractedArticle(
    var title: String,
    var byline: String?,
    var siteName: String?,
    var excerpt: String?,
    var lang: String?,
    var markdown: String,
    var totalChars: ULong,
    var truncated: Boolean,
    var nextOffset: ULong?,
)

data class ReaderView(
    var title: String,
    var byline: String?,
    var siteName: String?,
    var html: String,
)

data class EmbeddingSettings(
    var endpoint: String,
    var model: String,
    var dimensions: UInt,
    var apiKey: String?,
    var queryPrefix: String,
    var documentPrefix: String,
)

data class RagIndexReport(
    var docId: String,
    var title: String,
    var chunks: UInt,
    var unchanged: Boolean,
    var embedded: UInt,
    var embeddingNotice: String?,
)

data class SearchHit(
    var docId: String,
    var url: String,
    var title: String,
    var heading: String,
    var snippet: String,
    var chunkText: String,
    var score: Double,
    var keywordRank: UInt?,
    var vectorRank: UInt?,
)

data class RagSearchResult(
    var hits: List<SearchHit>,
    var usedVector: Boolean,
    var notice: String?,
)

data class RagStats(
    var documents: ULong,
    var chunks: ULong,
    var embeddedChunks: ULong,
    var vectorModel: String?,
)

data class RagDocument(
    var docId: String,
    var url: String,
    var title: String,
    var chars: ULong,
    var chunks: UInt,
    var updatedAtMs: Long,
)

data class SynonymsReport(
    var groups: UInt,
    var skipped: List<String>,
)

data class NetworkCheckInput(
    var url: String,
    var sourceUrl: String,
    var requestType: String?,
    var secFetchDest: String?,
    var accept: String?,
    var isMainFrame: Boolean,
    var checkMining: Boolean = false,
)

data class NetworkCheckDecision(
    var blocked: Boolean,
    var miningBlocked: Boolean,
    var redirectMime: String?,
    var redirectBody: ByteArray?,
    var rewrittenUrl: String?,
    var matchedFilter: String?,
    var requestType: String,
)

data class CosmeticInjection(
    var hideSelectors: List<String>,
    var injectedScript: String,
    var genericExceptions: List<String>,
    var generichide: Boolean,
)

data class FilterListInfo(
    var key: String,
    var url: String?,
    var title: String?,
    var homepage: String?,
    var expiresHours: UInt?,
    var lastModified: String?,
    var fetchedAtMs: ULong,
    var bytes: ULong,
    var changed: Boolean,
)

data class AdblockBuildReport(
    var unchanged: Boolean,
    var fromCache: Boolean,
    var missingKeys: List<String>,
    var listCount: UInt,
    var elapsedMs: ULong,
)

data class ConnectionCheck(
    var status: UShort,
    var httpVersion: String,
    var bodyBytes: ULong,
    var elapsedMs: ULong,
)

// ---- FlatBuffers との変換 ----

internal fun encAiActionInfo(b: FlatBufferBuilder, v: AiActionInfo): Int {
    val oId = b.createString(v.id)
    val oLabel = b.createString(v.label)
    val oIcon = b.createString(v.icon)
    val oKind = b.createString(v.kind)
    val oOutputMode = b.createString(v.outputMode)
    val oInitialState = v.initialState?.let { b.createString(it) } ?: 0
    val oSuccessText = v.successText?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.AiActionInfo.startAiActionInfo(b)
    org.biwa.core.fb.AiActionInfo.addId(b, oId)
    org.biwa.core.fb.AiActionInfo.addLabel(b, oLabel)
    org.biwa.core.fb.AiActionInfo.addIcon(b, oIcon)
    org.biwa.core.fb.AiActionInfo.addKind(b, oKind)
    org.biwa.core.fb.AiActionInfo.addOutputMode(b, oOutputMode)
    if (oInitialState != 0) org.biwa.core.fb.AiActionInfo.addInitialState(b, oInitialState)
    org.biwa.core.fb.AiActionInfo.addAllowFollowup(b, v.allowFollowup)
    if (oSuccessText != 0) org.biwa.core.fb.AiActionInfo.addSuccessText(b, oSuccessText)
    org.biwa.core.fb.AiActionInfo.addRequiresSelection(b, v.requiresSelection)
    org.biwa.core.fb.AiActionInfo.addUsesSelection(b, v.usesSelection)
    org.biwa.core.fb.AiActionInfo.addUsesPage(b, v.usesPage)
    org.biwa.core.fb.AiActionInfo.addTabsMax(b, v.tabsMax.toLong())
    org.biwa.core.fb.AiActionInfo.addUsesLocalRag(b, v.usesLocalRag)
    org.biwa.core.fb.AiActionInfo.addConfirms(b, v.confirms)
    org.biwa.core.fb.AiActionInfo.addEnabled(b, v.enabled)
    org.biwa.core.fb.AiActionInfo.addReady(b, v.ready)
    return org.biwa.core.fb.AiActionInfo.endAiActionInfo(b)
}

internal fun decAiActionInfo(t: org.biwa.core.fb.AiActionInfo): AiActionInfo = AiActionInfo(
    id = t.id() ?: "",
    label = t.label() ?: "",
    icon = t.icon() ?: "",
    kind = t.kind() ?: "",
    outputMode = t.outputMode() ?: "",
    initialState = t.initialState(),
    allowFollowup = t.allowFollowup(),
    successText = t.successText(),
    requiresSelection = t.requiresSelection(),
    usesSelection = t.usesSelection(),
    usesPage = t.usesPage(),
    tabsMax = t.tabsMax().toUInt(),
    usesLocalRag = t.usesLocalRag(),
    confirms = t.confirms(),
    enabled = t.enabled(),
    ready = t.ready(),
)

internal fun encRootAiActionInfo(v: AiActionInfo): ByteArray = finish { encAiActionInfo(it, v) }
internal fun decRootAiActionInfo(data: ByteArray): AiActionInfo = decAiActionInfo(org.biwa.core.fb.AiActionInfo.getRootAsAiActionInfo(ByteBuffer.wrap(data)))

internal fun encAiPresetInfo(b: FlatBufferBuilder, v: AiPresetInfo): Int {
    val oId = b.createString(v.id)
    val oName = b.createString(v.name)
    val oDescription = b.createString(v.description)
    val oUiMode = b.createString(v.uiMode)
    val oEnabledActionIds = org.biwa.core.fb.AiPresetInfo.createEnabledActionIdsVector(b, IntArray(v.enabledActionIds.size) { b.createString(v.enabledActionIds[it]) })
    org.biwa.core.fb.AiPresetInfo.startAiPresetInfo(b)
    org.biwa.core.fb.AiPresetInfo.addId(b, oId)
    org.biwa.core.fb.AiPresetInfo.addName(b, oName)
    org.biwa.core.fb.AiPresetInfo.addDescription(b, oDescription)
    org.biwa.core.fb.AiPresetInfo.addUiMode(b, oUiMode)
    org.biwa.core.fb.AiPresetInfo.addEnabledActionIds(b, oEnabledActionIds)
    org.biwa.core.fb.AiPresetInfo.addGestureSensitivity(b, v.gestureSensitivity)
    v.quickControl?.let { org.biwa.core.fb.AiPresetInfo.addQuickControl(b, it); org.biwa.core.fb.AiPresetInfo.addHasQuickControl(b, true) }
    v.flick?.let { org.biwa.core.fb.AiPresetInfo.addFlick(b, it); org.biwa.core.fb.AiPresetInfo.addHasFlick(b, true) }
    v.multiFingerGesture?.let { org.biwa.core.fb.AiPresetInfo.addMultiFingerGesture(b, it); org.biwa.core.fb.AiPresetInfo.addHasMultiFingerGesture(b, true) }
    v.toolbarBottom?.let { org.biwa.core.fb.AiPresetInfo.addToolbarBottom(b, it); org.biwa.core.fb.AiPresetInfo.addHasToolbarBottom(b, true) }
    return org.biwa.core.fb.AiPresetInfo.endAiPresetInfo(b)
}

internal fun decAiPresetInfo(t: org.biwa.core.fb.AiPresetInfo): AiPresetInfo = AiPresetInfo(
    id = t.id() ?: "",
    name = t.name() ?: "",
    description = t.description() ?: "",
    uiMode = t.uiMode() ?: "",
    enabledActionIds = List(t.enabledActionIdsLength()) { t.enabledActionIds(it) ?: "" },
    gestureSensitivity = t.gestureSensitivity(),
    quickControl = if (t.hasQuickControl()) t.quickControl() else null,
    flick = if (t.hasFlick()) t.flick() else null,
    multiFingerGesture = if (t.hasMultiFingerGesture()) t.multiFingerGesture() else null,
    toolbarBottom = if (t.hasToolbarBottom()) t.toolbarBottom() else null,
)

internal fun encRootAiPresetInfo(v: AiPresetInfo): ByteArray = finish { encAiPresetInfo(it, v) }
internal fun decRootAiPresetInfo(data: ByteArray): AiPresetInfo = decAiPresetInfo(org.biwa.core.fb.AiPresetInfo.getRootAsAiPresetInfo(ByteBuffer.wrap(data)))

internal fun encAiLlmProfile(b: FlatBufferBuilder, v: AiLlmProfile): Int {
    val oId = b.createString(v.id)
    val oName = v.name?.let { b.createString(it) } ?: 0
    val oProvider = b.createString(v.provider)
    val oEndpoint = b.createString(v.endpoint)
    val oModel = b.createString(v.model)
    val oSecretRef = v.secretRef?.let { b.createString(it) } ?: 0
    val oFallbackProfileId = v.fallbackProfileId?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.AiLlmProfile.startAiLlmProfile(b)
    org.biwa.core.fb.AiLlmProfile.addId(b, oId)
    if (oName != 0) org.biwa.core.fb.AiLlmProfile.addName(b, oName)
    org.biwa.core.fb.AiLlmProfile.addProvider(b, oProvider)
    org.biwa.core.fb.AiLlmProfile.addEndpoint(b, oEndpoint)
    org.biwa.core.fb.AiLlmProfile.addModel(b, oModel)
    if (oSecretRef != 0) org.biwa.core.fb.AiLlmProfile.addSecretRef(b, oSecretRef)
    if (oFallbackProfileId != 0) org.biwa.core.fb.AiLlmProfile.addFallbackProfileId(b, oFallbackProfileId)
    org.biwa.core.fb.AiLlmProfile.addTimeoutMs(b, v.timeoutMs.toLong())
    org.biwa.core.fb.AiLlmProfile.addConfigured(b, v.configured)
    return org.biwa.core.fb.AiLlmProfile.endAiLlmProfile(b)
}

internal fun decAiLlmProfile(t: org.biwa.core.fb.AiLlmProfile): AiLlmProfile = AiLlmProfile(
    id = t.id() ?: "",
    name = t.name(),
    provider = t.provider() ?: "",
    endpoint = t.endpoint() ?: "",
    model = t.model() ?: "",
    secretRef = t.secretRef(),
    fallbackProfileId = t.fallbackProfileId(),
    timeoutMs = t.timeoutMs().toUInt(),
    configured = t.configured(),
)

internal fun encRootAiLlmProfile(v: AiLlmProfile): ByteArray = finish { encAiLlmProfile(it, v) }
internal fun decRootAiLlmProfile(data: ByteArray): AiLlmProfile = decAiLlmProfile(org.biwa.core.fb.AiLlmProfile.getRootAsAiLlmProfile(ByteBuffer.wrap(data)))

internal fun encAiMcpServer(b: FlatBufferBuilder, v: AiMcpServer): Int {
    val oId = b.createString(v.id)
    val oName = v.name?.let { b.createString(it) } ?: 0
    val oEndpoint = b.createString(v.endpoint)
    val oSecretRef = v.secretRef?.let { b.createString(it) } ?: 0
    val oAllowedTools = org.biwa.core.fb.AiMcpServer.createAllowedToolsVector(b, IntArray(v.allowedTools.size) { b.createString(v.allowedTools[it]) })
    org.biwa.core.fb.AiMcpServer.startAiMcpServer(b)
    org.biwa.core.fb.AiMcpServer.addId(b, oId)
    if (oName != 0) org.biwa.core.fb.AiMcpServer.addName(b, oName)
    org.biwa.core.fb.AiMcpServer.addEndpoint(b, oEndpoint)
    if (oSecretRef != 0) org.biwa.core.fb.AiMcpServer.addSecretRef(b, oSecretRef)
    org.biwa.core.fb.AiMcpServer.addAllowedTools(b, oAllowedTools)
    org.biwa.core.fb.AiMcpServer.addTimeoutMs(b, v.timeoutMs.toLong())
    org.biwa.core.fb.AiMcpServer.addConfigured(b, v.configured)
    return org.biwa.core.fb.AiMcpServer.endAiMcpServer(b)
}

internal fun decAiMcpServer(t: org.biwa.core.fb.AiMcpServer): AiMcpServer = AiMcpServer(
    id = t.id() ?: "",
    name = t.name(),
    endpoint = t.endpoint() ?: "",
    secretRef = t.secretRef(),
    allowedTools = List(t.allowedToolsLength()) { t.allowedTools(it) ?: "" },
    timeoutMs = t.timeoutMs().toUInt(),
    configured = t.configured(),
)

internal fun encRootAiMcpServer(v: AiMcpServer): ByteArray = finish { encAiMcpServer(it, v) }
internal fun decRootAiMcpServer(data: ByteArray): AiMcpServer = decAiMcpServer(org.biwa.core.fb.AiMcpServer.getRootAsAiMcpServer(ByteBuffer.wrap(data)))

internal fun encAiTriggerLayout(b: FlatBufferBuilder, v: AiTriggerLayout): Int {
    val oQcColumns = org.biwa.core.fb.AiTriggerLayout.createQcColumnsVector(b, IntArray(v.qcColumns.size) { encStringListTable(b, v.qcColumns[it]) })
    val oButtonTap = v.buttonTap?.let { b.createString(it) } ?: 0
    val oButtonLongPress = v.buttonLongPress?.let { b.createString(it) } ?: 0
    val oButtonSwipes = org.biwa.core.fb.AiTriggerLayout.createButtonSwipesVector(b, encPairs(b, v.buttonSwipes))
    org.biwa.core.fb.AiTriggerLayout.startAiTriggerLayout(b)
    org.biwa.core.fb.AiTriggerLayout.addQcColumns(b, oQcColumns)
    if (oButtonTap != 0) org.biwa.core.fb.AiTriggerLayout.addButtonTap(b, oButtonTap)
    if (oButtonLongPress != 0) org.biwa.core.fb.AiTriggerLayout.addButtonLongPress(b, oButtonLongPress)
    org.biwa.core.fb.AiTriggerLayout.addButtonSwipes(b, oButtonSwipes)
    return org.biwa.core.fb.AiTriggerLayout.endAiTriggerLayout(b)
}

internal fun decAiTriggerLayout(t: org.biwa.core.fb.AiTriggerLayout): AiTriggerLayout = AiTriggerLayout(
    qcColumns = List(t.qcColumnsLength()) { decStringListTable(t.qcColumns(it)) },
    buttonTap = t.buttonTap(),
    buttonLongPress = t.buttonLongPress(),
    buttonSwipes = (0 until t.buttonSwipesLength()).associate { t.buttonSwipes(it).let { p -> (p.name() ?: "") to (p.value() ?: "") } },
)

internal fun encRootAiTriggerLayout(v: AiTriggerLayout): ByteArray = finish { encAiTriggerLayout(it, v) }
internal fun decRootAiTriggerLayout(data: ByteArray): AiTriggerLayout = decAiTriggerLayout(org.biwa.core.fb.AiTriggerLayout.getRootAsAiTriggerLayout(ByteBuffer.wrap(data)))

internal fun encAiConfigSummary(b: FlatBufferBuilder, v: AiConfigSummary): Int {
    val oActivePresetId = b.createString(v.activePresetId)
    val oDefaultLlmProfileId = v.defaultLlmProfileId?.let { b.createString(it) } ?: 0
    val oPresets = org.biwa.core.fb.AiConfigSummary.createPresetsVector(b, IntArray(v.presets.size) { encAiPresetInfo(b, v.presets[it]) })
    val oActions = org.biwa.core.fb.AiConfigSummary.createActionsVector(b, IntArray(v.actions.size) { encAiActionInfo(b, v.actions[it]) })
    val oLlmProfiles = org.biwa.core.fb.AiConfigSummary.createLlmProfilesVector(b, IntArray(v.llmProfiles.size) { encAiLlmProfile(b, v.llmProfiles[it]) })
    val oMcpServers = org.biwa.core.fb.AiConfigSummary.createMcpServersVector(b, IntArray(v.mcpServers.size) { encAiMcpServer(b, v.mcpServers[it]) })
    val oTriggers = encAiTriggerLayout(b, v.triggers)
    org.biwa.core.fb.AiConfigSummary.startAiConfigSummary(b)
    org.biwa.core.fb.AiConfigSummary.addActivePresetId(b, oActivePresetId)
    if (oDefaultLlmProfileId != 0) org.biwa.core.fb.AiConfigSummary.addDefaultLlmProfileId(b, oDefaultLlmProfileId)
    org.biwa.core.fb.AiConfigSummary.addPresets(b, oPresets)
    org.biwa.core.fb.AiConfigSummary.addActions(b, oActions)
    org.biwa.core.fb.AiConfigSummary.addLlmProfiles(b, oLlmProfiles)
    org.biwa.core.fb.AiConfigSummary.addMcpServers(b, oMcpServers)
    org.biwa.core.fb.AiConfigSummary.addTriggers(b, oTriggers)
    org.biwa.core.fb.AiConfigSummary.addGrantCount(b, v.grantCount.toLong())
    return org.biwa.core.fb.AiConfigSummary.endAiConfigSummary(b)
}

internal fun decAiConfigSummary(t: org.biwa.core.fb.AiConfigSummary): AiConfigSummary = AiConfigSummary(
    activePresetId = t.activePresetId() ?: "",
    defaultLlmProfileId = t.defaultLlmProfileId(),
    presets = List(t.presetsLength()) { decAiPresetInfo(t.presets(it)) },
    actions = List(t.actionsLength()) { decAiActionInfo(t.actions(it)) },
    llmProfiles = List(t.llmProfilesLength()) { decAiLlmProfile(t.llmProfiles(it)) },
    mcpServers = List(t.mcpServersLength()) { decAiMcpServer(t.mcpServers(it)) },
    triggers = decAiTriggerLayout(requireNotNull(t.triggers()) { "AiConfigSummary.triggers" }),
    grantCount = t.grantCount().toUInt(),
)

internal fun encRootAiConfigSummary(v: AiConfigSummary): ByteArray = finish { encAiConfigSummary(it, v) }
internal fun decRootAiConfigSummary(data: ByteArray): AiConfigSummary = decAiConfigSummary(org.biwa.core.fb.AiConfigSummary.getRootAsAiConfigSummary(ByteBuffer.wrap(data)))

internal fun encAiImportReport(b: FlatBufferBuilder, v: AiImportReport): Int {
    val oWarnings = org.biwa.core.fb.AiImportReport.createWarningsVector(b, IntArray(v.warnings.size) { b.createString(v.warnings[it]) })
    val oSecretRefs = org.biwa.core.fb.AiImportReport.createSecretRefsVector(b, IntArray(v.secretRefs.size) { b.createString(v.secretRefs[it]) })
    val oSummary = encAiConfigSummary(b, v.summary)
    org.biwa.core.fb.AiImportReport.startAiImportReport(b)
    org.biwa.core.fb.AiImportReport.addAdded(b, v.added.toLong())
    org.biwa.core.fb.AiImportReport.addReplaced(b, v.replaced.toLong())
    org.biwa.core.fb.AiImportReport.addSkipped(b, v.skipped.toLong())
    org.biwa.core.fb.AiImportReport.addWarnings(b, oWarnings)
    org.biwa.core.fb.AiImportReport.addSecretRefs(b, oSecretRefs)
    org.biwa.core.fb.AiImportReport.addSummary(b, oSummary)
    return org.biwa.core.fb.AiImportReport.endAiImportReport(b)
}

internal fun decAiImportReport(t: org.biwa.core.fb.AiImportReport): AiImportReport = AiImportReport(
    added = t.added().toUInt(),
    replaced = t.replaced().toUInt(),
    skipped = t.skipped().toUInt(),
    warnings = List(t.warningsLength()) { t.warnings(it) ?: "" },
    secretRefs = List(t.secretRefsLength()) { t.secretRefs(it) ?: "" },
    summary = decAiConfigSummary(requireNotNull(t.summary()) { "AiImportReport.summary" }),
)

internal fun encRootAiImportReport(v: AiImportReport): ByteArray = finish { encAiImportReport(it, v) }
internal fun decRootAiImportReport(data: ByteArray): AiImportReport = decAiImportReport(org.biwa.core.fb.AiImportReport.getRootAsAiImportReport(ByteBuffer.wrap(data)))

internal fun encAiTabInput(b: FlatBufferBuilder, v: AiTabInput): Int {
    val oTitle = b.createString(v.title)
    val oUrl = b.createString(v.url)
    val oMarkdown = b.createString(v.markdown)
    org.biwa.core.fb.AiTabInput.startAiTabInput(b)
    org.biwa.core.fb.AiTabInput.addTitle(b, oTitle)
    org.biwa.core.fb.AiTabInput.addUrl(b, oUrl)
    org.biwa.core.fb.AiTabInput.addMarkdown(b, oMarkdown)
    return org.biwa.core.fb.AiTabInput.endAiTabInput(b)
}

internal fun decAiTabInput(t: org.biwa.core.fb.AiTabInput): AiTabInput = AiTabInput(
    title = t.title() ?: "",
    url = t.url() ?: "",
    markdown = t.markdown() ?: "",
)

internal fun encRootAiTabInput(v: AiTabInput): ByteArray = finish { encAiTabInput(it, v) }
internal fun decRootAiTabInput(data: ByteArray): AiTabInput = decAiTabInput(org.biwa.core.fb.AiTabInput.getRootAsAiTabInput(ByteBuffer.wrap(data)))

internal fun encAiRunInput(b: FlatBufferBuilder, v: AiRunInput): Int {
    val oActionId = b.createString(v.actionId)
    val oPageUrl = b.createString(v.pageUrl)
    val oPageTitle = b.createString(v.pageTitle)
    val oSelection = v.selection?.let { b.createString(it) } ?: 0
    val oPageMarkdown = b.createString(v.pageMarkdown)
    val oTabs = org.biwa.core.fb.AiRunInput.createTabsVector(b, IntArray(v.tabs.size) { encAiTabInput(b, v.tabs[it]) })
    val oSecrets = org.biwa.core.fb.AiRunInput.createSecretsVector(b, encPairs(b, v.secrets))
    val oEmbedding = v.embedding?.let { encEmbeddingSettings(b, it) } ?: 0
    org.biwa.core.fb.AiRunInput.startAiRunInput(b)
    org.biwa.core.fb.AiRunInput.addActionId(b, oActionId)
    org.biwa.core.fb.AiRunInput.addPageUrl(b, oPageUrl)
    org.biwa.core.fb.AiRunInput.addPageTitle(b, oPageTitle)
    if (oSelection != 0) org.biwa.core.fb.AiRunInput.addSelection(b, oSelection)
    org.biwa.core.fb.AiRunInput.addPageMarkdown(b, oPageMarkdown)
    org.biwa.core.fb.AiRunInput.addTabs(b, oTabs)
    org.biwa.core.fb.AiRunInput.addSecrets(b, oSecrets)
    if (oEmbedding != 0) org.biwa.core.fb.AiRunInput.addEmbedding(b, oEmbedding)
    return org.biwa.core.fb.AiRunInput.endAiRunInput(b)
}

internal fun decAiRunInput(t: org.biwa.core.fb.AiRunInput): AiRunInput = AiRunInput(
    actionId = t.actionId() ?: "",
    pageUrl = t.pageUrl() ?: "",
    pageTitle = t.pageTitle() ?: "",
    selection = t.selection(),
    pageMarkdown = t.pageMarkdown() ?: "",
    tabs = List(t.tabsLength()) { decAiTabInput(t.tabs(it)) },
    secrets = (0 until t.secretsLength()).associate { t.secrets(it).let { p -> (p.name() ?: "") to (p.value() ?: "") } },
    embedding = t.embedding()?.let(::decEmbeddingSettings),
)

internal fun encRootAiRunInput(v: AiRunInput): ByteArray = finish { encAiRunInput(it, v) }
internal fun decRootAiRunInput(data: ByteArray): AiRunInput = decAiRunInput(org.biwa.core.fb.AiRunInput.getRootAsAiRunInput(ByteBuffer.wrap(data)))

internal fun encAiRunResult(b: FlatBufferBuilder, v: AiRunResult): Int {
    val oText = b.createString(v.text)
    val oOutputMode = b.createString(v.outputMode)
    val oSuccessText = v.successText?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.AiRunResult.startAiRunResult(b)
    org.biwa.core.fb.AiRunResult.addText(b, oText)
    org.biwa.core.fb.AiRunResult.addOutputMode(b, oOutputMode)
    if (oSuccessText != 0) org.biwa.core.fb.AiRunResult.addSuccessText(b, oSuccessText)
    org.biwa.core.fb.AiRunResult.addFollowupReady(b, v.followupReady)
    return org.biwa.core.fb.AiRunResult.endAiRunResult(b)
}

internal fun decAiRunResult(t: org.biwa.core.fb.AiRunResult): AiRunResult = AiRunResult(
    text = t.text() ?: "",
    outputMode = t.outputMode() ?: "",
    successText = t.successText(),
    followupReady = t.followupReady(),
)

internal fun encRootAiRunResult(v: AiRunResult): ByteArray = finish { encAiRunResult(it, v) }
internal fun decRootAiRunResult(data: ByteArray): AiRunResult = decAiRunResult(org.biwa.core.fb.AiRunResult.getRootAsAiRunResult(ByteBuffer.wrap(data)))

internal fun encAiApprovalRequest(b: FlatBufferBuilder, v: AiApprovalRequest): Int {
    val oRequestId = b.createString(v.requestId)
    val oActionId = b.createString(v.actionId)
    val oTitle = b.createString(v.title)
    val oMessage = b.createString(v.message)
    val oTarget = b.createString(v.target)
    val oDetails = b.createString(v.details)
    val oRisk = b.createString(v.risk)
    org.biwa.core.fb.AiApprovalRequest.startAiApprovalRequest(b)
    org.biwa.core.fb.AiApprovalRequest.addRequestId(b, oRequestId)
    org.biwa.core.fb.AiApprovalRequest.addActionId(b, oActionId)
    org.biwa.core.fb.AiApprovalRequest.addTitle(b, oTitle)
    org.biwa.core.fb.AiApprovalRequest.addMessage(b, oMessage)
    org.biwa.core.fb.AiApprovalRequest.addTarget(b, oTarget)
    org.biwa.core.fb.AiApprovalRequest.addDetails(b, oDetails)
    org.biwa.core.fb.AiApprovalRequest.addRisk(b, oRisk)
    return org.biwa.core.fb.AiApprovalRequest.endAiApprovalRequest(b)
}

internal fun decAiApprovalRequest(t: org.biwa.core.fb.AiApprovalRequest): AiApprovalRequest = AiApprovalRequest(
    requestId = t.requestId() ?: "",
    actionId = t.actionId() ?: "",
    title = t.title() ?: "",
    message = t.message() ?: "",
    target = t.target() ?: "",
    details = t.details() ?: "",
    risk = t.risk() ?: "",
)

internal fun encRootAiApprovalRequest(v: AiApprovalRequest): ByteArray = finish { encAiApprovalRequest(it, v) }
internal fun decRootAiApprovalRequest(data: ByteArray): AiApprovalRequest = decAiApprovalRequest(org.biwa.core.fb.AiApprovalRequest.getRootAsAiApprovalRequest(ByteBuffer.wrap(data)))

internal fun encAgentSessionInfo(b: FlatBufferBuilder, v: AgentSessionInfo): Int {
    val oSessionId = b.createString(v.sessionId)
    val oOrigin = b.createString(v.origin)
    val oSecretRefs = org.biwa.core.fb.AgentSessionInfo.createSecretRefsVector(b, IntArray(v.secretRefs.size) { b.createString(v.secretRefs[it]) })
    org.biwa.core.fb.AgentSessionInfo.startAgentSessionInfo(b)
    org.biwa.core.fb.AgentSessionInfo.addSessionId(b, oSessionId)
    org.biwa.core.fb.AgentSessionInfo.addOrigin(b, oOrigin)
    org.biwa.core.fb.AgentSessionInfo.addMaxSteps(b, v.maxSteps.toLong())
    org.biwa.core.fb.AgentSessionInfo.addSample(b, v.sample)
    org.biwa.core.fb.AgentSessionInfo.addSecretRefs(b, oSecretRefs)
    return org.biwa.core.fb.AgentSessionInfo.endAgentSessionInfo(b)
}

internal fun decAgentSessionInfo(t: org.biwa.core.fb.AgentSessionInfo): AgentSessionInfo = AgentSessionInfo(
    sessionId = t.sessionId() ?: "",
    origin = t.origin() ?: "",
    maxSteps = t.maxSteps().toUInt(),
    sample = t.sample(),
    secretRefs = List(t.secretRefsLength()) { t.secretRefs(it) ?: "" },
)

internal fun encRootAgentSessionInfo(v: AgentSessionInfo): ByteArray = finish { encAgentSessionInfo(it, v) }
internal fun decRootAgentSessionInfo(data: ByteArray): AgentSessionInfo = decAgentSessionInfo(org.biwa.core.fb.AgentSessionInfo.getRootAsAgentSessionInfo(ByteBuffer.wrap(data)))

internal fun encAgentStepResult(b: FlatBufferBuilder, v: AgentStepResult): Int {
    val oStatus = b.createString(v.status)
    val oKind = b.createString(v.kind)
    val oText = v.text?.let { b.createString(it) } ?: 0
    val oUrl = v.url?.let { b.createString(it) } ?: 0
    val oToolName = v.toolName?.let { b.createString(it) } ?: 0
    val oToolArgsJson = v.toolArgsJson?.let { b.createString(it) } ?: 0
    val oThought = b.createString(v.thought)
    val oDescription = b.createString(v.description)
    val oMessage = b.createString(v.message)
    val oApprovedRisk = v.approvedRisk?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.AgentStepResult.startAgentStepResult(b)
    org.biwa.core.fb.AgentStepResult.addStepIndex(b, v.stepIndex.toLong())
    org.biwa.core.fb.AgentStepResult.addMaxSteps(b, v.maxSteps.toLong())
    org.biwa.core.fb.AgentStepResult.addStatus(b, oStatus)
    org.biwa.core.fb.AgentStepResult.addKind(b, oKind)
    v.elementId?.let { org.biwa.core.fb.AgentStepResult.addElementId(b, it.toLong()); org.biwa.core.fb.AgentStepResult.addHasElementId(b, true) }
    if (oText != 0) org.biwa.core.fb.AgentStepResult.addText(b, oText)
    org.biwa.core.fb.AgentStepResult.addEnter(b, v.enter)
    org.biwa.core.fb.AgentStepResult.addScrollDown(b, v.scrollDown)
    if (oUrl != 0) org.biwa.core.fb.AgentStepResult.addUrl(b, oUrl)
    if (oToolName != 0) org.biwa.core.fb.AgentStepResult.addToolName(b, oToolName)
    if (oToolArgsJson != 0) org.biwa.core.fb.AgentStepResult.addToolArgsJson(b, oToolArgsJson)
    org.biwa.core.fb.AgentStepResult.addThought(b, oThought)
    org.biwa.core.fb.AgentStepResult.addDescription(b, oDescription)
    org.biwa.core.fb.AgentStepResult.addMessage(b, oMessage)
    if (oApprovedRisk != 0) org.biwa.core.fb.AgentStepResult.addApprovedRisk(b, oApprovedRisk)
    return org.biwa.core.fb.AgentStepResult.endAgentStepResult(b)
}

internal fun decAgentStepResult(t: org.biwa.core.fb.AgentStepResult): AgentStepResult = AgentStepResult(
    stepIndex = t.stepIndex().toUInt(),
    maxSteps = t.maxSteps().toUInt(),
    status = t.status() ?: "",
    kind = t.kind() ?: "",
    elementId = if (t.hasElementId()) t.elementId().toUInt() else null,
    text = t.text(),
    enter = t.enter(),
    scrollDown = t.scrollDown(),
    url = t.url(),
    toolName = t.toolName(),
    toolArgsJson = t.toolArgsJson(),
    thought = t.thought() ?: "",
    description = t.description() ?: "",
    message = t.message() ?: "",
    approvedRisk = t.approvedRisk(),
)

internal fun encRootAgentStepResult(v: AgentStepResult): ByteArray = finish { encAgentStepResult(it, v) }
internal fun decRootAgentStepResult(data: ByteArray): AgentStepResult = decAgentStepResult(org.biwa.core.fb.AgentStepResult.getRootAsAgentStepResult(ByteBuffer.wrap(data)))

internal fun encAiMcpTool(b: FlatBufferBuilder, v: AiMcpTool): Int {
    val oName = b.createString(v.name)
    val oTitle = b.createString(v.title)
    val oDescription = b.createString(v.description)
    org.biwa.core.fb.AiMcpTool.startAiMcpTool(b)
    org.biwa.core.fb.AiMcpTool.addName(b, oName)
    org.biwa.core.fb.AiMcpTool.addTitle(b, oTitle)
    org.biwa.core.fb.AiMcpTool.addDescription(b, oDescription)
    org.biwa.core.fb.AiMcpTool.addReadOnly(b, v.readOnly)
    org.biwa.core.fb.AiMcpTool.addAllowed(b, v.allowed)
    return org.biwa.core.fb.AiMcpTool.endAiMcpTool(b)
}

internal fun decAiMcpTool(t: org.biwa.core.fb.AiMcpTool): AiMcpTool = AiMcpTool(
    name = t.name() ?: "",
    title = t.title() ?: "",
    description = t.description() ?: "",
    readOnly = t.readOnly(),
    allowed = t.allowed(),
)

internal fun encRootAiMcpTool(v: AiMcpTool): ByteArray = finish { encAiMcpTool(it, v) }
internal fun decRootAiMcpTool(data: ByteArray): AiMcpTool = decAiMcpTool(org.biwa.core.fb.AiMcpTool.getRootAsAiMcpTool(ByteBuffer.wrap(data)))

internal fun encCustomizeCode(b: FlatBufferBuilder, v: CustomizeCode): Int {
    val oTitle = b.createString(v.title)
    val oLanguage = b.createString(v.language)
    val oCode = b.createString(v.code)
    org.biwa.core.fb.CustomizeCode.startCustomizeCode(b)
    org.biwa.core.fb.CustomizeCode.addTitle(b, oTitle)
    org.biwa.core.fb.CustomizeCode.addLanguage(b, oLanguage)
    org.biwa.core.fb.CustomizeCode.addCode(b, oCode)
    return org.biwa.core.fb.CustomizeCode.endCustomizeCode(b)
}

internal fun decCustomizeCode(t: org.biwa.core.fb.CustomizeCode): CustomizeCode = CustomizeCode(
    title = t.title() ?: "",
    language = t.language() ?: "",
    code = t.code() ?: "",
)

internal fun encRootCustomizeCode(v: CustomizeCode): ByteArray = finish { encCustomizeCode(it, v) }
internal fun decRootCustomizeCode(data: ByteArray): CustomizeCode = decCustomizeCode(org.biwa.core.fb.CustomizeCode.getRootAsCustomizeCode(ByteBuffer.wrap(data)))

internal fun encCustomizePreview(b: FlatBufferBuilder, v: CustomizePreview): Int {
    val oProposalId = b.createString(v.proposalId)
    val oSummaryJa = b.createString(v.summaryJa)
    val oRisk = b.createString(v.risk)
    val oRiskLabel = b.createString(v.riskLabel)
    val oReasons = org.biwa.core.fb.CustomizePreview.createReasonsVector(b, IntArray(v.reasons.size) { b.createString(v.reasons[it]) })
    val oChanges = org.biwa.core.fb.CustomizePreview.createChangesVector(b, IntArray(v.changes.size) { b.createString(v.changes[it]) })
    val oWarnings = org.biwa.core.fb.CustomizePreview.createWarningsVector(b, IntArray(v.warnings.size) { b.createString(v.warnings[it]) })
    val oCode = org.biwa.core.fb.CustomizePreview.createCodeVector(b, IntArray(v.code.size) { encCustomizeCode(b, v.code[it]) })
    org.biwa.core.fb.CustomizePreview.startCustomizePreview(b)
    org.biwa.core.fb.CustomizePreview.addProposalId(b, oProposalId)
    org.biwa.core.fb.CustomizePreview.addSummaryJa(b, oSummaryJa)
    org.biwa.core.fb.CustomizePreview.addRisk(b, oRisk)
    org.biwa.core.fb.CustomizePreview.addRiskLabel(b, oRiskLabel)
    org.biwa.core.fb.CustomizePreview.addNeedsDoubleCheck(b, v.needsDoubleCheck)
    org.biwa.core.fb.CustomizePreview.addReasons(b, oReasons)
    org.biwa.core.fb.CustomizePreview.addChanges(b, oChanges)
    org.biwa.core.fb.CustomizePreview.addWarnings(b, oWarnings)
    org.biwa.core.fb.CustomizePreview.addCode(b, oCode)
    return org.biwa.core.fb.CustomizePreview.endCustomizePreview(b)
}

internal fun decCustomizePreview(t: org.biwa.core.fb.CustomizePreview): CustomizePreview = CustomizePreview(
    proposalId = t.proposalId() ?: "",
    summaryJa = t.summaryJa() ?: "",
    risk = t.risk() ?: "",
    riskLabel = t.riskLabel() ?: "",
    needsDoubleCheck = t.needsDoubleCheck(),
    reasons = List(t.reasonsLength()) { t.reasons(it) ?: "" },
    changes = List(t.changesLength()) { t.changes(it) ?: "" },
    warnings = List(t.warningsLength()) { t.warnings(it) ?: "" },
    code = List(t.codeLength()) { decCustomizeCode(t.code(it)) },
)

internal fun encRootCustomizePreview(v: CustomizePreview): ByteArray = finish { encCustomizePreview(it, v) }
internal fun decRootCustomizePreview(data: ByteArray): CustomizePreview = decCustomizePreview(org.biwa.core.fb.CustomizePreview.getRootAsCustomizePreview(ByteBuffer.wrap(data)))

internal fun encCustomizePromptText(b: FlatBufferBuilder, v: CustomizePromptText): Int {
    val oSystem = b.createString(v.system)
    val oUser = b.createString(v.user)
    org.biwa.core.fb.CustomizePromptText.startCustomizePromptText(b)
    org.biwa.core.fb.CustomizePromptText.addSystem(b, oSystem)
    org.biwa.core.fb.CustomizePromptText.addUser(b, oUser)
    return org.biwa.core.fb.CustomizePromptText.endCustomizePromptText(b)
}

internal fun decCustomizePromptText(t: org.biwa.core.fb.CustomizePromptText): CustomizePromptText = CustomizePromptText(
    system = t.system() ?: "",
    user = t.user() ?: "",
)

internal fun encRootCustomizePromptText(v: CustomizePromptText): ByteArray = finish { encCustomizePromptText(it, v) }
internal fun decRootCustomizePromptText(data: ByteArray): CustomizePromptText = decCustomizePromptText(org.biwa.core.fb.CustomizePromptText.getRootAsCustomizePromptText(ByteBuffer.wrap(data)))

internal fun encCustomizeHistoryItem(b: FlatBufferBuilder, v: CustomizeHistoryItem): Int {
    val oId = b.createString(v.id)
    val oSummaryJa = b.createString(v.summaryJa)
    val oRisk = b.createString(v.risk)
    org.biwa.core.fb.CustomizeHistoryItem.startCustomizeHistoryItem(b)
    org.biwa.core.fb.CustomizeHistoryItem.addId(b, oId)
    org.biwa.core.fb.CustomizeHistoryItem.addSummaryJa(b, oSummaryJa)
    org.biwa.core.fb.CustomizeHistoryItem.addAppliedAt(b, v.appliedAt.toLong())
    org.biwa.core.fb.CustomizeHistoryItem.addRisk(b, oRisk)
    return org.biwa.core.fb.CustomizeHistoryItem.endCustomizeHistoryItem(b)
}

internal fun decCustomizeHistoryItem(t: org.biwa.core.fb.CustomizeHistoryItem): CustomizeHistoryItem = CustomizeHistoryItem(
    id = t.id() ?: "",
    summaryJa = t.summaryJa() ?: "",
    appliedAt = t.appliedAt().toULong(),
    risk = t.risk() ?: "",
)

internal fun encRootCustomizeHistoryItem(v: CustomizeHistoryItem): ByteArray = finish { encCustomizeHistoryItem(it, v) }
internal fun decRootCustomizeHistoryItem(data: ByteArray): CustomizeHistoryItem = decCustomizeHistoryItem(org.biwa.core.fb.CustomizeHistoryItem.getRootAsCustomizeHistoryItem(ByteBuffer.wrap(data)))

internal fun encSiteRuleInfo(b: FlatBufferBuilder, v: SiteRuleInfo): Int {
    val oId = b.createString(v.id)
    val oLabel = b.createString(v.label)
    val oKind = b.createString(v.kind)
    val oMatches = org.biwa.core.fb.SiteRuleInfo.createMatchesVector(b, IntArray(v.matches.size) { b.createString(v.matches[it]) })
    val oRunAt = b.createString(v.runAt)
    val oCode = b.createString(v.code)
    org.biwa.core.fb.SiteRuleInfo.startSiteRuleInfo(b)
    org.biwa.core.fb.SiteRuleInfo.addId(b, oId)
    org.biwa.core.fb.SiteRuleInfo.addLabel(b, oLabel)
    org.biwa.core.fb.SiteRuleInfo.addKind(b, oKind)
    org.biwa.core.fb.SiteRuleInfo.addMatches(b, oMatches)
    org.biwa.core.fb.SiteRuleInfo.addRunAt(b, oRunAt)
    org.biwa.core.fb.SiteRuleInfo.addEnabled(b, v.enabled)
    org.biwa.core.fb.SiteRuleInfo.addCode(b, oCode)
    org.biwa.core.fb.SiteRuleInfo.addAddedAt(b, v.addedAt.toLong())
    return org.biwa.core.fb.SiteRuleInfo.endSiteRuleInfo(b)
}

internal fun decSiteRuleInfo(t: org.biwa.core.fb.SiteRuleInfo): SiteRuleInfo = SiteRuleInfo(
    id = t.id() ?: "",
    label = t.label() ?: "",
    kind = t.kind() ?: "",
    matches = List(t.matchesLength()) { t.matches(it) ?: "" },
    runAt = t.runAt() ?: "",
    enabled = t.enabled(),
    code = t.code() ?: "",
    addedAt = t.addedAt().toULong(),
)

internal fun encRootSiteRuleInfo(v: SiteRuleInfo): ByteArray = finish { encSiteRuleInfo(it, v) }
internal fun decRootSiteRuleInfo(data: ByteArray): SiteRuleInfo = decSiteRuleInfo(org.biwa.core.fb.SiteRuleInfo.getRootAsSiteRuleInfo(ByteBuffer.wrap(data)))

internal fun encSiteInjectionJs(b: FlatBufferBuilder, v: SiteInjectionJs): Int {
    val oStartJs = org.biwa.core.fb.SiteInjectionJs.createStartJsVector(b, IntArray(v.startJs.size) { b.createString(v.startJs[it]) })
    val oEndJs = org.biwa.core.fb.SiteInjectionJs.createEndJsVector(b, IntArray(v.endJs.size) { b.createString(v.endJs[it]) })
    org.biwa.core.fb.SiteInjectionJs.startSiteInjectionJs(b)
    org.biwa.core.fb.SiteInjectionJs.addStartJs(b, oStartJs)
    org.biwa.core.fb.SiteInjectionJs.addEndJs(b, oEndJs)
    return org.biwa.core.fb.SiteInjectionJs.endSiteInjectionJs(b)
}

internal fun decSiteInjectionJs(t: org.biwa.core.fb.SiteInjectionJs): SiteInjectionJs = SiteInjectionJs(
    startJs = List(t.startJsLength()) { t.startJs(it) ?: "" },
    endJs = List(t.endJsLength()) { t.endJs(it) ?: "" },
)

internal fun encRootSiteInjectionJs(v: SiteInjectionJs): ByteArray = finish { encSiteInjectionJs(it, v) }
internal fun decRootSiteInjectionJs(data: ByteArray): SiteInjectionJs = decSiteInjectionJs(org.biwa.core.fb.SiteInjectionJs.getRootAsSiteInjectionJs(ByteBuffer.wrap(data)))

internal fun encExtractedArticle(b: FlatBufferBuilder, v: ExtractedArticle): Int {
    val oTitle = b.createString(v.title)
    val oByline = v.byline?.let { b.createString(it) } ?: 0
    val oSiteName = v.siteName?.let { b.createString(it) } ?: 0
    val oExcerpt = v.excerpt?.let { b.createString(it) } ?: 0
    val oLang = v.lang?.let { b.createString(it) } ?: 0
    val oMarkdown = b.createString(v.markdown)
    org.biwa.core.fb.ExtractedArticle.startExtractedArticle(b)
    org.biwa.core.fb.ExtractedArticle.addTitle(b, oTitle)
    if (oByline != 0) org.biwa.core.fb.ExtractedArticle.addByline(b, oByline)
    if (oSiteName != 0) org.biwa.core.fb.ExtractedArticle.addSiteName(b, oSiteName)
    if (oExcerpt != 0) org.biwa.core.fb.ExtractedArticle.addExcerpt(b, oExcerpt)
    if (oLang != 0) org.biwa.core.fb.ExtractedArticle.addLang(b, oLang)
    org.biwa.core.fb.ExtractedArticle.addMarkdown(b, oMarkdown)
    org.biwa.core.fb.ExtractedArticle.addTotalChars(b, v.totalChars.toLong())
    org.biwa.core.fb.ExtractedArticle.addTruncated(b, v.truncated)
    v.nextOffset?.let { org.biwa.core.fb.ExtractedArticle.addNextOffset(b, it.toLong()); org.biwa.core.fb.ExtractedArticle.addHasNextOffset(b, true) }
    return org.biwa.core.fb.ExtractedArticle.endExtractedArticle(b)
}

internal fun decExtractedArticle(t: org.biwa.core.fb.ExtractedArticle): ExtractedArticle = ExtractedArticle(
    title = t.title() ?: "",
    byline = t.byline(),
    siteName = t.siteName(),
    excerpt = t.excerpt(),
    lang = t.lang(),
    markdown = t.markdown() ?: "",
    totalChars = t.totalChars().toULong(),
    truncated = t.truncated(),
    nextOffset = if (t.hasNextOffset()) t.nextOffset().toULong() else null,
)

internal fun encRootExtractedArticle(v: ExtractedArticle): ByteArray = finish { encExtractedArticle(it, v) }
internal fun decRootExtractedArticle(data: ByteArray): ExtractedArticle = decExtractedArticle(org.biwa.core.fb.ExtractedArticle.getRootAsExtractedArticle(ByteBuffer.wrap(data)))

internal fun encReaderView(b: FlatBufferBuilder, v: ReaderView): Int {
    val oTitle = b.createString(v.title)
    val oByline = v.byline?.let { b.createString(it) } ?: 0
    val oSiteName = v.siteName?.let { b.createString(it) } ?: 0
    val oHtml = b.createString(v.html)
    org.biwa.core.fb.ReaderView.startReaderView(b)
    org.biwa.core.fb.ReaderView.addTitle(b, oTitle)
    if (oByline != 0) org.biwa.core.fb.ReaderView.addByline(b, oByline)
    if (oSiteName != 0) org.biwa.core.fb.ReaderView.addSiteName(b, oSiteName)
    org.biwa.core.fb.ReaderView.addHtml(b, oHtml)
    return org.biwa.core.fb.ReaderView.endReaderView(b)
}

internal fun decReaderView(t: org.biwa.core.fb.ReaderView): ReaderView = ReaderView(
    title = t.title() ?: "",
    byline = t.byline(),
    siteName = t.siteName(),
    html = t.html() ?: "",
)

internal fun encRootReaderView(v: ReaderView): ByteArray = finish { encReaderView(it, v) }
internal fun decRootReaderView(data: ByteArray): ReaderView = decReaderView(org.biwa.core.fb.ReaderView.getRootAsReaderView(ByteBuffer.wrap(data)))

internal fun encEmbeddingSettings(b: FlatBufferBuilder, v: EmbeddingSettings): Int {
    val oEndpoint = b.createString(v.endpoint)
    val oModel = b.createString(v.model)
    val oApiKey = v.apiKey?.let { b.createString(it) } ?: 0
    val oQueryPrefix = b.createString(v.queryPrefix)
    val oDocumentPrefix = b.createString(v.documentPrefix)
    org.biwa.core.fb.EmbeddingSettings.startEmbeddingSettings(b)
    org.biwa.core.fb.EmbeddingSettings.addEndpoint(b, oEndpoint)
    org.biwa.core.fb.EmbeddingSettings.addModel(b, oModel)
    org.biwa.core.fb.EmbeddingSettings.addDimensions(b, v.dimensions.toLong())
    if (oApiKey != 0) org.biwa.core.fb.EmbeddingSettings.addApiKey(b, oApiKey)
    org.biwa.core.fb.EmbeddingSettings.addQueryPrefix(b, oQueryPrefix)
    org.biwa.core.fb.EmbeddingSettings.addDocumentPrefix(b, oDocumentPrefix)
    return org.biwa.core.fb.EmbeddingSettings.endEmbeddingSettings(b)
}

internal fun decEmbeddingSettings(t: org.biwa.core.fb.EmbeddingSettings): EmbeddingSettings = EmbeddingSettings(
    endpoint = t.endpoint() ?: "",
    model = t.model() ?: "",
    dimensions = t.dimensions().toUInt(),
    apiKey = t.apiKey(),
    queryPrefix = t.queryPrefix() ?: "",
    documentPrefix = t.documentPrefix() ?: "",
)

internal fun encRootEmbeddingSettings(v: EmbeddingSettings): ByteArray = finish { encEmbeddingSettings(it, v) }
internal fun decRootEmbeddingSettings(data: ByteArray): EmbeddingSettings = decEmbeddingSettings(org.biwa.core.fb.EmbeddingSettings.getRootAsEmbeddingSettings(ByteBuffer.wrap(data)))

internal fun encRagIndexReport(b: FlatBufferBuilder, v: RagIndexReport): Int {
    val oDocId = b.createString(v.docId)
    val oTitle = b.createString(v.title)
    val oEmbeddingNotice = v.embeddingNotice?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.RagIndexReport.startRagIndexReport(b)
    org.biwa.core.fb.RagIndexReport.addDocId(b, oDocId)
    org.biwa.core.fb.RagIndexReport.addTitle(b, oTitle)
    org.biwa.core.fb.RagIndexReport.addChunks(b, v.chunks.toLong())
    org.biwa.core.fb.RagIndexReport.addUnchanged(b, v.unchanged)
    org.biwa.core.fb.RagIndexReport.addEmbedded(b, v.embedded.toLong())
    if (oEmbeddingNotice != 0) org.biwa.core.fb.RagIndexReport.addEmbeddingNotice(b, oEmbeddingNotice)
    return org.biwa.core.fb.RagIndexReport.endRagIndexReport(b)
}

internal fun decRagIndexReport(t: org.biwa.core.fb.RagIndexReport): RagIndexReport = RagIndexReport(
    docId = t.docId() ?: "",
    title = t.title() ?: "",
    chunks = t.chunks().toUInt(),
    unchanged = t.unchanged(),
    embedded = t.embedded().toUInt(),
    embeddingNotice = t.embeddingNotice(),
)

internal fun encRootRagIndexReport(v: RagIndexReport): ByteArray = finish { encRagIndexReport(it, v) }
internal fun decRootRagIndexReport(data: ByteArray): RagIndexReport = decRagIndexReport(org.biwa.core.fb.RagIndexReport.getRootAsRagIndexReport(ByteBuffer.wrap(data)))

internal fun encSearchHit(b: FlatBufferBuilder, v: SearchHit): Int {
    val oDocId = b.createString(v.docId)
    val oUrl = b.createString(v.url)
    val oTitle = b.createString(v.title)
    val oHeading = b.createString(v.heading)
    val oSnippet = b.createString(v.snippet)
    val oChunkText = b.createString(v.chunkText)
    org.biwa.core.fb.SearchHit.startSearchHit(b)
    org.biwa.core.fb.SearchHit.addDocId(b, oDocId)
    org.biwa.core.fb.SearchHit.addUrl(b, oUrl)
    org.biwa.core.fb.SearchHit.addTitle(b, oTitle)
    org.biwa.core.fb.SearchHit.addHeading(b, oHeading)
    org.biwa.core.fb.SearchHit.addSnippet(b, oSnippet)
    org.biwa.core.fb.SearchHit.addChunkText(b, oChunkText)
    org.biwa.core.fb.SearchHit.addScore(b, v.score)
    v.keywordRank?.let { org.biwa.core.fb.SearchHit.addKeywordRank(b, it.toLong()); org.biwa.core.fb.SearchHit.addHasKeywordRank(b, true) }
    v.vectorRank?.let { org.biwa.core.fb.SearchHit.addVectorRank(b, it.toLong()); org.biwa.core.fb.SearchHit.addHasVectorRank(b, true) }
    return org.biwa.core.fb.SearchHit.endSearchHit(b)
}

internal fun decSearchHit(t: org.biwa.core.fb.SearchHit): SearchHit = SearchHit(
    docId = t.docId() ?: "",
    url = t.url() ?: "",
    title = t.title() ?: "",
    heading = t.heading() ?: "",
    snippet = t.snippet() ?: "",
    chunkText = t.chunkText() ?: "",
    score = t.score(),
    keywordRank = if (t.hasKeywordRank()) t.keywordRank().toUInt() else null,
    vectorRank = if (t.hasVectorRank()) t.vectorRank().toUInt() else null,
)

internal fun encRootSearchHit(v: SearchHit): ByteArray = finish { encSearchHit(it, v) }
internal fun decRootSearchHit(data: ByteArray): SearchHit = decSearchHit(org.biwa.core.fb.SearchHit.getRootAsSearchHit(ByteBuffer.wrap(data)))

internal fun encRagSearchResult(b: FlatBufferBuilder, v: RagSearchResult): Int {
    val oHits = org.biwa.core.fb.RagSearchResult.createHitsVector(b, IntArray(v.hits.size) { encSearchHit(b, v.hits[it]) })
    val oNotice = v.notice?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.RagSearchResult.startRagSearchResult(b)
    org.biwa.core.fb.RagSearchResult.addHits(b, oHits)
    org.biwa.core.fb.RagSearchResult.addUsedVector(b, v.usedVector)
    if (oNotice != 0) org.biwa.core.fb.RagSearchResult.addNotice(b, oNotice)
    return org.biwa.core.fb.RagSearchResult.endRagSearchResult(b)
}

internal fun decRagSearchResult(t: org.biwa.core.fb.RagSearchResult): RagSearchResult = RagSearchResult(
    hits = List(t.hitsLength()) { decSearchHit(t.hits(it)) },
    usedVector = t.usedVector(),
    notice = t.notice(),
)

internal fun encRootRagSearchResult(v: RagSearchResult): ByteArray = finish { encRagSearchResult(it, v) }
internal fun decRootRagSearchResult(data: ByteArray): RagSearchResult = decRagSearchResult(org.biwa.core.fb.RagSearchResult.getRootAsRagSearchResult(ByteBuffer.wrap(data)))

internal fun encRagStats(b: FlatBufferBuilder, v: RagStats): Int {
    val oVectorModel = v.vectorModel?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.RagStats.startRagStats(b)
    org.biwa.core.fb.RagStats.addDocuments(b, v.documents.toLong())
    org.biwa.core.fb.RagStats.addChunks(b, v.chunks.toLong())
    org.biwa.core.fb.RagStats.addEmbeddedChunks(b, v.embeddedChunks.toLong())
    if (oVectorModel != 0) org.biwa.core.fb.RagStats.addVectorModel(b, oVectorModel)
    return org.biwa.core.fb.RagStats.endRagStats(b)
}

internal fun decRagStats(t: org.biwa.core.fb.RagStats): RagStats = RagStats(
    documents = t.documents().toULong(),
    chunks = t.chunks().toULong(),
    embeddedChunks = t.embeddedChunks().toULong(),
    vectorModel = t.vectorModel(),
)

internal fun encRootRagStats(v: RagStats): ByteArray = finish { encRagStats(it, v) }
internal fun decRootRagStats(data: ByteArray): RagStats = decRagStats(org.biwa.core.fb.RagStats.getRootAsRagStats(ByteBuffer.wrap(data)))

internal fun encRagDocument(b: FlatBufferBuilder, v: RagDocument): Int {
    val oDocId = b.createString(v.docId)
    val oUrl = b.createString(v.url)
    val oTitle = b.createString(v.title)
    org.biwa.core.fb.RagDocument.startRagDocument(b)
    org.biwa.core.fb.RagDocument.addDocId(b, oDocId)
    org.biwa.core.fb.RagDocument.addUrl(b, oUrl)
    org.biwa.core.fb.RagDocument.addTitle(b, oTitle)
    org.biwa.core.fb.RagDocument.addChars(b, v.chars.toLong())
    org.biwa.core.fb.RagDocument.addChunks(b, v.chunks.toLong())
    org.biwa.core.fb.RagDocument.addUpdatedAtMs(b, v.updatedAtMs)
    return org.biwa.core.fb.RagDocument.endRagDocument(b)
}

internal fun decRagDocument(t: org.biwa.core.fb.RagDocument): RagDocument = RagDocument(
    docId = t.docId() ?: "",
    url = t.url() ?: "",
    title = t.title() ?: "",
    chars = t.chars().toULong(),
    chunks = t.chunks().toUInt(),
    updatedAtMs = t.updatedAtMs(),
)

internal fun encRootRagDocument(v: RagDocument): ByteArray = finish { encRagDocument(it, v) }
internal fun decRootRagDocument(data: ByteArray): RagDocument = decRagDocument(org.biwa.core.fb.RagDocument.getRootAsRagDocument(ByteBuffer.wrap(data)))

internal fun encSynonymsReport(b: FlatBufferBuilder, v: SynonymsReport): Int {
    val oSkipped = org.biwa.core.fb.SynonymsReport.createSkippedVector(b, IntArray(v.skipped.size) { b.createString(v.skipped[it]) })
    org.biwa.core.fb.SynonymsReport.startSynonymsReport(b)
    org.biwa.core.fb.SynonymsReport.addGroups(b, v.groups.toLong())
    org.biwa.core.fb.SynonymsReport.addSkipped(b, oSkipped)
    return org.biwa.core.fb.SynonymsReport.endSynonymsReport(b)
}

internal fun decSynonymsReport(t: org.biwa.core.fb.SynonymsReport): SynonymsReport = SynonymsReport(
    groups = t.groups().toUInt(),
    skipped = List(t.skippedLength()) { t.skipped(it) ?: "" },
)

internal fun encRootSynonymsReport(v: SynonymsReport): ByteArray = finish { encSynonymsReport(it, v) }
internal fun decRootSynonymsReport(data: ByteArray): SynonymsReport = decSynonymsReport(org.biwa.core.fb.SynonymsReport.getRootAsSynonymsReport(ByteBuffer.wrap(data)))

internal fun encNetworkCheckInput(b: FlatBufferBuilder, v: NetworkCheckInput): Int {
    val oUrl = b.createString(v.url)
    val oSourceUrl = b.createString(v.sourceUrl)
    val oRequestType = v.requestType?.let { b.createString(it) } ?: 0
    val oSecFetchDest = v.secFetchDest?.let { b.createString(it) } ?: 0
    val oAccept = v.accept?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.NetworkCheckInput.startNetworkCheckInput(b)
    org.biwa.core.fb.NetworkCheckInput.addUrl(b, oUrl)
    org.biwa.core.fb.NetworkCheckInput.addSourceUrl(b, oSourceUrl)
    if (oRequestType != 0) org.biwa.core.fb.NetworkCheckInput.addRequestType(b, oRequestType)
    if (oSecFetchDest != 0) org.biwa.core.fb.NetworkCheckInput.addSecFetchDest(b, oSecFetchDest)
    if (oAccept != 0) org.biwa.core.fb.NetworkCheckInput.addAccept(b, oAccept)
    org.biwa.core.fb.NetworkCheckInput.addIsMainFrame(b, v.isMainFrame)
    org.biwa.core.fb.NetworkCheckInput.addCheckMining(b, v.checkMining)
    return org.biwa.core.fb.NetworkCheckInput.endNetworkCheckInput(b)
}

internal fun decNetworkCheckInput(t: org.biwa.core.fb.NetworkCheckInput): NetworkCheckInput = NetworkCheckInput(
    url = t.url() ?: "",
    sourceUrl = t.sourceUrl() ?: "",
    requestType = t.requestType(),
    secFetchDest = t.secFetchDest(),
    accept = t.accept(),
    isMainFrame = t.isMainFrame(),
    checkMining = t.checkMining(),
)

internal fun encRootNetworkCheckInput(v: NetworkCheckInput): ByteArray = finish { encNetworkCheckInput(it, v) }
internal fun decRootNetworkCheckInput(data: ByteArray): NetworkCheckInput = decNetworkCheckInput(org.biwa.core.fb.NetworkCheckInput.getRootAsNetworkCheckInput(ByteBuffer.wrap(data)))

internal fun encNetworkCheckDecision(b: FlatBufferBuilder, v: NetworkCheckDecision): Int {
    val oRedirectMime = v.redirectMime?.let { b.createString(it) } ?: 0
    val oRedirectBody = v.redirectBody?.let { org.biwa.core.fb.NetworkCheckDecision.createRedirectBodyVector(b, it) } ?: 0
    val oRewrittenUrl = v.rewrittenUrl?.let { b.createString(it) } ?: 0
    val oMatchedFilter = v.matchedFilter?.let { b.createString(it) } ?: 0
    val oRequestType = b.createString(v.requestType)
    org.biwa.core.fb.NetworkCheckDecision.startNetworkCheckDecision(b)
    org.biwa.core.fb.NetworkCheckDecision.addBlocked(b, v.blocked)
    org.biwa.core.fb.NetworkCheckDecision.addMiningBlocked(b, v.miningBlocked)
    if (oRedirectMime != 0) org.biwa.core.fb.NetworkCheckDecision.addRedirectMime(b, oRedirectMime)
    if (oRedirectBody != 0) org.biwa.core.fb.NetworkCheckDecision.addRedirectBody(b, oRedirectBody)
    if (oRewrittenUrl != 0) org.biwa.core.fb.NetworkCheckDecision.addRewrittenUrl(b, oRewrittenUrl)
    if (oMatchedFilter != 0) org.biwa.core.fb.NetworkCheckDecision.addMatchedFilter(b, oMatchedFilter)
    org.biwa.core.fb.NetworkCheckDecision.addRequestType(b, oRequestType)
    return org.biwa.core.fb.NetworkCheckDecision.endNetworkCheckDecision(b)
}

internal fun decNetworkCheckDecision(t: org.biwa.core.fb.NetworkCheckDecision): NetworkCheckDecision = NetworkCheckDecision(
    blocked = t.blocked(),
    miningBlocked = t.miningBlocked(),
    redirectMime = t.redirectMime(),
    redirectBody = bytesOf(t.redirectBodyAsByteBuffer()),
    rewrittenUrl = t.rewrittenUrl(),
    matchedFilter = t.matchedFilter(),
    requestType = t.requestType() ?: "",
)

internal fun encRootNetworkCheckDecision(v: NetworkCheckDecision): ByteArray = finish { encNetworkCheckDecision(it, v) }
internal fun decRootNetworkCheckDecision(data: ByteArray): NetworkCheckDecision = decNetworkCheckDecision(org.biwa.core.fb.NetworkCheckDecision.getRootAsNetworkCheckDecision(ByteBuffer.wrap(data)))

internal fun encCosmeticInjection(b: FlatBufferBuilder, v: CosmeticInjection): Int {
    val oHideSelectors = org.biwa.core.fb.CosmeticInjection.createHideSelectorsVector(b, IntArray(v.hideSelectors.size) { b.createString(v.hideSelectors[it]) })
    val oInjectedScript = b.createString(v.injectedScript)
    val oGenericExceptions = org.biwa.core.fb.CosmeticInjection.createGenericExceptionsVector(b, IntArray(v.genericExceptions.size) { b.createString(v.genericExceptions[it]) })
    org.biwa.core.fb.CosmeticInjection.startCosmeticInjection(b)
    org.biwa.core.fb.CosmeticInjection.addHideSelectors(b, oHideSelectors)
    org.biwa.core.fb.CosmeticInjection.addInjectedScript(b, oInjectedScript)
    org.biwa.core.fb.CosmeticInjection.addGenericExceptions(b, oGenericExceptions)
    org.biwa.core.fb.CosmeticInjection.addGenerichide(b, v.generichide)
    return org.biwa.core.fb.CosmeticInjection.endCosmeticInjection(b)
}

internal fun decCosmeticInjection(t: org.biwa.core.fb.CosmeticInjection): CosmeticInjection = CosmeticInjection(
    hideSelectors = List(t.hideSelectorsLength()) { t.hideSelectors(it) ?: "" },
    injectedScript = t.injectedScript() ?: "",
    genericExceptions = List(t.genericExceptionsLength()) { t.genericExceptions(it) ?: "" },
    generichide = t.generichide(),
)

internal fun encRootCosmeticInjection(v: CosmeticInjection): ByteArray = finish { encCosmeticInjection(it, v) }
internal fun decRootCosmeticInjection(data: ByteArray): CosmeticInjection = decCosmeticInjection(org.biwa.core.fb.CosmeticInjection.getRootAsCosmeticInjection(ByteBuffer.wrap(data)))

internal fun encFilterListInfo(b: FlatBufferBuilder, v: FilterListInfo): Int {
    val oKey = b.createString(v.key)
    val oUrl = v.url?.let { b.createString(it) } ?: 0
    val oTitle = v.title?.let { b.createString(it) } ?: 0
    val oHomepage = v.homepage?.let { b.createString(it) } ?: 0
    val oLastModified = v.lastModified?.let { b.createString(it) } ?: 0
    org.biwa.core.fb.FilterListInfo.startFilterListInfo(b)
    org.biwa.core.fb.FilterListInfo.addKey(b, oKey)
    if (oUrl != 0) org.biwa.core.fb.FilterListInfo.addUrl(b, oUrl)
    if (oTitle != 0) org.biwa.core.fb.FilterListInfo.addTitle(b, oTitle)
    if (oHomepage != 0) org.biwa.core.fb.FilterListInfo.addHomepage(b, oHomepage)
    v.expiresHours?.let { org.biwa.core.fb.FilterListInfo.addExpiresHours(b, it.toLong()); org.biwa.core.fb.FilterListInfo.addHasExpiresHours(b, true) }
    if (oLastModified != 0) org.biwa.core.fb.FilterListInfo.addLastModified(b, oLastModified)
    org.biwa.core.fb.FilterListInfo.addFetchedAtMs(b, v.fetchedAtMs.toLong())
    org.biwa.core.fb.FilterListInfo.addBytes(b, v.bytes.toLong())
    org.biwa.core.fb.FilterListInfo.addChanged(b, v.changed)
    return org.biwa.core.fb.FilterListInfo.endFilterListInfo(b)
}

internal fun decFilterListInfo(t: org.biwa.core.fb.FilterListInfo): FilterListInfo = FilterListInfo(
    key = t.key() ?: "",
    url = t.url(),
    title = t.title(),
    homepage = t.homepage(),
    expiresHours = if (t.hasExpiresHours()) t.expiresHours().toUInt() else null,
    lastModified = t.lastModified(),
    fetchedAtMs = t.fetchedAtMs().toULong(),
    bytes = t.bytes().toULong(),
    changed = t.changed(),
)

internal fun encRootFilterListInfo(v: FilterListInfo): ByteArray = finish { encFilterListInfo(it, v) }
internal fun decRootFilterListInfo(data: ByteArray): FilterListInfo = decFilterListInfo(org.biwa.core.fb.FilterListInfo.getRootAsFilterListInfo(ByteBuffer.wrap(data)))

internal fun encAdblockBuildReport(b: FlatBufferBuilder, v: AdblockBuildReport): Int {
    val oMissingKeys = org.biwa.core.fb.AdblockBuildReport.createMissingKeysVector(b, IntArray(v.missingKeys.size) { b.createString(v.missingKeys[it]) })
    org.biwa.core.fb.AdblockBuildReport.startAdblockBuildReport(b)
    org.biwa.core.fb.AdblockBuildReport.addUnchanged(b, v.unchanged)
    org.biwa.core.fb.AdblockBuildReport.addFromCache(b, v.fromCache)
    org.biwa.core.fb.AdblockBuildReport.addMissingKeys(b, oMissingKeys)
    org.biwa.core.fb.AdblockBuildReport.addListCount(b, v.listCount.toLong())
    org.biwa.core.fb.AdblockBuildReport.addElapsedMs(b, v.elapsedMs.toLong())
    return org.biwa.core.fb.AdblockBuildReport.endAdblockBuildReport(b)
}

internal fun decAdblockBuildReport(t: org.biwa.core.fb.AdblockBuildReport): AdblockBuildReport = AdblockBuildReport(
    unchanged = t.unchanged(),
    fromCache = t.fromCache(),
    missingKeys = List(t.missingKeysLength()) { t.missingKeys(it) ?: "" },
    listCount = t.listCount().toUInt(),
    elapsedMs = t.elapsedMs().toULong(),
)

internal fun encRootAdblockBuildReport(v: AdblockBuildReport): ByteArray = finish { encAdblockBuildReport(it, v) }
internal fun decRootAdblockBuildReport(data: ByteArray): AdblockBuildReport = decAdblockBuildReport(org.biwa.core.fb.AdblockBuildReport.getRootAsAdblockBuildReport(ByteBuffer.wrap(data)))

internal fun encConnectionCheck(b: FlatBufferBuilder, v: ConnectionCheck): Int {
    val oHttpVersion = b.createString(v.httpVersion)
    org.biwa.core.fb.ConnectionCheck.startConnectionCheck(b)
    org.biwa.core.fb.ConnectionCheck.addStatus(b, v.status.toInt())
    org.biwa.core.fb.ConnectionCheck.addHttpVersion(b, oHttpVersion)
    org.biwa.core.fb.ConnectionCheck.addBodyBytes(b, v.bodyBytes.toLong())
    org.biwa.core.fb.ConnectionCheck.addElapsedMs(b, v.elapsedMs.toLong())
    return org.biwa.core.fb.ConnectionCheck.endConnectionCheck(b)
}

internal fun decConnectionCheck(t: org.biwa.core.fb.ConnectionCheck): ConnectionCheck = ConnectionCheck(
    status = t.status().toUShort(),
    httpVersion = t.httpVersion() ?: "",
    bodyBytes = t.bodyBytes().toULong(),
    elapsedMs = t.elapsedMs().toULong(),
)

internal fun encRootConnectionCheck(v: ConnectionCheck): ByteArray = finish { encConnectionCheck(it, v) }
internal fun decRootConnectionCheck(data: ByteArray): ConnectionCheck = decConnectionCheck(org.biwa.core.fb.ConnectionCheck.getRootAsConnectionCheck(ByteBuffer.wrap(data)))

internal fun decListAiMcpTool(data: ByteArray): List<AiMcpTool> {
    val t = org.biwa.core.fb.AiMcpToolList.getRootAsAiMcpToolList(ByteBuffer.wrap(data))
    return List(t.itemsLength()) { decAiMcpTool(t.items(it)) }
}

internal fun decListCustomizeHistoryItem(data: ByteArray): List<CustomizeHistoryItem> {
    val t = org.biwa.core.fb.CustomizeHistoryItemList.getRootAsCustomizeHistoryItemList(ByteBuffer.wrap(data))
    return List(t.itemsLength()) { decCustomizeHistoryItem(t.items(it)) }
}

internal fun decListRagDocument(data: ByteArray): List<RagDocument> {
    val t = org.biwa.core.fb.RagDocumentList.getRootAsRagDocumentList(ByteBuffer.wrap(data))
    return List(t.itemsLength()) { decRagDocument(t.items(it)) }
}

internal fun decListSiteRuleInfo(data: ByteArray): List<SiteRuleInfo> {
    val t = org.biwa.core.fb.SiteRuleInfoList.getRootAsSiteRuleInfoList(ByteBuffer.wrap(data))
    return List(t.itemsLength()) { decSiteRuleInfo(t.items(it)) }
}

/** Rust の関数（JNI_OnLoad で登録）。直接は使わず BiwaRustCore を通す。 */
internal object CoreNative {
    init {
        // 読み込むと JNI_OnLoad がこのクラスの external fun をまとめて登録する
        System.loadLibrary("biwa_core")
    }

    @JvmStatic external fun create(dataDir: String, cacheDir: String): Long
    @JvmStatic external fun free(handle: Long)
    @JvmStatic external fun cancelCall(callId: Long)
    @JvmStatic external fun setUiLocale(owner: Any, handle: Long, language: String, messages: ByteArray)
    @JvmStatic external fun version(owner: Any, handle: Long): String
    @JvmStatic external fun dataDir(owner: Any, handle: Long): String
    @JvmStatic external fun cacheDir(owner: Any, handle: Long): String
    @JvmStatic external fun cancelTask(owner: Any, handle: Long, taskId: String): Boolean
    @JvmStatic external fun activeTaskCount(owner: Any, handle: Long): Int
    @JvmStatic external fun checkConnection(owner: Any, handle: Long, callId: Long, url: String): ByteArray
    @JvmStatic external fun runEchoStream(owner: Any, handle: Long, callId: Long, taskId: String, text: String, intervalMs: Int, sink: Any)
    @JvmStatic external fun adblockApplyConfig(owner: Any, handle: Long, callId: Long, listKeys: ByteArray, userRules: String): ByteArray
    @JvmStatic external fun adblockFetchList(owner: Any, handle: Long, callId: Long, key: String, url: String, force: Boolean): ByteArray
    @JvmStatic external fun adblockPutList(owner: Any, handle: Long, key: String, text: String): ByteArray
    @JvmStatic external fun adblockRemoveList(owner: Any, handle: Long, key: String)
    @JvmStatic external fun adblockLegacyRules(owner: Any, handle: Long, deny: ByteArray, allow: ByteArray): String
    @JvmStatic external fun checkNetworkRequest(owner: Any, handle: Long, input: ByteArray): ByteArray
    @JvmStatic external fun getCosmeticResources(owner: Any, handle: Long, url: String): ByteArray
    @JvmStatic external fun resolveDynamicSelectors(owner: Any, handle: Long, classes: ByteArray, ids: ByteArray, exceptions: ByteArray): ByteArray
    @JvmStatic external fun extractArticleMarkdown(owner: Any, handle: Long, callId: Long, rawHtml: String, baseUrl: String, maxChars: Long, offset: Long): ByteArray
    @JvmStatic external fun extractReaderView(owner: Any, handle: Long, callId: Long, rawHtml: String, baseUrl: String): ByteArray
    @JvmStatic external fun sanitizeDomForAgent(owner: Any, handle: Long, rawHtml: String): String
    @JvmStatic external fun ragIndexDocument(owner: Any, handle: Long, callId: Long, docId: String, url: String, title: String, markdown: String, embedding: ByteArray?): ByteArray
    @JvmStatic external fun ragIndexHtml(owner: Any, handle: Long, callId: Long, docId: String, url: String, rawHtml: String, fallbackTitle: String, embedding: ByteArray?): ByteArray
    @JvmStatic external fun hybridSearch(owner: Any, handle: Long, callId: Long, query: String, queryEmbedding: ByteArray?, embedding: ByteArray?, topK: Int, rrfK: Float): ByteArray
    @JvmStatic external fun ragEmbedMissing(owner: Any, handle: Long, callId: Long, embedding: ByteArray, limit: Int): Int
    @JvmStatic external fun ragDeleteDocument(owner: Any, handle: Long, callId: Long, docId: String): Boolean
    @JvmStatic external fun ragDocumentIds(owner: Any, handle: Long, callId: Long): ByteArray
    @JvmStatic external fun embeddingModelKey(owner: Any, handle: Long, embedding: ByteArray): String
    @JvmStatic external fun ragStats(owner: Any, handle: Long, callId: Long): ByteArray
    @JvmStatic external fun ragResetVectors(owner: Any, handle: Long, callId: Long)
    @JvmStatic external fun ragDocuments(owner: Any, handle: Long, callId: Long): ByteArray
    @JvmStatic external fun ragSynonymsText(owner: Any, handle: Long, callId: Long): String
    @JvmStatic external fun ragSetSynonymsText(owner: Any, handle: Long, callId: Long, text: String): ByteArray
    @JvmStatic external fun ragDefaultSynonymsText(owner: Any, handle: Long): String
    @JvmStatic external fun aiSummary(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun aiTakeNotices(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun aiConfigJson(owner: Any, handle: Long): String
    @JvmStatic external fun aiApplyPreset(owner: Any, handle: Long, presetId: String): ByteArray
    @JvmStatic external fun aiImportConfig(owner: Any, handle: Long, json: String): ByteArray
    @JvmStatic external fun aiExportConfig(owner: Any, handle: Long, includeProfiles: Boolean): String
    @JvmStatic external fun aiResetConfig(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun aiSetLlmProfile(owner: Any, handle: Long, profile: ByteArray): ByteArray
    @JvmStatic external fun aiSetDefaultLlmProfile(owner: Any, handle: Long, profileId: String): ByteArray
    @JvmStatic external fun aiSetMcpServer(owner: Any, handle: Long, server: ByteArray): ByteArray
    @JvmStatic external fun aiSetPresetActions(owner: Any, handle: Long, presetId: String, actionIds: ByteArray): ByteArray
    @JvmStatic external fun aiEndpointProblem(owner: Any, handle: Long, endpoint: String): String?
    @JvmStatic external fun aiRequiredSecretRefs(owner: Any, handle: Long, actionId: String): ByteArray
    @JvmStatic external fun aiActionInfo(owner: Any, handle: Long, actionId: String): ByteArray?
    @JvmStatic external fun aiClearGrants(owner: Any, handle: Long)
    @JvmStatic external fun resolveApproval(owner: Any, handle: Long, requestId: String, decision: Int): Boolean
    @JvmStatic external fun runActionStream(owner: Any, handle: Long, callId: Long, taskId: String, input: ByteArray, sink: Any): ByteArray
    @JvmStatic external fun runFollowupStream(owner: Any, handle: Long, callId: Long, taskId: String, parentTaskId: String, question: String, secrets: ByteArray, sink: Any): String
    @JvmStatic external fun aiTestLlmProfile(owner: Any, handle: Long, callId: Long, profileId: String, secrets: ByteArray): String
    @JvmStatic external fun aiListModels(owner: Any, handle: Long, callId: Long, provider: String, endpoint: String, apiKey: String?): ByteArray
    @JvmStatic external fun aiLlmSecretRefs(owner: Any, handle: Long, profileId: String): ByteArray
    @JvmStatic external fun agentStart(owner: Any, handle: Long, goal: String, startUrl: String): ByteArray
    @JvmStatic external fun agentStep(owner: Any, handle: Long, callId: Long, taskId: String, sessionId: String, snapshotJson: String, secrets: ByteArray, sink: Any): ByteArray
    @JvmStatic external fun agentReport(owner: Any, handle: Long, sessionId: String, ok: Boolean, result: String)
    @JvmStatic external fun agentEnd(owner: Any, handle: Long, sessionId: String): Boolean
    @JvmStatic external fun customizeSecretRefs(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun customizePropose(owner: Any, handle: Long, callId: Long, taskId: String, instruction: String, pageUrl: String, pageTitle: String, secrets: ByteArray, sink: Any): ByteArray
    @JvmStatic external fun customizePreviewText(owner: Any, handle: Long, raw: String): ByteArray
    @JvmStatic external fun customizePrompt(owner: Any, handle: Long, instruction: String, pageUrl: String, pageTitle: String): ByteArray
    @JvmStatic external fun customizeApply(owner: Any, handle: Long, proposalId: String): String
    @JvmStatic external fun customizeDiscard(owner: Any, handle: Long, proposalId: String): Boolean
    @JvmStatic external fun customizeUndo(owner: Any, handle: Long): String?
    @JvmStatic external fun customizeHistory(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun siteRules(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun siteRuleSetEnabled(owner: Any, handle: Long, id: String, enabled: Boolean): Boolean
    @JvmStatic external fun siteRuleRemove(owner: Any, handle: Long, id: String): Boolean
    @JvmStatic external fun siteInjection(owner: Any, handle: Long, url: String): ByteArray
    @JvmStatic external fun listMcpTools(owner: Any, handle: Long, callId: Long, serverId: String, secrets: ByteArray): ByteArray
}

/**
 * Rust コア（UniFFI の時と同じ名前・同じ形）。重い処理と通信は suspend fun（裏のスレッドで動き、取り消せる）。
 * 失敗は org.biwa.core.CoreException（UserFacing / Cancelled）。
 */
class BiwaRustCore private constructor(private val handle: Long) {
    constructor(dataDir: String, cacheDir: String) : this(CoreNative.create(dataDir, cacheDir))

    init {
        NativeCleaner.register(this, handle, CoreNative::free)
    }

    fun setUiLocale(language: String, messages: Map<String, String>) = CoreNative.setUiLocale(this, handle, language, encTextMap(messages))
    fun version(): String = CoreNative.version(this, handle)
    fun dataDir(): String = CoreNative.dataDir(this, handle)
    fun cacheDir(): String = CoreNative.cacheDir(this, handle)
    fun cancelTask(taskId: String): Boolean = CoreNative.cancelTask(this, handle, taskId)
    fun activeTaskCount(): UInt = CoreNative.activeTaskCount(this, handle).toUInt()
    suspend fun checkConnection(url: String): ConnectionCheck = coreCall { id -> decRootConnectionCheck(CoreNative.checkConnection(this, handle, id, url)) }
    suspend fun runEchoStream(taskId: String, text: String, intervalMs: UInt, sink: StreamEventSink) = coreCall { id -> CoreNative.runEchoStream(this, handle, id, taskId, text, intervalMs.toInt(), sink) }
    suspend fun adblockApplyConfig(listKeys: List<String>, userRules: String): AdblockBuildReport = coreCall { id -> decRootAdblockBuildReport(CoreNative.adblockApplyConfig(this, handle, id, encStringList(listKeys), userRules)) }
    suspend fun adblockFetchList(key: String, url: String, force: Boolean): FilterListInfo = coreCall { id -> decRootFilterListInfo(CoreNative.adblockFetchList(this, handle, id, key, url, force)) }
    fun adblockPutList(key: String, text: String): FilterListInfo = decRootFilterListInfo(CoreNative.adblockPutList(this, handle, key, text))
    fun adblockRemoveList(key: String) = CoreNative.adblockRemoveList(this, handle, key)
    fun adblockLegacyRules(deny: List<String>, allow: List<String>): String = CoreNative.adblockLegacyRules(this, handle, encStringList(deny), encStringList(allow))
    fun checkNetworkRequest(input: NetworkCheckInput): NetworkCheckDecision = decRootNetworkCheckDecision(CoreNative.checkNetworkRequest(this, handle, encRootNetworkCheckInput(input)))
    fun getCosmeticResources(url: String): CosmeticInjection = decRootCosmeticInjection(CoreNative.getCosmeticResources(this, handle, url))
    fun resolveDynamicSelectors(classes: List<String>, ids: List<String>, exceptions: List<String>): List<String> = decStringList(CoreNative.resolveDynamicSelectors(this, handle, encStringList(classes), encStringList(ids), encStringList(exceptions)))
    suspend fun extractArticleMarkdown(rawHtml: String, baseUrl: String, maxChars: ULong, offset: ULong): ExtractedArticle = coreCall { id -> decRootExtractedArticle(CoreNative.extractArticleMarkdown(this, handle, id, rawHtml, baseUrl, maxChars.toLong(), offset.toLong())) }
    suspend fun extractReaderView(rawHtml: String, baseUrl: String): ReaderView = coreCall { id -> decRootReaderView(CoreNative.extractReaderView(this, handle, id, rawHtml, baseUrl)) }
    fun sanitizeDomForAgent(rawHtml: String): String = CoreNative.sanitizeDomForAgent(this, handle, rawHtml)
    suspend fun ragIndexDocument(docId: String, url: String, title: String, markdown: String, embedding: EmbeddingSettings?): RagIndexReport = coreCall { id -> decRootRagIndexReport(CoreNative.ragIndexDocument(this, handle, id, docId, url, title, markdown, embedding?.let(::encRootEmbeddingSettings))) }
    suspend fun ragIndexHtml(docId: String, url: String, rawHtml: String, fallbackTitle: String, embedding: EmbeddingSettings?): RagIndexReport = coreCall { id -> decRootRagIndexReport(CoreNative.ragIndexHtml(this, handle, id, docId, url, rawHtml, fallbackTitle, embedding?.let(::encRootEmbeddingSettings))) }
    suspend fun hybridSearch(query: String, queryEmbedding: List<Float>?, embedding: EmbeddingSettings?, topK: UInt, rrfK: Float): RagSearchResult = coreCall { id -> decRootRagSearchResult(CoreNative.hybridSearch(this, handle, id, query, queryEmbedding?.let(::encFloatList), embedding?.let(::encRootEmbeddingSettings), topK.toInt(), rrfK)) }
    suspend fun ragEmbedMissing(embedding: EmbeddingSettings, limit: UInt): UInt = coreCall { id -> CoreNative.ragEmbedMissing(this, handle, id, encRootEmbeddingSettings(embedding), limit.toInt()).toUInt() }
    suspend fun ragDeleteDocument(docId: String): Boolean = coreCall { id -> CoreNative.ragDeleteDocument(this, handle, id, docId) }
    suspend fun ragDocumentIds(): List<String> = coreCall { id -> decStringList(CoreNative.ragDocumentIds(this, handle, id)) }
    fun embeddingModelKey(embedding: EmbeddingSettings): String = CoreNative.embeddingModelKey(this, handle, encRootEmbeddingSettings(embedding))
    suspend fun ragStats(): RagStats = coreCall { id -> decRootRagStats(CoreNative.ragStats(this, handle, id)) }
    suspend fun ragResetVectors() = coreCall { id -> CoreNative.ragResetVectors(this, handle, id) }
    suspend fun ragDocuments(): List<RagDocument> = coreCall { id -> decListRagDocument(CoreNative.ragDocuments(this, handle, id)) }
    suspend fun ragSynonymsText(): String = coreCall { id -> CoreNative.ragSynonymsText(this, handle, id) }
    suspend fun ragSetSynonymsText(text: String): SynonymsReport = coreCall { id -> decRootSynonymsReport(CoreNative.ragSetSynonymsText(this, handle, id, text)) }
    fun ragDefaultSynonymsText(): String = CoreNative.ragDefaultSynonymsText(this, handle)
    fun aiSummary(): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiSummary(this, handle))
    fun aiTakeNotices(): List<String> = decStringList(CoreNative.aiTakeNotices(this, handle))
    fun aiConfigJson(): String = CoreNative.aiConfigJson(this, handle)
    fun aiApplyPreset(presetId: String): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiApplyPreset(this, handle, presetId))
    fun aiImportConfig(json: String): AiImportReport = decRootAiImportReport(CoreNative.aiImportConfig(this, handle, json))
    fun aiExportConfig(includeProfiles: Boolean): String = CoreNative.aiExportConfig(this, handle, includeProfiles)
    fun aiResetConfig(): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiResetConfig(this, handle))
    fun aiSetLlmProfile(profile: AiLlmProfile): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiSetLlmProfile(this, handle, encRootAiLlmProfile(profile)))
    fun aiSetDefaultLlmProfile(profileId: String): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiSetDefaultLlmProfile(this, handle, profileId))
    fun aiSetMcpServer(server: AiMcpServer): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiSetMcpServer(this, handle, encRootAiMcpServer(server)))
    fun aiSetPresetActions(presetId: String, actionIds: List<String>): AiConfigSummary = decRootAiConfigSummary(CoreNative.aiSetPresetActions(this, handle, presetId, encStringList(actionIds)))
    fun aiEndpointProblem(endpoint: String): String? = CoreNative.aiEndpointProblem(this, handle, endpoint)
    fun aiRequiredSecretRefs(actionId: String): List<String> = decStringList(CoreNative.aiRequiredSecretRefs(this, handle, actionId))
    fun aiActionInfo(actionId: String): AiActionInfo? = CoreNative.aiActionInfo(this, handle, actionId)?.let(::decRootAiActionInfo)
    fun aiClearGrants() = CoreNative.aiClearGrants(this, handle)
    fun resolveApproval(requestId: String, decision: AiApprovalDecision): Boolean = CoreNative.resolveApproval(this, handle, requestId, decision.ordinal)
    suspend fun runActionStream(taskId: String, input: AiRunInput, sink: StreamEventSink): AiRunResult = coreCall { id -> decRootAiRunResult(CoreNative.runActionStream(this, handle, id, taskId, encRootAiRunInput(input), sink)) }
    suspend fun runFollowupStream(taskId: String, parentTaskId: String, question: String, secrets: Map<String, String>, sink: StreamEventSink): String = coreCall { id -> CoreNative.runFollowupStream(this, handle, id, taskId, parentTaskId, question, encTextMap(secrets), sink) }
    suspend fun aiTestLlmProfile(profileId: String, secrets: Map<String, String>): String = coreCall { id -> CoreNative.aiTestLlmProfile(this, handle, id, profileId, encTextMap(secrets)) }
    suspend fun aiListModels(provider: String, endpoint: String, apiKey: String?): List<String> = coreCall { id -> decStringList(CoreNative.aiListModels(this, handle, id, provider, endpoint, apiKey)) }
    fun aiLlmSecretRefs(profileId: String): List<String> = decStringList(CoreNative.aiLlmSecretRefs(this, handle, profileId))
    fun agentStart(goal: String, startUrl: String): AgentSessionInfo = decRootAgentSessionInfo(CoreNative.agentStart(this, handle, goal, startUrl))
    suspend fun agentStep(taskId: String, sessionId: String, snapshotJson: String, secrets: Map<String, String>, sink: StreamEventSink): AgentStepResult = coreCall { id -> decRootAgentStepResult(CoreNative.agentStep(this, handle, id, taskId, sessionId, snapshotJson, encTextMap(secrets), sink)) }
    fun agentReport(sessionId: String, ok: Boolean, result: String) = CoreNative.agentReport(this, handle, sessionId, ok, result)
    fun agentEnd(sessionId: String): Boolean = CoreNative.agentEnd(this, handle, sessionId)
    fun customizeSecretRefs(): List<String> = decStringList(CoreNative.customizeSecretRefs(this, handle))
    suspend fun customizePropose(taskId: String, instruction: String, pageUrl: String, pageTitle: String, secrets: Map<String, String>, sink: StreamEventSink): CustomizePreview = coreCall { id -> decRootCustomizePreview(CoreNative.customizePropose(this, handle, id, taskId, instruction, pageUrl, pageTitle, encTextMap(secrets), sink)) }
    fun customizePreviewText(raw: String): CustomizePreview = decRootCustomizePreview(CoreNative.customizePreviewText(this, handle, raw))
    fun customizePrompt(instruction: String, pageUrl: String, pageTitle: String): CustomizePromptText = decRootCustomizePromptText(CoreNative.customizePrompt(this, handle, instruction, pageUrl, pageTitle))
    fun customizeApply(proposalId: String): String = CoreNative.customizeApply(this, handle, proposalId)
    fun customizeDiscard(proposalId: String): Boolean = CoreNative.customizeDiscard(this, handle, proposalId)
    fun customizeUndo(): String? = CoreNative.customizeUndo(this, handle)
    fun customizeHistory(): List<CustomizeHistoryItem> = decListCustomizeHistoryItem(CoreNative.customizeHistory(this, handle))
    fun siteRules(): List<SiteRuleInfo> = decListSiteRuleInfo(CoreNative.siteRules(this, handle))
    fun siteRuleSetEnabled(id: String, enabled: Boolean): Boolean = CoreNative.siteRuleSetEnabled(this, handle, id, enabled)
    fun siteRuleRemove(id: String): Boolean = CoreNative.siteRuleRemove(this, handle, id)
    fun siteInjection(url: String): SiteInjectionJs = decRootSiteInjectionJs(CoreNative.siteInjection(this, handle, url))
    suspend fun listMcpTools(serverId: String, secrets: Map<String, String>): List<AiMcpTool> = coreCall { id -> decListAiMcpTool(CoreNative.listMcpTools(this, handle, id, serverId, encTextMap(secrets))) }
}

