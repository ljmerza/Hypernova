package com.prudnikweb.hypernova.widget

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.github.takahirom.roborazzi.captureRoboImage
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Question
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.TermLink
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.data.WApproval
import com.prudnikweb.hypernova.widget.rules.StableIds
import org.junit.After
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

    private fun session(id: String, name: String, project: String, createdAt: Long, menu: TermMenu? = null) = Session(
        hex = id.take(2), id = id, name = name, project = project, state = SessionState.NeedsYou, model = "opus", mode = "default",
        activity = "Waiting for you to pick a model", updatedAt = createdAt, createdAt = createdAt, menu = menu,
        term = if (menu != null) TermLink("t-$id", 0, 1) else null,
    )

    private fun tool(id: String, sid: String, at: Long, tool: String, input: Map<String, String>, summary: String) = WApproval(
        id = id, sessionId = sid, createdAt = at, expiresAt = null, kind = "tool", toolName = tool, summary = summary,
        input = input, reason = null, canAlways = true, questions = emptyList(), plan = null,
    )

    private val dialog = TermMenu(
        id = "m1", title = "Bash command", body = listOf("Do you want to proceed?"),
        options = listOf(TermMenu.Option("Yes", null, false), TermMenu.Option("No", null, false)),
        cursor = 0, more = false, cancel = true, alt = null,
        permission = TermMenu.Permission("Bash command", "./gradlew assembleDebug", "Do you want to proceed?"),
    )

    private fun model(): WidgetModel {
        val lab = WidgetModel.Source(
            "lab", "lab-box", LinkState.Connected, true,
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
                WApproval(
                    id = "a5", sessionId = "s5", createdAt = 5, expiresAt = null, kind = "question", toolName = "AskUserQuestion",
                    summary = "Which chart library should the dashboard use?", input = emptyMap(), reason = null, canAlways = false,
                    questions = listOf(Question("Which chart library should the dashboard use?", "Charts", false, emptyList())), plan = null,
                ),
            ),
        )
        val away = WidgetModel.Source(
            "away", "studio", LinkState.Offline, true,
            listOf(session("s9", "Resize the thumbnails", "photos", 9)),
            listOf(tool("b1", "s9", 9, "Bash", mapOf("command" to "npm run thumbs"), "Bash: npm run thumbs")),
        )
        return WidgetModel.of(listOf(lab, away), live = true, answering = mapOf("a3" to WidgetModel.Answering.Denying))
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
                    is ListItem.ServerLine -> WidgetViews.serverLine(ctx, item)
                    is ListItem.SessionRow -> WidgetViews.sessionRow(ctx, item)
                }.apply(ctx, parent)
            }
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
        val nothing = WidgetModel(paired = true, live = false, known = true, groups = emptyList(), offline = listOf("studio"), updatedAt = MARCH_14)
        sized("widget_empty_offline") { WidgetViews.build(ctx, 1, nothing).apply(ctx, it) }
        sized("widget_empty_unpaired") { WidgetViews.build(ctx, 1, WidgetModel.unpaired()).apply(ctx, it) }
    }

    private companion object {
        /** A fixed time long past, so "Last updated" reads as a date that doesn't move: 2026-03-14 12:00 UTC. */
        const val MARCH_14 = 1_773_489_600_000L
    }

    @Test fun thePickersPreview() {
        sized("widget_preview") { host.layoutInflater.inflate(R.layout.widget_preview, it, false) }
    }
}
