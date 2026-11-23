package com.prudnikweb.hypernova.ui.tips

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.prudnikweb.hypernova.R

/*
 * Settings › Hidden gestures (owner, 2026-11-16; docs/DECISIONS.md, "Hidden gestures, a tips page"): every hold, swipe,
 * pinch and tap that nothing on the screen shows, each with a picture of the real screen and the place outlined.
 *
 * The pictures are cut from the phone's own screenshot tests (app/src/test/snapshots) by scripts/tips-pictures.py, as
 * android/app/src/test/tips-pictures.json says, and TipPicturesTest fails the build when a screenshot under a picture
 * has changed since it was cut: re-cut them (`python3 -I scripts/tips-pictures.py cut`) and look at the page's picture.
 */

/** A picture cut from a screenshot test: its drawable ([file] in res/drawable-nodpi) and what TalkBack says of it. */
internal enum class TipPicture(val file: String, @DrawableRes val res: Int, @StringRes val said: Int) {
    HomeBar("tip_home_bar", R.drawable.tip_home_bar, R.string.tip_pic_home_bar),
    HomeCards("tip_home_cards", R.drawable.tip_home_cards, R.string.tip_pic_home_cards),
    HomeNotice("tip_home_notice", R.drawable.tip_home_notice, R.string.tip_pic_home_notice),
    History("tip_history", R.drawable.tip_history, R.string.tip_pic_history),
    ChatTop("tip_chat_top", R.drawable.tip_chat_top, R.string.tip_pic_chat_top),
    ChatCode("tip_chat_code", R.drawable.tip_chat_code, R.string.tip_pic_chat_code),
    ChatWaiting("tip_chat_waiting", R.drawable.tip_chat_waiting, R.string.tip_pic_chat_waiting),
    BoxTyped("tip_box_typed", R.drawable.tip_box_typed, R.string.tip_pic_box),
    BoxEmpty("tip_box_empty", R.drawable.tip_box_empty, R.string.tip_pic_box),
    Attach("tip_attach", R.drawable.tip_attach, R.string.tip_pic_attach),
    SheetTabs("tip_sheet_tabs", R.drawable.tip_sheet_tabs, R.string.tip_pic_sheet),
    SheetTop("tip_sheet_top", R.drawable.tip_sheet_top, R.string.tip_pic_sheet),
    NewSession("tip_new_session", R.drawable.tip_new_session, R.string.tip_pic_new),
    Viewer("tip_viewer", R.drawable.tip_viewer, R.string.tip_pic_viewer),
    TerminalKey("tip_terminal_key", R.drawable.tip_terminal_key, R.string.tip_pic_terminal_key),
    Banner("tip_banner", R.drawable.tip_banner, R.string.tip_pic_banner),
    About("tip_about", R.drawable.tip_about, R.string.tip_pic_about),
}

/** Where a tip's place is in its picture, in the picture's own pixels: left, top, right, bottom. */
internal data class TipMark(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The page's groups, in their order. */
internal enum class TipGroup(@StringRes val title: Int) {
    Home(R.string.tips_group_home),
    Session(R.string.tips_group_session),
    Box(R.string.tips_group_box),
    Sheet(R.string.tips_group_sheet),
    NewSession(R.string.tips_group_new),
    Files(R.string.tips_group_files),
    Terminal(R.string.tips_group_terminal),
    Anywhere(R.string.tips_group_anywhere),
    Settings(R.string.tips_group_settings),
}

/** One tip: what to do and what happens ([words]), with its [picture] and the place in it ([mark]). [id] is what's kept as seen. */
internal class Tip(val id: String, val group: TipGroup, @StringRes val words: Int, val picture: TipPicture, val mark: TipMark)

internal object Tips {
    /** Every tip, in the page's order. A new one here brings Home's note back (TipsSeen): give it a new [Tip.id]. */
    val all: List<Tip> = listOf(
        Tip("home-menu", TipGroup.Home, R.string.tip_home_menu, TipPicture.HomeCards, TipMark(12, 160, 366, 260)),
        Tip("home-swipe", TipGroup.Home, R.string.tip_home_swipe, TipPicture.HomeCards, TipMark(12, 437, 366, 536)),
        Tip("home-fold", TipGroup.Home, R.string.tip_home_fold, TipPicture.HomeCards, TipMark(6, 4, 372, 40)),
        Tip("home-server", TipGroup.Home, R.string.tip_home_server, TipPicture.HomeBar, TipMark(306, 16, 370, 56)),
        Tip("home-logo", TipGroup.Home, R.string.tip_home_logo, TipPicture.HomeBar, TipMark(6, 14, 44, 56)),
        Tip("home-notice", TipGroup.Home, R.string.tip_home_notice, TipPicture.HomeNotice, TipMark(16, 18, 572, 212)),
        Tip("history-resume", TipGroup.Home, R.string.tip_history_resume, TipPicture.History, TipMark(12, 42, 366, 135)),
        Tip("chat-band", TipGroup.Session, R.string.tip_chat_band, TipPicture.ChatTop, TipMark(2, 58, 376, 104)),
        Tip("chat-message", TipGroup.Session, R.string.tip_chat_message, TipPicture.ChatTop, TipMark(4, 168, 374, 198)),
        Tip("chat-rewind", TipGroup.Session, R.string.tip_chat_rewind, TipPicture.ChatTop, TipMark(4, 132, 374, 164)),
        Tip("chat-code", TipGroup.Session, R.string.tip_chat_code, TipPicture.ChatCode, TipMark(36, 20, 572, 100)),
        Tip("chat-waiting", TipGroup.Session, R.string.tip_chat_waiting, TipPicture.ChatWaiting, TipMark(4, 60, 584, 165)),
        Tip("box-later", TipGroup.Box, R.string.tip_box_later, TipPicture.BoxTyped, TipMark(318, 8, 368, 58)),
        Tip("box-voice", TipGroup.Box, R.string.tip_box_voice, TipPicture.BoxEmpty, TipMark(318, 8, 368, 58)),
        Tip("box-server-files", TipGroup.Box, R.string.tip_box_server_files, TipPicture.Attach, TipMark(196, 66, 366, 114)),
        Tip("sheet-btw", TipGroup.Sheet, R.string.tip_sheet_btw, TipPicture.SheetTabs, TipMark(116, 58, 170, 98)),
        Tip("new-later", TipGroup.NewSession, R.string.tip_new_later, TipPicture.NewSession, TipMark(446, 112, 573, 182)),
        Tip("files-zoom", TipGroup.Files, R.string.tip_files_zoom, TipPicture.Viewer, TipMark(2, 100, 376, 250)),
        Tip("term-zoom", TipGroup.Terminal, R.string.tip_term_zoom, TipPicture.TerminalKey, TipMark(326, 6, 370, 50)),
        Tip("term-scroll", TipGroup.Terminal, R.string.tip_term_scroll, TipPicture.TerminalKey, TipMark(326, 6, 370, 50)),
        Tip("any-banner", TipGroup.Anywhere, R.string.tip_any_banner, TipPicture.Banner, TipMark(10, 10, 578, 150)),
        Tip("any-pull", TipGroup.Anywhere, R.string.tip_any_pull, TipPicture.SheetTop, TipMark(250, 78, 340, 108)),
        Tip("settings-build", TipGroup.Settings, R.string.tip_settings_build, TipPicture.About, TipMark(10, 32, 368, 88)),
    )

    val ids: Set<String> get() = all.mapTo(LinkedHashSet()) { it.id }
}
