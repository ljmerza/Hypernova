package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The masker's five rules: every example in the specification, each rule's boundaries, letter case. */
class AllowRuleMaskTest {
    private val m = "•••"

    private fun p(input: String, want: String) = assertEquals("prose: $input", want, Secrets.mask(input))
    private fun c(input: String, want: String) {
        assertEquals("command: $input", want, Secrets.command(input))
        assertEquals("maskCommand: $input", want, Secrets.maskCommand(input))
    }
    private fun ps(input: String) = p(input, input)
    private fun cs(input: String) = c(input, input)
    private fun both(input: String, want: String) {
        p(input, want)
        c(input, want)
    }

    private fun noLeak(secret: String, out: String) = assertFalse("leaked $secret in $out", out.contains(secret))

    // ---- rule 1: known key shapes ----

    @Test
    fun rule1ChatBotTokenSixDigitsThirtyCharacters() {
        val tail30 = "abcdefghij".repeat(3)
        both("t 123456:$tail30 x", "t $m x")
        both("t 123456:${tail30.dropLast(1)} x", "t 123456:${tail30.dropLast(1)} x")
        both("t 12345:$tail30 x", "t 12345:$tail30 x")
        both("123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsawQ", m)
        // Not at a word start.
        both("t x123456:$tail30 x", "t x123456:$tail30 x")
    }

    @Test
    fun rule1ApiKeySkTwentyCharacters() {
        both("key sk-abcdefghijklmnopqrst done", "key $m done")
        both("key sk-abcdefghijklmnopqrs done", "key sk-abcdefghijklmnopqrs done")
        both("key sk-proj-abc_def-ghijklmnopqrstu.", "key $m.")
        ps("task-abcdefghijklmnopqrstuvw")
        ps("SK-abcdefghijklmnopqrstuvw")
    }

    @Test
    fun rule1GithubTokens() {
        for (prefix in listOf("ghp_", "gho_", "ghu_", "ghs_", "ghr_")) {
            both("x ${prefix}aB3dE6gH9jK2mN5pQ8sT y", "x $m y")
            both("x ${prefix}aB3dE6gH9jK2mN5pQ8s y", "x ${prefix}aB3dE6gH9jK2mN5pQ8s y")
        }
        ps("x ghx_aB3dE6gH9jK2mN5pQ8sTuu y")
        both("pat github_pat_11ABCDEFG0123456789_abcdefghij end", "pat $m end")
        both("pat github_pat_abcdefghij_abcdefgh end", "pat github_pat_abcdefghij_abcdefgh end")
        both("pat github_pat_abcdefghij_abcdefghi end", "pat $m end")
    }

    @Test
    fun rule1SlackTokens() {
        for (prefix in listOf("xoxa-", "xoxb-", "xoxe-", "xoxp-", "xoxr-", "xoxs-")) {
            both("s ${prefix}12345-abcd y", "s $m y")
            both("s ${prefix}12345-abc y", "s ${prefix}12345-abc y")
        }
        ps("s xoxc-1234567890-abcdefghij y")
    }

    @Test
    fun rule1AccessKeyIdExactlySixteen() {
        both("id AKIAIOSFODNN7EXAMPLE end", "id $m end")
        both("id ASIAIOSFODNN7EXAMPLE end", "id $m end")
        both("id AKIAIOSFODNN7EXAMPLE1 end", "id AKIAIOSFODNN7EXAMPLE1 end")
        both("id AKIAIOSFODNN7EXAMPL end", "id AKIAIOSFODNN7EXAMPL end")
        both("id AKIAIOSFODNN7EXAMPLE_ end", "id AKIAIOSFODNN7EXAMPLE_ end")
        both("id AKIAIOSFODNN7EXAMPLE-x end", "id $m-x end")
        ps("id AKIAiosfodnn7example end")
    }

    @Test
    fun rule1NeverLeaksTheKey() {
        val key = "sk-Ab3dE6gH9jK2mN5pQ8sT1vW4"
        val out = Secrets.mask("use $key now")
        noLeak("Ab3dE6", out)
        noLeak("vW4", out)
    }

    // ---- rule 2: a password in an address ----

    @Test
    fun rule2PasswordInAddress() {
        both("https://deploy:s3cr3t@ci.example.org", "https://$m@ci.example.org")
        both("ssh://git:hunter2@code.example.org/repo", "ssh://$m@code.example.org/repo")
        ps("see https://example.org:8080/path")
        ps("mail https://user@example.org/")
        ps("x https://:pw@host")
        ps("x https://u:@host")
    }

