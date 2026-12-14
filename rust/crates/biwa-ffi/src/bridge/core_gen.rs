// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0


//! devtools/codegen/gen_core_bridge.py が作る（手で直さない）。BiwaRustCore の JNI の関数と、受け渡しの型の FlatBuffers 変換。
//! 手書きの部分（呼び出しの取り消し・コールバック・作る/捨てる）は core.rs。

use flatbuffers::{FlatBufferBuilder, WIPOffset};
use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jfloat, jint, jlong};
use jni::{Env, NativeMethod};

use super::core_rt::{JavaSink, dec_floats, dec_map, missing, root, run_call};
use super::fail::{Fail, Res, ThrowCore};
use super::fb;
use super::handle::borrow;
use super::text::{bytes, new_bytes, new_opt_string, opt_string, read_string_list, string, string_list};
use crate::BiwaRustCore;

macro_rules! core_method {
    ($($tt:tt)*) => {
        ::jni::native_method! { error_policy = ThrowCore, $($tt)* }
    };
}

// ---- 共通の小さな変換 ----

pub(super) fn enc_strs<'b>(b: &mut FlatBufferBuilder<'b>, v: &[String]) -> WIPOffset<flatbuffers::Vector<'b, flatbuffers::ForwardsUOffset<&'b str>>> {
    let o: Vec<_> = v.iter().map(|s| b.create_string(s)).collect();
    b.create_vector(&o)
}

pub(super) fn enc_grid_rows<'b>(b: &mut FlatBufferBuilder<'b>, v: &[Vec<String>]) -> WIPOffset<flatbuffers::Vector<'b, flatbuffers::ForwardsUOffset<fb::StringList<'b>>>> {
    let o: Vec<_> = v.iter().map(|row| { let items = enc_strs(b, row); fb::StringList::create(b, &fb::StringListArgs { items: Some(items) }) }).collect();
    b.create_vector(&o)
}

pub(super) fn dec_grid_rows<'a>(v: flatbuffers::Vector<'a, flatbuffers::ForwardsUOffset<fb::StringList<'a>>>) -> Vec<Vec<String>> {
    v.iter().map(|r| r.items().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default()).collect()
}

pub(super) fn enc_pairs<'b, 'm>(b: &mut FlatBufferBuilder<'b>, m: impl IntoIterator<Item = (&'m String, &'m String)>) -> WIPOffset<flatbuffers::Vector<'b, flatbuffers::ForwardsUOffset<fb::TextPair<'b>>>> {
    let o: Vec<_> = m.into_iter().map(|(k, v)| { let name = b.create_string(k); let value = b.create_string(v); fb::TextPair::create(b, &fb::TextPairArgs { name: Some(name), value: Some(value) }) }).collect();
    b.create_vector(&o)
}

pub(super) fn dec_pairs<'a, C: FromIterator<(String, String)>>(v: flatbuffers::Vector<'a, flatbuffers::ForwardsUOffset<fb::TextPair<'a>>>) -> C {
    v.iter().map(|p| (p.name().unwrap_or_default().to_owned(), p.value().unwrap_or_default().to_owned())).collect()
}

pub(super) fn dec_AiApprovalDecision(n: jint) -> Res<crate::ai::AiApprovalDecision> {
    Ok(match n {
        0 => crate::ai::AiApprovalDecision::Allow,
        1 => crate::ai::AiApprovalDecision::AllowOnce,
        2 => crate::ai::AiApprovalDecision::Cancel,
        _ => return Err(Fail::State(format!("bad AiApprovalDecision: {n}"))),
    })
}

// ---- 受け渡しの型 ----

pub(super) fn enc_AiActionInfo<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiActionInfo) -> WIPOffset<fb::AiActionInfo<'b>> {
    let f_id = b.create_string(&v.id);
    let f_label = b.create_string(&v.label);
    let f_icon = b.create_string(&v.icon);
    let f_kind = b.create_string(&v.kind);
    let f_output_mode = b.create_string(&v.output_mode);
    let f_initial_state = v.initial_state.as_deref().map(|s| b.create_string(s));
    let f_success_text = v.success_text.as_deref().map(|s| b.create_string(s));
    fb::AiActionInfo::create(b, &fb::AiActionInfoArgs {
        id: Some(f_id),
        label: Some(f_label),
        icon: Some(f_icon),
        kind: Some(f_kind),
        output_mode: Some(f_output_mode),
        initial_state: f_initial_state,
        allow_followup: v.allow_followup,
        success_text: f_success_text,
        requires_selection: v.requires_selection,
        uses_selection: v.uses_selection,
        uses_page: v.uses_page,
        tabs_max: v.tabs_max,
        uses_local_rag: v.uses_local_rag,
        confirms: v.confirms,
        enabled: v.enabled,
        ready: v.ready,
    })
}

pub(super) fn dec_AiActionInfo(t: fb::AiActionInfo<'_>) -> Res<crate::ai::AiActionInfo> {
    Ok(crate::ai::AiActionInfo {
        id: t.id().unwrap_or_default().to_owned(),
        label: t.label().unwrap_or_default().to_owned(),
        icon: t.icon().unwrap_or_default().to_owned(),
        kind: t.kind().unwrap_or_default().to_owned(),
        output_mode: t.output_mode().unwrap_or_default().to_owned(),
        initial_state: t.initial_state().map(str::to_owned),
        allow_followup: t.allow_followup(),
        success_text: t.success_text().map(str::to_owned),
        requires_selection: t.requires_selection(),
        uses_selection: t.uses_selection(),
        uses_page: t.uses_page(),
        tabs_max: t.tabs_max(),
        uses_local_rag: t.uses_local_rag(),
        confirms: t.confirms(),
        enabled: t.enabled(),
        ready: t.ready(),
    })
}

pub(super) fn enc_AiPresetInfo<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiPresetInfo) -> WIPOffset<fb::AiPresetInfo<'b>> {
    let f_id = b.create_string(&v.id);
    let f_name = b.create_string(&v.name);
    let f_description = b.create_string(&v.description);
    let f_ui_mode = b.create_string(&v.ui_mode);
    let f_enabled_action_ids = enc_strs(b, &v.enabled_action_ids);
    fb::AiPresetInfo::create(b, &fb::AiPresetInfoArgs {
        id: Some(f_id),
        name: Some(f_name),
        description: Some(f_description),
        ui_mode: Some(f_ui_mode),
        enabled_action_ids: Some(f_enabled_action_ids),
        gesture_sensitivity: v.gesture_sensitivity,
        quick_control: v.quick_control.unwrap_or_default(),
        has_quick_control: v.quick_control.is_some(),
        flick: v.flick.unwrap_or_default(),
        has_flick: v.flick.is_some(),
        multi_finger_gesture: v.multi_finger_gesture.unwrap_or_default(),
        has_multi_finger_gesture: v.multi_finger_gesture.is_some(),
        toolbar_bottom: v.toolbar_bottom.unwrap_or_default(),
        has_toolbar_bottom: v.toolbar_bottom.is_some(),
    })
}

pub(super) fn dec_AiPresetInfo(t: fb::AiPresetInfo<'_>) -> Res<crate::ai::AiPresetInfo> {
    Ok(crate::ai::AiPresetInfo {
        id: t.id().unwrap_or_default().to_owned(),
        name: t.name().unwrap_or_default().to_owned(),
        description: t.description().unwrap_or_default().to_owned(),
        ui_mode: t.ui_mode().unwrap_or_default().to_owned(),
        enabled_action_ids: t.enabled_action_ids().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        gesture_sensitivity: t.gesture_sensitivity(),
        quick_control: if t.has_quick_control() { Some(t.quick_control()) } else { None },
        flick: if t.has_flick() { Some(t.flick()) } else { None },
        multi_finger_gesture: if t.has_multi_finger_gesture() { Some(t.multi_finger_gesture()) } else { None },
        toolbar_bottom: if t.has_toolbar_bottom() { Some(t.toolbar_bottom()) } else { None },
    })
}

pub(super) fn enc_AiLlmProfile<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiLlmProfile) -> WIPOffset<fb::AiLlmProfile<'b>> {
    let f_id = b.create_string(&v.id);
    let f_name = v.name.as_deref().map(|s| b.create_string(s));
    let f_provider = b.create_string(&v.provider);
    let f_endpoint = b.create_string(&v.endpoint);
    let f_model = b.create_string(&v.model);
    let f_secret_ref = v.secret_ref.as_deref().map(|s| b.create_string(s));
    let f_fallback_profile_id = v.fallback_profile_id.as_deref().map(|s| b.create_string(s));
    fb::AiLlmProfile::create(b, &fb::AiLlmProfileArgs {
        id: Some(f_id),
        name: f_name,
        provider: Some(f_provider),
        endpoint: Some(f_endpoint),
        model: Some(f_model),
        secret_ref: f_secret_ref,
        fallback_profile_id: f_fallback_profile_id,
        timeout_ms: v.timeout_ms,
        configured: v.configured,
    })
}

pub(super) fn dec_AiLlmProfile(t: fb::AiLlmProfile<'_>) -> Res<crate::ai::AiLlmProfile> {
    Ok(crate::ai::AiLlmProfile {
        id: t.id().unwrap_or_default().to_owned(),
        name: t.name().map(str::to_owned),
        provider: t.provider().unwrap_or_default().to_owned(),
        endpoint: t.endpoint().unwrap_or_default().to_owned(),
        model: t.model().unwrap_or_default().to_owned(),
        secret_ref: t.secret_ref().map(str::to_owned),
        fallback_profile_id: t.fallback_profile_id().map(str::to_owned),
        timeout_ms: t.timeout_ms(),
        configured: t.configured(),
    })
}

