package com.prudnikweb.hypernova.widget

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.github.takahirom.roborazzi.captureRoboImage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Inquiry
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.widget.rules.StableIds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The widget as the launcher draws it, at the owner's small text size (0.85) on a 4-cell-wide widget: its rows of
 * every kind, its empty states and the picker's preview. Pictures in app/src/test/snapshots/widget_*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w392dp-h1800dp-hdpi")
class WidgetPictureTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private lateinit var host: Activity

    private val zone = java.util.TimeZone.getDefault()

    @After fun tearDown() = java.util.TimeZone.setDefault(zone)

    @Before fun setUp() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        RuntimeEnvironment.setFontScale(0.85f)
        host = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun session(id: String, name: String, project: String, createdAt: Long, menu: Dialog? = null) = Chat(
        tag = id.take(2), ref = id, name = name, workspace = project, condition = ChatState.NeedsYou, llm = "opus", permissionLevel = "default",
        busyWith = "Waiting for you to pick a model", touchedTime = createdAt, madeTime = createdAt, dialog = menu,
        tty = if (menu != null) TtyLine("t-$id", 0, 1) else null,
    )

    private fun tool(id: String, sid: String, at: Long, tool: String, input: Map<String, String>, summary: String) = PermitRecord(
        ref = id, chatRef = sid, madeTime = at, lapseTime = null, category = "call", function = tool, gist = summary,
        toolArgs = input, cause = null, canRemember = true, inquiries = emptyList(), proposal = null,
    )

    private val dialog = Dialog(
        ref = "m1", heading = "Bash command", mainText = listOf("Do you want to proceed?"),
        alternatives = listOf(Dialog.Choice("Yes", null, false), Dialog.Choice("No", null, false)),
        caret = 0, beyondShown = false, backOut = true, alternate = null,
        permission = Dialog.Permission("Bash command", "./gradlew assembleDebug", "Do you want to proceed?"),
    )

    private fun model(): WidgetState {
        val lab = WidgetState.Source(
            "lab", "lab-box", ReachState.Connected, true,
            listOf(
                session("s1", "Tidy the release notes", "notes-site", 1),
                session("s2", "Rotate the build keys", "infra", 2),
                session("s3", "", "tiles", 3),
                session("s4", "Package the desktop app", "desktop", 4, menu = dialog),
                session("s5", "Choose a chart library", "dash", 5),
                session("s6", "Wait on the model picker", "web", 6),
            ),
            listOf(
                tool("a1", "s1", 1, "Bash", mapOf("command" to "git add -A && git commit -m 'notes for 2.3'"), "Bash: git commit"),
                tool("a2", "s2", 2, "Bash", mapOf("command" to "curl -u deploy:pa55word https://ci.example/rotate"), "Bash: curl"),
                tool("a4", "s1", 4, "Bash", mapOf("command" to "git push"), "Bash: git push"),
                tool("a3", "s3", 3, "Edit", mapOf("file_path" to "/srv/tiles/src/Grid.kt"), "Edit: Grid.kt"),
                PermitRecord(
                    ref = "a5", chatRef = "s5", madeTime = 5, lapseTime = null, category = "inquiry", function = "AskUserQuestion",
                    gist = "Which chart library should the dashboard use?", toolArgs = emptyMap(), cause = null, canRemember = false,
                    inquiries = listOf(Inquiry("Which chart library should the dashboard use?", "Charts", false, emptyList())), proposal = null,
                ),
            ),
        )
        val away = WidgetState.Source(
            "away", "studio", ReachState.Offline, true,
            listOf(session("s9", "Resize the thumbnails", "photos", 9)),
            listOf(tool("b1", "s9", 9, "Bash", mapOf("command" to "npm run thumbs"), "Bash: npm run thumbs")),
        )
        return WidgetState.of(listOf(lab, away), live = true, answering = mapOf("a3" to WidgetState.Replying.Denying))
    }

    /** The card with [children] stacked in it, as wide as a 4-cell widget. */
    private fun card(name: String, children: (ViewGroup) -> List<View>) {
        val card = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.widget_card)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        children(card).forEach { v ->
            card.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        val frame = FrameLayout(host).apply { setBackgroundColor(0xFF33363F.toInt()); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        frame.addView(card, FrameLayout.LayoutParams(dp(340), ViewGroup.LayoutParams.WRAP_CONTENT))
        host.setContentView(frame)
        frame.captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test fun rowsOfEveryKind() {
        val m = model()
        card("widget_rows") { parent ->
            m.items(StableIds()).map { item ->
                when (item) {
                    is ListItem.ServerLine -> WidgetDrawing.serverLine(ctx, item)
                    is ListItem.SessionRow -> WidgetDrawing.sessionRow(ctx, item)
                }.apply(ctx, parent)
            }
        }
    }

    /**
     * Every tool's row offers Deny and Allow, its command cut to two lines or masked (owner, 2026-11-18, "Alerts always
     * offer Allow"): a long command, one with a secret, and the terminal's dialog with a long one. None has Open.
     */
    @Test fun aCutOrMaskedCommandHasDenyAndAllow() {
        val long = "cd /srv/tiles && ./gradlew --no-daemon clean assembleRelease && ./scripts/upload.sh --all --verbose " +
            "--retries 3 && ./scripts/notify.sh --channel releases --message 'tiles " + "x".repeat(300) + "'"
        val longDialog = dialog.copy(
            ref = "m2",
            permission = Dialog.Permission("Bash command", "./gradlew " + ":app:assembleRelease ".repeat(25), "Do you want to proceed?"),
        )
        val lab = WidgetState.Source(
            "lab", "lab-box", ReachState.Connected, true,
            listOf(
                session("s1", "Ship the tiles", "tiles", 1),
                session("s2", "Migrate the database", "infra", 2),
                session("s3", "Package the desktop app", "desktop", 3, menu = longDialog),
            ),
            listOf(
                tool("a1", "s1", 1, "Bash", mapOf("command" to long), "Bash: cd /srv/tiles"),
                tool("a2", "s2", 2, "Bash", mapOf("command" to "DB_PASSWORD=Zq9xLm2Pw8Kd ./migrate.sh --up"), "Bash: ./migrate.sh"),
            ),
        )
        val m = WidgetState.of(listOf(lab), live = true)
        val rows = m.groups.single().rows.associateBy { it.sessionId }
        for (id in listOf("s1", "s2", "s3")) {
            val r = rows.getValue(id)
            assertFalse("$id isn't whole", r.whole)
            assertTrue("$id has Deny", r.deny)
            assertTrue("$id has Allow", r.allow)
        }
        assertFalse(rows.getValue("s2").detail.contains("Zq9xLm2Pw8Kd"))
        val drawn = ArrayList<View>()
        card("widget_rows_allow") { parent ->
            m.items(StableIds()).map { item ->
                when (item) {
                    is ListItem.ServerLine -> WidgetDrawing.serverLine(ctx, item)
                    is ListItem.SessionRow -> WidgetDrawing.sessionRow(ctx, item)
                }.apply(ctx, parent).also { if (item is ListItem.SessionRow) drawn += it }
            }
        }
        assertEquals(3, drawn.size)
        for (v in drawn) {
            assertEquals(View.VISIBLE, v.findViewById<View>(R.id.n_deny).visibility)
            assertEquals(View.VISIBLE, v.findViewById<View>(R.id.n_allow).visibility)
            assertEquals(View.GONE, v.findViewById<View>(R.id.n_open).visibility)
            assertEquals(2, v.findViewById<android.widget.TextView>(R.id.n_command).maxLines)
        }
    }

    /** [view] (a whole widget, with its own card) at a 4 by 3 cell widget's size, on a wallpaper-grey ground. */
    private fun sized(name: String, view: (ViewGroup) -> View) {
        val frame = FrameLayout(host).apply { setBackgroundColor(0xFF33363F.toInt()); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        frame.addView(view(frame), FrameLayout.LayoutParams(dp(340), dp(270)))
        host.setContentView(frame)
        frame.captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test fun emptyStates() {
        val nothing = WidgetState(paired = true, live = false, known = true, groups = emptyList(), offline = listOf("studio"), updatedAt = MARCH_14)
        sized("widget_empty_offline") { WidgetDrawing.build(ctx, 1, nothing).apply(ctx, it) }
        sized("widget_empty_unpaired") { WidgetDrawing.build(ctx, 1, WidgetState.unpaired()).apply(ctx, it) }
    }

    private companion object {
        /** A fixed time long past, so "Last updated" reads as a date that doesn't move: 2026-03-14 12:00 UTC. */
        const val MARCH_14 = 1_773_489_600_000L
    }

    @Test fun thePickersPreview() {
        sized("widget_preview") { host.layoutInflater.inflate(R.layout.widget_preview, it, false) }
    }
}