    @Test
    fun rule2TwoHundredVersusTwoHundredOne() {
        val p200 = "p".repeat(200)
        both("https://u:$p200@h", "https://$m@h")
        both("https://u:${p200}p@h", "https://u:${p200}p@h")
        val u200 = "u".repeat(200)
        both("https://$u200:pw@h", "https://$m@h")
        both("https://${u200}u:pw@h", "https://${u200}u:pw@h")
    }

    @Test
    fun rule2PasswordMayHoldColonsAndSlashes() {
        both("x https://u:a:b/c@h", "x https://$m@h")
        noLeak("a:b", Secrets.mask("x https://u:a:b/c@h"))
    }

    // ---- rule 3: curl and wget ----

    @Test
    fun rule3SpecificationTable() {
        both("curl -u deploy:Tr0ub4dor https://ci.example.org/hook", "curl -u $m https://ci.example.org/hook")
        both("curl -u admin https://x", "curl -u $m https://x")
        both("curl --user \"ops:my pass\" -X POST https://h.example.org", "curl --user $m -X POST https://h.example.org")
        both("curl --user=me:pw https://a", "curl --user=$m https://a")
        both("curl -d 'k=v;x=y' --user me:pw https://a.example.org", "curl -d 'k=v;x=y' --user $m https://a.example.org")
        both("curl -fsSLu me:pw https://a", "curl -fsSLu $m https://a")
        both("wget --user bob https://a", "wget --user $m https://a")
        cs("curl -XDELETE https://x.example.org/item/7")
        cs("curl https://a.example.org; podman run -u 1001:1001 alpine")
        cs("curl https://x | ssh -u a:b host")
        cs("sudo -u postgres psql")
        cs("curl -H 'User-Agent: x' --user-agent foo https://a")
    }

    @Test
    fun rule3FlagForms() {
        c("curl -uadmin:pw https://a", "curl -u$m https://a")
        c("curl -U px:pw https://a", "curl -U $m https://a")
        c("curl -#u a:b https://a", "curl -#u $m https://a")
        c("curl -0u a:b https://a", "curl -0u $m https://a")
        c("curl --proxy-user a:b https://a", "curl --proxy-user $m https://a")
        c("curl --oauth2-bearer=tok https://a", "curl --oauth2-bearer=$m https://a")
        c("curl -s -u a:b -U c:d https://a", "curl -s -u $m -U $m https://a")
        // Six value-less flags then u, but not seven.
        c("curl -sSfLkvu a:b https://a", "curl -sSfLkvu $m https://a")
        cs("curl -sSfLkvqu a:b https://a")
        // A flag taking a value is no cluster.
        cs("curl -XPUT https://a")
        cs("curl -dUser=bob https://a")
        // Must follow whitespace.
        cs("curl x-u a:b")
    }

    @Test
    fun rule3SpacesAfterFlagEightVersusNine() {
        c("curl -u" + " ".repeat(8) + "a:b", "curl -u" + " ".repeat(8) + m)
        cs("curl -u" + " ".repeat(9) + "a:b")
        c("curl --user" + " ".repeat(8) + "a:b", "curl --user" + " ".repeat(8) + m)
        cs("curl --user" + " ".repeat(9) + "a:b")
    }

    @Test
    fun rule3ValueIsOneShellWord() {
        c("curl -u 'deploy:pass word' https://a", "curl -u $m https://a")
        c("curl -u \"ops:pa\\\"ss word\" https://a", "curl -u $m https://a")
        c("curl -u a\\ b:c https://a", "curl -u $m https://a")
        c("curl -u a:b;echo done", "curl -u $m;echo done")
        c("curl -u a\"b c\"d'e f'g https://a", "curl -u $m https://a")
        c("curl -u \"\$USER:\$PASS\" https://a", "curl -u $m https://a")
    }

    @Test
    fun rule3CommandBoundaries() {
        c("curl https://a \\\n  -u admin:pw", "curl https://a \\\n  -u $m")
        c("curl \"https://a/?a=1&b=2;c=3\" -u admin:pw", "curl \"https://a/?a=1&b=2;c=3\" -u $m")
        c("curl -d \"unclosed -u admin:pw https://a", "curl -d \"unclosed -u $m https://a")
        cs("curl https://a && sudo -u admin id")
        cs("curl https://a\nsudo -u root ls")
        cs("curl https://a & runuser -u nobody id")
        cs("curly -u admin:pw")
        cs("libcurl -u admin:pw")
        cs("curl_x -u admin:pw")
        cs("echo -u admin:pw")
        c("echo; curl -u a:b x", "echo; curl -u $m x")
        // A command of 600 pieces: a flag past it isn't in it.
        cs("curl " + "x".repeat(600) + " -u a:b")
        c("curl " + "x".repeat(590) + " -u a:b", "curl " + "x".repeat(590) + " -u $m")
    }