pub(super) fn enc_AiMcpServer<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiMcpServer) -> WIPOffset<fb::AiMcpServer<'b>> {
    let f_id = b.create_string(&v.id);
    let f_name = v.name.as_deref().map(|s| b.create_string(s));
    let f_endpoint = b.create_string(&v.endpoint);
    let f_secret_ref = v.secret_ref.as_deref().map(|s| b.create_string(s));
    let f_allowed_tools = enc_strs(b, &v.allowed_tools);
    fb::AiMcpServer::create(b, &fb::AiMcpServerArgs {
        id: Some(f_id),
        name: f_name,
        endpoint: Some(f_endpoint),
        secret_ref: f_secret_ref,
        allowed_tools: Some(f_allowed_tools),
        timeout_ms: v.timeout_ms,
        configured: v.configured,
    })
}

pub(super) fn dec_AiMcpServer(t: fb::AiMcpServer<'_>) -> Res<crate::ai::AiMcpServer> {
    Ok(crate::ai::AiMcpServer {
        id: t.id().unwrap_or_default().to_owned(),
        name: t.name().map(str::to_owned),
        endpoint: t.endpoint().unwrap_or_default().to_owned(),
        secret_ref: t.secret_ref().map(str::to_owned),
        allowed_tools: t.allowed_tools().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        timeout_ms: t.timeout_ms(),
        configured: t.configured(),
    })
}

pub(super) fn enc_AiTriggerLayout<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiTriggerLayout) -> WIPOffset<fb::AiTriggerLayout<'b>> {
    let f_qc_columns = enc_grid_rows(b, &v.qc_columns);
    let f_button_tap = v.button_tap.as_deref().map(|s| b.create_string(s));
    let f_button_long_press = v.button_long_press.as_deref().map(|s| b.create_string(s));
    let f_button_swipes = enc_pairs(b, &v.button_swipes);
    fb::AiTriggerLayout::create(b, &fb::AiTriggerLayoutArgs {
        qc_columns: Some(f_qc_columns),
        button_tap: f_button_tap,
        button_long_press: f_button_long_press,
        button_swipes: Some(f_button_swipes),
    })
}

pub(super) fn dec_AiTriggerLayout(t: fb::AiTriggerLayout<'_>) -> Res<crate::ai::AiTriggerLayout> {
    Ok(crate::ai::AiTriggerLayout {
        qc_columns: t.qc_columns().map(dec_grid_rows).unwrap_or_default(),
        button_tap: t.button_tap().map(str::to_owned),
        button_long_press: t.button_long_press().map(str::to_owned),
        button_swipes: t.button_swipes().map(dec_pairs).unwrap_or_default(),
    })
}

pub(super) fn enc_AiConfigSummary<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiConfigSummary) -> WIPOffset<fb::AiConfigSummary<'b>> {
    let f_active_preset_id = b.create_string(&v.active_preset_id);
    let f_default_llm_profile_id = v.default_llm_profile_id.as_deref().map(|s| b.create_string(s));
    let f_presets = { let o: Vec<_> = v.presets.iter().map(|x| enc_AiPresetInfo(b, x)).collect(); b.create_vector(&o) };
    let f_actions = { let o: Vec<_> = v.actions.iter().map(|x| enc_AiActionInfo(b, x)).collect(); b.create_vector(&o) };
    let f_llm_profiles = { let o: Vec<_> = v.llm_profiles.iter().map(|x| enc_AiLlmProfile(b, x)).collect(); b.create_vector(&o) };
    let f_mcp_servers = { let o: Vec<_> = v.mcp_servers.iter().map(|x| enc_AiMcpServer(b, x)).collect(); b.create_vector(&o) };
    let f_triggers = enc_AiTriggerLayout(b, &v.triggers);
    fb::AiConfigSummary::create(b, &fb::AiConfigSummaryArgs {
        active_preset_id: Some(f_active_preset_id),
        default_llm_profile_id: f_default_llm_profile_id,
        presets: Some(f_presets),
        actions: Some(f_actions),
        llm_profiles: Some(f_llm_profiles),
        mcp_servers: Some(f_mcp_servers),
        triggers: Some(f_triggers),
        grant_count: v.grant_count,
    })
}

pub(super) fn dec_AiConfigSummary(t: fb::AiConfigSummary<'_>) -> Res<crate::ai::AiConfigSummary> {
    Ok(crate::ai::AiConfigSummary {
        active_preset_id: t.active_preset_id().unwrap_or_default().to_owned(),
        default_llm_profile_id: t.default_llm_profile_id().map(str::to_owned),
        presets: t.presets().map(|x| x.iter().map(dec_AiPresetInfo).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
        actions: t.actions().map(|x| x.iter().map(dec_AiActionInfo).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
        llm_profiles: t.llm_profiles().map(|x| x.iter().map(dec_AiLlmProfile).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
        mcp_servers: t.mcp_servers().map(|x| x.iter().map(dec_AiMcpServer).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
        triggers: dec_AiTriggerLayout(t.triggers().ok_or_else(|| missing("AiConfigSummary.triggers"))?)?,
        grant_count: t.grant_count(),
    })
}

pub(super) fn enc_AiImportReport<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiImportReport) -> WIPOffset<fb::AiImportReport<'b>> {
    let f_warnings = enc_strs(b, &v.warnings);
    let f_secret_refs = enc_strs(b, &v.secret_refs);
    let f_summary = enc_AiConfigSummary(b, &v.summary);
    fb::AiImportReport::create(b, &fb::AiImportReportArgs {
        added: v.added,
        replaced: v.replaced,
        skipped: v.skipped,
        warnings: Some(f_warnings),
        secret_refs: Some(f_secret_refs),
        summary: Some(f_summary),
    })
}

pub(super) fn dec_AiImportReport(t: fb::AiImportReport<'_>) -> Res<crate::ai::AiImportReport> {
    Ok(crate::ai::AiImportReport {
        added: t.added(),
        replaced: t.replaced(),
        skipped: t.skipped(),
        warnings: t.warnings().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        secret_refs: t.secret_refs().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        summary: dec_AiConfigSummary(t.summary().ok_or_else(|| missing("AiImportReport.summary"))?)?,
    })
}

pub(super) fn enc_AiTabInput<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiTabInput) -> WIPOffset<fb::AiTabInput<'b>> {
    let f_title = b.create_string(&v.title);
    let f_url = b.create_string(&v.url);
    let f_markdown = b.create_string(&v.markdown);
    fb::AiTabInput::create(b, &fb::AiTabInputArgs {
        title: Some(f_title),
        url: Some(f_url),
        markdown: Some(f_markdown),
    })
}

pub(super) fn dec_AiTabInput(t: fb::AiTabInput<'_>) -> Res<crate::ai::AiTabInput> {
    Ok(crate::ai::AiTabInput {
        title: t.title().unwrap_or_default().to_owned(),
        url: t.url().unwrap_or_default().to_owned(),
        markdown: t.markdown().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_AiRunInput<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiRunInput) -> WIPOffset<fb::AiRunInput<'b>> {
    let f_action_id = b.create_string(&v.action_id);
    let f_page_url = b.create_string(&v.page_url);
    let f_page_title = b.create_string(&v.page_title);
    let f_selection = v.selection.as_deref().map(|s| b.create_string(s));
    let f_page_markdown = b.create_string(&v.page_markdown);
    let f_tabs = { let o: Vec<_> = v.tabs.iter().map(|x| enc_AiTabInput(b, x)).collect(); b.create_vector(&o) };
    let f_secrets = enc_pairs(b, &v.secrets);
    let f_embedding = v.embedding.as_ref().map(|x| enc_EmbeddingSettings(b, x));
    fb::AiRunInput::create(b, &fb::AiRunInputArgs {
        action_id: Some(f_action_id),
        page_url: Some(f_page_url),
        page_title: Some(f_page_title),
        selection: f_selection,
        page_markdown: Some(f_page_markdown),
        tabs: Some(f_tabs),
        secrets: Some(f_secrets),
        embedding: f_embedding,
    })
}

pub(super) fn dec_AiRunInput(t: fb::AiRunInput<'_>) -> Res<crate::ai::AiRunInput> {
    Ok(crate::ai::AiRunInput {
        action_id: t.action_id().unwrap_or_default().to_owned(),
        page_url: t.page_url().unwrap_or_default().to_owned(),
        page_title: t.page_title().unwrap_or_default().to_owned(),
        selection: t.selection().map(str::to_owned),
        page_markdown: t.page_markdown().unwrap_or_default().to_owned(),
        tabs: t.tabs().map(|x| x.iter().map(dec_AiTabInput).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
        secrets: t.secrets().map(dec_pairs).unwrap_or_default(),
        embedding: t.embedding().map(dec_EmbeddingSettings).transpose()?,
    })
}

pub(super) fn enc_AiRunResult<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiRunResult) -> WIPOffset<fb::AiRunResult<'b>> {
    let f_text = b.create_string(&v.text);
    let f_output_mode = b.create_string(&v.output_mode);
    let f_success_text = v.success_text.as_deref().map(|s| b.create_string(s));
    fb::AiRunResult::create(b, &fb::AiRunResultArgs {
        text: Some(f_text),
        output_mode: Some(f_output_mode),
        success_text: f_success_text,
        followup_ready: v.followup_ready,
    })
}

pub(super) fn dec_AiRunResult(t: fb::AiRunResult<'_>) -> Res<crate::ai::AiRunResult> {
    Ok(crate::ai::AiRunResult {
        text: t.text().unwrap_or_default().to_owned(),
        output_mode: t.output_mode().unwrap_or_default().to_owned(),
        success_text: t.success_text().map(str::to_owned),
        followup_ready: t.followup_ready(),
    })
}

