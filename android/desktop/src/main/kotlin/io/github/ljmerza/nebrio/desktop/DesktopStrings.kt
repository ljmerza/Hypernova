package io.github.ljmerza.nebrio.desktop

import io.github.ljmerza.nebrio.data.HostWords
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.Strings
import org.w3c.dom.Element
import java.io.InputStream
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app's strings, read from the phone's own res/values files, which the build puts in this app's
 * resources (desktop/build.gradle.kts), with this app's own words beside them. So there's one set of
 * words, and a key with no text fails a test (DesktopStringsTest) rather than a user.
 */
object DesktopStrings : Strings {
    private val strings = HashMap<String, String>()
    private val plurals = HashMap<String, Map<String, String>>()
    private val PHONE = Regex("""\b(this|This|the|The|your|Your) phone\b""")
    private val SCAN = Regex("""\bscan the (new )?code\b""")

    init {
        val loader = DesktopStrings::class.java.classLoader
        fun open(name: String): InputStream = checkNotNull(loader.getResourceAsStream(name)) { "no resource $name" }
        val index = open("res/values/index.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }
        for (name in index) read(open("res/values/$name"), ::forDesktop)
        // Last, so one of this app's own is never the phone's.
        read(open("desktop/strings_desktop.xml")) { it }
    }

    private fun read(from: InputStream, words: (String) -> String) {
        val builder = DocumentBuilderFactory.newInstance().apply {
            // Our own files, but an XML parser needn't fetch anything for them either.
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        val root = from.use { builder.parse(it) }.documentElement
        val items = root.childNodes
        for (i in 0 until items.length) {
            val e = items.item(i) as? Element ?: continue
            when (e.tagName) {
                "string" -> strings[e.getAttribute("name")] = words(decode(e.textContent))
                "plurals" -> {
                    val q = e.getElementsByTagName("item")
                    plurals[e.getAttribute("name")] = (0 until q.length).map { q.item(it) as Element }
                        .associate { it.getAttribute("quantity") to words(decode(it.textContent)) }
                }
            }
        }
    }

    /** A resource string's text as aapt compiles it: its escapes done, spaces collapsed outside double quotes (as the tests' XmlStrings). */
    fun decode(raw: String): String {
        val out = StringBuilder()
        var quoted = false
        var space = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '\\' && i + 1 < raw.length -> {
                    if (space) { if (out.isNotEmpty()) out.append(' '); space = false }
                    i++
                    when (val n = raw[i]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'u' -> { out.append(raw.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> out.append(n)
                    }
                }
                c == '"' -> quoted = !quoted
                !quoted && c.isWhitespace() -> space = true
                else -> {
                    if (space) { if (out.isNotEmpty()) out.append(' '); space = false }
                    out.append(c)
                }
            }
            i++
        }
        return out.toString()
    }


    /** The phone's words where they say what this isn't: "this phone" is this computer, and nothing here scans a code. */
    fun forDesktop(text: String): String {
        val noPhone = PHONE.replace(text) { m -> if (m.groupValues[1].first().isUpperCase()) "This computer" else "this computer" }
        return SCAN.replace(noPhone) { m -> "paste the ${m.groupValues[1]}link" }
    }

    /** A string by its resource name, for this app's screens ([Ui]) as for [Str]. */
    fun named(name: String): String = checkNotNull(strings[name]) { "no string $name" }

    fun has(name: String): Boolean = name in strings

    fun quantityNamed(name: String, quantity: Int): String {
        val q = checkNotNull(plurals[name]) { "no plurals $name" }
        return checkNotNull(q[if (quantity == 1) "one" else "other"] ?: q["other"]) { "no quantity for $name" }
    }

    fun hasPlural(name: String): Boolean = name in plurals

    override fun text(key: Str): String = named(key.name)

    override fun quantityText(key: Plural, quantity: Int): String = quantityNamed(key.name, quantity)

    override val locale: Locale get() = Locale.getDefault()

    /** This computer's own clock style, from its locale: there's no 12 or 24 hour setting a JVM can read. */
    override fun timePattern(withDay: Boolean): String {
        val time = (DateFormat.getTimeInstance(DateFormat.SHORT, locale) as? SimpleDateFormat)?.toPattern() ?: "HH:mm"
        return if (withDay) "EEE $time" else time
    }
}

/**
 * The words the screens use, by resource name. The names that are the phone's (res/values) and the ones
 * that are this app's alone (resources/desktop/strings_desktop.xml) are all here, so a test can check each
 * has its text, and a rename of the phone's fails there.
 */
@Suppress("EnumEntryName")
enum class Ui {
    let,
    refuse,
    group_review,
    group_needs,
    group_working,
    group_done,
    condition_active,
    condition_wants_you,
    condition_resting,
    condition_booting,
    condition_fault,
    condition_concluded,
    condition_computer_rebooted,
    condition_suspended,
    condition_logged_out,
    condition_no_plan,
    condition_on_freeze,
    condition_no_funds,
    tile_letting,
    tile_refusing,
    card_job_died,
    unable_contact,
    redo_now,
    reattempting_in,
    reattempting_now,
    diallog_lane_nearby,
    diallog_lane_base,
    diallog_outcome_declined,
    diallog_outcome_expiry,
    diallog_outcome_silent,
    diallog_outcome_no_naming,
    diallog_outcome_anchor_wrong,
    diallog_outcome_anchor_lapsed,
    diallog_outcome_tls,
    diallog_outcome_http,
    diallog_outcome_shut,
    diallog_outcome_broke,
    diallog_outcome_ok,
    diallog_outcome_skipped,
    welcome_heading,
    onb_title_add,
    welcome_insert_cue,
    welcome_enrol,
    enrol_active,
    enrol_broke,
    enrol_lapsed,
    enrol_shut,
    enrol_too_several,
    enrol_invalid_tether,
    enrol_return,
    enrol_caption,
    pair_offer_title,
    pair_offer_body,
    pair_offer_name,
    pair_offer_address,
    pair_offer_more,
    pair_offer_add,
    desk_pair_help,
    desk_pair_field,
    desk_pair_too_long,
    desk_bad_link_body,
    desk_expired_body,
    desk_closed_body,
    desk_too_many_body,
    desk_pair_another,
    desk_drop_folder,
    desk_link_linked,
    desk_link_connecting,
    desk_link_reconnecting,
    desk_link_offline,
    desk_link_gap_server,
    desk_link_gap_app,
    desk_gap_app_step,
    desk_link_unpaired,
    desk_stale,
    desk_unpaired_title,
    desk_unpaired_body,
    desk_pair_again,
    desk_no_sessions,
    desk_no_sessions_body,
    desk_ask_question,
    desk_ask_plan,
    desk_reply_below,
    desk_preview_on_phone,
    desk_agent_on_phone,
    desk_files_on_phone,
    enclose,
    desk_changes_pick,
    desk_review_open,
    desk_review_title,
    desk_review_loading,
    desk_review_failed,
    desk_review_not_repo,
    desk_review_no_record,
    desk_review_no_commits,
    desk_review_commit_one,
    desk_review_commits,
    desk_review_more_commits,
    desk_review_merges,
    desk_review_committed,
    desk_review_uncommitted,
    desk_review_nothing,
    desk_review_flag_title,
    desk_review_flag_protected,
    desk_review_flag_runs,
    desk_review_hidden,
    desk_review_beyond,
    desk_review_bring_heading,
    desk_review_folder,
    desk_review_folder_hint,
    desk_review_branch,
    desk_review_apply,
    desk_review_apply_hint,
    desk_review_new_branch,
    desk_review_new_branch_hint,
    desk_review_no_bring,
    desk_review_patch,
    desk_review_patch_hint,
    desk_review_patch_saved,
    desk_review_patch_none,
    desk_review_confirm_title,
    desk_review_confirm_yes,
    desk_review_done_apply,
    desk_review_done_branch,
    desk_files_pick,
    desk_pane_resize,
    desk_terminal_on_phone,
    desk_term_find,
    desk_term_find_hint,
    desk_term_older,
    desk_term_newer,
    desk_term_none,
    desk_term_count,
    desk_term_fill,
    desk_term_unfill,
    desk_term_close,
    desk_term_keys_here,
    desk_term_keys_window,
    desk_term_release,
    desk_term_paste_title,
    desk_term_paste_body,
    desk_term_paste_yes,
    desk_settings_on_phone,
    desk_agent_pages,
    desk_agent_claude_row,
    desk_agent_codex_row,
    desk_agent_raw_row,
    desk_skill_pick,
    desk_providers_pick,
    desk_mcp_pick,
    desk_plugin_pick,
    desk_unlist_detail,
    desk_unlisted_disconnected,
    desk_tips_on_phone,
    desk_diagram_note,
    request_cue,
    prompt_hint_ended,
    cue_computer_absent_upcoming,
    engine_cue_went_on,
    deliver,
    leap_newest,
    pulling_dialogue,
    blank_dialogue,
    redo_attempt,
    occupied_heading,
    occupied_detail,
    occupied_replace,
    occupied_putaway,
    link_open_title,
    link_open,
    link_copy,
    link_no_browser,
    st_enter_key,
    st_top_bar,
    st_enter_key_desc,
    st_enter_send,
    st_enter_newline,
    desk_answer_failed,
    desk_from_agent,
    desk_pane_none,
    desk_pane_gone,
    desk_pane_gone_body,
    desk_pane_in_history,
    desk_always_session,
    desk_always_project,
    desk_always_everywhere,
    desk_rules_row,
    desk_rules_for_claude,
    desk_rules_for_codex,
    desk_rules_claude,
    desk_rules_codex,
    as_rules,
    desk_new_defaults,
    desk_more_asks,
    desk_zoom,
    desk_zoom_auto,
    desk_settings,
    tally_heading,
    scheduled_title,
    servers_all,
    desk_open_folder,
    desk_folder_failed,
    desk_folder_copied,
    desk_alert_body,
    desk_alert_done,
    desk_alert_broke,
    desk_alert_update,
    desk_alert_note,
    desk_nc_master_off,
    desk_alerts_title,
    desk_alerts_tray,
    desk_alerts_no_tray,
    desk_alerts_only_open,
    desk_key_title,
    desk_key_none,
    desk_key_keychain,
    desk_key_file_down,
    desk_key_file_no_helper,
    desk_key_file_did_not_hold,
    desk_key_file_off,
    desk_key_file_note,
    desk_token_keychain,
    desk_token_file_down,
    desk_token_file_no_helper,
    desk_token_file_did_not_hold,
    desk_token_file_off,
    desk_token_file_note,
    desk_token_retry,
    desk_token_retrying,
    desk_wait_title,
    desk_wait_locked,
    desk_wait_gone,
    desk_wait_no_helper,
    desk_wait_off,
    desk_wait_forget,
    desk_wait_forget_note,
    unnamed_chat,
    shade_action,
    shade_action_bare,
    shade_inquiry,
    shade_inquiry_bare,
    shade_plan,
    shade_plan_bare,
    shade_from_worker,
    shade_from_a_worker,
    notif_server_from_agent,
    notif_server_from_an_agent,
    alert_heading_pending,
    alert_heading_wants_you,
    alert_heading_wrapped,
    alert_heading_fault,
    go_previous,
    abort,
    llm,
    level,
    level_caption_standard,
    level_caption_take,
    level_caption_plan,
    level_caption_auto,
    level_caption_bypass,
    level_caption_dont_query,
    engine_level_caption_look_only,
    engine_level_caption_can_amend,
    anthropic_agent,
    engine_worker_codex,
    workers_live,
    upcoming,
    st_top_bar_context,
    session_sheet_agents,
    session_sheet_agent,
    session_sheet_folder,
    session_sheet_runs_in,
    session_sheet_runs_terminal,
    session_sheet_runs_mac,
    session_sheet_runs_watched,
    session_sheet_started,
    session_sheet_running_for,
    session_sheet_ran_for,
    session_sheet_this_turn,
    session_sheet_last_activity,
    upcoming_caption,
    pending_amend,
    waiting_editing_label,
    pending_drop,
    pending_store,
    facts_since_now,
    chats,
    past,
    past_find,
    past_today,
    past_yesterday,
    past_no_match,
    home_search,
    home_no_match,
    filter_title,
    filter_button_on,
    filter_showing,
    filter_none,
    reader_narrow_clear,
    sort_title,
    sort_button_on,
    sort_within_groups,
    past_none_in,
    history_searching,
    history_partial,
    past_blank,
    past_trail,
    dismiss,
    session_rename,
    session_stop,
    session_remove,
    fresh_chat,
    workspace,
    request,
    request_fresh_cue,
    engine_request_fresh_cue,
    begin,
    booting,
    begin_computer_absent,
    starter_alter,
    starter_no_workspace,
    fresh_workspace,
    fresh_workspace_cue,
    fresh_workspace_creates,
    fresh_workspace_malformed,
    starter_employ_naming,
    starter_naming_it,
    starter_find_workspaces,
    starter_fresh_workspace_in,
    ns_browse,
    ns_browse_sub,
    starter_lately,
    starter_worktrees,
    starter_no_match,
    ns_folder_title,
    ns_folder_path,
    ns_folder_hidden,
    ns_folder_empty,
    ns_folder_truncated,
    ns_use_folder,
    ns_use_this_folder,
    parent_folder,
    pulling,
    level_heading_standard,
    level_heading_take,
    level_heading_plan,
    level_heading_auto,
    level_heading_bypass,
    level_standard_blurb,
    level_take_blurb,
    level_plan_blurb,
    level_auto_blurb,
    engine_level_look_only,
    engine_level_can_amend,
    engine_level_look_only_blurb,
    engine_level_can_amend_blurb,
    caution_kicker_auto,
    caution_kicker_bypass,
    caution_employ_bypass,
    level_bypass_blurb,
    forever,
    always_save,
    forever_means,
    always_confirm_title,
    always_scope_session_body,
    always_scope_project_body,
    always_scope_everywhere_body,
    caution_ai_mistakes,
    caution_employ_auto,
    caution_retain,
    reason_cap,
    reason_sevenday,
    reason_logged_out,
    reason_no_plan,
    reason_on_freeze,
    reason_funds,
    fresh_chat_runs_on,
    fresh_chat_reason,
    fresh_chat_put_backend,
    ns_no_agent_ready,
    debuglog_title,
    debuglog_switch,
    debuglog_off,
    debuglog_on_until,
    debuglog_holds,
    debuglog_crash_note,
    debuglog_size,
    debuglog_size_crash,
    debuglog_none,
    debuglog_send,
    debuglog_clear,
    debuglog_send_to,
    debuglog_sending,
    debuglog_sent,
    debuglog_copy_path,
    debuglog_copied,
    debuglog_too_old,
    debuglog_send_failed,
    debuglog_clear_q,
    debuglog_clear_body,
    debuglog_cleared,
    ;

    /** This word, as the computer on screen words things ([HostWords]). */
    fun text(): String = words(DesktopStrings.named(name))

    fun format(vararg args: Any?): String = String.format(DesktopStrings.locale, text(), *args)

    private fun words(text: String): String =
        if (HostWords.os == io.github.ljmerza.nebrio.data.Computer.LINUX) HostWords.swap(text) else text
}