    @Test
    fun rule3LetterCase() {
        cs("CURL -u admin:pw https://a")
        cs("Curl -u admin:pw https://a")
        cs("WGET --user bob https://a")
        cs("curl --USER bob https://a")
        cs("curl --User=bob https://a")
    }

    @Test
    fun rule3InProseToo() {
        p("run curl -u deploy:Tr0ub4dor https://ci.example.org now", "run curl -u $m https://ci.example.org now")
        p("we tried curl -fsSu 'me:two words' first", "we tried curl -fsSu $m first")
    }

    @Test
    fun rule3NeverLeaksTheCredential() {
        for (out in listOf(
            Secrets.mask("curl --user \"ops:my pass\" https://a"),
            Secrets.command("curl -fsSLu ops:mypass https://a"),
            Secrets.command("curl https://a \\\n -U 'ops:my pass'"),
        )) {
            noLeak("ops", out)
            noLeak("pass", out)
        }
    }

    // ---- rule 4: a value after a key's name ----

    @Test
    fun rule4SpecificationTable() {
        c("DB_PASSWORD=letmein ./migrate", "DB_PASSWORD=$m ./migrate")
        ps("DB_PASSWORD=letmein ./migrate")
        cs("deploy --token \$DEPLOY_TOKEN")
        c("deploy --token abc", "deploy --token $m")
        cs("max_tokens=2048 ./run")
        ps("tokens: 1,234,567")
        p("the API_KEY: Zx9fQ2mLk8 leaked", "the API_KEY: $m leaked")
        ps("password: swordfish")
        p("password: swordfish7", "password: $m")
        ps("Bearer of the ring")
        p("Bearer abcdefgh12345678", "Bearer $m")
        p("secret: k3y-9876.", "secret: $m.")
        p("{\"api_key\": \"abc123def456\"}", "{\"api_key\": $m}")
        p("PASSWORD=“s3cretpass”", "PASSWORD=“$m”")
        ps("Authorization: Digest pending")
        p("Authorization: Digest abcdefgh", "Authorization: Digest $m")
        p("Authorization: Bot MTk4NjIyNDgzNDcxOTI1MjQ4", "Authorization: Bot $m")
        ps("the author: Jane Doe")
    }

    @Test
    fun rule4WordNames() {
        for (name in listOf("GITHUB_TOKEN", "db_password", "X-Api-Key", "Authorization", "PASSWD", "apikey", "my-api-key",
            "BASIC_AUTH", "X-Auth-Key", "AUTH_TOKEN", "auth-header", "client_secret")) {
            p("$name=Zx9fQ2mLk8", "$name=$m")
        }
        for (name in listOf("auth", "author", "oauth", "authentication", "oauth_x", "AUTHx")) {
            cs("$name=Zx9fQ2mLk8x")
        }
    }

    @Test
    fun rule4FortyVersusFortyOneAroundKeyWord() {
        val x40 = "x".repeat(40)
        c("${x40}token=abc", "${x40}token=$m")
        cs("${x40}xtoken=abc")
        c("token$x40=abc", "token$x40=$m")
        cs("token${x40}x=abc")
        c("${x40}_auth=abc", "${x40}_auth=$m")
        cs("${x40}x_auth=abc")
        c("x_auth_$x40=abc", "x_auth_$x40=$m")
        cs("x_auth_${x40}x=abc")
        c("auth_$x40=abc", "auth_$x40=$m")
        cs("auth_${x40}x=abc")
        // A word start inside a longer run starts a shorter name.
        c("${x40}xx-token=abc", "${x40}xx-token=$m")
    }

    @Test
    fun rule4SpacesEightVersusNine() {
        val s8 = " ".repeat(8)
        val s9 = " ".repeat(9)
        c("token$s8=abc", "token$s8=$m")
        cs("token$s9=abc")
        c("token=${s8}abc", "token=$s8$m")
        cs("token=${s9}abc")
        c("--token${s8}abc", "--token$s8$m")
        cs("--token${s9}abc")
        p("Bearer${s8}abcdefgh12345678", "Bearer$s8$m")
        ps("Bearer${s9}abcdefgh12345678")
        p("Authorization: Bearer${s8}abcdefgh", "Authorization: Bearer$s8$m")
    }