pub(super) fn enc_AiApprovalRequest<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiApprovalRequest) -> WIPOffset<fb::AiApprovalRequest<'b>> {
    let f_request_id = b.create_string(&v.request_id);
    let f_action_id = b.create_string(&v.action_id);
    let f_title = b.create_string(&v.title);
    let f_message = b.create_string(&v.message);
    let f_target = b.create_string(&v.target);
    let f_details = b.create_string(&v.details);
    let f_risk = b.create_string(&v.risk);
    fb::AiApprovalRequest::create(b, &fb::AiApprovalRequestArgs {
        request_id: Some(f_request_id),
        action_id: Some(f_action_id),
        title: Some(f_title),
        message: Some(f_message),
        target: Some(f_target),
        details: Some(f_details),
        risk: Some(f_risk),
    })
}

pub(super) fn dec_AiApprovalRequest(t: fb::AiApprovalRequest<'_>) -> Res<crate::ai::AiApprovalRequest> {
    Ok(crate::ai::AiApprovalRequest {
        request_id: t.request_id().unwrap_or_default().to_owned(),
        action_id: t.action_id().unwrap_or_default().to_owned(),
        title: t.title().unwrap_or_default().to_owned(),
        message: t.message().unwrap_or_default().to_owned(),
        target: t.target().unwrap_or_default().to_owned(),
        details: t.details().unwrap_or_default().to_owned(),
        risk: t.risk().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_AgentSessionInfo<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AgentSessionInfo) -> WIPOffset<fb::AgentSessionInfo<'b>> {
    let f_session_id = b.create_string(&v.session_id);
    let f_origin = b.create_string(&v.origin);
    let f_secret_refs = enc_strs(b, &v.secret_refs);
    fb::AgentSessionInfo::create(b, &fb::AgentSessionInfoArgs {
        session_id: Some(f_session_id),
        origin: Some(f_origin),
        max_steps: v.max_steps,
        sample: v.sample,
        secret_refs: Some(f_secret_refs),
    })
}

pub(super) fn dec_AgentSessionInfo(t: fb::AgentSessionInfo<'_>) -> Res<crate::ai::AgentSessionInfo> {
    Ok(crate::ai::AgentSessionInfo {
        session_id: t.session_id().unwrap_or_default().to_owned(),
        origin: t.origin().unwrap_or_default().to_owned(),
        max_steps: t.max_steps(),
        sample: t.sample(),
        secret_refs: t.secret_refs().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
    })
}

pub(super) fn enc_AgentStepResult<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AgentStepResult) -> WIPOffset<fb::AgentStepResult<'b>> {
    let f_status = b.create_string(&v.status);
    let f_kind = b.create_string(&v.kind);
    let f_text = v.text.as_deref().map(|s| b.create_string(s));
    let f_url = v.url.as_deref().map(|s| b.create_string(s));
    let f_tool_name = v.tool_name.as_deref().map(|s| b.create_string(s));
    let f_tool_args_json = v.tool_args_json.as_deref().map(|s| b.create_string(s));
    let f_thought = b.create_string(&v.thought);
    let f_description = b.create_string(&v.description);
    let f_message = b.create_string(&v.message);
    let f_approved_risk = v.approved_risk.as_deref().map(|s| b.create_string(s));
    fb::AgentStepResult::create(b, &fb::AgentStepResultArgs {
        step_index: v.step_index,
        max_steps: v.max_steps,
        status: Some(f_status),
        kind: Some(f_kind),
        element_id: v.element_id.unwrap_or_default(),
        has_element_id: v.element_id.is_some(),
        text: f_text,
        enter: v.enter,
        scroll_down: v.scroll_down,
        url: f_url,
        tool_name: f_tool_name,
        tool_args_json: f_tool_args_json,
        thought: Some(f_thought),
        description: Some(f_description),
        message: Some(f_message),
        approved_risk: f_approved_risk,
    })
}

pub(super) fn dec_AgentStepResult(t: fb::AgentStepResult<'_>) -> Res<crate::ai::AgentStepResult> {
    Ok(crate::ai::AgentStepResult {
        step_index: t.step_index(),
        max_steps: t.max_steps(),
        status: t.status().unwrap_or_default().to_owned(),
        kind: t.kind().unwrap_or_default().to_owned(),
        element_id: if t.has_element_id() { Some(t.element_id()) } else { None },
        text: t.text().map(str::to_owned),
        enter: t.enter(),
        scroll_down: t.scroll_down(),
        url: t.url().map(str::to_owned),
        tool_name: t.tool_name().map(str::to_owned),
        tool_args_json: t.tool_args_json().map(str::to_owned),
        thought: t.thought().unwrap_or_default().to_owned(),
        description: t.description().unwrap_or_default().to_owned(),
        message: t.message().unwrap_or_default().to_owned(),
        approved_risk: t.approved_risk().map(str::to_owned),
    })
}

pub(super) fn enc_AiMcpTool<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::AiMcpTool) -> WIPOffset<fb::AiMcpTool<'b>> {
    let f_name = b.create_string(&v.name);
    let f_title = b.create_string(&v.title);
    let f_description = b.create_string(&v.description);
    fb::AiMcpTool::create(b, &fb::AiMcpToolArgs {
        name: Some(f_name),
        title: Some(f_title),
        description: Some(f_description),
        read_only: v.read_only,
        allowed: v.allowed,
    })
}

pub(super) fn dec_AiMcpTool(t: fb::AiMcpTool<'_>) -> Res<crate::ai::AiMcpTool> {
    Ok(crate::ai::AiMcpTool {
        name: t.name().unwrap_or_default().to_owned(),
        title: t.title().unwrap_or_default().to_owned(),
        description: t.description().unwrap_or_default().to_owned(),
        read_only: t.read_only(),
        allowed: t.allowed(),
    })
}

pub(super) fn enc_CustomizeCode<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::CustomizeCode) -> WIPOffset<fb::CustomizeCode<'b>> {
    let f_title = b.create_string(&v.title);
    let f_language = b.create_string(&v.language);
    let f_code = b.create_string(&v.code);
    fb::CustomizeCode::create(b, &fb::CustomizeCodeArgs {
        title: Some(f_title),
        language: Some(f_language),
        code: Some(f_code),
    })
}

pub(super) fn dec_CustomizeCode(t: fb::CustomizeCode<'_>) -> Res<crate::ai::CustomizeCode> {
    Ok(crate::ai::CustomizeCode {
        title: t.title().unwrap_or_default().to_owned(),
        language: t.language().unwrap_or_default().to_owned(),
        code: t.code().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_CustomizePreview<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::CustomizePreview) -> WIPOffset<fb::CustomizePreview<'b>> {
    let f_proposal_id = b.create_string(&v.proposal_id);
    let f_summary_ja = b.create_string(&v.summary_ja);
    let f_risk = b.create_string(&v.risk);
    let f_risk_label = b.create_string(&v.risk_label);
    let f_reasons = enc_strs(b, &v.reasons);
    let f_changes = enc_strs(b, &v.changes);
    let f_warnings = enc_strs(b, &v.warnings);
    let f_code = { let o: Vec<_> = v.code.iter().map(|x| enc_CustomizeCode(b, x)).collect(); b.create_vector(&o) };
    fb::CustomizePreview::create(b, &fb::CustomizePreviewArgs {
        proposal_id: Some(f_proposal_id),
        summary_ja: Some(f_summary_ja),
        risk: Some(f_risk),
        risk_label: Some(f_risk_label),
        needs_double_check: v.needs_double_check,
        reasons: Some(f_reasons),
        changes: Some(f_changes),
        warnings: Some(f_warnings),
        code: Some(f_code),
    })
}

pub(super) fn dec_CustomizePreview(t: fb::CustomizePreview<'_>) -> Res<crate::ai::CustomizePreview> {
    Ok(crate::ai::CustomizePreview {
        proposal_id: t.proposal_id().unwrap_or_default().to_owned(),
        summary_ja: t.summary_ja().unwrap_or_default().to_owned(),
        risk: t.risk().unwrap_or_default().to_owned(),
        risk_label: t.risk_label().unwrap_or_default().to_owned(),
        needs_double_check: t.needs_double_check(),
        reasons: t.reasons().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        changes: t.changes().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        warnings: t.warnings().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        code: t.code().map(|x| x.iter().map(dec_CustomizeCode).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
    })
}

pub(super) fn enc_CustomizePromptText<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::CustomizePromptText) -> WIPOffset<fb::CustomizePromptText<'b>> {
    let f_system = b.create_string(&v.system);
    let f_user = b.create_string(&v.user);
    fb::CustomizePromptText::create(b, &fb::CustomizePromptTextArgs {
        system: Some(f_system),
        user: Some(f_user),
    })
}

