package com.prudnikweb.hypernova.widget

/** Part 1: inputs with the exact output wanted. */
internal object SecretsCheckTable {
    private const val M = SecretsCheckText.M
    private const val LDQ = SecretsCheckText.LDQ
    private const val RDQ = SecretsCheckText.RDQ
    private const val LSQ = SecretsCheckText.LSQ
    private const val RSQ = SecretsCheckText.RSQ

    val cases: List<SecretsCheckCase> by lazy { build() }

    private fun build(): List<SecretsCheckCase> {
        val t = ArrayList<SecretsCheckCase>()
        var group = ""
        fun c(input: String, want: String) = t.add(SecretsCheckCase(input, want, true, group))
        fun cs(input: String) = c(input, input)
        fun p(input: String, want: String) = t.add(SecretsCheckCase(input, want, false, group))
        fun ps(input: String) = p(input, input)

        // A quoted body longer than 400 characters, and one with & in it.
        val body = SecretsCheckText.words(450, 2)
        val ampBody = SecretsCheckText.fill("a=1&b=2&", 450)

        group = "curl/wget flags"
        c("curl -u deploy:Tr0ub4dor https://ci.example.org/hook", "curl -u $M https://ci.example.org/hook")
        c("curl --user \"ops:my pass\" -X POST https://h.example.org", "curl --user $M -X POST https://h.example.org")
        c("curl -d 'k=v;x=y' --user me:pw https://a.example.org", "curl -d 'k=v;x=y' --user $M https://a.example.org")
        c("curl -uadmin:pw https://x.example.org/a", "curl -u$M https://x.example.org/a")
        c("curl -fsSLu admin:pw https://x.example.org/install.sh", "curl -fsSLu $M https://x.example.org/install.sh")
        c("curl -su bob:hunter2 https://x.example.org/b", "curl -su $M https://x.example.org/b")
        c("curl -sSuadmin:pw https://x.example.org/c", "curl -sSu$M https://x.example.org/c")
        c("curl --user=me:pw https://x.example.org/d", "curl --user=$M https://x.example.org/d")
        c("curl --user   me:pw https://x.example.org/e", "curl --user   $M https://x.example.org/e")
        c(
            "curl -U proxyuser:proxypass -x http://proxy.example.org:3128 https://x.example.org",
            "curl -U $M -x http://proxy.example.org:3128 https://x.example.org",
        )
        c("curl -sU px:pw https://x.example.org/f", "curl -sU $M https://x.example.org/f")
        c(
            "curl --proxy-user alice:s3cret --proxy http://p.example.org https://x.example.org",
            "curl --proxy-user $M --proxy http://p.example.org https://x.example.org",
        )
        c("curl --proxy-user=alice:pw https://x.example.org/g", "curl --proxy-user=$M https://x.example.org/g")
        c("curl --oauth2-bearer abc.def.ghi https://api.example.org", "curl --oauth2-bearer $M https://api.example.org")
        c("curl --oauth2-bearer=tok123 https://api.example.org/v2", "curl --oauth2-bearer=$M https://api.example.org/v2")
        c("curl -u 'deploy:pass word' https://x.example.org/h", "curl -u $M https://x.example.org/h")
        c("curl -u \"ops:pa\\\"ss word\" https://x.example.org/i", "curl -u $M https://x.example.org/i")
        c("curl https://x.example.org/j \\\n  -u admin:pw", "curl https://x.example.org/j \\\n  -u $M")
        c("curl https://x.example.org/k \\\n-u admin:pw -s", "curl https://x.example.org/k \\\n-u $M -s")
        c("curl \"https://x.example.org/?a=1&b=2;c=3\" -u admin:pw", "curl \"https://x.example.org/?a=1&b=2;c=3\" -u $M")
        c("curl -d \"unclosed -u admin:pw https://x.example.org/l", "curl -d \"unclosed -u $M https://x.example.org/l")
        c("curl -u admin https://x.example.org/m", "curl -u $M https://x.example.org/m")
        c("curl -u admin:pw;echo done", "curl -u $M;echo done")
        c("curl -u \"\$USER:\$PASS\" https://x.example.org/n", "curl -u $M https://x.example.org/n")
        c("wget --user=bob --password=hunter22 https://x.example.org/o", "wget --user=$M --password=$M https://x.example.org/o")
        c("wget --user bob --ask-password https://x.example.org/p", "wget --user $M --ask-password https://x.example.org/p")
        c("curl -s -u a:b -o out.json https://x.example.org/r", "curl -s -u $M -o out.json https://x.example.org/r")
        c("curl -d '$body' -u admin:pw https://x.example.org/s", "curl -d '$body' -u $M https://x.example.org/s")
        c("curl -d \"$ampBody\" -u admin:pw https://x.example.org/t", "curl -d \"$ampBody\" -u $M https://x.example.org/t")
        p("run curl -u deploy:Tr0ub4dor https://ci.example.org now", "run curl -u $M https://ci.example.org now")
        p("then wget --user=bob https://x.example.org/w", "then wget --user=$M https://x.example.org/w")
        p("we tried curl -fsSu 'me:two words' first", "we tried curl -fsSu $M first")

        group = "not curl's credentials"
        cs("curl -XDELETE https://x.example.org/item/7")
        cs("curl https://a.example.org; podman run -u 1001:1001 alpine")
        cs("docker run -u 1000:1000 img")
        cs("sudo -u postgres psql")
        cs("curl https://x.example.org | ssh -u a:b host")
        cs("curl https://x.example.org && sudo -u admin id")
        cs("curl https://x.example.org/u\nsudo -u root ls")
        cs("curly -u admin:pw https://x.example.org")
        cs("curlish -u admin:pw")
        cs("curl -A agent --user-agent \"Mozilla/5.0\" https://x.example.org")
        cs("curl -XPUT https://x.example.org/items/9")
        cs("curl -dUser=bob https://x.example.org/form")
        cs("curl -s https://x.example.org & runuser -u nobody id")
        ps("we ran docker run -u 1000:1000 img today")
        ps("curly -u admin:pw in prose")

        group = "names and values"
        c("DB_PASSWORD=letmein ./migrate", "DB_PASSWORD=$M ./migrate")
        p("the API_KEY: Zx9fQ2mLk8 leaked", "the API_KEY: $M leaked")
        ps("password: swordfish")
        p("secret: k3y-9876.", "secret: $M.")
        p("PASSWD=s3cr3t99", "PASSWD=$M")
        p("apikey: 1234abcd5678", "apikey: $M")
        p("my-api-key = q1w2e3r4t5", "my-api-key = $M")
        p("X-Auth-Key: 9f8e7d6c5b", "X-Auth-Key: $M")
        p("BASIC_AUTH=user:pa55word", "BASIC_AUTH=$M")
        p("auth_token: 4f8a2c9e1b", "auth_token: $M")
        ps("auth: abc12345")
        ps("client_secret: correcthorse")
        p("client_secret: CorrectHorseBatteryStaple", "client_secret: $M")
        p("user_token=Zx9fQ2mLk8 and app_secret=Qw3rTy7uIo", "user_token=$M and app_secret=$M")
        p("run with --token 0123abcd", "run with --token $M")
        p("--api-key=k9k9k9k9", "--api-key=$M")
        ps("use --secret plain")
        ps("try --password hunter2")
        c("export GITHUB_TOKEN=abc", "export GITHUB_TOKEN=$M")
        c("mysql --password=hunter2 -u root", "mysql --password=$M -u root")
        c("wget --http-password=pw https://x.example.org/v", "wget --http-password=$M https://x.example.org/v")
        c("wget --proxy-password pw https://x.example.org/q", "wget --proxy-password $M https://x.example.org/q")
        c("app --api-key k https://x.example.org", "app --api-key $M https://x.example.org")
        c("env APIKEY=x1 PASSWD=y2 ./run", "env APIKEY=$M PASSWD=$M ./run")
        c("echo password: swordfish", "echo password: $M")
        c("curl -H \"X-Api-Key: abc\" https://x.example.org/y", "curl -H \"X-Api-Key: $M\" https://x.example.org/y")
        cs("auth=plainvalue ./run")

        group = "schemes and Bearer"
        ps("Authorization: Digest pending")
        p("Authorization: Digest abcdefgh", "Authorization: Digest $M")
        p("Authorization: Bearer abcdefghij", "Authorization: Bearer $M")
        p("authorization: basic dXNlcjpwYXNz", "authorization: basic $M")
        p("Authorization: Token tok_live_51HxQ", "Authorization: Token $M")
        p("Authorization: ApiKey zzzzzzzzzz", "Authorization: ApiKey $M")
        ps("Authorization: OAuth abc")
        p("Authorization: Bot MTk4NjIyNDgzNDcxOTI1MjQ4", "Authorization: Bot $M")
        ps("Bearer of the ring")
        p("send Bearer eyJhbGciOiJIUzI1NiJ9 now", "send Bearer $M now")
        ps("Bearer abcdefghijklmnopq")
        p("Bearer AbcdefghijklmnopQ", "Bearer $M")
        ps("Bearer abc12345")
        c("curl -H \"Authorization: Bearer abc\" https://api.example.org/x", "curl -H \"Authorization: Bearer $M\" https://api.example.org/x")
        cs("echo Bearer abc")
        c("printf 'Bearer eyJhbGciOiJIUzI1NiJ9'", "printf 'Bearer $M'")

        group = "quotes and punctuation"
        p("{\"api_key\": \"abc123def456\"}", "{\"api_key\": $M}")
        p("token='Zx9fQ2mLk8'", "token=$M")
        p("password = \"s3cr3t99\" here", "password = $M here")
        p("PASSWORD=${LDQ}s3cr3tpw$RDQ", "PASSWORD=$LDQ$M$RDQ")
        p("secret: ${LSQ}k3y9876x$RSQ ok", "secret: $LSQ$M$RSQ ok")
        ps("password: ${LDQ}hunter$RDQ")
        c("export PASSWORD=${LDQ}hunter$RDQ", "export PASSWORD=$LDQ$M$RDQ")
        p("token: Zx9fQ2mLk8!", "token: $M!")
        p("(secret=ab12cd34)", "(secret=$M)")
        p("api-key: a1b2c3d4e5],", "api-key: $M],")
        p("<password:Zx9fQ2mLk8>", "<password:$M>")

        group = "shell variables"
        cs("deploy --token \$DEPLOY_TOKEN")
        cs("app --secret \$APP_SECRET")
        cs("curl -H \"Authorization: Bearer \$TOKEN\" https://api.example.org")
        cs("export DB_PASSWORD=\$PGPASS")

        group = "counts"
        cs("max_tokens=2048 ./run")
        cs("llm --max_tokens=4096 run")
        cs("input_tokens: 12_000 sent")
        c("max_tokens=unlimited ./run", "max_tokens=$M ./run")
        ps("tokens: 1,234,567")
        ps("input_tokens: 12_000_000 used")
        p("refresh_tokens: 9a8b7c6d5e", "refresh_tokens: $M")

        group = "prose that stays"
        ps("Please auth with your token before the deadline.")
        ps("The password policy changed last week.")
        ps("He was the bearer of bad news.")
        ps("Keep your secret key somewhere safe.")
        ps("Authentication failed for user bob.")
        ps("Use the API key from settings, not the token.")
        ps("Bearer tokens expire after an hour.")

        group = "key shapes"
        p("bot 123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsawQ x", "bot $M x")
        p("key sk-proj4AbCdEfGhIjKlMnOpQrStUv done", "key $M done")
        c("export OPENAI=sk-proj4AbCdEfGhIjKlMnOpQrStUv", "export OPENAI=$M")
        p("pushed with ghp_aB3dE6gH9jK2mN5pQ8sT1vW4xY7zA0bC3dE6 today", "pushed with $M today")
        c("gh auth login --with gho_1234567890abcdefghijABCDEFGHIJ", "gh auth login --with $M")
        p("pat github_pat_11ABCDEFG0123456789_abcdefghij end", "pat $M end")
        p("slack xoxb-1234567890-abcdefghij end", "slack $M end")
        p("id AKIAIOSFODNN7EXAMPLE end", "id $M end")
        c("aws configure set key ASIAQWERTYUIOP123456", "aws configure set key $M")
        ps("id AKIAIOSFODNN7EXAMPLE1 end")
        ps("sk-short is fine")
        ps("task-1234567890abcdefghijklmn")

        group = "address passwords"
        p("ssh://git:hunter2@code.example.org/repo", "ssh://$M@code.example.org/repo")
        c("git clone https://bob:t0k3n@git.example.org/r.git", "git clone https://$M@git.example.org/r.git")
        p("db at postgres://app:pa55@db.internal:5432/prod", "db at postgres://$M@db.internal:5432/prod")
        ps("see https://example.org:8080/path")
        ps("mail https://user@example.org/")

        group = "long random runs"
        p("commit 3f2a9c0d1e4b5a6978c0d1e2f3a4b5c6d7e8f9a0", "commit $M")
        c("echo deadbeefdeadbeefdeadbeefdeadbeef", "echo $M")
        ps("short 3f2a9c0d1e4b5a6978c0d1e2f3a4b5c")
        p("random Xk9mQ2vL7pW4zR8tN3bY6cJ1hF5gD0sA end", "random $M end")
        ps("supercalifragilisticexpialidocious_and_more")
        ps("abcdefghijklmnopqrstuvwxyz0123456789")

        return t
    }
}