    @Test
    fun rule4ValueFourHundredVersusFourHundredOne() {
        val v400 = "ab.c".repeat(100)
        val v401 = v400 + "d"
        c("token='$v400'", "token=$m")
        cs("token='$v401'")
        c("token=\"$v400\" x", "token=$m x")
        cs("token=\"$v401\" x")
        // Unquoted, a longer run counts as its first 400.
        c("token=$v400", "token=$m")
        c("token=$v401", "token=${m}d")
    }

    @Test
    fun rule4LetterCaseIgnored() {
        p("PassWord: Swordfish7", "PassWord: $m")
        p("APi_kEy=Zx9fQ2mLk8", "APi_kEy=$m")
        p("authorization: basic dXNlcjpwYXNz", "authorization: basic $m")
        p("AUTHORIZATION: BEARER abcdefghij", "AUTHORIZATION: BEARER $m")
        p("send bearer eyJhbGciOiJIUzI1NiJ9 now", "send bearer $m now")
        c("x --TOKEN abc", "x --TOKEN $m")
        cs("MAX_TOKENS=2048 ./run")
    }

    @Test
    fun rule4FlagNames() {
        c("mysql --password=hunter2 -u root", "mysql --password=$m -u root")
        c("wget --http-password=pw https://a", "wget --http-password=$m https://a")
        c("wget --proxy-password pw https://a", "wget --proxy-password $m https://a")
        c("app --api-key k https://a", "app --api-key $m https://a")
        c("app --secret s", "app --secret $m")
        p("run with --token 0123abcd", "run with --token $m")
        ps("try --password hunter2")
        cs("app --tokens 5")
        cs("app --password-file x")
        cs("app x--token abc")
    }

    @Test
    fun rule4CredentialLooks() {
        // Eight or more with a digit.
        p("secret: abcdefg1", "secret: $m")
        ps("secret: abcdef1")
        // Sixteen or more token characters with both cases.
        p("secret: abcdefghijklmnoP", "secret: $m")
        ps("secret: abcdefghijklmnP")
        ps("secret: abcdefghijklmnop")
        // A bare Bearer: sixteen token characters with a digit, or both cases.
        p("Bearer abcdefghijklmno1", "Bearer $m")
        ps("Bearer abcdefghijklmn1")
        ps("Bearer abcdefghijklmnopq")
        p("Bearer AbcdefghijklmnopQ", "Bearer $m")
        // After a scheme, eight token characters.
        p("Authorization: Basic abcdefgh", "Authorization: Basic $m")
        ps("Authorization: Basic abcdefg")
        ps("Authorization: Bearer header missing")
    }

    @Test
    fun rule4CommandLineHidesAnyNonVariableValue() {
        c("echo password: swordfish", "echo password: $m")
        c("export GITHUB_TOKEN=abc", "export GITHUB_TOKEN=$m")
        cs("export DB_PASSWORD=\$PGPASS")
        cs("app --secret \${SECRET}")
        cs("app --secret \$(cat key)")
        c("curl -H \"Authorization: Bearer abc\" https://a", "curl -H \"Authorization: Bearer $m\" https://a")
        cs("curl -H \"Authorization: Bearer \$TOKEN\" https://a")
        // Not after a bare Bearer.
        cs("echo Bearer abc")
        // Punctuation alone is no value.
        cs("echo token: ...")
    }

    @Test
    fun rule4CountsStay() {
        cs("max_tokens=2048 ./run")
        cs("llm --max_tokens=4096 run")
        cs("input_tokens: 12_000 sent")
        cs("{\"input_tokens\": 1,234}")
        cs("inputTokens: 8192")
        ps("tokens: 1,234,567")
        c("max_tokens=unlimited ./run", "max_tokens=$m ./run")
        p("refresh_tokens: 9a8b7c6d5e", "refresh_tokens: $m")
        // A scheme before it: no longer a count.
        c("tokens: Bearer 12345678", "tokens: Bearer $m")
        // Not "tokens": the token count rule does not apply.
        c("token=2048", "token=$m")
    }

    @Test
    fun rule4QuotesAndPunctuation() {
        p("token='Zx9fQ2mLk8'", "token=$m")
        p("password = \"s3cr3t99\" here", "password = $m here")
        p("secret: ‘k3y9876x’ ok", "secret: ‘$m’ ok")
        ps("password: “hunter”")
        p("token: Zx9fQ2mLk8!", "token: $m!")
        p("(secret=ab12cd34)", "(secret=$m)")
        p("api-key: a1b2c3d4e5],", "api-key: $m],")
        p("<password:Zx9fQ2mLk8>", "<password:$m>")
        // A quote that doesn't close means no value.
        cs("token='abc")
        cs("token='abc\"")
    }