pub(super) fn dec_CustomizePromptText(t: fb::CustomizePromptText<'_>) -> Res<crate::ai::CustomizePromptText> {
    Ok(crate::ai::CustomizePromptText {
        system: t.system().unwrap_or_default().to_owned(),
        user: t.user().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_CustomizeHistoryItem<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::CustomizeHistoryItem) -> WIPOffset<fb::CustomizeHistoryItem<'b>> {
    let f_id = b.create_string(&v.id);
    let f_summary_ja = b.create_string(&v.summary_ja);
    let f_risk = b.create_string(&v.risk);
    fb::CustomizeHistoryItem::create(b, &fb::CustomizeHistoryItemArgs {
        id: Some(f_id),
        summary_ja: Some(f_summary_ja),
        applied_at: v.applied_at,
        risk: Some(f_risk),
    })
}

pub(super) fn dec_CustomizeHistoryItem(t: fb::CustomizeHistoryItem<'_>) -> Res<crate::ai::CustomizeHistoryItem> {
    Ok(crate::ai::CustomizeHistoryItem {
        id: t.id().unwrap_or_default().to_owned(),
        summary_ja: t.summary_ja().unwrap_or_default().to_owned(),
        applied_at: t.applied_at(),
        risk: t.risk().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_SiteRuleInfo<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::SiteRuleInfo) -> WIPOffset<fb::SiteRuleInfo<'b>> {
    let f_id = b.create_string(&v.id);
    let f_label = b.create_string(&v.label);
    let f_kind = b.create_string(&v.kind);
    let f_matches = enc_strs(b, &v.matches);
    let f_run_at = b.create_string(&v.run_at);
    let f_code = b.create_string(&v.code);
    fb::SiteRuleInfo::create(b, &fb::SiteRuleInfoArgs {
        id: Some(f_id),
        label: Some(f_label),
        kind: Some(f_kind),
        matches: Some(f_matches),
        run_at: Some(f_run_at),
        enabled: v.enabled,
        code: Some(f_code),
        added_at: v.added_at,
    })
}

pub(super) fn dec_SiteRuleInfo(t: fb::SiteRuleInfo<'_>) -> Res<crate::ai::SiteRuleInfo> {
    Ok(crate::ai::SiteRuleInfo {
        id: t.id().unwrap_or_default().to_owned(),
        label: t.label().unwrap_or_default().to_owned(),
        kind: t.kind().unwrap_or_default().to_owned(),
        matches: t.matches().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        run_at: t.run_at().unwrap_or_default().to_owned(),
        enabled: t.enabled(),
        code: t.code().unwrap_or_default().to_owned(),
        added_at: t.added_at(),
    })
}

pub(super) fn enc_SiteInjectionJs<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ai::SiteInjectionJs) -> WIPOffset<fb::SiteInjectionJs<'b>> {
    let f_start_js = enc_strs(b, &v.start_js);
    let f_end_js = enc_strs(b, &v.end_js);
    fb::SiteInjectionJs::create(b, &fb::SiteInjectionJsArgs {
        start_js: Some(f_start_js),
        end_js: Some(f_end_js),
    })
}

pub(super) fn dec_SiteInjectionJs(t: fb::SiteInjectionJs<'_>) -> Res<crate::ai::SiteInjectionJs> {
    Ok(crate::ai::SiteInjectionJs {
        start_js: t.start_js().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        end_js: t.end_js().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
    })
}

pub(super) fn enc_ExtractedArticle<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::ExtractedArticle) -> WIPOffset<fb::ExtractedArticle<'b>> {
    let f_title = b.create_string(&v.title);
    let f_byline = v.byline.as_deref().map(|s| b.create_string(s));
    let f_site_name = v.site_name.as_deref().map(|s| b.create_string(s));
    let f_excerpt = v.excerpt.as_deref().map(|s| b.create_string(s));
    let f_lang = v.lang.as_deref().map(|s| b.create_string(s));
    let f_markdown = b.create_string(&v.markdown);
    fb::ExtractedArticle::create(b, &fb::ExtractedArticleArgs {
        title: Some(f_title),
        byline: f_byline,
        site_name: f_site_name,
        excerpt: f_excerpt,
        lang: f_lang,
        markdown: Some(f_markdown),
        total_chars: v.total_chars,
        truncated: v.truncated,
        next_offset: v.next_offset.unwrap_or_default(),
        has_next_offset: v.next_offset.is_some(),
    })
}

pub(super) fn dec_ExtractedArticle(t: fb::ExtractedArticle<'_>) -> Res<crate::content::ExtractedArticle> {
    Ok(crate::content::ExtractedArticle {
        title: t.title().unwrap_or_default().to_owned(),
        byline: t.byline().map(str::to_owned),
        site_name: t.site_name().map(str::to_owned),
        excerpt: t.excerpt().map(str::to_owned),
        lang: t.lang().map(str::to_owned),
        markdown: t.markdown().unwrap_or_default().to_owned(),
        total_chars: t.total_chars(),
        truncated: t.truncated(),
        next_offset: if t.has_next_offset() { Some(t.next_offset()) } else { None },
    })
}

pub(super) fn enc_ReaderView<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::ReaderView) -> WIPOffset<fb::ReaderView<'b>> {
    let f_title = b.create_string(&v.title);
    let f_byline = v.byline.as_deref().map(|s| b.create_string(s));
    let f_site_name = v.site_name.as_deref().map(|s| b.create_string(s));
    let f_html = b.create_string(&v.html);
    fb::ReaderView::create(b, &fb::ReaderViewArgs {
        title: Some(f_title),
        byline: f_byline,
        site_name: f_site_name,
        html: Some(f_html),
    })
}

pub(super) fn dec_ReaderView(t: fb::ReaderView<'_>) -> Res<crate::content::ReaderView> {
    Ok(crate::content::ReaderView {
        title: t.title().unwrap_or_default().to_owned(),
        byline: t.byline().map(str::to_owned),
        site_name: t.site_name().map(str::to_owned),
        html: t.html().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_EmbeddingSettings<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::EmbeddingSettings) -> WIPOffset<fb::EmbeddingSettings<'b>> {
    let f_endpoint = b.create_string(&v.endpoint);
    let f_model = b.create_string(&v.model);
    let f_api_key = v.api_key.as_deref().map(|s| b.create_string(s));
    let f_query_prefix = b.create_string(&v.query_prefix);
    let f_document_prefix = b.create_string(&v.document_prefix);
    fb::EmbeddingSettings::create(b, &fb::EmbeddingSettingsArgs {
        endpoint: Some(f_endpoint),
        model: Some(f_model),
        dimensions: v.dimensions,
        api_key: f_api_key,
        query_prefix: Some(f_query_prefix),
        document_prefix: Some(f_document_prefix),
    })
}

pub(super) fn dec_EmbeddingSettings(t: fb::EmbeddingSettings<'_>) -> Res<crate::content::EmbeddingSettings> {
    Ok(crate::content::EmbeddingSettings {
        endpoint: t.endpoint().unwrap_or_default().to_owned(),
        model: t.model().unwrap_or_default().to_owned(),
        dimensions: t.dimensions(),
        api_key: t.api_key().map(str::to_owned),
        query_prefix: t.query_prefix().unwrap_or_default().to_owned(),
        document_prefix: t.document_prefix().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_RagIndexReport<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::RagIndexReport) -> WIPOffset<fb::RagIndexReport<'b>> {
    let f_doc_id = b.create_string(&v.doc_id);
    let f_title = b.create_string(&v.title);
    let f_embedding_notice = v.embedding_notice.as_deref().map(|s| b.create_string(s));
    fb::RagIndexReport::create(b, &fb::RagIndexReportArgs {
        doc_id: Some(f_doc_id),
        title: Some(f_title),
        chunks: v.chunks,
        unchanged: v.unchanged,
        embedded: v.embedded,
        embedding_notice: f_embedding_notice,
    })
}

pub(super) fn dec_RagIndexReport(t: fb::RagIndexReport<'_>) -> Res<crate::content::RagIndexReport> {
    Ok(crate::content::RagIndexReport {
        doc_id: t.doc_id().unwrap_or_default().to_owned(),
        title: t.title().unwrap_or_default().to_owned(),
        chunks: t.chunks(),
        unchanged: t.unchanged(),
        embedded: t.embedded(),
        embedding_notice: t.embedding_notice().map(str::to_owned),
    })
}

pub(super) fn enc_SearchHit<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::SearchHit) -> WIPOffset<fb::SearchHit<'b>> {
    let f_doc_id = b.create_string(&v.doc_id);
    let f_url = b.create_string(&v.url);
    let f_title = b.create_string(&v.title);
    let f_heading = b.create_string(&v.heading);
    let f_snippet = b.create_string(&v.snippet);
    let f_chunk_text = b.create_string(&v.chunk_text);
    fb::SearchHit::create(b, &fb::SearchHitArgs {
        doc_id: Some(f_doc_id),
        url: Some(f_url),
        title: Some(f_title),
        heading: Some(f_heading),
        snippet: Some(f_snippet),
        chunk_text: Some(f_chunk_text),
        score: v.score,
        keyword_rank: v.keyword_rank.unwrap_or_default(),
        has_keyword_rank: v.keyword_rank.is_some(),
        vector_rank: v.vector_rank.unwrap_or_default(),
        has_vector_rank: v.vector_rank.is_some(),
    })
}

pub(super) fn dec_SearchHit(t: fb::SearchHit<'_>) -> Res<crate::content::SearchHit> {
    Ok(crate::content::SearchHit {
        doc_id: t.doc_id().unwrap_or_default().to_owned(),
        url: t.url().unwrap_or_default().to_owned(),
        title: t.title().unwrap_or_default().to_owned(),
        heading: t.heading().unwrap_or_default().to_owned(),
        snippet: t.snippet().unwrap_or_default().to_owned(),
        chunk_text: t.chunk_text().unwrap_or_default().to_owned(),
        score: t.score(),
        keyword_rank: if t.has_keyword_rank() { Some(t.keyword_rank()) } else { None },
        vector_rank: if t.has_vector_rank() { Some(t.vector_rank()) } else { None },
    })
}

pub(super) fn enc_RagSearchResult<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::RagSearchResult) -> WIPOffset<fb::RagSearchResult<'b>> {
    let f_hits = { let o: Vec<_> = v.hits.iter().map(|x| enc_SearchHit(b, x)).collect(); b.create_vector(&o) };
    let f_notice = v.notice.as_deref().map(|s| b.create_string(s));
    fb::RagSearchResult::create(b, &fb::RagSearchResultArgs {
        hits: Some(f_hits),
        used_vector: v.used_vector,
        notice: f_notice,
    })
}

