package com.prudnikweb.hypernova.ui.components

/**
 * What the in-app banner shows and offers for an ask in place of the notice's own words (owner, 2026-11-17;
 * docs/DECISIONS.md, "Short Needs-you alerts"): the "Needs you" tag with [head] beside it, [line] under them, and Deny
 * with Allow, or Deny with Open, or Open alone. The app's root builds it ([com.prudnikweb.hypernova.ui.needsYouAsk]);
 * [NoticeHost] draws it with the notice whose id is [noticeId].
 */
class NoticeAsk(
    /** The `Notice.id` this belongs to: drawn only while that notice is the banner's. */
    val noticeId: String,
    /** Beside the tag: the session and the tool, "Nebrio · Bash"; may be empty. */
    val head: String,
    /** What it asks: the whole command when [whole], else a masked summary on one line, drawn in at most two lines. */
    val line: String,
    /** [line] is the whole command, exactly as it will run: drawn in full, and the only case with Allow. */
    val whole: Boolean,
    /** What TalkBack hears for the banner: the tag's word, the head and the line as shown. */
    val said: String,
    /** Deny: answers the ask and says whether the computer took it. Null: no Deny. */
    val deny: (suspend () -> Boolean)?,
    /** Allow: the same. Null: no Allow, and Open in its place. Never given unless [whole]. */
    val allow: (suspend () -> Boolean)?,
)
