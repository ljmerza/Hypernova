package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ProjectPick.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPickGroupsTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun p(path: String, hoursAgo: Long?, name: String = path.trimEnd('/').substringAfterLast('/')) =
        Project(path, name, hoursAgo?.let { now - it * hour }, 1)

    private fun shape(groups: List<ProjectPick.Group>) = groups.map { Triple(it.kind, it.label, it.projects.map { p -> p.name }) }

    private fun assertEachOnce(input: List<Project>, groups: List<ProjectPick.Group>) {
        val out = groups.flatMap { it.projects }
        assertEquals(input.size, out.size)
        assertEquals(input.toSet(), out.toSet())
    }

    private val example = listOf(
        p("/Users/me/Programming/hypernova", 0),
        p("/Users/me/Programming/0stems", 1),
        p("/Users/me/Documents/programming/even_realities/g2-local-stt", 2, "Hyperscribe"),
        p("/Users/me/Programming/hypernova/.claude/worktrees/new-session", 3),
        p("/Users/me/Programming/Sandbox/route-glow", 4),
        p("/Users/me/Programming/Sandbox/weather-glance", 300),
        p("/Users/me/Programming/budget-tracker", 500),
        p("/Users/me/Programming/accessibility-audit", 400),
        p("/Users/me/Programming/hypernova/.claude/worktrees/drawn-ui", 30),
        p("/Users/me/Documents/programming/even_realities/hypertasks", 200, "Hypertasks"),
        p("/Users/me/dotfiles", 150),
        p("/Users/me/Programming/never-run", null),
    )

    @Test fun theExample() {
        val g = ProjectPick.groups(example, "/Users/me/Programming")
        assertEquals(
            listOf(
                Triple(Kind.Recent, null, listOf("hypernova", "0stems", "Hyperscribe", "new-session", "route-glow")),
                Triple(Kind.Root, "~/Programming", listOf("accessibility-audit", "budget-tracker", "never-run")),
                Triple(Kind.Worktrees, "hypernova", listOf("drawn-ui")),
                Triple(Kind.Folder, "~", listOf("dotfiles")),
                Triple(Kind.Folder, "~/Documents/programming/even_realities", listOf("Hypertasks")),
                Triple(Kind.Folder, "~/Programming/Sandbox", listOf("weather-glance")),
            ),
            shape(g),
        )
        assertEachOnce(example, g)
    }

    @Test fun exampleInputOrderDoesNotMatter() {
        val g = ProjectPick.groups(example.reversed(), "/Users/me/Programming")
        assertEquals(shape(ProjectPick.groups(example, "/Users/me/Programming")), shape(g))
    }

    @Test fun rootWithTrailingSlash() {
        assertEquals(shape(ProjectPick.groups(example, "/Users/me/Programming")), shape(ProjectPick.groups(example, "/Users/me/Programming/")))
        assertEquals(shape(ProjectPick.groups(example, "/Users/me/Programming")), shape(ProjectPick.groups(example, "/Users/me/Programming///")))
    }

    @Test fun rootNull() {
        val g = ProjectPick.groups(example, null)
        assertTrue(g.none { it.kind == Kind.Root })
        assertEquals(
            listOf(
                Triple(Kind.Recent, null, listOf("hypernova", "0stems", "Hyperscribe", "new-session", "route-glow")),
                Triple(Kind.Worktrees, "hypernova", listOf("drawn-ui")),
                Triple(Kind.Folder, "~", listOf("dotfiles")),
                Triple(Kind.Folder, "~/Documents/programming/even_realities", listOf("Hypertasks")),
                Triple(Kind.Folder, "~/Programming/Sandbox", listOf("weather-glance")),
                Triple(Kind.Folder, "~/Programming", listOf("accessibility-audit", "budget-tracker", "never-run")),
            ),
            shape(g),
        )
        assertEachOnce(example, g)
    }

    @Test fun noRecentWhenNothingActive() {
        val ps = listOf(p("/srv/b", null), p("/srv/a", null), p("/opt/c", null))
        val g = ProjectPick.groups(ps, "/srv")
        assertEquals(
            listOf(
                Triple(Kind.Root, "/srv", listOf("a", "b")),
                Triple(Kind.Folder, "/opt", listOf("c")),
            ),
            shape(g),
        )
    }

    @Test fun empty() {
        assertEquals(emptyList<ProjectPick.Group>(), ProjectPick.groups(emptyList(), "/srv"))
    }

    @Test fun moreThanFiveActive() {
        val ps = (1..8).map { p("/srv/p$it", it.toLong()) }
        val g = ProjectPick.groups(ps, "/srv")
        assertEquals(Kind.Recent, g[0].kind)
        assertEquals(listOf("p1", "p2", "p3", "p4", "p5"), g[0].projects.map { it.name })
        assertEquals(Triple(Kind.Root, "/srv", listOf("p6", "p7", "p8")), shape(g)[1])
        assertEquals(2, g.size)
        assertEachOnce(ps, g)
    }

    @Test fun recentTiesKeepInputOrder() {
        val ps = listOf(p("/a/z", 1), p("/a/y", 1), p("/a/x", 0))
        assertEquals(listOf("x", "z", "y"), ProjectPick.groups(ps, null)[0].projects.map { it.name })
    }

    @Test fun worktreeLabel() {
        val ps = (1..5).map { p("/x/r$it", it.toLong()) } + listOf(
            p("/Users/me/code/app/.claude/worktrees/feat", 50),
            p("/Users/me/code/app/.claude/worktrees/feat/.claude/worktrees/deeper", 60),
            p("/Users/me/code/app/.claude/worktreesX", 70),
        )
        val g = ProjectPick.groups(ps, "/Users/me/code")
        val wt = g.filter { it.kind == Kind.Worktrees }
        assertEquals(1, wt.size)
        assertEquals("app", wt[0].label)
        assertEquals(listOf("deeper", "feat"), wt[0].projects.map { it.name })
        // Not a worktree: lives in ~/code/app/.claude
        assertTrue(g.any { it.kind == Kind.Folder && it.label == "~/code/app/.claude" })
    }

    @Test fun worktreeAndFolderWithSameLabelAreDifferentGroups() {
        val ps = listOf(p("/x/hypernova/.claude/worktrees/w", null), p("/hypernova/k", null))
        val g = ProjectPick.groups(ps, null)
        // Equal activity (0): by label in plain string order ("/" before "h").
        assertEquals(listOf(Kind.Folder to "/hypernova", Kind.Worktrees to "hypernova"), g.map { it.kind to it.label })
    }

    @Test fun equalActivityAndLabelKeepInputOrder() {
        // A worktree of a top-level "/" project and a top-level project both get the label "/".
        val ps = listOf(p("/.claude/worktrees/w", null), p("/srv", null))
        val g = ProjectPick.groups(ps, null)
        assertEquals(listOf(Kind.Worktrees to "/", Kind.Folder to "/"), g.map { it.kind to it.label })
        assertEquals(listOf(Kind.Folder to "/", Kind.Worktrees to "/"), ProjectPick.groups(ps.reversed(), null).map { it.kind to it.label })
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
        val g = ProjectPick.groups(ps, "/root")
        assertEquals(
            listOf("/root", "/new", "/alpha", "/zeta", "/old", "/never1", "/never2"),
            g.drop(1).map { it.label },
        )
    }

    @Test fun groupActivityIsItsNewestProject() {
        val ps = (1..5).map { p("/r/r$it", it.toLong()) } + listOf(
            p("/b/old", 900), p("/b/fresh", 6), p("/a/mid", 50),
        )
        val g = ProjectPick.groups(ps, null)
        assertEquals(listOf("/b", "/a"), g.drop(1).map { it.label })
        assertEquals(listOf("fresh", "old"), g[1].projects.map { it.name })
    }

    @Test fun insideByNameIgnoringCaseThenPath() {
        val ps = listOf(p("/s/z", null, "beta"), p("/s/y", null, "Alpha"), p("/s/x", null, "alpha"), p("/s/w", null, "Gamma"))
        assertEquals(listOf("/s/x", "/s/y", "/s/z", "/s/w"), ProjectPick.groups(ps, "/s")[0].projects.map { it.path })
    }

    @Test fun projectsAtTopLevelGoUnderSlash() {
        val ps = listOf(p("/srv", null), p("/Users/me", null))
        val g = ProjectPick.groups(ps, null)
        assertEquals(listOf(Triple(Kind.Folder, "/", listOf("me", "srv"))), shape(g))
    }

    @Test fun recentPathRemovesDuplicatesFromRest() {
        val ps = listOf(p("/a/x", 1), p("/a/x", null, "dup"), p("/a/y", null))
        val g = ProjectPick.groups(ps, null)
        assertEquals(listOf(Triple(Kind.Recent, null, listOf("x")), Triple(Kind.Folder, "/a", listOf("y"))), shape(g))
    }
}