pub(super) fn dec_RagSearchResult(t: fb::RagSearchResult<'_>) -> Res<crate::content::RagSearchResult> {
    Ok(crate::content::RagSearchResult {
        hits: t.hits().map(|x| x.iter().map(dec_SearchHit).collect::<Res<Vec<_>>>()).transpose()?.unwrap_or_default(),
        used_vector: t.used_vector(),
        notice: t.notice().map(str::to_owned),
    })
}

pub(super) fn enc_RagStats<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::RagStats) -> WIPOffset<fb::RagStats<'b>> {
    let f_vector_model = v.vector_model.as_deref().map(|s| b.create_string(s));
    fb::RagStats::create(b, &fb::RagStatsArgs {
        documents: v.documents,
        chunks: v.chunks,
        embedded_chunks: v.embedded_chunks,
        vector_model: f_vector_model,
    })
}

pub(super) fn dec_RagStats(t: fb::RagStats<'_>) -> Res<crate::content::RagStats> {
    Ok(crate::content::RagStats {
        documents: t.documents(),
        chunks: t.chunks(),
        embedded_chunks: t.embedded_chunks(),
        vector_model: t.vector_model().map(str::to_owned),
    })
}

pub(super) fn enc_RagDocument<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::RagDocument) -> WIPOffset<fb::RagDocument<'b>> {
    let f_doc_id = b.create_string(&v.doc_id);
    let f_url = b.create_string(&v.url);
    let f_title = b.create_string(&v.title);
    fb::RagDocument::create(b, &fb::RagDocumentArgs {
        doc_id: Some(f_doc_id),
        url: Some(f_url),
        title: Some(f_title),
        chars: v.chars,
        chunks: v.chunks,
        updated_at_ms: v.updated_at_ms,
    })
}

pub(super) fn dec_RagDocument(t: fb::RagDocument<'_>) -> Res<crate::content::RagDocument> {
    Ok(crate::content::RagDocument {
        doc_id: t.doc_id().unwrap_or_default().to_owned(),
        url: t.url().unwrap_or_default().to_owned(),
        title: t.title().unwrap_or_default().to_owned(),
        chars: t.chars(),
        chunks: t.chunks(),
        updated_at_ms: t.updated_at_ms(),
    })
}

pub(super) fn enc_SynonymsReport<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::content::SynonymsReport) -> WIPOffset<fb::SynonymsReport<'b>> {
    let f_skipped = enc_strs(b, &v.skipped);
    fb::SynonymsReport::create(b, &fb::SynonymsReportArgs {
        groups: v.groups,
        skipped: Some(f_skipped),
    })
}

pub(super) fn dec_SynonymsReport(t: fb::SynonymsReport<'_>) -> Res<crate::content::SynonymsReport> {
    Ok(crate::content::SynonymsReport {
        groups: t.groups(),
        skipped: t.skipped().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
    })
}

pub(super) fn enc_NetworkCheckInput<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::adblock::NetworkCheckInput) -> WIPOffset<fb::NetworkCheckInput<'b>> {
    let f_url = b.create_string(&v.url);
    let f_source_url = b.create_string(&v.source_url);
    let f_request_type = v.request_type.as_deref().map(|s| b.create_string(s));
    let f_sec_fetch_dest = v.sec_fetch_dest.as_deref().map(|s| b.create_string(s));
    let f_accept = v.accept.as_deref().map(|s| b.create_string(s));
    fb::NetworkCheckInput::create(b, &fb::NetworkCheckInputArgs {
        url: Some(f_url),
        source_url: Some(f_source_url),
        request_type: f_request_type,
        sec_fetch_dest: f_sec_fetch_dest,
        accept: f_accept,
        is_main_frame: v.is_main_frame,
        check_mining: v.check_mining,
    })
}

pub(super) fn dec_NetworkCheckInput(t: fb::NetworkCheckInput<'_>) -> Res<crate::adblock::NetworkCheckInput> {
    Ok(crate::adblock::NetworkCheckInput {
        url: t.url().unwrap_or_default().to_owned(),
        source_url: t.source_url().unwrap_or_default().to_owned(),
        request_type: t.request_type().map(str::to_owned),
        sec_fetch_dest: t.sec_fetch_dest().map(str::to_owned),
        accept: t.accept().map(str::to_owned),
        is_main_frame: t.is_main_frame(),
        check_mining: t.check_mining(),
    })
}

pub(super) fn enc_NetworkCheckDecision<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::adblock::NetworkCheckDecision) -> WIPOffset<fb::NetworkCheckDecision<'b>> {
    let f_redirect_mime = v.redirect_mime.as_deref().map(|s| b.create_string(s));
    let f_redirect_body = v.redirect_body.as_deref().map(|x| b.create_vector(x));
    let f_rewritten_url = v.rewritten_url.as_deref().map(|s| b.create_string(s));
    let f_matched_filter = v.matched_filter.as_deref().map(|s| b.create_string(s));
    let f_request_type = b.create_string(&v.request_type);
    fb::NetworkCheckDecision::create(b, &fb::NetworkCheckDecisionArgs {
        blocked: v.blocked,
        mining_blocked: v.mining_blocked,
        redirect_mime: f_redirect_mime,
        redirect_body: f_redirect_body,
        rewritten_url: f_rewritten_url,
        matched_filter: f_matched_filter,
        request_type: Some(f_request_type),
    })
}

pub(super) fn dec_NetworkCheckDecision(t: fb::NetworkCheckDecision<'_>) -> Res<crate::adblock::NetworkCheckDecision> {
    Ok(crate::adblock::NetworkCheckDecision {
        blocked: t.blocked(),
        mining_blocked: t.mining_blocked(),
        redirect_mime: t.redirect_mime().map(str::to_owned),
        redirect_body: t.redirect_body().map(|x| x.bytes().to_vec()),
        rewritten_url: t.rewritten_url().map(str::to_owned),
        matched_filter: t.matched_filter().map(str::to_owned),
        request_type: t.request_type().unwrap_or_default().to_owned(),
    })
}

pub(super) fn enc_CosmeticInjection<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::adblock::CosmeticInjection) -> WIPOffset<fb::CosmeticInjection<'b>> {
    let f_hide_selectors = enc_strs(b, &v.hide_selectors);
    let f_injected_script = b.create_string(&v.injected_script);
    let f_generic_exceptions = enc_strs(b, &v.generic_exceptions);
    fb::CosmeticInjection::create(b, &fb::CosmeticInjectionArgs {
        hide_selectors: Some(f_hide_selectors),
        injected_script: Some(f_injected_script),
        generic_exceptions: Some(f_generic_exceptions),
        generichide: v.generichide,
    })
}

pub(super) fn dec_CosmeticInjection(t: fb::CosmeticInjection<'_>) -> Res<crate::adblock::CosmeticInjection> {
    Ok(crate::adblock::CosmeticInjection {
        hide_selectors: t.hide_selectors().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        injected_script: t.injected_script().unwrap_or_default().to_owned(),
        generic_exceptions: t.generic_exceptions().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        generichide: t.generichide(),
    })
}

pub(super) fn enc_FilterListInfo<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::adblock::FilterListInfo) -> WIPOffset<fb::FilterListInfo<'b>> {
    let f_key = b.create_string(&v.key);
    let f_url = v.url.as_deref().map(|s| b.create_string(s));
    let f_title = v.title.as_deref().map(|s| b.create_string(s));
    let f_homepage = v.homepage.as_deref().map(|s| b.create_string(s));
    let f_last_modified = v.last_modified.as_deref().map(|s| b.create_string(s));
    fb::FilterListInfo::create(b, &fb::FilterListInfoArgs {
        key: Some(f_key),
        url: f_url,
        title: f_title,
        homepage: f_homepage,
        expires_hours: v.expires_hours.unwrap_or_default(),
        has_expires_hours: v.expires_hours.is_some(),
        last_modified: f_last_modified,
        fetched_at_ms: v.fetched_at_ms,
        bytes: v.bytes,
        changed: v.changed,
    })
}

pub(super) fn dec_FilterListInfo(t: fb::FilterListInfo<'_>) -> Res<crate::adblock::FilterListInfo> {
    Ok(crate::adblock::FilterListInfo {
        key: t.key().unwrap_or_default().to_owned(),
        url: t.url().map(str::to_owned),
        title: t.title().map(str::to_owned),
        homepage: t.homepage().map(str::to_owned),
        expires_hours: if t.has_expires_hours() { Some(t.expires_hours()) } else { None },
        last_modified: t.last_modified().map(str::to_owned),
        fetched_at_ms: t.fetched_at_ms(),
        bytes: t.bytes(),
        changed: t.changed(),
    })
}

pub(super) fn enc_AdblockBuildReport<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::adblock::AdblockBuildReport) -> WIPOffset<fb::AdblockBuildReport<'b>> {
    let f_missing_keys = enc_strs(b, &v.missing_keys);
    fb::AdblockBuildReport::create(b, &fb::AdblockBuildReportArgs {
        unchanged: v.unchanged,
        from_cache: v.from_cache,
        missing_keys: Some(f_missing_keys),
        list_count: v.list_count,
        elapsed_ms: v.elapsed_ms,
    })
}

pub(super) fn dec_AdblockBuildReport(t: fb::AdblockBuildReport<'_>) -> Res<crate::adblock::AdblockBuildReport> {
    Ok(crate::adblock::AdblockBuildReport {
        unchanged: t.unchanged(),
        from_cache: t.from_cache(),
        missing_keys: t.missing_keys().map(|x| x.iter().map(str::to_owned).collect()).unwrap_or_default(),
        list_count: t.list_count(),
        elapsed_ms: t.elapsed_ms(),
    })
}

