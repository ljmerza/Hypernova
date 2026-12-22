/** HTML-escapes `&`, `<`, `>`, `"` and `'` as character references. */
export function esc(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/**
 * A link as a JSON string literal, exactly JSON.stringify (the spec fixes this). It is safe inside the
 * script because every part of a link that a request can influence is encodeURIComponent'd, so a link
 * never holds `<`, `"` or `\`; the rest comes from this server itself.
 */
function scriptString(s: string): string {
  return JSON.stringify(s)
}

function page(title: string, width: number, body: string, script = ''): string {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="dark">
<meta name="referrer" content="no-referrer">
<title>${esc(title)}</title>
<style>
:root { color-scheme: dark; }
* { box-sizing: border-box; }
html, body { margin: 0; padding: 0; }
body { background: #14110E; color: #F5F2EB; font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; font-size: 16px; line-height: 24px; }
main { max-width: ${width}px; margin: 0 auto; padding: 48px 24px; text-align: center; }
.mark { font-weight: 300; color: #B5B0A6; letter-spacing: 0.02em; margin: 0 0 32px; }
.mark span { color: #7FFFA0; }
h1 { font-size: 24px; line-height: 32px; font-weight: 600; margin: 0 0 12px; }
p { margin: 0 0 16px; }
.quiet { color: #B5B0A6; }
.faint { color: #7A7468; font-size: 13px; line-height: 20px; }
.btn { display: block; width: 100%; padding: 14px 20px; border-radius: 999px; text-decoration: none; font-weight: 600; margin: 0 0 12px; }
.primary { background: #7FFFA0; color: #14110E; }
.outline { border: 1px solid #2C2823; color: #F5F2EB; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
.sum { font-size: 13px; line-height: 20px; word-break: break-all; overflow-wrap: anywhere; }
.warn { color: #E8B341; font-size: 13px; line-height: 20px; }
ol { text-align: left; padding-left: 20px; margin: 16px 0; }
li { margin: 0 0 8px; }
hr { border: 0; border-top: 1px solid #2C2823; margin: 24px 0; }
a { color: #7FFFA0; }
</style>
</head>
<body>
<main>
<p class="mark">nebrio<span>/</span></p>
${body}
</main>
${script}</body>
</html>
`
}

/**
 * [autoLink] is what the page follows by itself, null once it has. Chrome opens no app by itself from a page that was reached
 * through its certificate warning, or where the app isn't installed: it goes to the link's fallback, which is this page again,
 * without an [autoLink]. A tap on the button may always open the app; its own fallback is the download.
 */
export function enrolPage(o: { name: string; appLink: string; intentLink: string; autoLink: string | null; downloadLink: string }): string {
  const body = `<h1>Pair with ${esc(o.name)}.</h1>
<p class="quiet">${o.autoLink === null ? 'Tap <b>Open Nebrio</b> to finish pairing.' : 'Open Nebrio on this phone to finish pairing.'}</p>
<a id="open" class="btn primary" href="${esc(o.intentLink)}">Open Nebrio</a>
<a class="btn outline" href="${esc(o.downloadLink)}">Get the app first</a>
<p class="faint">If nothing happens, install the app with the second button, then scan the code again.</p>`
  const script = `<script>
(function () {
  var app = ${scriptString(o.appLink)};
  var auto = ${o.autoLink === null ? 'null' : scriptString(o.autoLink)};
  if (/Android/i.test(navigator.userAgent)) {
    if (auto) setTimeout(function () { window.location.href = auto; }, 300);
  } else {
    document.getElementById('open').setAttribute('href', app);
  }
})();
</script>
`
  return page('Pair with Nebrio', 420, body, script)
}

/**
 * The link has no `download` attribute: with one, Chrome on Android fetches the file outside the tab, where the owner's yes to the
 * computer's own certificate doesn't count, and stays at "download pending". The answer's headers say it's a file, and its name.
 */
export function downloadPage(o: { versionLine: string; sha256: string; groupedSha: string }): string {
  const body = `<h1>Get Nebrio for Android.</h1>
<p class="mono quiet">${esc(o.versionLine)}</p>
<a class="btn primary" href="/download/android/Nebrio.apk">Download the app</a>
<p class="quiet">SHA-256 of the file<br><span class="mono sum">${esc(o.groupedSha)}</span></p>
<p class="warn">Opened over your own Wi‑Fi, your browser can't vouch for this page (the computer's certificate is its own), so the checksum above must be the one shown next to the code on your computer. If it isn't, don't install.</p>
<ol>
<li>Tap <b>Download the app</b>. If your browser asks whether to keep the file, keep it.</li>
<li>Open it from the notification, or from Files → Downloads.</li>
<li>Tap <b>Install</b>, or <b>Update</b> if Nebrio is already on this phone. The first time, Android asks to let your browser install apps: allow it, then go back.</li>
</ol>
<p class="faint">Updating keeps your pairing and settings.</p>`
  return page('Get Nebrio', 440, body)
}

export function noApkPage(releasesUrl: string): string {
  const body = `<h1>Get Nebrio for Android.</h1>
<p class="quiet">The Android app isn’t on this computer. Get the APK (<b>nebrio-client-v…-android.apk</b>) from <a href="${esc(releasesUrl)}">Nebrio’s latest release</a>.</p>`
  return page('Get Nebrio', 440, body)
}
