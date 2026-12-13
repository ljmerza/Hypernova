package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.WorkspacePick.Sort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPickGroupsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun p(path: String, hoursAgo: Long?, name: String = path.trimEnd('/').substringAfterLast('/')) =
        Workspace(path, name, hoursAgo?.let { now - it * hour }, 1)

    private fun shape(groups: List<WorkspacePick.Band>) = groups.map { Triple(it.category, it.caption, it.workspaces.map { p -> p.name }) }

    private fun assertEachOnce(input: List<Workspace>, groups: List<WorkspacePick.Band>) {
        val out = groups.flatMap { it.workspaces }
        assertEquals(input.size, out.size)
        assertEquals(input.toSet(), out.toSet())
    }

    private val example = listOf(
        p("/Users/me/Programming/hypernova", 0),
        p("/Users/me/Programming/inkwell", 1),
        p("/Users/me/Documents/programming/eventide_labs/field-notes-stt", 2, "Hypernotes"),
        p("/Users/me/Programming/hypernova/.claude/worktrees/new-session", 3),
        p("/Users/me/Programming/Sandbox/route-glow", 4),
        p("/Users/me/Programming/Sandbox/weather-glance", 300),
        p("/Users/me/Programming/budget-tracker", 500),
        p("/Users/me/Programming/accessibility-audit", 400),
        p("/Users/me/Programming/hypernova/.claude/worktrees/drawn-ui", 30),
        p("/Users/me/Documents/programming/eventide_labs/hyperlist", 200, "Hyperlist"),
        p("/Users/me/dotfiles", 150),
        p("/Users/me/Programming/never-run", null),
    )

    @Test fun theExample() {
        val g = WorkspacePick.bands(example, "/Users/me/Programming")
        assertEquals(
            listOf(
                Triple(Sort.Latest, null, listOf("hypernova", "inkwell", "Hypernotes", "new-session", "route-glow")),
                Triple(Sort.Top, "~/Programming", listOf("accessibility-audit", "budget-tracker", "never-run")),
                Triple(Sort.Checkouts, "hypernova", listOf("drawn-ui")),
                Triple(Sort.Directory, "~", listOf("dotfiles")),
                Triple(Sort.Directory, "~/Documents/programming/eventide_labs", listOf("Hyperlist")),
                Triple(Sort.Directory, "~/Programming/Sandbox", listOf("weather-glance")),
            ),
            shape(g),
        )
        assertEachOnce(example, g)
    }

    @Test fun exampleInputOrderDoesNotMatter() {
        val g = WorkspacePick.bands(example.reversed(), "/Users/me/Programming")
        assertEquals(shape(WorkspacePick.bands(example, "/Users/me/Programming")), shape(g))
    }

    @Test fun rootWithTrailingSlash() {
        assertEquals(shape(WorkspacePick.bands(example, "/Users/me/Programming")), shape(WorkspacePick.bands(example, "/Users/me/Programming/")))
        assertEquals(shape(WorkspacePick.bands(example, "/Users/me/Programming")), shape(WorkspacePick.bands(example, "/Users/me/Programming///")))
    }

    @Test fun rootNull() {
        val g = WorkspacePick.bands(example, null)
        assertTrue(g.none { it.category == Sort.Top })
        assertEquals(
            listOf(
                Triple(Sort.Latest, null, listOf("hypernova", "inkwell", "Hypernotes", "new-session", "route-glow")),
                Triple(Sort.Checkouts, "hypernova", listOf("drawn-ui")),
                Triple(Sort.Directory, "~", listOf("dotfiles")),
                Triple(Sort.Directory, "~/Documents/programming/eventide_labs", listOf("Hyperlist")),
                Triple(Sort.Directory, "~/Programming/Sandbox", listOf("weather-glance")),
                Triple(Sort.Directory, "~/Programming", listOf("accessibility-audit", "budget-tracker", "never-run")),
            ),
            shape(g),
        )
        assertEachOnce(example, g)
    }

    @Test fun noRecentWhenNothingActive() {
        val ps = listOf(p("/srv/b", null), p("/srv/a", null), p("/opt/c", null))
        val g = WorkspacePick.bands(ps, "/srv")
        assertEquals(
            listOf(
                Triple(Sort.Top, "/srv", listOf("a", "b")),
                Triple(Sort.Directory, "/opt", listOf("c")),
            ),
            shape(g),
        )
    }

    @Test fun empty() {
        assertEquals(emptyList<WorkspacePick.Band>(), WorkspacePick.bands(emptyList(), "/srv"))
    }

    @Test fun moreThanFiveActive() {
        val ps = (1..8).map { p("/srv/p$it", it.toLong()) }
        val g = WorkspacePick.bands(ps, "/srv")
        assertEquals(Sort.Latest, g[0].category)
        assertEquals(listOf("p1", "p2", "p3", "p4", "p5"), g[0].workspaces.map { it.name })
        assertEquals(Triple(Sort.Top, "/srv", listOf("p6", "p7", "p8")), shape(g)[1])
        assertEquals(2, g.size)
        assertEachOnce(ps, g)
    }

    @Test fun recentTiesKeepInputOrder() {
        val ps = listOf(p("/a/z", 1), p("/a/y", 1), p("/a/x", 0))
        assertEquals(listOf("x", "z", "y"), WorkspacePick.bands(ps, null)[0].workspaces.map { it.name })
    }

    @Test fun worktreeLabel() {
        val ps = (1..5).map { p("/x/r$it", it.toLong()) } + listOf(
            p("/Users/me/code/app/.claude/worktrees/feat", 50),
            p("/Users/me/code/app/.claude/worktrees/feat/.claude/worktrees/deeper", 60),
            p("/Users/me/code/app/.claude/worktreesX", 70),
        )
        val g = WorkspacePick.bands(ps, "/Users/me/code")
        val wt = g.filter { it.category == Sort.Checkouts }
        assertEquals(1, wt.size)
        assertEquals("app", wt[0].caption)
        assertEquals(listOf("deeper", "feat"), wt[0].workspaces.map { it.name })
        // Not a worktree: lives in ~/code/app/.claude
        assertTrue(g.any { it.category == Sort.Directory && it.caption == "~/code/app/.claude" })
    }

    @Test fun worktreeAndFolderWithSameLabelAreDifferentGroups() {
        val ps = listOf(p("/x/hypernova/.claude/worktrees/w", null), p("/hypernova/k", null))
        val g = WorkspacePick.bands(ps, null)
        // Equal activity (0): by label in plain string order ("/" before "h").
        assertEquals(listOf(Sort.Directory to "/hypernova", Sort.Checkouts to "hypernova"), g.map { it.category to it.caption })
    }

    @Test fun equalActivityAndLabelKeepInputOrder() {
        // A worktree of a top-level "/" project and a top-level project both get the label "/".
        val ps = listOf(p("/.claude/worktrees/w", null), p("/srv", null))
        val g = WorkspacePick.bands(ps, null)
        assertEquals(listOf(Sort.Checkouts to "/", Sort.Directory to "/"), g.map { it.category to it.caption })
        assertEquals(listOf(Sort.Directory to "/", Sort.Checkouts to "/"), WorkspacePick.bands(ps.reversed(), null).map { it.category to it.caption })
    }

    @Test fun otherGroupsByActivityThenLabelThenInput() {
        val ps = (1..5).map { p("/r/r$it", it.toLong()) } + listOf(
            p("/zeta/a", 100),
            p("/alpha/a", 100),
            p("/old/a", 900),
            p("/new/a", 10),
            p("/never2/a", null),
            p("/never1/a", null),
            p("/root/q", 1000),
        )
        val g = WorkspacePick.bands(ps, "/root")
        assertEquals(
            listOf("/root", "/new", "/alpha", "/zeta", "/old", "/never1", "/never2"),
            g.drop(1).map { it.caption },
        )
    }

    @Test fun groupActivityIsItsNewestProject() {
        val ps = (1..5).map { p("/r/r$it", it.toLong()) } + listOf(
            p("/b/old", 900), p("/b/fresh", 6), p("/a/mid", 50),
        )
        val g = WorkspacePick.bands(ps, null)
        assertEquals(listOf("/b", "/a"), g.drop(1).map { it.caption })
        assertEquals(listOf("fresh", "old"), g[1].workspaces.map { it.name })
    }

    @Test fun insideByNameIgnoringCaseThenPath() {
        val ps = listOf(p("/s/z", null, "beta"), p("/s/y", null, "Alpha"), p("/s/x", null, "alpha"), p("/s/w", null, "Gamma"))
        assertEquals(listOf("/s/x", "/s/y", "/s/z", "/s/w"), WorkspacePick.bands(ps, "/s")[0].workspaces.map { it.location })
    }

    @Test fun projectsAtTopLevelGoUnderSlash() {
        val ps = listOf(p("/srv", null), p("/Users/me", null))
        val g = WorkspacePick.bands(ps, null)
        assertEquals(listOf(Triple(Sort.Directory, "/", listOf("me", "srv"))), shape(g))
    }

    @Test fun recentPathRemovesDuplicatesFromRest() {
        val ps = listOf(p("/a/x", 1), p("/a/x", null, "dup"), p("/a/y", null))
        val g = WorkspacePick.bands(ps, null)
        assertEquals(listOf(Triple(Sort.Latest, null, listOf("x")), Triple(Sort.Directory, "/a", listOf("y"))), shape(g))
    }

    // ---- Change 5: withPicks

    private val devProjects = listOf(
        Workspace("/srv/dev/app", "App", now - 10 * hour, 3),
        Workspace("/srv/dev/api", "api", now - 2 * hour, 2),
        Workspace("/srv/dev/web", "web", null, 0),
        Workspace("/srv/dev/docs", "docs", now - 50 * hour, 1),
    )

    @Test fun change5WithPicksNone() {
        assertTrue(WorkspacePick.withPicks(devProjects, emptyMap()) === devProjects)
        assertEquals(emptyList<Workspace>(), WorkspacePick.withPicks(emptyList(), emptyMap()))
    }

    @Test fun change5WithPicksListedProjectNewerOlderAndNone() {
        val picks = linkedMapOf(
            "/srv/dev/app" to now - 1 * hour, // newer than its own time
            "/srv/dev/api" to now - 5 * hour, // older than its own time
            "/srv/dev/web" to now - 3 * hour, // it has none
        )
        val got = WorkspacePick.withPicks(devProjects, picks)
        assertEquals(
            listOf(
                Workspace("/srv/dev/app", "App", now - 1 * hour, 3),
                Workspace("/srv/dev/api", "api", now - 2 * hour, 2),
                Workspace("/srv/dev/web", "web", now - 3 * hour, 0),
                Workspace("/srv/dev/docs", "docs", now - 50 * hour, 1),
            ),
            got,
        )
    }

    @Test fun change5WithPicksUnlistedFoldersJoinAfterInPicksOrder() {
        val picks = linkedMapOf(
            "/srv/dev/new-one" to now - 1 * hour,
            "/srv/dev/api" to now - 2 * hour,
            "/srv/dev/tools/" to now - 4 * hour,
        )
        val got = WorkspacePick.withPicks(devProjects, picks)
        assertEquals(devProjects, got.take(4))
        assertEquals(
            listOf(
                Workspace("/srv/dev/new-one", "new-one", now - 1 * hour, 0),
                Workspace("/srv/dev/tools/", "tools", now - 4 * hour, 0),
            ),
            got.drop(4),
        )
    }

    @Test fun change5BandsShowAnUnlistedPickInLatestByItsTime() {
        val picks = linkedMapOf("/srv/dev/new-one" to now - 5 * hour)
        val g = WorkspacePick.bands(WorkspacePick.withPicks(devProjects, picks), "/srv/dev")
        assertEquals(
            listOf(
                Triple(Sort.Latest, null, listOf("api", "new-one", "App", "docs")),
                Triple(Sort.Top, "/srv/dev", listOf("web")),
            ),
            shape(g),
        )
        // And never picked, it isn't there at all.
        assertEquals(
            listOf(Triple(Sort.Latest, null, listOf("api", "App", "docs")), Triple(Sort.Top, "/srv/dev", listOf("web"))),
            shape(WorkspacePick.bands(devProjects, "/srv/dev")),
        )
    }

    @Test fun change5BandsPickedProjectMovesUpInLatest() {
        val picks = linkedMapOf("/srv/dev/docs" to now - 1 * hour, "/srv/dev/web" to now - 20 * hour)
        val g = WorkspacePick.bands(WorkspacePick.withPicks(devProjects, picks), "/srv/dev")
        assertEquals(listOf(Triple(Sort.Latest, null, listOf("docs", "api", "App", "web"))), shape(g))
    }

    @Test fun change5FirstPickFindsAnUnlistedPickAsLast() {
        val picks = linkedMapOf("/srv/dev/new-one" to now - 100 * hour)
        assertEquals("/srv/dev/api", WorkspacePick.firstPick(devProjects, null, "/srv/dev/new-one"))
        val with = WorkspacePick.withPicks(devProjects, picks)
        assertEquals("/srv/dev/new-one", WorkspacePick.firstPick(with, null, "/srv/dev/new-one"))
        assertEquals("/srv/dev/new-one", WorkspacePick.firstPick(with, "new-one", null))
        // Newest-active rule sees a pick's time too.
        val newest = WorkspacePick.withPicks(devProjects, linkedMapOf("/srv/dev/new-one" to now))
        assertEquals("/srv/dev/new-one", WorkspacePick.firstPick(newest, null, "/srv/dev/gone"))
    }
}