pub(super) fn enc_ConnectionCheck<'b>(b: &mut FlatBufferBuilder<'b>, v: &crate::ConnectionCheck) -> WIPOffset<fb::ConnectionCheck<'b>> {
    let f_http_version = b.create_string(&v.http_version);
    fb::ConnectionCheck::create(b, &fb::ConnectionCheckArgs {
        status: v.status,
        http_version: Some(f_http_version),
        body_bytes: v.body_bytes,
        elapsed_ms: v.elapsed_ms,
    })
}

pub(super) fn dec_ConnectionCheck(t: fb::ConnectionCheck<'_>) -> Res<crate::ConnectionCheck> {
    Ok(crate::ConnectionCheck {
        status: t.status(),
        http_version: t.http_version().unwrap_or_default().to_owned(),
        body_bytes: t.body_bytes(),
        elapsed_ms: t.elapsed_ms(),
    })
}

// ---- BiwaRustCore の関数（Kotlin の org.biwa.core.ffi.CoreNative） ----

fn set_ui_locale<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, language: JString<'local>, messages: JByteArray<'local>) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let language = string(env, &language)?;
    let messages = dec_map(&bytes(env, &messages)?)?;
    let r = core.set_ui_locale(language, messages);
    let () = r;
    Ok(())
}

fn version<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.version();
    Ok(env.new_string(r)?)
}

fn data_dir<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.data_dir();
    Ok(env.new_string(r)?)
}

fn cache_dir<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.cache_dir();
    Ok(env.new_string(r)?)
}

fn cancel_task<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, task_id: JString<'local>) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let task_id = string(env, &task_id)?;
    let r = core.cancel_task(task_id);
    Ok(r)
}

fn active_task_count<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<jint> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.active_task_count();
    Ok(r as jint)
}

fn check_connection<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, url: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let url = string(env, &url)?;
    let r = run_call(call_id, core.check_connection(url))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_ConnectionCheck(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn run_echo_stream<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, task_id: JString<'local>, text: JString<'local>, interval_ms: jint, sink: JObject<'local>) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let task_id = string(env, &task_id)?;
    let text = string(env, &text)?;
    let interval_ms = interval_ms as u32;
    let sink: Box<dyn crate::StreamEventSink> = Box::new(JavaSink::new(env, &sink)?);
    let r = run_call(call_id, core.run_echo_stream(task_id, text, interval_ms, sink))?;
    let () = r;
    Ok(())
}

fn adblock_apply_config<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, list_keys: JByteArray<'local>, user_rules: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let list_keys = read_string_list(&bytes(env, &list_keys)?)?;
    let user_rules = string(env, &user_rules)?;
    let r = run_call(call_id, core.adblock_apply_config(list_keys, user_rules))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AdblockBuildReport(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn adblock_fetch_list<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, key: JString<'local>, url: JString<'local>, force: jboolean) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let key = string(env, &key)?;
    let url = string(env, &url)?;
    let r = run_call(call_id, core.adblock_fetch_list(key, url, force))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_FilterListInfo(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn adblock_put_list<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, key: JString<'local>, text: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let key = string(env, &key)?;
    let text = string(env, &text)?;
    let r = core.adblock_put_list(key, text)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_FilterListInfo(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn adblock_remove_list<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, key: JString<'local>) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let key = string(env, &key)?;
    let r = core.adblock_remove_list(key)?;
    let () = r;
    Ok(())
}

fn adblock_legacy_rules<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, deny: JByteArray<'local>, allow: JByteArray<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let deny = read_string_list(&bytes(env, &deny)?)?;
    let allow = read_string_list(&bytes(env, &allow)?)?;
    let r = core.adblock_legacy_rules(deny, allow);
    Ok(env.new_string(r)?)
}

fn check_network_request<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, input: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let input = dec_NetworkCheckInput(root::<fb::NetworkCheckInput>(&bytes(env, &input)?)?)?;
    let r = core.check_network_request(input);
    { let mut b = FlatBufferBuilder::new(); let o = enc_NetworkCheckDecision(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn get_cosmetic_resources<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, url: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let url = string(env, &url)?;
    let r = core.get_cosmetic_resources(url);
    { let mut b = FlatBufferBuilder::new(); let o = enc_CosmeticInjection(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn resolve_dynamic_selectors<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, classes: JByteArray<'local>, ids: JByteArray<'local>, exceptions: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let classes = read_string_list(&bytes(env, &classes)?)?;
    let ids = read_string_list(&bytes(env, &ids)?)?;
    let exceptions = read_string_list(&bytes(env, &exceptions)?)?;
    let r = core.resolve_dynamic_selectors(classes, ids, exceptions);
    new_bytes(env, &string_list(&r))
}

fn extract_article_markdown<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, raw_html: JString<'local>, base_url: JString<'local>, max_chars: jlong, offset: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let raw_html = string(env, &raw_html)?;
    let base_url = string(env, &base_url)?;
    let max_chars = max_chars as u64;
    let offset = offset as u64;
    let r = run_call(call_id, core.extract_article_markdown(raw_html, base_url, max_chars, offset))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_ExtractedArticle(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn extract_reader_view<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, raw_html: JString<'local>, base_url: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let raw_html = string(env, &raw_html)?;
    let base_url = string(env, &base_url)?;
    let r = run_call(call_id, core.extract_reader_view(raw_html, base_url))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_ReaderView(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn sanitize_dom_for_agent<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, raw_html: JString<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let raw_html = string(env, &raw_html)?;
    let r = core.sanitize_dom_for_agent(raw_html)?;
    Ok(env.new_string(r)?)
}

fn rag_index_document<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, doc_id: JString<'local>, url: JString<'local>, title: JString<'local>, markdown: JString<'local>, embedding: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let doc_id = string(env, &doc_id)?;
    let url = string(env, &url)?;
    let title = string(env, &title)?;
    let markdown = string(env, &markdown)?;
    let embedding = if embedding.is_null() { None } else { Some(dec_EmbeddingSettings(root::<fb::EmbeddingSettings>(&bytes(env, &embedding)?)?)?) };
    let r = run_call(call_id, core.rag_index_document(doc_id, url, title, markdown, embedding))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_RagIndexReport(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn rag_index_html<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, doc_id: JString<'local>, url: JString<'local>, raw_html: JString<'local>, fallback_title: JString<'local>, embedding: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let doc_id = string(env, &doc_id)?;
    let url = string(env, &url)?;
    let raw_html = string(env, &raw_html)?;
    let fallback_title = string(env, &fallback_title)?;
    let embedding = if embedding.is_null() { None } else { Some(dec_EmbeddingSettings(root::<fb::EmbeddingSettings>(&bytes(env, &embedding)?)?)?) };
    let r = run_call(call_id, core.rag_index_html(doc_id, url, raw_html, fallback_title, embedding))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_RagIndexReport(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn hybrid_search<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, query: JString<'local>, query_embedding: JByteArray<'local>, embedding: JByteArray<'local>, top_k: jint, rrf_k: jfloat) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let query = string(env, &query)?;
    let query_embedding = if query_embedding.is_null() { None } else { Some(dec_floats(&bytes(env, &query_embedding)?)?) };
    let embedding = if embedding.is_null() { None } else { Some(dec_EmbeddingSettings(root::<fb::EmbeddingSettings>(&bytes(env, &embedding)?)?)?) };
    let top_k = top_k as u32;
    let r = run_call(call_id, core.hybrid_search(query, query_embedding, embedding, top_k, rrf_k))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_RagSearchResult(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn rag_embed_missing<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, embedding: JByteArray<'local>, limit: jint) -> Res<jint> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let embedding = dec_EmbeddingSettings(root::<fb::EmbeddingSettings>(&bytes(env, &embedding)?)?)?;
    let limit = limit as u32;
    let r = run_call(call_id, core.rag_embed_missing(embedding, limit))?;
    Ok(r as jint)
}

fn rag_delete_document<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, doc_id: JString<'local>) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let doc_id = string(env, &doc_id)?;
    let r = run_call(call_id, core.rag_delete_document(doc_id))?;
    Ok(r)
}

fn rag_document_ids<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = run_call(call_id, core.rag_document_ids())?;
    new_bytes(env, &string_list(&r))
}

fn embedding_model_key<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, embedding: JByteArray<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let embedding = dec_EmbeddingSettings(root::<fb::EmbeddingSettings>(&bytes(env, &embedding)?)?)?;
    let r = core.embedding_model_key(embedding);
    Ok(env.new_string(r)?)
}

fn rag_stats<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = run_call(call_id, core.rag_stats())?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_RagStats(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn rag_reset_vectors<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = run_call(call_id, core.rag_reset_vectors())?;
    let () = r;
    Ok(())
}

fn rag_documents<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = run_call(call_id, core.rag_documents())?;
    { let mut b = FlatBufferBuilder::new(); let o: Vec<_> = r.iter().map(|x| enc_RagDocument(&mut b, x)).collect(); let items = b.create_vector(&o); let root = fb::RagDocumentList::create(&mut b, &fb::RagDocumentListArgs { items: Some(items) }); b.finish(root, None); new_bytes(env, b.finished_data()) }
}

fn rag_synonyms_text<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = run_call(call_id, core.rag_synonyms_text())?;
    Ok(env.new_string(r)?)
}

fn rag_set_synonyms_text<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, text: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let text = string(env, &text)?;
    let r = run_call(call_id, core.rag_set_synonyms_text(text))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_SynonymsReport(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn rag_default_synonyms_text<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.rag_default_synonyms_text();
    Ok(env.new_string(r)?)
}

fn ai_summary<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.ai_summary();
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_take_notices<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.ai_take_notices();
    new_bytes(env, &string_list(&r))
}

fn ai_config_json<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.ai_config_json();
    Ok(env.new_string(r)?)
}

