package com.prudnikweb.hypernova.data.changes

/** Lines longer than this aren't coloured at all. */
const val LONGEST_COLOURED_LINE = 600

private enum class CommentStyle { Hash, Slash, Dash, Markup, Either, Plain }

private val hashKinds = setOf(
    "py", "sh", "bash", "zsh", "rb", "yml", "yaml", "toml", "conf", "ini", "env", "pl", "r", "mk", "dockerfile",
)
private val slashKinds = setOf(
    "kt", "kts", "java", "js", "mjs", "cjs", "ts", "tsx", "jsx", "swift", "go", "rs", "c", "h", "cpp", "hpp", "cc",
    "cs", "gradle", "dart", "scala", "php", "css", "scss", "json5", "vue", "svelte", "m", "mm",
)
private val dashKinds = setOf("sql", "lua")
private val markupKinds = setOf("html", "xml", "svg")
private val plainKinds = setOf("md", "txt", "csv", "log", "rst")

private val keywords: Set<String> = setOf(
    // Kotlin
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null",
    "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var",
    "when", "while", "by", "catch", "constructor", "finally",  "import", "init",  "where", "abstract",
    "annotation", "companion", "const",  "enum", "external", "final", "infix", "inline", "inner", "internal",
    "lateinit", "noinline", "open", "operator", "out", "override", "private", "protected", "public", "reified",
    "sealed", "suspend", "tailrec", "vararg", 
    // Java, C, C++, C#
    "boolean", "byte", "case", "char", "default", "double", "extends", "float", "goto", "implements", "instanceof",
    "int", "long", "native", "new", "short", "static", "strictfp", "switch", "synchronized", "throws", "transient",
    "void", "volatile", "assert", "auto", "register", "signed", "sizeof", "struct", "typedef", "union", "unsigned",
    "namespace", "template", "typename", "using", "virtual", "delete", "friend", "mutable", "nullptr", "explicit",
    "constexpr", "decltype", "noexcept", "static_cast",  "readonly", "sealed",  "bool", "decimal",
    "foreach",    "checked", "unchecked", "unsafe",   "delegate",
    // JavaScript, TypeScript
    "function", "let", "export", "async", "await", "yield", "debugger", "undefined", "declare", "keyof", 
    "readonly",    "implements",   "satisfies",
    // Python
    "def", "elif", "except", "lambda", "nonlocal", "not", "and", "or", "pass", "raise", "with", "global", "del",
    "None", "True", "False",
    // Go
    "chan", "defer", "fallthrough", "func", "go",  "range", "select",
    // Rust
    "crate", "dyn", "fn", "impl", "loop", "match", "mod", "move", "mut", "pub", "self", "Self", "trait", "unsafe",
    "use", "extern",
    // Swift, Dart, Scala, PHP
    "guard", "protocol", "extension", "func", "deinit", "subscript", "inout", "nil", "repeat", "required",
    "convenience", "late", "required", "mixin", "def", "lazy", "implicit", "trait", "echo", "endif", "endforeach",
    // Ruby, shell, Lua
    "begin", "end", "ensure", "module", "rescue", "unless", "until", "then", "fi", "done", "esac", "local", "elseif",
    "require",
    // SQL (as usually written in either case)
    "SELECT", "FROM", "WHERE", "INSERT", "INTO", "UPDATE", "DELETE", "CREATE", "TABLE", "DROP", "ALTER", "JOIN",
    "LEFT", "RIGHT", "INNER", "OUTER", "ON", "AND", "OR", "NOT", "NULL", "AS", "ORDER", "GROUP", "BY", "HAVING",
    "LIMIT", "VALUES", "SET", "INDEX", "PRIMARY", "KEY", "UNION", "DISTINCT", "insert", "into", "update", "create",
    "table", "drop", "alter", "join", "order", "group", "having", "limit", "values", "primary",  "union",
    "distinct",
)

private fun styleFor(path: String): CommentStyle {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    if (name.equals("dockerfile", ignoreCase = true)) return CommentStyle.Hash
    val dot = name.lastIndexOf('.')
    if (dot < 0 || dot == name.length - 1) return CommentStyle.Plain
    val ext = name.substring(dot + 1).lowercase()
    return when (ext) {
        in plainKinds -> CommentStyle.Plain
        in hashKinds -> CommentStyle.Hash
        in slashKinds -> CommentStyle.Slash
        in dashKinds -> CommentStyle.Dash
        in markupKinds -> CommentStyle.Markup
        else -> CommentStyle.Either
    }
}