    @Test
    fun rule4MatchesDoNotOverlap() {
        p("user_token=Zx9fQ2mLk8 and app_secret=Qw3rTy7uIo", "user_token=$m and app_secret=$m")
        c("env APIKEY=x1 PASSWD=y2 ./run", "env APIKEY=$m PASSWD=$m ./run")
        // The value "token=abc" is one value: the search goes on after it.
        c("secret=token=abc", "secret=$m")
    }

    @Test
    fun rule4NeverLeaksTheValue() {
        for (out in listOf(
            Secrets.mask("the API_KEY: Zx9fQ2mLk8 leaked"),
            Secrets.mask("{\"api_key\": \"Zx9fQ2mLk8\"}"),
            Secrets.command("export TOKEN=Zx9fQ2mLk8"),
            Secrets.mask("Authorization: Bearer Zx9fQ2mLk8"),
        )) {
            noLeak("Zx9fQ2mLk8", out)
            noLeak("Zx9", out)
        }
    }

    @Test
    fun rule4ProseAndCommandDifferOnlyInTheCommandLineRule() {
        val same = listOf(
            "the API_KEY: Zx9fQ2mLk8 leaked", "Bearer of the ring", "curl -u a:b x", "tokens: 1,234",
            "id AKIAIOSFODNN7EXAMPLE end", "deploy --token \$T",
        )
        for (s in same) assertEquals(Secrets.mask(s), Secrets.command(s))
        val differ = "DB_PASSWORD=letmein"
        assertEquals("DB_PASSWORD=letmein", Secrets.mask(differ))
        assertEquals("DB_PASSWORD=$m", Secrets.command(differ))
        assertEquals(Secrets.command(differ), Secrets.maskCommand(differ))
    }

    // ---- rule 5: long random runs ----

    @Test
    fun rule5HexThirtyOneVersusThirtyTwo() {
        both("commit 3f2a9c0d1e4b5a6978c0d1e2f3a4b5c6d7e8f9a0", "commit $m")
        both("x " + "deadbeef".repeat(4), "x $m")
        both("x " + "deadbeef".repeat(4).dropLast(1), "x " + "deadbeef".repeat(4).dropLast(1))
        both("x " + "0".repeat(32) + ".", "x $m.")
    }

    @Test
    fun rule5RandomThresholdMetAndMissed() {
        // "1z" six times: 11 changes; then "y" (same class as "z"): no more changes. 11 * 3 = 33.
        val met = "1z".repeat(6) + "y".repeat(21) // 33 long: 33 >= 33
        val missed = "1z".repeat(6) + "y".repeat(22) // 34 long: 33 < 34
        assertEquals(33, met.length)
        both("x $met x", "x $m x")
        both("x $missed x", "x $missed x")
        // Symbols count in the length but are skipped in the walk.
        both("x ${"1z".repeat(6)}${"y".repeat(20)}+ x", "x $m x")
        both("x ${"1z".repeat(6)}${"y".repeat(20)}++ x", "x ${"1z".repeat(6)}${"y".repeat(20)}++ x")
    }

    @Test
    fun rule5NeedsADigitUnlessHex() {
        both("random Xk9mQ2vL7pW4zR8tN3bY6cJ1hF5gD0sA end", "random $m end")
        val noDigit = "XkzmQgvLhpWazRbtNcbYdcJehFfgDisA"
        both("x $noDigit x", "x $noDigit x")
        ps("this_is_a_really_long_function_name_here")
        ps("abcdefghijklmnopqrstuvwxyz0123456789")
    }

    @Test
    fun rule5NeverLeaksTheRun() {
        val out = Secrets.mask("commit 3f2a9c0d1e4b5a6978c0d1e2f3a4b5c6d7e8f9a0")
        noLeak("3f2a9c", out)
        noLeak("f9a0", out)
    }

    // ---- rules in order ----

    @Test
    fun rulesRunInOrderOverEachOthersOutput() {
        // Rule 1 masks the key before rule 4 looks at the name: one mask, not two.
        c("export OPENAI=sk-proj4AbCdEfGhIjKlMnOpQrStUv", "export OPENAI=$m")
        // Rule 3 then rule 4 on the same line.
        c("wget --user=bob --password=hunter22 https://a", "wget --user=$m --password=$m https://a")
        // Rule 2 inside a curl command.
        c("curl https://bob:t0k3n@git.example.org -u a:b", "curl https://$m@git.example.org -u $m")
    }

    @Test
    fun emptyAndPlainTextsComeBackUnchanged() {
        both("", "")
        both("hello world", "hello world")
        both("•••", "•••")
    }
}