fn ai_apply_preset<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, preset_id: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let preset_id = string(env, &preset_id)?;
    let r = core.ai_apply_preset(preset_id)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_import_config<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, json: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let json = string(env, &json)?;
    let r = core.ai_import_config(json)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiImportReport(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_export_config<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, include_profiles: jboolean) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.ai_export_config(include_profiles);
    Ok(env.new_string(r)?)
}

fn ai_reset_config<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.ai_reset_config()?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_set_llm_profile<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, profile: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let profile = dec_AiLlmProfile(root::<fb::AiLlmProfile>(&bytes(env, &profile)?)?)?;
    let r = core.ai_set_llm_profile(profile)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_set_default_llm_profile<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, profile_id: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let profile_id = string(env, &profile_id)?;
    let r = core.ai_set_default_llm_profile(profile_id)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_set_mcp_server<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, server: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let server = dec_AiMcpServer(root::<fb::AiMcpServer>(&bytes(env, &server)?)?)?;
    let r = core.ai_set_mcp_server(server)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_set_preset_actions<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, preset_id: JString<'local>, action_ids: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let preset_id = string(env, &preset_id)?;
    let action_ids = read_string_list(&bytes(env, &action_ids)?)?;
    let r = core.ai_set_preset_actions(preset_id, action_ids)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiConfigSummary(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn ai_endpoint_problem<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, endpoint: JString<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let endpoint = string(env, &endpoint)?;
    let r = core.ai_endpoint_problem(endpoint);
    new_opt_string(env, r.as_deref())
}

fn ai_required_secret_refs<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, action_id: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let action_id = string(env, &action_id)?;
    let r = core.ai_required_secret_refs(action_id)?;
    new_bytes(env, &string_list(&r))
}

fn ai_action_info<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, action_id: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let action_id = string(env, &action_id)?;
    let r = core.ai_action_info(action_id);
    match r { Some(r) => { let mut b = FlatBufferBuilder::new(); let o = enc_AiActionInfo(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) } None => Ok(JByteArray::default()) }
}

fn ai_clear_grants<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.ai_clear_grants();
    let () = r;
    Ok(())
}

fn resolve_approval<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, request_id: JString<'local>, decision: jint) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let request_id = string(env, &request_id)?;
    let decision = dec_AiApprovalDecision(decision)?;
    let r = core.resolve_approval(request_id, decision);
    Ok(r)
}

fn run_action_stream<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, task_id: JString<'local>, input: JByteArray<'local>, sink: JObject<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let task_id = string(env, &task_id)?;
    let input = dec_AiRunInput(root::<fb::AiRunInput>(&bytes(env, &input)?)?)?;
    let sink: Box<dyn crate::StreamEventSink> = Box::new(JavaSink::new(env, &sink)?);
    let r = run_call(call_id, core.run_action_stream(task_id, input, sink))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AiRunResult(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn run_followup_stream<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, task_id: JString<'local>, parent_task_id: JString<'local>, question: JString<'local>, secrets: JByteArray<'local>, sink: JObject<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let task_id = string(env, &task_id)?;
    let parent_task_id = string(env, &parent_task_id)?;
    let question = string(env, &question)?;
    let secrets = dec_map(&bytes(env, &secrets)?)?;
    let sink: Box<dyn crate::StreamEventSink> = Box::new(JavaSink::new(env, &sink)?);
    let r = run_call(call_id, core.run_followup_stream(task_id, parent_task_id, question, secrets, sink))?;
    Ok(env.new_string(r)?)
}

fn ai_test_llm_profile<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, profile_id: JString<'local>, secrets: JByteArray<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let profile_id = string(env, &profile_id)?;
    let secrets = dec_map(&bytes(env, &secrets)?)?;
    let r = run_call(call_id, core.ai_test_llm_profile(profile_id, secrets))?;
    Ok(env.new_string(r)?)
}

fn ai_list_models<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, provider: JString<'local>, endpoint: JString<'local>, api_key: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let provider = string(env, &provider)?;
    let endpoint = string(env, &endpoint)?;
    let api_key = opt_string(env, &api_key)?;
    let r = run_call(call_id, core.ai_list_models(provider, endpoint, api_key))?;
    new_bytes(env, &string_list(&r))
}

fn ai_llm_secret_refs<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, profile_id: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let profile_id = string(env, &profile_id)?;
    let r = core.ai_llm_secret_refs(profile_id);
    new_bytes(env, &string_list(&r))
}

fn agent_start<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, goal: JString<'local>, start_url: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let goal = string(env, &goal)?;
    let start_url = string(env, &start_url)?;
    let r = core.agent_start(goal, start_url)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AgentSessionInfo(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn agent_step<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, task_id: JString<'local>, session_id: JString<'local>, snapshot_json: JString<'local>, secrets: JByteArray<'local>, sink: JObject<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let task_id = string(env, &task_id)?;
    let session_id = string(env, &session_id)?;
    let snapshot_json = string(env, &snapshot_json)?;
    let secrets = dec_map(&bytes(env, &secrets)?)?;
    let sink: Box<dyn crate::StreamEventSink> = Box::new(JavaSink::new(env, &sink)?);
    let r = run_call(call_id, core.agent_step(task_id, session_id, snapshot_json, secrets, sink))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_AgentStepResult(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn agent_report<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, session_id: JString<'local>, ok: jboolean, result: JString<'local>) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let session_id = string(env, &session_id)?;
    let result = string(env, &result)?;
    let r = core.agent_report(session_id, ok, result)?;
    let () = r;
    Ok(())
}

fn agent_end<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, session_id: JString<'local>) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let session_id = string(env, &session_id)?;
    let r = core.agent_end(session_id);
    Ok(r)
}

fn customize_secret_refs<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.customize_secret_refs();
    new_bytes(env, &string_list(&r))
}

fn customize_propose<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, task_id: JString<'local>, instruction: JString<'local>, page_url: JString<'local>, page_title: JString<'local>, secrets: JByteArray<'local>, sink: JObject<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let task_id = string(env, &task_id)?;
    let instruction = string(env, &instruction)?;
    let page_url = string(env, &page_url)?;
    let page_title = string(env, &page_title)?;
    let secrets = dec_map(&bytes(env, &secrets)?)?;
    let sink: Box<dyn crate::StreamEventSink> = Box::new(JavaSink::new(env, &sink)?);
    let r = run_call(call_id, core.customize_propose(task_id, instruction, page_url, page_title, secrets, sink))?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_CustomizePreview(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn customize_preview_text<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, raw: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let raw = string(env, &raw)?;
    let r = core.customize_preview_text(raw)?;
    { let mut b = FlatBufferBuilder::new(); let o = enc_CustomizePreview(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn customize_prompt<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, instruction: JString<'local>, page_url: JString<'local>, page_title: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let instruction = string(env, &instruction)?;
    let page_url = string(env, &page_url)?;
    let page_title = string(env, &page_title)?;
    let r = core.customize_prompt(instruction, page_url, page_title);
    { let mut b = FlatBufferBuilder::new(); let o = enc_CustomizePromptText(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn customize_apply<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, proposal_id: JString<'local>) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let proposal_id = string(env, &proposal_id)?;
    let r = core.customize_apply(proposal_id)?;
    Ok(env.new_string(r)?)
}

fn customize_discard<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, proposal_id: JString<'local>) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let proposal_id = string(env, &proposal_id)?;
    let r = core.customize_discard(proposal_id);
    Ok(r)
}

fn customize_undo<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JString<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.customize_undo()?;
    new_opt_string(env, r.as_deref())
}

fn customize_history<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.customize_history();
    { let mut b = FlatBufferBuilder::new(); let o: Vec<_> = r.iter().map(|x| enc_CustomizeHistoryItem(&mut b, x)).collect(); let items = b.create_vector(&o); let root = fb::CustomizeHistoryItemList::create(&mut b, &fb::CustomizeHistoryItemListArgs { items: Some(items) }); b.finish(root, None); new_bytes(env, b.finished_data()) }
}

fn site_rules<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let r = core.site_rules();
    { let mut b = FlatBufferBuilder::new(); let o: Vec<_> = r.iter().map(|x| enc_SiteRuleInfo(&mut b, x)).collect(); let items = b.create_vector(&o); let root = fb::SiteRuleInfoList::create(&mut b, &fb::SiteRuleInfoListArgs { items: Some(items) }); b.finish(root, None); new_bytes(env, b.finished_data()) }
}

fn site_rule_set_enabled<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, id: JString<'local>, enabled: jboolean) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let id = string(env, &id)?;
    let r = core.site_rule_set_enabled(id, enabled)?;
    Ok(r)
}

fn site_rule_remove<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, id: JString<'local>) -> Res<jboolean> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let id = string(env, &id)?;
    let r = core.site_rule_remove(id)?;
    Ok(r)
}

fn site_injection<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, url: JString<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let url = string(env, &url)?;
    let r = core.site_injection(url);
    { let mut b = FlatBufferBuilder::new(); let o = enc_SiteInjectionJs(&mut b, &r); b.finish(o, None); new_bytes(env, b.finished_data()) }
}

fn list_mcp_tools<'local>(env: &mut Env<'local>, _c: JClass<'local>, _owner: JObject<'local>, handle: jlong, call_id: jlong, server_id: JString<'local>, secrets: JByteArray<'local>) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の BiwaRustCore が持つ番号で、持ち主（owner）は引数で生きている。
    let core = unsafe { borrow::<BiwaRustCore>(handle)? };
    let server_id = string(env, &server_id)?;
    let secrets = dec_map(&bytes(env, &secrets)?)?;
    let r = run_call(call_id, core.list_mcp_tools(server_id, secrets))?;
    { let mut b = FlatBufferBuilder::new(); let o: Vec<_> = r.iter().map(|x| enc_AiMcpTool(&mut b, x)).collect(); let items = b.create_vector(&o); let root = fb::AiMcpToolList::create(&mut b, &fb::AiMcpToolListArgs { items: Some(items) }); b.finish(root, None); new_bytes(env, b.finished_data()) }
}