private fun Char.isWordChar(): Boolean = this == '_' || isLetterOrDigit()

private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

/** The end of a comment starting at i, or -1 when none starts there. */
private fun commentEnd(line: String, i: Int, style: CommentStyle, firstNonBlank: Int): Int = when (style) {
    CommentStyle.Hash -> if (line[i] == '#') line.length else -1
    CommentStyle.Either -> if (line[i] == '#' || line.startsWith("//", i)) line.length else -1
    CommentStyle.Dash -> if (line.startsWith("--", i)) line.length else -1
    CommentStyle.Markup -> if (line.startsWith("<!--", i)) {
        val close = line.indexOf("-->", i + 4)
        if (close < 0) line.length else close + 3
    } else -1
    CommentStyle.Slash -> when {
        line.startsWith("//", i) -> line.length
        line.startsWith("/*", i) -> {
            val close = line.indexOf("*/", i + 2)
            if (close < 0) line.length else close + 2
        }
        i == firstNonBlank && line[i] == '*' -> line.length
        else -> -1
    }
    CommentStyle.Plain -> -1
}

/** The end of a string starting at i, or -1 when none starts there. */
private fun stringEnd(line: String, i: Int): Int {
    val quote = line[i]
    if (quote != '"' && quote != '\'' && quote != '`') return -1
    var j = i + 1
    while (j < line.length) {
        val c = line[j]
        if (c == '\\') { j += 2; continue }
        if (c == quote) return j + 1
        j++
    }
    return line.length
}

/** The end of a whole-word number starting at i, or -1 when none starts there. */
private fun numberEnd(line: String, i: Int): Int {
    if (!line[i].isDigit()) return -1
    if (i > 0 && line[i - 1].isWordChar()) return -1
    var j: Int
    if (line[i] == '0' && i + 2 < line.length && (line[i + 1] == 'x' || line[i + 1] == 'X') && line[i + 2].isHex()) {
        j = i + 2
        while (j < line.length && (line[j].isHex() || (line[j] == '_' && j + 1 < line.length && line[j + 1].isHex()))) j++
    } else {
        j = digitsEnd(line, i)
        if (j + 1 < line.length && line[j] == '.' && line[j + 1].isDigit()) j = digitsEnd(line, j + 1)
    }
    if (j < line.length && line[j].isWordChar()) return -1
    return j
}

/** Digits from i, with "_" allowed between them. */
private fun digitsEnd(line: String, i: Int): Int {
    var j = i
    while (j < line.length) {
        if (line[j].isDigit()) { j++; continue }
        if (line[j] == '_') {
            var k = j
            while (k < line.length && line[k] == '_') k++
            if (k < line.length && line[k].isDigit()) { j = k; continue }
        }
        break
    }
    return j
}

/** The coloured stretches of a line in the file at path, in order, not overlapping. */
fun codeRuns(line: String, path: String): List<CodeRun> {
    if (line.length > LONGEST_COLOURED_LINE || line.isEmpty()) return emptyList()
    val style = styleFor(path)
    if (style == CommentStyle.Plain) return emptyList()
    val firstNonBlank = line.indexOfFirst { !it.isWhitespace() }
    val runs = ArrayList<CodeRun>()
    var i = 0
    while (i < line.length) {
        val comment = commentEnd(line, i, style, firstNonBlank)
        if (comment > i) {
            runs += CodeRun(i, comment, CodeKind.Comment)
            i = comment
            continue
        }
        val string = stringEnd(line, i)
        if (string > i) {
            runs += CodeRun(i, string, CodeKind.Text)
            i = string
            continue
        }
        val number = numberEnd(line, i)
        if (number > i) {
            runs += CodeRun(i, number, CodeKind.Number)
            i = number
            continue
        }
        if (line[i].isWordChar()) {
            var j = i
            while (j < line.length && line[j].isWordChar()) j++
            // A word can't start with a digit; such a stretch (like 12px) is passed over whole, uncoloured.
            if (!line[i].isDigit() && line.substring(i, j) in keywords) runs += CodeRun(i, j, CodeKind.Keyword)
            i = j
            continue
        }
        i++
    }
    return runs
}