pub(super) const METHODS: &[NativeMethod] = &[
    core_method! { static fn set_ui_locale(owner: JObject, handle: jlong, language: JString, messages: jbyte[]) },
    core_method! { static fn version(owner: JObject, handle: jlong) -> JString },
    core_method! { static fn data_dir(owner: JObject, handle: jlong) -> JString },
    core_method! { static fn cache_dir(owner: JObject, handle: jlong) -> JString },
    core_method! { static fn cancel_task(owner: JObject, handle: jlong, task_id: JString) -> jboolean },
    core_method! { static fn active_task_count(owner: JObject, handle: jlong) -> jint },
    core_method! { static fn check_connection(owner: JObject, handle: jlong, call_id: jlong, url: JString) -> jbyte[] },
    core_method! { static fn run_echo_stream(owner: JObject, handle: jlong, call_id: jlong, task_id: JString, text: JString, interval_ms: jint, sink: JObject) },
    core_method! { static fn adblock_apply_config(owner: JObject, handle: jlong, call_id: jlong, list_keys: jbyte[], user_rules: JString) -> jbyte[] },
    core_method! { static fn adblock_fetch_list(owner: JObject, handle: jlong, call_id: jlong, key: JString, url: JString, force: jboolean) -> jbyte[] },
    core_method! { static fn adblock_put_list(owner: JObject, handle: jlong, key: JString, text: JString) -> jbyte[] },
    core_method! { static fn adblock_remove_list(owner: JObject, handle: jlong, key: JString) },
    core_method! { static fn adblock_legacy_rules(owner: JObject, handle: jlong, deny: jbyte[], allow: jbyte[]) -> JString },
    core_method! { static fn check_network_request(owner: JObject, handle: jlong, input: jbyte[]) -> jbyte[] },
    core_method! { static fn get_cosmetic_resources(owner: JObject, handle: jlong, url: JString) -> jbyte[] },
    core_method! { static fn resolve_dynamic_selectors(owner: JObject, handle: jlong, classes: jbyte[], ids: jbyte[], exceptions: jbyte[]) -> jbyte[] },
    core_method! { static fn extract_article_markdown(owner: JObject, handle: jlong, call_id: jlong, raw_html: JString, base_url: JString, max_chars: jlong, offset: jlong) -> jbyte[] },
    core_method! { static fn extract_reader_view(owner: JObject, handle: jlong, call_id: jlong, raw_html: JString, base_url: JString) -> jbyte[] },
    core_method! { static fn sanitize_dom_for_agent(owner: JObject, handle: jlong, raw_html: JString) -> JString },
    core_method! { static fn rag_index_document(owner: JObject, handle: jlong, call_id: jlong, doc_id: JString, url: JString, title: JString, markdown: JString, embedding: jbyte[]) -> jbyte[] },
    core_method! { static fn rag_index_html(owner: JObject, handle: jlong, call_id: jlong, doc_id: JString, url: JString, raw_html: JString, fallback_title: JString, embedding: jbyte[]) -> jbyte[] },
    core_method! { static fn hybrid_search(owner: JObject, handle: jlong, call_id: jlong, query: JString, query_embedding: jbyte[], embedding: jbyte[], top_k: jint, rrf_k: jfloat) -> jbyte[] },
    core_method! { static fn rag_embed_missing(owner: JObject, handle: jlong, call_id: jlong, embedding: jbyte[], limit: jint) -> jint },
    core_method! { static fn rag_delete_document(owner: JObject, handle: jlong, call_id: jlong, doc_id: JString) -> jboolean },
    core_method! { static fn rag_document_ids(owner: JObject, handle: jlong, call_id: jlong) -> jbyte[] },
    core_method! { static fn embedding_model_key(owner: JObject, handle: jlong, embedding: jbyte[]) -> JString },
    core_method! { static fn rag_stats(owner: JObject, handle: jlong, call_id: jlong) -> jbyte[] },
    core_method! { static fn rag_reset_vectors(owner: JObject, handle: jlong, call_id: jlong) },
    core_method! { static fn rag_documents(owner: JObject, handle: jlong, call_id: jlong) -> jbyte[] },
    core_method! { static fn rag_synonyms_text(owner: JObject, handle: jlong, call_id: jlong) -> JString },
    core_method! { static fn rag_set_synonyms_text(owner: JObject, handle: jlong, call_id: jlong, text: JString) -> jbyte[] },
    core_method! { static fn rag_default_synonyms_text(owner: JObject, handle: jlong) -> JString },
    core_method! { static fn ai_summary(owner: JObject, handle: jlong) -> jbyte[] },
    core_method! { static fn ai_take_notices(owner: JObject, handle: jlong) -> jbyte[] },
    core_method! { static fn ai_config_json(owner: JObject, handle: jlong) -> JString },
    core_method! { static fn ai_apply_preset(owner: JObject, handle: jlong, preset_id: JString) -> jbyte[] },
    core_method! { static fn ai_import_config(owner: JObject, handle: jlong, json: JString) -> jbyte[] },
    core_method! { static fn ai_export_config(owner: JObject, handle: jlong, include_profiles: jboolean) -> JString },
    core_method! { static fn ai_reset_config(owner: JObject, handle: jlong) -> jbyte[] },
    core_method! { static fn ai_set_llm_profile(owner: JObject, handle: jlong, profile: jbyte[]) -> jbyte[] },
    core_method! { static fn ai_set_default_llm_profile(owner: JObject, handle: jlong, profile_id: JString) -> jbyte[] },
    core_method! { static fn ai_set_mcp_server(owner: JObject, handle: jlong, server: jbyte[]) -> jbyte[] },
    core_method! { static fn ai_set_preset_actions(owner: JObject, handle: jlong, preset_id: JString, action_ids: jbyte[]) -> jbyte[] },
    core_method! { static fn ai_endpoint_problem(owner: JObject, handle: jlong, endpoint: JString) -> JString },
    core_method! { static fn ai_required_secret_refs(owner: JObject, handle: jlong, action_id: JString) -> jbyte[] },
    core_method! { static fn ai_action_info(owner: JObject, handle: jlong, action_id: JString) -> jbyte[] },
    core_method! { static fn ai_clear_grants(owner: JObject, handle: jlong) },
    core_method! { static fn resolve_approval(owner: JObject, handle: jlong, request_id: JString, decision: jint) -> jboolean },
    core_method! { static fn run_action_stream(owner: JObject, handle: jlong, call_id: jlong, task_id: JString, input: jbyte[], sink: JObject) -> jbyte[] },
    core_method! { static fn run_followup_stream(owner: JObject, handle: jlong, call_id: jlong, task_id: JString, parent_task_id: JString, question: JString, secrets: jbyte[], sink: JObject) -> JString },
    core_method! { static fn ai_test_llm_profile(owner: JObject, handle: jlong, call_id: jlong, profile_id: JString, secrets: jbyte[]) -> JString },
    core_method! { static fn ai_list_models(owner: JObject, handle: jlong, call_id: jlong, provider: JString, endpoint: JString, api_key: JString) -> jbyte[] },
    core_method! { static fn ai_llm_secret_refs(owner: JObject, handle: jlong, profile_id: JString) -> jbyte[] },
    core_method! { static fn agent_start(owner: JObject, handle: jlong, goal: JString, start_url: JString) -> jbyte[] },
    core_method! { static fn agent_step(owner: JObject, handle: jlong, call_id: jlong, task_id: JString, session_id: JString, snapshot_json: JString, secrets: jbyte[], sink: JObject) -> jbyte[] },
    core_method! { static fn agent_report(owner: JObject, handle: jlong, session_id: JString, ok: jboolean, result: JString) },
    core_method! { static fn agent_end(owner: JObject, handle: jlong, session_id: JString) -> jboolean },
    core_method! { static fn customize_secret_refs(owner: JObject, handle: jlong) -> jbyte[] },
    core_method! { static fn customize_propose(owner: JObject, handle: jlong, call_id: jlong, task_id: JString, instruction: JString, page_url: JString, page_title: JString, secrets: jbyte[], sink: JObject) -> jbyte[] },
    core_method! { static fn customize_preview_text(owner: JObject, handle: jlong, raw: JString) -> jbyte[] },
    core_method! { static fn customize_prompt(owner: JObject, handle: jlong, instruction: JString, page_url: JString, page_title: JString) -> jbyte[] },
    core_method! { static fn customize_apply(owner: JObject, handle: jlong, proposal_id: JString) -> JString },
    core_method! { static fn customize_discard(owner: JObject, handle: jlong, proposal_id: JString) -> jboolean },
    core_method! { static fn customize_undo(owner: JObject, handle: jlong) -> JString },
    core_method! { static fn customize_history(owner: JObject, handle: jlong) -> jbyte[] },
    core_method! { static fn site_rules(owner: JObject, handle: jlong) -> jbyte[] },
    core_method! { static fn site_rule_set_enabled(owner: JObject, handle: jlong, id: JString, enabled: jboolean) -> jboolean },
    core_method! { static fn site_rule_remove(owner: JObject, handle: jlong, id: JString) -> jboolean },
    core_method! { static fn site_injection(owner: JObject, handle: jlong, url: JString) -> jbyte[] },
    core_method! { static fn list_mcp_tools(owner: JObject, handle: jlong, call_id: jlong, server_id: JString, secrets: jbyte[]) -> jbyte[] },
    core_method! { static fn create(data_dir: JString, cache_dir: JString) -> jlong },
    core_method! { static fn free(handle: jlong) },
    core_method! { static fn cancel_call(call_id: jlong) },
];

use super::core_rt::{cancel_call, create, free};
